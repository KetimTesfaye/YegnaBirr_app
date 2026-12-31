package et.yegnabirr;

import android.content.res.AssetFileDescriptor;
import android.content.res.AssetManager;
import java.io.BufferedReader;
import java.io.FileInputStream;
import java.io.InputStreamReader;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.MappedByteBuffer;
import java.nio.channels.FileChannel;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import org.tensorflow.lite.DataType;
import org.tensorflow.lite.Interpreter;

/** Runs the supplied float32 YOLO detection export on camera frames. */
final class Detector implements AutoCloseable {
    private static final int SIZE = 512;
    private static final float THRESHOLD = 0.60f;
    private static final float GUIDE_THRESHOLD = 0.38f;
    private final Interpreter interpreter;
    private final ByteBuffer input = ByteBuffer.allocateDirect(SIZE * SIZE * 3 * 4).order(ByteOrder.nativeOrder());
    private final ByteBuffer output;
    private final List<String> labels = new ArrayList<>();
    private final int anchors;
    private final float[] pixels = new float[SIZE * SIZE * 3];
    private final int[] sourceY = new int[SIZE * SIZE], sourceUV = new int[SIZE * SIZE];
    private final float[] normalized = new float[256];
    private int mappedWidth, mappedHeight, mappedRotation;
    private int scaledW, scaledH, left, top;

    /** Box coordinates are normalized in the upright camera image. */
    static final class Detection {
        final String label;
        final float score, left, top, right, bottom;
        Detection(String label, float score, float left, float top, float right, float bottom) {
            this.label = label; this.score = score;
            this.left = left; this.top = top; this.right = right; this.bottom = bottom;
        }
        boolean confirmed() { return score >= THRESHOLD; }
    }

    Detector(AssetManager assets) throws Exception {
        for (int i = 0; i < normalized.length; i++) normalized[i] = i / 255f;
        try (BufferedReader reader = new BufferedReader(new InputStreamReader(assets.open("labels.txt"), "UTF-8"))) {
            String line;
            while ((line = reader.readLine()) != null) if (!line.trim().isEmpty()) labels.add(line.trim());
        }
        MappedByteBuffer model;
        try (AssetFileDescriptor fd = assets.openFd("note.tflite");
             FileInputStream stream = new FileInputStream(fd.getFileDescriptor())) {
            model = stream.getChannel().map(FileChannel.MapMode.READ_ONLY, fd.getStartOffset(), fd.getDeclaredLength());
        }
        Interpreter.Options options = new Interpreter.Options().setNumThreads(
                Math.max(1, Math.min(4, Runtime.getRuntime().availableProcessors() - 1)));
        interpreter = new Interpreter(model, options);
        int[] in = interpreter.getInputTensor(0).shape();
        int[] out = interpreter.getOutputTensor(0).shape();
        if (!Arrays.equals(in, new int[]{1, SIZE, SIZE, 3})
                || interpreter.getInputTensor(0).dataType() != DataType.FLOAT32
                || interpreter.getOutputTensor(0).dataType() != DataType.FLOAT32
                || out.length != 3 || out[0] != 1 || out[1] != 4 + labels.size()) {
            interpreter.close();
            throw new IllegalArgumentException("Unexpected model tensors or label count");
        }
        anchors = out[2];
        output = ByteBuffer.allocateDirect(interpreter.getOutputTensor(0).numBytes()).order(ByteOrder.nativeOrder());
    }

    Detection detect(byte[] nv21, int width, int height, int rotation) {
        prepare(nv21, width, height, rotation);
        input.rewind(); output.rewind();
        interpreter.run(input, output);
        int best = -1, anchor = -1;
        float score = GUIDE_THRESHOLD;
        for (int c = 0; c < labels.size(); c++) {
            int offset = (4 + c) * anchors * 4;
            for (int a = 0; a < anchors; a++) {
                float confidence = output.getFloat(offset + a * 4);
                if (confidence > score) { score = confidence; best = c; anchor = a; }
            }
        }
        if (best < 0) return null;
        float x = coordinate(0, anchor), y = coordinate(1, anchor);
        float w = coordinate(2, anchor), h = coordinate(3, anchor);
        // TFLite YOLO exports can use normalized coordinates or input pixels.
        if (Math.max(Math.max(Math.abs(x), Math.abs(y)), Math.max(Math.abs(w), Math.abs(h))) <= 2f) {
            x *= SIZE; y *= SIZE; w *= SIZE; h *= SIZE;
        }
        if (!Float.isFinite(x) || !Float.isFinite(y) || !Float.isFinite(w) || !Float.isFinite(h)
                || w <= 0 || h <= 0) return null;
        float l = unit((x - w / 2 - left) / scaledW);
        float t = unit((y - h / 2 - top) / scaledH);
        float r = unit((x + w / 2 - left) / scaledW);
        float b = unit((y + h / 2 - top) / scaledH);
        if (r <= l || b <= t) return null;
        return new Detection(labels.get(best), score, l, t, r, b);
    }

    private float coordinate(int channel, int anchor) {
        return output.getFloat((channel * anchors + anchor) * 4);
    }
    private static float unit(float x) { return Math.max(0f, Math.min(1f, x)); }

    // Rotate into upright coordinates, letterbox, and convert NV21 to RGB in [0,1].
    private void prepare(byte[] data, int w, int h, int rotation) {
        if (w != mappedWidth || h != mappedHeight || rotation != mappedRotation) {
            buildMapping(w, h, rotation);
        }
        // Reuse both the coordinate map and the RGB array across frames.
        int p = 0;
        float pad = 114f / 255f;
        for (int i = 0; i < sourceY.length; i++) {
            int yi = sourceY[i];
            if (yi < 0) {
                pixels[p++] = pad; pixels[p++] = pad; pixels[p++] = pad;
                continue;
            }
            int yy = Math.max(0, (data[yi] & 255) - 16);
            int uv = sourceUV[i];
            int v = (data[uv] & 255) - 128, u = (data[uv + 1] & 255) - 128;
            pixels[p++] = normalized[clip((298 * yy + 409 * v + 128) >> 8)];
            pixels[p++] = normalized[clip((298 * yy - 100 * u - 208 * v + 128) >> 8)];
            pixels[p++] = normalized[clip((298 * yy + 516 * u + 128) >> 8)];
        }
        input.clear();
        input.asFloatBuffer().put(pixels);
    }

    private void buildMapping(int w, int h, int rotation) {
        int uprightW = rotation % 180 == 0 ? w : h;
        int uprightH = rotation % 180 == 0 ? h : w;
        float scale = Math.min((float) SIZE / uprightW, (float) SIZE / uprightH);
        scaledW = Math.round(uprightW * scale); scaledH = Math.round(uprightH * scale);
        left = (SIZE - scaledW) / 2; top = (SIZE - scaledH) / 2;
        for (int y = 0; y < SIZE; y++) {
            for (int x = 0; x < SIZE; x++) {
                int i = y * SIZE + x;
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
        mappedWidth = w; mappedHeight = h; mappedRotation = rotation;
    }
    private static int clip(int x) { return Math.max(0, Math.min(255, x)); }
    @Override public void close() { interpreter.close(); }
}
