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

import io.gravitee.llama.cpp.ConversationState;
import io.gravitee.singularitee.adapter.textgen.AbstractTextGenEngine;
import io.gravitee.singularitee.engine.api.Modalities;
import io.gravitee.singularitee.engine.api.ModelEngineType;
import io.gravitee.singularitee.engine.api.TextGenEngine;
import io.gravitee.singularitee.engine.api.TextGenRequest;
import io.gravitee.singularitee.inference.api.template.ChatTemplateRenderer;
import io.gravitee.singularitee.inference.api.textgen.StructuredOutput;
import io.gravitee.singularitee.inference.api.textgen.UnsupportedStructuredOutputException;
import io.gravitee.singularitee.inference.llama.cpp.BatchEngine;
import io.gravitee.singularitee.inference.llama.cpp.ModelConfig;
import io.gravitee.singularitee.inference.llama.cpp.Request;
import io.gravitee.singularitee.inference.llama.cpp.grammar.GbnfCompiler;
import java.util.List;

/**
 * {@link TextGenEngine} backed by a llama.cpp {@link BatchEngine}.
 *
 * <p>This class and {@link LlamaCppEngineFactory} are the <strong>only</strong> places in the
 * project that may import {@code gravitee-inference-llama-cpp} types.
 *
 * @author Rémi SULTAN (remi.sultan at graviteesource.com)
 * @author GraviteeSource Team
 */
public final class LlamaCppTextGenEngine
  extends AbstractTextGenEngine<ModelConfig, Request, ConversationState> {

  private final BatchEngine delegate;
  private final int nCtx;

  LlamaCppTextGenEngine(ModelConfig modelConfig, ChatTemplateRenderer renderer) {
    // config.nCtx() is the per-sequence window; the runtime guard measures one sequence, so use it directly.
    this(new BatchEngine(modelConfig), modelConfig.nCtx(), renderer);
  }

  private LlamaCppTextGenEngine(BatchEngine delegate, int nCtx, ChatTemplateRenderer renderer) {
    super(delegate, renderer);
    this.delegate = delegate;
    this.nCtx = nCtx;
  }

  @Override
  public int contextSize() {
    return nCtx;
  }

  @Override
  public String chatTemplateString() {
    return delegate.chatTemplateString();
  }

  @Override
  public List<String> specialTokenTexts() {
    return delegate.specialTokenTexts();
  }

  /**
   * The marker the model's own mtmd context expects (from {@code mtmd_get_marker}). Prompts are
   * rendered from message text, which carries no media placeholder, so the renderer (this engine on
   * the direct-model path, the infer step in a pipeline) inserts it once per attachment; otherwise
   * {@code mtmd_tokenize} fails with markers 0 != bitmaps N.
   */
  @Override
  public String mediaMarker() {
    return delegate.isMultimodal() ? delegate.mediaMarker() : null;
  }

  /**
   * Reports what the loaded {@code mmproj} projector can actually decode. A model
   * with no projector reads text alone; one with a projector reads text plus
   * whatever {@code mtmd} says it supports, which is how a VLM is told from an ALM
   * without guessing from the model name.
   */
  @Override
  public List<String> inputModalities() {
    return Modalities.of(delegate.supportsVision(), delegate.supportsAudio());
  }

  @Override
  public int countTokens(String text) {
    return delegate.countTokens(text);
  }

  @Override
  public String bosToken() {
    return delegate.bosToken();
  }

  @Override
  public String eosToken() {
    return delegate.eosToken();
  }

  @Override
  protected Request toEngineRequest(TextGenRequest request) {
    return new Request(
      request.prompt(),
      toChatMessages(request.messages()),
      request.maxTokens(),
      request.temperature(),
      request.topP(),
      request.presencePenalty(),
      request.frequencyPenalty(),
      request.stop() == null || request.stop().isEmpty() ? null : request.stop(),
      request.seed(),
      toLibraryTagConfig(request.reasoningTags()),
      toLibraryTagConfig(request.toolCallTags()),
      request.topLogprobs(),
      request.structuredOutput()
    );
  }

  /**
   * Refused here, before the sequence is admitted, so the caller gets a request error rather than a
   * failed stream. {@link io.gravitee.singularitee.inference.llama.cpp.Model} guards the same case
   * again when it builds the sampler, which the normal path never reaches.
   */
  @Override
  public void checkStructuredOutput(StructuredOutput format) {
    if (delegate.isSpeculative()) {
      throw new UnsupportedStructuredOutputException(
        "structured output is not supported on a model loaded with speculative decoding"
      );
    }
    GbnfCompiler.compile(format);
  }
}
