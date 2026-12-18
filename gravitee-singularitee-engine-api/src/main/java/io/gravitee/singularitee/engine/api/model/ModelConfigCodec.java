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
package io.gravitee.singularitee.engine.api.model;

import java.util.Map;

/**
 * Parses and validates the YAML blocks of one model type into its configuration. Counterpart
 * of the step config codec: the workspace loader knows no model type by name and hands each
 * entry to the codec registered for its {@code type:}.
 *
 * @param <C> the configuration this codec produces
 *
 * @author Rémi SULTAN (remi.sultan at graviteesource.com)
 * @author GraviteeSource Team
 */
@FunctionalInterface
public interface ModelConfigCodec<C> {
  /**
   * @param modelId the entry's id, for error messages
   * @param blocks  every top-level key of the model entry that is not a common key, as raw
   *                YAML values. All of them rather than the one named after the type, because
   *                a type may read two
   * @param ctx     what the workspace offers beyond the entry itself
   * @return the configuration, never {@code null}
   * @throws IllegalArgumentException when a block is missing or invalid
   */
  C parse(String modelId, Map<String, Object> blocks, ModelCodecContext ctx);
}
