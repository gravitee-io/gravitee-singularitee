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
package io.gravitee.singularitee.service;

import io.gravitee.singularitee.adapter.decision.ProtoTypedEngine;
import io.gravitee.singularitee.engine.api.DecisionEngine;
import io.gravitee.singularitee.engine.api.ModelEngine;
import io.gravitee.singularitee.engine.api.ModelEngineToken;
import io.gravitee.singularitee.engine.api.TextGenEngine;
import io.gravitee.singularitee.engine.api.model.ModelLoadRequest;
import io.gravitee.singularitee.engine.api.registry.ModelRegistry;
import io.gravitee.singularitee.inference.api.ClientFacingException;
import io.gravitee.singularitee.plugin.api.EnginePlugins;
import io.gravitee.singularitee.protocol.*;
import io.reactivex.rxjava3.schedulers.Schedulers;
import io.vertx.core.Completable;
import io.vertx.core.Future;
import java.util.List;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Consumer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Vert.x gRPC service implementation for model lifecycle management (read-only: Get / List).
 *
 * <p>Implements the generated {@code GraviteeModelServiceApi} and delegates all
 * engine creation to the engines the process carries ({@link EnginePlugins}). The registry
 * manages the running engines; this service translates gRPC requests into
 * registry operations.
 *
 * <p>Models are loaded at startup via {@link #loadAndRegisterModel(ModelLoadRequest)}
 * (called by {@code WorkspaceLoaderComponent}); there is no public gRPC endpoint
 * to publish models at runtime.
 *
 * @author Rémi SULTAN (remi.sultan at graviteesource.com)
 * @author GraviteeSource Team
 */
public class GraviteeModelServiceImpl
  extends GraviteeModelServiceGrpcService
  implements io.gravitee.singularitee.engine.api.pipeline.executor.StreamRegistry {

  private static final Logger LOGGER = LoggerFactory.getLogger(GraviteeModelServiceImpl.class);

  private final ModelRegistry registry;
  private final EnginePlugins engines;

  /**
   * Per-model map of active stream contexts, keyed by sequence ID.
   * Bridges the engine's callback-based token emission to gRPC streaming responses.
   */
  private final ConcurrentHashMap<
    String,
    ConcurrentHashMap<Integer, StreamContext>
  > streamsByModel = new ConcurrentHashMap<>();

  /** Live stream contexts of {@code modelId}, keyed by sequence id; null if the model is unknown. */
  public ConcurrentHashMap<Integer, StreamContext> streamsForModel(String modelId) {
    return streamsByModel.get(modelId);
  }

  /** Wires the service to the registry and the engines that load its models. */
  public GraviteeModelServiceImpl(ModelRegistry registry, EnginePlugins engines) {
    this.registry = registry;
    this.engines = engines;
  }

  /** Returns the underlying {@link ModelRegistry}. */
  public ModelRegistry modelRegistry() {
    return registry;
  }

  // ---------------------------------------------------------------------------
  // Workspace startup: load and register a local model
  // ---------------------------------------------------------------------------

  /**
   * Loads and registers a model engine from a {@link ModelLoadRequest}.
   * Called at startup by {@code WorkspaceLoaderComponent}; not a gRPC endpoint.
   *
   * @param request the model load request built by the workspace loader
   * @return a {@link Future} emitting the resolved model ID
   */
  public Future<String> loadAndRegisterModel(ModelLoadRequest<?> request) {
    String requestedId = request.modelId();
    LOGGER.info(
      "Loading model: name={}, type={}, requestedId={}",
      request.modelName(),
      request.type(),
      requestedId.isBlank() ? "(auto)" : requestedId
    );

    return engines
      .load(request)
      .observeOn(Schedulers.io())
      .map(engine -> {
        var activeStreams = new ConcurrentHashMap<Integer, StreamContext>();
        Consumer<ModelEngineToken> tokenConsumer = token -> dispatchToken(token, activeStreams);

        String resolvedId = registry.register(
          requestedId,
          request.modelName(),
          engine,
          tokenConsumer,
          request.task(),
          request.visible(),
          request.modalities()
        );
        streamsByModel.put(resolvedId, activeStreams);
        return resolvedId;
      })
      .doOnError(e ->
        LOGGER.error("Failed to load model '{}': {}", request.modelName(), e.getMessage(), e)
      )
      .to(single -> {
        var promise = io.vertx.core.Promise.<String>promise();
        single.subscribe(promise::complete, promise::fail);
        return promise.future();
      });
  }

  // ---------------------------------------------------------------------------
  // Register pre-built engine (for remote models loaded from workspace)
  // ---------------------------------------------------------------------------

  /**
   * Registers a pre-built {@link ModelEngine} along with the publication metadata
   * its workspace entry declared: the task override, catalogue visibility and
   * declared input modalities. Remote proxies and pure-Java engines have nothing
   * to interrogate, so the declaration is the only way a workspace can say that
   * the model behind a proxy reads images.
   */
  public String registerPrebuiltModel(
    String modelId,
    String modelName,
    ModelEngine engine,
    String task,
    boolean visible,
    List<String> modalities
  ) {
    var activeStreams = new ConcurrentHashMap<Integer, StreamContext>();
    Consumer<ModelEngineToken> tokenConsumer = token -> dispatchToken(token, activeStreams);

    String resolvedId = registry.register(
      modelId,
      modelName,
      engine,
      tokenConsumer,
      task,
      visible,
      modalities
    );
    streamsByModel.put(resolvedId, activeStreams);

    LOGGER.info(
      "Registered pre-built model: id={}, name={}, engine={}",
      resolvedId,
      modelName,
      engine.getClass().getSimpleName()
    );
    return resolvedId;
  }

  // ---------------------------------------------------------------------------
  // GetModel
  // ---------------------------------------------------------------------------

  /**
   * {@code GetModel}: metadata of one loaded model (type, task, visibility, modalities and,
   * for text-generation engines, the chat template and special tokens). Fails when the id
   * is unknown.
   */
  @Override
  public Future<GetModelResponse> getModel(GetModelRequest request) {
    var entryOpt = registry.get(request.getModelId());
    if (entryOpt.isEmpty()) {
      return Future.failedFuture(ClientFacingException.modelNotFound(request.getModelId()));
    }
    var entry = entryOpt.get();
    var builder = GetModelResponse.newBuilder()
      .setModelId(request.getModelId())
      .setModelName(entry.modelName())
      .setModelType(resolveModelTypeFromEngine(entry.engine()))
      .setStatus(ModelStatus.MODEL_STATUS_ACTIVE)
      .setTask(entry.task())
      .setHidden(!entry.visible())
      .addAllInputModalities(entry.inputModalities());
    addDecisionInfo(builder, entry.engine());

    if (entry.engine() instanceof TextGenEngine tge) {
      if (tge.chatTemplateString() != null) builder.setChatTemplate(tge.chatTemplateString());
      if (tge.bosToken() != null) builder.setBosToken(tge.bosToken());
      if (tge.eosToken() != null) builder.setEosToken(tge.eosToken());
    }

    return Future.succeededFuture(builder.build());
  }

  // ---------------------------------------------------------------------------
  // ListModels
  // ---------------------------------------------------------------------------

  /** {@code ListModels}: every loaded model with its metadata. */
  @Override
  public Future<ListModelsResponse> listModels(ListModelsRequest request) {
    var builder = ListModelsResponse.newBuilder();
    for (var kv : registry.entries()) {
      if (!kv.getValue().visible()) continue;
      var model = GetModelResponse.newBuilder()
        .setModelId(kv.getKey())
        .setModelName(kv.getValue().modelName())
        .setModelType(resolveModelTypeFromEngine(kv.getValue().engine()))
        .setStatus(ModelStatus.MODEL_STATUS_ACTIVE)
        .setTask(kv.getValue().task())
        .addAllInputModalities(kv.getValue().inputModalities());
      addDecisionInfo(model, kv.getValue().engine());
      builder.addModels(model.build());
    }
    return Future.succeededFuture(builder.build());
  }

  // ---------------------------------------------------------------------------
  // Token dispatch (shared with GraviteeInferenceServiceImpl)
  // ---------------------------------------------------------------------------

  void dispatchToken(
    ModelEngineToken token,
    ConcurrentHashMap<Integer, StreamContext> activeStreams
  ) {
    var ctx = activeStreams.get(token.seqId());
    if (ctx == null) return;

    try {
      var stream = ctx.stream();

      // Emit CREATED event on the first token for this sequence.
      if (ctx.createdEmitted().compareAndSet(false, true)) {
        var created = InferResponse.newBuilder()
          .setEventType(ResponseEventType.RESPONSE_EVENT_TYPE_CREATED)
          .setResponseCreated(
            ResponseCreated.newBuilder()
              .setResponseId(ctx.requestId() != null ? ctx.requestId() : "")
              .setModel(ctx.modelId() != null ? ctx.modelId() : "")
              .build()
          )
          .build();
        stream.write(created);
      }

      if (token.isFinal()) {
        // Emit COMPLETED event with usage + performance + finish_reason.
        var completed = InferResponse.newBuilder()
          .setEventType(ResponseEventType.RESPONSE_EVENT_TYPE_COMPLETED)
          .setResponseCompleted(
            ResponseCompleted.newBuilder()
              .setUsage(
                TokenUsage.newBuilder()
                  .setPromptTokens(token.promptTokens())
                  .setCompletionTokens(token.completionTokens())
                  .setReasoningTokens(token.reasoningTokens())
                  .setToolTokens(token.toolTokens())
                  .build()
              )
              .setFinishReason(toProtoFinishReason(token.finishReason()))
              .setPerformance(
                token.performance() != null
                  ? toProtoPerformance(token.performance())
                  : InferencePerformance.getDefaultInstance()
              )
              .build()
          )
          .build();
        stream.end(completed);
        activeStreams.remove(token.seqId());
      } else if (token.token() != null && !token.token().isEmpty()) {
        // Emit OUTPUT_TEXT_DELTA event for each token.
        var delta = InferResponse.newBuilder()
          .setEventType(ResponseEventType.RESPONSE_EVENT_TYPE_OUTPUT_TEXT_DELTA)
          .setResponseOutputTextDelta(
            ResponseOutputTextDelta.newBuilder().setDelta(token.token()).build()
          )
          .build();
        stream.write(delta);
      }
    } catch (Exception e) {
      LOGGER.error("Error dispatching token for seq {}: {}", token.seqId(), e.getMessage());
      activeStreams.remove(token.seqId());
    }
  }

  // ---------------------------------------------------------------------------
  // Private helpers
  // ---------------------------------------------------------------------------

  /** Decision models advertise the "decisions" output modality and what they accept. */
  private static void addDecisionInfo(GetModelResponse.Builder builder, ModelEngine engine) {
    if (engine instanceof DecisionEngine decision) {
      builder
        .addOutputModalities(DecisionEngine.OUTPUT_MODALITY)
        .setDecision(DecisionProtoMapper.info(decision.capabilities()));
    }
  }

  private ModelType resolveModelTypeFromEngine(ModelEngine engine) {
    return switch (engine.type()) {
      case TEXT_GEN -> ModelType.MODEL_TYPE_LLAMA_CPP;
      case CLASSIFIER -> ModelType.MODEL_TYPE_ONNX_CLASSIFIER;
      case EMBEDDING -> ModelType.MODEL_TYPE_ONNX_EMBEDDING;
      case RERANKER -> ModelType.MODEL_TYPE_ONNX_RERANKER;
      case DECISION -> engine instanceof ProtoTypedEngine typed
        ? typed.protoModelType()
        : ModelType.MODEL_TYPE_LLAMA_CPP_DECISION;
    };
  }

  private static FinishReason toProtoFinishReason(String reason) {
    if (reason == null) return FinishReason.FINISH_REASON_UNSPECIFIED;
    return switch (reason) {
      case "stop" -> FinishReason.FINISH_REASON_STOP;
      case "length", "length_prompt", "length_runaway" -> FinishReason.FINISH_REASON_LENGTH;
      case "tool_calls" -> FinishReason.FINISH_REASON_TOOL_CALLS;
      case "cancelled" -> FinishReason.FINISH_REASON_CANCELLED;
      case "stalled" -> FinishReason.FINISH_REASON_STALLED;
      case "start_failed" -> FinishReason.FINISH_REASON_START_FAILED;
      default -> FinishReason.FINISH_REASON_UNSPECIFIED;
    };
  }

  private static InferencePerformance toProtoPerformance(
    io.gravitee.singularitee.engine.api.ModelEnginePerformance perf
  ) {
    return InferencePerformance.newBuilder()
      .setStartTimeMs(perf.startTimeMs())
      .setLoadTimeMs(perf.loadTimeMs())
      .setPromptEvalTimeMs(perf.promptEvalTimeMs())
      .setEvalTimeMs(perf.evalTimeMs())
      .setPromptTokensEvaluated(perf.promptTokensEvaluated())
      .setTokensGenerated(perf.tokensGenerated())
      .setTokensReused(perf.tokensReused())
      .setSamplingTimeMs(perf.samplingTimeMs())
      .setSampleCount(perf.sampleCount())
      .build();
  }

  // gRPC transport: a failure leaves as a status carrying its message (see GrpcErrors).

  @Override
  protected void getModel(GetModelRequest request, Completable<GetModelResponse> response) {
    getModel(request).onComplete(GrpcErrors.reportingStatus(response));
  }

  @Override
  protected void listModels(ListModelsRequest request, Completable<ListModelsResponse> response) {
    listModels(request).onComplete(GrpcErrors.reportingStatus(response));
  }
}
