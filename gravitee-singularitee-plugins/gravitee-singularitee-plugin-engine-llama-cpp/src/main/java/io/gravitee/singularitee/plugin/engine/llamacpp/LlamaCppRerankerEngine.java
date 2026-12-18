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

import io.gravitee.singularitee.adapter.reranker.AbstractRerankerEngine;
import io.gravitee.singularitee.engine.api.RerankerEngine;
import io.gravitee.singularitee.inference.llama.cpp.encoder.LlamaCppRerankerModel;
import io.vertx.rxjava3.core.Vertx;

/**
 * {@link RerankerEngine} backed by a llama.cpp cross-encoder reranker model (GGUF).
 *
 * <p>Supports both encoder-family (BGE-reranker) and decoder-family
 * (Qwen3-Reranker) architectures. The scoring mode (SIGMOID / SOFTMAX / LOGIT)
 * and any prompt template are configured at factory time via
 * {@link LlamaCppRerankerFactory}.
 *
 * <p>All scoring/sorting/topK logic lives in {@link AbstractRerankerEngine}; this
 * class only binds the llama.cpp delegate type.
 *
 * <p>This class and {@link LlamaCppRerankerFactory} are the <strong>only</strong>
 * files permitted to import {@code gravitee-inference-llama-cpp} reranker types.
 *
 * @author Rémi SULTAN (remi.sultan at graviteesource.com)
 * @author GraviteeSource Team
 */
public final class LlamaCppRerankerEngine extends AbstractRerankerEngine<LlamaCppRerankerModel> {

  LlamaCppRerankerEngine(LlamaCppRerankerModel delegate, Vertx vertx) {
    super(delegate, vertx);
  }
}
