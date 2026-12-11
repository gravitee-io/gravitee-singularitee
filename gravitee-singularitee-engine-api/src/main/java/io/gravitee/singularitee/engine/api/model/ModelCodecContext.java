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
 * What a model config codec may consult beyond the model entry it parses. The loader builds
 * one per workspace; codecs read from it and never mutate it.
 *
 * @param templates named workspace templates, id to resolved source
 *
 * @author Rémi SULTAN (remi.sultan at graviteesource.com)
 * @author GraviteeSource Team
 */
public record ModelCodecContext(Map<String, String> templates) {
  /** A context for a workspace that declares no template. */
  public static final ModelCodecContext EMPTY = new ModelCodecContext(Map.of());

  public ModelCodecContext {
    templates = templates == null ? Map.of() : Map.copyOf(templates);
  }

  /** The source of the {@code templates:} entry named {@code id}, or {@code null} when there is none. */
  public String template(String id) {
    return id == null ? null : templates.get(id);
  }
}
