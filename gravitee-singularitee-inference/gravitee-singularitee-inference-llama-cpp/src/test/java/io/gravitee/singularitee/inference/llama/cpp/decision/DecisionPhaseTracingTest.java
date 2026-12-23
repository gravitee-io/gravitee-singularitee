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
package io.gravitee.singularitee.inference.llama.cpp.decision;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.opentelemetry.api.common.AttributeKey;
import io.opentelemetry.api.trace.Span;
import io.opentelemetry.sdk.trace.ReadableSpan;
import io.opentelemetry.sdk.trace.SdkTracerProvider;
import java.time.Duration;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

class DecisionPhaseTracingTest {

  private final SdkTracerProvider provider = SdkTracerProvider.builder().build();
  private final Span span = provider.get("decision-phase-test").spanBuilder("decide").startSpan();

  @AfterEach
  void closeTracer() {
    span.end();
    provider.close();
  }

  @Test
  void records_slot_wait_then_inference_on_the_current_request_span() {
    var pool = new DeciderPool<>(List.of("slot"));
    assertThat(DecisionPhaseTracing.score(span, pool, String::length)).isEqualTo(4);

    var events = ((ReadableSpan) span).toSpanData().getEvents();
    assertThat(events)
      .extracting(event -> event.getName())
      .containsExactly("decision.slot_wait", "decision.inference");
    assertThat(events).allSatisfy(event -> {
      assertThat(event.getAttributes().get(AttributeKey.longKey("duration.nanos"))).isNotNegative();
      assertThat(event.getAttributes().get(AttributeKey.stringKey("outcome"))).isEqualTo("success");
    });
  }

  @Test
  void records_a_rejected_slot_wait_without_recording_inference() {
    var pool = new DeciderPool<>(List.of("slot"));
    assertThat(pool.close(Duration.ZERO)).isTrue();
    assertThatThrownBy(() -> DecisionPhaseTracing.score(span, pool, String::length)).isInstanceOf(
      IllegalStateException.class
    );

    assertThat(((ReadableSpan) span).toSpanData().getEvents())
      .singleElement()
      .satisfies(event -> {
        assertThat(event.getName()).isEqualTo("decision.slot_wait");
        assertThat(event.getAttributes().get(AttributeKey.stringKey("outcome"))).isEqualTo("error");
      });
  }

  @Test
  void records_inference_failure_and_returns_the_slot() {
    var pool = new DeciderPool<>(List.of("slot"));
    var failure = new IllegalArgumentException("simulated failure");
    assertThatThrownBy(() ->
      DecisionPhaseTracing.score(span, pool, slot -> {
        throw failure;
      })
    ).isSameAs(failure);

    var events = ((ReadableSpan) span).toSpanData().getEvents();
    assertThat(events).hasSize(2);
    assertThat(events.getLast().getName()).isEqualTo("decision.inference");
    assertThat(events.getLast().getAttributes().get(AttributeKey.stringKey("outcome"))).isEqualTo(
      "error"
    );
    assertThat(pool.close(Duration.ZERO)).isTrue();
  }
}
