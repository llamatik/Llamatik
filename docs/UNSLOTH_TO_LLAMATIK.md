# From Unsloth to Llamatik: fine-tune, export, run on-device

Llamatik runs models; it does not train them. [Unsloth](https://github.com/unslothai/unsloth) is a good way to fine-tune a model on a GPU machine. This guide covers the hand-off between the two.

There are two ways to ship a fine-tune. Pick one.

| | **A. LoRA adapter** | **B. Merged GGUF** |
|---|---|---|
| What you ship | Base model + a small adapter file (typically tens of MB) | One full model file (GBs) |
| Several variants of one base | Ship the base once, swap adapters at runtime | One full download per variant |
| Switch at runtime | Yes, `loadLoraAdapter` / `setLoraAdapterScale` | No, reload the model |
| Simplicity | Needs a matching base | Simplest, works with `initGenerateModel` alone |
| Platforms | Android, iOS, Desktop, WASM | All |

> The Unsloth and llama.cpp commands below were written from memory of their current CLIs. Check them against each project's docs, because both change often.

---

## 1. Fine-tune with Unsloth (on a GPU machine)

Follow Unsloth's notebooks for your base model. When training finishes you have a LoRA adapter (a directory with `adapter_model.safetensors` and `adapter_config.json`).

**Use the same base model, in the same architecture and size, on-device that you trained on.** An adapter only works with the model it was trained for.

## 2A. Export a LoRA adapter as GGUF

Llamatik loads adapters in GGUF format. Convert the adapter with the script that ships with llama.cpp:

```bash
python llama.cpp/convert_lora_to_gguf.py ./lora_dir \
    --base ./path/to/base-model-hf \
    --outfile my-adapter.gguf
```

Also get the **base model as GGUF** (for example from the model's official GGUF release, or convert it with `convert_hf_to_gguf.py`).

Note: a LoRA applied on top of a heavily quantised base can lose some of the fine-tune's quality. If results look weak, try a higher-precision base (Q8_0 / F16) before blaming the training.

## 2B. Or export a merged GGUF

Unsloth can merge the adapter into the base and export a GGUF directly:

```python
model.save_pretrained_gguf("my-model", tokenizer, quantization_method="q4_k_m")
```

Load the result like any other model. No extra Llamatik API is needed.

## 3. Use the adapter in Llamatik

```kotlin
// 1. Load the base model as usual
LlamaBridge.initGenerateModel("/path/to/base-model.gguf")

// 2. Attach the adapter. Returns a handle, or -1 on failure
val handle = LlamaBridge.loadLoraAdapter("/path/to/my-adapter.gguf", scale = 1.0f)
check(handle >= 0) { "Adapter did not load (wrong base model?)" }

// 3. Generate as normal. The adapter is active on every context, including LlamaSession
val reply = LlamaBridge.generate("Hello!")

// 4. Turn it off and on without reloading from disk
LlamaBridge.setLoraAdapterScale(handle, 0f)   // plain base model
LlamaBridge.setLoraAdapterScale(handle, 1f)   // fine-tuned again

// 5. Remove it
LlamaBridge.unloadLoraAdapter(handle)
LlamaBridge.clearLoraAdapters()               // or drop all at once
```

### Behaviour to know about

- **Call it after `initGenerateModel`.** Loading a new model drops all adapters; load them again afterwards.
- **MTP.** Adapters apply to the main model, not to the MTP draft head. Output is still verified by the adapted model.
- **Stacking.** You can load several adapters at once, each with its own scale.
- **Scale.** `1.0` is the strength you trained at. Lower values blend towards the base model, and `0` disables the adapter.
- **KV cache is cleared on every change.** The cached state was computed with the old weights, so conversation history is re-read on the next turn.
- **It waits for running generations.** Changing adapters cancels in-flight generations and applies the change once they stop.
- **Failure returns `-1`.** Typical causes: no model loaded, file missing or not a LoRA GGUF, or an adapter trained for a different base model.
- **WASM:** supported, with differences. The work runs in the worker, so `loadLoraAdapter` returns a handle at once and a failed load shows up later (the handle stops working). The path is an IndexedDB key, so download the adapter first, like a model. The engine must be built with the LoRA exports (rebuild `llamatik_wasm`).
- **In the app:** Models → LoRA adapters. Add an adapter from a URL or a file, then tap it to switch it on for the loaded text model. Switched-on adapters are remembered and applied again after a reload.

## Suggested pipeline

```
Unsloth (GPU) ──► LoRA adapter ──► convert_lora_to_gguf.py ──► my-adapter.gguf ─┐
                                                                                ├─► Llamatik (phone / desktop)
base model GGUF (official release or convert_hf_to_gguf.py) ────────────────────┘
```
