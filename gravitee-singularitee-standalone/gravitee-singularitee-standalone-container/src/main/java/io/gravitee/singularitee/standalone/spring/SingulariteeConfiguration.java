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
package io.gravitee.singularitee.standalone.spring;

import io.gravitee.node.api.Node;
import io.gravitee.node.api.cache.CacheManager;
import io.gravitee.node.api.cluster.ClusterManager;
import io.gravitee.node.api.configuration.Configuration;
import io.gravitee.node.api.license.License;
import io.gravitee.node.api.license.LicenseManager;
import io.gravitee.node.api.opentelemetry.InstrumenterTracerFactory;
import io.gravitee.node.api.opentelemetry.Tracer;
import io.gravitee.node.api.opentelemetry.TracerFactory;
import io.gravitee.node.plugin.cache.standalone.StandaloneCacheManager;
import io.gravitee.node.plugin.cluster.standalone.StandaloneClusterManager;
import io.gravitee.plugin.core.api.Plugin;
import io.gravitee.plugin.core.api.PluginClassLoaderFactory;
import io.gravitee.plugin.core.api.PluginRegistry;
import io.gravitee.singularitee.engine.api.StreamingConfig;
import io.gravitee.singularitee.engine.api.metrics.InferenceMetrics;
import io.gravitee.singularitee.engine.api.pipeline.TodoSessionStore;
import io.gravitee.singularitee.engine.api.pipeline.executor.SpanNames;
import io.gravitee.singularitee.engine.api.pipeline.executor.TemplateRenderer;
import io.gravitee.singularitee.engine.api.pipeline.executor.TracingOptions;
import io.gravitee.singularitee.engine.api.registry.ModelRegistry;
import io.gravitee.singularitee.engine.api.registry.PipelineRegistry;
import io.gravitee.singularitee.engine.api.tools.ServerToolNames;
import io.gravitee.singularitee.engine.api.tools.TodoTools;
import io.gravitee.singularitee.engine.pipeline.ConversationStore;
import io.gravitee.singularitee.engine.pipeline.PipelineExecutor;
import io.gravitee.singularitee.engine.pipeline.executor.StepDispatcher;
import io.gravitee.singularitee.engine.pipeline.executor.StepExecutorFactory;
import io.gravitee.singularitee.engine.template.DelegatingChatTemplateRenderer;
import io.gravitee.singularitee.engine.template.JinjaTemplateRenderer;
import io.gravitee.singularitee.grpc.resolver.HuggingFaceModelDownloader;
import io.gravitee.singularitee.http.translation.wire.HttpEventNames;
import io.gravitee.singularitee.inference.math.api.GioMaths;
import io.gravitee.singularitee.inference.math.vanilla.NativeMath;
import io.gravitee.singularitee.plugin.api.EnginePlugin;
import io.gravitee.singularitee.plugin.api.EnginePlugins;
import io.gravitee.singularitee.plugin.api.EngineServices;
import io.gravitee.singularitee.plugin.api.StepExecutorServices;
import io.gravitee.singularitee.plugin.api.StepPlugins;
import io.gravitee.singularitee.service.GraviteeDecisionServiceImpl;
import io.gravitee.singularitee.service.GraviteeInferenceServiceImpl;
import io.gravitee.singularitee.service.GraviteeModelServiceImpl;
import io.gravitee.singularitee.service.GraviteePipelineServiceImpl;
import io.gravitee.singularitee.service.GraviteeVectorServiceImpl;
import io.gravitee.singularitee.standalone.node.SingulariteeNode;
import io.gravitee.singularitee.standalone.vertx.GrpcServerComponent;
import io.gravitee.singularitee.standalone.vertx.HttpApiServerComponent;
import io.gravitee.singularitee.standalone.vertx.WorkspaceLoaderComponent;
import io.vertx.rxjava3.core.Vertx;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.Bean;
import org.springframework.core.env.Environment;

/**
 * Main Spring configuration for Singularitee: registries, model resolvers, engine factories,
 * gRPC service implementations, pipeline execution and the lifecycle components.
 *
 * <p>Beans that touch I/O take the managed Vert.x RxJava3 instance from gravitee-node's
 * {@code VertxConfiguration}.
 *
 * @author Rémi SULTAN (remi.sultan at graviteesource.com)
 * @author GraviteeSource Team
 */
@org.springframework.context.annotation.Configuration
public class SingulariteeConfiguration {

  private static final Logger LOGGER = LoggerFactory.getLogger(SingulariteeConfiguration.class);

  /** Single-node cluster manager; Singularitee does not cluster. */
  @Bean
  public ClusterManager clusterManager(Vertx vertx) {
    return new StandaloneClusterManager(vertx.getDelegate());
  }

  /**
   * Pluggable cache backing cross-request state (todo sessions, conversations). In-memory
   * by default; swapping this one bean for a hazelcast/redis cache plugin gives a distributed
   * backend with no engine code change.
   */
  @Bean
  public CacheManager cacheManager() {
    return new StandaloneCacheManager();
  }

  /**
   * Cross-request todo-plan persistence keyed by the request's cache_key
   * (OpenAI prompt_cache_key / user). Idle TTL is the session timeout;
   * {@code ai.todos.session-ttl: 0} disables persistence.
   */
  @Bean
  public TodoSessionStore todoSessionStore(Configuration configuration, CacheManager cacheManager) {
    long ttlSeconds = getLongProperty(configuration, "ai.todos.session-ttl", 1800L);
    long maxEntries = getLongProperty(configuration, "ai.todos.session-max-entries", 10000L);
    return new TodoSessionStore(cacheManager, ttlSeconds, maxEntries);
  }

  /** The gravitee-node {@link Node} for this process. */
  @Bean
  public Node node() {
    return new SingulariteeNode();
  }

  // --- Observability (OpenTelemetry tracing + Micrometer metrics) ---

  /**
   * The server-side OpenTelemetry tracer, built from the gravitee-node OTel factories
   * (already in the context via {@code OpenTelemetrySpringConfiguration}). Returns a no-op
   * tracer when {@code services.opentelemetry.enabled} is false, so it is always safe to
   * inject. Its lifecycle (start/stop) is owned by {@link GrpcServerComponent}.
   */
  @Bean
  public Tracer singulariteeTracer(
    TracerFactory tracerFactory,
    List<InstrumenterTracerFactory> instrumenterTracerFactories,
    Node node,
    Configuration configuration
  ) {
    // The span/attribute name prefix is a deployment-wide constant; set it once here, before any
    // request builds a span. Blank restores the default ("singularitee"). Metrics are unaffected.
    SpanNames.configure(configuration.getProperty("services.opentelemetry.name-prefix", ""));
    // OpenInference semantic attributes (on by default for tool interop) and content verbosity.
    TracingOptions.configure(
      Boolean.parseBoolean(
        configuration.getProperty("services.opentelemetry.openinference", "true")
      ),
      Boolean.parseBoolean(configuration.getProperty("services.opentelemetry.verbose", "false"))
    );
    String instanceId = node.id() != null ? node.id() : SingulariteeNode.APPLICATION_NAME;
    return tracerFactory.createTracer(
      instanceId,
      SingulariteeNode.APPLICATION_NAME,
      "gravitee",
      "",
      instrumenterTracerFactories
    );
  }

  /**
   * Micrometer-backed inference metrics, bound to the live registry that feeds the
   * Prometheus endpoint ({@code io.gravitee.node.monitoring.metrics.Metrics}). The
   * {@link Vertx} parameter forces creation after Vert.x, and therefore after the metrics
   * registry is bound. Records to a no-op registry when {@code services.metrics} is disabled.
   */
  @Bean
  public InferenceMetrics inferenceMetrics(Vertx vertx, Configuration configuration) {
    return new InferenceMetrics(
      io.gravitee.node.monitoring.metrics.Metrics.getDefaultRegistry(),
      configuration.getProperty("services.metrics.name-prefix", "")
    );
  }

  // --- Core registries ---

  /** Registry of loaded models, keyed by logical id. */
  @Bean
  public ModelRegistry modelRegistry() {
    return new ModelRegistry();
  }

  /** Registry of pipeline definitions, validated against {@link ModelRegistry}. */
  @Bean
  public PipelineRegistry pipelineRegistry(ModelRegistry modelRegistry) {
    return new PipelineRegistry(modelRegistry);
  }

  // --- Math / Vector ---

  /**
   * Vector maths used by embedding, reranking and routing. The native implementation is
   * the deliberate choice; the SIMD module is built and tested but not wired here.
   */
  @Bean
  public GioMaths gioMaths() {
    return NativeMath.INSTANCE;
  }

  // --- Model download (HuggingFace) ---

  /**
   * One downloader shared by every engine: one HTTP connection pool instead of one each,
   * closed by Spring on shutdown (inferred {@code close()} destroy method).
   */
  @Bean
  public HuggingFaceModelDownloader huggingFaceModelDownloader(
    Vertx vertx,
    Configuration configuration
  ) {
    return new HuggingFaceModelDownloader(
      vertx,
      getHfToken(configuration),
      getDownloadOptions(configuration)
    );
  }

  private static Path getModelsDir(Configuration configuration) {
    String modelsPath = configuration.getProperty("ai.models.path", "");
    if (!modelsPath.isBlank()) {
      return Path.of(modelsPath);
    }
    String graviteeHome = System.getProperty("gravitee.home", "");
    if (!graviteeHome.isBlank()) {
      return Path.of(graviteeHome, "models");
    }
    return Path.of(System.getProperty("user.home"), ".cache", "gravitee-singularitee", "models");
  }

  /**
   * Chunked-download tuning (parallel HTTP Range requests). Peak buffered memory is
   * {@code parallelism * chunkSize}.
   */
  private static HuggingFaceModelDownloader.Options getDownloadOptions(
    Configuration configuration
  ) {
    HuggingFaceModelDownloader.Options defaults = HuggingFaceModelDownloader.Options.defaults();
    long chunkSize = getLongProperty(
      configuration,
      "ai.huggingface.download.chunkSize",
      defaults.chunkSizeBytes()
    );
    int parallelism = (int) getLongProperty(
      configuration,
      "ai.huggingface.download.parallelism",
      defaults.parallelism()
    );
    long threshold = getLongProperty(
      configuration,
      "ai.huggingface.download.chunkedThreshold",
      2 * chunkSize
    );
    int connectTimeoutMs = (int) getLongProperty(
      configuration,
      "ai.huggingface.download.connectTimeout",
      defaults.connectTimeoutMs()
    );
    int idleTimeoutSeconds = (int) getLongProperty(
      configuration,
      "ai.huggingface.download.idleTimeout",
      defaults.idleTimeoutSeconds()
    );
    long progressIntervalMs = getLongProperty(
      configuration,
      "ai.huggingface.download.progressInterval",
      defaults.progressIntervalMs()
    );
    return new HuggingFaceModelDownloader.Options(
      chunkSize,
      parallelism,
      threshold,
      connectTimeoutMs,
      idleTimeoutSeconds,
      progressIntervalMs
    );
  }

  private static long getLongProperty(Configuration configuration, String key, long defaultValue) {
    String value = configuration.getProperty(key, "");
    if (value.isBlank()) {
      return defaultValue;
    }
    try {
      return Long.parseLong(value.trim());
    } catch (NumberFormatException e) {
      LOGGER.warn("Invalid numeric value '{}' for {}; using default {}", value, key, defaultValue);
      return defaultValue;
    }
  }

  private static String getHfToken(Configuration configuration) {
    String hfToken = configuration.getProperty("ai.huggingface.token", "");
    if (hfToken.isBlank()) {
      hfToken = System.getenv("HF_TOKEN");
    }
    return hfToken;
  }

  private static int getStreamBufferCapacity(Configuration configuration) {
    String value = configuration.getProperty("ai.streaming.buffer-capacity", "");
    if (value.isBlank()) {
      return StreamingConfig.DEFAULT_STREAM_BUFFER_CAPACITY;
    }
    try {
      return Integer.parseInt(value.trim());
    } catch (NumberFormatException e) {
      return StreamingConfig.DEFAULT_STREAM_BUFFER_CAPACITY;
    }
  }

  // --- Engines ---

  /**
   * An engine this distribution may carry.
   *
   * @param name        the engine's name, for the logs
   * @param pluginClass its {@link EnginePlugin}, instantiated by name so that a flavour may
   *                    leave the engine's module out
   * @param probeClass  a class of its third-party library, which a per-engine flavour leaves
   *                    out: the engine is registered only where it resolves
   */
  record BuiltInEngine(String name, String pluginClass, String probeClass) {}

  /** The engines shipped in {@code lib/}, in registration order. */
  static final List<BuiltInEngine> BUILT_IN_ENGINES = List.of(
    new BuiltInEngine(
      "llama.cpp",
      "io.gravitee.singularitee.plugin.engine.llamacpp.LlamaCppEnginePlugin",
      "io.gravitee.llama.cpp.LlamaModel"
    ),
    new BuiltInEngine(
      "onnx",
      "io.gravitee.singularitee.plugin.engine.onnx.OnnxEnginePlugin",
      "ai.onnxruntime.OrtEnvironment"
    ),
    new BuiltInEngine(
      "gliner",
      "io.gravitee.singularitee.plugin.engine.gliner.GlinerEnginePlugin",
      "io.gravitee.lab.gliner4j.runtime.BaseRuntime"
    ),
    new BuiltInEngine(
      "vllm",
      "io.gravitee.singularitee.plugin.engine.vllm.VllmEnginePlugin",
      "io.gravitee.vllm.engine.VllmEngine"
    )
  );

  /** What the core hands every engine: its services for downloading and building models. */
  @Bean
  public EngineServices engineServices(
    Vertx vertx,
    HuggingFaceModelDownloader downloader,
    GioMaths gioMaths,
    Configuration configuration,
    TemplateRenderer templateRenderer
  ) {
    return new EngineServices(
      vertx,
      downloader,
      getModelsDir(configuration),
      getHfToken(configuration),
      new DelegatingChatTemplateRenderer(templateRenderer),
      gioMaths,
      configuration
    );
  }

  /**
   * The engines of this distribution and the model types they serve, limited to the engines
   * whose library is on the classpath. Also applies the server-wide streaming buffer capacity
   * before any engine exists.
   */
  @Bean(destroyMethod = "shutdown")
  public EnginePlugins enginePlugins(EngineServices engineServices, Configuration configuration) {
    // Server-wide streaming policy (gravitee.yml: ai.streaming.buffer-capacity): the
    // per-sequence token buffer depth a slow client may fall behind before its stream
    // is cancelled. Set once here, before any engine is created or any request streams.
    StreamingConfig.setStreamBufferCapacity(getStreamBufferCapacity(configuration));

    // The distribution ships in per-engine flavours (see the onnx / llama / vllm assembly
    // profiles): the ONNX image carries no llamaj.cpp and no vLLM4j, and so on. A flavour
    // simply advertises the engines it has, and a model of another engine fails its own
    // load with "Unsupported model type" rather than the server failing at startup.
    List<EnginePlugin> plugins = new ArrayList<>();
    for (BuiltInEngine engine : BUILT_IN_ENGINES) {
      instantiate(engine).ifPresent(plugins::add);
    }
    EnginePlugins engines = EnginePlugins.assemble(plugins);
    engines.initialize(engineServices);
    LOGGER.info(
      "Model types available in this distribution: {}",
      engines.types().stream().sorted().toList()
    );
    return engines;
  }

  /**
   * The plugin of {@code engine}, empty when this distribution does not carry it.
   *
   * <p>The probe is a class of the third-party engine library rather than our own plugin,
   * because it is the library JAR that a per-engine distribution leaves out.
   */
  static Optional<EnginePlugin> instantiate(BuiltInEngine engine) {
    if (!isPresent(engine.probeClass())) {
      LOGGER.debug(
        "{} engine not registered: {} is not on the classpath",
        engine.name(),
        engine.probeClass()
      );
      return Optional.empty();
    }
    try {
      Class<?> pluginClass = Class.forName(
        engine.pluginClass(),
        true,
        SingulariteeConfiguration.class.getClassLoader()
      );
      return Optional.of((EnginePlugin) pluginClass.getDeclaredConstructor().newInstance());
    } catch (ReflectiveOperationException | RuntimeException | LinkageError e) {
      // The library is present but the engine is unusable (its module is left out, or a
      // class it links eagerly is missing). Degrade to "this engine is unavailable" rather
      // than taking the whole server down with it.
      LOGGER.warn("{} engine not registered: {}", engine.name(), e.toString());
      return Optional.empty();
    }
  }

  /** Whether {@code className} resolves without initialising it; never throws. */
  static boolean isPresent(String className) {
    try {
      Class.forName(className, false, SingulariteeConfiguration.class.getClassLoader());
      return true;
    } catch (ClassNotFoundException | LinkageError e) {
      return false;
    }
  }

  // --- gRPC service implementations ---

  /** Model management service: load, register and list models. */
  @Bean
  public GraviteeModelServiceImpl modelService(
    ModelRegistry modelRegistry,
    EnginePlugins enginePlugins
  ) {
    return new GraviteeModelServiceImpl(modelRegistry, enginePlugins);
  }

  /** Pipeline management service over {@link PipelineRegistry}. */
  @Bean
  public GraviteePipelineServiceImpl pipelineService(PipelineRegistry pipelineRegistry) {
    return new GraviteePipelineServiceImpl(pipelineRegistry);
  }

  /** Embedding, reranking and similarity service. */
  @Bean
  public GraviteeVectorServiceImpl vectorService(
    Vertx vertx,
    ModelRegistry modelRegistry,
    GioMaths gioMaths,
    Tracer singulariteeTracer,
    InferenceMetrics inferenceMetrics
  ) {
    return new GraviteeVectorServiceImpl(
      vertx.getDelegate(),
      modelRegistry,
      gioMaths,
      singulariteeTracer,
      inferenceMetrics
    );
  }

  /** Decision service: typed questions answered by decision models and decision pipelines. */
  @Bean
  public GraviteeDecisionServiceImpl decisionService(
    Vertx vertx,
    ModelRegistry modelRegistry,
    PipelineRegistry pipelineRegistry,
    PipelineExecutor pipelineExecutor,
    Tracer singulariteeTracer,
    InferenceMetrics inferenceMetrics
  ) {
    return new GraviteeDecisionServiceImpl(
      vertx.getDelegate(),
      modelRegistry,
      pipelineRegistry,
      pipelineExecutor,
      singulariteeTracer,
      inferenceMetrics
    );
  }

  // --- Pipeline execution ---

  /** Shared Jinja template renderer for prompts and step templates. */
  @Bean
  public TemplateRenderer templateRenderer() {
    return new JinjaTemplateRenderer();
  }

  /** Creates the per-type step executors; remote sub-pipeline callbacks are wired at workspace load. */
  @Bean
  public StepExecutorFactory stepExecutorFactory(
    ModelRegistry modelRegistry,
    PipelineRegistry pipelineRegistry,
    GraviteeModelServiceImpl modelService,
    TemplateRenderer templateRenderer,
    io.gravitee.singularitee.engine.api.pipeline.TodoSessionStore todoSessionStore
  ) {
    return new StepExecutorFactory(
      modelRegistry,
      pipelineRegistry,
      modelService,
      templateRenderer,
      null,
      todoSessionStore
    );
  }

  /**
   * Assembles the step plugins the node's {@code PluginRegistry} discovered (gravitee
   * plugins of type {@code step} and {@code step-decorator} under {@code plugins.path}):
   * loads each plugin class through the registry's parent-first class loader, applies the
   * platform license to the manifest {@code feature} and the {@code step.<id>.enabled}
   * toggle, registers the licensed executors and decorators on the factory, and remembers
   * the unlicensed step types so a workspace declaring them fails at load with the feature
   * named. The registry, class loader factory and license manager are node beans, already
   * bootstrapped in the boot context.
   */
  @Bean
  public StepPlugins stepPlugins(
    PluginRegistry pluginRegistry,
    PluginClassLoaderFactory<Plugin> pluginClassLoaderFactory,
    LicenseManager licenseManager,
    Environment environment,
    StepExecutorFactory stepExecutorFactory,
    ModelRegistry modelRegistry,
    PipelineRegistry pipelineRegistry,
    TodoSessionStore todoSessionStore,
    CacheManager cacheManager,
    Configuration configuration
  ) {
    var services = new StepExecutorServices(
      stepExecutorFactory.executionContext(),
      stepExecutorFactory.templateRenderer(),
      new DelegatingChatTemplateRenderer(stepExecutorFactory.templateRenderer()),
      modelRegistry,
      pipelineRegistry,
      todoSessionStore,
      cacheManager,
      stepExecutorFactory.subPipelineCallbacks(),
      configuration
    );
    var plugins = new ArrayList<Plugin>(pluginRegistry.plugins(StepPlugins.STEP_TYPE));
    plugins.addAll(pluginRegistry.plugins(StepPlugins.DECORATOR_TYPE));
    License license = licenseManager.getPlatformLicense();
    LOGGER.info(
      "Platform license: tier={}, features={}; {} step plugin(s) discovered",
      license.getTier(),
      license.getFeatures(),
      plugins.size()
    );
    var assembled = StepPlugins.assemble(
      plugins,
      pluginClassLoaderFactory,
      SingulariteeConfiguration.class.getClassLoader(),
      license::isFeatureEnabled,
      plugin ->
        environment.getProperty(
          plugin.type() + "." + plugin.id() + ".enabled",
          Boolean.class,
          true
        ),
      services
    );
    stepExecutorFactory.addExecutors(assembled.executors());
    stepExecutorFactory.addDecorators(assembled.decorators());
    pipelineRegistry.setStepAvailability(type ->
      Optional.ofNullable(assembled.unlicensed().get(type))
    );
    return assembled;
  }

  /** Dispatches a step to its executor by step type, once every plugin is registered. */
  @Bean
  public StepDispatcher stepDispatcher(
    StepExecutorFactory stepExecutorFactory,
    StepPlugins stepPlugins
  ) {
    return stepExecutorFactory.createDispatcher();
  }

  /**
   * Stored conversations for the OpenAI Responses continuation model
   * (previous_response_id / store). {@code ai.conversations.ttl: 0} disables.
   */
  @Bean
  public ConversationStore conversationStore(
    Configuration configuration,
    CacheManager cacheManager
  ) {
    long ttlSeconds = getLongProperty(configuration, "ai.conversations.ttl", 3600L);
    long maxEntries = getLongProperty(configuration, "ai.conversations.max-entries", 10000L);
    return new ConversationStore(cacheManager, ttlSeconds, maxEntries);
  }

  /** Runs pipeline DAGs, with tracing, metrics and cross-request stores attached. */
  @Bean
  public PipelineExecutor pipelineExecutor(
    PipelineRegistry pipelineRegistry,
    StepDispatcher stepDispatcher,
    Tracer singulariteeTracer,
    InferenceMetrics inferenceMetrics,
    TodoSessionStore todoSessionStore,
    ConversationStore conversationStore,
    ServerToolNames serverToolNames
  ) {
    return new PipelineExecutor(
      pipelineRegistry,
      stepDispatcher,
      singulariteeTracer,
      inferenceMetrics,
      todoSessionStore,
      conversationStore,
      serverToolNames
    );
  }

  /** Text-generation service over raw models and pipelines. */
  @Bean
  public GraviteeInferenceServiceImpl inferenceService(
    Vertx vertx,
    ModelRegistry modelRegistry,
    PipelineExecutor pipelineExecutor,
    Tracer singulariteeTracer,
    InferenceMetrics inferenceMetrics,
    Configuration configuration
  ) {
    return new GraviteeInferenceServiceImpl(
      vertx.getDelegate(),
      modelRegistry,
      pipelineExecutor,
      singulariteeTracer,
      inferenceMetrics,
      configuration.getProperty("ai.inference.request-lora.enabled", Boolean.class, false)
    );
  }

  // --- Lifecycle components ---

  /** Readiness flag shared by both servers and the workspace loader. */
  @Bean
  public io.gravitee.singularitee.standalone.vertx.ReadinessState readinessState() {
    return new io.gravitee.singularitee.standalone.vertx.ReadinessState();
  }

  /** Loads the workspace at boot; see {@link WorkspaceLoaderComponent}. */
  @Bean
  public WorkspaceLoaderComponent workspaceLoaderComponent(
    Configuration configuration,
    GraviteeModelServiceImpl modelService,
    StepExecutorFactory stepExecutorFactory,
    PipelineExecutor pipelineExecutor,
    PipelineRegistry pipelineRegistry,
    io.gravitee.singularitee.standalone.vertx.ReadinessState readinessState,
    StepPlugins stepPlugins,
    EnginePlugins enginePlugins
  ) {
    return new WorkspaceLoaderComponent(
      configuration,
      modelService,
      stepExecutorFactory,
      pipelineExecutor,
      pipelineRegistry,
      readinessState,
      stepPlugins,
      enginePlugins
    );
  }

  /**
   * The deployment's server-tool display names ({@code ai.tools.set-todos.name}, {@code
   * ai.tools.complete-todo.name}, {@code ai.tools.ask-user.name}), carried on every
   * pipeline context by the executor. Renaming is presentation only; proto enums, finish
   * reasons and stored state never change with it.
   */
  @Bean
  public ServerToolNames serverToolNames(Environment environment) {
    var overrides = new HashMap<String, String>();
    putToolName(environment, "ai.tools.set-todos.name", TodoTools.SET_TODOS, overrides);
    putToolName(environment, "ai.tools.complete-todo.name", TodoTools.COMPLETE_TODO, overrides);
    putToolName(environment, "ai.tools.ask-user.name", TodoTools.ASK_USER, overrides);
    var names = ServerToolNames.of(overrides);
    if (!overrides.isEmpty()) {
      LOGGER.info("Server tool display names: {}", names.displayByCanonical());
    }
    return names;
  }

  /**
   * Applies the Responses-API progress event type string ({@code
   * http.events.progress-type}) at boot, before the HTTP server starts.
   */
  @Bean
  public PresentationNames presentationNames(Environment environment) {
    HttpEventNames.configureProgressType(environment.getProperty("http.events.progress-type"));
    return new PresentationNames(HttpEventNames.progressType());
  }

  private static void putToolName(
    Environment environment,
    String key,
    String canonical,
    Map<String, String> overrides
  ) {
    String value = environment.getProperty(key);
    if (value != null && !value.isBlank()) {
      overrides.put(canonical, value);
    }
  }

  /** The applied HTTP presentation renames, exposed as a bean for logging and tests. */
  public record PresentationNames(String progressType) {}

  /** The gRPC API server; see {@link GrpcServerComponent}. */
  @Bean
  public GrpcServerComponent grpcServerComponent(
    Environment environment,
    Vertx vertx,
    io.gravitee.node.vertx.server.VertxServerFactory serverFactory,
    GraviteeModelServiceImpl modelService,
    GraviteePipelineServiceImpl pipelineService,
    GraviteeInferenceServiceImpl inferenceService,
    GraviteeVectorServiceImpl vectorService,
    GraviteeDecisionServiceImpl decisionService,
    Tracer singulariteeTracer,
    io.gravitee.singularitee.standalone.vertx.ReadinessState readinessState
  ) {
    return new GrpcServerComponent(
      environment,
      vertx,
      serverFactory,
      modelService,
      pipelineService,
      inferenceService,
      vectorService,
      decisionService,
      singulariteeTracer,
      readinessState
    );
  }

  /** The opt-in OpenAI-compatible HTTP API server; see {@link HttpApiServerComponent}. */
  @Bean
  public HttpApiServerComponent httpApiServerComponent(
    Environment environment,
    Vertx vertx,
    io.gravitee.node.vertx.server.VertxServerFactory serverFactory,
    GraviteeInferenceServiceImpl inferenceService,
    GraviteeVectorServiceImpl vectorService,
    GraviteeDecisionServiceImpl decisionService,
    GraviteeModelServiceImpl modelService,
    GraviteePipelineServiceImpl pipelineService,
    ModelRegistry modelRegistry,
    PipelineRegistry pipelineRegistry,
    Tracer singulariteeTracer,
    io.gravitee.singularitee.standalone.vertx.ReadinessState readinessState
  ) {
    return new HttpApiServerComponent(
      environment,
      vertx,
      serverFactory,
      inferenceService,
      vectorService,
      decisionService,
      modelService,
      pipelineService,
      modelRegistry,
      pipelineRegistry,
      singulariteeTracer,
      readinessState
    );
  }
}
