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
package io.gravitee.singularitee.http.validation;

import com.fasterxml.jackson.databind.JsonNode;
import com.networknt.schema.Error;
import com.networknt.schema.Schema;
import com.networknt.schema.SchemaRegistry;
import com.networknt.schema.SchemaRegistryConfig;
import com.networknt.schema.SpecificationVersion;
import com.networknt.schema.path.PathType;
import io.gravitee.singularitee.http.json.Utils;
import java.io.InputStream;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;

/**
 * Validates inbound request payloads against per-endpoint JSON schemas (Draft 2020-12) loaded once
 * from {@code /llm-schemas.json}. Schemas are intentionally lenient ({@code additionalProperties}
 * allowed) so SDK-added fields don't break requests; they enforce required fields, types and enums.
 * The singleton is immutable after construction and safe to share across event loops.
 */
public final class PayloadValidator {

  public static final PayloadValidator INSTANCE = new PayloadValidator();

  private final Map<SchemaName, Schema> schemas = new EnumMap<>(SchemaName.class);

  private PayloadValidator() {
    try (InputStream in = PayloadValidator.class.getResourceAsStream("/llm-schemas.json")) {
      if (in == null) {
        throw new IllegalStateException("/llm-schemas.json not found on the classpath");
      }
      JsonNode root = Utils.OBJECT_MAPPER.get().readTree(in);
      // JSONPath instance locations ("$.messages") keep the client-facing error text stable.
      SchemaRegistry registry = SchemaRegistry.withDefaultDialect(
        SpecificationVersion.DRAFT_2020_12,
        builder ->
          builder.schemaRegistryConfig(
            SchemaRegistryConfig.builder().pathType(PathType.JSON_PATH).build()
          )
      );
      for (SchemaName name : SchemaName.values()) {
        JsonNode node = root.at(name.pointer());
        if (node.isMissingNode()) {
          throw new IllegalStateException("Missing schema definition: " + name.pointer());
        }
        schemas.put(name, registry.getSchema(node));
      }
    } catch (Exception e) {
      throw new IllegalStateException("Failed to load /llm-schemas.json", e);
    }
  }

  /** Returns the (sorted, de-duplicated) validation error messages, or an empty list if valid. */
  public List<String> validate(SchemaName name, JsonNode payload) {
    Schema schema = schemas.get(name);
    if (schema == null) {
      return List.of();
    }
    List<Error> errors = schema.validate(payload);
    if (errors.isEmpty()) {
      return List.of();
    }
    return errors.stream().map(PayloadValidator::describe).distinct().sorted().toList();
  }

  private static String describe(Error error) {
    return error.getInstanceLocation() + ": " + error.getMessage();
  }
}
