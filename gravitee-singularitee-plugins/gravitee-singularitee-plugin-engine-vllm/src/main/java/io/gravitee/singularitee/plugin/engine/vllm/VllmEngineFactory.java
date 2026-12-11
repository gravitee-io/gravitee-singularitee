/*
 * Copyright © 2015 The Gravitee team (http://gravitee.io)
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package io.gravitee.singularitee.plugin.engine.vllm;

import io.gravitee.node.api.configuration.Configuration;
import io.gravitee.singularitee.engine.api.ModelEngine;
import io.gravitee.singularitee.engine.api.model.MemoryCheckPolicyType;
import io.gravitee.singularitee.engine.api.model.ModelLoadRequest;
import io.gravitee.singularitee.inference.api.memory.MemoryCheckPolicy;
import io.gravitee.singularitee.inference.api.template.ChatTemplateRenderer;
import io.gravitee.singularitee.inference.vllm.BatchEngine;
import io.gravitee.singularitee.inference.vllm.VllmConfig;
import io.gravitee.singularitee.plugin.api.EngineLinkage;
import io.gravitee.singularitee.plugin.api.EngineServices;
import io.gravitee.singularitee.plugin.api.ModelEngineFactory;
import io.reactivex.rxjava3.core.Single;
import io.vertx.core.json.JsonObject;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Creates a vLLM-backed {@link VllmTextGenEngine} from a {@link ModelLoadRequest}.
 *
 * <p>This class and {@link VllmTextGenEngine}, with their decision counterparts
 * {@code VllmDecisionFactory} and {@code VllmDecisionEngine}, are the <strong>only</strong>
 * files permitted to import {@code gravitee-inference-vllm} types.
 *
 * <p>Carries the server-wide distributed defaults so a workspace does not have
 * to repeat the GPU topology on every model: the deployment sets it once (see
 * {@code ai.vllm.*} in gravitee.yml or the matching {@code GRAVITEE_*} env
 * vars) and a model overrides it only when it needs something different.
 *
 * @author Rémi SULTAN (remi.sultan at graviteesource.com)
 * @author GraviteeSource Team
 */
public final class VllmEngineFactory
  implements ModelEngineFactory<io.gravitee.singularitee.plugin.engine.vllm.VllmConfig> {

  private static final Logger LOGGER = LoggerFactory.getLogger(VllmEngineFactory.class);

  /**
   * Server-wide fallbacks for the vLLM GPU topology, applied when a model does
   * not set its own.
   *
   * @param tensorParallelSize   GPUs per layer shard, or 0 to leave it to vLLM
   * @param pipelineParallelSize pipeline stages, or 0 to leave it to vLLM
   * @param distributedExecutorBackend {@code "mp"} / {@code "ray"}, or null
   */
  public record DistributedDefaults(
    int tensorParallelSize,
    int pipelineParallelSize,
    String distributedExecutorBackend
  ) {
    /** No server-wide defaults: every topology value is left to vLLM. */
    public static final DistributedDefaults NONE = new DistributedDefaults(0, 0, null);

    /**
     * The deployment-wide GPU topology of this node ({@code ai.vllm.*}). It is a property of
     * where the process runs, not of any one model, so a container sets it once and a model
     * that needs a different topology still overrides it in its own YAML.
     */
    public static DistributedDefaults from(Configuration configuration) {
      String backend = configuration.getProperty("ai.vllm.distributed-executor-backend", "");
      return new DistributedDefaults(
        positiveInt(configuration, "ai.vllm.tensor-parallel-size"),
        positiveInt(configuration, "ai.vllm.pipeline-parallel-size"),
        backend.isBlank() ? null : backend.trim()
      );
    }

    /** Reads a positive int property, or 0 when unset or unparseable. */
    private static int positiveInt(Configuration configuration, String key) {
      String value = configuration.getProperty(key, "");
      if (value.isBlank()) {
        return 0;
      }
      try {
        int parsed = Integer.parseInt(value.trim());
        return parsed > 0 ? parsed : 0;
      } catch (NumberFormatException e) {
        LOGGER.warn("Ignoring non-numeric {}: '{}'", key, value);
        return 0;
      }
    }
  }

  /** Null until bound: the topology then comes from the node configuration at load time. */
  private final DistributedDefaults distributedDefaults;

  /** Creates a factory that reads the deployment-wide defaults from the node configuration. */
  public VllmEngineFactory() {
    this.distributedDefaults = null;
  }

  /** Creates a factory with the given deployment-wide defaults; {@code null} means none. */
  public VllmEngineFactory(DistributedDefaults distributedDefaults) {
    this.distributedDefaults = distributedDefaults != null
      ? distributedDefaults
      : DistributedDefaults.NONE;
  }

  /** This factory when its defaults are set, otherwise one carrying the node's. */
  VllmEngineFactory boundTo(EngineServices services) {
    return distributedDefaults != null
      ? this
      : new VllmEngineFactory(DistributedDefaults.from(services.configuration()));
  }

  @Override
  public Single<ModelEngine> load(
    ModelLoadRequest<io.gravitee.singularitee.plugin.engine.vllm.VllmConfig> request,
    EngineServices services
  ) {
    // The model is downloaded in Java first, then the engine is handed a directory: one cache,
    // one download path, and a load that needs no network once warm.
    VllmModelResolver resolver = VllmModelResolver.of(services);
    VllmEngineFactory bound = boundTo(services);
    return resolver
      .resolve(request.modelName(), request.downloadExclude())
      .flatMap(resolved ->
        loraDirectory(resolver, request, resolved).map(lora ->
          new Weights(resolved, lora.orElse(null))
        )
      )
      .observeOn(VllmLoader.SCHEDULER)
      .map(
        EngineLinkage.checked(weights ->
          bound.create(request, weights.model(), weights.lora(), services.chatTemplateRenderer())
        )
      );
  }

  /** A model on disk: its weights directory and its default LoRA adapter directory, null when none. */
  private record Weights(Path model, Path lora) {}

  /**
   * The model's default LoRA adapter directory ({@code vllm.lora_path}). From another repository
   * ({@code vllm.lora_repo}) only that folder is downloaded, through the same cache as the
   * weights. Empty when the model has no default adapter.
   */
  private static Single<Optional<Path>> loraDirectory(
    VllmModelResolver resolver,
    ModelLoadRequest<io.gravitee.singularitee.plugin.engine.vllm.VllmConfig> request,
    Path modelDir
  ) {
    var cfg = request.config();
    if (!cfg.hasDefaultLora()) {
      return Single.just(Optional.empty());
    }
    boolean ownRepo = cfg.loraRepo().isEmpty() || cfg.loraRepo().equals(request.modelName());
    if (Path.of(cfg.loraPath()).isAbsolute() || ownRepo) {
      return Single.just(Optional.of(loraDirectory(cfg, modelDir)));
    }
    return resolver
      .resolveAdapter(cfg.loraRepo(), cfg.loraPath())
      .map(dir -> Optional.of(loraDirectory(cfg, dir)));
  }

  /**
   * Creates the engine against an already-downloaded model directory, with the model's default LoRA
   * adapter ({@code vllm.lora_path}) already on disk at {@code loraDir}. The adapter is checked before
   * vLLM starts: one that cannot be served would otherwise answer every request as the base model, with
   * nothing in the output to show it.
   *
   * @param request      the load request
   * @param resolvedPath local directory holding the weights, resolved by
   *                     {@code VllmModelResolver}; null lets vLLM resolve the
   *                     repo id itself (the offline-unfriendly path)
   * @param loraDir      the adapter directory, or null when the model has no default adapter
   */
  ModelEngine create(
    ModelLoadRequest<io.gravitee.singularitee.plugin.engine.vllm.VllmConfig> request,
    Path resolvedPath,
    Path loraDir,
    ChatTemplateRenderer renderer
  ) {
    var cfg = request.config();
    var defaultLora = defaultLora(request.modelName(), cfg, loraDir);
    if (cfg.trustRemoteCode()) {
      LOGGER.warn(
        "Model '{}' enables trust_remote_code: its repository's Python runs inside this process",
        request.modelName()
      );
    }

    return new VllmTextGenEngine(
      new BatchEngine(
        engineConfig(request.modelName(), cfg, resolvedPath, request.memoryCheckPolicy())
      ),
      CheckpointModalities.read(resolvedPath, request.modelName()),
      defaultLora,
      renderer
    );
  }

  /**
   * The engine configuration of a {@code vllm:} block, with the deployment-wide GPU topology
   * filling what the block leaves unset.
   *
   * @param resolvedPath the downloaded weights, or null to let vLLM resolve {@code modelName}
   */
  public VllmConfig engineConfig(
    String modelName,
    io.gravitee.singularitee.plugin.engine.vllm.VllmConfig cfg,
    Path resolvedPath,
    MemoryCheckPolicyType memoryCheckPolicy
  ) {
    return new VllmConfig(
      modelName,
      resolvedPath,
      cfg.dtype().isEmpty() ? "auto" : cfg.dtype(),
      cfg.maxModelLen(),
      cfg.maxNumSeqs() > 0 ? cfg.maxNumSeqs() : 1,
      cfg.gpuMemoryUtilization() > 0 ? cfg.gpuMemoryUtilization() : 0.5,
      cfg.maxNumBatchedTokens(),
      cfg.enforceEager(),
      cfg.trustRemoteCode(),
      cfg.quantization().isEmpty() ? null : cfg.quantization(),
      0.0,
      cfg.seed() > 0 ? cfg.seed() : null,
      cfg.enablePrefixCaching(),
      cfg.enableChunkedPrefill(),
      cfg.kvCacheDtype().isEmpty() ? null : cfg.kvCacheDtype(),
      cfg.enableLora(),
      cfg.maxLoras(),
      cfg.maxLoraRank(),
      null,
      toMemoryCheckPolicy(memoryCheckPolicy),
      0L,
      0,
      0,
      0,
      0,
      false,
      0,
      null,
      cfg.enableSleepMode(),
      // Per-model wins; otherwise the deployment-wide default.
      cfg.tensorParallelSize() > 0 ? cfg.tensorParallelSize() : defaults().tensorParallelSize(),
      cfg.pipelineParallelSize() > 0
        ? cfg.pipelineParallelSize()
        : defaults().pipelineParallelSize(),
      cfg.distributedExecutorBackend().isEmpty()
        ? defaults().distributedExecutorBackend()
        : cfg.distributedExecutorBackend()
    );
  }

  /** vLLM's own {@code max_lora_rank} when the workspace leaves it unset. */
  private DistributedDefaults defaults() {
    return distributedDefaults != null ? distributedDefaults : DistributedDefaults.NONE;
  }

  static final int VLLM_DEFAULT_MAX_LORA_RANK = 16;

  /** The only {@code max_lora_rank} values vLLM accepts; any other fails its engine configuration. */
  static final Set<Integer> VLLM_MAX_LORA_RANKS = Set.of(1, 8, 16, 32, 64, 128, 256, 320, 512);

  /**
   * Where {@code lora_path} points once its repository is on disk: an absolute path is taken as is, a relative
   * one is resolved inside {@code repoDir} (the {@code lora_repo} download, or the model's own) and may not
   * climb out of it.
   */
  public static Path loraDirectory(
    io.gravitee.singularitee.plugin.engine.vllm.VllmConfig cfg,
    Path repoDir
  ) {
    Path path = Path.of(cfg.loraPath());
    if (path.isAbsolute()) {
      return path;
    }
    Path root = repoDir.normalize();
    Path dir = root.resolve(path).normalize();
    if (!dir.startsWith(root)) {
      throw new IllegalArgumentException(
        "vllm.lora_path '" +
          cfg.loraPath() +
          "' leaves its repository; use an absolute path instead"
      );
    }
    return dir;
  }

  /**
   * The default adapter to apply, or null when the model has none. Refuses, before vLLM starts, an adapter
   * that would not be served: LoRA not enabled, a {@code max_lora_rank} vLLM does not accept, no PEFT
   * {@code adapter_config.json}, no rank in it, or a rank above the engine's {@code max_lora_rank}.
   */
  static VllmTextGenEngine.DefaultLora defaultLora(
    String modelName,
    io.gravitee.singularitee.plugin.engine.vllm.VllmConfig cfg,
    Path loraDir
  ) {
    if (!cfg.hasDefaultLora()) {
      return null;
    }
    if (!cfg.enableLora()) {
      throw new IllegalArgumentException(
        "Model '" +
          modelName +
          "': vllm.lora_path is set but vllm.enable_lora is false; the adapter would " +
          "never be applied"
      );
    }
    if (cfg.maxLoraRank() > 0 && !VLLM_MAX_LORA_RANKS.contains(cfg.maxLoraRank())) {
      throw new IllegalArgumentException(
        "Model '" +
          modelName +
          "': vllm.max_lora_rank " +
          cfg.maxLoraRank() +
          " is not one vLLM accepts " +
          new TreeSet<>(VLLM_MAX_LORA_RANKS)
      );
    }
    if (loraDir == null) {
      throw new IllegalArgumentException(
        "Model '" +
          modelName +
          "': vllm.lora_path '" +
          cfg.loraPath() +
          "' was not resolved to a directory"
      );
    }
    Path adapterConfig = loraDir.resolve("adapter_config.json");
    if (!Files.isRegularFile(adapterConfig)) {
      throw new IllegalArgumentException(
        "Model '" +
          modelName +
          "': no PEFT adapter at " +
          loraDir +
          " (adapter_config.json missing); " +
          "vLLM serves LoRA in PEFT format, not GGUF"
      );
    }
    int rank;
    try {
      rank = adapterRank(new JsonObject(Files.readString(adapterConfig)));
    } catch (IOException | RuntimeException e) {
      throw new IllegalArgumentException(
        "Model '" + modelName + "': cannot read " + adapterConfig + ": " + e.getMessage(),
        e
      );
    }
    if (rank <= 0) {
      throw new IllegalArgumentException(
        "Model '" + modelName + "': " + adapterConfig + " declares no positive rank 'r'"
      );
    }
    int maxRank = cfg.maxLoraRank() > 0 ? cfg.maxLoraRank() : VLLM_DEFAULT_MAX_LORA_RANK;
    if (rank > maxRank) {
      throw new IllegalArgumentException(
        "Model '" +
          modelName +
          "': the adapter at " +
          loraDir +
          " has rank " +
          rank +
          ", above vllm.max_lora_rank " +
          maxRank +
          "; raise max_lora_rank"
      );
    }
    String name = cfg.loraName().isEmpty() ? "default" : cfg.loraName();
    return new VllmTextGenEngine.DefaultLora(name, loraDir.toAbsolutePath().toString());
  }

  /**
   * The largest rank the adapter uses: {@code r}, or a higher per-module override in PEFT's
   * {@code rank_pattern}. Zero when {@code r} is absent.
   */
  private static int adapterRank(JsonObject adapterConfig) {
    int rank = adapterConfig.getInteger("r", 0);
    JsonObject pattern = adapterConfig.getJsonObject("rank_pattern");
    if (rank <= 0 || pattern == null) {
      return rank;
    }
    for (String module : pattern.fieldNames()) {
      rank = Math.max(rank, pattern.getInteger(module, 0));
    }
    return rank;
  }

  private static MemoryCheckPolicy toMemoryCheckPolicy(MemoryCheckPolicyType policy) {
    if (policy == null) return MemoryCheckPolicy.WARN;
    return switch (policy) {
      case FAIL -> MemoryCheckPolicy.FAIL;
      case DISABLED -> MemoryCheckPolicy.DISABLED;
      default -> MemoryCheckPolicy.WARN;
    };
  }
}
