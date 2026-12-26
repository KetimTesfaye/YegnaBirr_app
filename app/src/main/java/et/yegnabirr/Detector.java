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
    private final Interpreter interpreter;
    private final ByteBuffer input = ByteBuffer.allocateDirect(SIZE * SIZE * 3 * 4).order(ByteOrder.nativeOrder());
    private final ByteBuffer output;
    private final List<String> labels = new ArrayList<>();
    private final int anchors;

    Detector(AssetManager assets) throws Exception {
        try (BufferedReader reader = new BufferedReader(new InputStreamReader(assets.open("labels.txt"), "UTF-8"))) {
            String line;
            while ((line = reader.readLine()) != null) if (!line.trim().isEmpty()) labels.add(line.trim());
        }
        MappedByteBuffer model;
        try (AssetFileDescriptor fd = assets.openFd("note.tflite");
             FileInputStream stream = new FileInputStream(fd.getFileDescriptor())) {
            model = stream.getChannel().map(FileChannel.MapMode.READ_ONLY, fd.getStartOffset(), fd.getDeclaredLength());
        }
        Interpreter.Options options = new Interpreter.Options().setNumThreads(4);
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

    String detect(byte[] nv21, int width, int height, int rotation) {
        prepare(nv21, width, height, rotation);
        input.rewind(); output.rewind();
        interpreter.run(input, output);
        int best = -1;
        float score = THRESHOLD;
        for (int c = 0; c < labels.size(); c++) {
            int offset = (4 + c) * anchors * 4;
            for (int a = 0; a < anchors; a++) {
                float confidence = output.getFloat(offset + a * 4);
                if (confidence > score) { score = confidence; best = c; }
            }
        }
        return best < 0 ? "" : labels.get(best);
    }

    // Rotate into upright coordinates, letterbox, and convert NV21 to RGB in [0,1].
    private void prepare(byte[] data, int w, int h, int rotation) {
        int uprightW = rotation % 180 == 0 ? w : h;
        int uprightH = rotation % 180 == 0 ? h : w;
        float scale = Math.min((float) SIZE / uprightW, (float) SIZE / uprightH);
        int scaledW = Math.round(uprightW * scale), scaledH = Math.round(uprightH * scale);
        int left = (SIZE - scaledW) / 2, top = (SIZE - scaledH) / 2;
        input.clear();
        float pad = 114f / 255f;
        for (int y = 0; y < SIZE; y++) {
            for (int x = 0; x < SIZE; x++) {
                if (x < left || x >= left + scaledW || y < top || y >= top + scaledH) {
                    input.putFloat(pad); input.putFloat(pad); input.putFloat(pad);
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
                int yy = Math.max(0, (data[sy * w + sx] & 255) - 16);
                int uv = w * h + (sy / 2) * w + (sx & ~1);
                int v = (data[uv] & 255) - 128, u = (data[uv + 1] & 255) - 128;
                int r = (298 * yy + 409 * v + 128) >> 8;
                int g = (298 * yy - 100 * u - 208 * v + 128) >> 8;
                int b = (298 * yy + 516 * u + 128) >> 8;
                input.putFloat(clamp(r)); input.putFloat(clamp(g)); input.putFloat(clamp(b));
            }
        }
    }
    private static float clamp(int x) { return Math.max(0, Math.min(255, x)) / 255f; }
    @Override public void close() { interpreter.close(); }
}
