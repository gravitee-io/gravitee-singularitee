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

import io.gravitee.plugin.core.api.Plugin;
import io.gravitee.plugin.core.api.PluginDependency;
import io.gravitee.plugin.core.api.PluginManifest;
import io.gravitee.singularitee.engine.api.model.ModelLoadRequest;
import io.gravitee.singularitee.inference.api.ClientFacingException;
import io.reactivex.rxjava3.core.Single;
import java.net.URL;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * Engines are assembled by model type, each plugin in the class loader its manifest calls for,
 * and a model loads through the factory of its type once its engine is initialised.
 */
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

  private static final String FIXTURES = "io.gravitee.singularitee.plugin.api.fixture.";
  private static final String ALPHA = FIXTURES + "FixtureEngine$Alpha";
  private static final String BETA = FIXTURES + "FixtureEngine$Beta";
  private static final String GAMMA = FIXTURES + "FixtureEngine$Gamma";
  private static final String ALPHA_AGAIN = FIXTURES + "FixtureEngine$AlphaAgain";
  private static final String NOT_AN_ENGINE = FIXTURES + "FixtureEngine$NotAnEngine";

  @BeforeEach
  void reset() {
    EngineJournal.reset();
  }

  /** The platform loader of a server: it does not carry the classes of a plugin. */
  private static final class Platform extends ClassLoader {

    Platform() {
      super("platform", EnginePluginsTest.class.getClassLoader());
    }

    @Override
    protected Class<?> loadClass(String name, boolean resolve) throws ClassNotFoundException {
      if (name.startsWith(FIXTURES)) {
        throw new ClassNotFoundException(name);
      }
      return super.loadClass(name, resolve);
    }

    @Override
    public URL getResource(String name) {
      return name.startsWith(FIXTURES.replace('.', '/')) ? null : super.getResource(name);
    }
  }

  private record Dependency(String type, String id) implements PluginDependency {
    @Override
    public boolean matches(Plugin plugin) {
      return type.equals(plugin.type()) && id.equals(plugin.id());
    }
  }

  /** An engine plugin as the registry reports it: a manifest over the fixture classes. */
  private static final class EngineZip implements Plugin {

    private final String id;
    private final String clazz;
    private String type = EnginePlugins.ENGINE_TYPE;
    private String feature;
    private final List<PluginDependency> requires = new ArrayList<>();
    private final Map<String, String> properties = new HashMap<>();

    EngineZip(String id, String clazz) {
      this.id = id;
      this.clazz = clazz;
    }

    EngineZip requires(String engine) {
      requires.add(new Dependency(EnginePlugins.ENGINE_TYPE, engine));
      return this;
    }

    EngineZip optional(String entries) {
      properties.put(EngineManifest.OPTIONAL_KEY, entries);
      return this;
    }

    EngineZip natives(String libraries) {
      properties.put(EngineManifest.NATIVES_KEY, libraries);
      return this;
    }

    EngineZip bindings(String classes) {
      properties.put(EngineManifest.BINDINGS_KEY, classes);
      return this;
    }

    EngineZip feature(String name) {
      this.feature = name;
      return this;
    }

    EngineZip type(String name) {
      this.type = name;
      return this;
    }

    @Override
    public String id() {
      return id;
    }

    @Override
    public String clazz() {
      return clazz;
    }

    @Override
    public String type() {
      return type;
    }

    @Override
    public Path path() {
      return null;
    }

    @Override
    public URL[] dependencies() {
      return new URL[] {
        EnginePluginsTest.class.getProtectionDomain().getCodeSource().getLocation(),
      };
    }

    @Override
    public boolean deployed() {
      return true;
    }

    @Override
    public PluginManifest manifest() {
      return new PluginManifest() {
        @Override
        public String id() {
          return id;
        }

        @Override
        public String name() {
          return id;
        }

        @Override
        public String description() {
          return id;
        }

        @Override
        public String category() {
          return type;
        }

        @Override
        public String version() {
          return "1";
        }

        @Override
        public String plugin() {
          return clazz;
        }

        @Override
        public String type() {
          return type;
        }

        @Override
        public String feature() {
          return feature;
        }

        @Override
        public List<PluginDependency> dependencies() {
          return requires;
        }

        @Override
        public Map<String, String> properties() {
          return properties;
        }
      };
    }
  }

  private static EngineZip zip(String id, String clazz) {
    return new EngineZip(id, clazz);
  }

  private static EnginePlugins assemble(Plugin... plugins) {
    return EnginePlugins.assemble(
      List.of(plugins),
      new Platform(),
      feature -> true,
      Set.of(),
      SERVICES
    );
  }

  /** The loader that defined the engine serving {@code type}: its codec is a lambda of it. */
  private static ClassLoader loaderOf(EnginePlugins engines, String type) {
    return engines.codecs().get(type).getClass().getClassLoader();
  }

  private static ModelLoadRequest<String> request(String type) {
    return new ModelLoadRequest<>("m", "org/repo", type, "config", null, null, null, true, null);
  }

  private static String failureOf(EnginePlugins engines, String type) {
    try {
      engines.load(request(type)).blockingGet();
      throw new AssertionError("model of type " + type + " loaded");
    } catch (RuntimeException e) {
      return e.getMessage();
    }
  }

  // --- Engine plugins from a registry ---

  @Test
  void an_engine_plugin_is_defined_by_a_class_loader_of_its_own() {
    var engines = assemble(zip("alpha", ALPHA), zip("beta", BETA));

    ClassLoader alpha = loaderOf(engines, "alpha");
    ClassLoader beta = loaderOf(engines, "beta");
    assertThat(alpha.getName()).isEqualTo("engine:alpha");
    assertThat(beta.getName()).isEqualTo("engine:beta");
    assertThat(alpha.getParent()).isInstanceOf(Platform.class);
    assertThat(engines.types()).containsExactly("alpha", "beta");
  }

  @Test
  void linked_engines_share_one_class_loader() {
    var engines = assemble(
      zip("gamma", GAMMA),
      zip("beta", BETA).requires("alpha"),
      zip("alpha", ALPHA)
    );

    assertThat(loaderOf(engines, "alpha")).isSameAs(loaderOf(engines, "beta"));
    assertThat(loaderOf(engines, "alpha").getName()).isEqualTo("engine:alpha+beta");
    assertThat(loaderOf(engines, "gamma").getName()).isEqualTo("engine:gamma");
  }

  @Test
  void an_optional_link_joins_the_class_loader_of_an_installed_engine() {
    var engines = assemble(
      zip("alpha", ALPHA),
      zip("beta", BETA).optional("engine:alpha, engine:ghost")
    );

    assertThat(loaderOf(engines, "beta")).isSameAs(loaderOf(engines, "alpha"));
  }

  @Test
  void an_optional_engine_that_is_not_installed_is_left_out() {
    var engines = assemble(zip("beta", BETA).optional("engine:alpha"));

    assertThat(engines.types()).containsExactly("beta");
    assertThat(loaderOf(engines, "beta").getName()).isEqualTo("engine:beta");
  }

  @Test
  void a_required_engine_that_is_not_installed_fails_the_assembly() {
    assertThatThrownBy(() -> assemble(zip("beta", BETA).requires("alpha")))
      .isInstanceOf(IllegalStateException.class)
      .hasMessageContaining("'beta' requires engine plugin 'alpha'")
      .hasMessageContaining("not installed");
  }

  @Test
  void engines_that_require_each_other_fail_the_assembly() {
    assertThatThrownBy(() ->
      assemble(zip("alpha", ALPHA).requires("beta"), zip("beta", BETA).requires("alpha"))
    )
      .isInstanceOf(IllegalStateException.class)
      .hasMessageContaining("cycle");
  }

  @Test
  void a_native_library_has_one_owner() {
    assertThatThrownBy(() ->
      assemble(
        zip("alpha", ALPHA).natives("onnxruntime, tokenizers"),
        zip("beta", BETA).natives("onnxruntime")
      )
    )
      .isInstanceOf(IllegalStateException.class)
      .hasMessageContaining("'onnxruntime'")
      .hasMessageContaining("'alpha'")
      .hasMessageContaining("'beta'");
  }

  @Test
  void plugins_of_another_type_are_ignored() {
    var engines = assemble(zip("alpha", ALPHA), zip("break", "not.loaded.Step").type("step"));

    assertThat(engines.types()).containsExactly("alpha");
  }

  @Test
  void two_engine_plugins_serving_one_type_fail_the_assembly() {
    assertThatThrownBy(() -> assemble(zip("alpha", ALPHA), zip("alpha-again", ALPHA_AGAIN)))
      .isInstanceOf(IllegalStateException.class)
      .hasMessageContaining("Model type 'alpha'")
      .hasMessageContaining("alpha and alpha-again");
  }

  @Test
  void an_engine_declaring_a_core_model_type_fails_the_assembly() {
    assertThatThrownBy(() ->
      EnginePlugins.assemble(
        List.of(zip("alpha", ALPHA), zip("beta", BETA)),
        new Platform(),
        feature -> true,
        Set.of("beta"),
        SERVICES
      )
    )
      .isInstanceOf(IllegalStateException.class)
      .hasMessageContaining("Model type 'beta' of engine 'beta'")
      .hasMessageContaining("core model type");
  }

  @Test
  void a_manifest_class_that_is_not_an_engine_fails_the_assembly() {
    assertThatThrownBy(() -> assemble(zip("alpha", NOT_AN_ENGINE)))
      .isInstanceOf(IllegalStateException.class)
      .hasMessageContaining("does not implement EnginePlugin");
    assertThatThrownBy(() -> assemble(zip("alpha", FIXTURES + "Missing")))
      .isInstanceOf(IllegalStateException.class)
      .hasMessageContaining("cannot instantiate");
  }

  @Test
  void an_unlicensed_engine_parses_its_models_and_refuses_to_load_them() {
    var engines = EnginePlugins.assemble(
      List.of(zip("alpha", ALPHA).feature("gold"), zip("beta", BETA)),
      new Platform(),
      feature -> false,
      Set.of(),
      SERVICES
    );

    assertThat(engines.codecs()).containsOnlyKeys("alpha", "beta");
    assertThat(engines.types()).containsExactly("beta");
    engines
      .load(request("alpha"))
      .test()
      .assertError(
        e -> e instanceof ClientFacingException && e.getMessage().contains("feature 'gold'")
      );
    assertThat(EngineJournal.EVENTS).isEmpty();
  }

  @Test
  void an_engine_is_initialised_before_its_first_model_with_its_loader_as_context() {
    var engines = assemble(zip("alpha", ALPHA), zip("beta", BETA));
    ClassLoader context = Thread.currentThread().getContextClassLoader();
    assertThat(EngineJournal.EVENTS).isEmpty();

    assertThat(failureOf(engines, "alpha")).isEqualTo("built alpha");
    assertThat(failureOf(engines, "alpha")).isEqualTo("built alpha");

    assertThat(EngineJournal.EVENTS).containsExactly(
      "alpha.initialize@engine:alpha",
      "alpha.load@engine:alpha",
      "alpha.load@engine:alpha"
    );
    assertThat(Thread.currentThread().getContextClassLoader()).isSameAs(context);
  }

  @Test
  void a_model_built_on_another_thread_keeps_the_loader_of_its_engine_as_context()
    throws Exception {
    // The worker exists before any engine does, so its own context is the caller's.
    ExecutorService worker = Executors.newSingleThreadExecutor();
    try {
      worker.submit(() -> {}).get(10, TimeUnit.SECONDS);
      EngineJournal.BUILDERS.put("alpha", worker);
      var engines = assemble(zip("alpha", ALPHA));

      assertThat(failureOf(engines, "alpha")).isEqualTo("built alpha");

      assertThat(EngineJournal.EVENTS).containsExactly(
        "alpha.initialize@engine:alpha",
        "alpha.load@engine:alpha",
        "alpha.build@engine:alpha"
      );
    } finally {
      worker.shutdownNow();
    }
  }

  @Test
  void an_engine_is_initialised_off_the_thread_that_asks_for_the_model() {
    var engines = assemble(zip("alpha", ALPHA));

    assertThat(failureOf(engines, "alpha")).isEqualTo("built alpha");

    assertThat(EngineJournal.EVENTS).contains("alpha.initialize@engine:alpha");
    assertThat(EngineJournal.THREADS).doesNotContain(Thread.currentThread());
  }

  @Test
  void the_engines_an_engine_builds_on_are_initialised_first() {
    var engines = assemble(zip("alpha", ALPHA), zip("beta", BETA).requires("alpha"));

    assertThat(failureOf(engines, "beta")).isEqualTo("built beta");

    assertThat(EngineJournal.EVENTS).containsExactly(
      "alpha.initialize@engine:alpha+beta",
      "beta.initialize@engine:alpha+beta",
      "beta.load@engine:alpha+beta"
    );
  }

  @Test
  void an_engine_that_fails_to_initialise_fails_its_models_and_its_dependants_only() {
    EngineJournal.FAILING.add("alpha");
    var engines = assemble(
      zip("alpha", ALPHA),
      zip("beta", BETA).requires("alpha"),
      zip("gamma", GAMMA)
    );

    assertThat(failureOf(engines, "alpha"))
      .contains("Engine 'alpha' failed to initialize")
      .contains("UnsatisfiedLinkError");
    assertThat(failureOf(engines, "alpha")).contains("Engine 'alpha' failed to initialize");
    assertThat(failureOf(engines, "beta"))
      .contains("Engine 'beta' is unavailable")
      .contains("Engine 'alpha' failed to initialize");
    assertThat(failureOf(engines, "gamma")).isEqualTo("built gamma");
    assertThat(EngineJournal.EVENTS)
      .filteredOn(event -> event.startsWith("alpha.initialize"))
      .hasSize(1);
  }

  @Test
  void an_optional_engine_that_fails_to_initialise_leaves_its_dependant_serving() {
    EngineJournal.FAILING.add("alpha");
    var engines = assemble(zip("alpha", ALPHA), zip("beta", BETA).optional("engine:alpha"));

    assertThat(failureOf(engines, "beta")).isEqualTo("built beta");
  }

  @Test
  void a_class_missing_at_load_fails_the_model_and_names_the_absent_optional_engines() {
    EngineJournal.UNLINKED.add("alpha");
    var engines = assemble(zip("alpha", ALPHA).optional("engine:ghost"), zip("beta", BETA));

    engines
      .load(request("alpha"))
      .test()
      .awaitDone(10, TimeUnit.SECONDS)
      .assertError(
        e ->
          e instanceof IllegalStateException &&
          e.getCause() instanceof NoClassDefFoundError &&
          e.getMessage().contains("Engine 'alpha' cannot load model 'm'") &&
          e.getMessage().contains("[ghost]")
      );
    assertThat(failureOf(engines, "beta")).isEqualTo("built beta");
  }

  @Test
  void a_class_missing_on_another_thread_fails_the_model_instead_of_leaving_it_pending() {
    EngineJournal.UNLINKED_LATER.add("alpha");
    var engines = assemble(zip("alpha", ALPHA).optional("engine:ghost"));

    engines
      .load(request("alpha"))
      .test()
      .awaitDone(10, TimeUnit.SECONDS)
      .assertError(
        e ->
          e instanceof IllegalStateException &&
          e.getCause() instanceof NoClassDefFoundError &&
          e.getMessage().contains("Engine 'alpha' cannot load model 'm'") &&
          e.getMessage().contains("[ghost]")
      );
  }

  @Test
  void an_engine_also_on_the_platform_class_path_fails_the_assembly() {
    // The loader of this test sees the fixtures, like a lib/ that still holds an engine jar:
    // parent-first, the zip of the plugin would never be read.
    ClassLoader platformWithTheEngine = EnginePluginsTest.class.getClassLoader();

    assertThatThrownBy(() ->
      EnginePlugins.assemble(
        List.of(zip("alpha", ALPHA)),
        platformWithTheEngine,
        feature -> true,
        Set.of(),
        SERVICES
      )
    )
      .isInstanceOf(IllegalStateException.class)
      .hasMessageContaining("Plugin 'alpha'")
      .hasMessageContaining("is on the platform class path")
      .hasMessageContaining("test-classes");
  }

  @Test
  void a_binding_also_on_the_platform_class_path_fails_the_assembly() {
    // The platform loader of the test serves the journal, like a lib/ that still holds the
    // jar of a binding: parent-first, the copy in the zip would never be read.
    String binding = EngineJournal.class.getName();

    assertThatThrownBy(() -> assemble(zip("alpha", ALPHA).bindings(ALPHA + ", " + binding)))
      .isInstanceOf(IllegalStateException.class)
      .hasMessageContaining("Plugin 'alpha'")
      .hasMessageContaining(binding)
      .hasMessageContaining("is on the platform class path")
      .hasMessageContaining("test-classes");
  }

  @Test
  void a_binding_its_zip_does_not_carry_fails_the_assembly() {
    assertThatThrownBy(() -> assemble(zip("alpha", ALPHA).bindings("binding.not.Shipped")))
      .isInstanceOf(IllegalStateException.class)
      .hasMessageContaining("Plugin 'alpha'")
      .hasMessageContaining("binding.not.Shipped")
      .hasMessageContaining("does not carry");
  }

  @Test
  void a_binding_two_class_loaders_carry_fails_the_assembly() {
    // Every fixture zip is the same directory of classes, so an engine that is not linked to
    // alpha carries alpha's binding too, in a class loader of its own.
    assertThatThrownBy(() -> assemble(zip("alpha", ALPHA).bindings(ALPHA), zip("beta", BETA)))
      .isInstanceOf(IllegalStateException.class)
      .hasMessageContaining(ALPHA)
      .hasMessageContaining("'alpha'")
      .hasMessageContaining("engine:beta");
  }

  @Test
  void linked_engines_carry_their_bindings_in_the_class_loader_they_share() {
    var engines = assemble(
      zip("alpha", ALPHA).bindings(ALPHA),
      zip("beta", BETA).requires("alpha").bindings(BETA)
    );

    assertThat(engines.types()).containsExactly("alpha", "beta");
  }

  @Test
  void shutdown_reaches_the_initialised_engines_dependants_first() {
    var engines = assemble(
      zip("alpha", ALPHA),
      zip("beta", BETA).requires("alpha"),
      zip("gamma", GAMMA)
    );
    failureOf(engines, "beta");
    EngineJournal.EVENTS.clear();

    engines.shutdown();

    assertThat(EngineJournal.EVENTS).containsExactly(
      "beta.shutdown@engine:alpha+beta",
      "alpha.shutdown@engine:alpha+beta"
    );
  }

  // --- Engines already on the class path ---

  /** An engine serving {@code types}; every load fails with the type it was asked for. */
  private static class StubEngine implements EnginePlugin {

    final List<String> types;
    final List<ModelLoadRequest<String>> loaded = new ArrayList<>();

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
  }

  @Test
  void model_types_are_collected_in_order_with_their_codecs() {
    var engines = EnginePlugins.of(
      List.of(new StubEngine("a", "b"), new StubEngine("c")),
      SERVICES
    );

    assertThat(engines.types()).containsExactly("a", "b", "c");
    assertThat(engines.codecs()).containsOnlyKeys("a", "b", "c");
    assertThat(engines.codecs().get("b").parse("llm", Map.of(), null)).isEqualTo("config of llm");
  }

  @Test
  void two_engines_serving_one_type_fail_the_assembly() {
    assertThatThrownBy(() ->
      EnginePlugins.of(List.of(new StubEngine("a"), new StubEngine("b", "a")), SERVICES)
    )
      .isInstanceOf(IllegalStateException.class)
      .hasMessageContaining("'a'")
      .hasMessageContaining("two engines");
  }

  @Test
  void a_model_loads_through_the_factory_of_its_type() {
    var first = new StubEngine("a");
    var second = new StubEngine("b");
    var engines = EnginePlugins.of(List.of(first, second), SERVICES);

    engines
      .load(request("b"))
      .test()
      .awaitDone(10, TimeUnit.SECONDS)
      .assertError(e -> e instanceof IllegalStateException && e.getMessage().equals("built b"));

    assertThat(first.loaded).isEmpty();
    assertThat(second.loaded)
      .singleElement()
      .satisfies(r -> assertThat(r.modelId()).isEqualTo("m"));
  }

  @Test
  void a_type_no_engine_serves_is_refused() {
    var engines = EnginePlugins.of(List.of(new StubEngine("a")), SERVICES);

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
  void engines_are_assembled_with_the_services_of_the_core() {
    assertThatThrownBy(() -> EnginePlugins.of(List.of(new StubEngine("a")), null)).isInstanceOf(
      NullPointerException.class
    );
    assertThatThrownBy(() ->
      EnginePlugins.assemble(List.of(), new Platform(), feature -> true, Set.of(), null)
    ).isInstanceOf(NullPointerException.class);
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
