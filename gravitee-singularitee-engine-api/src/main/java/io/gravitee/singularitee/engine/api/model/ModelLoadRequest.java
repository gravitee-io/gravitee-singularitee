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
package io.gravitee.singularitee.engine.api.model;

import java.util.List;

/**
 * What a model type's factory builds a local model engine from: the common keys of a workspace
 * model entry and the type's own configuration, as its {@link ModelConfigCodec} parsed it.
 *
 * @param <C>               the configuration of the model type
 * @param modelId           stable caller-supplied model id; empty means auto-assign
 * @param modelName         HuggingFace repository id, or a local path
 * @param type              the {@code type:} the entry declares
 * @param config            the type's configuration
 * @param memoryCheckPolicy memory-check behaviour at load time
 * @param downloadExclude   glob patterns of repository files to skip when downloading, from
 *                          {@code download.exclude:}; never {@code null}, empty means whatever
 *                          the engine's own selection rules picked
 * @param task              task slug declared by {@code task:}, overriding the one the engine
 *                          reports; empty means ask the engine
 * @param visible           whether the model joins the public catalogue; {@code false} keeps it
 *                          callable as a pipeline dependency only
 * @param modalities        input modalities declared by {@code modalities:}, overriding what the
 *                          backend reports; empty means ask the engine
 *
 * @author Rémi SULTAN (remi.sultan at graviteesource.com)
 * @author GraviteeSource Team
 */
public record ModelLoadRequest<C>(
  String modelId,
  String modelName,
  String type,
  C config,
  MemoryCheckPolicyType memoryCheckPolicy,
  List<String> downloadExclude,
  String task,
  boolean visible,
  List<String> modalities
) {
  public ModelLoadRequest {
    modelId = modelId == null ? "" : modelId;
    modelName = modelName == null ? "" : modelName;
    downloadExclude = downloadExclude == null ? List.of() : List.copyOf(downloadExclude);
    task = task == null ? "" : task;
    modalities = modalities == null ? List.of() : List.copyOf(modalities);
  }

  /** Returns a copy carrying {@code newConfig}, every common key unchanged. */
  public <D> ModelLoadRequest<D> withConfig(D newConfig) {
    return new ModelLoadRequest<>(
      modelId,
      modelName,
      type,
      newConfig,
      memoryCheckPolicy,
      downloadExclude,
      task,
      visible,
      modalities
    );
  }
}
