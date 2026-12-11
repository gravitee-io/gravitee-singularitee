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

import io.gravitee.singularitee.adapter.decision.DecisionClassifierEngine;
import io.gravitee.singularitee.adapter.decision.DecisionRunnerEngine;
import io.gravitee.singularitee.engine.api.ModelEngine;
import io.gravitee.singularitee.engine.api.model.MemoryCheckPolicyType;
import io.gravitee.singularitee.engine.api.model.ModelLoadRequest;
import io.gravitee.singularitee.inference.api.memory.MemoryCheckPolicy;
import io.gravitee.singularitee.inference.decision.DecisionBackend;
import io.gravitee.singularitee.inference.decision.DecisionRunner;
import io.gravitee.singularitee.inference.llama.cpp.decision.DecisionModelConfig;
import io.gravitee.singularitee.inference.llama.cpp.decision.LlamaCppDecisionBackend;
import io.gravitee.singularitee.plugin.api.EngineLinkage;
import io.gravitee.singularitee.plugin.api.EngineServices;
import io.gravitee.singularitee.plugin.api.ModelEngineFactory;
import io.gravitee.singularitee.protocol.ModelType;
import io.reactivex.rxjava3.core.Single;
import io.reactivex.rxjava3.schedulers.Schedulers;
import java.nio.file.Path;

/**
 * Creates a {@link DecisionRunnerEngine} from a {@link ModelLoadRequest}.
 *
 * <p>The GGUF (and its LoRA, when set) are resolved by {@code GgufModelResolver} before this
 * factory runs; the resolved paths come in through {@link #create(ModelLoadRequest, Path, Path)}.
 *
 * @author Rémi SULTAN (remi.sultan at graviteesource.com)
 * @author GraviteeSource Team
 */
public final class LlamaCppDecisionFactory implements ModelEngineFactory<LlamaCppDecisionConfig> {

  @Override
  public Single<ModelEngine> load(
    ModelLoadRequest<LlamaCppDecisionConfig> request,
    EngineServices services
  ) {
    // The GGUF and its LoRA come from the same repository; resolving may download them.
    return Single.fromCallable(
      EngineLinkage.checked(() -> {
        LlamaCppDecisionConfig cfg = request.config();
        var resolver = new GgufModelResolver(services.downloader(), services.modelsDirectory());
        Path model = resolver.resolve(request.modelName(), cfg.path());
        Path lora = cfg.loraPath().isEmpty()
          ? null
          : resolver.resolve(request.modelName(), cfg.loraPath());
        return create(request, model, lora, services);
      })
    ).subscribeOn(Schedulers.io());
  }

  /**
   * Creates the engine from pre-resolved local files.
   *
   * @param request   the load request carrying the decision config
   * @param modelPath the local GGUF file
   * @param loraPath  the local LoRA file, or {@code null}
   */
  ModelEngine create(
    ModelLoadRequest<LlamaCppDecisionConfig> request,
    Path modelPath,
    Path loraPath,
    EngineServices services
  ) {
    LlamaCppDecisionConfig cfg = request.config();
    var backend = new LlamaCppDecisionBackend(
      backendConfig(cfg, request.memoryCheckPolicy(), modelPath, loraPath)
    );
    try {
      return DecisionClassifierEngine.wrap(
        new DecisionRunnerEngine(
          new DecisionRunner(
            backend,
            DecisionRunnerEngine.promptSource(
              cfg.promptSource(),
              cfg.promptTemplate(),
              cfg.prefill()
            ),
            services.chatTemplateRenderer(),
            cfg.temperatures(),
            cfg.reverse()
          ),
          ModelType.MODEL_TYPE_LLAMA_CPP_DECISION,
          services.vertx()
        ),
        cfg.classifier()
      );
    } catch (RuntimeException e) {
      backend.close();
      throw e;
    }
  }

  /** Maps the workspace config to the backend's; a count of 0 or less becomes {@code null}, the backend default. */
  static DecisionModelConfig backendConfig(
    LlamaCppDecisionConfig cfg,
    MemoryCheckPolicyType memoryCheckPolicy,
    Path modelPath,
    Path loraPath
  ) {
    return new DecisionModelConfig(
      modelPath,
      loraPath,
      cfg.nGpuLayers() > 0 ? cfg.nGpuLayers() : 999,
      cfg.nCtx() > 0 ? cfg.nCtx() : null,
      cfg.nBatch() > 0 ? cfg.nBatch() : null,
      cfg.nSeqMax() > 0 ? cfg.nSeqMax() : null,
      cfg.nParallel(),
      cfg.nThreads() > 0 ? cfg.nThreads() : null,
      cfg.nThreadsBatch() > 0 ? cfg.nThreadsBatch() : null,
      cfg.custom() ? (cfg.codes().isEmpty() ? DecisionBackend.DEFAULT_CODES : cfg.codes()) : null,
      toMemoryCheckPolicy(memoryCheckPolicy)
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
}
