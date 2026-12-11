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
package io.gravitee.singularitee.plugin.engine.onnx;

import io.gravitee.singularitee.engine.api.ModelEngine;
import io.gravitee.singularitee.engine.api.model.ModelLoadRequest;
import io.gravitee.singularitee.inference.api.embedding.PoolingMode;
import io.gravitee.singularitee.inference.onnx.bert.config.OnnxBertConfig;
import io.gravitee.singularitee.inference.onnx.bert.embedding.OnnxBertEmbeddingModel;
import io.gravitee.singularitee.inference.onnx.bert.resource.OnnxBertResource;
import io.gravitee.singularitee.plugin.api.EngineLinkage;
import io.gravitee.singularitee.plugin.api.EngineServices;
import io.gravitee.singularitee.plugin.api.ModelEngineFactory;
import io.reactivex.rxjava3.core.Single;
import io.reactivex.rxjava3.schedulers.Schedulers;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.Map;

/**
 * Creates an ONNX BERT embedding engine from a {@link ModelLoadRequest}.
 *
 * <p>All paths in the request have already been resolved and verified by
 * {@code OnnxModelResolver}: they exist as local filesystem paths.
 *
 * <p>This class and {@link OnnxEmbeddingEngine} are the <strong>only</strong>
 * files permitted to import {@code gravitee-inference-onnx} embedding types.
 *
 * @author Rémi SULTAN (remi.sultan at graviteesource.com)
 * @author GraviteeSource Team
 */
public final class OnnxEmbeddingFactory implements ModelEngineFactory<OnnxEmbeddingConfig> {

  @Override
  public Single<ModelEngine> load(
    ModelLoadRequest<OnnxEmbeddingConfig> request,
    EngineServices services
  ) {
    // Model, tokenizer and optional config are resolved (downloaded when missing) first.
    return new OnnxModelResolver(services.downloader(), services.modelsDirectory())
      .resolveEmbedding(request)
      .observeOn(Schedulers.io())
      .map(EngineLinkage.checked(resolved -> create(resolved, services)));
  }

  /** Builds the engine from a request whose paths are local files. */
  ModelEngine create(ModelLoadRequest<OnnxEmbeddingConfig> request, EngineServices services) {
    OnnxEmbeddingConfig cfg = request.config();
    var resource = cfg.configJsonPath().isEmpty()
      ? new OnnxBertResource(Path.of(cfg.modelPath()), Path.of(cfg.tokenizerPath()))
      : new OnnxBertResource(
        Path.of(cfg.modelPath()),
        Path.of(cfg.tokenizerPath()),
        Path.of(cfg.configJsonPath())
      );

    Map<String, Object> onnxConfig = new HashMap<>();
    if (cfg.maxSequenceLength() > 0) onnxConfig.put("maxSequenceLength", cfg.maxSequenceLength());
    if (!cfg.poolingMode().isEmpty()) onnxConfig.put(
      "poolingMode",
      resolvePoolingMode(cfg.poolingMode())
    );
    onnxConfig.put("normalize", cfg.normalize());

    var bertConfig = new OnnxBertConfig(resource, services.maths(), onnxConfig);
    return new OnnxEmbeddingEngine(new OnnxBertEmbeddingModel(bertConfig), services.vertx());
  }

  private static PoolingMode resolvePoolingMode(String value) {
    if (value == null || value.isBlank()) return PoolingMode.MEAN;
    try {
      return PoolingMode.valueOf(value.toUpperCase());
    } catch (IllegalArgumentException e) {
      return PoolingMode.MEAN;
    }
  }
}
