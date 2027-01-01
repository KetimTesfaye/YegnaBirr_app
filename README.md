# YegnaBirr (የኛብር)

An on-device Android banknote reader. It uses the rear camera and a TensorFlow Lite YOLO model to identify Ethiopian birr denominations (`5`, `10`, `50`, `100`, `200`) and read stable results aloud in English or Amharic. It does not authenticate banknotes.

## How it works

- `MainActivity.java` inflates the Midnight Navy & Warm Gold layout (`res/layout/activity_main.xml`), uses the nearest `640×480` preview for fast low-latency inference, manages continuous autofocus and tap-to-focus, enforces a brief camera warmup/AF settling gate, combines detection + sharpness + multi-frame voting, switches language (`EN` / `አማ`), and plays offline voice clips (`SoundPool` + `MediaPlayer`).
- `Detector.java` rotates and letterboxes NV21 frames into full-range RGB (`[1, 512, 512, 3]`), tries the TFLite FP16 GPU delegate with shader caching and falls back automatically to multi-threaded CPU XNNPACK on incompatible drivers. Computes per-class scores, runner-up margin (`top1 - top2`), pixel aspect ratio, and calls `FrameQuality`.
- `FrameQuality.java` measures strided Laplacian sharpness and mean luminance directly on the raw NV21 `Y` plane inside the detected box to reject blurry or badly exposed frames.
- `VoteTracker.java` requires fast multi-frame consensus (`2` sharp agreeing frames to confirm; `3` frames with stricter score/margin to switch) to prevent single-frame glitches and flickering.
- `FocusOverlay.java` draws the detection box and horizontal focus line with a localized unit label (`birr` / `ብር`). Green appears only once a result is locked; amber shows while focusing, positioning, or verifying.

## Logo & branding assets

- Launcher adaptive icons live in `app/src/main/res/mipmap-anydpi-v26/ic_launcher.xml` and `ic_launcher_round.xml`, using:
  - `res/drawable/ic_launcher_bg.xml` (Midnight Navy gradient background)
  - `res/drawable/ic_launcher_foreground.xml` (Warm Gold banknote + voice wave vector within the 66×66 dp adaptive safe zone)
  - `res/drawable/ic_launcher_monochrome.xml` (Android 13+ themed icon silhouette)
- In-app header logo: `res/drawable/ic_brand_logo.xml`.
- Android 12+ splash screen: `res/values-v31/styles.xml`.

## Languages & offline voice audio

- UI strings live in `app/src/main/res/values/strings.xml` (English) and `app/src/main/res/values-am/strings.xml` (Amharic).
- First launch follows the device locale (`am` if Amharic, otherwise `en`).
- Tap **አማ / EN** in the top-right header bar to switch both on-screen text and spoken audio anytime.
  - On **Android 13+ (API 33+)**, the toggle updates the system per-app language via `LocaleManager` and matches `res/xml/locales_config.xml` (the loaded model is retained across recreation so switching stays fast).
  - On **Android 8–12 (API 26–32)**, the preference is persisted in `SharedPreferences` and applied immediately without restarting the camera.
- Offline voice audio is bundled in `app/src/main/res/raw/` (13 Amharic clips with `am-ET-MekdesNeural` and 13 English clips with `en-US-JennyNeural`, ~404 KB total). Android `TextToSpeech` is retained only as a fallback for unexpected labels outside `5, 10, 50, 100, 200`.

## Required model & libraries

The banknote model is excluded by `.gitignore`. Copy it to `app/src/main/assets/note.tflite` before building (`[1, 512, 512, 3]` float32 RGB → `[1, 9, 5376]` float32). The class order `10, 100, 200, 5, 50` in `labels.txt` matches `note.tflite`'s embedded `metadata.json` (`Ethiopian-Birr-Detection-1/data.yaml`).

Bundled dependencies in `app/libs/` (ARM ABIs `arm64-v8a` and `armeabi-v7a` packaged):
- `tensorflow-lite-2.16.1.aar` & `tensorflow-lite-api-2.16.1.aar`
- `tensorflow-lite-gpu-2.16.1.aar` & `tensorflow-lite-gpu-api-2.16.1.aar` (optional GPU delegate with shader cache & CPU fallback)

## Build and debug

Use Android Studio with JDK 17 and Android SDK 35, or run the Windows build script with JDK 17 on PATH and Android Build Tools 35.0.0 installed:

```powershell
.\build-windows.ps1
```

Pass `-Sdk <path>` if the SDK is not in the default location or `ANDROID_HOME`. `build-windows.ps1` extracts ARM libs, compiles resources, generates `R.java`, compiles Java 8 UTF-8 bytecode, dexes, aligns, signs, and verifies `build/YegnaBirr-debug.apk`. Configure a release signing key for store distribution.

To inspect live GPU/CPU backend, scores, margins, sharpness, and latencies on a connected device:

```powershell
adb shell setprop log.tag.YegnaBirr DEBUG
```
