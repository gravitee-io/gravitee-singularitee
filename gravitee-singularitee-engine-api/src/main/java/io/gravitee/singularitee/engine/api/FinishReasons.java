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

import io.gravitee.singularitee.protocol.FinishReason;
import io.gravitee.singularitee.protocol.LengthLimit;

/**
 * Maps the finish reasons an engine reports ({@link ModelEngineToken#finishReason()}) to the wire
 * and back. The three length reasons share {@link FinishReason#FINISH_REASON_LENGTH}; the
 * {@link LengthLimit} beside it keeps them apart.
 */
public final class FinishReasons {

  public static final String STOP = "stop";
  public static final String LENGTH = "length";
  /** The prompt did not fit the context window; nothing was generated. */
  public static final String LENGTH_PROMPT = "length_prompt";
  /** The context window filled up during generation. */
  public static final String LENGTH_RUNAWAY = "length_runaway";
  public static final String TOOL_CALLS = "tool_calls";
  public static final String CANCELLED = "cancelled";
  public static final String STALLED = "stalled";
  public static final String START_FAILED = "start_failed";

  private FinishReasons() {}

  /**
   * The wire finish reason for an engine one. A {@code FINISH_REASON_*} name is taken as is;
   * anything else unknown is {@code UNSPECIFIED}.
   */
  public static FinishReason toProto(String reason) {
    if (reason == null) return FinishReason.FINISH_REASON_UNSPECIFIED;
    return switch (reason) {
      case STOP -> FinishReason.FINISH_REASON_STOP;
      case LENGTH, LENGTH_PROMPT, LENGTH_RUNAWAY -> FinishReason.FINISH_REASON_LENGTH;
      case TOOL_CALLS -> FinishReason.FINISH_REASON_TOOL_CALLS;
      case CANCELLED -> FinishReason.FINISH_REASON_CANCELLED;
      case STALLED -> FinishReason.FINISH_REASON_STALLED;
      case START_FAILED -> FinishReason.FINISH_REASON_START_FAILED;
      default -> byName(reason);
    };
  }

  /** The limit behind a length reason; {@code UNSPECIFIED} for any other reason. */
  public static LengthLimit lengthLimit(String reason) {
    if (reason == null) return LengthLimit.LENGTH_LIMIT_UNSPECIFIED;
    return switch (reason) {
      case LENGTH -> LengthLimit.LENGTH_LIMIT_MAX_TOKENS;
      case LENGTH_PROMPT -> LengthLimit.LENGTH_LIMIT_PROMPT;
      case LENGTH_RUNAWAY -> LengthLimit.LENGTH_LIMIT_CONTEXT;
      default -> LengthLimit.LENGTH_LIMIT_UNSPECIFIED;
    };
  }

  /**
   * The engine finish reason for a wire one, so a proxy engine reports what the remote engine
   * did. Reasons no engine produces (pipeline halts) keep their wire name.
   */
  public static String fromProto(FinishReason reason, LengthLimit limit) {
    return switch (reason) {
      case FINISH_REASON_STOP -> STOP;
      case FINISH_REASON_LENGTH -> switch (limit) {
        case LENGTH_LIMIT_PROMPT -> LENGTH_PROMPT;
        case LENGTH_LIMIT_CONTEXT -> LENGTH_RUNAWAY;
        default -> LENGTH;
      };
      case FINISH_REASON_TOOL_CALLS -> TOOL_CALLS;
      case FINISH_REASON_CANCELLED -> CANCELLED;
      case FINISH_REASON_STALLED -> STALLED;
      case FINISH_REASON_START_FAILED -> START_FAILED;
      default -> reason.name();
    };
  }

  private static FinishReason byName(String name) {
    try {
      return FinishReason.valueOf(name);
    } catch (IllegalArgumentException e) {
      return FinishReason.FINISH_REASON_UNSPECIFIED;
    }
  }
}
