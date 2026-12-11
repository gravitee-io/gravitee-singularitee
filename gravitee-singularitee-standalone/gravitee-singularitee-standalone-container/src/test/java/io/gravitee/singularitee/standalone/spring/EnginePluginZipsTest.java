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
package io.gravitee.singularitee.standalone.spring;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.gravitee.singularitee.plugin.api.EnginePlugins;
import io.gravitee.singularitee.plugin.api.StepPluginRegistry;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/**
 * The engine plugin zips this build ships assemble the way the server assembles them:
 * discovered by a gravitee plugin registry, each engine defined by an engine class loader
 * rather than by the platform's.
 *
 * <p>The failure mode these tests exist for is silent and severe: a manifest that no longer
 * names its class, or a zip that lost a jar, drops the engine from every distribution, and
 * the only symptom is "Unsupported model type" at workspace-load time, far from the cause.
 *
 * <p>No engine is on this module's class path, which is what makes it the right place to
 * assert that every one of them loads from its zip.
 *
 * @author Rémi SULTAN (remi.sultan at graviteesource.com)
 * @author GraviteeSource Team
 */
class EnginePluginZipsTest {

  /** A class of each engine's third-party binding, with a model type the engine serves. */
  private record Binding(String className, String modelType) {}

  private static final List<Binding> BINDINGS = List.of(
    new Binding("io.gravitee.llama.cpp.LlamaModel", "llama_cpp"),
    new Binding("ai.onnxruntime.OrtEnvironment", "onnx_classifier"),
    new Binding("io.gravitee.lab.gliner4j.runtime.BaseRuntime", "gliner_ner"),
    new Binding("io.gravitee.vllm.engine.VllmEngine", "vllm")
  );

  private static EnginePlugins engines;

  @BeforeAll
  static void assembleTheStagedZips() {
    Path zips = Path.of("target", "test-plugins");
    var registry = StepPluginRegistry.bootstrap(zips, zips.resolveSibling("test-plugins-work"));
    engines = EnginePlugins.assemble(
      registry.registry().plugins(EnginePlugins.ENGINE_TYPE),
      EnginePluginZipsTest.class.getClassLoader(),
      feature -> true,
      plugin -> true
    );
  }

  /** The loader that defined the engine serving {@code type}: its codec is a lambda of it. */
  private static ClassLoader loaderOf(String type) {
    return engines.codecs().get(type).getClass().getClassLoader();
  }

  @Test
  void the_zips_serve_every_engine_model_type() {
    assertThat(engines.types()).containsExactlyInAnyOrder(
      "llama_cpp",
      "llama_cpp_embedding",
      "llama_cpp_reranker",
      "llama_cpp_decision",
      "onnx_classifier",
      "onnx_embedding",
      "onnx_reranker",
      "gliner_classifier",
      "gliner_ner",
      "gliner_decision",
      "vllm",
      "vllm_decision"
    );
  }

  @Test
  void no_binding_is_on_the_platform_class_path() {
    for (Binding binding : BINDINGS) {
      assertThatThrownBy(() -> Class.forName(binding.className()))
        .as("%s must come from its engine zip, not from lib/", binding.className())
        .isInstanceOf(ClassNotFoundException.class);
    }
  }

  @Test
  void every_engine_resolves_its_binding_from_its_own_class_loader() throws Exception {
    for (Binding binding : BINDINGS) {
      ClassLoader loader = loaderOf(binding.modelType());

      assertThat(Class.forName(binding.className(), false, loader).getClassLoader())
        .as("the zip serving %s carries %s", binding.modelType(), binding.className())
        .isSameAs(loader);
    }
  }

  @Test
  void an_engine_with_no_link_has_a_class_loader_of_its_own() {
    assertThat(loaderOf("vllm").getName()).isEqualTo("engine:vllm");
    assertThat(loaderOf("vllm")).isNotSameAs(loaderOf("llama_cpp"));
  }

  @Test
  void gliner_shares_the_class_loader_of_the_engines_it_runs_on() {
    assertThat(loaderOf("gliner_ner"))
      .isSameAs(loaderOf("onnx_classifier"))
      .isSameAs(loaderOf("llama_cpp"));
    assertThat(loaderOf("gliner_ner").getName()).isEqualTo("engine:onnx+llama-cpp+gliner");
  }
}
