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
 * A llama.cpp encoder refuses an input longer than it can decode as a 400, and keeps serving.
 *
 * <p>The workspace sets {@code n_batch} and {@code n_ubatch} to 2048 on bge-small-en-v1.5, whose
 * training context is 512: only that training context bounds the input. Without the check a
 * 513-token input passed to llama.cpp read past the position embeddings and aborted the process.
 * The input repeats a word that is one token, so {@code n} words are {@code n} tokens; the 200
 * answer's {@code usage} pins that count.
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class LlamaCppEncoderInputLimitE2ETest {

  private static final String BACKEND = "embed-llamacpp";
  private static final String MODEL = "text-embedding";
  private static final int TRAINING_CONTEXT = 512;

  private SingulariteeServer server;
  private String skip;

  @BeforeAll
  void start() throws Exception {
    skip = E2e.skipReason(BACKEND, List.of("CompendiumLabs/bge-small-en-v1.5-gguf"));
    if (skip == null) {
      var workspace = Path.of(
        getClass().getResource("/workspaces/encoder-limit-llamacpp.yaml").toURI()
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
  void an_input_of_exactly_the_training_context_is_embedded() throws Exception {
    var answer = server.embed(MODEL, words(TRAINING_CONTEXT));

    assertThat(answer.status()).as(answer.body().toString()).isEqualTo(200);
    assertThat(answer.body().path("usage").path("prompt_tokens").asInt()).isEqualTo(
      TRAINING_CONTEXT
    );
    assertThat(answer.body().path("data").path(0).path("embedding").size()).isEqualTo(384);
  }

  @Test
  void one_token_over_the_training_context_is_a_bad_request_and_the_server_keeps_serving()
    throws Exception {
    var answer = server.embed(MODEL, words(TRAINING_CONTEXT + 1));

    assertThat(answer.status()).as(answer.body().toString()).isEqualTo(400);
    assertThat(answer.body().path("error").path("message").asText()).isEqualTo(
      "Input is 513 tokens, more than the 512 this model accepts"
    );
    assertThat(server.isAlive()).isTrue();
    assertThat(server.embed(MODEL, "still serving").status()).isEqualTo(200);
  }

  @Test
  void an_input_beyond_the_batch_is_a_bad_request_too() throws Exception {
    var answer = server.embed(MODEL, words(3000));

    assertThat(answer.status()).as(answer.body().toString()).isEqualTo(400);
    assertThat(server.embed(MODEL, "still serving").status()).isEqualTo(200);
  }

  private static String words(int count) {
    return "hello ".repeat(count).strip();
  }
}
