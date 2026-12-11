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
package io.gravitee.singularitee.plugin.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.gravitee.singularitee.engine.api.model.ModelLoadRequest;
import io.gravitee.singularitee.inference.api.ClientFacingException;
import io.reactivex.rxjava3.core.Single;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** Engines are assembled by model type, and a model loads through the factory of its type. */
class EnginePluginsTest {

  private static final EngineServices SERVICES = new EngineServices(
    null,
    null,
    null,
    null,
    null,
    null,
    null
  );

  /** An engine serving {@code types}; every load fails with the type it was asked for. */
  private static class StubEngine implements EnginePlugin {

    final List<String> types;
    final List<ModelLoadRequest<String>> loaded = new ArrayList<>();
    boolean failsToInitialize;
    boolean shutDown;

    StubEngine(String... types) {
      this.types = List.of(types);
    }

    @Override
    public List<ModelTypeProvider<?>> modelTypes() {
      List<ModelTypeProvider<?>> providers = new ArrayList<>();
      for (String type : types) {
        providers.add(
          new ModelTypeProvider<String>(
            type,
            (modelId, blocks, ctx) -> "config of " + modelId,
            (request, services) -> {
              loaded.add(request);
              return Single.error(new IllegalStateException("built " + request.type()));
            }
          )
        );
      }
      return providers;
    }

    @Override
    public void initialize(EngineServices services) {
      if (failsToInitialize) {
        throw new UnsatisfiedLinkError("native library missing");
      }
    }

    @Override
    public void shutdown() {
      shutDown = true;
    }
  }

  private static ModelLoadRequest<String> request(String type) {
    return new ModelLoadRequest<>("m", "org/repo", type, "config", null, null, null, true, null);
  }

  @Test
  void model_types_are_collected_in_order_with_their_codecs() {
    var engines = EnginePlugins.assemble(List.of(new StubEngine("a", "b"), new StubEngine("c")));

    assertThat(engines.types()).containsExactly("a", "b", "c");
    assertThat(engines.codecs()).containsOnlyKeys("a", "b", "c");
    assertThat(engines.codecs().get("b").parse("llm", Map.of(), null)).isEqualTo("config of llm");
  }

  @Test
  void two_engines_serving_one_type_fail_the_assembly() {
    assertThatThrownBy(() ->
      EnginePlugins.assemble(List.of(new StubEngine("a"), new StubEngine("b", "a")))
    )
      .isInstanceOf(IllegalStateException.class)
      .hasMessageContaining("'a'")
      .hasMessageContaining("two engines");
  }

  @Test
  void a_model_loads_through_the_factory_of_its_type() {
    var first = new StubEngine("a");
    var second = new StubEngine("b");
    var engines = EnginePlugins.assemble(List.of(first, second));
    engines.initialize(SERVICES);

    engines
      .load(request("b"))
      .test()
      .assertError(e -> e instanceof IllegalStateException && e.getMessage().equals("built b"));

    assertThat(first.loaded).isEmpty();
    assertThat(second.loaded)
      .singleElement()
      .satisfies(r -> assertThat(r.modelId()).isEqualTo("m"));
  }

  @Test
  void a_type_no_engine_serves_is_refused() {
    var engines = EnginePlugins.assemble(List.of(new StubEngine("a")));
    engines.initialize(SERVICES);

    engines
      .load(request("zzz"))
      .test()
      .assertError(
        e ->
          e instanceof ClientFacingException &&
          e.getMessage().contains("Unsupported model type: zzz")
      );
  }

  @Test
  void nothing_loads_before_the_engines_are_initialized() {
    var engines = EnginePlugins.assemble(List.of(new StubEngine("a")));

    engines.load(request("a")).test().assertError(IllegalStateException.class);
  }

  @Test
  void an_engine_that_fails_to_initialize_loses_its_types_and_the_others_keep_serving() {
    var broken = new StubEngine("a", "b");
    broken.failsToInitialize = true;
    var healthy = new StubEngine("c");
    var engines = EnginePlugins.assemble(List.of(broken, healthy));

    engines.initialize(SERVICES);

    assertThat(engines.types()).containsExactly("c");
    assertThat(engines.codecs()).containsOnlyKeys("c");
    engines
      .load(request("a"))
      .test()
      .assertError(e -> e.getMessage().contains("Unsupported model type: a"));
    engines
      .load(request("c"))
      .test()
      .assertError(e -> e.getMessage().equals("built c"));
  }

  @Test
  void shutdown_reaches_every_engine() {
    var first = new StubEngine("a");
    var second = new StubEngine("b");
    var engines = EnginePlugins.assemble(List.of(first, second));

    engines.shutdown();

    assertThat(first.shutDown).isTrue();
    assertThat(second.shutDown).isTrue();
  }

  @Test
  void no_engine_serves_no_type() {
    assertThat(EnginePlugins.none().types()).isEmpty();
    assertThat(EnginePlugins.none().codecs()).isEmpty();
  }

  @Test
  void a_model_type_needs_a_name_a_codec_and_a_factory() {
    assertThatThrownBy(() ->
      new ModelTypeProvider<String>(" ", (id, blocks, ctx) -> "", (request, services) -> null)
    ).isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() ->
      new ModelTypeProvider<String>("a", null, (request, services) -> null)
    ).isInstanceOf(NullPointerException.class);
    assertThatThrownBy(() ->
      new ModelTypeProvider<String>("a", (id, blocks, ctx) -> "", null)
    ).isInstanceOf(NullPointerException.class);
  }
}
