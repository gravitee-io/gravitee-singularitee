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

import static io.gravitee.singularitee.standalone.spring.SingulariteeConfiguration.BUILT_IN_ENGINES;
import static io.gravitee.singularitee.standalone.spring.SingulariteeConfiguration.instantiate;
import static io.gravitee.singularitee.standalone.spring.SingulariteeConfiguration.isPresent;
import static org.assertj.core.api.Assertions.assertThat;

import io.gravitee.singularitee.plugin.api.EnginePlugin;
import io.gravitee.singularitee.plugin.api.EnginePlugins;
import io.gravitee.singularitee.standalone.spring.SingulariteeConfiguration.BuiltInEngine;
import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * Guards the built-in engine list that decides which engines a distribution
 * advertises.
 *
 * <p>The failure mode these tests exist for is silent and severe: a probe or a
 * plugin name that does not resolve drops the engine from <em>every</em> flavour,
 * including the full one, and the only symptom is "Unsupported model type" at
 * workspace-load time, far from the cause. A library's package name need not
 * follow its Maven groupId, so this is checked rather than assumed.
 *
 * <p>The test module has every engine on its classpath, which is what makes it
 * the right place to assert that all of them resolve.
 *
 * @author Rémi SULTAN (remi.sultan at graviteesource.com)
 * @author GraviteeSource Team
 */
class EngineProbeTest {

  @Test
  void every_probe_names_a_class_that_exists() {
    for (BuiltInEngine engine : BUILT_IN_ENGINES) {
      assertThat(isPresent(engine.probeClass()))
        .as(
          "Probe '%s' does not resolve. The %s engine would be silently " +
            "dropped from every distribution flavour; fix the class name or the dependency.",
          engine.probeClass(),
          engine.name()
        )
        .isTrue();
    }
  }

  @Test
  void every_built_in_engine_is_instantiated() {
    for (BuiltInEngine engine : BUILT_IN_ENGINES) {
      assertThat(instantiate(engine))
        .as("The %s engine plugin '%s' does not load", engine.name(), engine.pluginClass())
        .isPresent();
    }
  }

  @Test
  void the_built_in_engines_serve_every_engine_model_type() {
    List<EnginePlugin> plugins = BUILT_IN_ENGINES.stream()
      .flatMap(engine -> instantiate(engine).stream())
      .toList();

    assertThat(EnginePlugins.assemble(plugins).types()).containsExactlyInAnyOrder(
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
  void an_absent_class_is_reported_absent() {
    // The other half of the contract: probing must fail closed, not throw,
    // which is exactly what the per-engine flavours rely on at startup.
    assertThat(isPresent("io.gravitee.does.not.Exist")).isFalse();
  }

  @Test
  void an_engine_whose_library_is_absent_is_left_out() {
    var engine = new BuiltInEngine(
      "absent",
      BUILT_IN_ENGINES.getFirst().pluginClass(),
      "io.gravitee.does.not.Exist"
    );

    assertThat(instantiate(engine)).isEmpty();
  }

  @Test
  void an_engine_whose_module_is_absent_is_left_out() {
    var engine = new BuiltInEngine(
      "absent",
      "io.gravitee.does.not.ExistPlugin",
      BUILT_IN_ENGINES.getFirst().probeClass()
    );

    assertThat(instantiate(engine)).isEmpty();
  }

  @Test
  void probes_name_the_third_party_library_not_our_plugin() {
    // Per-engine flavours drop the engine's third-party JAR. Probing one of our
    // own classes instead would resolve in every flavour and defeat the
    // whole mechanism.
    for (BuiltInEngine engine : BUILT_IN_ENGINES) {
      assertThat(engine.probeClass()).doesNotStartWith("io.gravitee.singularitee");
    }
  }
}
