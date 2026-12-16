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
package io.gravitee.singularitee.engine.api;

import static org.assertj.core.api.Assertions.assertThat;

import io.gravitee.singularitee.protocol.FinishReason;
import io.gravitee.singularitee.protocol.LengthLimit;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * The three length reasons share one wire finish reason; the length limit beside it keeps them
 * apart, so a proxy engine hands back exactly what the remote engine reported.
 */
class FinishReasonsTest {

  @ParameterizedTest
  @ValueSource(
    strings = {
      "stop",
      "length",
      "length_prompt",
      "length_runaway",
      "tool_calls",
      "cancelled",
      "stalled",
      "start_failed",
    }
  )
  void an_engine_reason_survives_the_wire(String reason) {
    var wire = FinishReasons.toProto(reason);
    var limit = FinishReasons.lengthLimit(reason);

    assertThat(wire).isNotEqualTo(FinishReason.FINISH_REASON_UNSPECIFIED);
    assertThat(FinishReasons.fromProto(wire, limit)).isEqualTo(reason);
  }

  @Test
  void the_length_reasons_share_the_wire_reason_and_differ_by_limit() {
    assertThat(FinishReasons.toProto("length_prompt")).isEqualTo(FinishReason.FINISH_REASON_LENGTH);
    assertThat(FinishReasons.toProto("length_runaway")).isEqualTo(
      FinishReason.FINISH_REASON_LENGTH
    );
    assertThat(FinishReasons.lengthLimit("length")).isEqualTo(LengthLimit.LENGTH_LIMIT_MAX_TOKENS);
    assertThat(FinishReasons.lengthLimit("length_prompt")).isEqualTo(
      LengthLimit.LENGTH_LIMIT_PROMPT
    );
    assertThat(FinishReasons.lengthLimit("length_runaway")).isEqualTo(
      LengthLimit.LENGTH_LIMIT_CONTEXT
    );
    assertThat(FinishReasons.lengthLimit("stop")).isEqualTo(LengthLimit.LENGTH_LIMIT_UNSPECIFIED);
    assertThat(FinishReasons.lengthLimit(null)).isEqualTo(LengthLimit.LENGTH_LIMIT_UNSPECIFIED);
  }

  @Test
  void a_length_without_a_limit_reads_as_the_token_limit() {
    assertThat(
      FinishReasons.fromProto(
        FinishReason.FINISH_REASON_LENGTH,
        LengthLimit.LENGTH_LIMIT_UNSPECIFIED
      )
    ).isEqualTo("length");
  }

  @Test
  void a_wire_name_is_taken_as_is_and_anything_else_is_unspecified() {
    assertThat(FinishReasons.toProto("FINISH_REASON_GUARD_BLOCKED")).isEqualTo(
      FinishReason.FINISH_REASON_GUARD_BLOCKED
    );
    assertThat(
      FinishReasons.fromProto(
        FinishReason.FINISH_REASON_GUARD_BLOCKED,
        LengthLimit.LENGTH_LIMIT_UNSPECIFIED
      )
    ).isEqualTo("FINISH_REASON_GUARD_BLOCKED");
    assertThat(FinishReasons.toProto("nonsense")).isEqualTo(FinishReason.FINISH_REASON_UNSPECIFIED);
    assertThat(FinishReasons.toProto(null)).isEqualTo(FinishReason.FINISH_REASON_UNSPECIFIED);
  }
}
