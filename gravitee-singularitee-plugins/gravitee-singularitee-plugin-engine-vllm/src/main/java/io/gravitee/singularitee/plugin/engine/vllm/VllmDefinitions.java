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
package io.gravitee.singularitee.plugin.engine.vllm;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;
import io.gravitee.singularitee.adapter.decision.DecisionBlocks.DecisionClassifierDef;
import io.gravitee.singularitee.adapter.decision.DecisionBlocks.DecisionPromptDef;
import java.util.List;
import java.util.Map;

/**
 * The YAML shape of the vLLM engine blocks. Each {@code @JsonProperty} name is a key a
 * workspace may write; unknown keys are ignored.
 *
 * @author Rémi SULTAN (remi.sultan at graviteesource.com)
 * @author GraviteeSource Team
 */
public final class VllmDefinitions {

  private VllmDefinitions() {}

  /**
   * The {@code vllm:} engine block.
   *
   * <p>Numeric zero and empty string leave the engine default in place.
   */
  @JsonIgnoreProperties(ignoreUnknown = true)
  public record VllmDef(
    /** {@code dtype}: weight dtype ({@code auto}, {@code bfloat16}, ...). */
    @JsonProperty("dtype") String dtype,
    /** {@code max_model_len}: context window in tokens. */
    @JsonProperty("max_model_len") int maxModelLen,
    /** {@code max_num_seqs}: concurrent sequences. */
    @JsonProperty("max_num_seqs") int maxNumSeqs,
    /** {@code gpu_memory_utilization}: fraction of GPU memory vLLM may claim. */
    @JsonProperty("gpu_memory_utilization") double gpuMemoryUtilization,
    /** {@code max_num_batched_tokens}: tokens per scheduler step. */
    @JsonProperty("max_num_batched_tokens") int maxNumBatchedTokens,
    /** {@code enforce_eager}: disable CUDA graphs. Default {@code false}. */
    @JsonProperty("enforce_eager") boolean enforceEager,
    /** {@code trust_remote_code}: allow the checkpoint's custom Python code. Default {@code false}. */
    @JsonProperty("trust_remote_code") boolean trustRemoteCode,
    /** {@code quantization}: quantisation scheme name. */
    @JsonProperty("quantization") String quantization,
    /** {@code seed}: sampler seed. */
    @JsonProperty("seed") int seed,
    /**
     * {@code enable_prefix_caching}: vLLM native prefix cache. Boxed so an omitted key stays
     * distinct from an explicit {@code false}.
     */
    @JsonProperty("enable_prefix_caching") Boolean enablePrefixCaching,
    /** {@code enable_chunked_prefill}: chunked prefill scheduling. Default {@code false}. */
    @JsonProperty("enable_chunked_prefill") boolean enableChunkedPrefill,
    /** {@code kv_cache_dtype}: KV cache dtype ({@code auto}, {@code fp8}, ...). */
    @JsonProperty("kv_cache_dtype") String kvCacheDtype,
    /** {@code enable_lora}: accept per-request LoRA adapters. Default {@code false}. */
    @JsonProperty("enable_lora") boolean enableLora,
    /** {@code max_loras}: adapters resident at once. */
    @JsonProperty("max_loras") int maxLoras,
    /** {@code max_lora_rank}: highest adapter rank accepted. */
    @JsonProperty("max_lora_rank") int maxLoraRank,
    /** {@code enable_sleep_mode}: allow the engine to release GPU memory while idle. Unset = engine default. */
    @JsonProperty("enable_sleep_mode") Boolean enableSleepMode,
    /**
     * {@code tensor_parallel_size}: GPUs per model replica. Zero falls back to the server-wide
     * {@code ai.vllm.*} setting, then to vLLM's default.
     */
    @JsonProperty("tensor_parallel_size") int tensorParallelSize,
    /** {@code pipeline_parallel_size}: pipeline stages. Zero falls back like {@code tensor_parallel_size}. */
    @JsonProperty("pipeline_parallel_size") int pipelineParallelSize,
    /** {@code distributed_executor_backend}: {@code mp} or {@code ray}. Empty falls back like {@code tensor_parallel_size}. */
    @JsonProperty("distributed_executor_backend") String distributedExecutorBackend,
    /** {@code prompt_cache}: alias for {@code enable_prefix_caching}; either key enables the prefix cache. */
    @JsonProperty("prompt_cache") Boolean promptCache,
    /**
     * {@code lora_repo}: HuggingFace repository holding the default LoRA adapter. Empty means the model's
     * own repository ({@code name}).
     */
    @JsonProperty("lora_repo") String loraRepo,
    /**
     * {@code lora_path}: the adapter directory (PEFT {@code adapter_config.json} + weights), relative to
     * {@code lora_repo}, or an absolute local directory. Applied to every request that names no adapter.
     * Requires {@code enable_lora}.
     */
    @JsonProperty("lora_path") String loraPath,
    /** {@code lora_name}: the adapter's name inside vLLM. Default {@code default}. */
    @JsonProperty("lora_name") String loraName
  ) {}

  /**
   * The {@code vllm_decision:} engine block: a vLLM Semantic Router decision model, run in-process
   * by its own model runtime. The model is the entry's {@code name}: a built-in id such as
   * {@code vllm-sr/Decision-2.0-Kai-0.6B}, or a local package directory.
   */
  @JsonIgnoreProperties(ignoreUnknown = true)
  public record VllmDecisionDef(
    /**
     * {@code family}: {@code decision1}, {@code decision2} or {@code decision3} (vLLM Semantic Router models, run by
     * their own runtime), or {@code custom} (any causal model vLLM serves, scored on label codes).
     * Unset = read from a built-in id.
     */
    @JsonProperty("family") String family,
    /** {@code revision}: a Hub revision instead of the runtime's pin. */
    @JsonProperty("revision") String revision,
    /** {@code device}: {@code auto} (default), {@code cpu}, {@code cuda}, {@code cuda:1}, {@code mps}, {@code rocm}. */
    @JsonProperty("device") String device,
    /** {@code profile}: {@code exact} (default) or a faster profile the model enables. */
    @JsonProperty("profile") String profile,
    /** {@code engine}: {@code auto} (default), {@code native} or {@code onnxruntime}. */
    @JsonProperty("engine") String engine,
    /** {@code memory_budget_gib}: device memory the model may use. Unset = the runtime's choice. */
    @JsonProperty("memory_budget_gib") Double memoryBudgetGib,
    /** {@code threads}: CPU threads the runtime may use. Unset = the runtime's choice. */
    @JsonProperty("threads") Integer threads,
    /** {@code cache_dir}: where model files are downloaded. Unset = the server's models directory. */
    @JsonProperty("cache_dir") String cacheDir,
    /** {@code offline}: load from the cache only, without contacting the Hub. */
    @JsonProperty("offline") Boolean offline,
    /** {@code as_classifier}: a choice question that also publishes the model as a classifier. */
    @JsonProperty("as_classifier") DecisionClassifierDef asClassifier,
    /** {@code codes}: custom only, one single-token label code per option position. Unset = {@code A..Z}. */
    @JsonProperty("codes") List<String> codes,
    /** {@code debias}: custom only, {@code reverse} scores each choice in both option orders. Unset = {@code none}. */
    @JsonProperty("debias") String debias,
    /** {@code prompt}: custom only, where prompts come from ({@code chat}, {@code none} or a {@code templates:} id). */
    @JsonProperty("prompt") DecisionPromptDef prompt,
    /** {@code temperatures}: custom only, calibration temperatures keyed like {@code choice.3_5}. */
    @JsonProperty("temperatures") Map<String, Float> temperatures,
    /** {@code vllm}: custom only, the vLLM engine block, as for {@code type: vllm}. */
    @JsonProperty("vllm") VllmDef vllm
  ) {}
}
