package ru.wancheez.b216widgets;

import android.graphics.Canvas;
import android.graphics.ColorFilter;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.drawable.Drawable;
import ru.wancheez.b216widgets.WidgetSpec.Kind;

/** Local vector glyphs for views hosted by the launcher, the editor and the A/C app. */
final class WidgetIcon extends Drawable {
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path lines = new Path();
    private final boolean battery;
    private double charge = Double.NaN;

    WidgetIcon(Kind kind, int color) {
        paint.setStrokeWidth(2.2f);
        paint.setStrokeCap(Paint.Cap.ROUND);
        paint.setStrokeJoin(Paint.Join.ROUND);
        paint.setColor(color);
        battery = kind == Kind.battery || kind == Kind.batteryBar;
        if (battery) {
            lines.addRoundRect(3, 5, 40, 27, 4, 4, Path.Direction.CW);
            lines.moveTo(44, 13);
            lines.lineTo(44, 19);
        } else if (kind == Kind.recycle) {
            lines.moveTo(5, 24);
            lines.quadTo(2, 24, 2, 21);
            lines.lineTo(2, 14);
            lines.lineTo(7, 13);
            lines.lineTo(12, 6);
            lines.quadTo(14, 4, 17, 4);
            lines.lineTo(27, 4);
            lines.quadTo(30, 4, 32, 6);
            lines.lineTo(38, 13);
            lines.quadTo(46, 14, 46, 19);
            lines.lineTo(46, 23);
            lines.lineTo(42, 23);
            lines.addCircle(10, 24, 4, Path.Direction.CW);
            lines.addCircle(38, 24, 4, Path.Direction.CW);
            lines.moveTo(14, 24);
            lines.lineTo(25, 24);
            lines.cubicTo(36, 24, 36, 13, 25, 13);
            lines.lineTo(16, 13);
            lines.moveTo(20, 9);
            lines.lineTo(16, 13);
            lines.lineTo(20, 17);
        } else if (kind == Kind.defrost) {
            lines.addRoundRect(5, 9, 43, 29, 3, 3, Path.Direction.CW);
            for (int x = 14; x <= 34; x += 10) {
                lines.moveTo(x, 24);
                lines.cubicTo(x + 4, 18, x - 4, 16, x, 12);
                lines.moveTo(x, 6);
                lines.lineTo(x, 1.5f);
                lines.moveTo(x - 2.5f, 4);
                lines.lineTo(x, 1.5f);
                lines.lineTo(x + 2.5f, 4);
            }
        } else throw new IllegalArgumentException(kind.name());
    }

    void setCharge(double value) { charge = value; }
    void setColor(int color) { paint.setColor(color); }

    @Override public void draw(Canvas canvas) {
        Rect bounds = getBounds();
        float scale = Math.min(bounds.width() / 48f, bounds.height() / 32f);
        int save = canvas.save();
        canvas.translate(bounds.exactCenterX() - 24 * scale, bounds.exactCenterY() - 16 * scale);
        canvas.scale(scale, scale);
        paint.setStyle(Paint.Style.STROKE);
        canvas.drawPath(lines, paint);
        if (battery && charge > 0) {
            paint.setStyle(Paint.Style.FILL);
            canvas.drawRoundRect(6, 8, 6 + 31 * (float)charge / 100, 24, 2, 2, paint);
        }
        canvas.restoreToCount(save);
    }

    @Override public void setAlpha(int alpha) { paint.setAlpha(alpha); invalidateSelf(); }
    @Override public void setColorFilter(ColorFilter filter) { paint.setColorFilter(filter); invalidateSelf(); }
    @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }
}
