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
package io.gravitee.singularitee.plugin.engine.llamacpp;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;

import io.gravitee.singularitee.plugin.api.ModelDownloader;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** A GGUF file path joins the repository's cache directory without escaping it. */
class GgufModelResolverTest {

  @Test
  void a_file_path_that_escapes_the_repository_is_refused(@TempDir Path cache) {
    var resolver = new GgufModelResolver(mock(ModelDownloader.class), cache);

    assertThatThrownBy(() -> resolver.resolve("acme/model", "../../elsewhere/x.gguf")).isInstanceOf(
      IllegalArgumentException.class
    );
  }
}
