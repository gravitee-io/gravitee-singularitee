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
package io.gravitee.singularitee.engine.remote;

import static org.assertj.core.api.Assertions.assertThat;

import io.gravitee.singularitee.plugin.test.TestStepPlugins;
import io.gravitee.singularitee.workspace.YamlWorkspaceLoader;
import java.io.IOException;
import java.util.Map;
import org.junit.jupiter.api.Test;

/**
 * A client serves the core model types only. An entry of any other type is not served and a
 * step naming it fails when it runs, so the client reports each entry it leaves out.
 */
class ClientIgnoredModelsTest {

  private static final String WORKSPACE = """
    workspace:
      name: client
      models:
        - id: pii
          name: org/pii
          type: remote_classifer
        - id: llm
          name: org/llm
          type: llama_cpp
          llama_cpp:
            path: model.gguf
    """;

  @Test
  void a_client_reports_every_model_entry_it_does_not_serve() throws IOException {
    var ws = YamlWorkspaceLoader.loadFromString(
      WORKSPACE,
      null,
      null,
      TestStepPlugins.codecs(),
      Map.of()
    );

    assertThat(ClientPipelineExecutor.reportIgnoredModels(ws.rejectedModels()))
      .hasSize(2)
      .anySatisfy(line ->
        assertThat(line).startsWith("model 'pii': Unsupported model type: remote_classifer")
      )
      .anySatisfy(line ->
        assertThat(line).startsWith("model 'llm': Unsupported model type: llama_cpp")
      );
  }
}
