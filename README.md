# YegnaBirr (የኛብር)

An on-device Android banknote reader. It uses the rear camera and a TensorFlow Lite model to identify Ethiopian birr denominations and read stable results aloud in English or Amharic. It does not authenticate banknotes.

## How it works

- `MainActivity.java` inflates the Midnight Navy & Warm Gold layout (`res/layout/activity_main.xml`), opens the camera with continuous autofocus when supported, handles tap-to-focus, manages language switching (`EN` / `አማ`), and drives spoken results and positioning guidance.
- `Detector.java` rotates and letterboxes NV21 frames, converts them to RGB, runs the model, and decodes the strongest box. A confident result immediately updates the bottom value and triggers speech.
- `FocusOverlay.java` draws the detection box and horizontal focus line over the preview with a localized unit label (`birr` / `ብር`). A green box shows a confident detection and an amber box shows a tentative one.
- `labels.txt` maps model class indices to denominations. The app reads the localized label for each stable result, including 10 birr. **Repeat value** (`እንደገና አንብብ`) reads it again. **Sound on/off** (`ድምፅ በርቷል` / `ድምፅ ጠፍቷል`) controls automatic speech and guidance.

## Logo & branding assets

- Launcher adaptive icons live in `app/src/main/res/mipmap-anydpi-v26/ic_launcher.xml` and `ic_launcher_round.xml`, using:
  - `res/drawable/ic_launcher_bg.xml` (Midnight Navy gradient background)
  - `res/drawable/ic_launcher_foreground.xml` (Warm Gold banknote + voice wave vector within the 66×66 dp adaptive safe zone)
  - `res/drawable/ic_launcher_monochrome.xml` (Android 13+ themed icon silhouette)
- In-app header logo: `res/drawable/ic_brand_logo.xml`.
- Android 12+ splash screen: `res/values-v31/styles.xml`.

## Languages (English & Amharic)

- UI strings live in `app/src/main/res/values/strings.xml` (English) and `app/src/main/res/values-am/strings.xml` (Amharic).
- First launch follows the device locale (`am` if Amharic, otherwise `en`).
- Tap the **አማ / EN** button in the top-right header bar to switch languages anytime.
  - On **Android 13+ (API 33+)**, the toggle updates the system per-app language via `LocaleManager` and matches `res/xml/locales_config.xml` (also configurable in **Settings → Apps → YegnaBirr → Language**).
  - On **Android 8–12 (API 26–32)**, the preference is persisted in `SharedPreferences` and applied immediately without restarting the camera.
- Offline voice audio is bundled in `app/src/main/res/raw/` (13 Amharic clips with `am-ET-MekdesNeural` and 13 English clips with `en-US-JennyNeural`, ~404 KB total). Switching between **አማ** and **EN** immediately switches both on-screen text and spoken audio with zero dependence on device TTS voice packs. Android `TextToSpeech` is retained only as a fallback for any unexpected label outside `5, 10, 50, 100, 200`.

## Required model

The model is excluded by `.gitignore`. If it is missing from your local checkout, copy the original to `app/src/main/assets/note.tflite` before building. The model must accept float32 RGB input shaped `[1, 512, 512, 3]` and produce float32 output shaped `[1, 9, 5376]` with center-x, center-y, width, height and five class scores. Box decoding assumes YOLO center-based coordinates.

The class order `10, 100, 200, 5, 50` was verified directly against `note.tflite`'s embedded `metadata.json` (`Ethiopian-Birr-Detection-1/data.yaml`).

## Build and use

Use Android Studio with JDK 17 and Android SDK 35, or run the Windows build with JDK 17 on PATH and Android Build Tools 35.0.0 installed.

```powershell
.\build-windows.ps1
```

Pass `-Sdk <path>` if the SDK is not in the default location or `ANDROID_HOME`. `build-windows.ps1` compiles resources with `aapt2`, generates `R.java` into `build/gen`, compiles Java 8 bytecode with UTF-8 encoding, dexes, aligns, signs, and verifies `build/YegnaBirr-debug.apk`. Configure a release signing key for distribution.

Install the APK on Android 8.0 or later, grant camera permission, and hold one full note in good light. Test each denomination, camera focus, language switching, and speech on a physical phone before relying on the result.

The TensorFlow Lite 2.16.1 Android runtime archives are included in `app/libs`. The camera and speech paths require device testing.
