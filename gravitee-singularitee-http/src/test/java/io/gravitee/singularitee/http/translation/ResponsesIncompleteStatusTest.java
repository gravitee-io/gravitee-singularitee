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
import com.fasterxml.jackson.databind.node.ObjectNode;
import io.reactivex.rxjava3.core.Flowable;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/**
 * A generation cut by the token limit must surface as {@code status: incomplete} with
 * {@code incomplete_details}, and end its stream on {@code response.incomplete}: a
 * {@code completed} passes a cut answer off as a whole one.
 */
class ResponsesIncompleteStatusTest {

  private static final ObjectMapper MAPPER = new ObjectMapper();

  private static TokenMessage fin(String finishReason) {
    return TokenMessage.builder()
      .isFinal(true)
      .finishReason(finishReason)
      .promptTokens(3)
      .completionTokens(7)
      .build();
  }

  private static SequenceAccumulator accumulate(TokenMessage... tokens) {
    SequenceAccumulator accumulator = new SequenceAccumulator();
    for (TokenMessage token : tokens) {
      accumulator.add(token);
    }
    return accumulator;
  }

  private static List<JsonNode> parse(List<ServerEvent> events) {
    List<JsonNode> parsed = new ArrayList<>();
    for (ServerEvent e : events) {
      try {
        parsed.add(MAPPER.readTree(e.data()));
      } catch (Exception ex) {
        throw new RuntimeException(ex);
      }
    }
    return parsed;
  }

  private static List<JsonNode> live(TokenMessage... tokens) {
    return parse(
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

  private static List<JsonNode> buffered(TokenMessage... tokens) {
    return parse(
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

  private static List<String> types(List<JsonNode> events) {
    return events
      .stream()
      .map(e -> e.path("type").asText())
      .toList();
  }

  private static JsonNode lastOfType(List<JsonNode> events, String type) {
    return events.get(types(events).lastIndexOf(type));
  }

  private static void assertIncomplete(JsonNode response) {
    assertThat(response.path("status").asText()).isEqualTo("incomplete");
    assertThat(response.at("/incomplete_details/reason").asText()).isEqualTo("max_output_tokens");
    assertThat(response.has("error")).isFalse();
    assertThat(response.at("/usage/output_tokens").asInt()).isEqualTo(7);
  }

  private static void assertCompleted(JsonNode response) {
    assertThat(response.path("status").asText()).isEqualTo("completed");
    assertThat(response.has("incomplete_details")).isFalse();
  }

  @Test
  void nonStreamingResponseCutByTheTokenLimitIsIncomplete() {
    ObjectNode response = InferenceResponseFormatter.buildResponsesResponse(
      "test-model",
      accumulate(TokenMessage.contentDelta("One, two, th"), fin("length")),
      Map.of()
    );

    assertIncomplete(response);
    assertThat(response.at("/output/0/type").asText()).isEqualTo("message");
    assertThat(response.at("/output/0/status").asText()).isEqualTo("incomplete");
    assertThat(response.at("/output/0/content/0/text").asText()).isEqualTo("One, two, th");
  }

  @Test
  void nonStreamingResponseThatEndedByItselfStaysCompleted() {
    ObjectNode response = InferenceResponseFormatter.buildResponsesResponse(
      "test-model",
      accumulate(TokenMessage.contentDelta("One, two, three."), fin("stop")),
      Map.of()
    );

    assertCompleted(response);
    assertThat(response.at("/output/0/status").asText()).isEqualTo("completed");
  }

  @Test
  void nonStreamingResponseCutWhileReasoningIsIncomplete() {
    ObjectNode response = InferenceResponseFormatter.buildResponsesResponse(
      "test-model",
      accumulate(TokenMessage.reasoningDelta("Let me think"), fin("length")),
      Map.of()
    );

    assertIncomplete(response);
    assertThat(response.at("/output/0/type").asText()).isEqualTo("reasoning");
  }

  @Test
  void toolCallParsedBeforeTheCutStaysCompletedInAnIncompleteResponse() {
    TokenMessage cut = TokenMessage.builder()
      .isFinal(true)
      .finishReason("length")
      .promptTokens(3)
      .completionTokens(7)
      .toolCalls(
        List.of(new WireToolCall("call_1", "get_weather", "{\"city\":\"Paris\"}", List.of()))
      )
      .build();

    ObjectNode response = InferenceResponseFormatter.buildResponsesResponse(
      "test-model",
      accumulate(cut),
      Map.of()
    );

    assertIncomplete(response);
    assertThat(response.at("/output/0/type").asText()).isEqualTo("function_call");
    assertThat(response.at("/output/0/status").asText()).isEqualTo("completed");
  }

  @Test
  void liveStreamCutByTheTokenLimitEndsOnResponseIncomplete() {
    List<JsonNode> events = live(TokenMessage.contentDelta("One, two, th"), fin("length"));

    assertThat(types(events))
      .doesNotContain("response.completed")
      .endsWith(
        "response.output_text.done",
        "response.content_part.done",
        "response.output_item.done",
        "response.incomplete"
      );
    assertThat(
      lastOfType(events, "response.output_item.done").at("/item/status").asText()
    ).isEqualTo("incomplete");

    JsonNode response = events.get(events.size() - 1).path("response");
    assertIncomplete(response);
    assertThat(response.at("/output/0/status").asText()).isEqualTo("incomplete");
    assertThat(response.at("/output/0/content/0/text").asText()).isEqualTo("One, two, th");
  }

  @Test
  void liveStreamThatEndedByItselfEndsOnResponseCompleted() {
    List<JsonNode> events = live(TokenMessage.contentDelta("One, two, three."), fin("stop"));

    assertThat(types(events)).doesNotContain("response.incomplete").endsWith("response.completed");
    assertThat(
      lastOfType(events, "response.output_item.done").at("/item/status").asText()
    ).isEqualTo("completed");
    JsonNode response = events.get(events.size() - 1).path("response");
    assertCompleted(response);
    assertThat(response.at("/output/0/status").asText()).isEqualTo("completed");
  }

  @Test
  void bufferedStreamCutByTheTokenLimitEndsOnResponseIncomplete() {
    List<JsonNode> events = buffered(TokenMessage.contentDelta("One, two, th"), fin("length"));

    assertThat(types(events))
      .doesNotContain("response.completed")
      .endsWith(
        "response.output_text.done",
        "response.content_part.done",
        "response.output_item.done",
        "response.incomplete"
      );
    assertThat(
      lastOfType(events, "response.output_item.done").at("/item/status").asText()
    ).isEqualTo("incomplete");

    JsonNode response = events.get(events.size() - 1).path("response");
    assertIncomplete(response);
    assertThat(response.at("/output/0/status").asText()).isEqualTo("incomplete");
    assertThat(response.at("/output/0/content/0/text").asText()).isEqualTo("One, two, th");
  }

  @Test
  void bufferedStreamThatEndedByItselfEndsOnResponseCompleted() {
    List<JsonNode> events = buffered(TokenMessage.contentDelta("One, two, three."), fin("stop"));

    assertThat(types(events)).doesNotContain("response.incomplete").endsWith("response.completed");
    assertThat(
      lastOfType(events, "response.output_item.done").at("/item/status").asText()
    ).isEqualTo("completed");
    JsonNode response = events.get(events.size() - 1).path("response");
    assertCompleted(response);
    assertThat(response.at("/output/0/status").asText()).isEqualTo("completed");
  }
}
