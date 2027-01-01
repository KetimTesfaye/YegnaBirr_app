package et.yegnabirr;

import android.content.res.AssetFileDescriptor;
import android.content.res.AssetManager;
import android.os.SystemClock;
import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.InputStreamReader;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.FloatBuffer;
import java.nio.MappedByteBuffer;
import java.nio.channels.FileChannel;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import org.tensorflow.lite.DataType;
import org.tensorflow.lite.Interpreter;
import org.tensorflow.lite.gpu.CompatibilityList;
import org.tensorflow.lite.gpu.GpuDelegate;

/** Runs the float32 YOLO detection model with optional FP16 GPU delegate and safe CPU fallback. */
final class Detector implements AutoCloseable {
    private static final int SIZE = 512;
    static final float GUIDE_THRESHOLD = 0.38f;
    static final float CONFIRM_THRESHOLD = 0.65f;
    static final float MIN_MARGIN = 0.15f;
    private static final float MIN_ASPECT = 1.30f;
    private static final float MAX_ASPECT = 3.10f;
    private static final float LETTERBOX_PAD = 114f / 255f;

    private final MappedByteBuffer model;
    private final List<String> labels = new ArrayList<>();
    private final float[] classBest;
    private final int[] classAnchor;
    private final ByteBuffer input = ByteBuffer.allocateDirect(SIZE * SIZE * 3 * 4).order(ByteOrder.nativeOrder());
    private final FloatBuffer inputFloats = input.asFloatBuffer();
    private final ByteBuffer output;
    private final int anchors;
    private final float[] pixels = new float[SIZE * SIZE * 3];
    private final int[] sourceY = new int[SIZE * SIZE], sourceUV = new int[SIZE * SIZE];
    private final float[] normalized = new float[256];
    private final FrameQuality.Metrics quality = new FrameQuality.Metrics();

    private Interpreter interpreter;
    private GpuDelegate gpuDelegate;
    private boolean usingGpu;
    private boolean gpuVerified;
    private int mappedWidth, mappedHeight, mappedRotation;
    private int scaledW, scaledH, left, top;

    /** Box coordinates are normalized in the upright camera image. */
    static final class Detection {
        final String label, secondLabel;
        final float score, secondScore, margin, aspectRatio;
        final float left, top, right, bottom;
        final float sharpness, meanY;
        final boolean sharp, exposureOk, aspectValid;
        final long preprocessMs, inferenceMs;

        Detection(String label, float score, String secondLabel, float secondScore,
                  float left, float top, float right, float bottom, float aspectRatio,
                  float sharpness, float meanY, boolean sharp, boolean exposureOk,
                  long preprocessMs, long inferenceMs) {
            this.label = label;
            this.score = score;
            this.secondLabel = secondLabel;
            this.secondScore = secondScore;
            this.margin = score - secondScore;
            this.left = left;
            this.top = top;
            this.right = right;
            this.bottom = bottom;
            this.aspectRatio = aspectRatio;
            this.sharpness = sharpness;
            this.meanY = meanY;
            this.sharp = sharp;
            this.exposureOk = exposureOk;
            this.aspectValid = aspectRatio >= MIN_ASPECT && aspectRatio <= MAX_ASPECT;
            this.preprocessMs = preprocessMs;
            this.inferenceMs = inferenceMs;
        }
    }

    Detector(AssetManager assets, File cacheDir) throws Exception {
        for (int i = 0; i < normalized.length; i++) normalized[i] = i / 255f;
        try (BufferedReader reader = new BufferedReader(new InputStreamReader(assets.open("labels.txt"), "UTF-8"))) {
            String line;
            while ((line = reader.readLine()) != null) if (!line.trim().isEmpty()) labels.add(line.trim());
        }
        classBest = new float[labels.size()];
        classAnchor = new int[labels.size()];
        try (AssetFileDescriptor fd = assets.openFd("note.tflite");
             FileInputStream stream = new FileInputStream(fd.getFileDescriptor())) {
            model = stream.getChannel().map(FileChannel.MapMode.READ_ONLY, fd.getStartOffset(), fd.getDeclaredLength());
        }

        if (!tryInitGpu(cacheDir)) {
            initCpu();
        }
        try {
            validateTensors();
        } catch (IllegalArgumentException e) {
            if (usingGpu) {
                closeInterpreter();
                initCpu();
                validateTensors();
            } else {
                closeInterpreter();
                throw e;
            }
        }
        anchors = interpreter.getOutputTensor(0).shape()[2];
        output = ByteBuffer.allocateDirect(interpreter.getOutputTensor(0).numBytes()).order(ByteOrder.nativeOrder());
    }

    private boolean tryInitGpu(File cacheDir) {
        CompatibilityList compat = null;
        try {
            compat = new CompatibilityList();
            if (!compat.isDelegateSupportedOnThisDevice()) return false;
            GpuDelegate.Options opts = compat.getBestOptionsForThisDevice();
            opts.setPrecisionLossAllowed(true);
            opts.setInferencePreference(GpuDelegate.Options.INFERENCE_PREFERENCE_SUSTAINED_SPEED);
            if (cacheDir != null && cacheDir.isDirectory()) {
                opts.setSerializationParams(cacheDir.getAbsolutePath(), "yegnabirr_note_v1");
            }
            GpuDelegate delegate = new GpuDelegate(opts);
            Interpreter.Options io = new Interpreter.Options().addDelegate(delegate);
            interpreter = new Interpreter(model, io);
            gpuDelegate = delegate;
            usingGpu = true;
            gpuVerified = false;
            return true;
        } catch (Throwable ignored) {
            closeInterpreter();
            return false;
        } finally {
            if (compat != null) {
                try { compat.close(); } catch (Throwable ignored) {}
            }
        }
    }

    private void initCpu() {
        Interpreter.Options options = new Interpreter.Options().setNumThreads(
                Math.max(1, Math.min(4, Runtime.getRuntime().availableProcessors() - 1)));
        interpreter = new Interpreter(model, options);
        gpuDelegate = null;
        usingGpu = false;
        gpuVerified = false;
    }

    private void validateTensors() {
        int[] in = interpreter.getInputTensor(0).shape();
        int[] out = interpreter.getOutputTensor(0).shape();
        if (!Arrays.equals(in, new int[]{1, SIZE, SIZE, 3})
                || interpreter.getInputTensor(0).dataType() != DataType.FLOAT32
                || interpreter.getOutputTensor(0).dataType() != DataType.FLOAT32
                || out.length != 3 || out[0] != 1 || out[1] != 4 + labels.size()) {
            throw new IllegalArgumentException("Unexpected model tensors or label count");
        }
    }

    private void closeInterpreter() {
        if (interpreter != null) {
            try { interpreter.close(); } catch (Throwable ignored) {}
            interpreter = null;
        }
        if (gpuDelegate != null) {
            try { gpuDelegate.close(); } catch (Throwable ignored) {}
            gpuDelegate = null;
        }
        usingGpu = false;
    }

    boolean isUsingGpu() { return usingGpu; }

    Detection detect(byte[] nv21, int width, int height, int rotation) {
        long t0 = SystemClock.elapsedRealtime();
        prepare(nv21, width, height, rotation);
        long t1 = SystemClock.elapsedRealtime();
        runInterpreterSafe();
        long t2 = SystemClock.elapsedRealtime();

        int best = -1, second = -1;
        float bestScore = 0f, secondScore = 0f;
        for (int c = 0; c < labels.size(); c++) {
            int offset = (4 + c) * anchors * 4;
            float clsMax = 0f;
            int clsAnchor = -1;
            for (int a = 0; a < anchors; a++) {
                float confidence = output.getFloat(offset + a * 4);
                if (confidence > clsMax) {
                    clsMax = confidence;
                    clsAnchor = a;
                }
            }
            classBest[c] = clsMax;
            classAnchor[c] = clsAnchor;
            if (clsMax > bestScore) {
                second = best;
                secondScore = bestScore;
                best = c;
                bestScore = clsMax;
            } else if (clsMax > secondScore) {
                second = c;
                secondScore = clsMax;
            }
        }
        if (best < 0 || bestScore <= GUIDE_THRESHOLD) return null;

        int anchor = classAnchor[best];
        float x = coordinate(0, anchor), y = coordinate(1, anchor);
        float w = coordinate(2, anchor), h = coordinate(3, anchor);
        // TFLite YOLO exports can use normalized coordinates or input pixels.
        if (Math.max(Math.max(Math.abs(x), Math.abs(y)), Math.max(Math.abs(w), Math.abs(h))) <= 2f) {
            x *= SIZE; y *= SIZE; w *= SIZE; h *= SIZE;
        }
        if (!Float.isFinite(x) || !Float.isFinite(y) || !Float.isFinite(w) || !Float.isFinite(h)
                || w <= 0 || h <= 0) return null;

        float l = unit((x - w / 2f - left) / scaledW);
        float t = unit((y - h / 2f - top) / scaledH);
        float r = unit((x + w / 2f - left) / scaledW);
        float b = unit((y + h / 2f - top) / scaledH);
        if (r <= l || b <= t) return null;

        // Compute real upright aspect ratio using sensor pixel dimensions, not normalized [0,1].
        int uprightW = rotation % 180 == 0 ? width : height;
        int uprightH = rotation % 180 == 0 ? height : width;
        float boxPxW = (r - l) * uprightW;
        float boxPxH = (b - t) * uprightH;
        float aspectRatio = Math.max(boxPxW, boxPxH) / Math.max(1f, Math.min(boxPxW, boxPxH));

        FrameQuality.measure(nv21, width, height, rotation, l, t, r, b, quality);
        String secondLabel = second >= 0 ? labels.get(second) : "";
        return new Detection(labels.get(best), bestScore, secondLabel, secondScore,
                l, t, r, b, aspectRatio, quality.sharpness, quality.meanY,
                quality.sharp(), quality.exposureOk(), t1 - t0, t2 - t1);
    }

    private void runInterpreterSafe() {
        input.rewind();
        output.rewind();
        if (!usingGpu) {
            interpreter.run(input, output);
            return;
        }
        try {
            interpreter.run(input, output);
            if (!gpuVerified) {
                float probe0 = output.getFloat(0);
                float probeScore = output.getFloat(4 * anchors * 4);
                if (!Float.isFinite(probe0) || !Float.isFinite(probeScore)) {
                    throw new IllegalStateException("Non-finite GPU output");
                }
                gpuVerified = true;
            }
        } catch (Throwable ignored) {
            // Fall back permanently to CPU XNNPACK on incompatible GPU drivers.
            closeInterpreter();
            initCpu();
            input.rewind();
            output.rewind();
            interpreter.run(input, output);
        }
    }

    private float coordinate(int channel, int anchor) {
        return output.getFloat((channel * anchors + anchor) * 4);
    }

    private static float unit(float x) { return Math.max(0f, Math.min(1f, x)); }

    // Rotate into upright coordinates, letterbox, and convert NV21 to full-range RGB in [0,1].
    private void prepare(byte[] data, int w, int h, int rotation) {
        if (w != mappedWidth || h != mappedHeight || rotation != mappedRotation) {
            buildMapping(w, h, rotation);
        }
        // Only update the active letterbox region; padding stays pre-filled from buildMapping().
        int yEnd = top + scaledH;
        int xEnd = left + scaledW;
        for (int y = top; y < yEnd; y++) {
            int rowIdx = y * SIZE;
            int p = (rowIdx + left) * 3;
            for (int x = left; x < xEnd; x++) {
                int i = rowIdx + x;
                int yy = data[sourceY[i]] & 255;
                int uv = sourceUV[i];
                int v = (data[uv] & 255) - 128;
                int u = (data[uv + 1] & 255) - 128;
                pixels[p++] = normalized[clip(yy + ((359 * v + 128) >> 8))];
                pixels[p++] = normalized[clip(yy + ((-88 * u - 183 * v + 128) >> 8))];
                pixels[p++] = normalized[clip(yy + ((454 * u + 128) >> 8))];
            }
        }
        inputFloats.clear();
        inputFloats.put(pixels);
    }

    private void buildMapping(int w, int h, int rotation) {
        int uprightW = rotation % 180 == 0 ? w : h;
        int uprightH = rotation % 180 == 0 ? h : w;
        float scale = Math.min((float) SIZE / uprightW, (float) SIZE / uprightH);
        scaledW = Math.round(uprightW * scale);
        scaledH = Math.round(uprightH * scale);
        left = (SIZE - scaledW) / 2;
        top = (SIZE - scaledH) / 2;
        Arrays.fill(pixels, LETTERBOX_PAD);
        for (int y = 0; y < SIZE; y++) {
            int rowIdx = y * SIZE;
            for (int x = 0; x < SIZE; x++) {
                int i = rowIdx + x;
                if (x < left || x >= left + scaledW || y < top || y >= top + scaledH) {
                    sourceY[i] = -1;
                    continue;
                }
                int ux = Math.min(uprightW - 1, (int) ((x - left) / scale));
                int uy = Math.min(uprightH - 1, (int) ((y - top) / scale));
                int sx, sy;
                switch (rotation) {
                    case 90: sx = uy; sy = h - 1 - ux; break;
                    case 180: sx = w - 1 - ux; sy = h - 1 - uy; break;
                    case 270: sx = w - 1 - uy; sy = ux; break;
                    default: sx = ux; sy = uy;
                }
                sourceY[i] = sy * w + sx;
                sourceUV[i] = w * h + (sy / 2) * w + (sx & ~1);
            }
        }
        mappedWidth = w;
        mappedHeight = h;
        mappedRotation = rotation;
    }

    private static int clip(int x) { return Math.max(0, Math.min(255, x)); }

    @Override public void close() { closeInterpreter(); }
}
