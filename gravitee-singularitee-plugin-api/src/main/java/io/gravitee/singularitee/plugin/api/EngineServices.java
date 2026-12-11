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
package io.gravitee.singularitee.plugin.api;

import io.gravitee.node.api.configuration.Configuration;
import io.gravitee.singularitee.inference.api.template.ChatTemplateRenderer;
import io.gravitee.singularitee.inference.math.api.GioMaths;
import io.vertx.rxjava3.core.Vertx;
import java.nio.file.Path;

/**
 * The core-owned collaborators an engine builds its models from. Counterpart of
 * {@link StepExecutorServices}: an engine brings its binding and its adapters, and takes
 * everything shared from here.
 *
 * @param vertx                the node's Vert.x, whose worker pool runs blocking inference calls
 * @param downloader           the shared HuggingFace downloader
 * @param modelsDirectory      where downloaded weights are cached
 * @param huggingFaceToken     the HuggingFace token, or {@code null} for anonymous access; for a
 *                             runtime that downloads on its own
 * @param chatTemplateRenderer the shared model chat-template renderer
 * @param maths                the vector maths implementation of this process
 * @param configuration        the node configuration, for an engine's deployment-wide settings
 *
 * @author Rémi SULTAN (remi.sultan at graviteesource.com)
 * @author GraviteeSource Team
 */
public record EngineServices(
  Vertx vertx,
  ModelDownloader downloader,
  Path modelsDirectory,
  String huggingFaceToken,
  ChatTemplateRenderer chatTemplateRenderer,
  GioMaths maths,
  Configuration configuration
) {}
