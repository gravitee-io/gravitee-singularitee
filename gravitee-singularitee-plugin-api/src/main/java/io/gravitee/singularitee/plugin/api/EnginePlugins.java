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

import io.gravitee.plugin.core.api.Plugin;
import io.gravitee.plugin.core.api.PluginDependency;
import io.gravitee.singularitee.engine.api.ModelEngine;
import io.gravitee.singularitee.engine.api.model.ModelConfigCodec;
import io.gravitee.singularitee.engine.api.model.ModelLoadRequest;
import io.gravitee.singularitee.inference.api.ClientFacingException;
import io.reactivex.rxjava3.core.Single;
import java.net.URL;
import java.net.URLClassLoader;
import java.security.CodeSource;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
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
 *   <li>An engine gets its own parent-first class loader over the platform's. Engines linked
 *       by a {@code dependencies} or {@code optional} manifest entry share one: a binding
 *       resolves native symbols against the class loader that loaded the library, so an
 *       engine built on another engine's natives has to live beside it.
 *   <li>A native library has one owner: two plugins naming the same {@code natives} entry
 *       fail the assembly.
 *   <li>An engine is initialised before its first model loads, after the engines it depends
 *       on, with its class loader as thread context class loader. An engine no model uses
 *       never loads its natives.
 * </ul>
 *
 * @author Rémi SULTAN (remi.sultan at graviteesource.com)
 * @author GraviteeSource Team
 */
public final class EnginePlugins {

  /** The gravitee plugin type of an engine plugin ({@code type=engine} in plugin.properties). */
  public static final String ENGINE_TYPE = "engine";

  /** Manifest key: the process-global native libraries the plugin owns, comma separated. */
  static final String NATIVES_KEY = "natives";

  /**
   * Manifest key: the engine plugins this one builds on when they are installed, comma
   * separated, written like gravitee's own {@code dependencies} ({@code engine:<id>}).
   */
  static final String OPTIONAL_KEY = "optional";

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
  private final Object lifecycle = new Object();
  private volatile EngineServices services;

  private EnginePlugins(
    List<Engine> engines,
    Map<String, ModelTypeProvider<?>> providers,
    Map<String, Engine> owners
  ) {
    this.engines = engines;
    this.providers = providers;
    this.owners = owners;
  }

  /**
   * Assembles the engine plugins a {@code PluginRegistry} discovered. Touches no native
   * library.
   *
   * @param plugins        the plugins of type {@link #ENGINE_TYPE}; others are ignored
   * @param parent         the platform class loader engines delegate to
   * @param featureEnabled whether the platform license enables a feature
   * @param enabled        whether a plugin is enabled ({@code engine.<id>.enabled} toggles)
   * @throws IllegalStateException when the installed engines cannot work together: a required
   *                               engine is missing, a native library or a model type has two
   *                               owners, or a plugin class does not load
   */
  public static EnginePlugins assemble(
    Collection<Plugin> plugins,
    ClassLoader parent,
    Predicate<String> featureEnabled,
    Predicate<Plugin> enabled
  ) {
    Map<String, Plugin> installed = new TreeMap<>();
    for (Plugin plugin : plugins) {
      if (!ENGINE_TYPE.equals(plugin.type())) {
        continue;
      }
      if (!enabled.test(plugin)) {
        LOGGER.info("Plugin '{}' ({}) is disabled by configuration", plugin.id(), plugin.type());
        continue;
      }
      if (installed.putIfAbsent(plugin.id(), plugin) != null) {
        throw new IllegalStateException("Engine plugin '" + plugin.id() + "' is installed twice");
      }
    }
    checkNativeOwners(installed.values());

    Map<String, List<String>> required = new LinkedHashMap<>();
    Map<String, List<String>> optional = new LinkedHashMap<>();
    Map<String, List<String>> absent = new LinkedHashMap<>();
    for (Plugin plugin : installed.values()) {
      for (String dependency : requiredEngines(plugin)) {
        if (!installed.containsKey(dependency)) {
          throw new IllegalStateException(
            "Engine plugin '" +
              plugin.id() +
              "' requires engine plugin '" +
              dependency +
              "', which is not installed or is switched off"
          );
        }
      }
      required.put(plugin.id(), requiredEngines(plugin));
      List<String> present = new ArrayList<>();
      List<String> missing = new ArrayList<>();
      for (String dependency : optionalEngines(plugin)) {
        (installed.containsKey(dependency) ? present : missing).add(dependency);
      }
      optional.put(plugin.id(), present);
      absent.put(plugin.id(), missing);
    }

    List<String> order = dependencyOrder(installed.keySet(), required, optional);
    Map<String, ClassLoader> loaders = classLoaders(order, installed, required, optional, parent);

    Map<String, Engine> byId = new LinkedHashMap<>();
    for (String id : order) {
      Plugin plugin = installed.get(id);
      ClassLoader loader = loaders.get(id);
      String feature = plugin.manifest().feature();
      boolean licensed = feature == null || feature.isBlank() || featureEnabled.test(feature);
      Engine engine = new Engine(
        id,
        instantiate(plugin, loader),
        loader,
        licensed ? null : feature
      );
      required.get(id).forEach(dependency -> engine.required.add(byId.get(dependency)));
      optional.get(id).forEach(dependency -> engine.optional.add(byId.get(dependency)));
      engine.absent.addAll(absent.get(id));
      byId.put(id, engine);
    }

    EnginePlugins assembled = collect(List.copyOf(byId.values()));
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
  public static EnginePlugins of(List<? extends EnginePlugin> plugins) {
    List<Engine> engines = new ArrayList<>();
    for (EnginePlugin plugin : plugins) {
      Class<?> type = plugin.getClass();
      engines.add(new Engine(type.getName(), plugin, type.getClassLoader(), null));
    }
    return collect(List.copyOf(engines));
  }

  /** No engine at all: every engine model type is unknown. */
  public static EnginePlugins none() {
    return of(List.of());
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
   * Hands the core's services to the engines. No engine is initialised here: each prepares its
   * process-wide state before its first model loads.
   */
  public void bind(EngineServices engineServices) {
    this.services = engineServices;
  }

  /**
   * Builds the engine of {@code request} through the factory of its type, initialising the
   * engine first when this is its first model. The factory runs with the engine's class loader
   * as thread context class loader, and a missing class or native library fails this model
   * only.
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
    EngineServices bound = services;
    if (bound == null) {
      return Single.error(new IllegalStateException("Engines are not initialized"));
    }
    return Single.create(emitter -> {
      ClassLoader previous = enter(engine.loader);
      try {
        initialize(engine, bound);
        emitter.setDisposable(
          load(provider, request, bound).subscribe(emitter::onSuccess, error ->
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
    });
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
        } catch (RuntimeException | LinkageError e) {
          LOGGER.warn("Engine '{}' failed to shut down: {}", engine.id, e.toString());
        } finally {
          leave(previous);
          engine.initialized = false;
        }
      }
    }
  }

  private void initialize(Engine engine, EngineServices bound) {
    synchronized (lifecycle) {
      initializeLocked(engine, bound);
    }
  }

  private void initializeLocked(Engine engine, EngineServices bound) {
    if (engine.initialized) {
      return;
    }
    // A native library that failed to load stays broken for the life of the process.
    if (engine.failure != null) {
      throw engine.failure;
    }
    for (Engine dependency : engine.required) {
      try {
        initializeLocked(dependency, bound);
      } catch (IllegalStateException e) {
        engine.failure = new IllegalStateException(
          "Engine '" + engine.id + "' is unavailable: " + e.getMessage(),
          e
        );
        throw engine.failure;
      }
    }
    for (Engine dependency : engine.optional) {
      try {
        initializeLocked(dependency, bound);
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
      engine.plugin.initialize(bound);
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
  private static EnginePlugins collect(List<Engine> engines) {
    Map<String, ModelTypeProvider<?>> providers = new LinkedHashMap<>();
    Map<String, Engine> owners = new LinkedHashMap<>();
    for (Engine engine : engines) {
      for (ModelTypeProvider<?> provider : modelTypes(engine)) {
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
    return new EnginePlugins(engines, providers, owners);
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

  private static void checkNativeOwners(Collection<Plugin> plugins) {
    Map<String, String> owners = new LinkedHashMap<>();
    for (Plugin plugin : plugins) {
      for (String library : list(plugin.manifest().properties().get(NATIVES_KEY))) {
        String other = owners.putIfAbsent(library, plugin.id());
        if (other != null) {
          throw new IllegalStateException(
            "Native library '" +
              library +
              "' is owned by both engine plugin '" +
              other +
              "' and engine plugin '" +
              plugin.id() +
              "': a native library loads once per process, install one of them"
          );
        }
      }
    }
  }

  /** The engine plugins gravitee's own {@code dependencies} manifest key names. */
  private static List<String> requiredEngines(Plugin plugin) {
    List<String> ids = new ArrayList<>();
    for (PluginDependency dependency : plugin.manifest().dependencies()) {
      if (ENGINE_TYPE.equals(dependency.type())) {
        ids.add(dependency.id());
      }
    }
    return ids;
  }

  private static List<String> optionalEngines(Plugin plugin) {
    List<String> ids = new ArrayList<>();
    for (String entry : list(plugin.manifest().properties().get(OPTIONAL_KEY))) {
      int separator = entry.indexOf(':');
      if (separator < 0) {
        ids.add(entry);
      } else if (ENGINE_TYPE.equals(entry.substring(0, separator).trim())) {
        ids.add(entry.substring(separator + 1).trim());
      }
    }
    return ids;
  }

  private static List<String> list(String value) {
    List<String> items = new ArrayList<>();
    if (value != null) {
      for (String item : value.split(",")) {
        if (!item.isBlank()) {
          items.add(item.trim());
        }
      }
    }
    return items;
  }

  /** The plugin ids with every engine after the engines it builds on. */
  private static List<String> dependencyOrder(
    Collection<String> ids,
    Map<String, List<String>> required,
    Map<String, List<String>> optional
  ) {
    List<String> order = new ArrayList<>();
    Set<String> visiting = new LinkedHashSet<>();
    for (String id : ids) {
      visit(id, required, optional, visiting, order);
    }
    return order;
  }

  private static void visit(
    String id,
    Map<String, List<String>> required,
    Map<String, List<String>> optional,
    Set<String> visiting,
    List<String> order
  ) {
    if (order.contains(id)) {
      return;
    }
    if (!visiting.add(id)) {
      throw new IllegalStateException(
        "Engine plugins depend on each other in a cycle: " + visiting + " and back to '" + id + "'"
      );
    }
    for (String dependency : required.get(id)) {
      visit(dependency, required, optional, visiting, order);
    }
    for (String dependency : optional.get(id)) {
      visit(dependency, required, optional, visiting, order);
    }
    visiting.remove(id);
    order.add(id);
  }

  /**
   * One class loader per group of linked engines, over the jars of the whole group in
   * dependency order, so the classes of an engine come before those of its dependants.
   */
  private static Map<String, ClassLoader> classLoaders(
    List<String> order,
    Map<String, Plugin> installed,
    Map<String, List<String>> required,
    Map<String, List<String>> optional,
    ClassLoader parent
  ) {
    Map<String, String> group = new LinkedHashMap<>();
    order.forEach(id -> group.put(id, id));
    for (String id : order) {
      List<String> linked = new ArrayList<>(required.get(id));
      linked.addAll(optional.get(id));
      for (String dependency : linked) {
        String from = group.get(id);
        String to = group.get(dependency);
        group.replaceAll((member, current) -> current.equals(from) ? to : current);
      }
    }
    Map<String, List<String>> members = new LinkedHashMap<>();
    for (String id : order) {
      members.computeIfAbsent(group.get(id), key -> new ArrayList<>()).add(id);
    }
    Map<String, ClassLoader> loaders = new LinkedHashMap<>();
    for (List<String> ids : members.values()) {
      List<URL> urls = new ArrayList<>();
      for (String id : ids) {
        URL[] jars = installed.get(id).dependencies();
        if (jars != null) {
          urls.addAll(List.of(jars));
        }
      }
      ClassLoader loader = new URLClassLoader(
        ENGINE_TYPE + ":" + String.join("+", ids),
        urls.toArray(URL[]::new),
        parent
      );
      ids.forEach(id -> loaders.put(id, loader));
    }
    return loaders;
  }

  private static EnginePlugin instantiate(Plugin plugin, ClassLoader loader) {
    ClassLoader previous = enter(loader);
    try {
      Class<?> type = Class.forName(plugin.clazz(), false, loader);
      if (type.getClassLoader() != loader) {
        // Parent-first: the platform's copy wins and the zip is never read, so the engine
        // and its native libraries would silently belong to the platform class loader.
        throw new IllegalStateException(
          "Plugin '" +
            plugin.id() +
            "': class " +
            plugin.clazz() +
            " is on the platform class path (" +
            locationOf(type) +
            "); an engine loads from its plugin zip only, remove it from lib/"
        );
      }
      Object instance = type.getDeclaredConstructor().newInstance();
      if (!(instance instanceof EnginePlugin engine)) {
        throw new IllegalStateException(
          "Plugin '" +
            plugin.id() +
            "': class " +
            plugin.clazz() +
            " does not implement " +
            EnginePlugin.class.getSimpleName()
        );
      }
      return engine;
    } catch (ReflectiveOperationException | LinkageError e) {
      throw new IllegalStateException(
        "Plugin '" +
          plugin.id() +
          "': cannot instantiate " +
          plugin.clazz() +
          " (plugin-api version mismatch?)",
        e
      );
    } finally {
      leave(previous);
    }
  }

  private static String locationOf(Class<?> type) {
    CodeSource source = type.getProtectionDomain().getCodeSource();
    return source == null ? "unknown location" : String.valueOf(source.getLocation());
  }

  private static ClassLoader enter(ClassLoader loader) {
    Thread thread = Thread.currentThread();
    ClassLoader previous = thread.getContextClassLoader();
    thread.setContextClassLoader(loader);
    return previous;
  }

  private static void leave(ClassLoader previous) {
    Thread.currentThread().setContextClassLoader(previous);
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
