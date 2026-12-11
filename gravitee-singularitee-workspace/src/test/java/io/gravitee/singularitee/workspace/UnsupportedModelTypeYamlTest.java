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
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * A model whose {@code type:} no engine serves is reported, not dropped: a server counts it
 * as a failed load, which is what fails startup under {@code ai.workspace.strict}.
 */
class UnsupportedModelTypeYamlTest {

  private static Path workspace(Path tmp, String type) throws IOException {
    Path workspace = tmp.resolve("workspace.yaml");
    Files.writeString(
      workspace,
      """
      workspace:
        name: test
        models:
          - id: llm
            name: org/repo
            type: %s
            llama_cpp:
              path: m.gguf
      """.formatted(type)
    );
    return workspace;
  }

  @Test
  void a_type_of_an_engine_this_process_lacks_is_reported(@TempDir Path tmp) throws IOException {
    WorkspaceRequests result = YamlWorkspaceLoader.load(
      workspace(tmp, "llama_cpp"),
      null,
      TestStepPlugins.codecs(),
      Map.of()
    );

    assertThat(result.models()).isEmpty();
    assertThat(result.unsupportedModels())
      .singleElement()
      .satisfies(model -> {
        assertThat(model.id()).isEqualTo("llm");
        assertThat(model.name()).isEqualTo("org/repo");
        assertThat(model.type()).isEqualTo("llama_cpp");
        assertThat(model.reason())
          .startsWith("Unsupported model type: llama_cpp")
          .contains("remote_llm", "regex");
      });
  }

  @Test
  void the_same_type_loads_once_its_engine_is_there(@TempDir Path tmp) throws IOException {
    WorkspaceRequests result = YamlWorkspaceLoader.load(
      workspace(tmp, "llama_cpp"),
      null,
      TestStepPlugins.codecs(),
      TestEngines.codecs()
    );

    assertThat(result.unsupportedModels()).isEmpty();
    assertThat(result.models())
      .singleElement()
      .satisfies(model -> assertThat(model.type()).isEqualTo("llama_cpp"));
  }

  @Test
  void a_misspelt_type_is_reported_with_the_types_served(@TempDir Path tmp) throws IOException {
    WorkspaceRequests result = YamlWorkspaceLoader.load(
      workspace(tmp, "lama_cpp"),
      null,
      TestStepPlugins.codecs(),
      TestEngines.codecs()
    );

    assertThat(result.models()).isEmpty();
    assertThat(result.unsupportedModels())
      .singleElement()
      .satisfies(model ->
        assertThat(model.reason())
          .startsWith("Unsupported model type: lama_cpp")
          .contains("llama_cpp", "vllm", "onnx_classifier", "gliner_ner")
      );
  }

  @Test
  void a_type_is_matched_whatever_its_case(@TempDir Path tmp) throws IOException {
    WorkspaceRequests result = YamlWorkspaceLoader.load(
      workspace(tmp, "LLAMA_CPP"),
      null,
      TestStepPlugins.codecs(),
      TestEngines.codecs()
    );

    assertThat(result.unsupportedModels()).isEmpty();
    assertThat(result.models()).hasSize(1);
  }
}
