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
package io.gravitee.singularitee.plugin.engine.gliner;

import io.gravitee.singularitee.adapter.resolver.CacheMarker;
import io.gravitee.singularitee.adapter.resolver.CachePaths;
import io.gravitee.singularitee.adapter.resolver.ExcludePatterns;
import io.gravitee.singularitee.engine.api.model.ModelLoadRequest;
import io.gravitee.singularitee.plugin.api.ModelDownloader;
import io.reactivex.rxjava3.core.Single;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.function.Function;
import java.util.function.Predicate;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Resolves GLiNER model directories, downloading from HuggingFace when needed.
 *
 * <p>GLiNER4j expects a single root directory containing:
 * <ul>
 *   <li>ONNX variant sub-directories ({@code onnx/}, {@code onnx_fp16/}, {@code onnx_quantized/}) — or,
 *       for a llama.cpp/ggml bundle ({@code "engine": "llamacpp"}), one {@code gguf/} directory whose
 *       {@code model.gguf} is the f16 default and {@code model-<variant>.gguf} a quantisation
 *       ({@code q8_0}, {@code q4_0}); the {@code variant} option then names the quantisation</li>
 *   <li>Tokenizer files ({@code tokenizer.json}, etc.) at the root</li>
 *   <li>{@code gliner4j_config.json} at the root (declares the family and the engine)</li>
 * </ul>
 *
 * <p>Resolution strategy for the {@code model_dir} field:
 * <ol>
 *   <li>If the path is an existing local directory, use it as-is.</li>
 *   <li>If a cached copy exists at {@code ~/.cache/gravitee-singularitee/models/{name}/}, use it.</li>
 *   <li>Otherwise download the required files from HuggingFace and cache locally.</li>
 * </ol>
 *
 * @author Rémi SULTAN (remi.sultan at graviteesource.com)
 * @author GraviteeSource Team
 */
public final class GlinerModelResolver {

  private static final Logger LOGGER = LoggerFactory.getLogger(GlinerModelResolver.class);

  private final ModelDownloader downloader;
  private final Path cacheDir;

  /**
   * @param downloader the shared HuggingFace downloader
   * @param cacheDir   the models directory
   */
  public GlinerModelResolver(ModelDownloader downloader, Path cacheDir) {
    this.downloader = downloader;
    this.cacheDir = cacheDir;
  }

  /**
   * Resolves the bundle of a {@code gliner_classifier} model and returns the request with its
   * {@code model_dir} rewritten to an absolute local path.
   */
  public Single<ModelLoadRequest<GlinerClassifierConfig>> resolveClassifier(
    ModelLoadRequest<GlinerClassifierConfig> request
  ) {
    return inModelCache(request.modelName(), dir ->
      resolveClassifier(request, request.modelName(), dir)
    );
  }

  /**
   * Resolves the bundle of a {@code gliner_ner} model and returns the request with its
   * {@code model_dir} rewritten to an absolute local path.
   */
  public Single<ModelLoadRequest<GlinerNerConfig>> resolveNer(
    ModelLoadRequest<GlinerNerConfig> request
  ) {
    return inModelCache(request.modelName(), dir -> resolveNer(request, request.modelName(), dir));
  }

  /**
   * Resolves the bundle of a {@code gliner_decision} model and returns the request with its
   * {@code model_dir} rewritten to an absolute local path.
   */
  public Single<ModelLoadRequest<GlinerDecisionConfig>> resolveDecision(
    ModelLoadRequest<GlinerDecisionConfig> request
  ) {
    return inModelCache(request.modelName(), dir ->
      resolveDecision(request, request.modelName(), dir)
    );
  }

  /** Runs {@code resolution} against the model's cache directory. */
  private <T> Single<T> inModelCache(String modelName, Function<Path, Single<T>> resolution) {
    // mirror the HF handle on disk: <cacheRoot>/<org-id>/<model-id>
    Path modelCacheDir;
    try {
      modelCacheDir = CachePaths.under(cacheDir, modelName);
    } catch (IllegalArgumentException e) {
      return Single.error(e);
    }
    return resolution.apply(modelCacheDir);
  }

  private Single<ModelLoadRequest<GlinerClassifierConfig>> resolveClassifier(
    ModelLoadRequest<GlinerClassifierConfig> request,
    String modelName,
    Path modelCacheDir
  ) {
    GlinerClassifierConfig cfg = request.config();
    String variant = cfg.variant().isBlank() ? "onnx" : cfg.variant();
    return resolveModelDir(
      modelName,
      cfg.modelDir(),
      variant,
      modelCacheDir,
      request.downloadExclude()
    ).map(resolvedDir -> {
      var newCfg = cfg.withModelDir(resolvedDir.toString());
      return request.withConfig(newCfg);
    });
  }

  private Single<ModelLoadRequest<GlinerDecisionConfig>> resolveDecision(
    ModelLoadRequest<GlinerDecisionConfig> request,
    String modelName,
    Path modelCacheDir
  ) {
    GlinerDecisionConfig cfg = request.config();
    String variant = cfg.variant().isBlank() ? "onnx" : cfg.variant();
    return resolveModelDir(
      modelName,
      cfg.modelDir(),
      variant,
      modelCacheDir,
      request.downloadExclude()
    ).map(resolvedDir -> request.withConfig(cfg.withModelDir(resolvedDir.toString())));
  }

  private Single<ModelLoadRequest<GlinerNerConfig>> resolveNer(
    ModelLoadRequest<GlinerNerConfig> request,
    String modelName,
    Path modelCacheDir
  ) {
    GlinerNerConfig cfg = request.config();
    String variant = cfg.variant().isBlank() ? "onnx" : cfg.variant();
    return resolveModelDir(
      modelName,
      cfg.modelDir(),
      variant,
      modelCacheDir,
      request.downloadExclude()
    ).map(resolvedDir -> {
      var newCfg = cfg.withModelDir(resolvedDir.toString());
      return request.withConfig(newCfg);
    });
  }

  /**
   * Resolves a model directory: local, then cached, then download from HuggingFace. Fully reactive: the
   * Vert.x event loop is never blocked, so download progress logging ticks normally.
   */
  private Single<Path> resolveModelDir(
    String modelName,
    String modelDir,
    String variant,
    Path modelCacheDir,
    List<String> exclude
  ) {
    // 1. Already a local directory with the variant sub-folder (or a gguf/ bundle)
    if (modelDir != null && !modelDir.isBlank() && !modelDir.equals(".")) {
      Path local = Path.of(modelDir);
      if (hasBundle(local, variant)) {
        LOGGER.info("GLiNER model is local: {}", local.toAbsolutePath());
        return Single.just(local.toAbsolutePath());
      }
    }

    // 2. A previous run downloaded every file this variant needs
    if (CacheMarker.isComplete(modelCacheDir, variant)) {
      LOGGER.info("GLiNER model already cached: {}", modelCacheDir.toAbsolutePath());
      return Single.just(modelCacheDir.toAbsolutePath());
    }

    // 3. Download from HuggingFace
    LOGGER.info("Downloading GLiNER model [{}] from HuggingFace (variant={})", modelName, variant);
    ensureCacheDir(modelCacheDir);

    return downloader
      .listRepoFileSizes(modelName)
      .flatMap(repoFileSizes -> {
        // Only the root files (tokenizer, gliner4j_config.json, ...) and the requested
        // ONNX variant sub-directory — or, for a ggml bundle, gguf/ minus the other
        // quantisations — are needed. The workspace's download.exclude: globs narrow
        // that further.
        List<String> filesToDownload = selectFiles(
          repoFileSizes.keySet(),
          variant,
          ExcludePatterns.excluder(exclude)
        );
        if (filesToDownload.isEmpty()) {
          return Single.<List<Path>>error(
            new IllegalStateException(
              "GLiNER model [" +
                modelName +
                "]: no files found for variant '" +
                variant +
                "' in the HuggingFace repository"
            )
          );
        }
        LOGGER.info(
          "Downloading {} file(s) for GLiNER model [{}]",
          filesToDownload.size(),
          modelName
        );
        return downloader.download(modelName, filesToDownload, modelCacheDir, repoFileSizes);
      })
      .map(paths -> {
        CacheMarker.mark(modelCacheDir, variant, paths);
        LOGGER.info("GLiNER model resolved to: {}", modelCacheDir.toAbsolutePath());
        return modelCacheDir.toAbsolutePath();
      });
  }

  /** llama.cpp/ggml bundles keep every weight under {@code gguf/} whatever the variant. */
  private static final String GGUF_DIR = "gguf";

  /**
   * Whether a user-supplied {@code dir} holds a bundle: the ONNX variant folder, or a {@code gguf/}
   * folder with at least one {@code .gguf} file. Which weights a local bundle carries is the
   * user's choice, so the variant is not checked against them.
   */
  static boolean hasBundle(Path dir, String variant) {
    return (
      Files.isDirectory(dir) &&
      (Files.isDirectory(dir.resolve(variant)) || !ggufFiles(dir.resolve(GGUF_DIR)).isEmpty())
    );
  }

  /** The {@code .gguf} file names directly under {@code ggufDir}; empty when it is absent or unreadable. */
  private static List<String> ggufFiles(Path ggufDir) {
    if (!Files.isDirectory(ggufDir)) {
      return List.of();
    }
    try (var entries = Files.list(ggufDir)) {
      return entries
        .filter(Files::isRegularFile)
        .map(p -> p.getFileName().toString())
        .filter(name -> name.endsWith(".gguf"))
        .toList();
    } catch (IOException e) {
      LOGGER.warn("Cannot list GLiNER gguf directory {}", ggufDir, e);
      return List.of();
    }
  }

  /**
   * The repository files to fetch for {@code variant}: every root file, plus the ONNX
   * {@code <variant>/} folder — or, when the repository is a ggml bundle ({@code gguf/} present and
   * no such ONNX folder), the {@code gguf/} folder minus the quantisations that were not asked for:
   * {@code model-<q>.gguf} only when {@code q} equals the variant, and the f16 {@code model.gguf}
   * only when no {@code model-<variant>.gguf} exists (gliner4j falls back to it). Other files
   * under {@code gguf/} (heads, backbones, references) always come along.
   */
  static List<String> selectFiles(
    java.util.Collection<String> repoFiles,
    String variant,
    Predicate<String> excluded
  ) {
    String variantPrefix = variant + "/";
    String ggufPrefix = GGUF_DIR + "/";
    boolean onnx = repoFiles.stream().anyMatch(f -> f.startsWith(variantPrefix));
    boolean ggml = !onnx && repoFiles.stream().anyMatch(f -> f.startsWith(ggufPrefix));
    String wanted = ggufPrefix + "model-" + variant + ".gguf";
    boolean hasWanted = repoFiles.contains(wanted);
    Predicate<String> keep = file -> {
      if (!file.contains("/")) return true;
      if (!ggml) return file.startsWith(variantPrefix);
      if (!file.startsWith(ggufPrefix)) return false;
      String name = file.substring(ggufPrefix.length());
      if (name.equals("model.gguf")) return !hasWanted;
      if (name.startsWith("model-") && name.endsWith(".gguf")) return file.equals(wanted);
      return true;
    };
    return repoFiles
      .stream()
      .filter(keep)
      .filter(f -> !excluded.test(f))
      .toList();
  }

  private void ensureCacheDir(Path dir) {
    try {
      Files.createDirectories(dir);
    } catch (IOException e) {
      throw new IllegalStateException("Failed to create GLiNER cache directory: " + dir, e);
    }
  }
}
