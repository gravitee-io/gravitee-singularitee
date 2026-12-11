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
package io.gravitee.singularitee.plugin.engine.gliner;

import static io.gravitee.lab.gliner4j.runtime.ExecutionProvider.AUTO;

import io.gravitee.lab.gliner4j.GLiNER4jDecider;
import io.gravitee.lab.gliner4j.runtime.ExecutionProvider;
import io.gravitee.lab.gliner4j.runtime.RuntimeConfig;
import io.gravitee.lab.gliner4j.schema.Decision;
import io.gravitee.lab.gliner4j.schema.DecisionQuestion;
import io.gravitee.singularitee.adapter.decision.DecisionClassifierEngine;
import io.gravitee.singularitee.engine.api.ModelEngine;
import io.gravitee.singularitee.engine.api.model.ModelLoadRequest;
import io.gravitee.singularitee.plugin.api.EngineLinkage;
import io.gravitee.singularitee.plugin.api.EngineServices;
import io.gravitee.singularitee.plugin.api.ModelEngineFactory;
import io.reactivex.rxjava3.core.Single;
import io.reactivex.rxjava3.schedulers.Schedulers;
import java.nio.file.Path;

/**
 * Creates a GLiNER4j decision engine from a {@link ModelLoadRequest}: a GLiNER2 bundle (such as
 * GLiNER2.5-Decide) answering typed questions.
 *
 * @author Rémi SULTAN (remi.sultan at graviteesource.com)
 * @author GraviteeSource Team
 */
public final class GlinerDecisionFactory implements ModelEngineFactory<GlinerDecisionConfig> {

  @Override
  public Single<ModelEngine> load(
    ModelLoadRequest<GlinerDecisionConfig> request,
    EngineServices services
  ) {
    // The bundle directory is resolved (downloaded when missing) first, off the event loop.
    return new GlinerModelResolver(services.downloader(), services.modelsDirectory())
      .resolveDecision(request)
      .observeOn(Schedulers.io())
      .map(EngineLinkage.checked(resolved -> create(resolved, services)));
  }

  /** Builds the engine from a request whose {@code model_dir} is a local directory. */
  ModelEngine create(ModelLoadRequest<GlinerDecisionConfig> request, EngineServices services) {
    GlinerDecisionConfig cfg = request.config();
    String variant = cfg.variant().isBlank() ? "onnx" : cfg.variant();
    GLiNER4jDecider decider = GLiNER4jDecider.load(
      Path.of(cfg.modelDir()),
      variant,
      runtimeConfig()
    );
    try {
      return DecisionClassifierEngine.wrap(
        new GlinerDecisionEngine(new Gliner4jDecider(decider), services.vertx()),
        cfg.classifier()
      );
    } catch (RuntimeException e) {
      decider.close();
      throw e;
    }
  }

  private static RuntimeConfig runtimeConfig() {
    ExecutionProvider provider = ExecutionProvider.resolve(AUTO);
    return GlinerRuntimeConfigs.applyEnvThreads(
      RuntimeConfig.builder().executionProvider(provider)
    ).build();
  }

  private record Gliner4jDecider(GLiNER4jDecider decider) implements GlinerDecisionEngine.Decider {
    @Override
    public Decision decide(String state, DecisionQuestion question) {
      return decider.decide(state, question);
    }

    @Override
    public void close() {
      decider.close();
    }
  }
}
