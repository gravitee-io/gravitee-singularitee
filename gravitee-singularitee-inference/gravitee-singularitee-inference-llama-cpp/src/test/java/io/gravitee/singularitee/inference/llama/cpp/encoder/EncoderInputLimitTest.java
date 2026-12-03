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
package io.gravitee.singularitee.inference.llama.cpp.encoder;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.gravitee.singularitee.inference.api.ClientFacingException;
import org.junit.jupiter.api.Test;

/**
 * Input length limit for pooled llama.cpp decodes. No model or native libraries required.
 *
 * @author GraviteeSource Team
 */
class EncoderInputLimitTest {

  @Test
  void the_limit_is_the_smaller_of_batch_and_ubatch() {
    assertThat(EncoderInputLimit.maxInputTokens(2048, 512, 8192)).isEqualTo(512);
    assertThat(EncoderInputLimit.maxInputTokens(256, 512, 8192)).isEqualTo(256);
  }

  @Test
  void a_batch_wider_than_the_training_context_is_capped_at_it() {
    // bge-small (n_ctx_train 512) with n_batch/n_ubatch 2048: 513 tokens aborted the process.
    assertThat(EncoderInputLimit.maxInputTokens(2048, 2048, 512)).isEqualTo(512);
  }

  @Test
  void an_undeclared_training_context_is_ignored() {
    assertThat(EncoderInputLimit.maxInputTokens(2048, 1024, 0)).isEqualTo(1024);
  }

  @Test
  void an_input_up_to_the_limit_passes() {
    assertThatCode(() -> EncoderInputLimit.check(512, 512)).doesNotThrowAnyException();
    assertThatCode(() -> EncoderInputLimit.check(1, 512)).doesNotThrowAnyException();
  }

  @Test
  void an_input_over_the_limit_is_a_client_error() {
    assertThatThrownBy(() -> EncoderInputLimit.check(513, 512))
      .isInstanceOfSatisfying(ClientFacingException.class, e ->
        assertThat(e.kind()).isEqualTo(ClientFacingException.Kind.INVALID_ARGUMENT)
      )
      .hasMessage("Input is 513 tokens, more than the 512 this model accepts");
  }
}
