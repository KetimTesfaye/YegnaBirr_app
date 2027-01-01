package et.yegnabirr;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.RectF;
import android.util.AttributeSet;
import android.view.View;

/** Draws the detection in the same center-cropped coordinates as the preview. */
public final class FocusOverlay extends View {
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF box = new RectF();
    private Detector.Detection detection;
    private String overrideLabel;
    private boolean locked;
    private int imageWidth, imageHeight;
    private float density;
    private String valueFormat = "%1$s birr";

    public FocusOverlay(Context context) {
        super(context);
        init(context);
    }

    public FocusOverlay(Context context, AttributeSet attrs) {
        super(context, attrs);
        init(context);
    }

    private void init(Context context) {
        density = getResources().getDisplayMetrics().density;
        valueFormat = context.getString(R.string.value_format);
        setClickable(true);
    }

    void setValueFormat(String format) {
        if (format != null && !format.isEmpty()) {
            valueFormat = format;
            invalidate();
        }
    }

    void update(Detector.Detection detection, boolean locked, int width, int height, int rotation) {
        update(detection, locked, null, width, height, rotation);
    }

    void update(Detector.Detection detection, boolean locked, String overrideLabel,
                int width, int height, int rotation) {
        this.detection = detection;
        this.locked = locked && detection != null;
        this.overrideLabel = overrideLabel;
        imageWidth = rotation % 180 == 0 ? width : height;
        imageHeight = rotation % 180 == 0 ? height : width;
        invalidate();
    }

    @Override protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        if (detection == null || imageWidth <= 0 || imageHeight <= 0) return;
        float scale = Math.max((float) getWidth() / imageWidth, (float) getHeight() / imageHeight);
        float dx = (getWidth() - imageWidth * scale) / 2f;
        float dy = (getHeight() - imageHeight * scale) / 2f;
        box.set(dx + detection.left * imageWidth * scale, dy + detection.top * imageHeight * scale,
                dx + detection.right * imageWidth * scale, dy + detection.bottom * imageHeight * scale);
        if (!box.intersect(0, 0, getWidth(), getHeight())) return;
        int color = locked ? 0xff54f5b2 : 0xffffce65;
        paint.setColor(color);
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(2 * density);
        canvas.drawRoundRect(box, 8 * density, 8 * density, paint);
        paint.setStrokeWidth(density);
        canvas.drawLine(box.left, box.centerY(), box.right, box.centerY(), paint);
        if (locked) {
            String shown = overrideLabel != null ? overrideLabel : detection.label;
            String label = valueFormat.replace("%1$s", shown);
            paint.setStyle(Paint.Style.FILL);
            paint.setTextSize(16 * density);
            float labelWidth = paint.measureText(label) + 16 * density;
            float labelHeight = 26 * density;
            float y = Math.max(0, box.top - labelHeight);
            float x = Math.min(box.left, Math.max(0, getWidth() - labelWidth));
            canvas.drawRect(x, y, x + labelWidth, y + labelHeight, paint);
            paint.setColor(Color.BLACK);
            canvas.drawText(label, x + 8 * density, y + 19 * density, paint);
        }
    }
}
