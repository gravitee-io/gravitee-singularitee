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

import io.gravitee.singularitee.engine.api.ModelEngine;
import io.gravitee.singularitee.engine.api.model.ModelConfigCodec;
import io.gravitee.singularitee.engine.api.model.ModelLoadRequest;
import io.gravitee.singularitee.inference.api.ClientFacingException;
import io.reactivex.rxjava3.core.Single;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The engines of this process and the model types they serve. Counterpart of
 * {@link StepPlugins}: assembled once at boot, then read by the workspace loader (the codecs)
 * and by the model service (the factories).
 *
 * @author Rémi SULTAN (remi.sultan at graviteesource.com)
 * @author GraviteeSource Team
 */
public final class EnginePlugins {

  private static final Logger LOGGER = LoggerFactory.getLogger(EnginePlugins.class);

  private final List<EnginePlugin> plugins;
  private volatile Map<String, ModelTypeProvider<?>> providers;
  private volatile EngineServices services;

  private EnginePlugins(List<EnginePlugin> plugins, Map<String, ModelTypeProvider<?>> providers) {
    this.plugins = plugins;
    this.providers = providers;
  }

  /**
   * Collects the model types of {@code plugins}, in order. Touches no native library.
   *
   * @throws IllegalStateException when two engines serve the same type
   */
  public static EnginePlugins assemble(List<? extends EnginePlugin> plugins) {
    Map<String, ModelTypeProvider<?>> providers = new LinkedHashMap<>();
    Map<String, EnginePlugin> owners = new LinkedHashMap<>();
    for (EnginePlugin plugin : plugins) {
      for (ModelTypeProvider<?> provider : plugin.modelTypes()) {
        EnginePlugin other = owners.putIfAbsent(provider.type(), plugin);
        if (other != null) {
          throw new IllegalStateException(
            "Model type '" +
              provider.type() +
              "' is served by two engines: " +
              other.getClass().getName() +
              " and " +
              plugin.getClass().getName()
          );
        }
        providers.put(provider.type(), provider);
      }
    }
    return new EnginePlugins(List.copyOf(plugins), providers);
  }

  /** No engine at all: every engine model type is unknown. */
  public static EnginePlugins none() {
    return assemble(List.of());
  }

  /** The codec of every model type, keyed by type name, for the workspace loader. */
  public Map<String, ModelConfigCodec<?>> codecs() {
    Map<String, ModelConfigCodec<?>> codecs = new LinkedHashMap<>();
    providers.forEach((type, provider) -> codecs.put(type, provider.codec()));
    return codecs;
  }

  /** The model types that can be loaded, in declaration order. */
  public Set<String> types() {
    return providers.keySet();
  }

  /**
   * Hands the core's services to every engine and lets each prepare its process-wide state. An
   * engine that fails is logged and its types are dropped, so the others keep serving.
   */
  public void initialize(EngineServices engineServices) {
    Map<String, ModelTypeProvider<?>> usable = new LinkedHashMap<>(providers);
    for (EnginePlugin plugin : plugins) {
      try {
        plugin.initialize(engineServices);
      } catch (Exception | LinkageError e) {
        List<String> dropped = new ArrayList<>();
        for (ModelTypeProvider<?> provider : plugin.modelTypes()) {
          usable.remove(provider.type());
          dropped.add(provider.type());
        }
        LOGGER.warn(
          "Engine {} is unavailable, model types {} are not served: {}",
          plugin.getClass().getSimpleName(),
          dropped,
          e.toString()
        );
      }
    }
    this.services = engineServices;
    this.providers = usable;
  }

  /**
   * Builds the engine of {@code request} through the factory of its type.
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
    if (services == null) {
      return Single.error(new IllegalStateException("Engines are not initialized"));
    }
    return load(provider, request, services);
  }

  /** Releases every engine's process-wide state. */
  public void shutdown() {
    for (EnginePlugin plugin : plugins) {
      try {
        plugin.shutdown();
      } catch (RuntimeException | LinkageError e) {
        LOGGER.warn(
          "Engine {} failed to shut down: {}",
          plugin.getClass().getSimpleName(),
          e.toString()
        );
      }
    }
  }

  // The request was parsed by the codec registered under the same type name as the factory.
  @SuppressWarnings("unchecked")
  private static <C> Single<ModelEngine> load(
    ModelTypeProvider<C> provider,
    ModelLoadRequest<?> request,
    EngineServices services
  ) {
    return Single.defer(() -> provider.factory().load((ModelLoadRequest<C>) request, services));
  }
}
