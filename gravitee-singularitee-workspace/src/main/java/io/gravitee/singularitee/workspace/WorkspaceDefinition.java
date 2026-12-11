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
package io.gravitee.singularitee.workspace;

import com.fasterxml.jackson.annotation.JsonAnySetter;
import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonFormat;
import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;
import io.gravitee.singularitee.engine.api.model.ModelLoadRequest;
import java.util.List;
import java.util.Map;

/**
 * Jackson-deserialisable tree for a Singularitee workspace YAML file.
 *
 * <p>These records are the YAML schema: each {@code @JsonProperty} name is a key a workspace
 * may write. {@link YamlWorkspaceLoader} turns the tree into {@link ModelLoadRequest}s and
 * the pipeline model; defaults noted here are what that mapping applies when a key is absent.
 * Unknown keys are ignored at every level.
 *
 * @author Rémi SULTAN (remi.sultan at graviteesource.com)
 * @author GraviteeSource Team
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public record WorkspaceDefinition(
  /** The single top-level {@code workspace:} mapping; required. */
  @JsonProperty("workspace") WorkspaceRoot workspace
) {
  /**
   * Body of the {@code workspace:} mapping.
   *
   * <p>Every section is optional. Sections pulled in through {@code includes:} are appended
   * to the ones declared inline; {@code tags:} comes from the root file only.
   */
  public record WorkspaceRoot(
    /** {@code name}: label used in logs. Falls back to the first included model file's name. */
    @JsonProperty("name") String name,
    /** {@code remote}: gRPC endpoints that {@code remote_*} models and remote pipelines call. */
    @JsonProperty("remote") RemoteConfig remote,
    /** {@code models}: models to publish, in declaration order. */
    @JsonProperty("models") List<ModelDefinition> models,
    /** {@code pipelines}: pipelines to publish, in declaration order. */
    @JsonProperty("pipelines") List<PipelineDefinition> pipelines,
    /** {@code templates}: named Jinja templates steps reference by id. */
    @JsonProperty("templates") List<TemplateDefinition> templates,
    /**
     * {@code tags}: named, reusable reasoning/tool tag sets. A step references one by writing
     * the id as its whole {@code tags:} value ({@code tags: harmony}).
     */
    @JsonProperty("tags") List<TagsDef> tags,
    /** {@code includes}: fragment files merged into this workspace. */
    @JsonProperty("includes") IncludesDef includes,
    /**
     * Any top-level section this module does not model itself: a list of {@code {id, ...}}
     * entries reaches a step's codec untyped through {@code StepCodecContext.section(name)}.
     * A step plugin owns the schema of its own workspace section.
     */
    @JsonAnySetter Map<String, Object> extras
  ) {}

  /**
   * Typed include directives for workspace composition.
   *
   * <p>Each list holds file names or glob patterns resolved against the sibling folder named
   * after the key ({@code models/}, {@code pipelines/}, {@code templates/}). Only the matching
   * section is extracted from each file: a file listed under {@code models:} contributes its
   * {@code workspace.models} list and nothing else. Globs expand alphabetically.
   */
  @JsonIgnoreProperties(ignoreUnknown = true)
  public record IncludesDef(
    /** {@code models}: files under {@code models/} whose {@code workspace.models} are appended. */
    @JsonProperty("models") List<String> models,
    /** {@code pipelines}: files under {@code pipelines/} whose {@code workspace.pipelines} are appended. */
    @JsonProperty("pipelines") List<String> pipelines,
    /** {@code templates}: files under {@code templates/} whose {@code workspace.templates} are appended. */
    @JsonProperty("templates") List<String> templates
  ) {}

  // ── Remote config ──────────────────────────────────────────────────────────

  /** The {@code remote:} section: where remote models and pipelines are served from. */
  @JsonIgnoreProperties(ignoreUnknown = true)
  public record RemoteConfig(
    /** {@code default}: endpoint used when a model or pipeline names no {@code server}. Registered under id {@code default}. */
    @JsonProperty("default") RemoteEndpoint defaultEndpoint,
    /** {@code servers}: named endpoints referenced through {@code server:}. Entries without an id are dropped. */
    @JsonProperty("servers") List<RemoteEndpoint> servers
  ) {}

  /** One remote Singularitee gRPC endpoint. */
  @JsonIgnoreProperties(ignoreUnknown = true)
  public record RemoteEndpoint(
    /** {@code id}: name used by {@code server:} references. */
    @JsonProperty("id") String id,
    /** {@code host}: hostname or IP of the remote gRPC server. */
    @JsonProperty("host") String host,
    /** {@code port}: gRPC port of the remote server. */
    @JsonProperty("port") int port,
    /**
     * {@code http2_keep_alive_timeout}: HTTP/2 keep-alive interval in seconds. {@code -1}
     * (the default) keeps idle connections open indefinitely; any positive value is how long
     * an idle connection is held before the client closes it.
     */
    @JsonProperty("http2_keep_alive_timeout") Integer http2KeepAliveTimeout,
    /** {@code username}: HTTP Basic user sent as gRPC metadata. Unset = no authentication. */
    @JsonProperty("username") String username,
    /** {@code password}: HTTP Basic password paired with {@link #username()}. */
    @JsonProperty("password") String password,
    /**
     * {@code ssl}: reach the endpoint over TLS. Server certificates are validated against the
     * JVM default trust store and ALPN negotiates HTTP/2; client certificates are not
     * supported here. Defaults to {@code false} (plaintext), so Basic credentials on a
     * non-loopback endpoint require {@code ssl: true}: without it the endpoint is refused at load.
     */
    @JsonProperty("ssl") Boolean ssl
  ) {
    /** Keep-alive value meaning "never close an idle connection". */
    public static final int DEFAULT_HTTP2_KEEP_ALIVE_TIMEOUT = -1;

    /** Plaintext endpoint with default keep-alive and no credentials. */
    public RemoteEndpoint(String id, String host, int port) {
      this(id, host, port, null, null, null, null);
    }

    /** Plaintext endpoint without credentials. */
    public RemoteEndpoint(String id, String host, int port, Integer http2KeepAliveTimeout) {
      this(id, host, port, http2KeepAliveTimeout, null, null, null);
    }

    /** Plaintext endpoint with Basic credentials. */
    public RemoteEndpoint(
      String id,
      String host,
      int port,
      Integer http2KeepAliveTimeout,
      String username,
      String password
    ) {
      this(id, host, port, http2KeepAliveTimeout, username, password, null);
    }

    /** Returns the effective keep-alive timeout, falling back to the default when not set. */
    public int effectiveHttp2KeepAliveTimeout() {
      return http2KeepAliveTimeout != null
        ? http2KeepAliveTimeout
        : DEFAULT_HTTP2_KEEP_ALIVE_TIMEOUT;
    }

    /** Whether Basic auth credentials are configured for this endpoint. */
    public boolean hasCredentials() {
      return username != null && !username.isBlank();
    }

    /** Whether to connect over TLS; {@code false} when unset. */
    public boolean effectiveSsl() {
      return ssl != null && ssl;
    }
  }

  // ── Template ──────────────────────────────────────────────────────────────

  /**
   * A named, reusable Jinja template declared under {@code templates:}.
   *
   * <p>Steps reference it through {@code prompt.template_id:} or {@code chat_template:}. The
   * loader resolves the reference at load time, so the engine always receives the
   * materialised template string and never sees the id.
   *
   * <p>Exactly one of {@code content} or {@code file} must be set; both is a load-time error,
   * neither skips the template with a warning.
   */
  @JsonIgnoreProperties(ignoreUnknown = true)
  public record TemplateDefinition(
    /** {@code id}: name steps reference. Entries without an id are skipped. */
    @JsonProperty("id") String id,
    /** {@code content}: inline Jinja source. */
    @JsonProperty("content") String content,
    /**
     * {@code file}: path to a Jinja file, resolved against the workspace directory first and
     * the configured templates directory second. Mutually exclusive with {@code content}.
     */
    @JsonProperty("file") String file
  ) {}

  // ── Model ─────────────────────────────────────────────────────────────────

  /**
   * A model published by the workspace.
   *
   * <p>{@code type:} is either a {@link CoreModelType}, whose block is modelled here
   * ({@code remote_*} types are proxies to a {@code remote:} endpoint, {@code regex} /
   * {@code composite_classifier} / {@code llm_token_classifier} run in-process without native
   * code), or a type an engine declares, whose blocks stay untyped in {@link #blocks}.
   */
  @JsonIgnoreProperties(ignoreUnknown = true)
  public record ModelDefinition(
    /** {@code id}: stable logical id pipelines reference. */
    @JsonProperty("id") String id,
    /** {@code name}: HuggingFace repository id or local path the weights load from. */
    @JsonProperty("name") String name,
    /** {@code type}: a core or engine model type ({@code llama_cpp}, {@code vllm}, {@code regex}, ...). Required. */
    @JsonProperty("type") String type,
    /** {@code server}: id of the {@code remote:} endpoint serving a {@code remote_*} model. */
    @JsonProperty("server") String server,
    /**
     * {@code task}: slug callers route on ({@code text-generation}, {@code text-classification},
     * {@code token-classification}, {@code feature-extraction}, {@code reranking}). Unset =
     * the engine reports its own. Any other value fails the workspace.
     */
    @JsonProperty("task") String task,
    /**
     * {@code visible}: catalogue membership. {@code false} drops the model from listings and
     * from HTTP resolution while leaving it callable as a pipeline dependency and over gRPC.
     * Unset = visible.
     */
    @JsonProperty("visible") Boolean visible,
    /**
     * {@code modalities}: subset of {@code text}, {@code image}, {@code audio} the model
     * accepts. Unset = detected from the backend (llama.cpp asks the projector, vLLM reads
     * {@code config.json}); declare it where detection cannot run, such as a {@code remote_*}
     * proxy.
     */
    @JsonProperty("modalities") List<String> modalities,
    /** {@code memory_check}: {@code disabled}, {@code warn} (default) or {@code fail} when the weights may not fit. */
    @JsonProperty("memory_check") String memoryCheck,
    /** {@code download}: narrows which repository files are fetched. */
    @JsonProperty("download") DownloadDef download,
    /** {@code regex}: patterns for {@code type: regex}. */
    @JsonProperty("regex") RegexDef regex,
    /** {@code composite_classifier}: member models for {@code type: composite_classifier}. */
    @JsonProperty("composite_classifier") CompositeClassifierDef compositeClassifier,
    /** {@code llm_token_classifier}: generating model and prompt for {@code type: llm_token_classifier}. */
    @JsonProperty("llm_token_classifier") LlmTokenClassifierDef llmTokenClassifier,
    /**
     * Every other key of the entry, untyped: the engine blocks ({@code llama_cpp:},
     * {@code vllm:}, ...). An engine owns the schema of its own blocks and reads them through
     * the codec of the model's {@code type:}.
     */
    @JsonAnySetter Map<String, Object> blocks
  ) {
    /** Returns {@code true} unless the workspace explicitly hid this model. */
    public boolean isVisible() {
      return visible == null || visible;
    }
  }

  /**
   * The {@code download:} block: narrows what is pulled from HuggingFace.
   *
   * <p>Each resolver already drops the formats its engine cannot read. {@code exclude} is for
   * what those rules cannot know: a duplicate in the same format, an unwanted variant, a
   * multi-gigabyte extra.
   *
   * <p>Patterns are globs matched case-insensitively against the repository-relative path:
   * {@code *} within a segment, {@code **} across segments, {@code ?} for one character. A
   * pattern with no {@code /} also matches the bare file name, so {@code "*.pth"} catches
   * {@code original/consolidated.00.pth}.
   *
   * <p>Excludes only narrow the built-in selection and apply where a resolver picks files out
   * of a listing (vLLM, GLiNER, ONNX tokenizer directories). A file named outright in the
   * definition (a GGUF {@code path:}, an ONNX {@code model_path:}) is always fetched.
   */
  @JsonIgnoreProperties(ignoreUnknown = true)
  public record DownloadDef(
    /** {@code exclude}: glob patterns of repository files to skip. Blank entries are ignored. */
    @JsonProperty("exclude") List<String> exclude
  ) {}

  // ── Client-local model defs (pure Java, no proto) ─────────────────────────

  /**
   * One pattern of a {@code regex} model. The entity type surfaces as the {@code label} of
   * every result the engine emits and drives guard trigger matching and REDACT replacement
   * (for example {@code [SSN]}, {@code [EMAIL]}).
   */
  @JsonIgnoreProperties(ignoreUnknown = true)
  public record RegexPatternDef(
    /** {@code pattern}: Java regular expression. */
    @JsonProperty("pattern") String pattern,
    /** {@code entity_type}: label attached to every match. */
    @JsonProperty("entity_type") String entityType
  ) {}

  /** The {@code regex:} block of a client-local regex classifier. */
  @JsonIgnoreProperties(ignoreUnknown = true)
  public record RegexDef(
    /** {@code patterns}: patterns evaluated on every input. */
    @JsonProperty("patterns") List<RegexPatternDef> patterns
  ) {}

  /**
   * The {@code composite_classifier:} block: a client-local classifier that fans out to other
   * classifiers declared in the workspace and merges their results.
   */
  @JsonIgnoreProperties(ignoreUnknown = true)
  public record CompositeClassifierDef(
    /**
     * {@code models}: ids of classifier models in this workspace ({@code regex}, another
     * composite, or any remote/ONNX/GLiNER classifier).
     */
    @JsonProperty("models") List<String> models
  ) {}

  /**
   * The {@code llm_token_classifier:} block: a client-local token classifier that asks a
   * text-generation model of the workspace to list the entities in each input, each a label and
   * a value copied from the input (by default {@code {"spans":[{"label":"...","text":"..."}]}},
   * see {@link LlmAnswerDef}), and places them back into the input.
   */
  @JsonIgnoreProperties(ignoreUnknown = true)
  public record LlmTokenClassifierDef(
    /** {@code model_id}: id of a text-generation model ({@code llama_cpp}, {@code vllm}, {@code remote_llm}). Required. */
    @JsonProperty("model_id") String modelId,
    /** {@code system_prompt}: system turn sent before every input, usually the prompt the model was trained with. */
    @JsonProperty("system_prompt") String systemPrompt,
    /** {@code labels}: labels kept from the answer. Unset = every label the model emits. */
    @JsonProperty("labels") List<String> labels,
    /** {@code max_tokens}: answer budget in tokens. Unset = 1024. */
    @JsonProperty("max_tokens") Integer maxTokens,
    /** {@code context}: chat-template variables, e.g. {@code enable_thinking: false}. */
    @JsonProperty("context") Map<String, Object> context,
    /** {@code chunk_tokens}: estimated tokens per request before the input is split; {@code 0} never splits. Unset = 1024. */
    @JsonProperty("chunk_tokens") Integer chunkTokens,
    /**
     * {@code repeat_min_length}: a found value at least this long is also marked at its other
     * whole-word occurrences; {@code 0} disables. Unset = 4.
     */
    @JsonProperty("repeat_min_length") Integer repeatMinLength,
    /**
     * {@code score}: confidence signal scoring each span from its tokens' log-probabilities,
     * e.g. {@code max_token_perplexity}; {@code none} scores every span 1.0. Unset =
     * {@code max_entropy}.
     */
    @JsonProperty("score") String score,
    /** {@code answer}: where the answer keeps its items, labels and values. Unset = {@code {"spans":[{"label","text"}]}}. */
    @JsonProperty("answer") LlmAnswerDef answer,
    /**
     * {@code structured_output}: constrain decoding to the JSON schema of {@code answer}, so the
     * model can only write items the classifier reads. Unset = {@code true}.
     */
    @JsonProperty("structured_output") Boolean structuredOutput
  ) {}

  /**
   * The {@code answer:} block of {@code llm_token_classifier}: the JSON shape the model answers
   * in. Each unset key keeps its default.
   */
  @JsonIgnoreProperties(ignoreUnknown = true)
  public record LlmAnswerDef(
    /** {@code spans}: key of the items array in the answer object; {@code ""} when the answer is the array itself. Unset = {@code spans}. */
    @JsonProperty("spans") String spans,
    /** {@code label}: field of an item holding its label. Unset = {@code label}. */
    @JsonProperty("label") String label,
    /** {@code text}: field of an item holding the value copied from the input. Unset = {@code text}. */
    @JsonProperty("text") String text,
    /** {@code metadata}: other string fields an item may carry, such as {@code ref}, declared in the schema. */
    @JsonProperty("metadata") List<String> metadata
  ) {}

  // ── Pipeline ──────────────────────────────────────────────────────────────

  /**
   * A pipeline published by the workspace.
   *
   * <p>With {@code server:} set the pipeline is a proxy for one of the same id on that remote
   * endpoint and {@code steps} are ignored; otherwise {@code entry} and {@code steps} define a
   * local DAG.
   */
  @JsonIgnoreProperties(ignoreUnknown = true)
  public record PipelineDefinition(
    /** {@code id}: stable pipeline id; what clients call and what sub-pipeline steps reference. */
    @JsonProperty("id") String id,
    /** {@code name}: human-readable label. Defaults to the id (suffixed for remote proxies). */
    @JsonProperty("name") String name,
    /** {@code server}: id of the {@code remote:} endpoint that runs this pipeline. Unset = local. */
    @JsonProperty("server") String server,
    /** {@code entry}: id of the first step to execute. */
    @JsonProperty("entry") String entry,
    /** {@code task}: published task slug. Unset = derived from the model behind the {@code role: output} step. */
    @JsonProperty("task") String task,
    /** {@code visible}: {@code false} hides the pipeline from listings and HTTP resolution. Unset = visible. */
    @JsonProperty("visible") Boolean visible,
    /** {@code modalities}: accepted input modalities. Unset = union over the model-bound steps. */
    @JsonProperty("modalities") List<String> modalities,
    /** {@code steps}: the DAG nodes; order carries no execution meaning. */
    @JsonProperty("steps") List<StepDefinition> steps,
    /** {@code remote}: options for the proxy call when {@code server} is set. */
    @JsonProperty("remote") RemoteProxyDef remote
  ) {
    /** Returns {@code true} if this pipeline is a remote reference (no local steps). */
    public boolean isRemote() {
      return server != null && !server.isBlank();
    }

    /** Returns {@code true} unless the workspace explicitly hid this pipeline. */
    public boolean isVisible() {
      return visible == null || visible;
    }
  }

  /** The {@code remote:} block of a remote pipeline proxy. */
  @JsonIgnoreProperties(ignoreUnknown = true)
  public record RemoteProxyDef(
    /** {@code system_prompt}: system message prepended on the remote call, replacing any existing one. */
    @JsonProperty("system_prompt") String systemPrompt,
    /** {@code forward_messages}: send the full chat transcript instead of the flat prompt. Default {@code false}. */
    @JsonProperty("forward_messages") boolean forwardMessages
  ) {}

  // ── Step ──────────────────────────────────────────────────────────────────

  /**
   * One node of a pipeline DAG.
   *
   * <p>{@code type} selects the codec that parses {@code config}.
   */
  @JsonIgnoreProperties(ignoreUnknown = true)
  public record StepDefinition(
    /**
     * {@code id}: step id, also the Jinja identifier under which its output is exposed
     * ({@code {{ my_step.output }}}); must match {@code [A-Za-z_][A-Za-z0-9_]*}.
     */
    @JsonProperty("id") String id,
    /** {@code type}: the step type string a plugin provides ({@code infer}, {@code classify}, ...). Required. */
    @JsonProperty("type") String type,
    /** {@code role}: {@code output} (default), {@code thinking} or {@code internal}; only meaningful on {@code infer}. */
    @JsonProperty("role") String role,
    /** {@code next_step}: id of the step that follows on the plain edge; for {@code loop}, the exit step. */
    @JsonProperty("next_step") String nextStep,
    /**
     * {@code config}: the type-specific block, kept raw. The step type's codec (owned by the
     * plugin providing the type) parses and validates it at load.
     */
    @JsonProperty("config") java.util.Map<String, Object> config
  ) {}

  // ── Tags ──────────────────────────────────────────────────────────────────

  /**
   * A reasoning/tool tag set: the {@code tags:} block of an infer step or an entry of the
   * workspace {@code tags:} list.
   *
   * <p>Each marker key accepts a single string or a list; the first entry is the primary
   * marker and the rest are alternatives matched alongside it.
   */
  @JsonIgnoreProperties(ignoreUnknown = true)
  public record TagsDef(
    /**
     * {@code id}: names a workspace-level entry, or references one when a step's whole
     * {@code tags:} value is a bare string (parsed through {@link #ref(String)}).
     */
    @JsonProperty("id") String id,
    /** {@code reasoning_open}: marker(s) opening the reasoning channel. */
    @JsonFormat(with = JsonFormat.Feature.ACCEPT_SINGLE_VALUE_AS_ARRAY)
    @JsonProperty("reasoning_open")
    List<String> reasoningOpen,
    /** {@code reasoning_repeatable}: whether the reasoning channel may reopen within one generation. Unset = engine default. */
    @JsonProperty("reasoning_repeatable") Boolean reasoningRepeatable,
    /** {@code reasoning_close}: marker(s) closing the reasoning channel. */
    @JsonFormat(with = JsonFormat.Feature.ACCEPT_SINGLE_VALUE_AS_ARRAY)
    @JsonProperty("reasoning_close")
    List<String> reasoningClose,
    /** {@code tool_open}: marker(s) opening the tool-call channel. */
    @JsonFormat(with = JsonFormat.Feature.ACCEPT_SINGLE_VALUE_AS_ARRAY)
    @JsonProperty("tool_open")
    List<String> toolOpen,
    /** {@code tool_close}: marker(s) closing the tool-call channel. */
    @JsonFormat(with = JsonFormat.Feature.ACCEPT_SINGLE_VALUE_AS_ARRAY)
    @JsonProperty("tool_close")
    List<String> toolClose
  ) {
    /** A bare string as the whole {@code tags:} value is a reference by id. */
    @JsonCreator(mode = JsonCreator.Mode.DELEGATING)
    public static TagsDef ref(String id) {
      return new TagsDef(id, null, null, null, null, null);
    }

    /** True when this instance is only a reference to a named workspace tag set. */
    public boolean isReference() {
      return (
        id != null &&
        reasoningOpen == null &&
        reasoningClose == null &&
        toolOpen == null &&
        toolClose == null &&
        reasoningRepeatable == null
      );
    }
  }
}
