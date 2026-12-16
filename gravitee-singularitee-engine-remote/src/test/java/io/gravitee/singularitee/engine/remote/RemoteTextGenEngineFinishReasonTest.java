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
package io.gravitee.singularitee.engine.remote;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import io.gravitee.singularitee.client.SingulariteeClient;
import io.gravitee.singularitee.engine.api.ModelEngineToken;
import io.gravitee.singularitee.engine.api.TextGenRequest;
import io.gravitee.singularitee.protocol.FinishReason;
import io.gravitee.singularitee.protocol.GetModelResponse;
import io.gravitee.singularitee.protocol.InferResponse;
import io.gravitee.singularitee.protocol.LengthLimit;
import io.gravitee.singularitee.protocol.ResponseCompleted;
import io.gravitee.singularitee.protocol.ResponseEventType;
import io.reactivex.rxjava3.core.Flowable;
import io.reactivex.rxjava3.core.Single;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import org.junit.jupiter.api.Test;

/**
 * A proxy engine reports the remote engine's finish reason in the engine vocabulary, so the local
 * pipeline and gRPC paths map it to the wire like any local engine's.
 */
class RemoteTextGenEngineFinishReasonTest {

  @Test
  void the_final_token_carries_the_engine_finish_reason() {
    assertThat(
      finalReason(FinishReason.FINISH_REASON_STOP, LengthLimit.LENGTH_LIMIT_UNSPECIFIED)
    ).isEqualTo("stop");
    assertThat(
      finalReason(FinishReason.FINISH_REASON_LENGTH, LengthLimit.LENGTH_LIMIT_MAX_TOKENS)
    ).isEqualTo("length");
    assertThat(
      finalReason(FinishReason.FINISH_REASON_LENGTH, LengthLimit.LENGTH_LIMIT_PROMPT)
    ).isEqualTo("length_prompt");
    assertThat(
      finalReason(FinishReason.FINISH_REASON_LENGTH, LengthLimit.LENGTH_LIMIT_CONTEXT)
    ).isEqualTo("length_runaway");
    assertThat(
      finalReason(FinishReason.FINISH_REASON_TOOL_CALLS, LengthLimit.LENGTH_LIMIT_UNSPECIFIED)
    ).isEqualTo("tool_calls");
    assertThat(
      finalReason(FinishReason.FINISH_REASON_STALLED, LengthLimit.LENGTH_LIMIT_UNSPECIFIED)
    ).isEqualTo("stalled");
  }

  private static String finalReason(FinishReason reason, LengthLimit limit) {
    var client = mock(SingulariteeClient.class);
    when(client.getModel("llm")).thenReturn(Single.just(GetModelResponse.getDefaultInstance()));
    when(client.infer(any())).thenReturn(
      Flowable.just(
        InferResponse.newBuilder()
          .setEventType(ResponseEventType.RESPONSE_EVENT_TYPE_COMPLETED)
          .setResponseCompleted(
            ResponseCompleted.newBuilder().setFinishReason(reason).setLengthLimit(limit)
          )
          .build()
      )
    );
    var engine = new RemoteTextGenEngine(client, "llm");
    List<ModelEngineToken> tokens = new CopyOnWriteArrayList<>();
    engine.start(tokens::add);

    engine
      .rxAddSequence(
        1,
        new TextGenRequest(
          "hi",
          null,
          8,
          null,
          null,
          null,
          null,
          null,
          null,
          null,
          null,
          null,
          null,
          null,
          null
        )
      )
      .blockingAwait();

    ModelEngineToken last = tokens.get(tokens.size() - 1);
    assertThat(last.isFinal()).isTrue();
    return last.finishReason();
  }
}
