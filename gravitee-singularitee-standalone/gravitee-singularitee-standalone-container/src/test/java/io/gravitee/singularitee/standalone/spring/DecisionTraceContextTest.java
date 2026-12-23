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
package io.gravitee.singularitee.standalone.spring;

import static org.assertj.core.api.Assertions.assertThat;

import io.gravitee.node.opentelemetry.tracer.vertx.VertxContextStorage;
import io.opentelemetry.api.trace.Span;
import io.opentelemetry.api.trace.SpanContext;
import io.opentelemetry.api.trace.TraceFlags;
import io.opentelemetry.api.trace.TraceState;
import io.opentelemetry.context.Context;
import io.vertx.core.Vertx;
import io.vertx.core.internal.ContextInternal;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;

class DecisionTraceContextTest {

  @Test
  void the_decision_worker_can_access_the_span_from_its_request_context() throws Exception {
    Vertx vertx = Vertx.vertx();
    try {
      ContextInternal requestContext = ((ContextInternal) vertx.getOrCreateContext()).duplicate();
      Span span = Span.wrap(
        SpanContext.create(
          "abcdabcdabcdabcdabcdabcdabcdabcd",
          "abcdabcdabcdabcd",
          TraceFlags.getSampled(),
          TraceState.getDefault()
        )
      );

      try (
        var scope = VertxContextStorage.INSTANCE.attach(requestContext, Context.root().with(span))
      ) {
        var activeSpan = requestContext
          .executeBlocking(SingulariteeConfiguration::currentDecisionSpan, false)
          .toCompletionStage()
          .toCompletableFuture()
          .get(5, TimeUnit.SECONDS);
        assertThat(activeSpan).isSameAs(span);
      }
    } finally {
      vertx.close().toCompletionStage().toCompletableFuture().get(5, TimeUnit.SECONDS);
    }
  }
}
