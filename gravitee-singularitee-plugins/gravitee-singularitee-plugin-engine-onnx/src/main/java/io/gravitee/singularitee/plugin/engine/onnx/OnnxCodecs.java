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

import io.gravitee.singularitee.engine.api.model.ModelBlocks;
import io.gravitee.singularitee.engine.api.model.ModelCodecContext;
import io.gravitee.singularitee.plugin.engine.onnx.OnnxDefinitions.OnnxClassifierDef;
import io.gravitee.singularitee.plugin.engine.onnx.OnnxDefinitions.OnnxEmbeddingDef;
import io.gravitee.singularitee.plugin.engine.onnx.OnnxDefinitions.OnnxRerankerDef;
import java.util.Map;

/**
 * The codecs of the ONNX model types: each maps the YAML block named after its type to the
 * configuration its factory loads.
 *
 * @author Rémi SULTAN (remi.sultan at graviteesource.com)
 * @author GraviteeSource Team
 */
final class OnnxCodecs {

  static final String ONNX_CLASSIFIER = "onnx_classifier";
  static final String ONNX_EMBEDDING = "onnx_embedding";
  static final String ONNX_RERANKER = "onnx_reranker";

  private OnnxCodecs() {}

  /** {@code type: onnx_classifier}. */
  static OnnxClassifierConfig classifier(
    String modelId,
    Map<String, Object> blocks,
    ModelCodecContext ctx
  ) {
    OnnxClassifierDef d = ModelBlocks.bind(blocks, ONNX_CLASSIFIER, OnnxClassifierDef.class);
    if (d == null) return OnnxClassifierConfig.getDefaultInstance();
    var b = OnnxClassifierConfig.newBuilder();
    if (d.modelPath() != null) b.setModelPath(d.modelPath());
    if (d.tokenizerPath() != null) b.setTokenizerPath(d.tokenizerPath());
    if (d.configJsonPath() != null && !d.configJsonPath().isBlank()) b.setConfigJsonPath(
      d.configJsonPath()
    );
    if (d.labels() != null) b.addAllLabels(d.labels());
    if (d.maxSequenceLength() > 0) b.setMaxSequenceLength(d.maxSequenceLength());
    if (d.classifierMode() != null && !d.classifierMode().isBlank()) b.setClassifierMode(
      d.classifierMode()
    );
    return b.build();
  }

  /** {@code type: onnx_embedding}. */
  static OnnxEmbeddingConfig embedding(
    String modelId,
    Map<String, Object> blocks,
    ModelCodecContext ctx
  ) {
    OnnxEmbeddingDef d = ModelBlocks.bind(blocks, ONNX_EMBEDDING, OnnxEmbeddingDef.class);
    if (d == null) return OnnxEmbeddingConfig.getDefaultInstance();
    var b = OnnxEmbeddingConfig.newBuilder();
    if (d.modelPath() != null) b.setModelPath(d.modelPath());
    if (d.tokenizerPath() != null) b.setTokenizerPath(d.tokenizerPath());
    if (d.configJsonPath() != null && !d.configJsonPath().isBlank()) b.setConfigJsonPath(
      d.configJsonPath()
    );
    if (d.maxSequenceLength() > 0) b.setMaxSequenceLength(d.maxSequenceLength());
    if (d.poolingMode() != null && !d.poolingMode().isBlank()) b.setPoolingMode(d.poolingMode());
    b.setNormalize(d.normalize());
    return b.build();
  }

  /** {@code type: onnx_reranker}. */
  static OnnxRerankerConfig reranker(
    String modelId,
    Map<String, Object> blocks,
    ModelCodecContext ctx
  ) {
    OnnxRerankerDef d = ModelBlocks.bind(blocks, ONNX_RERANKER, OnnxRerankerDef.class);
    if (d == null) return OnnxRerankerConfig.getDefaultInstance();
    var b = OnnxRerankerConfig.newBuilder();
    if (d.modelPath() != null) b.setModelPath(d.modelPath());
    if (d.tokenizerPath() != null) b.setTokenizerPath(d.tokenizerPath());
    if (d.configJsonPath() != null && !d.configJsonPath().isBlank()) b.setConfigJsonPath(
      d.configJsonPath()
    );
    if (d.maxSequenceLength() > 0) b.setMaxSequenceLength(d.maxSequenceLength());
    if (d.scoring() != null && !d.scoring().isBlank()) b.setScoring(d.scoring());
    return b.build();
  }
}
