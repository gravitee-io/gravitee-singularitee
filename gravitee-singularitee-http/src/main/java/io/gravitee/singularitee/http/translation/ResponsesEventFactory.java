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

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import io.gravitee.singularitee.http.json.Utils;
import io.gravitee.singularitee.http.translation.wire.FunctionCallItem;
import io.gravitee.singularitee.http.translation.wire.ProgressPayload;
import io.gravitee.singularitee.protocol.ResponseProgress;
import java.util.List;
import java.util.concurrent.atomic.AtomicLong;

/** Builders for the individual Responses API stream events and output items. */
final class ResponsesEventFactory {

  private static final ThreadLocal<ObjectMapper> OBJECT_MAPPER = Utils.OBJECT_MAPPER;

  private ResponsesEventFactory() {}

  static final String COMPLETED = "completed";
  static final String INCOMPLETE = "incomplete";

  /**
   * Status of a response that ended without failing: {@code incomplete} when the token limit
   * cut the generation short, {@code completed} otherwise.
   */
  static String terminalStatus(String finishReason) {
    return "length".equals(finishReason) ? INCOMPLETE : COMPLETED;
  }

  /**
   * A terminal response object for a status from {@link #terminalStatus}; caller adds output
   * and usage.
   */
  static ObjectNode terminalResponseObject(String id, String status, long created, String model) {
    ObjectNode r = responsesObject(id, status, created, model);
    writeIncompleteDetails(r, status);
    return r;
  }

  /** Names the token limit as the reason on an {@code incomplete} response; no-op otherwise. */
  static void writeIncompleteDetails(ObjectNode response, String status) {
    if (INCOMPLETE.equals(status)) {
      response.putObject("incomplete_details").put("reason", "max_output_tokens");
    }
  }

  /**
   * Renders a {@code RESPONSE_EVENT_TYPE_PROGRESS} update as a gravitee-namespaced
   * Responses-API event: {@code {"type":"gravitee.progress","sequence_number":n,
   * "step_id":…, "todos":[{id,title,status}…], "completed":n, "total":n}}.
   */
  static ServerEvent progressEvent(AtomicLong seq, ResponseProgress progress) {
    var payload = new ProgressPayload(seq.getAndIncrement(), progress);
    return new ServerEvent(OBJECT_MAPPER.get().valueToTree(payload).toString());
  }

  /** A Responses-API {@code function_call} output item. */
  static ObjectNode functionCallItem(ParsedToolCall tc, String status) {
    return OBJECT_MAPPER.get().valueToTree(new FunctionCallItem(tc, status));
  }

  /** A minimal Responses object ({@code id/object/status/created_at/model}); caller adds output/usage. */
  static ObjectNode responsesObject(String id, String status, long created, String model) {
    ObjectNode r = OBJECT_MAPPER.get().createObjectNode();
    r.put("id", id);
    r.put("object", "response");
    r.put("status", status);
    r.put("created_at", created);
    r.put("model", model);
    return r;
  }

  /** A Responses {@code message} output item; {@code text == null} leaves the content empty (item still open). */
  static ObjectNode responsesMessageItem(String id, String status, String text) {
    ObjectNode item = OBJECT_MAPPER.get().createObjectNode();
    item.put("id", id);
    item.put("type", "message");
    item.put("status", status);
    item.put("role", "assistant");
    ArrayNode content = item.putArray("content");
    if (text != null) {
      ObjectNode part = content.addObject();
      part.put("type", "output_text");
      part.put("text", text);
      part.putArray("annotations");
    }
    return item;
  }

  /**
   * The Responses error code of a failure: the one it names, else one derived from its message.
   * Stored-conversation misses have a dedicated code; everything else is a generic server error.
   */
  static String errorCode(String code, String message) {
    if (code != null) {
      return code;
    }
    return message.startsWith("No stored response")
      ? "previous_response_not_found"
      : "server_error";
  }

  /**
   * Writes the failed status and {@code error} object onto a response. An existing {@code output}
   * array (partial output produced before the failure) is preserved; otherwise an empty one is
   * added so the shape stays complete.
   */
  static void writeFailure(ObjectNode response, String code, String message) {
    ObjectNode error = response.putObject("error");
    error.put("code", errorCode(code, message));
    error.put("message", message);
    if (!response.has("output")) {
      response.putArray("output");
    }
  }

  /**
   * Builds a terminal failed response object carrying whatever partial output was produced
   * before the failure: a reasoning item ({@code rs-<created>}) and/or an {@code incomplete}
   * message item ({@code msg-<created>}). Null/empty partials yield an empty {@code output}.
   */
  static ObjectNode failedResponseObject(
    String responseId,
    long created,
    String modelName,
    String code,
    String message,
    String reasoning,
    String content
  ) {
    ObjectNode failed = responsesObject(responseId, "failed", created, modelName);
    ArrayNode output = failed.putArray("output");
    if (reasoning != null && !reasoning.isEmpty()) {
      output.add(reasoningItem("rs-" + created, reasoning));
    }
    if (content != null && !content.isEmpty()) {
      output.add(responsesMessageItem("msg-" + created, "incomplete", content));
    }
    writeFailure(failed, code, message);
    return failed;
  }

  /** Wraps a response object in a top-level Responses stream event ({@code response.*}). */
  static ServerEvent responsesEvent(String type, AtomicLong seq, ObjectNode response) {
    ObjectNode event = OBJECT_MAPPER.get().createObjectNode();
    event.put("type", type);
    event.put("sequence_number", seq.getAndIncrement());
    event.set("response", response);
    return new ServerEvent(event.toString());
  }

  /** An {@code response.output_item.*} event wrapping {@code item} at {@code outputIndex}. */
  static ServerEvent outputItemEvent(
    String type,
    AtomicLong seq,
    int outputIndex,
    ObjectNode item
  ) {
    ObjectNode event = OBJECT_MAPPER.get().createObjectNode();
    event.put("type", type);
    event.put("sequence_number", seq.getAndIncrement());
    event.put("output_index", outputIndex);
    event.set("item", item);
    return new ServerEvent(event.toString());
  }

  /** A {@code response.content_part.*} event carrying an {@code output_text} part. */
  static ServerEvent contentPartEvent(
    String type,
    AtomicLong seq,
    String itemId,
    int outputIndex,
    String text
  ) {
    ObjectNode event = OBJECT_MAPPER.get().createObjectNode();
    event.put("type", type);
    event.put("sequence_number", seq.getAndIncrement());
    event.put("item_id", itemId);
    event.put("output_index", outputIndex);
    event.put("content_index", 0);
    ObjectNode part = event.putObject("part");
    part.put("type", "output_text");
    part.put("text", text);
    part.putArray("annotations");
    return new ServerEvent(event.toString());
  }

  /** A {@code response.output_text.delta} event. */
  static ServerEvent outputTextDeltaEvent(
    AtomicLong seq,
    String itemId,
    int outputIndex,
    String delta
  ) {
    ObjectNode event = OBJECT_MAPPER.get().createObjectNode();
    event.put("type", "response.output_text.delta");
    event.put("sequence_number", seq.getAndIncrement());
    event.put("item_id", itemId);
    event.put("output_index", outputIndex);
    event.put("content_index", 0);
    event.put("delta", delta);
    return new ServerEvent(event.toString());
  }

  /** A {@code response.output_text.done} event carrying the full text. */
  static ServerEvent outputTextDoneEvent(
    AtomicLong seq,
    String itemId,
    int outputIndex,
    String text
  ) {
    ObjectNode event = OBJECT_MAPPER.get().createObjectNode();
    event.put("type", "response.output_text.done");
    event.put("sequence_number", seq.getAndIncrement());
    event.put("item_id", itemId);
    event.put("output_index", outputIndex);
    event.put("content_index", 0);
    event.put("text", text);
    return new ServerEvent(event.toString());
  }

  /** A Responses {@code reasoning} output item; a {@code null} or empty {@code text} leaves the summary empty. */
  static ObjectNode reasoningItem(String id, String text) {
    ObjectNode item = OBJECT_MAPPER.get().createObjectNode();
    item.put("id", id);
    item.put("type", "reasoning");
    ArrayNode summary = item.putArray("summary");
    if (text != null && !text.isEmpty()) {
      ObjectNode s = summary.addObject();
      s.put("type", "summary_text");
      s.put("text", text);
    }
    return item;
  }

  /** A {@code response.reasoning_summary_part.*} event for the reasoning item at index 0. */
  static ServerEvent reasoningSummaryPartEvent(
    String type,
    AtomicLong seq,
    String itemId,
    String text
  ) {
    ObjectNode event = OBJECT_MAPPER.get().createObjectNode();
    event.put("type", type);
    event.put("sequence_number", seq.getAndIncrement());
    event.put("item_id", itemId);
    event.put("output_index", 0);
    event.put("summary_index", 0);
    ObjectNode part = event.putObject("part");
    part.put("type", "summary_text");
    part.put("text", text);
    return new ServerEvent(event.toString());
  }

  /** A {@code response.reasoning_summary_text.delta} event. */
  static ServerEvent reasoningSummaryDelta(AtomicLong seq, String itemId, String delta) {
    ObjectNode event = OBJECT_MAPPER.get().createObjectNode();
    event.put("type", "response.reasoning_summary_text.delta");
    event.put("sequence_number", seq.getAndIncrement());
    event.put("item_id", itemId);
    event.put("output_index", 0);
    event.put("summary_index", 0);
    event.put("delta", delta);
    return new ServerEvent(event.toString());
  }

  private static ServerEvent reasoningSummaryDone(AtomicLong seq, String itemId, String text) {
    ObjectNode event = OBJECT_MAPPER.get().createObjectNode();
    event.put("type", "response.reasoning_summary_text.done");
    event.put("sequence_number", seq.getAndIncrement());
    event.put("item_id", itemId);
    event.put("output_index", 0);
    event.put("summary_index", 0);
    event.put("text", text);
    return new ServerEvent(event.toString());
  }

  /** Emits the three closing events for a reasoning item: summary done, part done, item done. */
  static void closeReasoning(
    List<ServerEvent> events,
    AtomicLong seq,
    String reasoningId,
    String text
  ) {
    events.add(reasoningSummaryDone(seq, reasoningId, text));
    events.add(
      reasoningSummaryPartEvent("response.reasoning_summary_part.done", seq, reasoningId, text)
    );
    events.add(
      outputItemEvent("response.output_item.done", seq, 0, reasoningItem(reasoningId, text))
    );
  }

  /**
   * Emits a full message-item lifecycle for a buffered text answer:
   * output_item.added -> content_part.added -> output_text.delta ->
   * output_text.done -> content_part.done -> output_item.done. Stock Responses
   * SDKs assemble the response from these item events and render nothing for a
   * bare output_text.delta. {@code status} is the one the item closes with.
   */
  static void emitBufferedTextItem(
    List<ServerEvent> events,
    AtomicLong seq,
    long created,
    String text,
    int outputIndex,
    String status
  ) {
    String msgId = "msg-" + created;
    events.add(
      outputItemEvent(
        "response.output_item.added",
        seq,
        outputIndex,
        responsesMessageItem(msgId, "in_progress", null)
      )
    );
    events.add(contentPartEvent("response.content_part.added", seq, msgId, outputIndex, ""));
    events.add(outputTextDeltaEvent(seq, msgId, outputIndex, text));
    events.add(outputTextDoneEvent(seq, msgId, outputIndex, text));
    events.add(contentPartEvent("response.content_part.done", seq, msgId, outputIndex, text));
    events.add(
      outputItemEvent(
        "response.output_item.done",
        seq,
        outputIndex,
        responsesMessageItem(msgId, status, text)
      )
    );
  }
}
