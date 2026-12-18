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

import io.gravitee.singularitee.adapter.decision.DecisionClassifierQuestion;
import io.gravitee.singularitee.adapter.decision.DecisionPromptSource;
import java.util.List;
import java.util.Map;

/**
 * llama.cpp decision model configuration.
 *
 * <p>Plain configuration, never on the wire. Numeric zero means "engine default".
 *
 * @param path           the GGUF file: a name inside the repository, or a local path
 * @param nCtx           context size per decider
 * @param nBatch         batch size; for the hidden-state families also the longest prompt
 * @param nSeqMax        label families: sequences per decider, one of which holds the shared prefix
 * @param nParallel      deciders in the pool, each with its own context
 * @param nGpuLayers     layers offloaded to the GPU
 * @param nThreads       CPU threads to decode a single token
 * @param nThreadsBatch  CPU threads to decode several tokens at once
 * @param loraPath       LoRA adapter file, empty for none
 * @param custom         whether this is any causal model scored on {@link #codes}
 * @param codes          custom models: label codes, one per option position; empty for the default
 * @param reverse        custom models: score each choice in both option orders, averaged
 * @param promptSource   {@code model}, {@code chat}, {@code none} or {@code template}
 * @param promptTemplate the template source when {@code promptSource} is {@code template}
 * @param prefill        {@code chat} only: text appended after the generation prompt; empty for
 *                       the default
 * @param temperatures   overrides of the model's calibration temperatures
 * @param classifier     the question classifying asks, or {@code null} when the model is not
 *                       also published as a classifier
 */
public record LlamaCppDecisionConfig(
  String path,
  int nCtx,
  int nBatch,
  int nSeqMax,
  int nParallel,
  int nGpuLayers,
  int nThreads,
  int nThreadsBatch,
  String loraPath,
  boolean custom,
  List<String> codes,
  boolean reverse,
  String promptSource,
  String promptTemplate,
  String prefill,
  Map<String, Float> temperatures,
  DecisionClassifierQuestion classifier
) {
  public LlamaCppDecisionConfig {
    path = path == null ? "" : path;
    loraPath = loraPath == null ? "" : loraPath;
    codes = codes == null ? List.of() : List.copyOf(codes);
    promptSource = promptSource == null || promptSource.isBlank()
      ? (custom ? DecisionPromptSource.NONE : DecisionPromptSource.MODEL)
      : promptSource;
    promptTemplate = promptTemplate == null ? "" : promptTemplate;
    prefill = prefill == null ? "" : prefill;
    temperatures = temperatures == null ? Map.of() : Map.copyOf(temperatures);
  }

  /** Returns a copy whose prompt is the given workspace template. */
  public LlamaCppDecisionConfig withTemplate(String source) {
    return new LlamaCppDecisionConfig(
      path,
      nCtx,
      nBatch,
      nSeqMax,
      nParallel,
      nGpuLayers,
      nThreads,
      nThreadsBatch,
      loraPath,
      custom,
      codes,
      reverse,
      DecisionPromptSource.TEMPLATE,
      source,
      prefill,
      temperatures,
      classifier
    );
  }
}
