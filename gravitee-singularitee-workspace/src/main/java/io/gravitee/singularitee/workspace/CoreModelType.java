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
package io.gravitee.singularitee.workspace;

import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Optional;

/**
 * The model types the platform provides itself: the {@code remote_*} proxies to another
 * server and the pure Java models that run in-process on a server or a client. Every other
 * value of the workspace {@code type:} key belongs to an engine, which declares it with the
 * codec of its configuration block.
 *
 * @author Rémi SULTAN (remi.sultan at graviteesource.com)
 * @author GraviteeSource Team
 */
public enum CoreModelType {
  REMOTE_LLM("remote_llm"),
  REMOTE_CLASSIFIER("remote_classifier"),
  REMOTE_EMBEDDING("remote_embedding"),
  REMOTE_RERANKER("remote_reranker"),
  REMOTE_DECISION("remote_decision"),
  REGEX("regex"),
  COMPOSITE_CLASSIFIER("composite_classifier"),
  LLM_TOKEN_CLASSIFIER("llm_token_classifier");

  private final String yamlKey;

  CoreModelType(String yamlKey) {
    this.yamlKey = yamlKey;
  }

  /** The value of the workspace {@code type:} key. */
  public String yamlKey() {
    return yamlKey;
  }

  /** Whether this type proxies a model served by a {@code remote:} endpoint. */
  public boolean isRemote() {
    return switch (this) {
      case
        REMOTE_LLM,
        REMOTE_CLASSIFIER,
        REMOTE_EMBEDDING,
        REMOTE_RERANKER,
        REMOTE_DECISION -> true;
      case REGEX, COMPOSITE_CLASSIFIER, LLM_TOKEN_CLASSIFIER -> false;
    };
  }

  /**
   * Whether this type is a pure Java engine that runs in-process on either server or client
   * with no native library, no GPU and no gRPC call.
   */
  public boolean isClientLocal() {
    return !isRemote();
  }

  /** The wire names of every core type, in declaration order. */
  public static List<String> names() {
    return Arrays.stream(values()).map(CoreModelType::yamlKey).toList();
  }

  /** The core type a {@code type:} value names (case-insensitive), empty when it names none. */
  public static Optional<CoreModelType> find(String typeStr) {
    if (typeStr == null || typeStr.isBlank()) {
      return Optional.empty();
    }
    String normalized = typeStr.toLowerCase(Locale.ENGLISH);
    return Arrays.stream(values())
      .filter(type -> type.yamlKey.equals(normalized))
      .findFirst();
  }

  /**
   * The core type a {@code type:} value names.
   *
   * @throws IllegalArgumentException when the value names no core type
   */
  public static CoreModelType parse(String typeStr) {
    return find(typeStr).orElseThrow(() ->
      new IllegalArgumentException(
        "'" + typeStr + "' is not a core model type. Core types: " + String.join(", ", names())
      )
    );
  }
}
