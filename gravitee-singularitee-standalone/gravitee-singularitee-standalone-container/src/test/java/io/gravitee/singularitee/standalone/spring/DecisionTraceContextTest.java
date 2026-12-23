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
import io.gravitee.singularitee.inference.decision.DecisionTraceContext;
import io.opentelemetry.api.trace.Span;
import io.opentelemetry.api.trace.SpanContext;
import io.opentelemetry.api.trace.TraceFlags;
import io.opentelemetry.api.trace.TraceState;
import io.opentelemetry.context.Context;
import io.vertx.core.Vertx;
import io.vertx.core.VertxOptions;
import io.vertx.core.internal.http.HttpServerRequestInternal;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;

class DecisionTraceContextTest {

  @Test
  void the_queued_decision_keeps_its_span_after_the_http_client_disconnects() throws Exception {
    Vertx vertx = Vertx.vertx(new VertxOptions().setWorkerPoolSize(1));
    var releaseWorker = new CountDownLatch(1);
    try {
      var workerOccupied = new CompletableFuture<Void>();
      vertx.executeBlocking(
        () -> {
          workerOccupied.complete(null);
          assertThat(releaseWorker.await(10, TimeUnit.SECONDS)).isTrue();
          return null;
        },
        false
      );
      workerOccupied.get(5, TimeUnit.SECONDS);

      Span decisionSpan = Span.wrap(
        SpanContext.create(
          "abcdabcdabcdabcdabcdabcdabcdabcd",
          "abcdabcdabcdabcd",
          TraceFlags.getSampled(),
          TraceState.getDefault()
        )
      );
      var queued = new CompletableFuture<Void>();
      var disconnected = new CompletableFuture<Void>();
      var workerSpan = new CompletableFuture<Span>();
      var server = vertx
        .createHttpServer()
        .requestHandler(request -> {
          var requestContext = ((HttpServerRequestInternal) request).context();
          var scope = VertxContextStorage.INSTANCE.attach(
            requestContext,
            Context.root().with(decisionSpan)
          );

          request
            .connection()
            .closeHandler(ignored -> {
              scope.close();
              disconnected.complete(null);
            });

          var decision = DecisionTraceContext.capture(
            SingulariteeConfiguration.currentDecisionSpan(),
            DecisionTraceContext::currentSpan
          );
          requestContext
            .executeBlocking(
              () -> {
                assertThat(
                  SingulariteeConfiguration.currentDecisionSpan().getSpanContext().isValid()
                ).isFalse();
                var span = decision.call();
                assertThat(DecisionTraceContext.currentSpan().getSpanContext().isValid()).isFalse();
                return span;
              },
              false
            )
            .onSuccess(workerSpan::complete)
            .onFailure(workerSpan::completeExceptionally);
          queued.complete(null);
        })
        .listen(0, "127.0.0.1")
        .toCompletionStage()
        .toCompletableFuture()
        .get(5, TimeUnit.SECONDS);

      try (var client = new Socket("127.0.0.1", server.actualPort())) {
        client
          .getOutputStream()
          .write(
            "POST /v1/systemone HTTP/1.1\r\nHost: localhost\r\nContent-Length: 0\r\n\r\n".getBytes(
              StandardCharsets.US_ASCII
            )
          );
        queued.get(5, TimeUnit.SECONDS);
      }
      disconnected.get(5, TimeUnit.SECONDS);
      releaseWorker.countDown();

      assertThat(workerSpan.get(5, TimeUnit.SECONDS)).isSameAs(decisionSpan);
    } finally {
      releaseWorker.countDown();
      vertx.close().toCompletionStage().toCompletableFuture().get(5, TimeUnit.SECONDS);
    }
  }
}
