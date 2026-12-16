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
package io.gravitee.singularitee.engine.pipeline;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

import io.gravitee.singularitee.engine.api.pipeline.PipelineContext;
import io.gravitee.singularitee.protocol.FinishReason;
import io.gravitee.singularitee.protocol.InferResponse;
import io.gravitee.singularitee.protocol.LengthLimit;
import io.vertx.core.streams.WriteStream;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

/** A pipeline that ends on a length reports which limit its step hit, as a bare model does. */
class PipelineExecutorLengthLimitTest {

  private static InferResponse end(FinishReason reason, LengthLimit recorded) {
    var context = new PipelineContext("hi", List.of(), null, List.of(), null);
    context.setLengthLimit(recorded);
    @SuppressWarnings("unchecked")
    WriteStream<InferResponse> response = mock(WriteStream.class);

    PipelineExecutor.endWith(context, response, reason);

    var captor = ArgumentCaptor.forClass(InferResponse.class);
    verify(response).end(captor.capture());
    return captor.getValue();
  }

  @Test
  void a_length_carries_the_limit_its_step_recorded() {
    var completed = end(
      FinishReason.FINISH_REASON_LENGTH,
      LengthLimit.LENGTH_LIMIT_PROMPT
    ).getResponseCompleted();

    assertThat(completed.getFinishReason()).isEqualTo(FinishReason.FINISH_REASON_LENGTH);
    assertThat(completed.getLengthLimit()).isEqualTo(LengthLimit.LENGTH_LIMIT_PROMPT);
  }

  @Test
  void another_reason_leaves_the_limit_unset() {
    var completed = end(
      FinishReason.FINISH_REASON_STOP,
      LengthLimit.LENGTH_LIMIT_PROMPT
    ).getResponseCompleted();

    assertThat(completed.getLengthLimit()).isEqualTo(LengthLimit.LENGTH_LIMIT_UNSPECIFIED);
  }
}
