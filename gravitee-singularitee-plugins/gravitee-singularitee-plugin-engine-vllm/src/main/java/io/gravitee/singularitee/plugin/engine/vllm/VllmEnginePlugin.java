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
package io.gravitee.singularitee.plugin.engine.vllm;

import io.gravitee.singularitee.plugin.api.EnginePlugin;
import io.gravitee.singularitee.plugin.api.ModelTypeProvider;
import java.util.List;

/**
 * The vLLM engine: text generation and decision models served from the embedded CPython.
 *
 * @author Rémi SULTAN (remi.sultan at graviteesource.com)
 * @author GraviteeSource Team
 */
public final class VllmEnginePlugin implements EnginePlugin {

  @Override
  public List<ModelTypeProvider<?>> modelTypes() {
    VllmEngineFactory engines = new VllmEngineFactory();
    return List.of(
      new ModelTypeProvider<>(VllmCodecs.VLLM, VllmCodecs::textGeneration, engines),
      new ModelTypeProvider<>(
        VllmCodecs.VLLM_DECISION,
        VllmCodecs::decision,
        new VllmDecisionFactory(engines)
      )
    );
  }
}
