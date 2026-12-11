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

import io.gravitee.lab.gliner4j.arch.Architecture;
import io.gravitee.lab.gliner4j.arch.ModelArchitectures;
import io.gravitee.singularitee.plugin.api.EnginePlugin;
import io.gravitee.singularitee.plugin.api.EngineServices;
import io.gravitee.singularitee.plugin.api.ModelTypeProvider;
import java.util.List;

/**
 * The GLiNER engine: zero-shot classification, span extraction and typed decisions on ONNX
 * or llama.cpp bundles.
 *
 * @author Rémi SULTAN (remi.sultan at graviteesource.com)
 * @author GraviteeSource Team
 */
public final class GlinerEnginePlugin implements EnginePlugin {

  /**
   * Resolves the architecture registry here, while the thread context class loader is this
   * plugin's: the registry discovers the llama.cpp architectures through the context class
   * loader, once for the process, and models load on threads whose context is the platform's.
   */
  @Override
  public void initialize(EngineServices services) {
    ModelArchitectures.forId(Architecture.GLINER2);
  }

  @Override
  public List<ModelTypeProvider<?>> modelTypes() {
    return List.of(
      new ModelTypeProvider<>(
        GlinerCodecs.GLINER_CLASSIFIER,
        GlinerCodecs::classifier,
        new GlinerClassifierFactory()
      ),
      new ModelTypeProvider<>(GlinerCodecs.GLINER_NER, GlinerCodecs::ner, new GlinerNerFactory()),
      new ModelTypeProvider<>(
        GlinerCodecs.GLINER_DECISION,
        GlinerCodecs::decision,
        new GlinerDecisionFactory()
      )
    );
  }
}
