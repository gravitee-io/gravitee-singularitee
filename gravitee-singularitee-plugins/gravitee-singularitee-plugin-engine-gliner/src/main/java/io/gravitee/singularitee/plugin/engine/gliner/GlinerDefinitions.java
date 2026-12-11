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
package io.gravitee.singularitee.plugin.engine.gliner;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;
import io.gravitee.singularitee.adapter.decision.DecisionBlocks.DecisionClassifierDef;
import java.util.List;

/**
 * The YAML shape of the GLiNER engine blocks. Each {@code @JsonProperty} name is a key a
 * workspace may write; unknown keys are ignored.
 *
 * @author Rémi SULTAN (remi.sultan at graviteesource.com)
 * @author GraviteeSource Team
 */
public final class GlinerDefinitions {

  private GlinerDefinitions() {}

  /** One zero-shot label of a {@code gliner_classifier}. */
  @JsonIgnoreProperties(ignoreUnknown = true)
  public record LabelDef(
    /** {@code name}: label returned in results. */
    @JsonProperty("name") String name,
    /** {@code description}: natural-language gloss the model matches against. */
    @JsonProperty("description") String description
  ) {}

  /** The {@code gliner_classifier:} engine block (zero-shot sequence classification). */
  @JsonIgnoreProperties(ignoreUnknown = true)
  public record GlinerClassifierDef(
    /** {@code model_dir}: directory holding the ONNX export and tokenizer. */
    @JsonProperty("model_dir") String modelDir,
    /** {@code labels}: candidate labels; requests may override them. */
    @JsonProperty("labels") List<LabelDef> labels,
    /** {@code threshold}: minimum score for a label to be reported. Zero = engine default. */
    @JsonProperty("threshold") float threshold,
    /** {@code variant}: runtime variant subfolder ({@code onnx}, {@code onnx_fp16}, ...). */
    @JsonProperty("variant") String variant,
    /** {@code token_cap}: maximum tokens per chunk, sent when positive. */
    @JsonProperty("token_cap") int tokenCap
  ) {}

  /** The {@code gliner_decision:} engine block (typed questions on a GLiNER2 classifier). */
  @JsonIgnoreProperties(ignoreUnknown = true)
  public record GlinerDecisionDef(
    /** {@code model_dir}: local bundle directory; unset, the bundle is downloaded from {@code name}. */
    @JsonProperty("model_dir") String modelDir,
    /** {@code variant}: ONNX variant folder, or the GGUF quantisation of a llama.cpp bundle. */
    @JsonProperty("variant") String variant,
    /** {@code as_classifier}: also publish the model as a classifier. */
    @JsonProperty("as_classifier") DecisionClassifierDef asClassifier
  ) {}

  /** One entity type of a {@code gliner_ner} model. */
  @JsonIgnoreProperties(ignoreUnknown = true)
  public record EntityDef(
    /** {@code name}: entity label returned on each span. */
    @JsonProperty("name") String name,
    /** {@code description}: natural-language gloss the model matches against. */
    @JsonProperty("description") String description
  ) {}

  /** The {@code gliner_ner:} engine block (zero-shot span extraction). */
  @JsonIgnoreProperties(ignoreUnknown = true)
  public record GlinerNerDef(
    /** {@code model_dir}: directory holding the ONNX export and tokenizer. */
    @JsonProperty("model_dir") String modelDir,
    /** {@code entities}: entity types to extract. */
    @JsonProperty("entities") List<EntityDef> entities,
    /** {@code threshold}: minimum span score. Zero = engine default. */
    @JsonProperty("threshold") float threshold,
    /** {@code variant}: runtime variant subfolder ({@code onnx}, {@code onnx_fp16}, ...). */
    @JsonProperty("variant") String variant,
    /** {@code token_cap}: maximum tokens per chunk, sent when positive. */
    @JsonProperty("token_cap") int tokenCap
  ) {}
}
