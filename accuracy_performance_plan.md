# YegnaBirr — Implementation Plan: Accuracy, Corner-Numeral Rules & Performance

> Status: **Draft for review (no code edits made yet)**
> Goal: Stop premature/wrong banknote announcements before focus settles, stop color-only misclassifications by verifying the printed **corner numerals (`5`, `10`, `50`, `100`, `200`)**, and significantly improve runtime speed, responsiveness, and battery/thermal efficiency.

---

## 1. Root-Cause Diagnosis

### 1.1 Why incorrect notes are spoken (Accuracy)

| Root Cause | Where | Effect |
| :--- | :--- | :--- |
| **Single-frame instant confirmation** | [MainActivity.java](file:///c:/Users/Merga/YegnaBirr_app/app/src/main/java/et/yegnabirr/MainActivity.java#L371-L390) | One frame with score `≥ 0.60f` immediately updates the UI and **speaks aloud**. No temporal voting, no switch hysteresis. |
| **No camera warmup or blur/focus gate** | [MainActivity.java](file:///c:/Users/Merga/YegnaBirr_app/app/src/main/java/et/yegnabirr/MainActivity.java#L247-L290) | When the camera first opens, AE/AWB/AF are still hunting. Blurry, smeared frames cross `0.60f` and trigger false announcements before the note is sharp. |
| **No runner-up margin (`top1 - top2`)** | [Detector.java](file:///c:/Users/Merga/YegnaBirr_app/app/src/main/java/et/yegnabirr/Detector.java#L75-L83) | Takes only the single highest anchor across `5376` anchors and 5 classes. Ambiguous color matches (e.g., `50` at `0.62` vs `100` at `0.59`) pass as "confirmed". |
| **No corner-numeral check** | Entire app | Classification relies 100% on the `512×512` YOLO model's global color/texture cues — warm lighting, glare, shadows, or wear easily confuse denominations. |
| **No box completeness / aspect-ratio sanity check** | [Detector.java](file:///c:/Users/Merga/YegnaBirr_app/app/src/main/java/et/yegnabirr/Detector.java#L92-L97) | Partial/edge-clipped patches of color can trigger confirmation before the whole note (and its corner numbers) is visible. |
| **Studio-swing vs full-range NV21→RGB** | [Detector.java](file:///c:/Users/Merga/YegnaBirr_app/app/src/main/java/et/yegnabirr/Detector.java#L118-L124) | Subtracts `16` from `Y` (TV-range BT.601 `16..235`). Most Android cameras output full-range NV21 (`0..255`), slightly shifting shadows/contrast relative to Ultralytics RGB training images. |

*(Reference — verified 2020 series Ethiopian birr dimensions: `5`: 140×65 mm [2.15], `10`: 142×67 mm [2.12], `50`: 145×70 mm [2.07], `100`: 147×72 mm [2.04], `200`: 148×72 mm [2.06]. Aspect ratio helps reject partial/non-note boxes, **not** distinguish denominations from each other.)*

### 1.2 Why the app feels heavy / slow (Performance)

| Bottleneck | Where | Measured Fact / Impact |
| :--- | :--- | :--- |
| **Unquantized `FLOAT32` model** | `app/src/main/assets/note.tflite` | **`98.82 MB`**, `824` tensors (`799` `FLOAT32`, `25` `INT32`), `626` ops — CPU-only inference runs heavy on mid-range phones, heating the device and draining battery. |
| **Full `512×512` Java loop + buffer copy** | [Detector.java](file:///c:/Users/Merga/YegnaBirr_app/app/src/main/java/et/yegnabirr/Detector.java#L107-L128) | Loops all `262,144` pixels in Java every frame — **including ~25% constant gray padding** (`65,536` wasted iterations for 4:3 frames) — then copies `786,432` floats via a newly allocated `FloatBuffer` wrapper. |
| **Back-to-back CPU saturation** | [MainActivity.java](file:///c:/Users/Merga/YegnaBirr_app/app/src/main/java/et/yegnabirr/MainActivity.java#L350) | `100 ms` frame throttle keeps CPU busy nearly continuously while the model runs slower than 100 ms on many phones, hurting camera autofocus and UI smoothness. |
| **Model reload on language switch (API 33+)** | [MainActivity.java](file:///c:/Users/Merga/YegnaBirr_app/app/src/main/java/et/yegnabirr/MainActivity.java#L186-L190) | Calling `LocaleManager.setApplicationLocales()` recreates `MainActivity`, which closes and reloads the `98.8 MB` model and restarts the camera. |
| **Repeated `MediaPlayer` setup & UI-thread camera open** | [MainActivity.java](file:///c:/Users/Merga/YegnaBirr_app/app/src/main/java/et/yegnabirr/MainActivity.java#L244-L280), [openCamera](file:///c:/Users/Merga/YegnaBirr_app/app/src/main/java/et/yegnabirr/MainActivity.java#L326) | Each spoken clip allocates/prepares a new `MediaPlayer`; `Camera.open()` blocks the UI thread on resume. |
| **All 4 ABIs bundled** | [build-windows.ps1](file:///c:/Users/Merga/YegnaBirr_app/build-windows.ps1#L56-L60) | Packages `x86` and `x86_64` (~9 MB extra) alongside ARM libs needed by phones. |

---

## 2. Target Two-Stage Verification Pipeline

```mermaid
flowchart TD
    F["Camera NV21 Frame (e.g. 1280x720 or 640x480)"] --> W{"Warmup >= 600ms & AE/AF Settled?"}
    W -- "No" --> S1["Amber Box / Wait (Silent)"]
    W -- "Yes" --> D["Stage 1: Fast Banknote Detector (note.tflite)"]
    D --> G{"Box Complete? Aspect Valid? Margin top1-top2 >= 0.15?"}
    G -- "No" --> S2["Positioning Guidance"]
    G -- "Yes" --> B{"Sharpness Check (NV21 Y Laplacian in Box)"}
    B -- "Blurry" --> S3["Hold Steady — Focusing (Visual Only)"]
    B -- "Sharp" --> C["Stage 2: Corner Numeral Verifier (4 Corners, 0/90/180/270 deg)"]
    C --> FUS{"Fusion Rule (YOLO + Corner Number)"}
    FUS -- "YOLO == Corner" --> V["Temporal Vote (2/3 sharp frames)"]
    FUS -- "YOLO != Corner" --> BLOCK["Block Wrong Speech! Re-verify"]
    FUS -- "No Number Readable" --> STRICT{"Hybrid: YOLO>=0.78, Margin>=0.25, 4/5 frames (or Strict: Wait)"}
    V -- "Confirmed" --> OUT["Green Box + Display + Speak Audio"]
    STRICT -- "Confirmed" --> OUT
```

---

## 3. Phased Implementation Plan

### Phase 1 — Immediate Accuracy & Stability Gates (No new model required, low risk)

1. **Camera settle / warmup & autofocus state gate (`MainActivity.java`)**
   - Record `cameraOpenedAt = SystemClock.elapsedRealtime()`. Ignore confirmations for the first **600–800 ms** after preview starts so auto-exposure and autofocus settle.
   - Track `focusing` state on tap-to-focus (`focusAt()` sets `focusing = true` until `AutoFocusCallback` completes or a 1.5 s timeout expires). Do **not** confirm/speak mid-focus sweep.
   - Re-enable initial `autoFocus` pulse on open if supported so the first note snaps sharp faster.

2. **Fast NV21 sharpness / blur gate (`FrameQuality.java` — new helper, < 0.5 ms)**
   - Compute a strided **Laplacian variance** directly on the raw NV21 luminance (`Y`) plane inside the detected bounding box (zero heap allocation, samples every 2–3 pixels).
   - Reject blurry / motion-smeared frames before they can vote or trigger speech.
   - Calibrate the threshold empirically (plus scale-normalized variance or edge-density ratio so dim lighting doesn't falsely reject sharp notes). Show `"Hold steady — focusing…"` / `"እያተኮረ ነው — ገንዘቡን ሳያንቀሳቅሱ ይያዙ…"` visually (no noisy repeated audio).

3. **Per-class confidence margin & geometry gate (`Detector.java`)**
   - Track best score **per class** (`classScores[5]`) and runner-up class (`secondLabel`, `secondScore`) in the same single anchor pass (zero extra runtime cost).
   - Expose `margin = score - secondScore`, box edge margin (check note is not heavily cut off at frame borders), and bounding-box aspect ratio `max(w,h) / min(w,h)`.
   - Reject boxes with extreme aspect ratio (e.g., `< 1.35` or `> 3.0`, allowing moderate perspective tilt around the real `2.04–2.15` note ratio).
   - Optionally expose a debug overlay/logging flag (off by default in final build) showing `score`, `margin`, `blurScore`, `ratio`, `votes`, and corner result during device tuning!

4. **Multi-frame temporal voting & switch hysteresis (`VoteTracker.java` — new helper)**
   - Maintain a short sliding window of the last `N = 5` sharp detection results (expired if gap `> 1200 ms`).
   - Require **consensus** before announcing:
     - **From empty → confirm:** e.g. `3` agreeing frames out of last `4` (or `2/3` when corner numeral confirms).
     - **Switching `current` (`A` → `B`):** stricter hysteresis — require `4/5` agreeing frames for `B` (or corner confirmation of `B`), so a single glitch frame never flips `50` → `100` aloud.
   - Require `score >= 0.70f` and `margin >= 0.15f` as baseline (tightened further when corner numeral is unreadable; lowered slightly to `0.55f` when corner numeral agrees).

5. **Fix `Detector.java` preprocessing & hot-loop overhead**
   - Cache `private final FloatBuffer inputFloats = input.asFloatBuffer();` once instead of calling `input.asFloatBuffer()` every frame.
   - Pre-fill gray padding (`114/255`) **once** inside `buildMapping()`, then only loop over active letterbox pixels `[top..top+scaledH) × [left..left+scaledW)` — eliminates **~25% of Java pixel work** immediately.
   - Switch NV21→RGB math from studio-swing (`Y - 16`) to full-range JFIF BT.601 (`R = Y + 1.402*V`, `G = Y - 0.344136*U - 0.714136*V`, `B = Y + 1.772*U`, fixed-point integers) — verify side-by-side against studio-swing on real banknotes to confirm better score separation!
   - Add adaptive frame spacing (e.g., measure actual `detectMs`, sleep/throttle proportionally like `Math.max(120, detectMs / 2)` ms so CPU stays cool and autofocus stays snappy!).
   - Keep `Frame` / `Detector` inference timing logged in `Log.d` (debug flag) so we can measure real before/after latency on your phone.

6. **Eliminate unnecessary app-level slowdowns (`MainActivity.java`)**
   - **Stop reloading the 98.8 MB model on language switch:** Retain the loaded `Detector` instance across Activity recreation (e.g., tiny static holder guarded safely with ref-count or background cleanup) — toggling `አማ` ↔ `EN` becomes instant even on Android 13+!
   - **Low-latency audio:** Keep one reusable `MediaPlayer` or use `SoundPool` for the 10 short denomination clips (eliminates repeated MP3 decoder creation).
   - **Move `Camera.open()` off main UI stall** (optional if startup profiling shows stutter; keep careful synchronization with `SurfaceHolder`).

---

### Phase 2 — Corner-Numeral Verification Rule (Additional Rule Requested)

Every Ethiopian birr note prints bold Western Arabic numerals (`5`, `10`, `50`, `100`, `200`) on opposing corners, valid on both front and back. Note that users may hold the note **horizontally (`0°`/`180°`) or vertically (`90°`/`270°`)** (as in your `50 birr` screenshot).

#### How corner crops are extracted
- Switch camera preview resolution to **`1280×720`** (or nearest supported 720p NV21 size) so corner numerals are ~2× sharper than at `640×480` — YOLO still downsamples to `512×512` via its cached index map, so **YOLO inference time does not increase**.
- From the detected banknote bounding box `[l, t, r, b]` in the upright full-res `Y` plane:
  - Determine long axis: if `boxH > boxW`, rotate note coordinates `90°` so the note is oriented horizontally.
  - Extract the **4 corner ROIs** (approx. `26%` of note length × `34%` of note height, padded slightly so corner numerals aren't clipped).
  - Run recognition on corners **in priority order** (opposite corners first; stop early on first high-confidence hit!) testing `0°` and `180°` orientations.

#### Comparison of 3 Offline Recognition Backends

| Option | How it works | Accuracy on Birr Notes | Size & Speed | Build Impact |
| :--- | :--- | :--- | :--- | :--- |
| **A. Dedicated Corner-Numeral TFLite Classifier *(Recommended long-term)*** | Small CNN (`MobileNetV3-Small` / tiny custom ConvNet) trained on Ethiopian birr corner crops `{5, 10, 50, 100, 200, none}` across rotations/blur/lighting/wear. | **Highest** (learns exact Ethiopian guilloche font, resists `50` vs `5O` errors). | **~1–4 MB**, **~5–10 ms**/crop | **Zero new dependencies** — reuses `tensorflow-lite-2.16.1.aar` & `build-windows.ps1` directly! Needs ~100–300 real/augmented corner images per class (or synthetic crops from your existing YOLO training dataset!). |
| **B. Bundled On-Device OCR (Google ML Kit Text Recognition v2)** | Pre-trained Latin digit OCR run on the corner crops with token whitelist `{"5","10","50","100","200"}` + glyph cleanup (`O/o→0`, `I/l/\|→1`, `S→5`, reject substring traps like `"5"` inside `"50"` or `"10"` inside `"100"`!). | **Good immediately** (no training dataset needed), though decorative banknote patterns can occasionally confuse OCR under glare/tilt. | **~10–20 MB**, **~35–100 ms** on sharp corners only | **Medium** — requires adding ML Kit bundled AARs + Play/AndroidX transitive deps (easiest via Gradle; more manual to wire into `build-windows.ps1`). |
| **C. Pure Non-ML Template Matching** | Binary threshold + normalized cross-correlation against digit templates. | **Low / brittle** under tilt, folds, uneven light, wear, or old vs new note series. | `< 100 KB`, ~5 ms | Zero deps, **not recommended** as primary rule. |

*(Practical note: Option B works right away if you don't have the training dataset handy today; Option A is best overall — smallest, fastest, and most accurate — and can even bootstrap crops straight from your existing `/content/Ethiopian-Birr-Detection-1` YOLO dataset if you still have it!)*

#### Fusion Decision Table (YOLO + Corner Numeral)

| YOLO Result | Corner Numeral Result | Action |
| :--- | :--- | :--- |
| `X` (`score ≥ 0.55`, `margin ≥ 0.10`) | **Confirms `X`** (≥ 1 corner reads `X`, none reads another value) | **Strong vote for `X`** → confirm & speak after `2/3` sharp frames! |
| `X` (any score) | **Contradicts (`Y ≠ X`)** (e.g., corner clearly reads `50`, YOLO guessed `100`) | **BLOCK `X` immediately!** Do **not** speak color guess. Record disagreement; re-check next frames (optional: after `3` unambiguous frames of `Y` across ≥ 2 corners, trust `Y` or prompt user to reposition). |
| `X` | **No numeral readable** (finger covering corners, tilted, dim) | **Hybrid mode (recommended):** require `score ≥ 0.78`, `margin ≥ 0.25`, sharp frame, and `4/5` agreeing frames. *(**Strict mode:** never speak until a corner numeral is confirmed.)* |
| Any | Multiple conflicting numerals seen | Reject frame; keep visual `"Checking number…"` status. |

*(Substring safety rule for OCR: match **whole tokens** only — never accept `"5"` from `"50"`, `"10"` from `"100"`, or `"0"` from `"200"`, and reject `"2020"` / serial numbers!)*

---

### Phase 3 — Major Model Performance Optimization

1. **Quantize `note.tflite` (biggest single speed & size win):**
   - Currently `note.tflite` is **`98.82 MB` `FLOAT32`** (`~25M+` parameters).
   - Export the same Ultralytics model as:
     - **`float16`** (`imgsz=512`, `half=True`): cuts size **`~99 MB → ~50 MB`**, **zero/negligible accuracy loss**, fast on ARMv8.2+ FP16 / XNNPACK / GPU delegate.
     - **or `int8`** (`imgsz=512`, `int8=True` with calibration images from the birr dataset): cuts size **`~99 MB → ~25 MB`**, typically **2×–4× faster on CPU** (verify mAP and false positives carefully!).
   - *(Note: `Detector.java` can support `FLOAT32` or quantized `INT8`/`UINT8` by reading input/output scale & zeroPoint from the tensor metadata.)*
2. **Optional GPU Delegate (`tensorflow-lite-gpu-2.16.1.aar`):**
   - Add GPU delegate with safe automatic fallback to multi-threaded CPU XNNPACK on incompatible chipsets.
3. **Optional ABI trimming for smaller APKs:**
   - Remove unused `x86` and `x86_64` native libs from release builds (keep `arm64-v8a` + `armeabi-v7a`) — saves ~9 MB with zero phone impact.

---

### Phase 4 — Files Planned to Change (Once Approved)

- **New:** `app/src/main/java/et/yegnabirr/FrameQuality.java` — fast zero-alloc NV21 Laplacian blur/exposure check + corner ROI cropper.
- **New:** `app/src/main/java/et/yegnabirr/VoteTracker.java` — sliding-window consensus + switch hysteresis + contradiction blocking.
- **New (Phase 2):** `app/src/main/java/et/yegnabirr/CornerVerifier.java` — corner-numeral backend (Option A TFLite classifier **or** Option B bundled ML Kit OCR) + strict whole-token matcher.
- **Edit:** [Detector.java](file:///c:/Users/Merga/YegnaBirr_app/app/src/main/java/et/yegnabirr/Detector.java) — per-class scores & `margin`, cached `FloatBuffer`, pre-filled letterbox padding, full-range YUV check, timing telemetry, box completeness & aspect-ratio metadata.
- **Edit:** [MainActivity.java](file:///c:/Users/Merga/YegnaBirr_app/app/src/main/java/et/yegnabirr/MainActivity.java) — warmup & AF-settled gate, `1280×720` preview option, adaptive throttle, `VoteTracker` + `CornerVerifier` fusion, retain `Detector` across API 33+ language toggle, `SoundPool`/reusable `MediaPlayer`.
- **Edit:** [FocusOverlay.java](file:///c:/Users/Merga/YegnaBirr_app/app/src/main/java/et/yegnabirr/FocusOverlay.java) — optional distinct subtle visual state for *focusing / verifying* vs *confirmed* (green).
- **Edit:** [values/strings.xml](file:///c:/Users/Merga/YegnaBirr_app/app/src/main/res/values/strings.xml) & [values-am/strings.xml](file:///c:/Users/Merga/YegnaBirr_app/app/src/main/res/values-am/strings.xml) — add `"Focusing…"` / `"Checking number…"` strings in English & Amharic.
- **Optional (Phase 3):** Updated quantized `note.tflite` + `app/libs/` additions (if Option B OCR or GPU delegate is chosen) + `build-windows.ps1` updates.

---

## 4. Verification & Tuning Plan

1. **Before/after benchmark logging (debug flag on device):** Record `preprocessMs`, `detectMs`, `blurScore`, `cornerMs`, `top1`, `top2`, `margin`, `votes`, and `timeToConfirmMs` on your phone.
2. **Test matrix (all 5 notes: `5, 10, 50, 100, 200`):**
   - **Cold camera open:** Hold a note immediately on launch → confirm **zero** premature wrong announcements before autofocus settles.
   - **Color-confusion stress test:** Test warm/yellow indoor lighting, dim light, shadows, and bright glare — verify corner numeral prevents `50↔100`, `10↔200`, `5↔10` flips.
   - **Orientation test:** Front and back of every note at `0°`, `90°`, `180°`, `270°` (including portrait-held notes like your `50 birr` screenshot).
   - **Partial/occluded test:** Cover one corner, cover all corners, hold folded/far notes → confirm safe fallback behavior (Hybrid vs Strict mode).
   - **Performance test:** Verify smoother preview, faster `አማ` ↔ `EN` toggle (no 98.8 MB reload freeze), lower phone heat over 2 minutes of continuous scanning, and instant audio feedback.

---

## 5. Decisions Needed Before Coding

Please review and confirm your choices so I can begin implementing:

1. **Corner-numeral verifier backend (Phase 2):**
   - **Option A:** Dedicated tiny TFLite corner-numeral classifier *(do you still have access to the `/content/Ethiopian-Birr-Detection-1` dataset or can we collect corner crops?)* — smallest, fastest, most accurate, zero new dependencies.
   - **Option B:** Bundled offline **ML Kit Text Recognition** (or Tesseract) — works immediately with no training dataset, larger APK (~10–20 MB), requires Gradle/dependency integration.
   - **Start with Phase 1 right now** (warmup + blur gate + margin + multi-frame voting + speedups), then add Phase 2 once you choose Option A or B?
2. **Unreadable-corner behavior:**
   - **Hybrid *(Recommended)*:** Prefer corner confirmation, fall back to stricter YOLO (`≥ 0.78`, `margin ≥ 0.25`, `4/5` sharp frames) when corners are covered/hidden.
   - **Strict:** Never speak a banknote until at least one corner numeral matches.
3. **Model quantization (Phase 3):**
   - Do you still have the original Ultralytics `.pt` weights (to export `float16` or `int8` for a 2×–4× speed boost & smaller APK), or should we keep the current `98.8 MB` `note.tflite` for now?
