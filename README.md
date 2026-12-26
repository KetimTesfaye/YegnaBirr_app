YegnaBirr

An Android banknote reader using the supplied TensorFlow Lite model. The rear camera opens when the app starts and asks for camera permission. A stable detection displays the value in birr and reads it aloud. Use **Repeat value** to hear it again and **Sound on/off** to control automatic speech.

Install

Install the accompanying debug APK on an Android phone running Android 8.0 or later. If Android prompts you, allow the app used to open the APK to install unknown apps. Grant camera permission when the app opens.

The app tries the device's Amharic text-to-speech voice first, then US English. Install or enable a compatible voice in Android's text-to-speech settings if speech is unavailable. Offline speech depends on the installed voice. The app processes camera frames on the device.

Use and verify

Hold one banknote in good light with the full note visible. The app samples the live camera stream and waits for three consistent detections before displaying and speaking a value. It clears the value after the note is absent. Test each denomination on your own phone before relying on the result. This is a denomination detector and does not authenticate notes.

Model and labels

The bundled model is the supplied `note.tflite`, unchanged. It accepts float32 RGB images shaped `[1, 512, 512, 3]` and returns `[1, 9, 5376]`. The app rotates and letterboxes camera frames, normalizes RGB values, and selects the strongest class score above 0.60.

The model did not include a class-name file. Tests with banknote images in the supplied PDF supported the following inferred index order: 10, 100, 200, 5, 50. The 10, 200, 5 and 50 indices matched the example images. The remaining 100 index was inferred by elimination. Confirm the order against the original training `data.yaml` before deployment. To change it, edit `app/src/main/assets/labels.txt` with one value per line in model class-index order and rebuild.

Build from source

Open this folder in Android Studio with JDK 17, Android SDK 35 and a compatible Gradle installation, or build on Windows with JDK 17 on PATH, Android SDK Platform 35 and Build Tools 35.0.0:

```powershell
.\build-windows.ps1
```

The script uses `ANDROID_HOME` or the default local Android SDK location. Pass `-Sdk <path>` if needed. It creates `build/YegnaBirr-debug.apk` and a local debug signing key. The included TensorFlow Lite 2.16.1 Android runtime archives are in `app/libs`. For distribution, configure your own release signing key.

Verification

The model ran successfully in a desktop LiteRT test on a zero image and on sample images extracted from the supplied PDF. The debug APK was built and its signature verified. A physical Android camera and device speech playback were not tested in this environment.
