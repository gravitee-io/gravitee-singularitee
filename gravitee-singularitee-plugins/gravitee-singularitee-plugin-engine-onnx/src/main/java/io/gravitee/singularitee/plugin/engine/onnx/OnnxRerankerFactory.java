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

import io.gravitee.singularitee.adapter.reranker.AbstractRerankerEngine;
import io.gravitee.singularitee.engine.api.ModelEngine;
import io.gravitee.singularitee.engine.api.model.ModelLoadRequest;
import io.gravitee.singularitee.inference.api.reranker.RerankScoring;
import io.gravitee.singularitee.inference.onnx.bert.config.OnnxBertConfig;
import io.gravitee.singularitee.inference.onnx.bert.reranker.OnnxBertRerankerModel;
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
 * Creates an ONNX BERT cross-encoder reranker engine from a {@link ModelLoadRequest}.
 *
 * <p>All paths in the request have already been resolved and verified by
 * {@code OnnxModelResolver}: they exist as local filesystem paths.
 *
 * <p>This class and {@link OnnxRerankerEngine} are the <strong>only</strong>
 * files permitted to import {@code gravitee-inference-onnx} reranker types.
 *
 * @author Rémi SULTAN (remi.sultan at graviteesource.com)
 * @author GraviteeSource Team
 */
public final class OnnxRerankerFactory implements ModelEngineFactory<OnnxRerankerConfig> {

  @Override
  public Single<ModelEngine> load(
    ModelLoadRequest<OnnxRerankerConfig> request,
    EngineServices services
  ) {
    // Model, tokenizer and optional config are resolved (downloaded when missing) first.
    return new OnnxModelResolver(services.downloader(), services.modelsDirectory())
      .resolveReranker(request)
      .observeOn(Schedulers.io())
      .map(EngineLinkage.checked(resolved -> create(resolved, services)));
  }

  /** Builds the engine from a request whose paths are local files. */
  ModelEngine create(ModelLoadRequest<OnnxRerankerConfig> request, EngineServices services) {
    OnnxRerankerConfig cfg = request.config();
    var resource = cfg.configJsonPath().isEmpty()
      ? new OnnxBertResource(Path.of(cfg.modelPath()), Path.of(cfg.tokenizerPath()))
      : new OnnxBertResource(
        Path.of(cfg.modelPath()),
        Path.of(cfg.tokenizerPath()),
        Path.of(cfg.configJsonPath())
      );

    Map<String, Object> onnxConfig = new HashMap<>();
    if (cfg.maxSequenceLength() > 0) onnxConfig.put("maxSequenceLength", cfg.maxSequenceLength());

    var bertConfig = new OnnxBertConfig(resource, services.maths(), onnxConfig);
    RerankScoring scoring = AbstractRerankerEngine.parseScoring(cfg.scoring());
    return new OnnxRerankerEngine(new OnnxBertRerankerModel(bertConfig, scoring), services.vertx());
  }
}
