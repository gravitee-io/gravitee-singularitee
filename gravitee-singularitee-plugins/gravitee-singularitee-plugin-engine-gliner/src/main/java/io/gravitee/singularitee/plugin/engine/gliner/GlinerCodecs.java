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

import io.gravitee.singularitee.adapter.decision.DecisionBlocks;
import io.gravitee.singularitee.engine.api.model.ModelBlocks;
import io.gravitee.singularitee.engine.api.model.ModelCodecContext;
import io.gravitee.singularitee.plugin.engine.gliner.GlinerDefinitions.GlinerClassifierDef;
import io.gravitee.singularitee.plugin.engine.gliner.GlinerDefinitions.GlinerDecisionDef;
import io.gravitee.singularitee.plugin.engine.gliner.GlinerDefinitions.GlinerNerDef;
import java.util.Map;

/**
 * The codecs of the GLiNER model types: each maps the YAML block named after its type to the
 * configuration its factory loads.
 *
 * @author Rémi SULTAN (remi.sultan at graviteesource.com)
 * @author GraviteeSource Team
 */
final class GlinerCodecs {

  static final String GLINER_CLASSIFIER = "gliner_classifier";
  static final String GLINER_NER = "gliner_ner";
  static final String GLINER_DECISION = "gliner_decision";

  private GlinerCodecs() {}

  /** {@code type: gliner_classifier}. */
  static GlinerClassifierConfig classifier(
    String modelId,
    Map<String, Object> blocks,
    ModelCodecContext ctx
  ) {
    GlinerClassifierDef d = ModelBlocks.bind(blocks, GLINER_CLASSIFIER, GlinerClassifierDef.class);
    if (d == null) return GlinerClassifierConfig.getDefaultInstance();
    var b = GlinerClassifierConfig.newBuilder();
    if (d.modelDir() != null && !d.modelDir().isBlank()) b.setModelDir(d.modelDir());
    if (d.labels() != null) {
      for (var label : d.labels()) {
        var lb = GlinerLabelDef.newBuilder().setName(label.name());
        if (label.description() != null && !label.description().isBlank()) lb.setDescription(
          label.description()
        );
        b.addLabels(lb.build());
      }
    }
    if (d.threshold() > 0) b.setThreshold(d.threshold());
    if (d.variant() != null && !d.variant().isBlank()) b.setVariant(d.variant());
    if (d.tokenCap() > 0) b.setTokenCap(d.tokenCap());
    return b.build();
  }

  /** {@code type: gliner_ner}. */
  static GlinerNerConfig ner(String modelId, Map<String, Object> blocks, ModelCodecContext ctx) {
    GlinerNerDef d = ModelBlocks.bind(blocks, GLINER_NER, GlinerNerDef.class);
    if (d == null) return GlinerNerConfig.getDefaultInstance();
    var b = GlinerNerConfig.newBuilder();
    if (d.modelDir() != null && !d.modelDir().isBlank()) b.setModelDir(d.modelDir());
    if (d.entities() != null) {
      for (var e : d.entities()) {
        var eb = GlinerEntityDef.newBuilder().setName(e.name());
        if (e.description() != null && !e.description().isBlank()) eb.setDescription(
          e.description()
        );
        b.addEntities(eb.build());
      }
    }
    if (d.threshold() > 0) b.setThreshold(d.threshold());
    if (d.variant() != null && !d.variant().isBlank()) b.setVariant(d.variant());
    if (d.tokenCap() > 0) b.setTokenCap(d.tokenCap());
    return b.build();
  }

  /** {@code type: gliner_decision}. */
  static GlinerDecisionConfig decision(
    String modelId,
    Map<String, Object> blocks,
    ModelCodecContext ctx
  ) {
    GlinerDecisionDef d = ModelBlocks.bind(blocks, GLINER_DECISION, GlinerDecisionDef.class);
    return d == null
      ? new GlinerDecisionConfig(null, null, null)
      : new GlinerDecisionConfig(
        d.modelDir(),
        d.variant(),
        DecisionBlocks.classifier(GLINER_DECISION, d.asClassifier())
      );
  }
}
