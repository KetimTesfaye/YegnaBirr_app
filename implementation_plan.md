# YegnaBirr — Implementation Plan: App Logo & Full Amharic Language Support

> Status: **Draft (awaiting confirmation on open decisions before editing code)**
> Scope: Repository audit, application logo (launcher + in-app branding + splash), full Amharic (`am`) localization alongside English (`en`), UI theme reconciliation, and build script alignment.

---

## 1. Repository Audit Summary

### 1.1 Project Overview
**YegnaBirr** (`et.yegnabirr`) is a minimal, zero-AndroidX, pure Java 8 Android app (`minSdk 26`, `targetSdk 35`, `compileSdk 35`) that identifies Ethiopian birr banknotes (5, 10, 50, 100, 200) on-device using the rear camera and a TensorFlow Lite YOLO model, and speaks the result and positioning guidance aloud via Android `TextToSpeech`. It has **no external UI libraries** (only `tensorflow-lite-2.16.1.aar` and `tensorflow-lite-api-2.16.1.aar`).

### 1.2 File-by-File Inventory

| File | Status | Responsibility |
| :--- | :--- | :--- |
| [AndroidManifest.xml](file:///c:/Users/Merga/YegnaBirr_app/app/src/main/AndroidManifest.xml) | Committed | Declares `CAMERA` permission, `TTS_SERVICE` query intent, app icon/label/theme, portrait-locked `.MainActivity`. |
| [MainActivity.java](file:///c:/Users/Merga/YegnaBirr_app/app/src/main/java/et/yegnabirr/MainActivity.java) | Modified (uncommitted) | Builds UI **programmatically** (`buildUi()`, teal theme `#102C29`), manages legacy `Camera` preview + continuous autofocus + tap-to-focus, dispatches frames to `Detector` on a single background thread, updates `FocusOverlay`, drives `TextToSpeech` (tries `am-ET` then `en-US`), speaks denomination + 8 positioning cues with cooldowns (4.5 s global / 12 s per cue). |
| [Detector.java](file:///c:/Users/Merga/YegnaBirr_app/app/src/main/java/et/yegnabirr/Detector.java) | Modified (uncommitted) | Loads `labels.txt` and memory-mapped `note.tflite` (`[1,512,512,3]` float32 RGB → `[1,9,5376]` float32). Caches upright rotation + letterbox coordinate map (padding `114/255`), converts NV21→RGB, decodes top YOLO anchor above `GUIDE_THRESHOLD = 0.38f` (`confirmed()` at `THRESHOLD = 0.60f`), handles normalized or pixel coordinates. |
| [FocusOverlay.java](file:///c:/Users/Merga/YegnaBirr_app/app/src/main/java/et/yegnabirr/FocusOverlay.java) | Untracked | Draws center-cropped bounding box (green `#54F5B2` confirmed, amber `#FFCE65` tentative), horizontal focus line, and hardcoded `detection.label + " birr"` tag. |
| [labels.txt](file:///c:/Users/Merga/YegnaBirr_app/app/src/main/assets/labels.txt) | Committed | Class-index order: `10`, `100`, `200`, `5`, `50` (note: README flags `100` was inferred by elimination — verify against training `data.yaml`). |
| `app/src/main/assets/note.tflite` | Gitignored (present locally, 103.6 MB) | Banknote detection TFLite model. |
| [activity_main.xml](file:///c:/Users/Merga/YegnaBirr_app/app/src/main/res/layout/activity_main.xml) | Committed (**unused**) | Midnight Navy & Warm Gold XML layout added in `0e26c84`; never inflated by `MainActivity.java`. Missing `FocusOverlay`, logo, and language toggle; contains hardcoded English strings. |
| [colors.xml](file:///c:/Users/Merga/YegnaBirr_app/app/src/main/res/values/colors.xml) | Committed (**unused**) | Midnight Navy (`#070D16`, `#0B192C`, `#12263F`) & Warm Gold (`#D4AF37`, `#F3E5AB`) palette. |
| [styles.xml](file:///c:/Users/Merga/YegnaBirr_app/app/src/main/res/values/styles.xml) | Committed (**unused**) | `Theme.YegnaBirr` (based on `Theme.DeviceDefault.NoActionBar`). Manifest still uses `Theme.Material.Light.NoActionBar`. |
| [btn_accent.xml](file:///c:/Users/Merga/YegnaBirr_app/app/src/main/res/drawable/btn_accent.xml) | Committed (**unused**) | Gold rounded button (`#D4AF37`, `14dp` radius). |
| [btn_light.xml](file:///c:/Users/Merga/YegnaBirr_app/app/src/main/res/drawable/btn_light.xml) | Committed (**unused**) | Light rounded button (`#F8FAFC`, `14dp` radius). |
| [ic_launcher.xml](file:///c:/Users/Merga/YegnaBirr_app/app/src/main/res/drawable/ic_launcher.xml) | Committed (**BROKEN**) | Self-referencing `<adaptive-icon>` whose `<foreground>` points to `@drawable/ic_launcher` (infinite recursion). Commit `0e26c84` overwrote the original banknote+speaker vector. |
| [ic_launcher_bg.xml](file:///c:/Users/Merga/YegnaBirr_app/app/src/main/res/drawable/ic_launcher_bg.xml) | Committed | Solid `#0B192C` adaptive-icon background layer. |
| [mipmap-anydpi-v26/ic_launcher.xml](file:///c:/Users/Merga/YegnaBirr_app/app/src/main/res/mipmap-anydpi-v26/ic_launcher.xml) | Committed (**broken ref**) | Points `<foreground>` to the recursive `@drawable/ic_launcher`. |
| [mipmap-anydpi-v26/ic_launcher_round.xml](file:///c:/Users/Merga/YegnaBirr_app/app/src/main/res/mipmap-anydpi-v26/ic_launcher_round.xml) | Committed (**broken ref**) | Same broken `<foreground>` reference. |
| [build-windows.ps1](file:///c:/Users/Merga/YegnaBirr_app/build-windows.ps1) | Modified (uncommitted) | Manual Windows build (`aapt2` → `javac` → `d8` → `zipalign` → `apksigner`). Checks `note.tflite` exists. **Gap:** `aapt2 link` does not pass `--java` to generate `R.java`. |
| [app/build.gradle](file:///c:/Users/Merga/YegnaBirr_app/app/build.gradle) | Modified (uncommitted) | Gradle module build with `checkBanknoteModel` preBuild task. |
| [build.gradle](file:///c:/Users/Merga/YegnaBirr_app/build.gradle), [settings.gradle](file:///c:/Users/Merga/YegnaBirr_app/settings.gradle) | Committed | Root Gradle 8.11.1 setup for `:app`. |
| [README.md](file:///c:/Users/Merga/YegnaBirr_app/README.md) | Modified (uncommitted) | Project documentation, model spec, build steps. |
| [TENSORFLOW-LICENSE.txt](file:///c:/Users/Merga/YegnaBirr_app/TENSORFLOW-LICENSE.txt), [.gitignore](file:///c:/Users/Merga/YegnaBirr_app/.gitignore) | Committed | Apache 2.0 license for TFLite; ignores build artifacts and `*.tflite`. |

### 1.3 Critical Issues Found During Scan

1. **Infinite-recursion launcher icon (`ic_launcher.xml`):**
   - `app/src/main/res/drawable/ic_launcher.xml` defines `<adaptive-icon>` with `foreground="@drawable/ic_launcher"` — referencing itself.
   - Both `mipmap-anydpi-v26/ic_launcher.xml` and `ic_launcher_round.xml` also point their `<foreground>` to `@drawable/ic_launcher`.
   - `AndroidManifest.xml` points to `@drawable/ic_launcher` instead of `@mipmap/ic_launcher` and omits `android:roundIcon`.
   - `<adaptive-icon>` XML belongs in `res/mipmap-anydpi-v26/`, never `res/drawable/`.
2. **Disconnected UI / theme layers:**
   - Commit `0e26c84` added the Midnight Navy & Warm Gold XML layout and resources, while uncommitted edits to `MainActivity.java` kept the programmatic `#102C29` teal UI and never referenced any XML layout, color, style, or drawable.
3. **Partial / speech-only Amharic support:**
   - No `res/values/strings.xml` or `res/values-am/strings.xml` exist.
   - `guide()` passes Amharic text to TTS only, while `setStatus(english)` always displays English.
   - `FocusOverlay.java` hardcodes `detection.label + " birr"`.
   - `amharic` is coupled strictly to whether `am-ET` TTS voice data is installed — users cannot choose Amharic UI independently, switch languages in-app, or see Amharic labels if the TTS voice pack is missing.
4. **Missing `R.java` generation in `build-windows.ps1`:**
   - Because Java code did not previously reference `R.*`, `aapt2 link` omitted `--java`. Adding string/layout/drawable references requires generating `R.java` and passing it to `javac`.
5. **No Android 13+ `localeConfig` or accessibility descriptions:**
   - No `res/xml/locales_config.xml` and no localized `contentDescription` on UI elements.

---

## 2. Target Architecture

```mermaid
flowchart TD
    subgraph Assets["Brand & Icon Assets"]
        FG["drawable/ic_launcher_foreground.xml (or PNG)"]
        BG["drawable/ic_launcher_bg.xml"]
        MONO["drawable/ic_launcher_monochrome.xml"]
        LOGO["drawable/ic_brand_logo.xml (or drawable-nodpi PNG)"]
        MIP["mipmap-anydpi-v26/ic_launcher.xml & ic_launcher_round.xml"]
        BG --> MIP
        FG --> MIP
        MONO --> MIP
    end

    subgraph L10n["Localization Resources"]
        EN["values/strings.xml (English default)"]
        AM["values-am/strings.xml (Amharic / አማርኛ)"]
        LC["xml/locales_config.xml (en, am)"]
    end

    subgraph App["Runtime (Java 8, no AndroidX)"]
        PREF["SharedPreferences (en / am / system)"]
        CTX["Localized Context (createConfigurationContext)"]
        UI["MainActivity + activity_main.xml (Logo + Title + Lang Toggle)"]
        OV["FocusOverlay (localized birr/ብር badge)"]
        TTS["TextToSpeech (am-ET -> am -> en-US fallback)"]
        DET["Detector (unchanged: labels.txt + note.tflite)"]
    end

    MIP --> MAN["AndroidManifest.xml"]
    LC --> MAN
    EN --> CTX
    AM --> CTX
    PREF --> CTX
    CTX --> UI
    CTX --> OV
    LOGO --> UI
    PREF --> TTS
    DET --> UI
    DET --> OV
```

> **Note:** `Detector.java`, `labels.txt`, and `note.tflite` remain **unchanged** — model class keys (`5`, `10`, `50`, `100`, `200`) stay language-independent and are mapped to display/speech strings in resources.

---

## 3. Decisions Needed Before Implementation

Please confirm these three choices (recommended defaults listed first):

1. **Logo asset source:**
   - **Option A (Recommended until brand PNG is supplied):** Create a clean vector logo in the Midnight Navy (`#0B192C`) & Warm Gold (`#D4AF37`) palette (refined banknote + sound wave motif inspired by the pre-`0e26c84` vector) for `ic_launcher_foreground.xml`, `ic_launcher_monochrome.xml`, and `ic_brand_logo.xml`.
   - **Option B (User-supplied artwork):** Provide a high-res square logo file (`1024×1024` transparent PNG or SVG) — we will place it in `drawable-nodpi/` (or vector XML) with safe-zone padding and generate `mipmap-mdpi`…`xxxhdpi` assets plus adaptive icon layers.
2. **UI theme to standardize on:**
   - **Option A (Recommended):** Wire `MainActivity.java` to `res/layout/activity_main.xml` and `@style/Theme.YegnaBirr` (Midnight Navy & Warm Gold from commit `0e26c84`), preserving every uncommitted functional enhancement (autofocus, tap-to-focus, `FocusOverlay`, detection timing), and add the in-app logo + language toggle.
   - **Option B:** Keep `MainActivity.java`'s current programmatic `#102C29` teal UI, add logo + language toggle + string resources there, and delete the unused XML theme files.
3. **Default language behavior:**
   - **Option A (Recommended):** Follow device locale on first launch (`am` if phone is Amharic, else `en`), with a persistent in-app toggle (`አማ` / `EN`) overriding it and syncing with Android 13+ `LocaleManager`.
   - **Option B:** Default to Amharic (`am`) on first launch regardless of device locale, with an in-app toggle to English (`en`).

---

## 4. Phase 1 — Fix & Add the Application Logo

### 4.1 Remove the broken recursive icon
- **Delete** `app/src/main/res/drawable/ic_launcher.xml` (eliminates the self-reference bug and moves `<adaptive-icon>` strictly to `mipmap-anydpi-v26/`).

### 4.2 Create proper adaptive icon & brand logo assets
- **`app/src/main/res/drawable/ic_launcher_bg.xml`**: Keep solid `#0B192C` (or add a subtle navy gradient if desired for Option A).
- **`app/src/main/res/drawable/ic_launcher_foreground.xml`**: `108dp × 108dp` vector (or padded PNG). Keep **all visible logo elements inside the centered `66dp × 66dp` safe zone** (minimum `21dp` margin per side) so circle, squircle, and teardrop launcher masks never clip it.
- **`app/src/main/res/drawable/ic_launcher_monochrome.xml`**: Single-color `#FFFFFF` silhouette version (same `66dp` safe zone) for Android 13+ themed launcher icons.
- **`app/src/main/res/drawable/ic_brand_logo.xml`** (or `res/drawable-nodpi/ic_brand_logo.png`): Tightly cropped mark (no excessive adaptive-icon padding) for crisp in-app rendering at `28–36dp`.
- *(If Option B with raster PNG is chosen)*: Also generate crisp legacy/density PNGs under `mipmap-{mdpi,hdpi,xhdpi,xxhdpi,xxxhdpi}/ic_launcher.png` (`48`, `72`, `96`, `144`, `192` px) so older launchers and APK preview tools render cleanly.
- **Update** [mipmap-anydpi-v26/ic_launcher.xml](file:///c:/Users/Merga/YegnaBirr_app/app/src/main/res/mipmap-anydpi-v26/ic_launcher.xml) and [mipmap-anydpi-v26/ic_launcher_round.xml](file:///c:/Users/Merga/YegnaBirr_app/app/src/main/res/mipmap-anydpi-v26/ic_launcher_round.xml):
  ```xml
  <?xml version="1.0" encoding="utf-8"?>
  <adaptive-icon xmlns:android="http://schemas.android.com/apk/res/android">
      <background android:drawable="@drawable/ic_launcher_bg" />
      <foreground android:drawable="@drawable/ic_launcher_foreground" />
      <monochrome android:drawable="@drawable/ic_launcher_monochrome" />
  </adaptive-icon>
  ```

### 4.3 Wire launcher icon & Android 12+ splash screen
- In [AndroidManifest.xml](file:///c:/Users/Merga/YegnaBirr_app/app/src/main/AndroidManifest.xml):
  - Replace `android:icon="@drawable/ic_launcher"` with `android:icon="@mipmap/ic_launcher"`.
  - Add `android:roundIcon="@mipmap/ic_launcher_round"`.
  - Apply `android:theme="@style/Theme.YegnaBirr"` (assuming UI unification Option A).
- Add **`app/src/main/res/values-v31/styles.xml`** inheriting `Theme.YegnaBirr` with:
  - `android:windowSplashScreenBackground` → `@color/yb_navy`
  - `android:windowSplashScreenAnimatedIcon` → `@drawable/ic_launcher_foreground` (or `@mipmap/ic_launcher` on pre-scaled assets)
  - Avoids jarring white flash/generic icon on Android 12–15 launch.

### 4.4 Add in-app logo to the UI header
- In [activity_main.xml](file:///c:/Users/Merga/YegnaBirr_app/app/src/main/res/layout/activity_main.xml) (header overlay bar) — or in `buildUi()` if Option B:
  - Add an `ImageView` (`id/appLogo`, `32dp × 32dp`, `layout_marginEnd="10dp"`, `scaleType="fitCenter"`, `src="@drawable/ic_brand_logo"`, `contentDescription="@string/cd_app_logo"`) immediately left of `title`.
  - Place the compact language toggle button on the right side of the header bar (alongside or replacing the `privacyBadge` — keep header uncrowded at `320dp–360dp` narrow phone widths).

---

## 5. Phase 2 — Full Amharic (`am`) Localization & Language Switcher

### 5.1 Create localized string resources
Create:
- **`app/src/main/res/values/strings.xml`** (English — default fallback)
- **`app/src/main/res/values-am/strings.xml`** (Amharic — Ge'ez script, LTR)

Proposed complete string table (covering **100%** of strings across manifest, layout, `MainActivity`, and `FocusOverlay`):

| Key | English (`values/strings.xml`) | Amharic (`values-am/strings.xml`) |
| :--- | :--- | :--- |
| `app_name` | `YegnaBirr` | `የኛብር` |
| `privacy_badge` | `Offline · No Save` | `ያለ ኢንተርኔት · አይቀመጥም` |
| `value_empty` | `— birr` | `— ብር` |
| `value_format` | `%1$s birr` | `%1$s ብር` |
| `status_loading_model` | `Loading model…` | `ሞዴሉ እየተጫነ ነው…` |
| `status_ready` | `Point the camera at a banknote` | `ካሜራውን ወደ ገንዘቡ ያመልክቱ` |
| `status_detected` | `Banknote detected` | `ገንዘቡ ተለይቷል` |
| `status_model_error` | `Model could not be loaded: %1$s` | `ሞዴሉን መጫን አልተቻለም፦ %1$s` |
| `status_camera_permission` | `Camera permission is required. Enable it in Settings.` | `የካሜራ ፈቃድ ያስፈልጋል። በቅንብሮች ውስጥ ያብሩት።` |
| `status_no_rear_camera` | `No rear camera` | `የኋላ ካሜራ የለም` |
| `status_camera_unavailable` | `Camera unavailable: %1$s` | `ካሜራው አይገኝም፦ %1$s` |
| `status_detection_error` | `Detection error: %1$s` | `የመለየት ስህተት፦ %1$s` |
| `btn_repeat` | `Repeat value` | `እንደገና አንብብ` |
| `btn_sound_on` | `Sound on` | `ድምፅ በርቷል` |
| `btn_sound_off` | `Sound off` | `ድምፅ ጠፍቷል` |
| `btn_speech_unavailable` | `Speech unavailable` | `ድምፅ አይገኝም` |
| `btn_lang_switch` | `አማ` | `EN` |
| `cd_lang_switch` | `Switch language to Amharic` | `ቋንቋውን ወደ እንግሊዝኛ ቀይር` |
| `cd_app_logo` | `YegnaBirr logo` | `የኛብር አርማ` |
| `cd_camera_preview` | `Camera preview. Tap to focus.` | `የካሜራ እይታ። ለማተኮር ይንኩ።` |
| `tts_missing_amharic` | `Amharic voice is not installed. Speaking in English.` | `የአማርኛ ድምፅ አልተጫነም፤ በእንግሊዝኛ ይነበባል።` |
| `guide_place` | `Put your note under the camera.` | `ገንዘቡን ከካሜራው ስር ያስቀምጡ።` |
| `guide_right` | `Put your note under the camera, a little to the right.` | `ገንዘቡን ከካሜራው ስር ትንሽ ወደ ቀኝ ያንቀሳቅሱ።` |
| `guide_left` | `Move your note a little to the left.` | `ገንዘቡን ትንሽ ወደ ግራ ያንቀሳቅሱ።` |
| `guide_down` | `Move your note a little down.` | `ገንዘቡን ትንሽ ወደ ታች ያንቀሳቅሱ።` |
| `guide_up` | `Move your note a little up.` | `ገንዘቡን ትንሽ ወደ ላይ ያንቀሳቅሱ።` |
| `guide_back` | `Move the note a little farther from the camera.` | `ገንዘቡን ከካሜራው ትንሽ ያርቁ።` |
| `guide_closer` | `Move the note a little closer to the camera.` | `ገንዘቡን ወደ ካሜራው ትንሽ ያቅርቡ።` |
| `guide_hold` | `Hold the note steady.` | `ገንዘቡን ሳያንቀሳቅሱ ይያዙ።` |
| `speak_5` | `5 birr` | `አምስት ብር` |
| `speak_10` | `10 birr` | `አስር ብር` |
| `speak_50` | `50 birr` | `ሃምሳ ብር` |
| `speak_100` | `100 birr` | `አንድ መቶ ብር` |
| `speak_200` | `200 birr` | `ሁለት መቶ ብር` |
| `speak_default` | `%1$s birr` | `%1$s ብር` |

> **Review note:** Verify `አስር` vs `አሥር` and `ሃምሳ` vs `ኃምሳ` against actual Google TTS `am-ET` pronunciation on a device — keep whichever the voice reads most naturally.

### 5.2 Add Android 13+ per-app locale configuration
- Create **`app/src/main/res/xml/locales_config.xml`**:
  ```xml
  <?xml version="1.0" encoding="utf-8"?>
  <locale-config xmlns:android="http://schemas.android.com/apk/res/android">
      <locale android:name="en" />
      <locale android:name="am" />
  </locale-config>
  ```
- Reference it in `AndroidManifest.xml`:
  - `android:label="@string/app_name"`
  - `android:localeConfig="@xml/locales_config"` (API 33+; safely ignored on API 26–32).
- This lets Android 13+ users also pick `አማርኛ` or `English` in **Settings → Apps → YegnaBirr → Language**, which automatically updates the launcher label (`የኛብር` / `YegnaBirr`).

### 5.3 Decouple display language from TTS availability (no AndroidX)
Because the project uses pure `android.app.Activity` + Java 8 (no `AppCompatDelegate`, no `Locale.of()`):
- Persist language preference (`"en"` / `"am"`, or absent = follow system locale) in `SharedPreferences("yegnabirr_prefs", MODE_PRIVATE)`.
- Build a helper `localizedContext(String tag)` using `Configuration` + `setLocale(new Locale(tag))` + `createConfigurationContext(config)`.
  - Note: use `new Locale("am", "ET")` for TTS (Java 8 compatible; avoids `Locale.of()` which requires newer SDKs).
- On toggle tap:
  1. Toggle `selectedLang` between `"en"` and `"am"`, save to `SharedPreferences`.
  2. On API 33+, optionally sync `LocaleManager.setApplicationLocales(LocaleList.forLanguageTags(selectedLang))` — OR apply in-place via `localizedContext` so switching languages during active scanning does **not** blink/reopen the camera.
     - *Trade-off to keep clean:* In-place refresh updates every view, `FocusOverlay`, and TTS instantly with zero camera restart; syncing `LocaleManager` on API 33+ triggers an activity recreation to keep System Settings & launcher icon label synchronized (we should pick one clean flow: call `LocaleManager` on API 33+ if keeping OS Settings in sync is a priority, and `recreate()` or in-place refresh on API 26–32).
  3. Refresh all visible text immediately using `localizedCtx.getString(...)` (including tracking `lastStatusKey` / `lastStatusArg` so even error, loading, ready, detected, and guidance messages translate instantly on toggle without waiting for the next frame).
  4. Reconfigure TTS voice for the newly selected language (see 5.4).
  5. Announce the switch briefly or re-speak `current` if a note is currently confirmed and sound is enabled.

### 5.4 Upgrade `TextToSpeech` selection & fallback
- Split the old single `amharic` boolean into:
  - `selectedLang` (`"am"` or `"en"`) — controls **all UI text** and **preferred TTS language**.
  - `ttsLang` (`"am"` or `"en"` or `null`) — tracks the **actual active TTS voice**.
- In `configureTtsLocale()`:
  - If `selectedLang` is `"am"`:
    1. Try `new Locale("am", "ET")`.
    2. If unavailable, try `new Locale("am")`.
    3. If both unavailable, fall back to `Locale.US`, mark `ttsLang = "en"`, keep **UI in Amharic**, and surface a non-blocking hint (`R.string.tts_missing_amharic`) — optionally offering a tap action to launch `TextToSpeech.Engine.ACTION_INSTALL_TTS_DATA` if an installer activity resolves.
  - If `selectedLang` is `"en"`:
    - Try `Locale.US`; if unavailable, fall back to `Locale.getDefault()` if English or disable speech cleanly.
- In `say(String number, boolean manual)`:
  - Choose spoken string from `localizedContext(ttsLang)` (`speak_5` … `speak_200`, `speak_default`) so spoken language **always matches the active TTS voice** (never feeding Ethiopic text to an English TTS voice!).
- In `guide(int stringResId, String key, long now)`:
  - Always display `localizedCtx.getString(stringResId)` on screen in `status`.
  - Speak `ttsCtx.getString(stringResId)` so audio matches the active TTS voice.
  - Keep existing cooldowns (`4500 ms` global, `12000 ms` per cue key).

### 5.5 Localize `FocusOverlay.java`
- Replace hardcoded `detection.label + " birr"` ([FocusOverlay.java#L48](file:///c:/Users/Merga/YegnaBirr_app/app/src/main/java/et/yegnabirr/FocusOverlay.java#L48)) with a localized format pattern passed via `void setValueFormat(String format)` (e.g., `"%1$s birr"` / `"%1$s ብር"`), falling back to `detection.label + " " + "birr"` if unset.
- Call `String.format(Locale.US, valueFormat, detection.label)` (or `valueFormat.replace("%1$s", detection.label)` — fast, zero allocation overhead on `onDraw`) so Arabic-Indic numerals stay crisp `5`, `10`, `50`, `100`, `200` to match printed Ethiopian banknotes while the unit switches cleanly to `ብር`.

### 5.6 Layout & Ethiopic Typography Considerations
- If unifying with [activity_main.xml](file:///c:/Users/Merga/YegnaBirr_app/app/src/main/res/layout/activity_main.xml):
  - Add `FocusOverlay` directly over `SurfaceView` (`id/preview`) inside `cameraFrame`, keeping `overlay` clickable for tap-to-focus.
  - Put header overlay (with `WindowInsets` top padding on API 30+) containing: `ImageView` logo + `TextView` title + optional compact `privacyBadge` + `Button` language toggle (`@string/btn_lang_switch`).
  - Keep `bottomPanel` buttons (`btnRepeat`, `btnSound`) with `minHeight="54dp"`, `height="wrap_content"`, `maxLines="2"`, `ellipsize="end"`, and balanced horizontal padding so longer Amharic labels (`"እንደገና አንብብ"`, `"ድምፅ በርቷል"`) never clip on small screens (`320dp–360dp`).
  - Use `start`/`end` attributes consistently (note: Ethiopic / Amharic is **LTR**, not RTL, so mirroring is not triggered).
  - Verify Android system Noto Sans Ethiopic fallback renders cleanly on `TextView` and `Canvas.drawText()` inside `FocusOverlay` (especially bold styling on `value` and `title`).
  - Move hardcoded colors/text out of `MainActivity.java` and `activity_main.xml` into `@color/*` and `@string/*`.
  - Keep `FLAG_KEEP_SCREEN_ON`, `ACCESSIBILITY_LIVE_REGION_POLITE` on `value`, `statusBarColor`/`navigationBarColor`, and API 30+ `WindowInsets` handling (applying top inset to header bar and bottom inset to `bottomPanel` when camera fills top edge).

---

## 6. Phase 3 — Update Windows Build Script & Docs

### 6.1 Fix `build-windows.ps1` for `R.java` generation
Update [build-windows.ps1](file:///c:/Users/Merga/YegnaBirr_app/build-windows.ps1):
1. Clean & create `$build\gen` and `$build\classes` before compiling (prevents stale `R.class` or removed resource IDs from surviving across builds).
2. Add `"--java", "$build\gen"` to the `aapt2.exe link` invocation.
3. Include generated Java files under `$build\gen` in `$sources` passed to `javac`.
4. Ensure `res/xml/locales_config.xml`, `res/values-am/strings.xml`, `res/values-v31/styles.xml`, and `res/mipmap-anydpi-v26/*.xml` are compiled automatically by `aapt2 compile --dir $res`.
5. Keep `-encoding UTF-8` on `javac` and note Gradle (`app/build.gradle`) handles all of this natively without changes.

### 6.2 Update `README.md`
Document:
- Logo & adaptive icon asset locations and safe-zone guidance.
- Supported languages (English `en` & Amharic `am`), in-app switcher, Android 13+ per-app language settings, and TTS voice-pack fallback behavior (how users can install Amharic TTS data on Android).
- Note that `build-windows.ps1` now generates `R.java` via `aapt2 --java`.
- Keep existing note confirming `labels.txt` order (`100` index) against training `data.yaml`.

---

## 7. Complete File Change Checklist

- [ ] **Delete:** `app/src/main/res/drawable/ic_launcher.xml` (broken recursive icon)
- [ ] **Add:** `app/src/main/res/drawable/ic_launcher_foreground.xml` (or raster PNG per Option B)
- [ ] **Add:** `app/src/main/res/drawable/ic_launcher_monochrome.xml`
- [ ] **Add:** `app/src/main/res/drawable/ic_brand_logo.xml` (or `drawable-nodpi/ic_brand_logo.png`)
- [ ] **Edit:** `app/src/main/res/drawable/ic_launcher_bg.xml` (if Option A refines gradient/style)
- [ ] **Edit:** `app/src/main/res/mipmap-anydpi-v26/ic_launcher.xml` & `ic_launcher_round.xml`
- [ ] **Add:** `app/src/main/res/values-v31/styles.xml` (Android 12+ splash icon/background)
- [ ] **Add:** `app/src/main/res/values/strings.xml`
- [ ] **Add:** `app/src/main/res/values-am/strings.xml`
- [ ] **Add:** `app/src/main/res/xml/locales_config.xml`
- [ ] **Edit:** `app/src/main/AndroidManifest.xml` (`@mipmap/ic_launcher`, `@mipmap/ic_launcher_round`, `@string/app_name`, `@xml/locales_config`, `@style/Theme.YegnaBirr`)
- [ ] **Edit:** `app/src/main/res/layout/activity_main.xml` (logo `ImageView`, `FocusOverlay`, language toggle, `@string/*` refs, Amharic-safe button sizing)
- [ ] **Edit:** `app/src/main/java/et/yegnabirr/FocusOverlay.java` (localized unit format instead of hardcoded `" birr"`)
- [ ] **Edit:** `app/src/main/java/et/yegnabirr/MainActivity.java` (inflate unified layout, language state + persistence + toggle, decoupled UI vs TTS locale, localized `status`/`guide`/`say`/errors, accessibility descriptions)
- [ ] **Edit:** `build-windows.ps1` (`--java "$build\gen"`, clean gen/classes, compile generated `R.java`)
- [ ] **Edit:** `README.md` (logo, Amharic UI/TTS, build note)
- [ ] **Leave untouched:** `Detector.java`, `labels.txt`, `note.tflite`, `app/libs/*.aar`

---

## 8. Risks & Edge Cases

| Risk | Mitigation |
| :--- | :--- |
| Recursive/missing icon crashes launcher or fails `aapt2` | Delete `res/drawable/ic_launcher.xml`, put adaptive icon strictly in `mipmap-anydpi-v26/`, reference `@drawable/ic_launcher_foreground`. |
| Logo clipped on circular/squircle launchers | Keep artwork inside centered `66dp × 66dp` safe zone of the `108dp × 108dp` canvas. |
| Amharic TTS voice missing on user's phone | Keep UI in Amharic, fall back spoken TTS to `Locale.US` with English speech strings (never pass Ethiopic text to an English voice), show `tts_missing_amharic` notice. |
| Older Android (`API 26–32`) lacks `LocaleManager` | Gate `LocaleManager` on `Build.VERSION.SDK_INT >= 33` and persist/apply via `SharedPreferences` + `createConfigurationContext` for all API levels. |
| Ethiopic text truncation in buttons / overlay | Allow `maxLines="2"` and `wrap_content` height on bottom buttons, use concise labels, verify visually at `320dp` width and large font scale (`1.3×`). |
| `FocusOverlay` Canvas missing Ethiopic glyph or wrong width | Measure text after setting format string; Android default Paint falls back to Noto Sans Ethiopic automatically — verify on physical device. |
| Uncommitted working-tree edits overwritten | Preserve all uncommitted improvements in `MainActivity.java`, `Detector.java`, `FocusOverlay.java`, `app/build.gradle`, and `build-windows.ps1`. |

---

## 9. Verification Plan

1. **Build verification:**
   - Run `.\build-windows.ps1` and verify exit code `0`, `aapt2 link` succeeds with `--java`, `R.java` compiles cleanly, and `apksigner verify` passes.
   - Verify generated APK contains `res/values-am` strings (via `aapt2 dump resources` or `apkanalyzer`), `mipmap-anydpi-v26/ic_launcher.xml`, `ic_launcher_foreground`, `ic_launcher_monochrome`, `ic_brand_logo`, and `res/xml/locales_config.xml`.
   - If Gradle/JDK 17 is configured, also run `.\gradlew assembleDebug` (or verify syntax compatibility with AGP 8.11.1).
2. **Physical device / emulator checks (Android 8+ and Android 13+):**
   - **Launcher & splash:** Confirm custom logo renders cleanly on square, round, and squircle masks (plus Android 13+ themed icon and Android 12+ splash screen). Confirm app name switches to `የኛብር` under Amharic device/per-app locale.
   - **In-app UI:** Verify logo, header spacing, no clipping at standard width and 1.3× font scale, and green/amber `FocusOverlay` label displays `10 birr` / `10 ብር`.
   - **Language switching:** Toggle `EN` ↔ `አማ` while idle, during loading/error, and while a banknote is detected. Kill and relaunch app to verify persistence. On Android 13+, verify App Language shows English & Amharic in System Settings.
   - **TTS behavior:** Test with `am-ET` Google TTS voice installed (confirm natural pronunciation of 5, 10, 50, 100, 200 birr and all 8 guidance prompts) AND with `am-ET` removed/disabled (confirm UI stays Amharic, speech falls back gracefully to English, and missing-voice hint appears).
   - **Regression:** Verify camera opens, continuous autofocus and tap-to-focus work, detection updates green/amber boxes cleanly, `Repeat value` and `Sound on/off` work in both languages.
