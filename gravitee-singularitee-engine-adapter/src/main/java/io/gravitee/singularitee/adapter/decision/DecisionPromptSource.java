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

/**
 * The values a decision model's {@code prompt.template} resolves to, shared by every engine
 * that scores prompts through the decision runner.
 *
 * @author Rémi SULTAN (remi.sultan at graviteesource.com)
 * @author GraviteeSource Team
 */
public final class DecisionPromptSource {

  /** The model's own {@code systemone} template. */
  public static final String MODEL = "model";
  /** The model's chat template around the shipped decision instruction. */
  public static final String CHAT = "chat";
  /** No template: caller-rendered prompts only. */
  public static final String NONE = "none";
  /** A {@code templates:} entry, materialised into the configuration. */
  public static final String TEMPLATE = "template";

  private DecisionPromptSource() {}
}
