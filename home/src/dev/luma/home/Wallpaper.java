package dev.luma.home;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapShader;
import android.graphics.Canvas;
import android.graphics.ColorMatrix;
import android.graphics.ColorMatrixColorFilter;
import android.graphics.LinearGradient;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.graphics.ColorFilter;
import android.graphics.Rect;
import android.graphics.Shader;
import android.graphics.drawable.Drawable;
import android.os.SystemClock;
import android.view.View;

import java.util.Collections;
import java.util.Set;
import java.util.WeakHashMap;

/**
 * A photo that drifts slowly, and the glass that lies on it.
 * The projector is too slow to blur the screen live. Each photo is blurred once, very small, and every piece of glass
 * shows the matching part of that copy, so it moves with the photo.
 */
final class Wallpaper extends View {
    /** The photo moves only a few pixels a second, so more frames would cost power and show nothing. */
    static final long FRAME_MS = 50;
    private static final long CALM_FRAME_MS = 100;
    private static final long FADE_MS = 1600;
    private static final double DRIFT_MS = 90_000;
    private static final int SOFT_WIDTH = 96;

    private static final class Layer {
        final Bitmap sharp;
        final Bitmap soft;
        final Paint softPaint = new Paint(Paint.FILTER_BITMAP_FLAG | Paint.ANTI_ALIAS_FLAG);

        Layer(Bitmap sharp) {
            this.sharp = sharp;
            soft = soften(sharp);
            softPaint.setShader(new BitmapShader(soft, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP));
        }
    }

    private final Paint photo = new Paint(Paint.FILTER_BITMAP_FLAG);
    private final Matrix place = new Matrix();
    private final Matrix soft = new Matrix();
    private final Set<View> glass = Collections.newSetFromMap(new WeakHashMap<>());
    private Layer now, before;
    private long fadeStart;
    private long movedMs, lastFrame;
    private boolean moving;
    private boolean covered;
    private boolean calm;
    private final Runnable nextFrame = this::refresh;

    Wallpaper(Context context) {
        super(context);
    }

    /** Prepares a photo off the main thread. */
    static Object prepare(Bitmap sharp) {
        return new Layer(sharp);
    }

    void show(Object prepared) {
        before = now;
        now = (Layer) prepared;
        fadeStart = SystemClock.uptimeMillis();
        refresh();
    }

    boolean isEmpty() {
        return now == null;
    }

    /** Moves only while Home is on screen, and never when the owner turned animations off in Android. */
    void setMoving(boolean on) {
        moving = on && ValueAnimator.areAnimatorsEnabled();
        lastFrame = 0;
        refresh();
    }

    /** Draws half as often, for when the projector struggles. */
    void setCalm(boolean on) {
        calm = on;
    }

    /** Turns the whole photo to frosted glass, behind All Apps and Phones. */
    void setCovered(boolean on) {
        covered = on;
        refresh();
    }

    private void refresh() {
        invalidate();
        for (View view : glass) {
            view.invalidate();
        }
    }

    private float fade() {
        return before == null ? 1 : Math.min(1, (SystemClock.uptimeMillis() - fadeStart) / (float) FADE_MS);
    }

    @Override
    protected void onDraw(Canvas canvas) {
        if (now == null) {
            return;
        }
        long time = SystemClock.uptimeMillis();
        if (moving && lastFrame != 0) {
            movedMs += Math.min(time - lastFrame, 200);
        }
        lastFrame = time;
        float fade = fade();
        if (fade == 1) {
            before = null;
        } else {
            drawLayer(canvas, before, 255);
        }
        drawLayer(canvas, now, Math.round(255 * fade));
        if (before != null || moving) {
            // One waiting frame at a time. Without this, every new photo would start one more endless chain of them.
            removeCallbacks(nextFrame);
            postDelayed(nextFrame, before != null ? 16 : calm ? CALM_FRAME_MS : FRAME_MS);
        }
    }

    private void drawLayer(Canvas canvas, Layer layer, int alpha) {
        place(layer.sharp.getWidth(), layer.sharp.getHeight());
        if (covered) {
            layer.softPaint.setAlpha(alpha);
            drawSoft(canvas, layer, 0, 0, getWidth(), getHeight(), 0);
            canvas.drawColor(Math.round(alpha * 0.45f) << 24 | 0x0A0D18);
        } else {
            photo.setAlpha(alpha);
            canvas.drawBitmap(layer.sharp, place, photo);
        }
    }

    /** Where the photo is now: a slow, endless loop that never shows an edge. */
    private void place(int width, int height) {
        double turn = movedMs / DRIFT_MS * 2 * Math.PI;
        float cover = Math.max((float) getWidth() / width, (float) getHeight() / height);
        float scale = cover * (1.09f + 0.05f * (float) Math.sin(turn));
        float spareX = getWidth() - width * scale, spareY = getHeight() - height * scale;
        place.setScale(scale, scale);
        place.postTranslate(spareX * (0.5f + 0.45f * (float) Math.cos(turn)),
                spareY * (0.5f + 0.35f * (float) Math.sin(turn * 2)));
    }

    /** Draws the blurred photo in a rounded box. The box's corner is at x, y on the screen. */
    private void drawSoft(Canvas canvas, Layer layer, float x, float y, float width, float height, float corner) {
        soft.setScale((float) layer.sharp.getWidth() / layer.soft.getWidth(),
                (float) layer.sharp.getHeight() / layer.soft.getHeight());
        soft.postConcat(place);
        soft.postTranslate(-x, -y);
        layer.softPaint.getShader().setLocalMatrix(soft);
        canvas.drawRoundRect(0, 0, width, height, corner, corner, layer.softPaint);
    }

    /** A background of glass for one view. */
    Drawable glass(View view, float corner, int tint) {
        glass.add(view);
        return new Glass(view, corner, tint);
    }

    private final class Glass extends Drawable {
        private final View view;
        private final float corner;
        private final Paint tint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint shine = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint rim = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final int[] at = new int[2];

        Glass(View view, float corner, int colour) {
            this.view = view;
            this.corner = corner;
            tint.setColor(colour);
            rim.setStyle(Paint.Style.STROKE);
            rim.setStrokeWidth(Math.max(1.5f, corner / 16));
        }

        @Override
        protected void onBoundsChange(Rect box) {
            // Light falls from the top left: a bright edge there, a faint one opposite, and a soft shine on top.
            rim.setShader(new LinearGradient(0, 0, box.width(), box.height(),
                    new int[] {0xB3FFFFFF, 0x26FFFFFF, 0x1AFFFFFF, 0x73FFFFFF}, new float[] {0, 0.35f, 0.7f, 1},
                    Shader.TileMode.CLAMP));
            shine.setShader(new LinearGradient(0, 0, 0, box.height(), 0x2EFFFFFF, 0x05FFFFFF, Shader.TileMode.CLAMP));
        }

        @Override
        public void draw(Canvas canvas) {
            float width = getBounds().width(), height = getBounds().height();
            float round = Math.min(corner, height / 2);
            if (now != null) {
                view.getLocationInWindow(at);
                if (before != null) {
                    draw(canvas, before, 255, width, height, round);
                }
                draw(canvas, now, Math.round(255 * fade()), width, height, round);
            }
            canvas.drawRoundRect(0, 0, width, height, round, round, tint);
            canvas.drawRoundRect(0, 0, width, height, round, round, shine);
            float inset = rim.getStrokeWidth() / 2;
            canvas.drawRoundRect(inset, inset, width - inset, height - inset, round - inset, round - inset, rim);
        }

        private void draw(Canvas canvas, Layer layer, int alpha, float width, float height, float round) {
            place(layer.sharp.getWidth(), layer.sharp.getHeight());
            layer.softPaint.setAlpha(alpha);
            drawSoft(canvas, layer, at[0], at[1], width, height, round);
        }

        @Override
        public void setAlpha(int alpha) { }

        @Override
        public void setColorFilter(ColorFilter filter) { }

        @Override
        public int getOpacity() {
            return PixelFormat.TRANSLUCENT;
        }
    }

    /** A tiny, blurred, slightly darker and richer copy. */
    private static Bitmap soften(Bitmap sharp) {
        int width = SOFT_WIDTH, height = Math.max(1, SOFT_WIDTH * sharp.getHeight() / sharp.getWidth());
        // Halving first averages all pixels. One big step would skip most of them.
        Bitmap small = sharp;
        while (small.getWidth() > width * 2) {
            small = Bitmap.createScaledBitmap(small, small.getWidth() / 2, Math.max(1, small.getHeight() / 2), true);
        }
        Bitmap soft = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888);
        ColorMatrix colours = new ColorMatrix();
        colours.setSaturation(1.45f);
        ColorMatrix darker = new ColorMatrix();
        darker.setScale(0.78f, 0.78f, 0.78f, 1);
        colours.postConcat(darker);
        Paint paint = new Paint(Paint.FILTER_BITMAP_FLAG);
        paint.setColorFilter(new ColorMatrixColorFilter(colours));
        new Canvas(soft).drawBitmap(small, null, new Rect(0, 0, width, height), paint);
        int[] pixels = new int[width * height];
        soft.getPixels(pixels, 0, width, 0, 0, width, height);
        for (int pass = 0; pass < 3; pass++) {
            pixels = blurRows(pixels, width, height);
            pixels = blurRows(pixels, height, width);
        }
        soft.setPixels(pixels, 0, width, 0, 0, width, height);
        return soft;
    }

    /** Averages each pixel with its neighbours in the row and turns the picture on its side, so two calls blur both ways. */
    private static int[] blurRows(int[] in, int width, int height) {
        int reach = 2;
        int[] out = new int[in.length];
        for (int y = 0; y < height; y++) {
            for (int x = 0; x < width; x++) {
                int red = 0, green = 0, blue = 0;
                for (int i = -reach; i <= reach; i++) {
                    int pixel = in[y * width + Math.max(0, Math.min(width - 1, x + i))];
                    red += pixel >> 16 & 255;
                    green += pixel >> 8 & 255;
                    blue += pixel & 255;
                }
                int count = 2 * reach + 1;
                out[x * height + y] = 0xFF000000 | red / count << 16 | green / count << 8 | blue / count;
            }
        }
        return out;
    }
}
