package dev.luma.home;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapShader;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.text.TextPaint;
import android.text.TextUtils;
import android.view.View;

/** One app. It draws itself in a single view, which keeps focus movement cheap on the projector. */
final class Tile extends View {
    private static final long FOCUS_MS = 120;
    final Apps.App app;
    private final float unit;
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
    private final TextPaint text = new TextPaint(Paint.ANTI_ALIAS_FLAG);

    Tile(Context context, Apps.App app, float unit) {
        super(context);
        this.app = app;
        this.unit = unit;
        setId(View.generateViewId());
        setFocusable(true);
        setDefaultFocusHighlightEnabled(false);
        setContentDescription(app.name);
        text.setColor(0xFFF4F1EC);
        text.setTextSize(28 * unit);
        text.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        text.setTextAlign(Paint.Align.CENTER);
    }

    @Override
    protected void onFocusChanged(boolean focused, int direction, android.graphics.Rect from) {
        super.onFocusChanged(focused, direction, from);
        float scale = focused ? 1.06f : 1f;
        animate().scaleX(scale).scaleY(scale).setDuration(FOCUS_MS);
        setTranslationZ(focused ? 12 * unit : 0);
        invalidate();
    }

    @Override
    protected void onDraw(Canvas canvas) {
        int width = getWidth(), height = getHeight();
        float corner = 22 * unit;
        Bitmap art = app.art;
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(art == null ? 0xFF1C2238 : app.banner ? 0xFFFFFFFF : app.tint);
        // The banner was drawn at tile size, so a shader rounds its corners without clipping.
        paint.setShader(art != null && app.banner
                ? new BitmapShader(art, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP) : null);
        canvas.drawRoundRect(0, 0, width, height, corner, corner, paint);
        paint.setShader(null);
        if (art == null) {
            CharSequence name = TextUtils.ellipsize(app.name, text, width - 32 * unit, TextUtils.TruncateAt.END);
            canvas.drawText(name, 0, name.length(), width / 2f, height / 2f + 10 * unit, text);
        } else if (!app.banner) {
            canvas.drawBitmap(art, (width - art.getWidth()) / 2f, (height - art.getHeight()) / 2f, paint);
        }
        if (isFocused()) {
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(6 * unit);
            paint.setColor(0xFFFFFFFF);
            float inset = 3 * unit;
            canvas.drawRoundRect(inset, inset, width - inset, height - inset, corner - inset, corner - inset, paint);
        }
    }
}
