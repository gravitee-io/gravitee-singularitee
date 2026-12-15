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
package io.gravitee.singularitee.e2e.toolcalls;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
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
 * A llama.cpp reply that goes on after its first tool call runs to its own end.
 *
 * <p>The schema pins the reply to a closed tool call followed by more text, so the generation
 * has to continue past the closing marker. At that marker llama.cpp sets a tool-call finish
 * reason on a conversation that keeps generating. With a single sequence in flight, a batch
 * engine that reads the finish reason as "nothing is generating any more" takes the backend for
 * dead and fails the sequence as stalled: the reply is cut at the marker and ends on
 * {@code finish_reason: "stop"}.
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class LlamaCppToolCallContinuationE2ETest {

  private static final String BACKEND = "llm-llamacpp";
  private static final String PIPELINE = "agent";
  private static final String AFTER_THE_CALL = "the reply went on";
  private static final String REQUEST = """
    {
      "model": "agent",
      "messages": [{"role": "user", "content": "Reply with the JSON document."}],
      "temperature": 0,
      "max_tokens": 200,
      "response_format": {"type": "json_schema", "json_schema": {"name": "reply", "schema": {
        "type": "object",
        "additionalProperties": false,
        "required": ["call", "after"],
        "properties": {
          "call": {"const": "<tool_call>first</tool_call>"},
          "after": {"const": "the reply went on"}
        }
      }}}
    }
    """;

  private SingulariteeServer server;
  private String skip;

  @BeforeAll
  void start() throws Exception {
    skip = E2e.skipReason(BACKEND, List.of("Qwen/Qwen3-0.6B-GGUF"));
    if (skip == null) {
      var workspace = Path.of(
        getClass().getResource("/workspaces/tool-call-continuation-llamacpp.yaml").toURI()
      );
      server = SingulariteeServer.start(workspace, List.of(PIPELINE));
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
  void a_reply_that_goes_on_after_its_first_tool_call_is_not_cut() throws Exception {
    JsonNode choice = server
      .post("/v1/chat/completions", new ObjectMapper().readTree(REQUEST))
      .path("choices")
      .path(0);

    assertThat(choice.path("message").path("content").asText()).contains(AFTER_THE_CALL);
    assertThat(choice.path("finish_reason").asText()).isEqualTo("tool_calls");
  }
}
