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
import java.net.URL;
import java.net.URLClassLoader;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * The class loaders of the installed engines. An engine gets a parent-first class loader of
 * its own over the platform's. Engines linked by a {@code dependencies} or {@code optional}
 * manifest entry share one: a binding resolves native symbols against the class loader that
 * loaded the library, so an engine built on another engine's natives has to live beside it.
 *
 * <p>Parent-first, a class the platform also carries is never read from the zip, and a
 * binding two class loaders carry loads its native library twice. Both are refused here, for
 * the plugin class and for the classes a manifest declares as {@code bindings}.
 *
 * @author Rémi SULTAN (remi.sultan at graviteesource.com)
 * @author GraviteeSource Team
 */
final class EngineClassLoaders {

  private EngineClassLoaders() {}

  /**
   * One class loader per group of linked engines, keyed by engine id in dependency order: an
   * engine comes after the engines it builds on.
   *
   * @throws IllegalStateException when engines depend on each other in a cycle, or a class an
   *                               engine has to define itself is defined elsewhere
   */
  static Map<String, URLClassLoader> of(Map<String, EngineManifest> installed, ClassLoader parent) {
    List<String> order = dependencyOrder(installed);
    Map<String, URLClassLoader> loaders = group(order, installed, parent);
    for (String id : order) {
      checkOwnClasses(installed.get(id), loaders, parent);
    }
    return loaders;
  }

  private static List<String> dependencyOrder(Map<String, EngineManifest> installed) {
    List<String> order = new ArrayList<>();
    Set<String> visiting = new LinkedHashSet<>();
    for (String id : installed.keySet()) {
      visit(id, installed, visiting, order);
    }
    return order;
  }

  private static void visit(
    String id,
    Map<String, EngineManifest> installed,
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
    for (String dependency : installed.get(id).links(installed.keySet())) {
      visit(dependency, installed, visiting, order);
    }
    visiting.remove(id);
    order.add(id);
  }

  /**
   * The class loader of every engine, over the jars of its whole group in dependency order,
   * so the classes of an engine come before those of its dependants.
   */
  private static Map<String, URLClassLoader> group(
    List<String> order,
    Map<String, EngineManifest> installed,
    ClassLoader parent
  ) {
    Map<String, String> group = new LinkedHashMap<>();
    order.forEach(id -> group.put(id, id));
    for (String id : order) {
      for (String dependency : installed.get(id).links(installed.keySet())) {
        String from = group.get(id);
        String to = group.get(dependency);
        group.replaceAll((member, current) -> current.equals(from) ? to : current);
      }
    }
    Map<String, List<String>> members = new LinkedHashMap<>();
    for (String id : order) {
      members.computeIfAbsent(group.get(id), key -> new ArrayList<>()).add(id);
    }
    Map<String, URLClassLoader> byGroup = new LinkedHashMap<>();
    members.forEach((key, ids) -> {
      List<URL> urls = new ArrayList<>();
      for (String id : ids) {
        URL[] jars = installed.get(id).plugin().dependencies();
        if (jars != null) {
          urls.addAll(List.of(jars));
        }
      }
      byGroup.put(
        key,
        new URLClassLoader(
          EnginePlugins.ENGINE_TYPE + ":" + String.join("+", ids),
          urls.toArray(URL[]::new),
          parent
        )
      );
    });
    Map<String, URLClassLoader> loaders = new LinkedHashMap<>();
    order.forEach(id -> loaders.put(id, byGroup.get(group.get(id))));
    return loaders;
  }

  /**
   * Fails when the platform class path carries the plugin class or a declared binding of an
   * engine, when its own zip does not carry a binding, or when another engine class loader
   * carries it too. Resources are looked up, no class is loaded: a binding whose optional
   * engine is absent does not link, and is still checked.
   */
  private static void checkOwnClasses(
    EngineManifest manifest,
    Map<String, URLClassLoader> loaders,
    ClassLoader parent
  ) {
    Plugin plugin = manifest.plugin();
    URLClassLoader loader = loaders.get(manifest.id());
    requireOffThePlatform(plugin, plugin.clazz(), parent);
    for (String binding : manifest.bindings()) {
      requireOffThePlatform(plugin, binding, parent);
      if (loader.findResource(resourceOf(binding)) == null) {
        throw new IllegalStateException(
          "Plugin '" +
            plugin.id() +
            "': its zip does not carry the class " +
            binding +
            " its manifest declares as a binding"
        );
      }
      for (URLClassLoader other : new LinkedHashSet<>(loaders.values())) {
        URL copy = other == loader ? null : other.findResource(resourceOf(binding));
        if (copy != null) {
          throw new IllegalStateException(
            "Binding " +
              binding +
              " of engine plugin '" +
              plugin.id() +
              "' is also carried by class loader '" +
              other.getName() +
              "' (" +
              copy +
              "): a binding lives in one class loader per process, link the two plugins with" +
              " a dependencies or optional manifest entry, or install one of them"
          );
        }
      }
    }
  }

  // Parent-first: the platform's copy wins and the zip is never read, so the class and the
  // native libraries it loads would silently belong to the platform class loader.
  private static void requireOffThePlatform(Plugin plugin, String className, ClassLoader parent) {
    URL copy = parent.getResource(resourceOf(className));
    if (copy != null) {
      throw new IllegalStateException(
        "Plugin '" +
          plugin.id() +
          "': class " +
          className +
          " is on the platform class path (" +
          copy +
          "); an engine loads from its plugin zip only, remove it from lib/"
      );
    }
  }

  private static String resourceOf(String className) {
    return className.replace('.', '/') + ".class";
  }
}
