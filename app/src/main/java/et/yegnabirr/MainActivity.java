package et.yegnabirr;

import android.Manifest;
import android.app.Activity;
import android.app.LocaleManager;
import android.content.Context;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.content.res.AssetFileDescriptor;
import android.content.res.Configuration;
import android.graphics.ImageFormat;
import android.graphics.Insets;
import android.graphics.Rect;
import android.hardware.Camera;
import android.media.AudioAttributes;
import android.media.MediaPlayer;
import android.media.SoundPool;
import android.os.Build;
import android.os.Bundle;
import android.os.LocaleList;
import android.os.SystemClock;
import android.speech.tts.TextToSpeech;
import android.util.Log;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.Surface;
import android.view.SurfaceHolder;
import android.view.SurfaceView;
import android.view.View;
import android.view.WindowInsets;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;

@SuppressWarnings("deprecation")
public final class MainActivity extends Activity implements SurfaceHolder.Callback,
        Camera.PreviewCallback, TextToSpeech.OnInitListener {
    private static final String TAG = "YegnaBirr";
    private static final int CAMERA_REQUEST = 10;
    private static final String PREFS_NAME = "yegnabirr_prefs";
    private static final String KEY_LANG = "app_lang";
    private static final String LANG_EN = "en";
    private static final String LANG_AM = "am";
    private static final long WARMUP_MS = 500L;
    private static final long FOCUS_LOCK_TIMEOUT_MS = 1500L;
    private static final long CLEAR_MS = 1800L;
    private static final long SOUND_POOL_BUSY_MS = 2000L;

    // Retain loaded model across locale/configuration recreations so language switching stays instant.
    private static final Object ENGINE_LOCK = new Object();
    private static Detector retainedDetector;

    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private final AtomicBoolean busy = new AtomicBoolean(false);
    private final VoteTracker votes = new VoteTracker();
    private final Map<Integer, Integer> soundIds = new HashMap<>();
    private final Set<Integer> loadedSoundIds = new HashSet<>();

    private volatile boolean active;
    private volatile int generation;
    private volatile boolean ready;
    private volatile boolean focusing;
    private volatile long minFrameIntervalMs = 80L;

    private Detector detector;
    private Camera camera;
    private SurfaceView preview;
    private FocusOverlay overlay;
    private FrameLayout cameraFrame;
    private LinearLayout headerBar, bottomPanel;
    private ImageView appLogo;
    private TextView title, privacyBadge, value, status, ttsNotice;
    private Button speak, toggle, btnLang;

    private SoundPool soundPool;
    private int activeStreamId;
    private long soundPoolBusyUntil;
    private MediaPlayer player;
    private boolean isPlayingAudio;

    private TextToSpeech tts;
    private boolean ttsInitialized, speechReady, speechEnabled = true;
    private String selectedLang = LANG_EN;
    private String ttsLang;
    private Context uiContext;
    private Context ttsContext;
    private int statusResId = R.string.status_loading_model;
    private String statusArg;
    private byte[] frameCopy;
    private String continuousFocus;
    private String lastGuidance = "";
    private long lastGuidanceTime;
    private String current = "";
    private int previewWidth, previewHeight, rotation;
    private long lastFrame, lastSeen, cameraOpenedAt, focusStartedAt;

    @Override protected void attachBaseContext(Context newBase) {
        String lang = resolveInitialLanguage(newBase);
        super.attachBaseContext(createLocalizedContext(newBase, lang));
    }

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        selectedLang = resolveInitialLanguage(this);
        uiContext = createLocalizedContext(this, selectedLang);
        ttsContext = createLocalizedContext(this, LANG_EN);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        setContentView(R.layout.activity_main);
        bindUi();
        applyLocalizedUi();
        initSoundPool();
        // Keep Android TTS only as a fallback for unexpected custom labels.
        tts = new TextToSpeech(this, this);

        Detector cachedDetector;
        synchronized (ENGINE_LOCK) {
            cachedDetector = retainedDetector;
            retainedDetector = null;
        }
        if (cachedDetector != null) {
            detector = cachedDetector;
            ready = true;
            setStatus(R.string.status_ready, null);
        } else {
            final Context appCtx = getApplicationContext();
            worker.execute(() -> {
                try {
                    Detector loaded = new Detector(appCtx.getAssets(), appCtx.getCacheDir());
                    synchronized (ENGINE_LOCK) {
                        detector = loaded;
                    }
                    ready = true;
                    runOnUiThread(() -> { if (active) setStatus(R.string.status_ready, null); });
                } catch (Exception | LinkageError e) {
                    runOnUiThread(() -> setStatus(R.string.status_model_error, e.getMessage()));
                }
            });
        }
    }

    private void initSoundPool() {
        AudioAttributes attrs = new AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_MEDIA)
                .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                .build();
        soundPool = new SoundPool.Builder()
                .setMaxStreams(1)
                .setAudioAttributes(attrs)
                .build();
        soundPool.setOnLoadCompleteListener((pool, sampleId, loadStatus) -> {
            if (loadStatus == 0) runOnUiThread(() -> loadedSoundIds.add(sampleId));
        });
        int[] preload = new int[]{
                R.raw.am_5, R.raw.am_10, R.raw.am_50, R.raw.am_100, R.raw.am_200,
                R.raw.en_5, R.raw.en_10, R.raw.en_50, R.raw.en_100, R.raw.en_200
        };
        for (int resId : preload) {
            soundIds.put(resId, soundPool.load(this, resId, 1));
        }
    }

    private void bindUi() {
        View root = findViewById(R.id.root);
        cameraFrame = findViewById(R.id.cameraFrame);
        headerBar = findViewById(R.id.headerBar);
        bottomPanel = findViewById(R.id.bottomPanel);
        preview = findViewById(R.id.preview);
        overlay = findViewById(R.id.overlay);
        appLogo = findViewById(R.id.appLogo);
        title = findViewById(R.id.title);
        privacyBadge = findViewById(R.id.privacyBadge);
        value = findViewById(R.id.value);
        status = findViewById(R.id.status);
        ttsNotice = findViewById(R.id.ttsNotice);
        speak = findViewById(R.id.btnRepeat);
        toggle = findViewById(R.id.btnSound);
        btnLang = findViewById(R.id.btnLang);

        final int headerPadL = headerBar.getPaddingLeft();
        final int headerPadT = headerBar.getPaddingTop();
        final int headerPadR = headerBar.getPaddingRight();
        final int headerPadB = headerBar.getPaddingBottom();
        final int panelPadL = bottomPanel.getPaddingLeft();
        final int panelPadT = bottomPanel.getPaddingTop();
        final int panelPadR = bottomPanel.getPaddingRight();
        final int panelPadB = bottomPanel.getPaddingBottom();

        if (Build.VERSION.SDK_INT >= 30) {
            root.setOnApplyWindowInsetsListener((v, insets) -> {
                Insets bars = insets.getInsets(WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout());
                headerBar.setPadding(headerPadL + bars.left, headerPadT + bars.top, headerPadR + bars.right, headerPadB);
                bottomPanel.setPadding(panelPadL + bars.left, panelPadT, panelPadR + bars.right, panelPadB + bars.bottom);
                return insets;
            });
        }

        cameraFrame.addOnLayoutChangeListener((v, l, t, r, b, ol, ot, or, ob) -> {
            if (r - l != or - ol || b - t != ob - ot) cameraFrame.post(this::fitPreview);
        });
        preview.getHolder().addCallback(this);
        overlay.setOnTouchListener((v, event) -> {
            if (event.getActionMasked() == MotionEvent.ACTION_UP) {
                focusAt(event.getX(), event.getY());
                v.performClick();
            }
            return true;
        });

        btnLang.setOnClickListener(v -> toggleLanguage());
        speak.setOnClickListener(v -> { if (!current.isEmpty()) say(current, true); });
        toggle.setOnClickListener(v -> {
            speechEnabled = !speechEnabled;
            updateSpeechButtons();
            if (!speechEnabled) stopAudio();
            if (speechEnabled && !current.isEmpty()) say(current, false);
        });
        ttsNotice.setVisibility(View.GONE);
    }

    private static String resolveInitialLanguage(Context base) {
        if (Build.VERSION.SDK_INT >= 33) {
            String appTag = Api33Locale.getAppLocale(base);
            if (LANG_AM.equals(appTag) || LANG_EN.equals(appTag)) return appTag;
            Locale sys = base.getResources().getConfiguration().getLocales().get(0);
            return LANG_AM.equals(sys.getLanguage()) ? LANG_AM : LANG_EN;
        }
        SharedPreferences prefs = base.getSharedPreferences(PREFS_NAME, MODE_PRIVATE);
        String saved = prefs.getString(KEY_LANG, null);
        if (LANG_AM.equals(saved) || LANG_EN.equals(saved)) return saved;
        Locale sys = base.getResources().getConfiguration().getLocales().get(0);
        return LANG_AM.equals(sys.getLanguage()) ? LANG_AM : LANG_EN;
    }

    private static Context createLocalizedContext(Context base, String langTag) {
        Configuration config = new Configuration(base.getResources().getConfiguration());
        config.setLocale(new Locale(langTag));
        return base.createConfigurationContext(config);
    }

    private void toggleLanguage() {
        selectedLang = LANG_AM.equals(selectedLang) ? LANG_EN : LANG_AM;
        stopAudio();
        lastGuidance = "";
        lastGuidanceTime = 0;

        if (Build.VERSION.SDK_INT >= 33) {
            Api33Locale.setAppLocale(this, selectedLang);
            return;
        }
        getSharedPreferences(PREFS_NAME, MODE_PRIVATE).edit().putString(KEY_LANG, selectedLang).apply();
        uiContext = createLocalizedContext(this, selectedLang);
        applyLocalizedUi();
        configureTtsLocale();
        if (active && !current.isEmpty() && speechEnabled) {
            say(current, false);
            lastGuidanceTime = SystemClock.elapsedRealtime();
        }
    }

    private void applyLocalizedUi() {
        title.setText(uiContext.getString(R.string.app_name));
        privacyBadge.setText(uiContext.getString(R.string.privacy_badge));
        btnLang.setText(uiContext.getString(R.string.btn_lang_switch));
        btnLang.setContentDescription(uiContext.getString(R.string.cd_lang_switch));
        appLogo.setContentDescription(uiContext.getString(R.string.cd_app_logo));
        overlay.setContentDescription(uiContext.getString(R.string.cd_camera_preview));
        overlay.setValueFormat(uiContext.getString(R.string.value_format));
        speak.setText(uiContext.getString(R.string.btn_repeat));
        value.setText(current.isEmpty()
                ? uiContext.getString(R.string.value_empty)
                : uiContext.getString(R.string.value_format, current));
        renderStatus();
        updateSpeechButtons();
        ttsNotice.setVisibility(View.GONE);
    }

    private void renderStatus() {
        String text = statusArg == null
                ? uiContext.getString(statusResId)
                : uiContext.getString(statusResId, statusArg);
        if (!text.contentEquals(status.getText())) status.setText(text);
    }

    private void setStatus(int resId, String arg) {
        statusResId = resId;
        statusArg = arg;
        renderStatus();
    }

    private void updateSpeechButtons() {
        // Offline audio clips are bundled for both languages, so sound controls stay enabled.
        toggle.setText(uiContext.getString(speechEnabled ? R.string.btn_sound_on : R.string.btn_sound_off));
        toggle.setEnabled(true);
        speak.setEnabled(true);
    }

    private boolean isAudioBusy(long now) {
        return isPlayingAudio || now < soundPoolBusyUntil || (tts != null && tts.isSpeaking());
    }

    private void stopAudio() {
        isPlayingAudio = false;
        soundPoolBusyUntil = 0L;
        if (soundPool != null && activeStreamId != 0) {
            soundPool.stop(activeStreamId);
            activeStreamId = 0;
        }
        if (player != null) {
            try {
                if (player.isPlaying()) player.stop();
            } catch (IllegalStateException ignored) {}
            try {
                player.release();
            } catch (RuntimeException ignored) {}
            player = null;
        }
        if (tts != null) tts.stop();
    }

    private boolean playDenominationClip(int rawResId) {
        if (rawResId == 0) return false;
        stopAudio();
        Integer sampleId = soundIds.get(rawResId);
        if (soundPool != null && sampleId != null && loadedSoundIds.contains(sampleId)) {
            int stream = soundPool.play(sampleId, 1f, 1f, 1, 0, 1f);
            if (stream != 0) {
                activeStreamId = stream;
                soundPoolBusyUntil = SystemClock.elapsedRealtime() + SOUND_POOL_BUSY_MS;
                return true;
            }
        }
        return playClip(rawResId);
    }

    private boolean playClip(int rawResId) {
        stopAudio();
        if (rawResId == 0) return false;
        MediaPlayer mp = null;
        try {
            mp = new MediaPlayer();
            mp.setAudioAttributes(new AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                    .build());
            try (AssetFileDescriptor afd = getResources().openRawResourceFd(rawResId)) {
                if (afd == null) {
                    mp.release();
                    return false;
                }
                mp.setDataSource(afd.getFileDescriptor(), afd.getStartOffset(), afd.getLength());
            }
            mp.setOnCompletionListener(finished -> {
                if (player == finished) {
                    player = null;
                    isPlayingAudio = false;
                }
                finished.release();
            });
            mp.setOnErrorListener((failed, what, extra) -> {
                if (player == failed) {
                    player = null;
                    isPlayingAudio = false;
                }
                failed.release();
                return true;
            });
            mp.prepare();
            player = mp;
            isPlayingAudio = true;
            mp.start();
            return true;
        } catch (Exception e) {
            if (mp != null) {
                try { mp.release(); } catch (RuntimeException ignored) {}
            }
            player = null;
            isPlayingAudio = false;
            return false;
        }
    }

    private static int denominationClip(String number, boolean amharic) {
        switch (number) {
            case "5": return amharic ? R.raw.am_5 : R.raw.en_5;
            case "10": return amharic ? R.raw.am_10 : R.raw.en_10;
            case "50": return amharic ? R.raw.am_50 : R.raw.en_50;
            case "100": return amharic ? R.raw.am_100 : R.raw.en_100;
            case "200": return amharic ? R.raw.am_200 : R.raw.en_200;
            default: return 0;
        }
    }

    private static int guideClip(String key, boolean amharic) {
        switch (key) {
            case "place": return amharic ? R.raw.am_guide_place : R.raw.en_guide_place;
            case "right": return amharic ? R.raw.am_guide_right : R.raw.en_guide_right;
            case "left": return amharic ? R.raw.am_guide_left : R.raw.en_guide_left;
            case "down": return amharic ? R.raw.am_guide_down : R.raw.en_guide_down;
            case "up": return amharic ? R.raw.am_guide_up : R.raw.en_guide_up;
            case "back": return amharic ? R.raw.am_guide_back : R.raw.en_guide_back;
            case "closer": return amharic ? R.raw.am_guide_closer : R.raw.en_guide_closer;
            case "hold": return amharic ? R.raw.am_guide_hold : R.raw.en_guide_hold;
            default: return 0;
        }
    }

    @Override public void onInit(int result) {
        runOnUiThread(() -> {
            if (tts == null || isFinishing() || isDestroyed()) return;
            ttsInitialized = true;
            if (result != TextToSpeech.SUCCESS) {
                speechReady = false;
                ttsLang = null;
                return;
            }
            configureTtsLocale();
        });
    }

    private void configureTtsLocale() {
        if (!ttsInitialized || tts == null) return;
        ttsLang = null;
        speechReady = false;
        int lang;
        if (LANG_AM.equals(selectedLang)) {
            lang = tts.setLanguage(new Locale("am", "ET"));
            if (lang < TextToSpeech.LANG_AVAILABLE) lang = tts.setLanguage(new Locale("am"));
            if (lang >= TextToSpeech.LANG_AVAILABLE) {
                ttsLang = LANG_AM;
                speechReady = true;
            } else {
                lang = tts.setLanguage(Locale.US);
                if (lang >= TextToSpeech.LANG_AVAILABLE) {
                    ttsLang = LANG_EN;
                    speechReady = true;
                }
            }
        } else {
            lang = tts.setLanguage(Locale.US);
            if (lang >= TextToSpeech.LANG_AVAILABLE) {
                ttsLang = LANG_EN;
                speechReady = true;
            }
        }
        if (speechReady) {
            tts.setSpeechRate(0.9f);
            ttsContext = createLocalizedContext(this, ttsLang);
        }
    }

    private void say(String number, boolean manual) {
        if (!speechEnabled && !manual) return;
        boolean amharic = LANG_AM.equals(selectedLang);
        if (playDenominationClip(denominationClip(number, amharic))) return;
        if (!speechReady || tts == null || ttsLang == null) return;
        String phrase;
        switch (number) {
            case "5": phrase = ttsContext.getString(R.string.speak_5); break;
            case "10": phrase = ttsContext.getString(R.string.speak_10); break;
            case "50": phrase = ttsContext.getString(R.string.speak_50); break;
            case "100": phrase = ttsContext.getString(R.string.speak_100); break;
            case "200": phrase = ttsContext.getString(R.string.speak_200); break;
            default: phrase = ttsContext.getString(R.string.speak_default, number);
        }
        tts.speak(phrase, TextToSpeech.QUEUE_FLUSH, null, "value");
    }

    private void guide(String key, int resId, long now) {
        setStatus(resId, null);
        if (!speechEnabled || now - cameraOpenedAt < WARMUP_MS) return;
        long elapsed = now - lastGuidanceTime;
        if (elapsed < 4500 || (key.equals(lastGuidance) && elapsed < 12000) || isAudioBusy(now)) return;
        boolean amharic = LANG_AM.equals(selectedLang);
        if (playClip(guideClip(key, amharic))) {
            lastGuidance = key;
            lastGuidanceTime = now;
            return;
        }
        if (speechReady && tts != null && ttsLang != null) {
            tts.speak(ttsContext.getString(resId), TextToSpeech.QUEUE_FLUSH, null, "guidance");
            lastGuidance = key;
            lastGuidanceTime = now;
        }
    }

    @Override protected void onResume() {
        super.onResume();
        active = true;
        if (ready && statusResId == R.string.status_loading_model) {
            setStatus(R.string.status_ready, null);
        }
        if (checkSelfPermission(Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{Manifest.permission.CAMERA}, CAMERA_REQUEST);
        } else openCamera();
    }

    @Override public void onRequestPermissionsResult(int code, String[] names, int[] grants) {
        super.onRequestPermissionsResult(code, names, grants);
        if (code == CAMERA_REQUEST) {
            if (grants.length > 0 && grants[0] == PackageManager.PERMISSION_GRANTED) openCamera();
            else setStatus(R.string.status_camera_permission, null);
        }
    }

    @Override public void surfaceCreated(SurfaceHolder holder) { openCamera(); }
    @Override public void surfaceChanged(SurfaceHolder holder, int format, int width, int height) {}
    @Override public void surfaceDestroyed(SurfaceHolder holder) { closeCamera(); }

    private void openCamera() {
        if (!active || camera != null || preview == null || !preview.getHolder().getSurface().isValid()
                || checkSelfPermission(Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) return;
        try {
            Camera.CameraInfo info = new Camera.CameraInfo();
            int id = -1;
            for (int i = 0; i < Camera.getNumberOfCameras(); i++) {
                Camera.getCameraInfo(i, info);
                if (info.facing == Camera.CameraInfo.CAMERA_FACING_BACK) { id = i; break; }
            }
            if (id < 0) {
                setStatus(R.string.status_no_rear_camera, null);
                return;
            }
            Camera.getCameraInfo(id, info);
            int display = getWindowManager().getDefaultDisplay().getRotation();
            int degrees = display == Surface.ROTATION_90 ? 90 : display == Surface.ROTATION_180 ? 180
                    : display == Surface.ROTATION_270 ? 270 : 0;
            rotation = (info.orientation - degrees + 360) % 360;
            camera = Camera.open(id);
            Camera.Parameters p = camera.getParameters();
            Camera.Size best = choosePreviewSize(p.getSupportedPreviewSizes());
            if (best != null) p.setPreviewSize(best.width, best.height);
            p.setPreviewFormat(ImageFormat.NV21);
            List<String> modes = p.getSupportedFocusModes();
            continuousFocus = null;
            if (modes != null) {
                if (modes.contains(Camera.Parameters.FOCUS_MODE_CONTINUOUS_PICTURE))
                    continuousFocus = Camera.Parameters.FOCUS_MODE_CONTINUOUS_PICTURE;
                else if (modes.contains(Camera.Parameters.FOCUS_MODE_CONTINUOUS_VIDEO))
                    continuousFocus = Camera.Parameters.FOCUS_MODE_CONTINUOUS_VIDEO;
                if (continuousFocus != null) p.setFocusMode(continuousFocus);
            }
            camera.setParameters(p);
            Camera.Size size = camera.getParameters().getPreviewSize();
            previewWidth = size.width;
            previewHeight = size.height;
            camera.setDisplayOrientation(rotation);
            camera.setPreviewDisplay(preview.getHolder());
            int bufferSize = previewWidth * previewHeight * 3 / 2;
            camera.addCallbackBuffer(new byte[bufferSize]);
            camera.setPreviewCallbackWithBuffer(this);
            camera.startPreview();
            cameraOpenedAt = SystemClock.elapsedRealtime();
            focusing = false;
            votes.reset();
            if (continuousFocus == null && modes != null && modes.contains(Camera.Parameters.FOCUS_MODE_AUTO)) {
                try {
                    focusing = true;
                    focusStartedAt = cameraOpenedAt;
                    camera.autoFocus((success, c) -> focusing = false);
                } catch (RuntimeException ignored) { focusing = false; }
            }
            fitPreview();
        } catch (Exception e) {
            closeCamera();
            setStatus(R.string.status_camera_unavailable, e.getMessage());
        }
    }

    /** Picks nearest 640x480 preview for fast NV21 copy and low-latency 512x512 inference. */
    private static Camera.Size choosePreviewSize(List<Camera.Size> sizes) {
        if (sizes == null || sizes.isEmpty()) return null;
        Camera.Size best = null;
        for (Camera.Size s : sizes) {
            if (best == null || Math.abs(s.width - 640) + Math.abs(s.height - 480)
                    < Math.abs(best.width - 640) + Math.abs(best.height - 480)) {
                best = s;
            }
        }
        return best;
    }

    // Convert a tap in the cropped, rotated preview to the camera's focus coordinates.
    private void focusAt(float x, float y) {
        if (camera == null || previewWidth <= 0 || cameraFrame.getWidth() == 0 || cameraFrame.getHeight() == 0) return;
        Camera target = camera;
        try {
            Camera.Parameters p = target.getParameters();
            List<String> modes = p.getSupportedFocusModes();
            if (modes == null || !modes.contains(Camera.Parameters.FOCUS_MODE_AUTO)) return;
            int uw = rotation % 180 == 0 ? previewWidth : previewHeight;
            int uh = rotation % 180 == 0 ? previewHeight : previewWidth;
            float scale = Math.max((float) cameraFrame.getWidth() / uw, (float) cameraFrame.getHeight() / uh);
            float ux = (x - (cameraFrame.getWidth() - uw * scale) / 2f) / (uw * scale);
            float uy = (y - (cameraFrame.getHeight() - uh * scale) / 2f) / (uh * scale);
            float sx, sy;
            switch (rotation) {
                case 90: sx = uy; sy = 1 - ux; break;
                case 180: sx = 1 - ux; sy = 1 - uy; break;
                case 270: sx = 1 - uy; sy = ux; break;
                default: sx = ux; sy = uy;
            }
            int cx = Math.max(-850, Math.min(850, Math.round(sx * 2000 - 1000)));
            int cy = Math.max(-850, Math.min(850, Math.round(sy * 2000 - 1000)));
            target.cancelAutoFocus();
            p.setFocusMode(Camera.Parameters.FOCUS_MODE_AUTO);
            if (p.getMaxNumFocusAreas() > 0) p.setFocusAreas(Collections.singletonList(
                    new Camera.Area(new Rect(cx - 150, cy - 150, cx + 150, cy + 150), 1000)));
            target.setParameters(p);
            focusing = true;
            focusStartedAt = SystemClock.elapsedRealtime();
            target.autoFocus((success, c) -> focusing = false);
            if (continuousFocus != null) overlay.postDelayed(() -> {
                if (camera != target || continuousFocus == null) return;
                try {
                    target.cancelAutoFocus();
                    Camera.Parameters restore = target.getParameters();
                    if (restore.getMaxNumFocusAreas() > 0) restore.setFocusAreas(null);
                    restore.setFocusMode(continuousFocus);
                    target.setParameters(restore);
                } catch (RuntimeException ignored) {}
            }, 1800);
        } catch (RuntimeException ignored) { focusing = false; }
    }

    private void fitPreview() {
        if (cameraFrame == null || previewWidth == 0 || cameraFrame.getWidth() == 0) return;
        int w = rotation % 180 == 0 ? previewWidth : previewHeight;
        int h = rotation % 180 == 0 ? previewHeight : previewWidth;
        float scale = Math.max((float) cameraFrame.getWidth() / w, (float) cameraFrame.getHeight() / h);
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(Math.round(w * scale), Math.round(h * scale), Gravity.CENTER);
        if (preview.getLayoutParams().width != lp.width || preview.getLayoutParams().height != lp.height)
            preview.setLayoutParams(lp);
    }

    @Override public void onPreviewFrame(byte[] data, Camera source) {
        if (data == null) return;
        long now = SystemClock.elapsedRealtime();
        if (active && ready && now - lastFrame >= minFrameIntervalMs && busy.compareAndSet(false, true)) {
            lastFrame = now;
            if (frameCopy == null || frameCopy.length != data.length) frameCopy = new byte[data.length];
            System.arraycopy(data, 0, frameCopy, 0, data.length);
            byte[] copy = frameCopy;
            int w = previewWidth, h = previewHeight, r = rotation, g = generation;
            worker.execute(() -> {
                try {
                    long start = SystemClock.elapsedRealtime();
                    Detector.Detection result;
                    boolean gpu;
                    synchronized (ENGINE_LOCK) {
                        if (detector == null) return;
                        gpu = detector.isUsingGpu();
                        result = detector.detect(copy, w, h, r);
                    }
                    long elapsed = SystemClock.elapsedRealtime() - start;
                    minFrameIntervalMs = Math.max(80L, Math.min(250L, elapsed / 3L));
                    final boolean finalGpu = gpu;
                    runOnUiThread(() -> {
                        if (active && g == generation) {
                            updateResult(result, finalGpu, w, h, r);
                        }
                    });
                } catch (Exception e) {
                    runOnUiThread(() -> {
                        if (active && g == generation) setStatus(R.string.status_detection_error, e.getMessage());
                    });
                } finally { busy.set(false); }
            });
        }
        if (source == camera) {
            try { source.addCallbackBuffer(data); } catch (RuntimeException ignored) {}
        }
    }

    private void updateResult(Detector.Detection result, boolean usingGpu,
                              int width, int height, int rotation) {
        long now = SystemClock.elapsedRealtime();
        if (result == null) {
            votes.onMissing(now);
            clearIfStale(now);
            overlay.update(null, false, width, height, rotation);
            guide("place", R.string.guide_place, now);
            return;
        }

        boolean settling = (now - cameraOpenedAt < WARMUP_MS)
                || (focusing && now - focusStartedAt < FOCUS_LOCK_TIMEOUT_MS);

        if (Log.isLoggable(TAG, Log.DEBUG)) {
            Log.d(TAG, String.format(Locale.US,
                    "be=%s top=%s(%.2f) 2nd=%s(%.2f) m=%.2f ar=%.2f sharp=%.0f y=%.0f pre=%d inf=%d v=%d",
                    usingGpu ? "GPU" : "CPU", result.label, result.score, result.secondLabel, result.secondScore,
                    result.margin, result.aspectRatio, result.sharpness, result.meanY,
                    result.preprocessMs, result.inferenceMs, votes.countFor(result.label, now)));
        }

        // Wait during camera warmup, autofocus sweeps, blur, or extreme exposure.
        if (settling || !result.sharp || !result.exposureOk) {
            votes.onMissing(now);
            clearIfStale(now);
            overlay.update(result, false, width, height, rotation);
            setStatus(R.string.status_focusing, null);
            return;
        }

        // Require strong confidence and plausible banknote aspect ratio before voting.
        if (result.score < Detector.CONFIRM_THRESHOLD || !result.aspectValid) {
            votes.onMissing(now);
            clearIfStale(now);
            overlay.update(result, false, width, height, rotation);
            guidePosition(result, width, height, rotation, now);
            return;
        }

        // Reject ambiguous color ties (top1 - top2 too narrow).
        if (result.margin < Detector.MIN_MARGIN) {
            clearIfStale(now);
            overlay.update(result, false, width, height, rotation);
            setStatus(R.string.status_verifying, null);
            return;
        }

        String confirmed = votes.vote(result.label, result.score, result.margin, current, now);
        if (confirmed == null) {
            clearIfStale(now);
            overlay.update(result, false, width, height, rotation);
            setStatus(R.string.status_verifying, null);
            return;
        }

        lastSeen = now;
        overlay.update(result, true, confirmed, width, height, rotation);
        setStatus(R.string.status_detected, null);
        if (!current.equals(confirmed)) {
            current = confirmed;
            value.setText(uiContext.getString(R.string.value_format, current));
            say(current, false);
            lastGuidanceTime = now;
        }
    }

    private void clearIfStale(long now) {
        if (now - lastSeen > CLEAR_MS && !current.isEmpty()) {
            current = "";
            value.setText(uiContext.getString(R.string.value_empty));
        }
    }

    private void guidePosition(Detector.Detection d, int width, int height, int rotation, long now) {
        int uw = rotation % 180 == 0 ? width : height;
        int uh = rotation % 180 == 0 ? height : width;
        float fw = cameraFrame.getWidth(), fh = cameraFrame.getHeight();
        if (uw <= 0 || uh <= 0 || fw <= 0 || fh <= 0) return;
        float scale = Math.max(fw / uw, fh / uh);
        float cx = ((d.left + d.right) / 2 * uw * scale + (fw - uw * scale) / 2) / fw;
        float cy = ((d.top + d.bottom) / 2 * uh * scale + (fh - uh * scale) / 2) / fh;
        float boxW = (d.right - d.left) * uw * scale / fw;
        float boxH = (d.bottom - d.top) * uh * scale / fh;
        if (cx < 0.40f) {
            guide("right", R.string.guide_right, now);
        } else if (cx > 0.60f) {
            guide("left", R.string.guide_left, now);
        } else if (cy < 0.40f) {
            guide("down", R.string.guide_down, now);
        } else if (cy > 0.60f) {
            guide("up", R.string.guide_up, now);
        } else if (boxW > 0.95f || boxH > 0.95f) {
            guide("back", R.string.guide_back, now);
        } else if (Math.max(boxW, boxH) < 0.40f) {
            guide("closer", R.string.guide_closer, now);
        } else {
            guide("hold", R.string.guide_hold, now);
        }
    }

    private void closeCamera() {
        focusing = false;
        if (camera != null) {
            try { camera.setPreviewCallbackWithBuffer(null); camera.stopPreview(); } catch (RuntimeException ignored) {}
            camera.release(); camera = null;
        }
    }

    @Override protected void onPause() {
        active = false;
        generation++;
        closeCamera();
        votes.reset();
        current = "";
        lastGuidance = "";
        lastGuidanceTime = 0;
        lastSeen = 0;
        cameraOpenedAt = 0;
        overlay.update(null, false, 0, 0, 0);
        value.setText(uiContext.getString(R.string.value_empty));
        stopAudio();
        super.onPause();
    }

    @Override protected void onDestroy() {
        stopAudio();
        if (soundPool != null) {
            soundPool.release();
            soundPool = null;
        }
        if (tts != null) tts.shutdown();
        final boolean retain = isChangingConfigurations();
        if (retain) {
            synchronized (ENGINE_LOCK) {
                if (detector != null) {
                    retainedDetector = detector;
                    detector = null;
                }
            }
        } else {
            worker.execute(() -> {
                synchronized (ENGINE_LOCK) {
                    if (detector != null) {
                        detector.close();
                        detector = null;
                    }
                }
            });
        }
        worker.shutdown();
        super.onDestroy();
    }

    /** Isolated API 33+ helper so older runtimes never resolve LocaleManager. */
    private static final class Api33Locale {
        static String getAppLocale(Context context) {
            LocaleManager lm = context.getSystemService(LocaleManager.class);
            if (lm == null) return null;
            LocaleList list = lm.getApplicationLocales();
            return list.isEmpty() ? null : list.get(0).getLanguage();
        }

        static void setAppLocale(Context context, String langTag) {
            LocaleManager lm = context.getSystemService(LocaleManager.class);
            if (lm != null) lm.setApplicationLocales(LocaleList.forLanguageTags(langTag));
        }
    }
}
