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

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;
import io.gravitee.singularitee.adapter.decision.DecisionBlocks.DecisionClassifierDef;
import io.gravitee.singularitee.adapter.decision.DecisionBlocks.DecisionPromptDef;
import java.util.List;
import java.util.Map;

/**
 * The YAML shape of the llama.cpp engine blocks. Each {@code @JsonProperty} name is a key a
 * workspace may write; unknown keys are ignored.
 *
 * @author Rémi SULTAN (remi.sultan at graviteesource.com)
 * @author GraviteeSource Team
 */
public final class LlamaCppDefinitions {

  private LlamaCppDefinitions() {}

  /**
   * The {@code llama_cpp:} engine block.
   *
   * <p>Numeric zero and empty string leave the engine default in place. Boxed booleans
   * distinguish "unset" from an explicit {@code false}.
   */
  @JsonIgnoreProperties(ignoreUnknown = true)
  public record LlamaCppDef(
    /** {@code path}: GGUF file name inside the repository, or a local file path. */
    @JsonProperty("path") String path,
    /** {@code n_ctx}: context window per sequence in tokens. Total KV is {@code n_ctx * n_seq_max}. */
    @JsonProperty("n_ctx") int nCtx,
    /** {@code n_batch}: logical batch size for prompt processing. */
    @JsonProperty("n_batch") int nBatch,
    /** {@code n_ubatch}: physical micro-batch size. */
    @JsonProperty("n_ubatch") int nUbatch,
    /** {@code n_seq_max}: concurrent sequences (slots). */
    @JsonProperty("n_seq_max") int nSeqMax,
    /** {@code n_gpu_layers}: layers offloaded to the GPU; a large value offloads all. */
    @JsonProperty("n_gpu_layers") int nGpuLayers,
    /** {@code n_threads}: CPU threads to decode a single token. Zero = llama.cpp default. */
    @JsonProperty("n_threads") int nThreads,
    /** {@code n_threads_batch}: CPU threads to decode several tokens at once. Zero = llama.cpp default. */
    @JsonProperty("n_threads_batch") int nThreadsBatch,
    /** {@code pooling_type}: llama.cpp pooling enum name ({@code MEAN}, {@code CLS}, {@code LAST}, {@code RANK}). */
    @JsonProperty("pooling_type") String poolingType,
    /** {@code attention_type}: llama.cpp attention enum name. */
    @JsonProperty("attention_type") String attentionType,
    /** {@code flash_attn_type}: llama.cpp flash-attention enum name ({@code AUTO}, {@code ENABLED}, {@code DISABLED}). */
    @JsonProperty("flash_attn_type") String flashAttnType,
    /** {@code offload_kqv}: keep the KV cache on the GPU. Unset = engine default. */
    @JsonProperty("offload_kqv") Boolean offloadKqv,
    /** {@code lora_path}: LoRA adapter applied at load. */
    @JsonProperty("lora_path") String loraPath,
    /** {@code mmproj_path}: multimodal projector file; enables image/audio input. */
    @JsonProperty("mmproj_path") String mmprojPath,
    /** {@code media_marker}: marker injected once per attachment. Unset = the mtmd default. */
    @JsonProperty("media_marker") String mediaMarker,
    /** {@code mtp}: enable multi-token prediction on models that ship a NextN head. Default {@code false}. */
    @JsonProperty("mtp") boolean mtp,
    /** {@code speculative}: draft-model speculative decoding parameters. */
    @JsonProperty("speculative") SpeculativeDef speculative,
    /** {@code use_mlock}: pin the weights in RAM. Unset = engine default. */
    @JsonProperty("use_mlock") Boolean useMlock,
    /** {@code cache_type_k}: KV cache key type (for example {@code q8_0}). */
    @JsonProperty("cache_type_k") String cacheTypeK,
    /** {@code cache_type_v}: KV cache value type; quantised values need flash attention. */
    @JsonProperty("cache_type_v") String cacheTypeV,
    /** {@code prompt_cache}: reuse the KV prefix across requests. Unset = engine default. */
    @JsonProperty("prompt_cache") Boolean promptCache,
    /** {@code prompt_cache_min_tokens}: shortest prefix worth caching. */
    @JsonProperty("prompt_cache_min_tokens") int promptCacheMinTokens,
    /** {@code eog_ramp_start}: fraction of {@code max_tokens} after which end-of-generation is biased up. Unset = disabled. */
    @JsonProperty("eog_ramp_start") Float eogRampStart,
    /** {@code eog_ramp_max_bias}: logit bias reached at the end of the ramp. */
    @JsonProperty("eog_ramp_max_bias") Float eogRampMaxBias,
    /** {@code draft_model}: HuggingFace repository of the speculative draft model. */
    @JsonProperty("draft_model") String draftModel,
    /** {@code draft_path}: GGUF file of the draft model. */
    @JsonProperty("draft_path") String draftPath,
    /** {@code eagle3_model}: HuggingFace repository of an EAGLE-3 draft head. */
    @JsonProperty("eagle3_model") String eagle3Model,
    /** {@code eagle3_path}: GGUF file of the EAGLE-3 draft head. */
    @JsonProperty("eagle3_path") String eagle3Path
  ) {}

  /** The {@code llama_cpp.speculative:} block. Zero leaves the engine default in place. */
  @JsonIgnoreProperties(ignoreUnknown = true)
  public record SpeculativeDef(
    /** {@code n_draft}: tokens drafted per step. */
    @JsonProperty("n_draft") int nDraft,
    /** {@code draft_min}: minimum draft length before verification. */
    @JsonProperty("draft_min") int draftMin,
    /** {@code p_min}: minimum draft token probability to keep drafting. */
    @JsonProperty("p_min") float pMin,
    /** {@code temperature}: draft sampling temperature. Unset = engine default. */
    @JsonProperty("temperature") Float temperature,
    /** {@code top_k}: draft top-k. */
    @JsonProperty("top_k") int topK,
    /** {@code top_p}: draft top-p. Unset = engine default. */
    @JsonProperty("top_p") Float topP,
    /** {@code seed}: draft sampler seed. Unset = engine default. */
    @JsonProperty("seed") Long seed
  ) {}

  /**
   * The {@code llama_cpp_embedding:} engine block.
   *
   * <p>Wraps a {@link LlamaCppDef} for engine parameters plus an optional prompt template for
   * instruction-aware models such as Qwen3-Embedding.
   */
  @JsonIgnoreProperties(ignoreUnknown = true)
  public record LlamaCppEmbeddingDef(
    /** {@code llama_cpp}: nested engine block; {@code pooling_type} selects the pooling. */
    @JsonProperty("llama_cpp") LlamaCppDef llamaCpp,
    /**
     * {@code embedding_template}: wraps the raw text before tokenisation, with {@code {text}}
     * as the placeholder. Leave unset for models that accept plain text.
     */
    @JsonProperty("embedding_template") String embeddingTemplate
  ) {}

  /**
   * The {@code llama_cpp_reranker:} engine block (cross-encoder).
   *
   * <p>The GGUF must export a classifier head and the nested block must set
   * {@code pooling_type: RANK}.
   */
  @JsonIgnoreProperties(ignoreUnknown = true)
  public record LlamaCppRerankerDef(
    /** {@code llama_cpp}: nested engine block. */
    @JsonProperty("llama_cpp") LlamaCppDef llamaCpp,
    /**
     * {@code scoring}: {@code SIGMOID} (1-logit heads), {@code SOFTMAX} (2-class heads) or
     * {@code LOGIT} (raw score). Unset = auto-detect.
     */
    @JsonProperty("scoring") String scoring,
    /**
     * {@code rerank_template}: prompt for chat-style rerankers, with {@code {query}} and
     * {@code {document}} placeholders. Unset = plain concatenation (BERT-family models).
     */
    @JsonProperty("rerank_template") String rerankTemplate
  ) {}

  /**
   * The {@code llama_cpp_decision:} engine block: a decision model answering typed questions in
   * one forward pass.
   *
   * <p>A native decision GGUF declares its family in its metadata; {@code family: custom} turns
   * any causal model into one, scored on the label {@code codes}.
   */
  @JsonIgnoreProperties(ignoreUnknown = true)
  public record LlamaCppDecisionDef(
    /** {@code path}: GGUF file name inside the repository, or a local file path. */
    @JsonProperty("path") String path,
    /** {@code family}: {@code auto} (read from the model, default) or {@code custom}. */
    @JsonProperty("family") String family,
    /** {@code codes}: custom only, one single-token label code per option position. Unset = {@code A..Z}. */
    @JsonProperty("codes") List<String> codes,
    /** {@code debias}: custom only, {@code reverse} scores each choice in both option orders. Unset = {@code none}. */
    @JsonProperty("debias") String debias,
    /** {@code prompt}: where prompts come from. */
    @JsonProperty("prompt") DecisionPromptDef prompt,
    /** {@code temperatures}: overrides of the model's calibration temperatures, same keys. */
    @JsonProperty("temperatures") Map<String, Float> temperatures,
    /** {@code n_ctx}: context size per decider. Zero = 8192. */
    @JsonProperty("n_ctx") int nCtx,
    /** {@code n_batch}: batch size; laya, kev and clef prompts must fit in one. Zero = family default. */
    @JsonProperty("n_batch") int nBatch,
    /** {@code n_seq_max}: label families, sequences per decider (one holds the shared prefix). Zero = 8. */
    @JsonProperty("n_seq_max") int nSeqMax,
    /** {@code n_parallel}: deciders in the pool, each with its own context. Zero = 1. */
    @JsonProperty("n_parallel") int nParallel,
    /** {@code n_gpu_layers}: layers offloaded to the GPU. Zero = all. */
    @JsonProperty("n_gpu_layers") int nGpuLayers,
    /** {@code n_threads}: CPU threads to decode a single token. Zero = llama.cpp default. */
    @JsonProperty("n_threads") int nThreads,
    /** {@code n_threads_batch}: CPU threads to decode several tokens at once. Zero = llama.cpp default. */
    @JsonProperty("n_threads_batch") int nThreadsBatch,
    /** {@code lora_path}: LoRA adapter file in the same repository, attached to every decider. */
    @JsonProperty("lora_path") String loraPath,
    /** {@code as_classifier}: a choice question that also publishes the model as a classifier. */
    @JsonProperty("as_classifier") DecisionClassifierDef asClassifier
  ) {}
}
