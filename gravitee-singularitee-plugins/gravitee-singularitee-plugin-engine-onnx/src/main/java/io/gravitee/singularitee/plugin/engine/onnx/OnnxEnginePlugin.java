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

import ai.djl.huggingface.tokenizers.jni.LibUtils;
import io.gravitee.singularitee.plugin.api.EnginePlugin;
import io.gravitee.singularitee.plugin.api.EngineServices;
import io.gravitee.singularitee.plugin.api.ModelTypeProvider;
import java.util.List;

/**
 * The ONNX Runtime engine: BERT-family classifiers, embedders and rerankers.
 *
 * @author Rémi SULTAN (remi.sultan at graviteesource.com)
 * @author GraviteeSource Team
 */
public final class OnnxEnginePlugin implements EnginePlugin {

  /**
   * Loads the tokenizer native library here, while the thread context class loader is this
   * plugin's: the library finds its platform descriptor through the context class loader,
   * once for the process, and models load on threads whose context is the platform's.
   */
  @Override
  public void initialize(EngineServices services) {
    LibUtils.checkStatus();
  }

  @Override
  public List<ModelTypeProvider<?>> modelTypes() {
    return List.of(
      new ModelTypeProvider<>(
        OnnxCodecs.ONNX_CLASSIFIER,
        OnnxCodecs::classifier,
        new OnnxClassifierFactory()
      ),
      new ModelTypeProvider<>(
        OnnxCodecs.ONNX_EMBEDDING,
        OnnxCodecs::embedding,
        new OnnxEmbeddingFactory()
      ),
      new ModelTypeProvider<>(
        OnnxCodecs.ONNX_RERANKER,
        OnnxCodecs::reranker,
        new OnnxRerankerFactory()
      )
    );
  }
}
