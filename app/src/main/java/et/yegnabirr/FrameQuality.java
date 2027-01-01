package et.yegnabirr;

/** Zero-allocation NV21 luminance sharpness and exposure check inside a detected box. */
final class FrameQuality {
    static final float MIN_SHARPNESS = 80f;
    static final float MIN_MEAN_Y = 22f;
    static final float MAX_MEAN_Y = 238f;
    private static final int SAMPLE_STEP = 3;

    static final class Metrics {
        float sharpness;
        float meanY;
        int samples;

        boolean sharp() { return samples >= 24 && sharpness >= MIN_SHARPNESS; }
        boolean exposureOk() { return samples >= 24 && meanY >= MIN_MEAN_Y && meanY <= MAX_MEAN_Y; }
        boolean ok() { return sharp() && exposureOk(); }
    }

    private FrameQuality() {}

    /**
     * Measures strided Laplacian variance and mean luminance on the raw NV21 Y plane
     * inside the upright normalized box [left, top, right, bottom].
     */
    static void measure(byte[] nv21, int width, int height, int rotation,
                        float left, float top, float right, float bottom, Metrics out) {
        out.sharpness = 0f;
        out.meanY = 0f;
        out.samples = 0;
        if (nv21 == null || width < 4 || height < 4 || nv21.length < width * height) return;

        int uprightW = rotation % 180 == 0 ? width : height;
        int uprightH = rotation % 180 == 0 ? height : width;
        int ux0 = clamp(Math.round(left * uprightW), 0, uprightW - 1);
        int uy0 = clamp(Math.round(top * uprightH), 0, uprightH - 1);
        int ux1 = clamp(Math.round(right * uprightW), 0, uprightW - 1);
        int uy1 = clamp(Math.round(bottom * uprightH), 0, uprightH - 1);

        int ax = sensorX(ux0, uy0, width, height, rotation);
        int ay = sensorY(ux0, uy0, width, height, rotation);
        int bx = sensorX(ux1, uy1, width, height, rotation);
        int by = sensorY(ux1, uy1, width, height, rotation);

        int sx0 = clamp(Math.min(ax, bx), 1, width - 2);
        int sx1 = clamp(Math.max(ax, bx), 1, width - 2);
        int sy0 = clamp(Math.min(ay, by), 1, height - 2);
        int sy1 = clamp(Math.max(ay, by), 1, height - 2);
        if (sx1 - sx0 < 6 || sy1 - sy0 < 6) return;

        // Shrink ROI slightly inward so background edges don't artificially inflate sharpness.
        int padX = Math.max(1, (sx1 - sx0) / 10);
        int padY = Math.max(1, (sy1 - sy0) / 10);
        sx0 = clamp(sx0 + padX, 1, width - 2);
        sx1 = clamp(sx1 - padX, 1, width - 2);
        sy0 = clamp(sy0 + padY, 1, height - 2);
        sy1 = clamp(sy1 - padY, 1, height - 2);
        if (sx1 <= sx0 || sy1 <= sy0) return;

        double sumY = 0;
        double sumLap = 0;
        double sumLapSq = 0;
        int n = 0;
        for (int y = sy0; y <= sy1; y += SAMPLE_STEP) {
            int row = y * width;
            for (int x = sx0; x <= sx1; x += SAMPLE_STEP) {
                int i = row + x;
                int c = nv21[i] & 255;
                int l = nv21[i - 1] & 255;
                int r = nv21[i + 1] & 255;
                int u = nv21[i - width] & 255;
                int d = nv21[i + width] & 255;
                int lap = (c << 2) - l - r - u - d;
                sumY += c;
                sumLap += lap;
                sumLapSq += (double) lap * lap;
                n++;
            }
        }
        if (n <= 0) return;
        double meanLap = sumLap / n;
        double variance = (sumLapSq / n) - (meanLap * meanLap);
        out.meanY = (float) (sumY / n);
        out.sharpness = (float) Math.max(0.0, variance);
        out.samples = n;
    }

    private static int sensorX(int ux, int uy, int w, int h, int rotation) {
        switch (rotation) {
            case 90: return uy;
            case 180: return w - 1 - ux;
            case 270: return w - 1 - uy;
            default: return ux;
        }
    }

    private static int sensorY(int ux, int uy, int w, int h, int rotation) {
        switch (rotation) {
            case 90: return h - 1 - ux;
            case 180: return h - 1 - uy;
            case 270: return ux;
            default: return uy;
        }
    }

    private static int clamp(int v, int min, int max) {
        return Math.max(min, Math.min(max, v));
    }
}
