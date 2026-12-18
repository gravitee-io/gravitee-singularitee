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

import io.gravitee.plugin.core.api.Plugin;
import io.gravitee.singularitee.plugin.api.EnginePlugins;
import io.gravitee.singularitee.plugin.api.EngineServices;
import io.gravitee.singularitee.plugin.api.StepPluginRegistry;
import io.gravitee.singularitee.workspace.CoreModelType;
import java.io.IOException;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;
import java.util.Set;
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

  private static final Path ZIPS = Path.of("target", "test-plugins");

  private static final EngineServices SERVICES = new EngineServices(
    null,
    null,
    null,
    null,
    null,
    null,
    null
  );

  private static StepPluginRegistry registry;
  private static EnginePlugins engines;

  @BeforeAll
  static void assembleTheStagedZips() {
    registry = StepPluginRegistry.bootstrap(ZIPS, ZIPS.resolveSibling("test-plugins-work"));
    engines = assemble(registry, EnginePluginZipsTest.class.getClassLoader());
  }

  private static EnginePlugins assemble(StepPluginRegistry plugins, ClassLoader platform) {
    return EnginePlugins.assemble(
      plugins.registry().plugins(EnginePlugins.ENGINE_TYPE),
      platform,
      feature -> true,
      Set.copyOf(CoreModelType.names()),
      SERVICES
    );
  }

  /** A jar the zip of {@code engine} carries, by the start of its file name. */
  private static URL jarOf(String engine, String name) {
    return registry
      .registry()
      .plugins(EnginePlugins.ENGINE_TYPE)
      .stream()
      .filter(plugin -> plugin.id().equals(engine))
      .flatMap(plugin -> Arrays.stream(plugin.dependencies()))
      .filter(jar -> jar.getPath().contains("/" + name))
      .findFirst()
      .orElseThrow();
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
  void every_engine_declares_the_bindings_its_class_loader_has_to_define() {
    assertThat(registry.registry().plugins(EnginePlugins.ENGINE_TYPE))
      .hasSize(4)
      .allSatisfy(plugin ->
        assertThat(plugin.manifest().properties().get("bindings"))
          .as("bindings of engine plugin %s", plugin.id())
          .isNotBlank()
      );
  }

  @Test
  void a_binding_jar_left_in_lib_fails_the_assembly_naming_the_jar() throws IOException {
    // The class path of a distribution upgraded in place: lib/ still holds the jar of a
    // binding that now ships in an engine zip.
    URL staleJar = jarOf("llama-cpp", "llamaj.cpp-");
    try (
      var platform = new URLClassLoader(
        "platform",
        new URL[] { staleJar },
        EnginePluginZipsTest.class.getClassLoader()
      )
    ) {
      assertThatThrownBy(() -> assemble(registry, platform))
        .isInstanceOf(IllegalStateException.class)
        .hasMessageContaining("Plugin 'llama-cpp'")
        .hasMessageContaining("io.gravitee.llama.cpp.LlamaModel")
        .hasMessageContaining(staleJar.getPath())
        .hasMessageContaining("remove it from lib/");
    }
  }

  @Test
  void an_engine_switched_off_by_configuration_is_left_out_by_the_registry() {
    System.setProperty("engine.vllm.enabled", "false");
    try {
      var plugins = StepPluginRegistry.bootstrap(
        ZIPS,
        ZIPS.resolveSibling("test-plugins-work-vllm-off")
      );

      assertThat(plugins.registry().plugins(EnginePlugins.ENGINE_TYPE))
        .extracting(Plugin::id)
        .containsExactlyInAnyOrder("llama-cpp", "onnx", "gliner");
      assertThat(assemble(plugins, EnginePluginZipsTest.class.getClassLoader()).types())
        .contains("llama_cpp", "onnx_classifier", "gliner_ner")
        .doesNotContain("vllm", "vllm_decision");
    } finally {
      System.clearProperty("engine.vllm.enabled");
    }
  }

  @Test
  void switching_off_an_engine_another_one_requires_fails_the_assembly() {
    System.setProperty("engine.onnx.enabled", "false");
    try {
      var plugins = StepPluginRegistry.bootstrap(
        ZIPS,
        ZIPS.resolveSibling("test-plugins-work-onnx-off")
      );

      assertThatThrownBy(() -> assemble(plugins, EnginePluginZipsTest.class.getClassLoader()))
        .isInstanceOf(IllegalStateException.class)
        .hasMessageContaining("'gliner' requires engine plugin 'onnx'");
    } finally {
      System.clearProperty("engine.onnx.enabled");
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
