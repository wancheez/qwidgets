package ru.q05local.stockcard;

import android.graphics.Canvas;
import android.graphics.ColorFilter;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.graphics.RectF;
import android.graphics.drawable.Drawable;

/** Selected circular-dial design. Presentation only; never sends vehicle commands. */
public final class WiperLevelDrawable extends Drawable {
    private final int level;
    private final boolean light;
    private final float density;
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Drawable wiper;
    private final RectF ring = new RectF(9, 9, 87, 87);
    private int alpha = 255;

    /** The caller supplies a stock windshield drawable, not a newly drawn substitute. */
    public WiperLevelDrawable(int level, float density, Drawable stockWiper) {
        this(level, density, stockWiper, false);
    }

    public WiperLevelDrawable(int level, float density, Drawable stockWiper, boolean light) {
        this.light = light;
        if (level < 1 || level > 5) throw new IllegalArgumentException("Level must be 1..5");
        if (!(density > 0) || Float.isInfinite(density))
            throw new IllegalArgumentException("Finite positive density required");
        if (stockWiper == null) throw new IllegalArgumentException("Stock wiper drawable required");
        this.level = level;
        this.density = density;
        Drawable.ConstantState source = stockWiper.getConstantState();
        wiper = (source == null ? stockWiper : source.newDrawable()).mutate();
        paint.setStrokeCap(Paint.Cap.ROUND);
    }

    @Override public void draw(Canvas canvas) {
        boolean selected = false, enabled = false;
        for (int state : getState()) {
            selected |= state == android.R.attr.state_selected;
            enabled |= state == android.R.attr.state_enabled;
        }
        int color = light ? (selected ? 0xff8e580c : 0xff355679)
                : (selected ? 0xffffcf80 : 0xffeeeeef);
        float enabledAlpha = enabled ? 1f : .35f;
        int save = canvas.save();
        float scale = Math.min(getBounds().width() / 96f, getBounds().height() / 96f);
        canvas.translate(getBounds().exactCenterX() - 48 * scale,
                getBounds().exactCenterY() - 48 * scale);
        canvas.scale(scale, scale);
        if (selected) {
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(color);
            paint.setAlpha(Math.round(alpha * .08f * enabledAlpha));
            canvas.drawCircle(48, 48, 44, paint);
        }
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(4.4f);
        for (int i = 0; i < 5; i++) {
            paint.setColor(color);
            paint.setAlpha(Math.round(alpha * (i < level ? 1f : .22f) * enabledAlpha));
            // First segment is centred at twelve o'clock; levels advance clockwise.
            canvas.drawArc(ring, -119 + i * 72, 58, false, paint);
        }
        wiper.setTint(color);
        wiper.setAlpha(Math.round(alpha * enabledAlpha));
        wiper.setBounds(28, 28, 68, 68);
        wiper.draw(canvas);
        canvas.restoreToCount(save);
    }

    @Override public boolean isStateful() { return true; }
    @Override protected boolean onStateChange(int[] state) { invalidateSelf(); return true; }
    @Override public void setAlpha(int alpha) { this.alpha = Math.max(0, Math.min(255, alpha)); invalidateSelf(); }
    @Override public void setColorFilter(ColorFilter filter) {
        paint.setColorFilter(filter); wiper.setColorFilter(filter); invalidateSelf();
    }
    @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }
    @Override public int getIntrinsicWidth() { return Math.round(72 * density); }
    @Override public int getIntrinsicHeight() { return Math.round(72 * density); }
}
