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
package io.gravitee.singularitee.plugin.engine.llamacpp;

import io.gravitee.llama.cpp.AttentionType;
import io.gravitee.llama.cpp.FlashAttentionType;
import io.gravitee.llama.cpp.GgmlType;
import io.gravitee.llama.cpp.PoolingType;
import io.gravitee.llama.cpp.SpeculativeConfig;
import io.gravitee.singularitee.engine.api.ModelEngine;
import io.gravitee.singularitee.engine.api.model.MemoryCheckPolicyType;
import io.gravitee.singularitee.engine.api.model.ModelLoadRequest;
import io.gravitee.singularitee.inference.api.memory.MemoryCheckPolicy;
import io.gravitee.singularitee.inference.api.template.ChatTemplateRenderer;
import io.gravitee.singularitee.inference.llama.cpp.ModelConfig;
import io.gravitee.singularitee.plugin.api.EngineLinkage;
import io.gravitee.singularitee.plugin.api.EngineServices;
import io.gravitee.singularitee.plugin.api.ModelEngineFactory;
import io.reactivex.rxjava3.core.Single;
import io.reactivex.rxjava3.schedulers.Schedulers;
import java.nio.file.Path;

/**
 * Creates a llama.cpp-backed {@link LlamaCppTextGenEngine} from a {@link ModelLoadRequest}.
 *
 * <p>This class and {@link LlamaCppTextGenEngine} are the <strong>only</strong>
 * files permitted to import {@code gravitee-inference-llama-cpp} types.
 *
 * @author Rémi SULTAN (remi.sultan at graviteesource.com)
 * @author GraviteeSource Team
 */
public final class LlamaCppEngineFactory implements ModelEngineFactory<LlamaCppConfig> {

  @Override
  public Single<ModelEngine> load(
    ModelLoadRequest<LlamaCppConfig> request,
    EngineServices services
  ) {
    // Resolving the GGUF may download it: blocking, so off the caller's thread.
    return Single.fromCallable(EngineLinkage.checked(() -> create(request, services))).subscribeOn(
      Schedulers.io()
    );
  }

  private ModelEngine create(ModelLoadRequest<LlamaCppConfig> request, EngineServices services) {
    LlamaCppConfig cfg = request.config();
    ChatTemplateRenderer renderer = services.chatTemplateRenderer();
    if (cfg.path().isEmpty()) {
      // No file named: the model name is the local GGUF and its sidecars are local paths too.
      return create(
        request,
        Path.of(request.modelName()),
        local(cfg.mmprojPath()),
        local(cfg.loraPath()),
        local(cfg.draftPath()),
        local(cfg.eagle3Path()),
        renderer
      );
    }
    var resolver = new GgufModelResolver(services.downloader(), services.modelsDirectory());
    String repository = request.modelName();
    // The mmproj and LoRA sidecars live in the model's repository. A draft model or an EAGLE3
    // head normally lives in its own, so each carries an optional repository id.
    return create(
      request,
      resolver.resolve(repository, cfg.path()),
      sidecar(resolver, repository, cfg.mmprojPath()),
      sidecar(resolver, repository, cfg.loraPath()),
      sidecar(
        resolver,
        cfg.draftModel().isEmpty() ? repository : cfg.draftModel(),
        cfg.draftPath()
      ),
      sidecar(
        resolver,
        cfg.eagle3Model().isEmpty() ? repository : cfg.eagle3Model(),
        cfg.eagle3Path()
      ),
      renderer
    );
  }

  private static Path local(String path) {
    return path.isEmpty() ? null : Path.of(path);
  }

  private static Path sidecar(GgufModelResolver resolver, String repository, String path) {
    return path.isEmpty() ? null : resolver.resolve(repository, path);
  }

  /**
   * As above, with the speculative sidecars pre-resolved.
   *
   * <p>A draft model or an EAGLE3 head usually lives in a different repository from the target,
   * so these cannot be resolved from the target's repo like mmproj and LoRA are.
   *
   * @param resolvedDraftPath  local draft GGUF, or {@code null}
   * @param resolvedEagle3Path local EAGLE3 head GGUF, or {@code null}
   */
  ModelEngine create(
    ModelLoadRequest<LlamaCppConfig> request,
    Path resolvedModelPath,
    Path resolvedMmprojPath,
    Path resolvedLoraPath,
    Path resolvedDraftPath,
    Path resolvedEagle3Path,
    ChatTemplateRenderer renderer
  ) {
    LlamaCppConfig cfg = request.config();
    int flavours =
      (cfg.mtp() ? 1 : 0) +
      (resolvedDraftPath != null ? 1 : 0) +
      (resolvedEagle3Path != null ? 1 : 0);
    if (flavours > 1) {
      throw new IllegalArgumentException(
        "Configure at most one speculative flavour: mtp, draft_path or eagle3_path. They are " +
          "three ways to produce the same draft tokens, not a stack."
      );
    }

    return new LlamaCppTextGenEngine(
      modelConfig(
        cfg,
        request.memoryCheckPolicy(),
        resolvedModelPath,
        resolvedMmprojPath,
        resolvedLoraPath,
        resolvedDraftPath,
        resolvedEagle3Path
      ),
      renderer
    );
  }

  /** Maps the workspace config to the engine's, applying the defaults for unset keys. */
  static ModelConfig modelConfig(
    LlamaCppConfig cfg,
    MemoryCheckPolicyType memoryCheckPolicy,
    Path resolvedModelPath,
    Path resolvedMmprojPath,
    Path resolvedLoraPath,
    Path resolvedDraftPath,
    Path resolvedEagle3Path
  ) {
    return ModelConfig.builder(resolvedModelPath)
      .nCtx(cfg.nCtx() > 0 ? cfg.nCtx() : 4096)
      .nBatch(cfg.nBatch() > 0 ? cfg.nBatch() : 2048)
      .nUBatch(cfg.nUbatch() > 0 ? cfg.nUbatch() : 512)
      .nSeqMax(cfg.nSeqMax() > 0 ? cfg.nSeqMax() : 8)
      .nGpuLayers(cfg.nGpuLayers() > 0 ? cfg.nGpuLayers() : 999)
      .nThreads(cfg.nThreads())
      .nThreadsBatch(cfg.nThreadsBatch())
      .poolingType(resolvePoolingType(cfg.poolingType()))
      .attentionType(resolveAttentionType(cfg.attentionType()))
      .flashAttnType(resolveFlashAttnType(cfg.flashAttnType()))
      // Default true (llama.cpp parity): offload_kqv=false keeps the KV cache and attention
      // on the CPU, roughly 3x decode throughput loss on Metal.
      .offloadKQV(cfg.offloadKqv() == null || cfg.offloadKqv())
      // Default true (llamaj.cpp Main parity): unpinned mmap'd weights get evicted under
      // memory pressure and a MoE model then decodes at SSD-fault speed.
      .useMlock(cfg.useMlock() == null || cfg.useMlock())
      .loraPath(resolvedLoraPath)
      .mmprojPath(resolvedMmprojPath)
      .mediaMarker(cfg.mediaMarker().isBlank() ? null : cfg.mediaMarker())
      .memoryCheckPolicy(toMemoryCheckPolicy(memoryCheckPolicy))
      .mtp(cfg.mtp())
      .cacheTypeK(resolveGgmlType(cfg.cacheTypeK()))
      .cacheTypeV(resolveGgmlType(cfg.cacheTypeV()))
      // Default true when unset: cross-request KV prefix cache.
      .promptCache(cfg.promptCache() == null || cfg.promptCache())
      .promptCacheMinTokens(cfg.promptCacheMinTokens() > 0 ? cfg.promptCacheMinTokens() : 64)
      // <= 0 disables the soft landing; the unbiased path stays bit-identical.
      .eogRampStart(cfg.eogRampStart() > 0f ? cfg.eogRampStart() : -1f)
      .eogRampMaxBias(cfg.eogRampMaxBias() > 0f ? cfg.eogRampMaxBias() : 100f)
      .draftPath(resolvedDraftPath)
      .eagle3Path(resolvedEagle3Path)
      .speculative(
        cfg.mtp() && cfg.speculative() != null ? toSpeculativeConfig(cfg.speculative()) : null
      )
      .build();
  }

  private static SpeculativeConfig toSpeculativeConfig(
    io.gravitee.singularitee.plugin.engine.llamacpp.SpeculativeConfig s
  ) {
    // The configuration record shares the llama.cpp type's simple name, so it stays qualified here.
    int nDraft = s.nDraft() > 0 ? s.nDraft() : 2;
    return new SpeculativeConfig(
      nDraft,
      s.temperature(),
      s.topK(),
      s.topP() > 0 ? s.topP() : 1.0f,
      s.seed(),
      s.draftMin() > 0 ? s.draftMin() : nDraft,
      s.pMin()
    );
  }

  private static MemoryCheckPolicy toMemoryCheckPolicy(MemoryCheckPolicyType policy) {
    if (policy == null) return MemoryCheckPolicy.WARN;
    return switch (policy) {
      case FAIL -> MemoryCheckPolicy.FAIL;
      case DISABLED -> MemoryCheckPolicy.DISABLED;
      default -> MemoryCheckPolicy.WARN;
    };
  }

  private static PoolingType resolvePoolingType(String value) {
    if (value == null || value.isBlank()) return PoolingType.UNSPECIFIED;
    try {
      return PoolingType.valueOf(value.toUpperCase());
    } catch (IllegalArgumentException e) {
      return PoolingType.UNSPECIFIED;
    }
  }

  private static AttentionType resolveAttentionType(String value) {
    if (value == null || value.isBlank()) return AttentionType.UNSPECIFIED;
    try {
      return AttentionType.valueOf(value.toUpperCase());
    } catch (IllegalArgumentException e) {
      return AttentionType.UNSPECIFIED;
    }
  }

  private static GgmlType resolveGgmlType(String value) {
    if (value == null || value.isBlank()) return null;
    try {
      return GgmlType.valueOf(value.toUpperCase());
    } catch (IllegalArgumentException e) {
      return null;
    }
  }

  private static FlashAttentionType resolveFlashAttnType(String value) {
    if (value == null || value.isBlank()) return FlashAttentionType.AUTO;
    try {
      return FlashAttentionType.valueOf(value.toUpperCase());
    } catch (IllegalArgumentException e) {
      return FlashAttentionType.AUTO;
    }
  }
}
