# vllm

> HuggingFace Transformers checkpoints served by vLLM from an embedded CPython interpreter: opt-in, Linux/CUDA-first, with deployment-wide GPU topology defaults.

## Overview

`vllm` loads a safetensors checkpoint named by `name` (a pickle `.bin` one only with
`ai.vllm.allow-pickle-weights`) and serves it as a
`TextGenEngine` (`text-generation`). The JVM loads CPython out of a virtualenv that vLLM4j
reads from `-Dvllm4j.venv`; `run-server.sh` finds `~/.venv-gravitee-ai/.venv` and passes it.
`VllmModelResolver` downloads the checkpoint in Java so all engines share one cache;
`VllmEngineFactory` builds the engine and reads `image` / `audio` support from the
checkpoint's `config.json`.

## Usage

`examples/vllm/qwen3-0.6b.yaml`:

```yaml
workspace:
  name: qwen3-0.6b
  models:
    - id: llm
      name: Qwen/Qwen3-0.6B
      type: vllm
      memory_check: warn
      vllm:
        dtype: auto
        max_model_len: 40960
        max_num_seqs: 16
        gpu_memory_utilization: 0.45
        enforce_eager: false
        enable_prefix_caching: true
  pipelines:
    - id: agent
      entry: generate
      steps:
        - id: generate
          type: infer
          role: output
          config:
            model_id: llm
            output_field: generate.output
```

A quantised checkpoint (`examples/modular/models/vllm/llm-qwen3-awq.yaml`) adds `quantization: awq`. A repository carrying duplicate weights
(`examples/vllm/gpt-oss-20b-mac.yaml`) trims the transfer:

```yaml
      download:
        exclude:
          - "original/*"
      vllm:
        max_model_len: 16384
        max_num_seqs: 2
        max_num_batched_tokens: 2048
        enable_chunked_prefill: true
        gpu_memory_utilization: 0.5
        enforce_eager: true
```

A base model with a default LoRA adapter from another repository. The resolver downloads the base as usual
and, from `lora_repo`, only the files under `lora_path/` (a repository that also holds GGUFs or full weights
costs just the adapter's few MB); vLLM applies the adapter to every request that does not name one of its own.

```yaml
    - id: sft16
      name: Qwen/Qwen3-14B
      type: vllm
      vllm:
        enable_lora: true
        max_lora_rank: 16
        lora_repo: gravitee-io/Qwen3-14B-HITLead-loRa
        lora_path: adapter
        lora_name: sft16
```

The adapter is checked before vLLM starts and the load is refused, rather than silently serving the base
model, when `enable_lora` is off, the directory holds no PEFT `adapter_config.json` (a GGUF LoRA is
llama.cpp's format, not vLLM's), the config declares no rank `r`, or the adapter's rank (`r`, or a higher
`rank_pattern` entry) exceeds `max_lora_rank` (vLLM's default is 16).

## Options

`vllm:` block (`WorkspaceDefinition.VllmDef`). Defaults are what `VllmEngineFactory` applies.

| Key | Type | Default | Purpose |
| --- | --- | --- | --- |
| `dtype` | string | `auto` | Weight/activation dtype (`auto`, `float16`, `bfloat16`, ...). |
| `max_model_len` | int | unset (model's own) | Context length. |
| `max_num_seqs` | int | `1` | Concurrent sequences. |
| `gpu_memory_utilization` | double | `0.5` | Fraction of total GPU memory vLLM may claim, weights and KV cache included. |
| `max_num_batched_tokens` | int | unset (vLLM default) | Tokens per scheduler step. |
| `enforce_eager` | boolean | `false` | Skip CUDA graph capture. |
| `trust_remote_code` | boolean | `false` | Allow the checkpoint's custom modelling or tokenizer code. That Python runs inside the server process, so enable it only for a repository whose code you have reviewed; loading such a model logs a warning. Architectures vLLM supports natively (Qwen3, Llama, Mistral, ...) never need it, quantised or not. |
| `quantization` | string | unset | `awq`, `gptq`, `fp8`, ... |
| `seed` | int | unset | Sampler seed, forwarded when `> 0`. |
| `enable_prefix_caching` | boolean | unset (vLLM default) | Three-valued: unset leaves vLLM's default, `false` disables. |
| `prompt_cache` | boolean | unset | Alias of `enable_prefix_caching`; either set to `true` enables it. |
| `enable_chunked_prefill` | boolean | `false` | Split long prompts across scheduler steps. |
| `kv_cache_dtype` | string | unset | KV cache dtype (`fp8`, ...). |
| `enable_lora` | boolean | `false` | Enable LoRA adapters. |
| `max_loras` | int | unset (vLLM's, 1) | Distinct LoRA adapters decoded in one batch, forwarded when `> 0`. Sequences sharing an adapter count once; a default adapter plus per-request ones wants `>= 2`. |
| `max_lora_rank` | int | unset (vLLM's, 16) | Maximum adapter rank, forwarded when `> 0`. vLLM accepts `1`, `8`, `16`, `32`, `64`, `128`, `256`, `320` or `512`. |
| `lora_repo` | string | the model's `name` | HuggingFace repository holding the default adapter. |
| `lora_path` | string | unset | Default adapter directory (PEFT `adapter_config.json` + weights), relative to `lora_repo` (it may not climb out of it with `..`) or absolute. Applied to every request that names no adapter. Requires `enable_lora`. |
| `lora_name` | string | `default` | The default adapter's name inside vLLM. |
| `enable_sleep_mode` | boolean | unset | Nullable; forwarded only when present. |
| `tensor_parallel_size` | int | server default, then vLLM's | GPUs each layer is sharded across. |
| `pipeline_parallel_size` | int | server default, then vLLM's | Pipeline stages. |
| `distributed_executor_backend` | string | server default, then vLLM's | `mp` or `ray`. |

### Deployment-wide `ai.vllm.*` defaults

The GPU topology describes the machine, not the model, so it can be set once per
deployment in `gravitee.yml` (or the matching `GRAVITEE_AI_VLLM_*` environment variables) and
is applied to every `vllm` model that leaves its own key unset:

| Property | Fills in |
| --- | --- |
| `ai.vllm.tensor-parallel-size` | `tensor_parallel_size` |
| `ai.vllm.pipeline-parallel-size` | `pipeline_parallel_size` |
| `ai.vllm.distributed-executor-backend` | `distributed_executor_backend` |

Precedence: the model's own value, then the deployment default, then vLLM's default. Unset or
non-positive properties count as unset.

## Notes

- **An adapter is selected by its path.** A request overrides the default adapter by giving a LoRA path; a
  LoRA name without a path selects nothing, so the request gets the default adapter and its name is ignored.
- **Adapters are loaded once per path.** vLLM keeps an adapter loaded under the id of its path, so replacing
  the files of an adapter on disk has no effect on a running server: restart it, or publish the new adapter
  under another path.
- **Log-probabilities.** `logprobs` / `top_logprobs` (`SamplingParams.top_logprobs` over gRPC) are
  asked of vLLM per request and stamped on each streamed token, as on llama.cpp. When one vLLM
  step covers several tokens, its delta carries the last position only.
- **Opt-in.** The build skips the venv (`vllm.setupVenv.skip=true`). Create it with
  `./scripts/setup-venv.sh -b cuda` (or `metal`, `cpu`) and run any `examples/vllm/*.yaml`;
  `--venv` or `$VLLM_VENV` point elsewhere. vLLM4j is compiled against one vLLM Python API:
  keep the venv's vLLM at the pinned version (`0.34.0`, matching `Dockerfile.vllm-cuda`).
- **`gpu_memory_utilization` is a fraction of total memory.** On Apple Silicon it applies to
  total unified memory, so use the `*-mac.yaml` examples there; the other files are sized
  for datacenter cards (40 to 80 GB). When the budget cannot hold the weights the load is refused up front with
  the numbers, before vLLM's own cache-block error.
- **Memory check reads the checkpoint.** `memory_check` sizes the model from `config.json`
  (layers, KV heads, head dimension, context) and the safetensors index, honouring
  quantisation (AWQ is sized at 4 bits per weight). If the shape cannot be read the check is
  skipped with a warning.
- **What gets downloaded.** `VllmModelResolver` lists the repository and takes the metadata
  (`.json`, `.txt`, `.model`, `.jinja`) plus one weight format, safetensors preferred,
  `.bin` only when the repository has no safetensors. `.bin` weights are PyTorch pickles, and
  unpickling runs code embedded in the file, so a model, adapter, local directory or cached copy
  whose only weights are `.bin` is refused unless `ai.vllm.allow-pickle-weights` is `true`.
  GGUF, ONNX and other runtimes' copies
  are never fetched. `download.exclude` narrows this further and is applied before the weight
  format is chosen. A `.complete` marker is written once every selected file is on disk, and
  only that marker makes the next start skip the download: an interrupted download (a missing
  shard, say) is finished instead of failing at load.
- **Pre-Ampere GPUs are adapted.** On compute capability below 8.0 `dtype: auto` resolves to
  `float16` and the attention backend is pinned to `TRITON_ATTN`; an explicit `dtype:` or
  `VLLM4J_ATTENTION_BACKEND` wins.
- **Modalities.** `vision_config` / `audio_config` in `config.json` make the model report
  `image` / `audio`. A model never resolved to a local directory reports text-only; declare
  `modalities:` there.
- **Any of the three topology keys above its default moves the engine core to a subprocess with
  its own GPU workers.**
- **One backend per process.** Do not co-locate `vllm` with llama.cpp or ONNX models; the
  native libraries and GPU memory conflict. Use `examples/modular/server-vllm-*.yaml` with a
  client workspace.

## See also

- [Text generation](../../guides/text-generation/README.md).
- [Deployment](../../operations/deployment/README.md), the CUDA image and its build arguments.
- [Configuration](../configuration.md), `ai.vllm.*` and `vllm4j.venv`.
- [llama_cpp](./llama_cpp.md), the default engine.
