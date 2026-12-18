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

import io.gravitee.singularitee.adapter.decision.DecisionClassifierEngine;
import io.gravitee.singularitee.adapter.decision.DecisionRunnerEngine;
import io.gravitee.singularitee.engine.api.ModelEngine;
import io.gravitee.singularitee.engine.api.model.ModelLoadRequest;
import io.gravitee.singularitee.inference.decision.DecisionBackend;
import io.gravitee.singularitee.inference.decision.DecisionRunner;
import io.gravitee.singularitee.inference.vllm.decision.VllmDecisionModel;
import io.gravitee.singularitee.inference.vllm.decision.VllmDecisionModelConfig;
import io.gravitee.singularitee.inference.vllm.decision.VllmLabelBackend;
import io.gravitee.singularitee.plugin.api.EngineLinkage;
import io.gravitee.singularitee.plugin.api.EngineServices;
import io.gravitee.singularitee.plugin.api.ModelEngineFactory;
import io.gravitee.singularitee.protocol.ModelType;
import io.reactivex.rxjava3.core.Single;
import java.nio.file.Path;

/**
 * Creates a vLLM decision engine from a {@link ModelLoadRequest}:
 *
 * <ul>
 *   <li>{@code decision1} / {@code decision2}: a {@link VllmDecisionEngine} over vLLM Semantic
 *       Router's runtime, which resolves, downloads and verifies the model's files itself (pinned
 *       by revision and checksum) under the server's models directory unless {@code cache_dir}
 *       says otherwise;</li>
 *   <li>{@code custom}: a {@link DecisionRunnerEngine} scoring any causal model on label codes,
 *       on a vLLM engine built from the {@code vllm:} block; its weights are downloaded by
 *       {@code VllmModelResolver} and come in through {@link #create(ModelLoadRequest, Path)}.</li>
 * </ul>
 *
 * @author Rémi SULTAN (remi.sultan at graviteesource.com)
 * @author GraviteeSource Team
 */
public final class VllmDecisionFactory implements ModelEngineFactory<VllmDecisionConfig> {

  /** Sub-directory of the models directory the runtime downloads into. */
  static final String CACHE_SUBDIR = "vllm-decision";

  private final VllmEngineFactory engines;

  /** @param engines the text-generation factory, whose engine configuration a custom model shares */
  public VllmDecisionFactory(VllmEngineFactory engines) {
    this.engines = engines;
  }

  @Override
  public Single<ModelEngine> load(
    ModelLoadRequest<VllmDecisionConfig> request,
    EngineServices services
  ) {
    VllmDecisionConfig cfg = request.config();
    if (!cfg.custom()) {
      // The vLLM Semantic Router models resolve and verify their own pinned files.
      return Single.fromCallable(
        EngineLinkage.checked(() -> runtime(request, cfg, services))
      ).subscribeOn(VllmLoader.SCHEDULER);
    }
    // A custom model's weights are downloaded like a vllm model's.
    return VllmModelResolver.of(services)
      .resolve(request.modelName(), request.downloadExclude())
      .observeOn(VllmLoader.SCHEDULER)
      .map(EngineLinkage.checked(resolved -> create(request, resolved, services)));
  }

  /**
   * Creates a custom model against already-downloaded weights.
   *
   * @param resolvedPath the local weights directory, or {@code null} to let vLLM resolve the
   *                     repository itself
   */
  ModelEngine create(
    ModelLoadRequest<VllmDecisionConfig> request,
    Path resolvedPath,
    EngineServices services
  ) {
    VllmDecisionConfig cfg = request.config();
    var backend = VllmLabelBackend.load(
      engines
        .boundTo(services)
        .engineConfig(request.modelName(), cfg.vllm(), resolvedPath, request.memoryCheckPolicy()),
      cfg.codes().isEmpty() ? DecisionBackend.DEFAULT_CODES : cfg.codes()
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
          ModelType.MODEL_TYPE_VLLM_DECISION,
          services.vertx()
        ),
        cfg.classifier()
      );
    } catch (RuntimeException e) {
      backend.close();
      throw e;
    }
  }

  private ModelEngine runtime(
    ModelLoadRequest<VllmDecisionConfig> request,
    VllmDecisionConfig cfg,
    EngineServices services
  ) {
    Path modelsDir = services.modelsDirectory();
    String model = request.modelName();
    String cacheDir = cfg.cacheDir() != null && !cfg.cacheDir().isBlank()
      ? cfg.cacheDir()
      : modelsDir == null
        ? null
        : modelsDir.resolve(CACHE_SUBDIR).toString();
    var loaded = VllmDecisionModel.load(
      new VllmDecisionModelConfig(
        model,
        VllmDecisionModel.familyOf(model, cfg.family()),
        cfg.revision(),
        cfg.device(),
        cfg.profile(),
        cfg.engine(),
        cfg.memoryBudgetGib(),
        cfg.threads(),
        cacheDir,
        cfg.offline(),
        null,
        services.huggingFaceToken()
      )
    );
    try {
      return DecisionClassifierEngine.wrap(
        new VllmDecisionEngine(loaded, services.vertx()),
        cfg.classifier()
      );
    } catch (RuntimeException e) {
      loaded.close();
      throw e;
    }
  }
}
