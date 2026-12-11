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

import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** The common keys of a model entry travel unchanged around its typed configuration. */
class ModelLoadRequestTest {

  @Test
  void unset_keys_are_empty_rather_than_null() {
    var request = new ModelLoadRequest<>(null, null, "t", "config", null, null, null, true, null);

    assertThat(request.modelId()).isEmpty();
    assertThat(request.modelName()).isEmpty();
    assertThat(request.task()).isEmpty();
    assertThat(request.downloadExclude()).isEmpty();
    assertThat(request.modalities()).isEmpty();
  }

  @Test
  void a_new_configuration_keeps_every_common_key() {
    var request = new ModelLoadRequest<>(
      "llm",
      "org/repo",
      "t",
      "config",
      MemoryCheckPolicyType.FAIL,
      List.of("*.bin"),
      "text-generation",
      false,
      List.of("text", "image")
    );

    ModelLoadRequest<Integer> resolved = request.withConfig(42);

    assertThat(resolved.config()).isEqualTo(42);
    assertThat(resolved).usingRecursiveComparison().ignoringFields("config").isEqualTo(request);
  }

  @Test
  void a_template_is_looked_up_by_id() {
    var ctx = new ModelCodecContext(Map.of("judge", "{{ state }}"));

    assertThat(ctx.template("judge")).isEqualTo("{{ state }}");
    assertThat(ctx.template("absent")).isNull();
    assertThat(ModelCodecContext.EMPTY.template("judge")).isNull();
  }
}
