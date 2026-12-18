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
package io.gravitee.singularitee.standalone.vertx;

import static org.assertj.core.api.Assertions.assertThat;

import io.gravitee.singularitee.workspace.YamlWorkspaceLoader.RejectedModel;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * A model the loader rejected (a type this distribution does not serve, a block its engine
 * refuses) is a failed model load, which is what strict mode fails startup on.
 */
class UnsupportedModelTypeTest {

  @Test
  void an_unsupported_model_is_a_load_failure() {
    List<String> failures = new ArrayList<>();

    WorkspaceLoaderComponent.reportRejectedModels(
      List.of(
        new RejectedModel(
          "llm",
          "org/repo",
          "llama_cpp",
          "Unsupported model type: llama_cpp. Supported types: vllm"
        )
      ),
      failures
    );

    assertThat(failures).containsExactly(
      "model 'llm': Unsupported model type: llama_cpp. Supported types: vllm"
    );
  }

  @Test
  void a_model_without_an_id_is_named_by_its_name() {
    List<String> failures = new ArrayList<>();

    WorkspaceLoaderComponent.reportRejectedModels(
      List.of(new RejectedModel(null, "org/repo", "lama_cpp", "Unsupported model type: lama_cpp")),
      failures
    );

    assertThat(failures).containsExactly("model 'org/repo': Unsupported model type: lama_cpp");
  }

  @Test
  void a_block_its_engine_refuses_is_a_load_failure() {
    List<String> failures = new ArrayList<>();

    WorkspaceLoaderComponent.reportRejectedModels(
      List.of(
        new RejectedModel("llm", "org/repo", "llama_cpp", "llama_cpp: n_ctx is not a number")
      ),
      failures
    );

    assertThat(failures).containsExactly("model 'llm': llama_cpp: n_ctx is not a number");
  }
}
