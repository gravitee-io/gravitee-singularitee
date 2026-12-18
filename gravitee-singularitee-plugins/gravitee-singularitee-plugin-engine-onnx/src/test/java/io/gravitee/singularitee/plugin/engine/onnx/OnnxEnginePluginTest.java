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

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;

import io.gravitee.singularitee.plugin.api.EnginePlugins;
import io.gravitee.singularitee.plugin.api.ModelTypeProvider;
import java.io.IOException;
import java.io.InputStream;
import java.util.Properties;
import org.junit.jupiter.api.Test;

/** The plugin manifest and the plugin class agree, and the engine serves its model types. */
class OnnxEnginePluginTest {

  private static Properties manifest() throws IOException {
    Properties manifest = new Properties();
    try (InputStream in = OnnxEnginePlugin.class.getResourceAsStream("/plugin.properties")) {
      manifest.load(in);
    }
    return manifest;
  }

  @Test
  void the_manifest_names_this_engine() throws IOException {
    Properties manifest = manifest();

    assertThat(manifest.getProperty("id")).isEqualTo("onnx");
    assertThat(manifest.getProperty("type")).isEqualTo(EnginePlugins.ENGINE_TYPE);
    assertThat(manifest.getProperty("class")).isEqualTo(OnnxEnginePlugin.class.getName());
    assertThat(manifest.getProperty("version")).isNotBlank().doesNotContain("${");
  }

  @Test
  void the_engine_serves_its_model_types() {
    assertThat(new OnnxEnginePlugin().modelTypes())
      .extracting(ModelTypeProvider::type)
      .containsExactly("onnx_classifier", "onnx_embedding", "onnx_reranker");
  }

  @Test
  void initialising_loads_the_tokenizer_library() {
    assertThatCode(() -> new OnnxEnginePlugin().initialize(null)).doesNotThrowAnyException();
  }
}
