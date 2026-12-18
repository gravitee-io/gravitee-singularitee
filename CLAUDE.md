# Gravitee Singularitee: working notes

Gravitee's inference server: hosts LLMs, classifiers, embedders and rerankers in a
**separate process** from the gateway, and runs multi-step **pipelines** over them.
Speaks gRPC (primary) and an optional OpenAI-compatible HTTP API over the same registries.

Everything below was verified by running it on macOS/Apple Silicon. Where something is
untested here (CUDA, vLLM on Linux) it says so.

---

## 1. Setup

Prereqs: **Java 25** (the build compiles with `maven.compiler.release` 25; `install.sh` checks the major version), Maven, and, for the demo tasks,
[go-task](https://taskfile.dev) (`brew install go-task`) and [uv](https://docs.astral.sh/uv/).

```bash
./install.sh            # prereq check, llama.cpp natives, build, run
```

`install.sh` downloads the llama.cpp native libraries into `~/.llama.cpp` (they are **not**
bundled in the jar, for size reasons) and then hands off to `run-server.sh`. Supported hosts are
the two llamaj.cpp ships bindings for: macOS/Apple Silicon and Linux/x86_64.

Manual build:

```bash
mvn clean install -DskipTests     # distribution lands in
# gravitee-singularitee-standalone/gravitee-singularitee-standalone-distribution/target/distribution/
```

> **The build enforces formatting and license headers.** A formatting deviation fails with
> `Incorrectly formatted file` *before* compiling; a missing/incorrect Apache-2.0 header fails
> the license check. Fix both with `mvn prettier:write license:format` (add `-pl <module>` to
> scope it). Expect this on your first new or edited file, including YAML and shell scripts,
> which carry the header too.

### Running

```bash
./run-server.sh --list                                      # every runnable workspace
./run-server.sh --workspace examples/llama/qwen3-0.6b.yaml  # the reference model
./run-server.sh --debug                                     # TRACE-log rendered prompts
./run-server.sh --port 8081 --workspace <file>
```

`--debug` is the tool for "why did the model do that": it logs the prompt *after* template
rendering, i.e. what the model actually received.

Model weights download from HuggingFace on first boot into
`~/.cache/gravitee-singularitee/models`, deliberately outside the build tree so `mvn clean`
doesn't wipe multi-GB files. Set `HF_TOKEN` for gated repos and to dodge anonymous rate limits.

`task` wraps the common paths (`task run:qwen`, `task run:guard`, `task chat`, `task classify`,
`task vision`, `task audio`). Server tasks run in the foreground; demo tasks need a server
already running in another shell.

### Engines: llama.cpp is the default

**llama.cpp is the default backend and the one to develop against**: cross-platform
(CPU/Metal/CUDA), no Python, and `install.sh` sets it up for you. ONNX and GLiNER need nothing
beyond the build either. Everything in `examples/` outside `examples/vllm/` runs on those three.

**vLLM is opt-in and Linux/CUDA-first.** It runs from a Python virtualenv that the JVM loads
CPython out of, so it is skipped by default (`vllm.setupVenv.skip=true`):

```bash
./scripts/setup-venv.sh -b metal        # or -b cuda | -b cpu; -d <dir>, -v 3.12; -r adds vllm-srun
./run-server.sh --workspace examples/vllm/gpt-oss-20b-mac.yaml   # venv auto-detected
```

`run-server.sh` finds `~/.venv-gravitee-ai/.venv` and passes `-Dvllm4j.venv` (the only thing
vLLM4j reads, so a venv merely on `PATH` is not enough) plus the `libpython`/`libjsig`
preloads. `--venv` or `$VLLM_VENV` point elsewhere. Maven can bootstrap it instead:
`mvn verify -Pvllm-integration,metal`, or `-Dvllm.venv.path=` to reuse one.

On Apple Silicon use `examples/vllm/*-mac.yaml`: the others are sized for datacenter cards (24 to 80 GB), and
Metal applies `gpu_memory_utilization` to *total* unified memory rather than what is free.

---

## 2. Layout

| Module | Role |
| --- | --- |
| `protocol` | `.proto` contract + generated Vert.x gRPC stubs. **Source of truth for the wire.** |
| `engine-api` | The plugin-facing contracts: step SPI, pipeline/step model, `PipelineContext`/`StepContext`, engine model interfaces, registries, template rendering. Its own coordinate `io.gravitee.singularitee.engine.api` and package namespace `io.gravitee.singularitee.engine.api.*` (no split package with `engine`). |
| `engine` | The runtime that wires and executes them: `StepExecutorFactory`, `StepDispatcher` + platform decorators, `PipelineExecutor`, `ConversationStore`. Depends on `engine-api`; no step executors. Coordinate `io.gravitee.singularitee.engine`, package namespace `io.gravitee.singularitee.engine.*` (the pipeline runtime lives under `engine.pipeline`). |
| `plugin-api` | Step plugin SPI (`StepExecutorPlugin`, `StepDecoratorPlugin`, `StepExecutorServices`) + assembly and license gate, and the engine SPI (`EnginePlugin`, `ModelTypeProvider`, `ModelEngineFactory`, `EngineServices`) + its assembly `EnginePlugins`. Depends on `engine-api`, so plugins never pull the engine runtime. |
| `plugins` | One module per core step: the 13 core OSS steps. Further steps can live in their own separate plugin repos, loaded the same way. Also one module per engine (`plugin-engine-llama-cpp`, `-onnx`, `-gliner`, `-vllm`): its model types, each with a codec, a factory, adapters and a weight resolver. Each engine ships as a `type=engine` plugin zip that carries its inference library. |
| `engine-adapter` | What the engines share: `BlockingEngineAdapter`, `MicroBatcher`, `AbstractTextGenEngine`, `AbstractRerankerEngine`, the decision engines, the model cache layout (`CachePaths`, `CacheMarker`). |
| `engine-remote` | `remote_*` proxy engines + `ClientPipelineExecutor` (client-side DAG, remote models). |
| `inference` | Vendored engines (`-api`, `-llama-cpp`, `-vllm`, `-onnx`, `-math`) behind `AbstractBatchEngine`; `-decision` holds the engine-agnostic decision-model logic (prompt layout per family, scoring) over a `DecisionBackend`. |
| `workspace` | `YamlWorkspaceLoader`: YAML to model/pipeline definitions. `CoreModelType` (the `remote_*` and pure Java types) lives here; engine types are parsed by the engines' codecs. |
| `grpc` | gRPC service impls and the HuggingFace downloader. Models load through `EnginePlugins`; no engine is a dependency. |
| `http` | OpenAI-compatible HTTP/JSON API. Pure translation, no inference logic. |
| `client` | `SingulariteeClient`: thin gRPC client, the only dep a gateway connector needs. |
| `standalone` | `bootstrap` (classloader), `container` (node, Spring, components), `distribution` (assembly), `e2e` (black-box tests against the built distribution). |

Non-module directories: `examples/` (runnable workspaces), `docs/` (see below),
`docker/`.

---

## 2b. Documentation: where things are written down

Look here **before** reading code:

| | Answers |
| --- | --- |
| `README.md` | What the project is, quick start, the workspace format at a glance. |
| `docs/architecture/README.md` | Execution model, module breakdown, how pipelines work, boot order. |
| `docs/` | Everything else. `docs/README.md` is the index. |
| `openapi/` | One OpenAPI spec per HTTP API type (text-generation, embeddings incl. rerank and similarity, classification, decision, discovery). |

```
docs/
├── getting-started/     build, run, first calls, troubleshooting
├── concepts/            workspace / model / pipeline / template, engines, tasks, modalities
│   └── pipelines/       the DAG, context, roles, termination
├── workspaces/          the YAML format end to end, includes, publication
├── reference/
│   ├── configuration.md every gravitee.yml key, default, env var
│   ├── context-fields.md every pipeline-context key a step reads or writes
│   ├── models/<type>.md one page per model type, every key of its config block
│   ├── steps/<type>.md  one page per step type, every key of its config
│   └── templates/       the templates: section, Jinja variables, dialect templates
├── api/                 overview + conventions side by side
│   ├── grpc/            the five services, every RPC, events, errors, auth
│   ├── http/            OpenAI-compatible endpoints, envelope, SSE, auth
│   └── java-client/     SingulariteeClient
├── guides/<topic>/      task-oriented: text-generation, classification, embeddings-and-reranking,
│                        guards-and-redaction, routing, loops-and-cot, tool-calling, todos, decisions, structured-output,
│                        sub-pipelines, multimodal, remote-and-multi-server
└── operations/          deployment, observability, validated models
```

**House style** for every page: `> one-line summary` under the title, then `## Overview`,
`## Key types`, `## Usage`, `## Options` (table: key, type, default, purpose), `## Notes`,
`## See also`. No em-dashes or en-dashes anywhere (docs, comments, Javadoc, YAML headers).
No vendor comparisons that imply a compatibility we do not have; "OpenAI-compatible" is the
one that is real. Comments are concise: what and why, no history, no anecdotes.

**When you change something, grep for it:**

```bash
grep -rn "<thing>" docs/ openapi/ README.md docs/architecture/README.md examples/
```

Add a model type: a `docs/reference/models/<type>.md` page plus the index table. Add a step
type: a `docs/reference/steps/<type>.md` page, the index table, and `docs/architecture/README.md`'s
step table. Add a config key: `docs/reference/configuration.md`. Add an HTTP field: the
matching `openapi/*.openapi.yaml` and `docs/api/http/`. Rename an example or a model repo:
the example header, the docs snippets and `examples/README.md` all reference it. Example
files carry a runnable curl in their header; keep it consistent with the ids the workspace
publishes.

---

## 3. Configuration

Defaults ship in `.../standalone-distribution/src/main/resources/config/gravitee.yml`.
**Every key** accepts a `-D` system property or a `GRAVITEE_`-prefixed env var
(dots become underscores): `grpc.port` is `GRAVITEE_GRPC_PORT`, `ai.workspace.path` is
`GRAVITEE_AI_WORKSPACE_PATH`.

| Key | Default | Notes |
| --- | --- | --- |
| `grpc.port` / `grpc.host` | `9090` / `0.0.0.0` | Primary API. |
| `grpc.secured`, `grpc.ssl.*` | off | TLS, hot-reloadable PEM/JKS, mTLS via `ssl.clientAuth`. |
| `grpc.auth.enabled` / `.users.<name>` | off | HTTP Basic over gRPC metadata. |
| `http.enabled` | **`false`** | OpenAI HTTP API is opt-in. |
| `http.port` | `8080` | Separate Vert.x server. |
| `http.expose-pipelines` | `true` | List pipelines on `/v1/models` and accept pipeline ids as `model`. |
| `http.auth.enabled` / `.tokens` | off | Bearer tokens. |
| `ai.workspace.path` | unset | Workspace loaded at boot. Unset = start empty. |
| `ai.models.path` | `${gravitee.home}/models` | `run-server.sh` overrides to `~/.cache/gravitee-singularitee/models`. |
| `ai.huggingface.token` | `$HF_TOKEN` | Gated repos. |
| `ai.streaming.buffer-capacity` | `256` | Tokens a slow client may lag before its stream is cancelled. |
| `ai.vllm.tensor-parallel-size` etc. | unset | Deployment-wide GPU topology; a model's own value wins. |
| `services.core.http.port` | `18092` | Management API + `/_node/metrics/prometheus` (basic auth). |
| `services.opentelemetry.enabled` | `false` | OTLP tracing. |

`.run/` holds committed IntelliJ configs (main class
`io.gravitee.singularitee.standalone.SingulariteeContainer`, VM options need
`-Dgravitee.home=<distribution>` plus `--enable-preview --enable-native-access=ALL-UNNAMED`).

---

## 4. Workspaces

A workspace declares what to publish. Models get a **stable logical id** (`llm`, `pii`,
`toxicity`, `router`) so the same pipeline runs against any backend bound to that id.

```yaml
workspace:
  name: my-workspace
  models:
    - id: llm                       # logical id: what pipelines reference
      name: Qwen/Qwen3-0.6B-GGUF    # HuggingFace repo, or a local path
      type: llama_cpp               # selects the <type>: config block below
      memory_check: warn            # disabled | warn | fail
      llama_cpp:
        path: Qwen3-0.6B-Q8_0.gguf
        n_ctx: 4096
        n_seq_max: 1
        n_gpu_layers: 999
  pipelines:
    - id: agent
      entry: generate               # first step
      steps:
        - id: generate
          type: infer
          role: output              # this step's output is the response
          config:
            model_id: llm
            output_field: generate.output
```

**Model types** (declared by each engine's `*EnginePlugin`; the `remote_*` and pure Java ones are `CoreModelType.java`): `llama_cpp`, `vllm`, `onnx_classifier`, `onnx_embedding`,
`onnx_reranker`, `gliner_classifier`, `gliner_ner`, `llama_cpp_embedding`, `llama_cpp_reranker`,
`llama_cpp_decision`, `vllm_decision`, `gliner_decision`, the `remote_*` proxies (`remote_decision` included), and `regex` / `composite_classifier` / `llm_token_classifier` (pure Java, run anywhere; the last wraps a text-generation model as a span classifier).

**Step types** (one plugin module each under `gravitee-singularitee-plugins/`): `infer`, `classify`, `embed`, `route`,
`guard`, `llm_guard`, `loop`, `break`, `sub_pipeline`, `regex_guard`, `tool_select`, `todo`,
`decide`. Further steps can ship as separate plugin repos, loaded the same way.

**Publication**: `task:`, `visible:` and `modalities:` apply to both a model and a pipeline entry.
`task` is the slug `/v1/models` advertises (`text-generation`, `text-classification`,
`token-classification`, `feature-extraction`, `reranking`, `decision`); unset, a model reports its
engine's and a pipeline inherits the model behind its `role: output` step. Pipelines are
never labelled `pipeline`. `visible: false` drops an entry from the listings and from HTTP
resolution while leaving it callable as a pipeline dependency and over gRPC: publish the
pipeline, hide its parts. `modalities` is what the entry accepts (`text`/`image`/`audio`),
detected not declared: llama.cpp asks the mtmd projector, vLLM reads the checkpoint's
`config.json`, pipelines take the union over their model-bound steps; HTTP refuses media the target
cannot read (`unsupported_modality`) rather than dropping it silently. A VLM/ALM is still
`task: text-generation`.

**Composition**: `includes:` pulls `models:` / `pipelines:` / `templates:` from the sibling
`models/`, `pipelines/`, `templates/` folders (globs allowed). Because ids are logical, several
model files can share an id and a server includes exactly one. See `examples/modular/`.

**Multi-server**: a client workspace declares `remote:` endpoints and `remote_*` models; the
DAG runs locally while model calls travel over gRPC.

---

## 5. Testing

```bash
mvn test                                        # full suite
task test:examples                              # loads every examples/**.yaml through the real loader
mvn -o -pl <module> test -Dtest=<Class>         # one class
```

`ExamplesWorkspaceTest` (one test per example file, plus a few structural checks) parses and resolves **every** example. It is the fastest
guard against breaking a workspace; run it after touching `examples/` or the loader. It
validates *structure only*: it never resolves weights, so a wrong HuggingFace repo name still
passes here and only fails at boot.

**End-to-end tests** (`gravitee-singularitee-standalone-e2e`) boot the built distribution through
`run-server.sh` on a workspace of their own and drive it over HTTP, one test class per backend
over a shared contract (`SpanOffsetsContract`: span offsets, `token`, guard redaction), plus
`LlamaCppDecision3E2ETest` (`/v1/decisions` on a Decision 3.0 GGUF),
`LlamaCppEncoderInputLimitE2ETest` (an over-long llama.cpp encoder input is a 400, not a process
abort), `LlamaCppCausalEncoderInputLimitE2ETest` (a causal embedder accepts an input up to the
limit it announces) and `LlamaCppToolCallContinuationE2ETest` (a reply that goes on after its
first tool call is not cut as a stalled backend). They are
opt-in: the module skips its tests unless the `e2e` profile is on (`task test:e2e` sets it), so
`mvn test` never boots a server. Under the profile a backend runs only when its model is already
in the models directory, or when `SINGULARITEE_E2E` names it, which also lets the server download
the model; the others are reported as skipped, with the reason.

```bash
mvn -o install -DskipTests                                    # they test target/distribution, so build first
task test:e2e                                                 # backends whose models are cached (mvn ... test -Pe2e)
SINGULARITEE_E2E=regex,onnx task test:e2e                     # named backends, downloading as needed
SINGULARITEE_E2E_URL=http://gpu-host:8080 task test:e2e       # a server that is already running
```

Keys: `regex`, `onnx`, `gliner-onnx`, `gliner-llamacpp`, `llm-llamacpp`, `llm-vllm`,
`decision3-llamacpp`, `embed-llamacpp`, or `all`.
`regex` needs no model, so it runs only when named. `GRAVITEE_AI_MODELS_PATH` moves the models
directory, `SINGULARITEE_E2E_BOOT_TIMEOUT` (seconds, default 900) bounds a boot, and server logs
land in the module's `target/e2e-logs/`. `llm-vllm` is untested on macOS.

Don't use `mvn -q` when you need to read a result: it hides the surefire summary.

Smoke-testing a running server:

```bash
curl -s localhost:8080/v1/models | jq
uv run --with openai examples/scripts/openai_test.py       # or: task chat
uv run --with requests examples/scripts/classify_test.py   # or: task classify
```

gRPC (no reflection assumed; point grpcurl at the protos):

```bash
grpcurl -plaintext -import-path gravitee-singularitee-protocol/src/main/proto \
  -proto io/gravitee/singularitee/protocol/vector.proto \
  -d '{"model_id":"text-embedding","text":"hello"}' \
  localhost:9090 io.gravitee.singularitee.protocol.GraviteeVectorService/Embed
```

---

## 6. Extending

**Add a model type**: a type belongs to an engine module under `gravitee-singularitee-plugins/`
(`plugin-engine-<name>`). Add a `ModelTypeProvider` to the engine's `EnginePlugin.modelTypes()`:
the `type:` string (lower case), a `ModelConfigCodec` mapping the entry's raw YAML blocks to a config record
(the YAML shape lives in the engine's `*Definitions`, bound with `ModelBlocks.bind`), and a
`ModelEngineFactory` that resolves the weights and builds the engine. Nothing in `workspace`,
`grpc` or the proto changes. Wrap whatever builds the model in `EngineLinkage.checked`, so a
missing class or native library fails that load instead of leaving it pending.

**Add an engine**: a module `plugin-engine-<name>` holding an `EnginePlugin` and a
`src/main/resources/plugin.properties` (`type=engine`, `class=`, `natives=` the native libraries
it loads, `bindings=` one class per jar that loads them, `dependencies=engine:<id>` for engines
it cannot run without, `optional=engine:<id>` for engines it uses when installed, optional
`feature=`). Platform modules are `provided`; the
inference library is a normal dependency, so the zip carries it. Register the module in the
plugins aggregator, the root `dependencyManagement`, the distribution pom (`<type>zip</type>`
with a wildcard exclusion) and the flavour descriptors that ship it. A flavour that leaves the
zip out fails the engine's types with "Unsupported model type" rather than
`NoClassDefFoundError`. Engine modules must not depend on `workspace`, whose tests load every
example through them. The core types (`remote_*`, `regex`, `composite_classifier`,
`llm_token_classifier`) are the `CoreModelType` enum in `workspace`.

**Add a pipeline step**: a step is a gravitee plugin module under
`gravitee-singularitee-plugins/` (copy `gravitee-singularitee-plugin-break` as the smallest
template). It holds a config record (implement `ModelBoundConfig` if it names a model,
`BranchingConfig` if it names branch targets, `MonitorGateConfig` if it needs a downstream
monitor), a `StepConfigCodec` parsing the YAML `config:` block, the `StepExecutor`, a
`StepExecutorPlugin` (type string, its codec and executor), and `src/main/resources/plugin.properties`
(`type=step`, `class=` the plugin, and an optional `feature=` a step declares to require a license feature). The aggregator
manages the assembly, so the module just opts into `maven-assembly-plugin` to build its zip.
Register the module in the plugins aggregator, the root `dependencyManagement`, the
distribution pom (as `<type>zip</type>`, it lands in `plugins/`), and, for a core step,
`StepTypes.CORE` (in `engine-api`). The step contracts (`StepExecutor`, `StepConfigCodec`,
`ModelBoundConfig`, model types) live in `engine-api`; nothing in the `engine` runtime,
`workspace` or the proto changes. Document it in the docs/architecture/README.md step table.

**Add an HTTP endpoint**: `http` is a translator only. Route + request/response records +
JSON↔proto mapping; it must drive the same local service the gRPC path uses, so metrics,
tracing and cancel-on-disconnect come for free. Don't put inference logic here.

**Add an engine backend**: implement `EngineAdapter` (in `inference-api`) and let
`AbstractBatchEngine` own sequence lifecycle, slots, queuing, stop-strings and streaming.
The adapter handles only backend specifics.

**Wire compatibility**: `protocol` is a published contract. Adding an enum value or field is
fine; renumbering or reusing a tag is not. Retired values are tombstoned with `reserved`
(both tag and name); follow that pattern.

**Keep OpenAI compatibility.** `finish_reason` is a closed set (`stop`, `length`, `tool_calls`,
`content_filter`). Internal reasons are mapped onto legal values (`GUARD_BLOCKED` becomes
`content_filter`); tags 4/5 in `FinishReason` were retired precisely because they were dead
compatibility values. Don't invent new ones; conforming clients will reject them.

---

## 7. Gotchas

**A failed model load does not fail startup.** `WorkspaceLoaderComponent` logs a WARN and
carries on, so a bad repo name yields a *healthy* server with `/v1/models` returning `[]`. A
model entry the loader rejects (no `type:`, a type no installed engine serves, an engine block
its engine refuses) is a failed load too. If a workspace looks inert, grep the log for
`failed to load`. `ai.workspace.strict: true` makes any such failure fail startup instead.

**Ports bind before models load.** `/health` answers 200 immediately while calls return
`UNAVAILABLE` / 503 ("Model server is still loading"). A TCP readiness probe is not enough;
poll `/v1/models`.

**`n_ctx` is per sequence.** Total KV = `n_ctx × n_seq_max`. `examples/llama/qwen3-30b.yaml`
ships `n_seq_max: 1` for that reason: at 2 (131072 × 2) it OOMs on a 36 GB machine, while the
*larger* `qwen3.6-35b` (131072 × 1) runs fine.
When a model won't fit, check `n_seq_max` before blaming the weights.

**A raw model id is not the pipeline.** `/v1/models` advertises both. Calling the bare model
returns the unprocessed token stream; for dialect models (gpt-oss/Harmony) that includes
channel markers in `content`. The channel/tool handling lives in the pipeline step's `tags:`,
so use the pipeline id for client-facing traffic.

**Step plugins are decorators; natives belong to engine plugins.** Step plugins are gravitee
plugins loaded by the node's `PluginRegistry`; gravitee's own `PluginClassLoader` delegates
parent-first, so a step plugin must never bundle or load an engine or a native library:
llama.cpp, ONNX Runtime and CPython are process-global singletons and a second classloader
touching them fails with `UnsatisfiedLinkError` or a double init. Keep engine/protocol/plugin-api
at `provided` scope so they resolve from the parent. Two providers for one step type, or a
missing core step plugin, fail startup on purpose.

**One classloader owns a native library.** Each engine is a `type=engine` plugin zip under
`plugins/`, loaded by `EnginePlugins` in a classloader named `engine:<id>`; engines linked by a
manifest `dependencies=` or `optional=` share one (`engine:onnx+llama-cpp+gliner`), because a
binding resolves native symbols only through the loader that loaded the library. Natives load
lazily, before the engine's first model. Nothing of an engine belongs in `lib/`: a class found
there wins over the zip (parent-first), so startup fails naming the jar when the plugin class
or a class the manifest lists under `bindings=` is on the platform classpath. A missing
required engine, a second owner of a `natives=` name, a binding carried by two engines that are
not linked, an engine declaring a core type, or two engines serving one type also fail startup;
a model that needs an engine plugin that is not installed fails its own load with the plugin
named.

**An unlicensed step fails the workspace load.** Unlike a failed model load, a pipeline
declaring a step whose `plugin.properties` names a `feature=` that the platform license from
`license.key` does not list
makes `WorkspaceLoaderComponent` fail `doStart`: a safety gate silently absent is worse than a
node that refuses to serve.

**One backend per process.** llama.cpp, vLLM and ONNX Runtime each load their own native
(CUDA) libraries; co-locating them invites library conflicts and GPU-memory contention.
Compose across processes over gRPC; that is what `examples/modular/` demonstrates.

**Modular client workspaces need a companion server.** `client-*.yaml` declares `remote:`
endpoints (e.g. `127.0.0.1:9090`) and fails fast at startup if the server isn't up. Run the
`server-*.yaml` first, then the client on different ports
(`GRAVITEE_GRPC_PORT=9190 ./run-server.sh --port 8180 --workspace <client>`).

**`target/distribution` can go stale.** `run-server.sh` launches whatever is there. If you
change Java and don't rebuild, you are running the old code, and a `-Pcuda` build leaves a
GPU-only ONNX Runtime behind that fails on macOS. The directory is added to, never emptied: a
build without `clean` keeps the jars and plugin zips of the previous one, so after a change of
flavour or of an engine's dependencies run `mvn clean install`. Rebuild before testing.

**Distribution flavours.** A flavour is the set of engine plugin zips under `plugins/`; `lib/`
is the same in all of them. Default carries the four engines; `-Pdist-onnx` (onnx + gliner),
`-Pdist-llama`, `-Pdist-llama-onnx` and `-Pdist-vllm` ship their own, and `-Pcuda` swaps ONNX
Runtime for the GPU artifact inside the onnx zip. `engine.<id>.enabled: false` switches an
installed engine off. CI builds the per-engine images; local development wants the default.

**Keep the venv's vLLM version in step with the image.** `scripts/setup-venv.sh` pins vLLM
`0.34.0` (vLLM4j `0.8.0`), matching `Dockerfile.vllm-cuda`'s `VLLM_IMAGE`; vLLM4j is compiled
against a specific vLLM Python API, so a drifting venv fails at model load rather than at build.
`vllm_decision` also needs `vllm-srun` (`setup-venv.sh -r`), pinned by `SR_RUNTIME_REF` in both
the script and the Dockerfile. See [Engines](#engines-llamacpp-is-the-default) for the setup itself.

**Keep `LLAMACPP_VERSION` in lockstep with llamaj.cpp.** The FFI bindings are ABI-specific;
a mismatch shows up as a runtime `NoSuchMethodError`. Currently llama.cpp `v1.1.1` (nightly `b12977`) ↔ llamaj.cpp `2.13.1`
(`Dockerfile.llama-cuda`, `install.sh`).

**Java reads zero entries from openssl cert-only PKCS12 bundles.** `openssl pkcs12
-export -nokeys` produces a truststore Java silently treats as empty; TLS then fails in
ways that look like configuration errors (mTLS servers reject valid clients with
`internal_error`). Build truststores with `keytool -importcert`; `scripts/gen-dev-certs.sh`
does it right. Also: `openssl s_client </dev/null` cannot observe TLS 1.3 client-auth
rejection (it happens after the handshake); force `-tls1_2` to see it, or make a real RPC.
