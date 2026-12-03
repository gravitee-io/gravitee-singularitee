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
package io.gravitee.singularitee.inference.llama.cpp.encoder;

import io.gravitee.singularitee.inference.api.ClientFacingException;

/**
 * Input length limit for a pooled llama.cpp decode.
 *
 * <p>An encoder input goes to llama.cpp as one batch. llama.cpp asserts that a batch fits
 * {@code n_batch} and {@code n_ubatch}, and that every position has a row in the model's position
 * embeddings ({@code n_ctx_train} rows for absolute-position encoders such as BERT). A failed assert
 * aborts the whole process instead of returning an error, so an oversized input must be refused
 * before it reaches the native call.
 * Kept apart from {@link LlamaCppInference}, whose static initializer loads the native backend.
 *
 * @author GraviteeSource Team
 */
final class EncoderInputLimit {

  private EncoderInputLimit() {}

  /**
   * The most tokens one input may hold: the smallest of the context's effective {@code n_batch} and
   * {@code n_ubatch} and the model's training context {@code nCtxTrain} (ignored when the GGUF does
   * not declare one). llama.cpp already caps {@code n_batch} at {@code n_ctx} for causal models; a
   * batch that only overflows the KV cache makes decode return an error, not abort.
   */
  static int maxInputTokens(int nBatch, int nUBatch, int nCtxTrain) {
    int limit = Math.min(nBatch, nUBatch);
    return nCtxTrain > 0 ? Math.min(limit, nCtxTrain) : limit;
  }

  /** Refuses, as a client error, an input of {@code tokens} tokens over {@code limit}. */
  static void check(int tokens, int limit) {
    if (tokens > limit) {
      throw ClientFacingException.invalid(
        "Input is " + tokens + " tokens, more than the " + limit + " this model accepts"
      );
    }
  }
}
