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

import io.gravitee.singularitee.adapter.resolver.CacheMarker;
import io.gravitee.singularitee.adapter.resolver.CachePaths;
import io.gravitee.singularitee.adapter.resolver.ExcludePatterns;
import io.gravitee.singularitee.plugin.api.EngineServices;
import io.gravitee.singularitee.plugin.api.ModelDownloader;
import io.reactivex.rxjava3.core.Single;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.function.Predicate;
import java.util.stream.Collectors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Resolves a vLLM model to a local directory, downloading it from HuggingFace
 * when needed.
 *
 * <p>vLLM can fetch weights itself, but then the download happens inside the
 * embedded CPython interpreter: it does not share the cache the other engines
 * use, it does not report progress through our logs, and it makes the model
 * cache depend on the Python environment. Every other backend (llama.cpp, ONNX,
 * GLiNER) resolves its files in Java through the {@link ModelDownloader}
 * first and hands the engine a path. This does the same for vLLM, so all four
 * share one cache layout and one download path.
 *
 * <p>The engine is then pointed at the resulting directory, which also means it
 * loads offline: nothing is fetched once the cache is warm.
 *
 * @author Rémi SULTAN (remi.sultan at graviteesource.com)
 * @author GraviteeSource Team
 */
public final class VllmModelResolver {

  private static final Logger LOGGER = LoggerFactory.getLogger(VllmModelResolver.class);

  /**
   * Metadata vLLM reads: the model config, the tokenizer in any of its forms,
   * and chat/generation templates. Small, and all of it is needed.
   */
  private static final Set<String> METADATA_SUFFIXES = Set.of(".json", ".txt", ".model", ".jinja");

  /** Weight formats, most preferred first. */
  private static final String SAFETENSORS = ".safetensors";

  private static final String PYTORCH_BIN = ".bin";

  /**
   * Never useful to vLLM and sometimes very large: other runtimes' copies of the
   * same weights, and repository furniture.
   */
  private static final Set<String> EXCLUDED_SUFFIXES = Set.of(
    ".gguf",
    ".onnx",
    ".onnx_data",
    ".pth",
    ".pt",
    ".h5",
    ".msgpack",
    ".tflite",
    ".png",
    ".jpg",
    ".jpeg",
    ".gif",
    ".svg",
    ".md"
  );

  /** The configuration key that lets pickle-only weights load. */
  public static final String ALLOW_PICKLE_KEY = "ai.vllm.allow-pickle-weights";

  private final ModelDownloader downloader;
  private final Path cacheDir;
  private final boolean allowPickle;

  /** The resolver of this node: its downloader, its models directory and its pickle policy. */
  static VllmModelResolver of(EngineServices services) {
    return new VllmModelResolver(
      services.downloader(),
      services.modelsDirectory(),
      services.configuration().getProperty(ALLOW_PICKLE_KEY, Boolean.class, false)
    );
  }

  /** Full control over the downloader and cache directory; pickle weights refused. */
  public VllmModelResolver(ModelDownloader downloader, Path cacheDir) {
    this(downloader, cacheDir, false);
  }

  /**
   * @param allowPickle whether a model or adapter whose only weights are PyTorch {@code .bin}
   *                    files may load. Those are pickles, and unpickling runs code embedded in
   *                    the file, so a repository can execute code in the server at load time.
   *                    Safetensors carry tensors only.
   */
  public VllmModelResolver(ModelDownloader downloader, Path cacheDir, boolean allowPickle) {
    this.downloader = downloader;
    this.cacheDir = cacheDir;
    this.allowPickle = allowPickle;
  }

  /** Resolves {@code modelName} with no download excludes. */
  public Single<Path> resolve(String modelName) {
    return resolve(modelName, List.of());
  }

  /**
   * Resolves {@code modelName} to a local directory holding the model.
   *
   * @param modelName a HuggingFace repo id, or an absolute path to a directory
   *                  that already holds one
   * @param exclude   {@code download.exclude:} globs; files matching any of them
   *                  are left in the repository. Narrows {@link #selectFiles},
   *                  never widens it.
   * @return the local directory to hand to vLLM
   */
  public Single<Path> resolve(String modelName, List<String> exclude) {
    if (modelName == null || modelName.isBlank()) {
      return Single.error(new IllegalArgumentException("vLLM model name must not be blank"));
    }

    // Already a local model directory: nothing to fetch.
    Path asPath = Path.of(modelName);
    if (Files.isDirectory(asPath)) {
      LOGGER.info("vLLM model is local: {}", asPath.toAbsolutePath());
      return checkedDirectory(modelName, asPath.toAbsolutePath());
    }

    // Mirror the HF handle on disk: <cacheRoot>/<org>/<model>
    Path modelCacheDir;
    try {
      modelCacheDir = CachePaths.under(cacheDir, modelName);
    } catch (IllegalArgumentException e) {
      return Single.error(e);
    }
    if (CacheMarker.isComplete(modelCacheDir, null)) {
      LOGGER.info("vLLM model already cached: {}", modelCacheDir.toAbsolutePath());
      return checkedDirectory(modelName, modelCacheDir.toAbsolutePath());
    }

    LOGGER.info("Downloading vLLM model [{}] from HuggingFace", modelName);
    ensureCacheDir(modelCacheDir);

    return downloader
      .listRepoFileSizes(modelName)
      .flatMap(repoFileSizes -> {
        if (!allowPickle && pickleOnly(repoFileSizes.keySet(), exclude)) {
          return Single.<List<Path>>error(pickleRefused(modelName));
        }
        List<String> files = selectFiles(repoFileSizes.keySet(), exclude);
        if (files.stream().noneMatch(VllmModelResolver::isWeight)) {
          return Single.<List<Path>>error(
            new IllegalStateException(
              "vLLM model [" +
                modelName +
                "]: the HuggingFace repository contains no loadable weights " +
                "(.safetensors or .bin)" +
                (exclude == null || exclude.isEmpty()
                    ? ""
                    : " once download.exclude " + exclude + " is applied")
            )
          );
        }
        long bytes = files
          .stream()
          .mapToLong(f -> repoFileSizes.getOrDefault(f, 0L))
          .sum();
        LOGGER.info(
          "Downloading {} file(s), {} for vLLM model [{}]",
          files.size(),
          humanReadable(bytes),
          modelName
        );
        return downloader.download(modelName, files, modelCacheDir, repoFileSizes);
      })
      .map(paths -> {
        CacheMarker.mark(modelCacheDir, null, paths);
        LOGGER.info("vLLM model resolved to: {}", modelCacheDir.toAbsolutePath());
        return modelCacheDir.toAbsolutePath();
      });
  }

  /**
   * Downloads only a LoRA adapter folder of {@code repo}: the files under {@code adapterPath/}, with the same
   * metadata-plus-one-weight-format selection as a model. Nothing else in the repository is fetched, so an
   * adapter published next to GGUFs or full weights costs its own few MB. Cached under the repository's
   * directory with its own marker, so it is never mistaken for a complete copy of the repository.
   *
   * @return the repository's cache directory; the adapter sits at {@code adapterPath} inside it
   */
  public Single<Path> resolveAdapter(String repo, String adapterPath) {
    if (repo == null || repo.isBlank() || adapterPath == null || adapterPath.isBlank()) {
      return Single.error(
        new IllegalArgumentException("LoRA repository and path must not be blank")
      );
    }
    String prefix = stripSlashes(adapterPath) + "/";
    String key = "lora:" + stripSlashes(adapterPath);
    Path repoCacheDir;
    try {
      repoCacheDir = CachePaths.under(cacheDir, repo);
    } catch (IllegalArgumentException e) {
      return Single.error(e);
    }
    if (CacheMarker.isComplete(repoCacheDir, key)) {
      LOGGER.info("LoRA adapter already cached: {}", repoCacheDir.resolve(prefix).toAbsolutePath());
      return checkedDirectory(
        repo + "/" + prefix,
        repoCacheDir.resolve(prefix).toAbsolutePath()
      ).map(ignored -> repoCacheDir.toAbsolutePath());
    }
    ensureCacheDir(repoCacheDir);
    return downloader
      .listRepoFileSizes(repo)
      .flatMap(repoFileSizes -> {
        List<String> files = selectAdapterFiles(repoFileSizes.keySet(), prefix);
        if (!allowPickle && files.stream().anyMatch(f -> hasSuffix(f, PYTORCH_BIN))) {
          return Single.<List<Path>>error(pickleRefused(repo + "/" + prefix));
        }
        if (files.stream().noneMatch(f -> f.equals(prefix + "adapter_config.json"))) {
          return Single.<List<Path>>error(
            new IllegalStateException(
              "LoRA adapter [" +
                repo +
                "/" +
                prefix +
                "]: no adapter_config.json under that path " +
                "(found " +
                files +
                ")"
            )
          );
        }
        LOGGER.info("Downloading LoRA adapter [{}] from [{}]: {}", prefix, repo, files);
        return downloader.download(repo, files, repoCacheDir, repoFileSizes);
      })
      .map(paths -> {
        CacheMarker.mark(repoCacheDir, key, paths);
        return repoCacheDir.toAbsolutePath();
      });
  }

  /** The files of one adapter folder: only paths under {@code prefix}, then the usual selection. */
  static List<String> selectAdapterFiles(Set<String> repoFiles, String prefix) {
    Set<String> under = new java.util.TreeSet<>();
    for (String file : repoFiles) {
      if (file.startsWith(prefix)) under.add(file);
    }
    return selectFiles(under);
  }

  private static String stripSlashes(String path) {
    String p = path.strip();
    while (p.startsWith("/")) p = p.substring(1);
    while (p.endsWith("/")) p = p.substring(0, p.length() - 1);
    return p;
  }

  /**
   * Picks the files vLLM needs.
   *
   * <p>Repositories routinely ship the same weights several times over: a GGUF
   * for llama.cpp, an ONNX export, a legacy PyTorch {@code .bin} beside the
   * safetensors. Downloading all of it would multiply the transfer for no
   * benefit, so this takes the metadata plus exactly one weight format,
   * preferring safetensors and falling back to {@code .bin} only when the repo
   * has no safetensors at all.
   *
   * <p>The workspace's {@code download.exclude:} globs are applied on top, and
   * deliberately <em>before</em> the weight format is chosen: excluding a repo's
   * safetensors then falls back to its {@code .bin} weights rather than selecting
   * a format that has just been excluded away to nothing.
   */
  static List<String> selectFiles(Set<String> repoFiles) {
    return selectFiles(repoFiles, List.of());
  }

  static List<String> selectFiles(Set<String> repoFiles, List<String> exclude) {
    Predicate<String> excluded = ExcludePatterns.excluder(exclude);

    List<String> candidates = repoFiles
      .stream()
      .filter(file -> !hasAnySuffix(file, EXCLUDED_SUFFIXES))
      .filter(file -> !excluded.test(file))
      .toList();

    boolean hasSafetensors = candidates.stream().anyMatch(f -> hasSuffix(f, SAFETENSORS));
    String weightSuffix = hasSafetensors ? SAFETENSORS : PYTORCH_BIN;

    return candidates
      .stream()
      .filter(file -> hasAnySuffix(file, METADATA_SUFFIXES) || hasSuffix(file, weightSuffix))
      .sorted()
      .toList();
  }

  /**
   * Whether the weights {@link #selectFiles} would pick are pickles: the repository has
   * {@code .bin} weights and, after the excludes, no safetensors.
   */
  static boolean pickleOnly(Set<String> repoFiles, List<String> exclude) {
    return selectFiles(repoFiles, exclude)
      .stream()
      .anyMatch(f -> hasSuffix(f, PYTORCH_BIN));
  }

  private static boolean isWeight(String file) {
    return hasSuffix(file, SAFETENSORS) || hasSuffix(file, PYTORCH_BIN);
  }

  /** A local or cached directory, refused when its only weights are pickles. */
  private Single<Path> checkedDirectory(String modelName, Path dir) {
    if (allowPickle || !Files.isDirectory(dir)) {
      return Single.just(dir);
    }
    try (var walk = Files.walk(dir)) {
      Set<String> files = walk
        .filter(Files::isRegularFile)
        .map(f -> dir.relativize(f).toString())
        .collect(Collectors.toSet());
      return pickleOnly(files, List.of())
        ? Single.error(pickleRefused(modelName))
        : Single.just(dir);
    } catch (IOException e) {
      return Single.error(e);
    }
  }

  private static IllegalStateException pickleRefused(String what) {
    return new IllegalStateException(
      "vLLM weights [" +
        what +
        "]: the only weights are PyTorch .bin pickles, which can run code when loaded. " +
        "Use a safetensors build of the model, or set " +
        ALLOW_PICKLE_KEY +
        "=true if you trust the source"
    );
  }

  private static boolean hasSuffix(String file, String suffix) {
    return file.toLowerCase(Locale.ENGLISH).endsWith(suffix);
  }

  private static boolean hasAnySuffix(String file, Set<String> suffixes) {
    String lower = file.toLowerCase(Locale.ENGLISH);
    return suffixes.stream().anyMatch(lower::endsWith);
  }

  private static String humanReadable(long bytes) {
    if (bytes >= 1024L * 1024 * 1024) {
      return String.format(Locale.ROOT, "%.1f GiB", bytes / (1024.0 * 1024 * 1024));
    }
    return String.format(Locale.ROOT, "%.1f MiB", bytes / (1024.0 * 1024));
  }

  private void ensureCacheDir(Path dir) {
    try {
      Files.createDirectories(dir);
    } catch (IOException e) {
      throw new IllegalStateException(
        "Could not create model cache directory: " + dir + " (" + e + ")",
        e
      );
    }
  }
}
