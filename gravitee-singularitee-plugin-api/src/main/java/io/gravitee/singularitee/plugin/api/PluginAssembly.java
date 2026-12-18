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
import java.util.Optional;
import java.util.function.Predicate;

/**
 * What assembling a gravitee plugin takes whatever its type: the license verdict on its
 * manifest feature, and its class instantiated through a class loader.
 *
 * @author Rémi SULTAN (remi.sultan at graviteesource.com)
 * @author GraviteeSource Team
 */
final class PluginAssembly {

  private PluginAssembly() {}

  /** The manifest feature of {@code plugin} that the license does not enable, if any. */
  static Optional<String> unlicensedFeature(Plugin plugin, Predicate<String> featureEnabled) {
    String feature = plugin.manifest().feature();
    return feature == null || feature.isBlank() || featureEnabled.test(feature)
      ? Optional.empty()
      : Optional.of(feature);
  }

  /**
   * Instantiates the class the manifest of {@code plugin} names, loaded through
   * {@code loader}, with its no-arg constructor.
   *
   * @throws IllegalStateException when the class does not load, cannot be instantiated or
   *                               does not implement {@code contract}
   */
  static <T> T instantiate(Plugin plugin, ClassLoader loader, Class<T> contract) {
    try {
      Object instance = loader.loadClass(plugin.clazz()).getDeclaredConstructor().newInstance();
      if (!contract.isInstance(instance)) {
        throw new IllegalStateException(
          "Plugin '" +
            plugin.id() +
            "': class " +
            plugin.clazz() +
            " does not implement " +
            contract.getSimpleName()
        );
      }
      return contract.cast(instance);
    } catch (ReflectiveOperationException | LinkageError e) {
      throw new IllegalStateException(
        "Plugin '" +
          plugin.id() +
          "': cannot instantiate " +
          plugin.clazz() +
          " (plugin-api version mismatch?)",
        e
      );
    }
  }
}
