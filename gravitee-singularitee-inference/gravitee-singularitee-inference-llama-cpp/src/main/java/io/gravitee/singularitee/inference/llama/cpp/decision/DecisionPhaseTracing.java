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

import io.opentelemetry.api.common.AttributeKey;
import io.opentelemetry.api.common.Attributes;
import io.opentelemetry.api.trace.Span;
import java.util.function.Function;
import java.util.function.Supplier;

/** Records the slot wait and native scoring on the active decision span. */
final class DecisionPhaseTracing {

  private static final AttributeKey<Long> DURATION_NANOS = AttributeKey.longKey("duration.nanos");
  private static final AttributeKey<String> OUTCOME = AttributeKey.stringKey("outcome");

  private DecisionPhaseTracing() {}

  static <D, R> R score(Span span, DeciderPool<D> pool, Function<D, R> scorer) {
    D decider = time(span, "decision.slot_wait", pool::acquire);
    try {
      return time(span, "decision.inference", () -> scorer.apply(decider));
    } finally {
      pool.release(decider);
    }
  }

  private static <T> T time(Span span, String name, Supplier<T> work) {
    if (!span.isRecording()) return work.get();
    long start = System.nanoTime();
    boolean success = false;
    try {
      T result = work.get();
      success = true;
      return result;
    } finally {
      span.addEvent(
        name,
        Attributes.of(
          DURATION_NANOS,
          System.nanoTime() - start,
          OUTCOME,
          success ? "success" : "error"
        )
      );
    }
  }
}
