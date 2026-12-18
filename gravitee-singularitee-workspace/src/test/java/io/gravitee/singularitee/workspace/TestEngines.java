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
package io.gravitee.singularitee.workspace;

import io.gravitee.singularitee.engine.api.model.ModelCodecContext;
import io.gravitee.singularitee.engine.api.model.ModelConfigCodec;
import io.gravitee.singularitee.plugin.api.EnginePlugins;
import io.gravitee.singularitee.plugin.api.EngineServices;
import io.gravitee.singularitee.plugin.engine.gliner.GlinerEnginePlugin;
import io.gravitee.singularitee.plugin.engine.llamacpp.LlamaCppEnginePlugin;
import io.gravitee.singularitee.plugin.engine.onnx.OnnxEnginePlugin;
import io.gravitee.singularitee.plugin.engine.vllm.VllmEnginePlugin;
import java.util.List;
import java.util.Map;

/** The model codecs of every engine, as a server carrying them all would hand the loader. */
final class TestEngines {

  private static final EnginePlugins ENGINES = EnginePlugins.of(
    List.of(
      new LlamaCppEnginePlugin(),
      new OnnxEnginePlugin(),
      new GlinerEnginePlugin(),
      new VllmEnginePlugin()
    ),
    new EngineServices(null, null, null, null, null, null, null)
  );

  private TestEngines() {}

  static Map<String, ModelConfigCodec<?>> codecs() {
    return ENGINES.codecs();
  }

  /** Maps one model entry the way the loader does, so a refusal surfaces as its exception. */
  static Object parse(WorkspaceDefinition.ModelDefinition model) {
    return codecs()
      .get(model.type())
      .parse(
        model.id(),
        model.blocks() != null ? model.blocks() : Map.of(),
        ModelCodecContext.EMPTY
      );
  }
}
