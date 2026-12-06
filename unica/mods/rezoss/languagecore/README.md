# Samsung Language Core for Hexagon V73 (SM8550)

Author: ssch71

Samsung Language Core 2.0.00.4 (`com.samsung.android.offline.languagemodel`,
on-device LLM `ss_llm_1b`) ships a QNN HTP context compiled for V75 (SM8650)
only. On dm1q/b5q (and the other SM8550 targets) the ROM build converts the
stock APK into a V73 build and installs it at the stock location
`system/priv-app/OfflineLanguageModel_stub/OfflineLanguageModel_stub.apk`.

The APK keeps its stock code; only the model context and the QNN runtime
libraries change.

## Pipeline (`build_v73.sh`)

1. `fetch_apk.sh` joins the stock APK from the `prebuilts/languagecore`
   branch and checks its sha256. Set `LANGUAGECORE_APK=/path/to.apk` to skip
   the fetch.
2. `tools/ctx2hf.py` rebuilds the weights from the stock context. It uses
   `tools/ssllm_recipe.json`, which holds offsets and scales only, never
   weights.
3. `tools/build_onnx.py` builds the prefill graph (384 tokens) and the two
   decode graphs (1 and 8 tokens). Graph names, input/output order, shapes
   and quantization encodings match the stock context (1,236 inputs, 1,009
   outputs, LoRA A/B inputs, per-head uint8 KV cache).
4. `tools/calib_gen.py` produces calibration data: it runs the float prefill
   graph with onnxruntime and feeds the real KV caches into the decode graphs.
5. `tools/qnn_graph.sh` runs QAIRT 2.52: `qairt-converter` with pinned I/O
   encodings, then `qairt-quantizer` (A16/W8, per-channel).
6. `qnn-context-binary-generator` compiles one weight-shared context for
   `dsp_arch v73`, `soc_model 43`.
7. The APK is repacked:
   - the new context replaces the stock one;
   - `libQnnHtp.so` and `libQnnSystem.so` become the 2.52 versions;
   - `libQnnHtpV73Stub.so` and `assets/ssgen/libs/libQnnHtpV73Skel.so` are
     added;
   - `spill_buffer_size` in `executor_config.json` is raised if needed.

   The repacked APK is zipaligned (16K) and signed with the platform key.

The build aborts if the new context's graph I/O differs from the stock one.
Results are cached in `$LANGUAGECORE_CACHE` (default
`out/archived/languagecore`), keyed by the pipeline hash.

## Verified so far (x86 HTP simulator)

- Float ONNX vs the stock V75 context:
  - KV cache correlation 0.97–0.9999;
  - logits top-3 match;
  - with a LoRA input, logits correlation 0.999.
- V73 quantized context vs the float graph: correlation of 0.9988 or better
  (prefill and 8-token decode, 2-layer pipeline test).
- The full 28-layer conversion runs in CI. It needs a lot of RAM, so the
  workflows add 16 GB of swap.

## Not done yet

- z3q (SM8250, no V73 HTP) keeps the stub. A CPU build comes later.
- The summary prompts/LoRA patch is planned as a smali patch on top of this
  APK.
