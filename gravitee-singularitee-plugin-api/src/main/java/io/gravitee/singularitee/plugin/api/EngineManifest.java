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
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * What the manifest of an engine plugin declares about the process it shares with the other
 * engines.
 *
 * @param plugin   the plugin the manifest belongs to
 * @param required the engine plugins it cannot run without (gravitee's own
 *                 {@code dependencies} key)
 * @param optional the engine plugins it builds on when they are installed
 * @param natives  the process-global native libraries it owns
 * @param bindings the classes its own class loader has to define: those that load a native
 *                 library or resolve its symbols
 *
 * @author Rémi SULTAN (remi.sultan at graviteesource.com)
 * @author GraviteeSource Team
 */
record EngineManifest(
  Plugin plugin,
  List<String> required,
  List<String> optional,
  List<String> natives,
  List<String> bindings
) {
  /** Manifest key: the process-global native libraries the plugin owns, comma separated. */
  static final String NATIVES_KEY = "natives";

  /**
   * Manifest key: the engine plugins this one builds on when they are installed, comma
   * separated, written like gravitee's own {@code dependencies} ({@code engine:<id>}).
   */
  static final String OPTIONAL_KEY = "optional";

  /** Manifest key: the classes the plugin's own class loader has to define, comma separated. */
  static final String BINDINGS_KEY = "bindings";

  static EngineManifest of(Plugin plugin) {
    Map<String, String> properties = plugin.manifest().properties();
    return new EngineManifest(
      plugin,
      requiredEngines(plugin),
      optionalEngines(properties.get(OPTIONAL_KEY)),
      list(properties.get(NATIVES_KEY)),
      list(properties.get(BINDINGS_KEY))
    );
  }

  String id() {
    return plugin.id();
  }

  /** The installed engines this one builds on: those it requires, and its optional ones. */
  List<String> links(Set<String> installed) {
    List<String> links = new ArrayList<>(required);
    for (String engine : optional) {
      if (installed.contains(engine)) {
        links.add(engine);
      }
    }
    return links;
  }

  /**
   * @throws IllegalStateException when an engine requires one that is not installed, or two
   *                               engines own the same native library
   */
  static void check(Map<String, EngineManifest> installed) {
    Map<String, String> owners = new LinkedHashMap<>();
    for (EngineManifest manifest : installed.values()) {
      for (String dependency : manifest.required()) {
        if (!installed.containsKey(dependency)) {
          throw new IllegalStateException(
            "Engine plugin '" +
              manifest.id() +
              "' requires engine plugin '" +
              dependency +
              "', which is not installed or is switched off"
          );
        }
      }
      for (String library : manifest.natives()) {
        String other = owners.putIfAbsent(library, manifest.id());
        if (other != null) {
          throw new IllegalStateException(
            "Native library '" +
              library +
              "' is owned by both engine plugin '" +
              other +
              "' and engine plugin '" +
              manifest.id() +
              "': a native library loads once per process, install one of them"
          );
        }
      }
    }
  }

  private static List<String> requiredEngines(Plugin plugin) {
    List<String> ids = new ArrayList<>();
    for (PluginDependency dependency : plugin.manifest().dependencies()) {
      if (EnginePlugins.ENGINE_TYPE.equals(dependency.type())) {
        ids.add(dependency.id());
      }
    }
    return ids;
  }

  private static List<String> optionalEngines(String value) {
    List<String> ids = new ArrayList<>();
    for (String entry : list(value)) {
      int separator = entry.indexOf(':');
      if (separator < 0) {
        ids.add(entry);
      } else if (EnginePlugins.ENGINE_TYPE.equals(entry.substring(0, separator).trim())) {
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
}
