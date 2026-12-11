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

import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.Map;

/**
 * Binds the raw YAML blocks a {@link ModelConfigCodec} receives to typed definitions.
 *
 * @author Rémi SULTAN (remi.sultan at graviteesource.com)
 * @author GraviteeSource Team
 */
public final class ModelBlocks {

  private static final ObjectMapper MAPPER = new ObjectMapper();

  private ModelBlocks() {}

  /**
   * Binds the block named {@code key} to {@code type} with the type's own Jackson annotations.
   *
   * @return the bound block, or {@code null} when the entry has no such block or leaves it empty
   * @throws IllegalArgumentException when the block does not fit {@code type}
   */
  public static <T> T bind(Map<String, Object> blocks, String key, Class<T> type) {
    Object block = blocks == null ? null : blocks.get(key);
    if (block == null) {
      return null;
    }
    try {
      return MAPPER.convertValue(block, type);
    } catch (IllegalArgumentException e) {
      throw new IllegalArgumentException(key + ": " + rootMessage(e), e);
    }
  }

  private static String rootMessage(Throwable e) {
    Throwable cause = e;
    while (cause.getCause() != null && cause.getCause() != cause) {
      cause = cause.getCause();
    }
    String message = cause.getMessage();
    return message == null ? cause.toString() : message.lines().findFirst().orElse(message);
  }
}
