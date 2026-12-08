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
package io.gravitee.singularitee.e2e.encoder;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import io.gravitee.singularitee.e2e.E2e;
import io.gravitee.singularitee.e2e.SingulariteeServer;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;

/**
 * A causal llama.cpp embedder accepts an input up to the limit it announces.
 *
 * <p>The workspace runs Qwen3-Embedding with {@code n_ctx} 512 over 8 sequences. A causal model
 * decodes through the KV cache, so a cache split per sequence would hold 256 tokens only and fail
 * an input between that and the announced 512.
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class LlamaCppCausalEncoderInputLimitE2ETest {

  private static final String BACKEND = "embed-llamacpp";
  private static final String MODEL = "text-embedding";

  private SingulariteeServer server;
  private String skip;

  @BeforeAll
  void start() throws Exception {
    skip = E2e.skipReason(BACKEND, List.of("Qwen/Qwen3-Embedding-0.6B-GGUF"));
    if (skip == null) {
      var workspace = Path.of(
        getClass().getResource("/workspaces/encoder-kv-llamacpp.yaml").toURI()
      );
      server = SingulariteeServer.start(workspace, List.of(MODEL));
    }
  }

  @BeforeEach
  void runsOnlyWhenSelected() {
    assumeTrue(skip == null, skip);
  }

  @AfterAll
  void stop() {
    if (server != null) {
      server.close();
    }
  }

  @Test
  void an_input_over_a_per_sequence_share_of_the_context_is_embedded() throws Exception {
    var answer = server.embed(MODEL, words(300));

    assertThat(answer.status()).as(answer.body().toString()).isEqualTo(200);
    assertThat(answer.body().path("usage").path("prompt_tokens").asInt()).isBetween(257, 512);
  }

  @Test
  void an_input_of_exactly_the_announced_limit_is_embedded() throws Exception {
    var answer = server.embed(MODEL, words(512));

    assertThat(answer.status()).as(answer.body().toString()).isEqualTo(200);
    assertThat(answer.body().path("usage").path("prompt_tokens").asInt()).isEqualTo(512);
  }

  @Test
  void an_input_over_the_context_is_a_bad_request() throws Exception {
    var answer = server.embed(MODEL, words(600));

    assertThat(answer.status()).as(answer.body().toString()).isEqualTo(400);
    assertThat(answer.body().path("error").path("message").asText()).endsWith(
      "more than the 512 this model accepts"
    );
    assertThat(server.embed(MODEL, "still serving").status()).isEqualTo(200);
  }

  private static String words(int count) {
    return "hello ".repeat(count).strip();
  }
}
