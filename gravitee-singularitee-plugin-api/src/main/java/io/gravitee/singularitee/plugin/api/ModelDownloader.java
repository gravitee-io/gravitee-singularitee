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

import io.reactivex.rxjava3.core.Single;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Fetches model files from a HuggingFace repository. Owned by the core, so every engine shares
 * one connection pool, one token and one download path.
 *
 * @author Rémi SULTAN (remi.sultan at graviteesource.com)
 * @author GraviteeSource Team
 */
public interface ModelDownloader {
  /**
   * Downloads {@code files} of {@code repository} into {@code targetDir}, keeping their
   * repository-relative paths.
   *
   * @return the local paths of the files that exist in the repository, in request order
   */
  Single<List<Path>> download(String repository, List<String> files, Path targetDir);

  /**
   * Same as {@link #download(String, List, Path)} against a listing already fetched with
   * {@link #listRepoFileSizes(String)}, sparing a second listing call.
   */
  Single<List<Path>> download(
    String repository,
    List<String> files,
    Path targetDir,
    Map<String, Long> repoFileSizes
  );

  /** The repository-relative path of every file in {@code repository}. */
  Single<Set<String>> listRepoFiles(String repository);

  /** Every file of {@code repository} with its size in bytes, {@code -1} when the listing reports none. */
  Single<Map<String, Long>> listRepoFileSizes(String repository);
}
