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

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** A raw YAML block binds to the typed definition of the engine that owns it. */
class ModelBlocksTest {

  @JsonIgnoreProperties(ignoreUnknown = true)
  record EngineDef(
    @JsonProperty("path") String path,
    @JsonProperty("n_ctx") int nCtx,
    @JsonProperty("labels") List<String> labels
  ) {}

  @Test
  void a_block_binds_through_the_annotations_of_its_type() {
    Map<String, Object> blocks = Map.of(
      "engine",
      Map.of("path", "m.gguf", "n_ctx", 4096, "labels", List.of("a", "b"), "unknown", true)
    );

    EngineDef def = ModelBlocks.bind(blocks, "engine", EngineDef.class);

    assertThat(def).isEqualTo(new EngineDef("m.gguf", 4096, List.of("a", "b")));
  }

  @Test
  void an_absent_block_is_null() {
    assertThat(ModelBlocks.bind(Map.of(), "engine", EngineDef.class)).isNull();
    assertThat(ModelBlocks.bind(null, "engine", EngineDef.class)).isNull();
  }

  @Test
  void a_block_that_does_not_fit_names_its_key() {
    Map<String, Object> blocks = Map.of("engine", Map.of("n_ctx", "plenty"));

    assertThatThrownBy(() -> ModelBlocks.bind(blocks, "engine", EngineDef.class))
      .isInstanceOf(IllegalArgumentException.class)
      .hasMessageStartingWith("engine: ");
  }
}
