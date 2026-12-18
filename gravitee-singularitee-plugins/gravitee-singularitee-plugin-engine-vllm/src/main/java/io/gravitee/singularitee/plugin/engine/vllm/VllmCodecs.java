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

import io.gravitee.singularitee.adapter.decision.DecisionBlocks;
import io.gravitee.singularitee.adapter.decision.DecisionPromptSource;
import io.gravitee.singularitee.engine.api.model.ModelBlocks;
import io.gravitee.singularitee.engine.api.model.ModelCodecContext;
import io.gravitee.singularitee.plugin.engine.vllm.VllmDefinitions.VllmDecisionDef;
import io.gravitee.singularitee.plugin.engine.vllm.VllmDefinitions.VllmDef;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * The codecs of the vLLM model types: each maps the YAML block named after its type to the
 * configuration its factory loads.
 *
 * @author Rémi SULTAN (remi.sultan at graviteesource.com)
 * @author GraviteeSource Team
 */
final class VllmCodecs {

  static final String VLLM = "vllm";
  static final String VLLM_DECISION = "vllm_decision";

  private VllmCodecs() {}

  /** {@code type: vllm}: the {@code vllm:} block. */
  static VllmTextGenConfig textGeneration(
    String modelId,
    Map<String, Object> blocks,
    ModelCodecContext ctx
  ) {
    VllmDef d = ModelBlocks.bind(blocks, VLLM, VllmDef.class);
    return d == null ? VllmTextGenConfig.getDefaultInstance() : toVllm(d);
  }

  /** {@code type: vllm_decision}: the {@code vllm_decision:} block. */
  static VllmDecisionConfig decision(
    String modelId,
    Map<String, Object> blocks,
    ModelCodecContext ctx
  ) {
    VllmDecisionDef d = ModelBlocks.bind(blocks, VLLM_DECISION, VllmDecisionDef.class);
    String family = d == null || d.family() == null ? "" : d.family().toLowerCase(Locale.ROOT);
    if (
      !List.of(
        "",
        "decision1",
        "decision2",
        "decision3",
        VllmDecisionConfig.FAMILY_CUSTOM
      ).contains(family)
    ) {
      throw new IllegalArgumentException(
        "vllm_decision.family must be decision1, decision2, decision3 or custom, got '" +
          d.family() +
          "'"
      );
    }
    if (d == null) {
      return VllmDecisionConfig.runtime(null, null, null, null, null, null, null, null, null, null);
    }
    if (family.equals(VllmDecisionConfig.FAMILY_CUSTOM)) {
      return withTemplate(custom(d), ctx);
    }
    rejectCustomKeys(d);
    return VllmDecisionConfig.runtime(
      family.isEmpty() ? null : family,
      d.revision(),
      d.device(),
      d.profile(),
      d.engine(),
      d.memoryBudgetGib(),
      d.threads(),
      d.cacheDir(),
      d.offline(),
      DecisionBlocks.classifier(VLLM_DECISION, d.asClassifier())
    );
  }

  private static VllmDecisionConfig custom(VllmDecisionDef d) {
    for (var key : List.of(
      Map.entry("revision", d.revision() != null),
      Map.entry("device", d.device() != null),
      Map.entry("profile", d.profile() != null),
      Map.entry("engine", d.engine() != null),
      Map.entry("memory_budget_gib", d.memoryBudgetGib() != null),
      Map.entry("threads", d.threads() != null),
      Map.entry("cache_dir", d.cacheDir() != null),
      Map.entry("offline", d.offline() != null)
    )) {
      if (key.getValue()) {
        throw new IllegalArgumentException(
          "vllm_decision." +
            key.getKey() +
            " is for the vllm-sr runtime; family: custom takes a vllm: engine block"
        );
      }
    }
    String template = d.prompt() != null ? d.prompt().template() : null;
    if (DecisionPromptSource.MODEL.equals(template)) {
      throw new IllegalArgumentException(
        "vllm_decision.prompt.template: a custom model has no decision template; use chat, none or a templates: id"
      );
    }
    if (d.vllm() != null && d.vllm().loraPath() != null && !d.vllm().loraPath().isBlank()) {
      throw new IllegalArgumentException("vllm_decision.vllm.lora_path is not supported");
    }
    return new VllmDecisionConfig(
      VllmDecisionConfig.FAMILY_CUSTOM,
      null,
      null,
      null,
      null,
      null,
      null,
      null,
      null,
      DecisionBlocks.classifier(VLLM_DECISION, d.asClassifier()),
      d.codes(),
      DecisionBlocks.reverse(VLLM_DECISION, d.debias()),
      template,
      "",
      d.prompt() != null ? d.prompt().prefill() : null,
      d.temperatures(),
      d.vllm() != null ? toVllm(d.vllm()) : VllmTextGenConfig.getDefaultInstance()
    );
  }

  private static void rejectCustomKeys(VllmDecisionDef d) {
    for (var key : List.of(
      Map.entry("codes", d.codes() != null),
      Map.entry("debias", d.debias() != null),
      Map.entry("prompt", d.prompt() != null),
      Map.entry("temperatures", d.temperatures() != null),
      Map.entry("vllm", d.vllm() != null)
    )) {
      if (key.getValue()) {
        throw new IllegalArgumentException(
          "vllm_decision." + key.getKey() + " is for family: custom"
        );
      }
    }
  }

  /**
   * Materialises a custom model's {@code prompt.template} when it names a {@code templates:}
   * entry rather than one of the built-in sources, so the engine never sees the id.
   */
  private static VllmDecisionConfig withTemplate(VllmDecisionConfig config, ModelCodecContext ctx) {
    String source = config.promptSource();
    if (List.of(DecisionPromptSource.CHAT, DecisionPromptSource.NONE).contains(source)) {
      return config;
    }
    String content = ctx.template(source);
    if (content == null) {
      throw new IllegalArgumentException(
        "vllm_decision.prompt.template '" + source + "' is neither chat, none nor a templates: id"
      );
    }
    return config.withTemplate(content);
  }

  /** The {@code vllm:} engine block as engine configuration. */
  private static VllmTextGenConfig toVllm(VllmDef d) {
    var b = VllmTextGenConfig.newBuilder();
    if (d.dtype() != null && !d.dtype().isBlank()) b.setDtype(d.dtype());
    if (d.maxModelLen() > 0) b.setMaxModelLen(d.maxModelLen());
    if (d.maxNumSeqs() > 0) b.setMaxNumSeqs(d.maxNumSeqs());
    if (d.gpuMemoryUtilization() > 0) b.setGpuMemoryUtilization(d.gpuMemoryUtilization());
    if (d.maxNumBatchedTokens() > 0) b.setMaxNumBatchedTokens(d.maxNumBatchedTokens());
    b.setEnforceEager(d.enforceEager());
    b.setTrustRemoteCode(d.trustRemoteCode());
    if (d.quantization() != null && !d.quantization().isBlank()) b.setQuantization(
      d.quantization()
    );
    if (d.seed() > 0) b.setSeed(d.seed());
    // `prompt_cache` is an alias for `enable_prefix_caching`; either enables it.
    // Left unset when the workspace mentions neither, so the engine keeps its own
    // default; an explicit false reaches the engine as a real disable.
    if (d.enablePrefixCaching() != null || d.promptCache() != null) {
      b.setEnablePrefixCaching(
        Boolean.TRUE.equals(d.enablePrefixCaching()) || Boolean.TRUE.equals(d.promptCache())
      );
    }
    b.setEnableChunkedPrefill(d.enableChunkedPrefill());
    if (d.kvCacheDtype() != null && !d.kvCacheDtype().isBlank()) b.setKvCacheDtype(
      d.kvCacheDtype()
    );
    b.setEnableLora(d.enableLora());
    if (d.maxLoras() > 0) b.setMaxLoras(d.maxLoras());
    if (d.maxLoraRank() > 0) b.setMaxLoraRank(d.maxLoraRank());
    if (d.loraRepo() != null && !d.loraRepo().isBlank()) b.setLoraRepo(d.loraRepo());
    if (d.loraPath() != null && !d.loraPath().isBlank()) b.setLoraPath(d.loraPath());
    if (d.loraName() != null && !d.loraName().isBlank()) b.setLoraName(d.loraName());
    if (d.enableSleepMode() != null) b.setEnableSleepMode(d.enableSleepMode());
    if (d.tensorParallelSize() > 0) b.setTensorParallelSize(d.tensorParallelSize());
    if (d.pipelineParallelSize() > 0) b.setPipelineParallelSize(d.pipelineParallelSize());
    if (
      d.distributedExecutorBackend() != null && !d.distributedExecutorBackend().isBlank()
    ) b.setDistributedExecutorBackend(d.distributedExecutorBackend());
    return b.build();
  }
}
