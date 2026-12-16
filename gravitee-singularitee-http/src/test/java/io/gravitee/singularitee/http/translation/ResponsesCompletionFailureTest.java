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
package io.gravitee.singularitee.http.translation;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.gravitee.singularitee.protocol.FinishReason;
import io.gravitee.singularitee.protocol.InferResponse;
import io.gravitee.singularitee.protocol.LengthLimit;
import io.gravitee.singularitee.protocol.ResponseCompleted;
import io.gravitee.singularitee.protocol.ResponseEventType;
import io.gravitee.singularitee.protocol.TokenUsage;
import io.reactivex.rxjava3.core.Flowable;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/**
 * A completion with no usable answer (a stalled backend, a generation that never started, a prompt
 * that does not fit the context) is a {@code failed} response on the Responses API, not a
 * {@code completed} or {@code incomplete} one. Chat and Completions keep their finish reasons.
 */
class ResponsesCompletionFailureTest {

  private static final ObjectMapper MAPPER = new ObjectMapper();

  private static TokenMessage completed(FinishReason reason, LengthLimit limit) {
    return WriteStreamTokenAdapter.toTokenMessage(
      InferResponse.newBuilder()
        .setEventType(ResponseEventType.RESPONSE_EVENT_TYPE_COMPLETED)
        .setResponseCompleted(
          ResponseCompleted.newBuilder()
            .setFinishReason(reason)
            .setLengthLimit(limit)
            .setUsage(TokenUsage.newBuilder().setPromptTokens(3).setCompletionTokens(7))
        )
        .build()
    );
  }

  private static TokenMessage completed(FinishReason reason) {
    return completed(reason, LengthLimit.LENGTH_LIMIT_UNSPECIFIED);
  }

  private static JsonNode nonStreaming(TokenMessage... tokens) {
    SequenceAccumulator accumulator = new SequenceAccumulator();
    for (TokenMessage token : tokens) {
      accumulator.add(token);
    }
    return InferenceResponseFormatter.buildResponsesResponse("test-model", accumulator, Map.of());
  }

  private static JsonNode lastLive(TokenMessage... tokens) {
    return last(
      InferenceResponseFormatter.responsesStreamEvents(
        Flowable.fromArray(tokens),
        "test-model",
        null,
        null
      )
        .toList()
        .blockingGet()
    );
  }

  private static JsonNode lastBuffered(TokenMessage... tokens) {
    return last(
      InferenceResponseFormatter.responsesBufferedStreamEvents(
        Flowable.fromArray(tokens),
        "test-model",
        null,
        Map.of()
      )
        .toList()
        .blockingGet()
    );
  }

  private static JsonNode last(List<ServerEvent> events) {
    List<JsonNode> parsed = new ArrayList<>();
    for (ServerEvent e : events) {
      try {
        parsed.add(MAPPER.readTree(e.data()));
      } catch (Exception ex) {
        throw new RuntimeException(ex);
      }
    }
    return parsed.get(parsed.size() - 1);
  }

  private static void assertFailed(JsonNode response, String code) {
    assertThat(response.path("status").asText()).isEqualTo("failed");
    assertThat(response.at("/error/code").asText()).isEqualTo(code);
    assertThat(response.at("/error/message").asText()).isNotBlank();
    assertThat(response.has("incomplete_details")).isFalse();
  }

  @Test
  void a_stalled_generation_fails_and_keeps_its_partial_output() {
    TokenMessage partial = TokenMessage.contentDelta("One, two");
    TokenMessage stalled = completed(FinishReason.FINISH_REASON_STALLED);

    JsonNode response = nonStreaming(partial, stalled);
    assertFailed(response, "server_error");
    assertThat(response.at("/output/0/status").asText()).isEqualTo("incomplete");
    assertThat(response.at("/output/0/content/0/text").asText()).isEqualTo("One, two");

    JsonNode live = lastLive(partial, stalled);
    assertThat(live.path("type").asText()).isEqualTo("response.failed");
    assertFailed(live.path("response"), "server_error");

    JsonNode buffered = lastBuffered(partial, stalled);
    assertThat(buffered.path("type").asText()).isEqualTo("response.failed");
    assertFailed(buffered.path("response"), "server_error");
  }

  @Test
  void a_generation_that_never_started_fails() {
    JsonNode response = nonStreaming(completed(FinishReason.FINISH_REASON_START_FAILED));

    assertFailed(response, "server_error");
    assertThat(response.path("output")).isEmpty();
  }

  @Test
  void a_prompt_that_does_not_fit_fails_as_an_invalid_prompt() {
    TokenMessage overflow = completed(
      FinishReason.FINISH_REASON_LENGTH,
      LengthLimit.LENGTH_LIMIT_PROMPT
    );

    assertFailed(nonStreaming(overflow), "invalid_prompt");
    JsonNode live = lastLive(overflow);
    assertThat(live.path("type").asText()).isEqualTo("response.failed");
    assertFailed(live.path("response"), "invalid_prompt");
    JsonNode buffered = lastBuffered(overflow);
    assertThat(buffered.path("type").asText()).isEqualTo("response.failed");
    assertFailed(buffered.path("response"), "invalid_prompt");
  }

  @Test
  void a_generation_cut_while_answering_stays_incomplete() {
    for (LengthLimit limit : List.of(
      LengthLimit.LENGTH_LIMIT_MAX_TOKENS,
      LengthLimit.LENGTH_LIMIT_CONTEXT,
      LengthLimit.LENGTH_LIMIT_UNSPECIFIED
    )) {
      assertCutStaysIncomplete(limit);
    }
  }

  private static void assertCutStaysIncomplete(LengthLimit limit) {
    JsonNode response = nonStreaming(
      TokenMessage.contentDelta("One, two, th"),
      completed(FinishReason.FINISH_REASON_LENGTH, limit)
    );

    assertThat(response.path("status").asText()).isEqualTo("incomplete");
    assertThat(response.at("/incomplete_details/reason").asText()).isEqualTo("max_output_tokens");
    assertThat(response.has("error")).isFalse();
  }

  @Test
  void chat_and_completions_keep_their_finish_reasons() {
    assertThat(completed(FinishReason.FINISH_REASON_STALLED).finishReason()).isEqualTo("stop");
    assertThat(completed(FinishReason.FINISH_REASON_START_FAILED).finishReason()).isEqualTo("stop");
    assertThat(
      completed(FinishReason.FINISH_REASON_LENGTH, LengthLimit.LENGTH_LIMIT_PROMPT).finishReason()
    ).isEqualTo("length");
  }
}
