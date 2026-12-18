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

import io.gravitee.singularitee.adapter.decision.DecisionBlocks;
import io.gravitee.singularitee.adapter.decision.DecisionPromptSource;
import io.gravitee.singularitee.engine.api.model.ModelBlocks;
import io.gravitee.singularitee.engine.api.model.ModelCodecContext;
import io.gravitee.singularitee.plugin.engine.llamacpp.LlamaCppDefinitions.LlamaCppDecisionDef;
import io.gravitee.singularitee.plugin.engine.llamacpp.LlamaCppDefinitions.LlamaCppDef;
import io.gravitee.singularitee.plugin.engine.llamacpp.LlamaCppDefinitions.LlamaCppEmbeddingDef;
import io.gravitee.singularitee.plugin.engine.llamacpp.LlamaCppDefinitions.LlamaCppRerankerDef;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * The codecs of the llama.cpp model types: each maps the YAML blocks of a model entry to the
 * configuration its factory loads.
 *
 * @author Rémi SULTAN (remi.sultan at graviteesource.com)
 * @author GraviteeSource Team
 */
final class LlamaCppCodecs {

  static final String LLAMA_CPP = "llama_cpp";
  static final String LLAMA_CPP_EMBEDDING = "llama_cpp_embedding";
  static final String LLAMA_CPP_RERANKER = "llama_cpp_reranker";
  static final String LLAMA_CPP_DECISION = "llama_cpp_decision";

  private LlamaCppCodecs() {}

  /** {@code type: llama_cpp}: the {@code llama_cpp:} block. */
  static LlamaCppConfig textGeneration(
    String modelId,
    Map<String, Object> blocks,
    ModelCodecContext ctx
  ) {
    LlamaCppDef d = ModelBlocks.bind(blocks, LLAMA_CPP, LlamaCppDef.class);
    return d == null ? LlamaCppConfig.getDefaultInstance() : toLlamaCpp(d);
  }

  /**
   * {@code type: llama_cpp_embedding}: the {@code llama_cpp_embedding:} block, and the weights
   * file from {@code llama_cpp.path}.
   */
  static LlamaCppEmbeddingConfig embedding(
    String modelId,
    Map<String, Object> blocks,
    ModelCodecContext ctx
  ) {
    var b = LlamaCppEmbeddingConfig.newBuilder().setPath(weightsFile(blocks));
    LlamaCppEmbeddingDef d = ModelBlocks.bind(
      blocks,
      LLAMA_CPP_EMBEDDING,
      LlamaCppEmbeddingDef.class
    );
    if (d == null) return b.build();
    if (d.llamaCpp() != null) {
      b.setLlamaCppConfig(toEncoderLlamaCpp(d.llamaCpp()));
    }
    if (d.embeddingTemplate() != null && !d.embeddingTemplate().isBlank()) {
      b.setEmbeddingTemplate(d.embeddingTemplate());
    }
    return b.build();
  }

  /**
   * {@code type: llama_cpp_reranker}: the {@code llama_cpp_reranker:} block, and the weights
   * file from {@code llama_cpp.path}.
   */
  static LlamaCppRerankerConfig reranker(
    String modelId,
    Map<String, Object> blocks,
    ModelCodecContext ctx
  ) {
    var b = LlamaCppRerankerConfig.newBuilder().setPath(weightsFile(blocks));
    LlamaCppRerankerDef d = ModelBlocks.bind(blocks, LLAMA_CPP_RERANKER, LlamaCppRerankerDef.class);
    if (d == null) return b.build();
    if (d.llamaCpp() != null) {
      b.setLlamaCppConfig(toEncoderLlamaCpp(d.llamaCpp()));
    }
    if (d.scoring() != null && !d.scoring().isBlank()) b.setScoring(d.scoring());
    if (d.rerankTemplate() != null && !d.rerankTemplate().isBlank()) b.setRerankTemplate(
      d.rerankTemplate()
    );
    return b.build();
  }

  /** {@code type: llama_cpp_decision}: the {@code llama_cpp_decision:} block. */
  static LlamaCppDecisionConfig decision(
    String modelId,
    Map<String, Object> blocks,
    ModelCodecContext ctx
  ) {
    LlamaCppDecisionDef d = ModelBlocks.bind(blocks, LLAMA_CPP_DECISION, LlamaCppDecisionDef.class);
    if (d == null || d.path() == null || d.path().isBlank()) {
      throw new IllegalArgumentException("llama_cpp_decision.path is required");
    }
    String family = d.family() == null ? "auto" : d.family().toLowerCase(Locale.ROOT);
    if (!family.equals("auto") && !family.equals("custom")) {
      throw new IllegalArgumentException(
        "llama_cpp_decision.family must be auto or custom, got '" + d.family() + "'"
      );
    }
    boolean custom = family.equals("custom");
    boolean reverse = DecisionBlocks.reverse(LLAMA_CPP_DECISION, d.debias());
    if (reverse && !custom) {
      throw new IllegalArgumentException("llama_cpp_decision.debias is for family: custom");
    }
    var config = new LlamaCppDecisionConfig(
      d.path(),
      d.nCtx(),
      d.nBatch(),
      d.nSeqMax(),
      d.nParallel(),
      d.nGpuLayers(),
      d.nThreads(),
      d.nThreadsBatch(),
      d.loraPath(),
      custom,
      d.codes(),
      reverse,
      d.prompt() != null ? d.prompt().template() : null,
      "",
      d.prompt() != null ? d.prompt().prefill() : null,
      d.temperatures(),
      DecisionBlocks.classifier(LLAMA_CPP_DECISION, d.asClassifier())
    );
    if (DecisionPromptSource.CHAT.equals(config.promptSource()) && !custom) {
      throw new IllegalArgumentException(
        "llama_cpp_decision.prompt.template: chat is for family: custom"
      );
    }
    return withTemplate(config, ctx);
  }

  /**
   * Materialises {@code prompt.template} when it names a {@code templates:} entry rather than
   * one of the built-in sources, so the engine never sees the id.
   */
  private static LlamaCppDecisionConfig withTemplate(
    LlamaCppDecisionConfig config,
    ModelCodecContext ctx
  ) {
    String source = config.promptSource();
    if (
      List.of(
        DecisionPromptSource.MODEL,
        DecisionPromptSource.CHAT,
        DecisionPromptSource.NONE
      ).contains(source)
    ) {
      return config;
    }
    String content = ctx.template(source);
    if (content == null) {
      throw new IllegalArgumentException(
        "llama_cpp_decision.prompt.template '" +
          source +
          "' is neither model, chat, none nor a templates: id"
      );
    }
    return config.withTemplate(content);
  }

  /** The GGUF an encoder entry names in its {@code llama_cpp:} block; empty when it names none. */
  private static String weightsFile(Map<String, Object> blocks) {
    LlamaCppDef d = ModelBlocks.bind(blocks, LLAMA_CPP, LlamaCppDef.class);
    return d == null || d.path() == null ? "" : d.path();
  }

  private static LlamaCppConfig toLlamaCpp(LlamaCppDef d) {
    var b = encoderKeys(d);
    if (d.path() != null) b.setPath(d.path());
    b.setMtp(d.mtp());
    if (d.useMlock() != null) b.setUseMlock(d.useMlock());
    if (d.cacheTypeK() != null && !d.cacheTypeK().isBlank()) b.setCacheTypeK(d.cacheTypeK());
    if (d.cacheTypeV() != null && !d.cacheTypeV().isBlank()) b.setCacheTypeV(d.cacheTypeV());
    if (d.promptCache() != null) b.setPromptCache(d.promptCache());
    if (d.promptCacheMinTokens() > 0) b.setPromptCacheMinTokens(d.promptCacheMinTokens());
    if (d.eogRampStart() != null) b.setEogRampStart(d.eogRampStart());
    if (d.eogRampMaxBias() != null) b.setEogRampMaxBias(d.eogRampMaxBias());
    if (d.draftModel() != null && !d.draftModel().isBlank()) b.setDraftModel(d.draftModel());
    if (d.draftPath() != null && !d.draftPath().isBlank()) b.setDraftPath(d.draftPath());
    if (d.eagle3Model() != null && !d.eagle3Model().isBlank()) b.setEagle3Model(d.eagle3Model());
    if (d.eagle3Path() != null && !d.eagle3Path().isBlank()) b.setEagle3Path(d.eagle3Path());
    if (d.speculative() != null) {
      var s = d.speculative();
      var sb = LlamaCppSpeculativeConfig.newBuilder();
      if (s.nDraft() > 0) sb.setNDraft(s.nDraft());
      if (s.draftMin() > 0) sb.setDraftMin(s.draftMin());
      if (s.pMin() > 0) sb.setPMin(s.pMin());
      if (s.temperature() != null) sb.setTemperature(s.temperature());
      if (s.topK() > 0) sb.setTopK(s.topK());
      if (s.topP() != null) sb.setTopP(s.topP());
      if (s.seed() != null) sb.setSeed(s.seed());
      b.setSpeculative(sb);
    }
    return b.build();
  }

  /** The nested {@code llama_cpp:} block of an encoder: the keys an encoder reads. */
  private static LlamaCppConfig toEncoderLlamaCpp(LlamaCppDef d) {
    return encoderKeys(d).build();
  }

  private static LlamaCppConfig.Builder encoderKeys(LlamaCppDef d) {
    var b = LlamaCppConfig.newBuilder();
    if (d.nCtx() > 0) b.setNCtx(d.nCtx());
    if (d.nBatch() > 0) b.setNBatch(d.nBatch());
    if (d.nUbatch() > 0) b.setNUbatch(d.nUbatch());
    if (d.nSeqMax() > 0) b.setNSeqMax(d.nSeqMax());
    if (d.nGpuLayers() > 0) b.setNGpuLayers(d.nGpuLayers());
    if (d.nThreads() > 0) b.setNThreads(d.nThreads());
    if (d.nThreadsBatch() > 0) b.setNThreadsBatch(d.nThreadsBatch());
    if (d.poolingType() != null && !d.poolingType().isBlank()) b.setPoolingType(d.poolingType());
    if (d.attentionType() != null && !d.attentionType().isBlank()) b.setAttentionType(
      d.attentionType()
    );
    if (d.flashAttnType() != null && !d.flashAttnType().isBlank()) b.setFlashAttnType(
      d.flashAttnType()
    );
    if (d.offloadKqv() != null) b.setOffloadKqv(d.offloadKqv());
    if (d.loraPath() != null && !d.loraPath().isBlank()) b.setLoraPath(d.loraPath());
    if (d.mmprojPath() != null && !d.mmprojPath().isBlank()) b.setMmprojPath(d.mmprojPath());
    if (d.mediaMarker() != null && !d.mediaMarker().isBlank()) b.setMediaMarker(d.mediaMarker());
    return b;
  }
}
