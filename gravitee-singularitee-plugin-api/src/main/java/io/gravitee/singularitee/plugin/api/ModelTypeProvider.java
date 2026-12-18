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

import io.gravitee.singularitee.engine.api.model.ModelConfigCodec;
import java.util.Locale;
import java.util.Objects;

/**
 * One {@code type:} a workspace may declare: its name, the codec of its YAML blocks and the
 * factory of its engine.
 *
 * @param <C>     the configuration the codec produces and the factory consumes
 * @param type    the string a workspace writes as {@code type:}, in lower case: the loader
 *                matches a workspace type in lower case
 * @param codec   parses the entry's blocks
 * @param factory builds the engine
 *
 * @author Rémi SULTAN (remi.sultan at graviteesource.com)
 * @author GraviteeSource Team
 */
public record ModelTypeProvider<C>(
  String type,
  ModelConfigCodec<C> codec,
  ModelEngineFactory<C> factory
) {
  public ModelTypeProvider {
    if (type == null || type.isBlank()) {
      throw new IllegalArgumentException("A model type needs a name");
    }
    if (!type.equals(type.toLowerCase(Locale.ENGLISH))) {
      throw new IllegalArgumentException("Model type '" + type + "' must be lower case");
    }
    Objects.requireNonNull(codec, "codec");
    Objects.requireNonNull(factory, "factory");
  }
}
