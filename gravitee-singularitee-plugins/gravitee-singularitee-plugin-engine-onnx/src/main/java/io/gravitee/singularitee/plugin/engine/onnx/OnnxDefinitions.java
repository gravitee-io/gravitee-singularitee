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

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;
import java.util.List;

/**
 * The YAML shape of the ONNX engine blocks. Each {@code @JsonProperty} name is a key a
 * workspace may write; unknown keys are ignored.
 *
 * @author Rémi SULTAN (remi.sultan at graviteesource.com)
 * @author GraviteeSource Team
 */
public final class OnnxDefinitions {

  private OnnxDefinitions() {}

  /** The {@code onnx_classifier:} engine block (BERT-family sequence or token classifier). */
  @JsonIgnoreProperties(ignoreUnknown = true)
  public record OnnxClassifierDef(
    /** {@code model_path}: ONNX graph, repository-relative or local. */
    @JsonProperty("model_path") String modelPath,
    /** {@code tokenizer_path}: {@code tokenizer.json}, repository-relative or local. */
    @JsonProperty("tokenizer_path") String tokenizerPath,
    /** {@code config_json_path}: {@code config.json} carrying {@code id2label}. */
    @JsonProperty("config_json_path") String configJsonPath,
    /** {@code labels}: explicit label list overriding {@code id2label}. */
    @JsonProperty("labels") List<String> labels,
    /** {@code max_sequence_length}: truncation length in tokens. Zero = engine default. */
    @JsonProperty("max_sequence_length") int maxSequenceLength,
    /** {@code classifier_mode}: {@code SEQUENCE} (whole input, default) or {@code TOKEN} (spans / NER). */
    @JsonProperty("classifier_mode") String classifierMode
  ) {}

  /** The {@code onnx_embedding:} engine block. */
  @JsonIgnoreProperties(ignoreUnknown = true)
  public record OnnxEmbeddingDef(
    /** {@code model_path}: ONNX graph, repository-relative or local. */
    @JsonProperty("model_path") String modelPath,
    /** {@code tokenizer_path}: {@code tokenizer.json}, repository-relative or local. */
    @JsonProperty("tokenizer_path") String tokenizerPath,
    /** {@code config_json_path}: the model's {@code config.json}. */
    @JsonProperty("config_json_path") String configJsonPath,
    /** {@code max_sequence_length}: truncation length in tokens. Zero = engine default. */
    @JsonProperty("max_sequence_length") int maxSequenceLength,
    /** {@code pooling_mode}: {@code MEAN} (default) or {@code CLS}; follow the model card. */
    @JsonProperty("pooling_mode") String poolingMode,
    /** {@code normalize}: L2-normalise vectors. Default {@code false}. */
    @JsonProperty("normalize") boolean normalize
  ) {}

  /** The {@code onnx_reranker:} engine block (cross-encoder). */
  @JsonIgnoreProperties(ignoreUnknown = true)
  public record OnnxRerankerDef(
    /** {@code model_path}: ONNX graph, repository-relative or local. */
    @JsonProperty("model_path") String modelPath,
    /** {@code tokenizer_path}: {@code tokenizer.json}, repository-relative or local. */
    @JsonProperty("tokenizer_path") String tokenizerPath,
    /** {@code config_json_path}: the model's {@code config.json}. */
    @JsonProperty("config_json_path") String configJsonPath,
    /** {@code max_sequence_length}: truncation length for the query/document pair. Zero = engine default. */
    @JsonProperty("max_sequence_length") int maxSequenceLength,
    /** {@code scoring}: {@code SIGMOID}, {@code SOFTMAX} or {@code LOGIT}. Unset = auto-detect from the head. */
    @JsonProperty("scoring") String scoring
  ) {}
}
