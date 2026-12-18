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

import static io.gravitee.singularitee.plugin.api.EngineLinkage.enter;
import static io.gravitee.singularitee.plugin.api.EngineLinkage.leave;

import io.gravitee.plugin.core.api.Plugin;
import io.gravitee.singularitee.engine.api.ModelEngine;
import io.gravitee.singularitee.engine.api.model.ModelConfigCodec;
import io.gravitee.singularitee.engine.api.model.ModelLoadRequest;
import io.gravitee.singularitee.inference.api.ClientFacingException;
import io.reactivex.rxjava3.core.Single;
import io.reactivex.rxjava3.schedulers.Schedulers;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeMap;
import java.util.function.Predicate;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The engines of this process and the model types they serve. Counterpart of
 * {@link StepPlugins}: assembled once at boot from the gravitee plugins of type
 * {@code engine}, then read by the workspace loader (the codecs) and by the model service
 * (the factories).
 *
 * <p>An engine plugin carries its binding and loads native libraries, which are global to the
 * process, so the assembly is stricter than for steps:
 *
 * <ul>
 *   <li>An engine gets its own parent-first class loader over the platform's, and the engines
 *       a manifest links share one ({@link EngineClassLoaders}).
 *   <li>A native library has one owner and a binding one class loader, its engine's
 *       ({@link EngineManifest}): a second owner, or a copy of a binding on the platform
 *       class path or in an engine that is not linked, fails the assembly.
 *   <li>Nothing is initialised at boot. An engine is initialised before its first model
 *       loads, after the engines it builds on, with its class loader as thread context class
 *       loader. An engine that serves no model, and that no serving engine builds on, never
 *       loads its natives.
 * </ul>
 *
 * @author Rémi SULTAN (remi.sultan at graviteesource.com)
 * @author GraviteeSource Team
 */
public final class EnginePlugins {

  /** The gravitee plugin type of an engine plugin ({@code type=engine} in plugin.properties). */
  public static final String ENGINE_TYPE = "engine";

  private static final Logger LOGGER = LoggerFactory.getLogger(EnginePlugins.class);

  /** One engine of this process. The mutable state is guarded by {@link #lifecycle}. */
  private static final class Engine {

    final String id;
    final EnginePlugin plugin;
    final ClassLoader loader;
    /** The license feature this engine needs and the platform lacks, or {@code null}. */
    final String unlicensedFeature;
    final List<Engine> required = new ArrayList<>();
    final List<Engine> optional = new ArrayList<>();
    /** The optional engines its manifest names that are not installed. */
    final List<String> absent = new ArrayList<>();
    boolean initialized;
    IllegalStateException failure;

    Engine(String id, EnginePlugin plugin, ClassLoader loader, String unlicensedFeature) {
      this.id = id;
      this.plugin = plugin;
      this.loader = loader;
      this.unlicensedFeature = unlicensedFeature;
    }
  }

  private final List<Engine> engines;
  private final Map<String, ModelTypeProvider<?>> providers;
  private final Map<String, Engine> owners;
  private final EngineServices services;
  private final Object lifecycle = new Object();

  private EnginePlugins(
    List<Engine> engines,
    Map<String, ModelTypeProvider<?>> providers,
    Map<String, Engine> owners,
    EngineServices services
  ) {
    this.engines = engines;
    this.providers = providers;
    this.owners = owners;
    this.services = services;
  }

  /**
   * Assembles the engine plugins a {@code PluginRegistry} discovered. Touches no native
   * library. A plugin switched off with {@code engine.<id>.enabled} is not among them: the
   * registry leaves it out.
   *
   * @param plugins        the plugins of type {@link #ENGINE_TYPE}; others are ignored
   * @param parent         the platform class loader engines delegate to
   * @param featureEnabled whether the platform license enables a feature
   * @param coreTypes      the model types the core serves itself, which no engine may declare
   * @param services       what the core hands every engine to download and build models
   * @throws IllegalStateException when the installed engines cannot work together: a required
   *                               engine is missing, a native library, a binding or a model
   *                               type has two owners, or a plugin class does not load
   */
  public static EnginePlugins assemble(
    Collection<Plugin> plugins,
    ClassLoader parent,
    Predicate<String> featureEnabled,
    Set<String> coreTypes,
    EngineServices services
  ) {
    Objects.requireNonNull(services, "services");
    Map<String, EngineManifest> installed = new TreeMap<>();
    for (Plugin plugin : plugins) {
      if (ENGINE_TYPE.equals(plugin.type())) {
        installed.put(plugin.id(), EngineManifest.of(plugin));
      }
    }
    EngineManifest.check(installed);

    Map<String, Engine> byId = new LinkedHashMap<>();
    EngineClassLoaders.of(installed, parent).forEach((id, loader) -> {
      EngineManifest manifest = installed.get(id);
      Engine engine = new Engine(
        id,
        instantiate(manifest.plugin(), loader),
        loader,
        PluginAssembly.unlicensedFeature(manifest.plugin(), featureEnabled).orElse(null)
      );
      manifest.required().forEach(dependency -> engine.required.add(byId.get(dependency)));
      for (String dependency : manifest.optional()) {
        Engine present = byId.get(dependency);
        if (present == null) {
          engine.absent.add(dependency);
        } else {
          engine.optional.add(present);
        }
      }
      byId.put(id, engine);
    });

    EnginePlugins assembled = collect(List.copyOf(byId.values()), coreTypes, services);
    for (Engine engine : assembled.engines) {
      List<String> types = assembled.typesOf(engine);
      if (engine.unlicensedFeature != null) {
        LOGGER.warn(
          "Plugin '{}' (engine, model types {}) detected but not activated: license feature '{}' is not enabled",
          engine.id,
          types,
          engine.unlicensedFeature
        );
      } else {
        LOGGER.info(
          "Plugin '{}' installed: engine serving {} (class loader '{}')",
          engine.id,
          types,
          engine.loader.getName()
        );
      }
    }
    return assembled;
  }

  /**
   * The engines already on the class path, in order, for hosts with no plugin registry: the
   * test suites.
   *
   * @throws IllegalStateException when two engines serve the same type
   */
  public static EnginePlugins of(List<? extends EnginePlugin> plugins, EngineServices services) {
    Objects.requireNonNull(services, "services");
    List<Engine> engines = new ArrayList<>();
    for (EnginePlugin plugin : plugins) {
      Class<?> type = plugin.getClass();
      engines.add(new Engine(type.getName(), plugin, type.getClassLoader(), null));
    }
    return collect(List.copyOf(engines), Set.of(), services);
  }

  /** No engine at all: every engine model type is unknown. */
  public static EnginePlugins none() {
    return new EnginePlugins(List.of(), Map.of(), Map.of(), null);
  }

  /**
   * The codec of every model type, keyed by type name, for the workspace loader. The types of
   * an unlicensed engine are included: their models parse, and fail at load naming the feature.
   */
  public Map<String, ModelConfigCodec<?>> codecs() {
    Map<String, ModelConfigCodec<?>> codecs = new LinkedHashMap<>();
    providers.forEach((type, provider) -> codecs.put(type, provider.codec()));
    return codecs;
  }

  /** The model types that can be loaded, in declaration order. */
  public Set<String> types() {
    Set<String> types = new LinkedHashSet<>();
    owners.forEach((type, engine) -> {
      if (engine.unlicensedFeature == null) {
        types.add(type);
      }
    });
    return types;
  }

  /**
   * Builds the engine of {@code request} through the factory of its type, initialising the
   * engine first when this is its first model. Both run on an I/O thread, never on the
   * subscriber's, with the engine's class loader as thread context class loader; what a factory
   * defers to another thread keeps that context through {@link EngineLinkage#checked}. A
   * missing class or native library fails this model only.
   *
   * @return the engine, or a {@link ClientFacingException} when no engine serves the type
   */
  public Single<ModelEngine> load(ModelLoadRequest<?> request) {
    ModelTypeProvider<?> provider = providers.get(request.type());
    if (provider == null) {
      return Single.error(
        ClientFacingException.invalid("Unsupported model type: " + request.type())
      );
    }
    Engine engine = owners.get(request.type());
    if (engine.unlicensedFeature != null) {
      return Single.error(
        ClientFacingException.invalid(
          "Model type '" +
            request.type() +
            "' is not licensed: feature '" +
            engine.unlicensedFeature +
            "' is not enabled"
        )
      );
    }
    return Single.<ModelEngine>create(emitter -> {
      ClassLoader previous = enter(engine.loader);
      try {
        initialize(engine);
        emitter.setDisposable(
          load(provider, request, services).subscribe(emitter::onSuccess, error ->
            emitter.tryOnError(reported(engine, request, error))
          )
        );
      } catch (LinkageError e) {
        emitter.tryOnError(unusable(engine, request, e));
      } catch (Exception e) {
        emitter.tryOnError(reported(engine, request, e));
      } finally {
        leave(previous);
      }
    }).subscribeOn(Schedulers.io());
  }

  /** Releases the process-wide state of every initialised engine, dependants first. */
  public void shutdown() {
    synchronized (lifecycle) {
      for (Engine engine : engines.reversed()) {
        if (!engine.initialized) {
          continue;
        }
        ClassLoader previous = enter(engine.loader);
        try {
          engine.plugin.shutdown();
          LOGGER.info("Engine '{}' shut down", engine.id);
        } catch (RuntimeException | LinkageError e) {
          LOGGER.warn("Engine '{}' failed to shut down: {}", engine.id, e.toString());
        } finally {
          leave(previous);
          engine.initialized = false;
        }
      }
    }
  }

  private void initialize(Engine engine) {
    synchronized (lifecycle) {
      initializeLocked(engine);
    }
  }

  private void initializeLocked(Engine engine) {
    if (engine.initialized) {
      return;
    }
    // A failed initialization is not retried, whatever failed: the engine may have loaded part
    // of its native state, and a second attempt on top of it is not safe.
    if (engine.failure != null) {
      throw engine.failure;
    }
    for (Engine dependency : engine.required) {
      try {
        initializeLocked(dependency);
      } catch (IllegalStateException e) {
        engine.failure = new IllegalStateException(
          "Engine '" + engine.id + "' is unavailable: " + e.getMessage(),
          e
        );
        throw engine.failure;
      }
    }
    // Which of its optional engines a model will run on is not known before it is built.
    for (Engine dependency : engine.optional) {
      try {
        initializeLocked(dependency);
      } catch (IllegalStateException e) {
        LOGGER.warn(
          "Engine '{}' runs without the optional engine '{}': {}",
          engine.id,
          dependency.id,
          e.getMessage()
        );
      }
    }
    ClassLoader previous = enter(engine.loader);
    try {
      engine.plugin.initialize(services);
      engine.initialized = true;
      LOGGER.info("Engine '{}' initialized", engine.id);
    } catch (Exception | LinkageError e) {
      engine.failure = new IllegalStateException(
        "Engine '" + engine.id + "' failed to initialize: " + e,
        e
      );
      throw engine.failure;
    } finally {
      leave(previous);
    }
  }

  private List<String> typesOf(Engine engine) {
    List<String> types = new ArrayList<>();
    owners.forEach((type, owner) -> {
      if (owner == engine) {
        types.add(type);
      }
    });
    return types;
  }

  /** A failure of a factory, with the engine named when it is one of linkage. */
  private static Throwable reported(Engine engine, ModelLoadRequest<?> request, Throwable error) {
    return error instanceof EngineLinkageException e
      ? unusable(engine, request, e.linkageError())
      : error;
  }

  private static IllegalStateException unusable(
    Engine engine,
    ModelLoadRequest<?> request,
    LinkageError error
  ) {
    String hint = engine.absent.isEmpty()
      ? ""
      : " (optional engine plugins not installed: " + engine.absent + ")";
    return new IllegalStateException(
      "Engine '" + engine.id + "' cannot load model '" + request.modelId() + "': " + error + hint,
      error
    );
  }

  /** Collects the model types of {@code engines}, in order. */
  private static EnginePlugins collect(
    List<Engine> engines,
    Set<String> coreTypes,
    EngineServices services
  ) {
    Map<String, ModelTypeProvider<?>> providers = new LinkedHashMap<>();
    Map<String, Engine> owners = new LinkedHashMap<>();
    for (Engine engine : engines) {
      for (ModelTypeProvider<?> provider : modelTypes(engine)) {
        // A workspace reads a core type first, so the engine's would never load a model.
        if (coreTypes.contains(provider.type().toLowerCase(Locale.ENGLISH))) {
          throw new IllegalStateException(
            "Model type '" +
              provider.type() +
              "' of engine '" +
              engine.id +
              "' is a core model type: the core serves it, an engine cannot"
          );
        }
        Engine other = owners.putIfAbsent(provider.type(), engine);
        if (other != null) {
          throw new IllegalStateException(
            "Model type '" +
              provider.type() +
              "' is served by two engines: " +
              other.id +
              " and " +
              engine.id
          );
        }
        providers.put(provider.type(), provider);
      }
    }
    return new EnginePlugins(engines, providers, owners, services);
  }

  private static List<ModelTypeProvider<?>> modelTypes(Engine engine) {
    ClassLoader previous = enter(engine.loader);
    try {
      return engine.plugin.modelTypes();
    } catch (LinkageError e) {
      throw new IllegalStateException(
        "Engine '" + engine.id + "': cannot read its model types: " + e,
        e
      );
    } finally {
      leave(previous);
    }
  }

  private static EnginePlugin instantiate(Plugin plugin, ClassLoader loader) {
    ClassLoader previous = enter(loader);
    try {
      return PluginAssembly.instantiate(plugin, loader, EnginePlugin.class);
    } finally {
      leave(previous);
    }
  }

  // The request was parsed by the codec registered under the same type name as the factory.
  @SuppressWarnings("unchecked")
  private static <C> Single<ModelEngine> load(
    ModelTypeProvider<C> provider,
    ModelLoadRequest<?> request,
    EngineServices services
  ) {
    return provider.factory().load((ModelLoadRequest<C>) request, services);
  }
}
