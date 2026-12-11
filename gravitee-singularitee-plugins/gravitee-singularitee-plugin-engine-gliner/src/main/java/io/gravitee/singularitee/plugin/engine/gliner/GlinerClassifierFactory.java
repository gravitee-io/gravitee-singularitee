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

import io.gravitee.lab.gliner4j.GLiNER4jClassifier;
import io.gravitee.lab.gliner4j.runtime.ExecutionProvider;
import io.gravitee.lab.gliner4j.runtime.RuntimeConfig;
import io.gravitee.lab.gliner4j.schema.ClassificationLabel;
import io.gravitee.singularitee.engine.api.ModelEngine;
import io.gravitee.singularitee.engine.api.model.ModelLoadRequest;
import io.gravitee.singularitee.plugin.api.EngineLinkage;
import io.gravitee.singularitee.plugin.api.EngineServices;
import io.gravitee.singularitee.plugin.api.ModelEngineFactory;
import io.reactivex.rxjava3.core.Single;
import io.reactivex.rxjava3.schedulers.Schedulers;
import java.nio.file.Path;
import java.util.List;

/**
 * Creates a GLiNER4j zero-shot classifier engine from a {@link ModelLoadRequest}.
 *
 * @author Rémi SULTAN (remi.sultan at graviteesource.com)
 * @author GraviteeSource Team
 */
public final class GlinerClassifierFactory implements ModelEngineFactory<GlinerClassifierConfig> {

  @Override
  public Single<ModelEngine> load(
    ModelLoadRequest<GlinerClassifierConfig> request,
    EngineServices services
  ) {
    // The bundle directory is resolved (downloaded when missing) first, off the event loop.
    return new GlinerModelResolver(services.downloader(), services.modelsDirectory())
      .resolveClassifier(request)
      .observeOn(Schedulers.io())
      .map(EngineLinkage.checked(resolved -> create(resolved, services)));
  }

  /** Builds the engine from a request whose {@code model_dir} is a local directory. */
  ModelEngine create(ModelLoadRequest<GlinerClassifierConfig> request, EngineServices services) {
    GlinerClassifierConfig cfg = request.config();

    List<ClassificationLabel> labels = cfg
      .labels()
      .stream()
      .map(GlinerClassifierFactory::toClassificationLabel)
      .toList();

    String variant = cfg.variant().isBlank() ? "onnx" : cfg.variant();
    float threshold = cfg.threshold();
    int tokenCap = cfg.tokenCap();
    List<String> labelNames = cfg.labels().stream().map(GlinerLabelDef::name).toList();

    GLiNER4jClassifier classifier = GLiNER4jClassifier.load(
      Path.of(cfg.modelDir()),
      labels,
      variant,
      getDefaults()
    );

    return new GlinerClassifierEngine(
      classifier,
      threshold,
      tokenCap,
      labelNames,
      services.vertx()
    );
  }

  private static RuntimeConfig getDefaults() {
    ExecutionProvider provider = ExecutionProvider.resolve(AUTO);
    return GlinerRuntimeConfigs.applyEnvThreads(
      RuntimeConfig.builder().executionProvider(provider)
    ).build();
  }

  private static ClassificationLabel toClassificationLabel(GlinerLabelDef def) {
    if (def.description().isBlank()) return new ClassificationLabel(def.name());
    return new ClassificationLabel(def.name(), def.description());
  }
}
