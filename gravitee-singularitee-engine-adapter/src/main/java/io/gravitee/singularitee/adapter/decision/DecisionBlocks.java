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
package io.gravitee.singularitee.adapter.decision;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;
import java.util.Map;

/**
 * The YAML blocks every decision model type shares, and what they parse to. Each
 * {@code @JsonProperty} name is a key a workspace may write; unknown keys are ignored.
 *
 * @author Rémi SULTAN (remi.sultan at graviteesource.com)
 * @author GraviteeSource Team
 */
public final class DecisionBlocks {

  private DecisionBlocks() {}

  /**
   * The {@code as_classifier:} block of a decision model: classifying a text asks this one choice
   * question, so classify, guard and route steps take the model like any classifier. Labels a
   * request sends replace {@code options} for that request.
   */
  @JsonIgnoreProperties(ignoreUnknown = true)
  public record DecisionClassifierDef(
    /** {@code instructions}: the question; a generic one when unset. */
    @JsonProperty("instructions") Object instructions,
    /**
     * {@code options}: label to description (or null), in prompt order; unset, every request sends
     * its labels.
     */
    @JsonProperty("options") Map<String, Object> options
  ) {}

  /** The {@code prompt:} block of a decision model. */
  @JsonIgnoreProperties(ignoreUnknown = true)
  public record DecisionPromptDef(
    /**
     * {@code template}: {@code model} (the GGUF's {@code systemone}, default for native models),
     * {@code chat} (custom only: the chat template around a shipped instruction), {@code none}
     * (caller-rendered prompts only, default for custom models), or the id of a {@code templates:}
     * entry.
     */
    @JsonProperty("template") String template,
    /** {@code prefill}: {@code chat} only, appended after the generation prompt. Unset = {@code "Answer: ("}. */
    @JsonProperty("prefill") String prefill
  ) {}

  /** Whether {@code debias} asks for both option orders: {@code none} (or unset) or {@code reverse}. */
  public static boolean reverse(String block, String debias) {
    if (debias == null || debias.isBlank() || debias.equalsIgnoreCase("none")) return false;
    if (!debias.equalsIgnoreCase("reverse")) {
      throw new IllegalArgumentException(
        block + ".debias must be none or reverse, got '" + debias + "'"
      );
    }
    return true;
  }

  /**
   * The {@code as_classifier:} question of a decision model, or {@code null} when unset. Both keys
   * are optional: without {@code options} every classification sends its own labels.
   */
  public static DecisionClassifierQuestion classifier(String block, DecisionClassifierDef d) {
    if (d == null) return null;
    if (d.options() != null && d.options().isEmpty()) {
      throw new IllegalArgumentException(
        block + ".as_classifier.options is empty; omit it to take labels from each request"
      );
    }
    return new DecisionClassifierQuestion(d.instructions(), d.options());
  }
}
