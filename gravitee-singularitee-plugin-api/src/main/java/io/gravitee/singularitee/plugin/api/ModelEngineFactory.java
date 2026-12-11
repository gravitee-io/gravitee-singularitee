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
import io.gravitee.singularitee.engine.api.model.ModelLoadRequest;
import io.reactivex.rxjava3.core.Single;

/**
 * Builds the engine of one model type. An implementation knows exactly one inference library
 * and owns everything that library needs, the download of the weights included.
 *
 * @param <C> the configuration of the model type
 *
 * @author Rémi SULTAN (remi.sultan at graviteesource.com)
 * @author GraviteeSource Team
 */
@FunctionalInterface
public interface ModelEngineFactory<C> {
  /**
   * Resolves what the model needs and builds its engine. The engine is not started: the model
   * registry starts it. The returned {@code Single} chooses its own threads; nothing blocks
   * the caller. Every step that touches the inference library goes through
   * {@link EngineLinkage#checked}, so a class or a native library that does not link fails the
   * load instead of leaving it pending.
   */
  Single<ModelEngine> load(ModelLoadRequest<C> request, EngineServices services);
}
