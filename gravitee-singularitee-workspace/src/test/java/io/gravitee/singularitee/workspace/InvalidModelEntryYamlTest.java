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

import static org.assertj.core.api.Assertions.assertThat;

import io.gravitee.singularitee.plugin.test.TestStepPlugins;
import io.gravitee.singularitee.workspace.YamlWorkspaceLoader.WorkspaceRequests;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * A model entry its engine cannot read is reported, not dropped: a server counts it as a
 * failed load, which is what fails startup under {@code ai.workspace.strict}.
 */
class InvalidModelEntryYamlTest {

  private static WorkspaceRequests load(Path tmp, String models) throws IOException {
    Path workspace = tmp.resolve("workspace.yaml");
    Files.writeString(workspace, "workspace:\n  name: test\n  models:\n" + models.indent(4));
    return YamlWorkspaceLoader.load(
      workspace,
      null,
      TestStepPlugins.codecs(),
      TestEngines.codecs()
    );
  }

  @Test
  void a_block_its_engine_cannot_read_is_reported(@TempDir Path tmp) throws IOException {
    WorkspaceRequests result = load(
      tmp,
      """
      - id: llm
        name: org/repo
        type: llama_cpp
        llama_cpp:
          path: m.gguf
          n_ctx: plenty
      """
    );

    assertThat(result.models()).isEmpty();
    assertThat(result.rejectedModels())
      .singleElement()
      .satisfies(model -> {
        assertThat(model.id()).isEqualTo("llm");
        assertThat(model.name()).isEqualTo("org/repo");
        assertThat(model.type()).isEqualTo("llama_cpp");
        assertThat(model.reason()).startsWith("llama_cpp:").contains("plenty");
      });
  }

  @Test
  void an_entry_without_a_type_is_reported(@TempDir Path tmp) throws IOException {
    WorkspaceRequests result = load(
      tmp,
      """
      - id: llm
        name: org/repo
        llama_cpp:
          path: m.gguf
      """
    );

    assertThat(result.models()).isEmpty();
    assertThat(result.rejectedModels())
      .singleElement()
      .satisfies(model -> {
        assertThat(model.id()).isEqualTo("llm");
        assertThat(model.reason()).startsWith("Missing model type").contains("llama_cpp", "regex");
      });
  }

  @Test
  void the_other_models_of_the_workspace_still_load(@TempDir Path tmp) throws IOException {
    WorkspaceRequests result = load(
      tmp,
      """
      - id: broken
        name: org/broken
        type: llama_cpp
        llama_cpp:
          n_ctx: plenty
      - id: llm
        name: org/repo
        type: llama_cpp
        llama_cpp:
          path: m.gguf
      """
    );

    assertThat(result.models())
      .singleElement()
      .satisfies(model -> assertThat(model.modelId()).isEqualTo("llm"));
    assertThat(result.rejectedModels())
      .singleElement()
      .satisfies(model -> assertThat(model.id()).isEqualTo("broken"));
  }
}
