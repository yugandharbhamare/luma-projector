package dev.luma.home;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Rect;
import android.graphics.RectF;
import android.os.SystemClock;
import android.view.View;

/** A warm frame around the selected item of another app, and a small sign for each key that arrived. */
final class Marker extends View {
    private static final long KEY_MS = 700;
    private static final int LAMP = 0xFFFFD9A0;
    private final Paint frame = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path arrow = new Path();
    private final float unit;
    private final int[] at = new int[2];
    private Rect item;
    private String key = "";
    private long keyAt;

    Marker(Context context) {
        super(context);
        unit = context.getResources().getDisplayMetrics().heightPixels / 1080f;
        frame.setStyle(Paint.Style.STROKE);
        setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
    }

    void key(String pressed) {
        key = pressed;
        keyAt = SystemClock.uptimeMillis();
        invalidate();
        postInvalidateDelayed(KEY_MS);
    }

    void place(Rect box) {
        if (box == null ? item != null : !box.equals(item)) {
            item = box;
            invalidate();
        }
    }

    @Override
    protected void onDraw(Canvas canvas) {
        getLocationOnScreen(at);
        if (item != null) {
            RectF box = new RectF(item);
            box.offset(-at[0], -at[1]);
            box.inset(-7 * unit, -7 * unit);
            float corner = Math.min(20 * unit, box.height() / 2);
            frame.setColor(0x59FFD9A0);
            frame.setStrokeWidth(15 * unit);
            canvas.drawRoundRect(box, corner, corner, frame);
            frame.setColor(LAMP);
            frame.setStrokeWidth(5 * unit);
            canvas.drawRoundRect(box, corner, corner, frame);
        }
        if (!key.isEmpty() && SystemClock.uptimeMillis() - keyAt < KEY_MS) {
            drawKey(canvas);
        }
    }

    private void drawKey(Canvas canvas) {
        float x = getWidth() / 2f, y = getHeight() - 90 * unit, size = 17 * unit;
        fill.setColor(0xB31A2142);
        canvas.drawCircle(x, y, 44 * unit, fill);
        fill.setColor(LAMP);
        if (key.equals("ok")) {
            canvas.drawCircle(x, y, size * 0.8f, fill);
            return;
        }
        float turn = key.equals("up") ? 0 : key.equals("right") ? 90 : key.equals("down") ? 180 : 270;
        frame.setColor(LAMP);
        frame.setStrokeWidth(7 * unit);
        frame.setStrokeCap(Paint.Cap.ROUND);
        arrow.rewind();
        arrow.moveTo(x - size, y + size / 2);
        arrow.lineTo(x, y - size / 2);
        arrow.lineTo(x + size, y + size / 2);
        canvas.save();
        canvas.rotate(turn, x, y);
        canvas.drawPath(arrow, frame);
        canvas.restore();
    }
}
