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
import io.reactivex.rxjava3.core.Flowable;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/**
 * The Responses {@code usage} block carries both detail objects on every path, zeros
 * included: a typed client that requires them cannot parse a reply without, and the
 * reasoning share of {@code output_tokens} is not derivable from the totals.
 */
class ResponsesUsageDetailsTest {

  private static final ObjectMapper MAPPER = new ObjectMapper();

  private static TokenMessage finWithReasoningAndTools() {
    return TokenMessage.builder()
      .isFinal(true)
      .finishReason("stop")
      .promptTokens(11)
      .completionTokens(30)
      .reasoningTokens(12)
      .toolTokens(5)
      .build();
  }

  private static TokenMessage finWithTotalsOnly() {
    return TokenMessage.builder()
      .isFinal(true)
      .finishReason("stop")
      .promptTokens(11)
      .completionTokens(30)
      .build();
  }

  private static JsonNode unaryUsage(TokenMessage... tokens) {
    SequenceAccumulator accumulator = new SequenceAccumulator();
    for (TokenMessage token : tokens) {
      accumulator.add(token);
    }
    return InferenceResponseFormatter.buildResponsesResponse(
      "test-model",
      accumulator,
      Map.of()
    ).path("usage");
  }

  private static JsonNode terminalUsage(List<ServerEvent> events) {
    try {
      JsonNode terminal = MAPPER.readTree(events.get(events.size() - 1).data());
      assertThat(terminal.path("type").asText()).isEqualTo("response.completed");
      return terminal.at("/response/usage");
    } catch (Exception e) {
      throw new RuntimeException(e);
    }
  }

  private static JsonNode liveUsage(TokenMessage... tokens) {
    return terminalUsage(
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

  private static JsonNode bufferedUsage(TokenMessage... tokens) {
    return terminalUsage(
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

  private static void assertBreakdown(JsonNode usage) {
    assertThat(usage.path("input_tokens").asInt()).isEqualTo(11);
    assertThat(usage.path("output_tokens").asInt()).isEqualTo(30);
    assertThat(usage.path("total_tokens").asInt()).isEqualTo(41);
    assertThat(usage.at("/input_tokens_details/cached_tokens").isInt()).isTrue();
    assertThat(usage.at("/input_tokens_details/cached_tokens").asInt()).isZero();
    assertThat(usage.at("/output_tokens_details/reasoning_tokens").asInt()).isEqualTo(12);
    assertThat(usage.at("/output_tokens_details/tool_tokens").asInt()).isEqualTo(5);
    assertThat(usage.at("/output_tokens_details/answer_tokens").asInt()).isEqualTo(13);
  }

  private static void assertZeroedDetails(JsonNode usage) {
    assertThat(usage.path("output_tokens").asInt()).isEqualTo(30);
    assertThat(usage.at("/input_tokens_details/cached_tokens").isInt()).isTrue();
    assertThat(usage.at("/input_tokens_details/cached_tokens").asInt()).isZero();
    assertThat(usage.at("/output_tokens_details/reasoning_tokens").isInt()).isTrue();
    assertThat(usage.at("/output_tokens_details/reasoning_tokens").asInt()).isZero();
    assertThat(usage.at("/output_tokens_details/tool_tokens").asInt()).isZero();
    assertThat(usage.at("/output_tokens_details/answer_tokens").asInt()).isEqualTo(30);
  }

  @Test
  void nonStreamingUsageBreaksOutputTokensDown() {
    assertBreakdown(unaryUsage(TokenMessage.contentDelta("Hello"), finWithReasoningAndTools()));
  }

  @Test
  void nonStreamingUsageWritesZeroedDetailsWhenTheEngineReportsNone() {
    assertZeroedDetails(unaryUsage(TokenMessage.contentDelta("Hello"), finWithTotalsOnly()));
  }

  @Test
  void liveStreamUsageBreaksOutputTokensDown() {
    assertBreakdown(liveUsage(TokenMessage.contentDelta("Hello"), finWithReasoningAndTools()));
  }

  @Test
  void liveStreamUsageWritesZeroedDetailsWhenTheEngineReportsNone() {
    assertZeroedDetails(liveUsage(TokenMessage.contentDelta("Hello"), finWithTotalsOnly()));
  }

  @Test
  void bufferedStreamUsageBreaksOutputTokensDown() {
    assertBreakdown(bufferedUsage(TokenMessage.contentDelta("Hello"), finWithReasoningAndTools()));
  }

  @Test
  void bufferedStreamUsageWritesZeroedDetailsWhenTheEngineReportsNone() {
    assertZeroedDetails(bufferedUsage(TokenMessage.contentDelta("Hello"), finWithTotalsOnly()));
  }
}
