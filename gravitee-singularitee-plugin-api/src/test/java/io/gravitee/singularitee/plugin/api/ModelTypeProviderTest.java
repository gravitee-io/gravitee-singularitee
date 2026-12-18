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

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;

/**
 * A workspace {@code type:} is matched in lower case, so a provider declaring another case
 * would be listed as served and never reached.
 */
class ModelTypeProviderTest {

  @Test
  void a_type_that_is_not_lower_case_is_refused() {
    assertThatThrownBy(() -> provider("My_Type"))
      .isInstanceOf(IllegalArgumentException.class)
      .hasMessageContaining("My_Type")
      .hasMessageContaining("lower case");
  }

  @Test
  void a_lower_case_type_is_accepted() {
    assertThat(provider("my_type").type()).isEqualTo("my_type");
  }

  private static ModelTypeProvider<String> provider(String type) {
    return new ModelTypeProvider<String>(
      type,
      (modelId, blocks, ctx) -> "config of " + modelId,
      (request, services) -> null
    );
  }
}
