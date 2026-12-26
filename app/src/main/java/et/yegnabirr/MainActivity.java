package et.yegnabirr;

import android.Manifest;
import android.app.Activity;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.graphics.ImageFormat;
import android.os.Build;
import android.hardware.Camera;
import android.os.Bundle;
import android.os.SystemClock;
import android.speech.tts.TextToSpeech;
import android.view.Gravity;
import android.view.Surface;
import android.view.SurfaceHolder;
import android.view.SurfaceView;
import android.view.View;
import android.view.WindowInsets;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;

@SuppressWarnings("deprecation")
public final class MainActivity extends Activity implements SurfaceHolder.Callback,
        Camera.PreviewCallback, TextToSpeech.OnInitListener {
    private static final int CAMERA_REQUEST = 10;
    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private final AtomicBoolean busy = new AtomicBoolean(false);
    private volatile boolean active;
    private volatile int generation;
    private volatile boolean ready;
    private Detector detector;
    private Camera camera;
    private SurfaceView preview;
    private FrameLayout cameraFrame;
    private TextView value, status;
    private Button speak, toggle;
    private TextToSpeech tts;
    private boolean speechReady, speechEnabled = true, amharic;
    private String current = "";
    private String candidate = "";
    private int consecutive, previewWidth, previewHeight, rotation;
    private long lastFrame, lastSeen;

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        buildUi();
        tts = new TextToSpeech(this, this);
        worker.execute(() -> {
            try {
                detector = new Detector(getAssets());
                ready = true;
                runOnUiThread(() -> { if (active) status.setText("Point the camera at a banknote"); });
            } catch (Exception | LinkageError e) {
                runOnUiThread(() -> status.setText("Model could not be loaded: " + e.getMessage()));
            }
        });
    }

    private int dp(int n) { return Math.round(n * getResources().getDisplayMetrics().density); }
    private TextView text(String s, int size, int color) {
        TextView v = new TextView(this);
        v.setText(s); v.setTextSize(size); v.setTextColor(color);
        return v;
    }
    private void buildUi() {
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(0xff102c29);
        getWindow().setStatusBarColor(0xff102c29);
        getWindow().setNavigationBarColor(0xff102c29);
        if (Build.VERSION.SDK_INT >= 30) {
            root.setOnApplyWindowInsetsListener((v, insets) -> {
                android.graphics.Insets bars = insets.getInsets(WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout());
                v.setPadding(bars.left, bars.top, bars.right, bars.bottom);
                return insets;
            });
        }
        TextView title = text("YegnaBirr", 24, Color.WHITE);
        title.setGravity(Gravity.CENTER_VERTICAL);
        title.setPadding(dp(20), dp(10), dp(20), dp(10));
        root.addView(title, -1, -2);
        cameraFrame = new FrameLayout(this) {
            @Override protected void onSizeChanged(int w, int h, int oldw, int oldh) {
                super.onSizeChanged(w, h, oldw, oldh);
                post(() -> fitPreview());
            }
        };
        cameraFrame.setBackgroundColor(Color.BLACK);
        cameraFrame.setClipChildren(true);
        preview = new SurfaceView(this);
        cameraFrame.addView(preview, new FrameLayout.LayoutParams(-1, -1, Gravity.CENTER));
        preview.getHolder().addCallback(this);
        root.addView(cameraFrame, new LinearLayout.LayoutParams(-1, 0, 1));
        LinearLayout panel = new LinearLayout(this);
        panel.setOrientation(LinearLayout.VERTICAL);
        panel.setPadding(dp(20), dp(12), dp(20), dp(16));
        value = text("— birr", 36, Color.WHITE);
        value.setGravity(Gravity.CENTER);
        value.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        panel.addView(value, -1, -2);
        status = text("Loading model…", 16, 0xffc8e7dd);
        status.setGravity(Gravity.CENTER);
        panel.addView(status, -1, -2);
        LinearLayout controls = new LinearLayout(this);
        speak = new Button(this);
        speak.setText("Repeat value");
        speak.setOnClickListener(v -> { if (!current.isEmpty()) say(current); });
        toggle = new Button(this);
        toggle.setText("Sound on");
        toggle.setOnClickListener(v -> {
            speechEnabled = !speechEnabled;
            toggle.setText(speechEnabled ? "Sound on" : "Sound off");
            if (!speechEnabled && tts != null) tts.stop();
        });
        controls.addView(speak, new LinearLayout.LayoutParams(0, -2, 1));
        controls.addView(toggle, new LinearLayout.LayoutParams(0, -2, 1));
        panel.addView(controls, -1, -2);
        root.addView(panel, -2, -2);
        setContentView(root);
    }

    @Override public void onInit(int result) {
        if (result != TextToSpeech.SUCCESS || tts == null) return;
        int lang = tts.setLanguage(new Locale("am", "ET"));
        amharic = lang >= TextToSpeech.LANG_AVAILABLE;
        if (!amharic) lang = tts.setLanguage(Locale.US);
        speechReady = lang >= TextToSpeech.LANG_AVAILABLE;
        if (speechReady) tts.setSpeechRate(0.9f);
        runOnUiThread(() -> {
            if (!speechReady) {
                toggle.setText("Speech unavailable");
                toggle.setEnabled(false);
                speak.setEnabled(false);
            }
        });
    }
    private void say(String number) {
        if (!speechEnabled || !speechReady || tts == null) return;
        String phrase = number + " birr";
        if (amharic) {
            switch (number) {
                case "5": phrase = "አምስት ብር"; break;
                case "10": phrase = "አስር ብር"; break;
                case "50": phrase = "ሃምሳ ብር"; break;
                case "100": phrase = "አንድ መቶ ብር"; break;
                case "200": phrase = "ሁለት መቶ ብር"; break;
                default: phrase = number + " ብር";
            }
        }
        tts.speak(phrase, TextToSpeech.QUEUE_FLUSH, null, "value");
    }

    @Override protected void onResume() {
        super.onResume();
        active = true;
        if (checkSelfPermission(Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{Manifest.permission.CAMERA}, CAMERA_REQUEST);
        } else openCamera();
    }
    @Override public void onRequestPermissionsResult(int code, String[] names, int[] grants) {
        super.onRequestPermissionsResult(code, names, grants);
        if (code == CAMERA_REQUEST) {
            if (grants.length > 0 && grants[0] == PackageManager.PERMISSION_GRANTED) openCamera();
            else status.setText("Camera permission is required. Enable it in Settings.");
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
            if (id < 0) throw new IllegalStateException("No rear camera");
            Camera.getCameraInfo(id, info);
            int display = getWindowManager().getDefaultDisplay().getRotation();
            int degrees = display == Surface.ROTATION_90 ? 90 : display == Surface.ROTATION_180 ? 180
                    : display == Surface.ROTATION_270 ? 270 : 0;
            rotation = (info.orientation - degrees + 360) % 360;
            camera = Camera.open(id);
            Camera.Parameters p = camera.getParameters();
            Camera.Size best = null;
            for (Camera.Size size : p.getSupportedPreviewSizes()) {
                if (best == null || Math.abs(size.width - 640) + Math.abs(size.height - 480)
                        < Math.abs(best.width - 640) + Math.abs(best.height - 480)) best = size;
            }
            if (best != null) p.setPreviewSize(best.width, best.height);
            p.setPreviewFormat(ImageFormat.NV21);
            camera.setParameters(p);
            Camera.Size size = camera.getParameters().getPreviewSize();
            previewWidth = size.width; previewHeight = size.height;
            camera.setDisplayOrientation(rotation);
            camera.setPreviewDisplay(preview.getHolder());
            camera.addCallbackBuffer(new byte[previewWidth * previewHeight * 3 / 2]);
            camera.setPreviewCallbackWithBuffer(this);
            camera.startPreview();
            fitPreview();
        } catch (Exception e) {
            closeCamera();
            status.setText("Camera unavailable: " + e.getMessage());
        }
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
        if (active && ready && now - lastFrame >= 300 && busy.compareAndSet(false, true)) {
            lastFrame = now;
            byte[] copy = data.clone();
            int w = previewWidth, h = previewHeight, r = rotation, g = generation;
            worker.execute(() -> {
                try {
                    String result = detector.detect(copy, w, h, r);
                    runOnUiThread(() -> { if (active && g == generation) updateResult(result); });
                } catch (Exception e) {
                    runOnUiThread(() -> { if (active && g == generation) status.setText("Detection error: " + e.getMessage()); });
                } finally { busy.set(false); }
            });
        }
        if (source == camera) {
            try { source.addCallbackBuffer(data); } catch (RuntimeException ignored) {}
        }
    }
    private void updateResult(String result) {
        long now = SystemClock.elapsedRealtime();
        if (result.isEmpty()) {
            candidate = ""; consecutive = 0;
            if (now - lastSeen > 1800) {
                current = ""; value.setText("— birr"); status.setText("Point the camera at a banknote");
            }
            return;
        }
        lastSeen = now;
        if (candidate.equals(result)) consecutive++; else { candidate = result; consecutive = 1; }
        if (consecutive >= 3 && !current.equals(result)) {
            current = result; value.setText(result + " birr"); status.setText("Banknote detected");
            say(result);
        }
    }
    private void closeCamera() {
        if (camera != null) {
            try { camera.setPreviewCallbackWithBuffer(null); camera.stopPreview(); } catch (RuntimeException ignored) {}
            camera.release(); camera = null;
        }
    }
    @Override protected void onPause() {
        active = false; generation++; closeCamera();
        current = ""; candidate = ""; consecutive = 0;
        value.setText("— birr");
        if (tts != null) tts.stop();
        super.onPause();
    }
    @Override protected void onDestroy() {
        if (tts != null) tts.shutdown();
        worker.execute(() -> { if (detector != null) detector.close(); });
        worker.shutdown();
        super.onDestroy();
    }
}
