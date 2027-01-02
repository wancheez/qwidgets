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
    private final boolean wide;
    private double charge = Double.NaN;

    WidgetIcon(Kind kind, int color) {
        paint.setStrokeWidth(2.2f);
        paint.setStrokeCap(Paint.Cap.ROUND);
        paint.setStrokeJoin(Paint.Join.ROUND);
        paint.setColor(color);
        battery = kind == Kind.battery || kind == Kind.batteryBar;
        wide = battery || kind == Kind.recycle || kind == Kind.defrost;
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
        } else {
            paint.setStrokeWidth(1.8f);
            glyph(kind);
        }
    }

    // 24-unit paths need no resources from the package hosting the view.
    private void line(float x, float y, float... points) {
        lines.moveTo(x, y);
        for (int i = 0; i < points.length; i += 2) lines.lineTo(points[i], points[i+1]);
    }

    private void glyph(Kind kind) {
        switch (kind) {
            case chargeRange:
                lines.addRoundRect(1,6,20,18,2,2,Path.Direction.CW);
                line(23,10,23,14);
                for (int i = 5; i <= 13; i += 4) line(i,10,i,14);
                break;
            case cabin:
                line(3,11,6,5,18,5,21,11,21,19,18,19,18,17,6,17,6,19,3,19,3,11,21,11);
                line(6,14,8,14); line(16,14,18,14); break;
            case cpuLoad:
                lines.addRoundRect(5,5,19,19,2,2,Path.Direction.CW);
                lines.addRect(9,9,15,15,Path.Direction.CW);
                for (int i = 8; i <= 16; i += 4) {
                    line(i,2,i,5); line(i,19,i,22); line(2,i,5,i); line(19,i,22,i);
                }
                break;
            case memoryAvailable: case memoryUsed:
                lines.addRoundRect(1,6,23,17,2,2,Path.Direction.CW);
                for (int i = 6; i <= 18; i += 4) { line(i,10,i,13); line(i,17,i,19); }
                break;
            case storageAvailable: case storageUsed:
                lines.addRoundRect(2,12,22,20,2,2,Path.Direction.CW);
                line(2,14,6,5,18,5,22,14); line(6,16,7,16); line(16,16,18,16); break;
            case cpuTemperature: case temperatures: case outside: case setTemp:
                line(9,12,9,5); lines.cubicTo(9,1,15,1,15,5); lines.lineTo(15,12);
                lines.arcTo(6,11,18,23,-60,300,false);
                line(12,7,12,17); line(18,6,21,6); line(18,10,20,10); break;
            case pmOutside: case pmInside:
                line(2,8,13,8); lines.cubicTo(17,8,17,2,13,3);
                line(4,12,19,12); lines.cubicTo(23,12,23,5,19,7);
                line(2,16,13,16); lines.cubicTo(17,16,17,22,13,21); break;
            case tripConsumption:
                line(14,2,3,14,11,14,10,22,21,9,13,9,14,2); break;
            case uptime: case tripTime: case clock:
                lines.addCircle(12,12,10,Path.Direction.CW); line(12,6,12,12,16,14); break;
            case cpuFrequency: case tripSpeed: case odometer:
                lines.arcTo(2,4,22,24,150,240,true); line(12,15,17,9);
                lines.addCircle(12,15,1.4f,Path.Direction.CW); break;
            case range: case tripDistance: case tripSummary:
                lines.addCircle(6,19,3,Path.Direction.CW); lines.addCircle(18,5,3,Path.Direction.CW);
                line(15,5,7,5); lines.cubicTo(2,5,2,12,7,12);
                lines.lineTo(17,12); lines.cubicTo(22,12,22,19,17,19); lines.lineTo(9,19); break;
            case date: case weekday:
                lines.addRoundRect(3,5,21,21,3,3,Path.Direction.CW);
                line(3,10,21,10); line(8,3,8,7); line(16,3,16,7); break;
            case rain:
                lines.moveTo(12,2); lines.cubicTo(-12,29,36,29,12,2); break;
            case heatDriver: case heatPassenger: case ventDriver: case ventPassenger:
                line(2,4,6,4,9,15,21,15,21,19,6,19,2,4); line(9,22,19,22);
                for (int i = 12; i <= 20; i += 4) {
                    lines.moveTo(i,11); lines.cubicTo(i+2,8,i-2,7,i,4);
                    if (kind == Kind.ventDriver || kind == Kind.ventPassenger) line(i-1,10,i,12,i+1,10);
                }
                break;
            case airPower:
                lines.arcTo(3,3,21,21,-55,290,true); line(12,2,12,12); break;
            case leavingLock:
                lines.addRoundRect(4,10,20,22,3,3,Path.Direction.CW);
                lines.arcTo(7,2,17,18,180,180,true); line(12,15,12,17); break;
            case service: case sensitivity:
                lines.moveTo(2,7); lines.quadTo(12,1,22,7); lines.lineTo(18,19);
                lines.quadTo(12,17,6,19); lines.close(); line(12,18,18,10); break;
            case autoAir: case fan:
                for (int i=0; i<3; i++) {
                    lines.moveTo(12,12); lines.cubicTo(0,0,20,-2,12,12);
                    android.graphics.Matrix rotate = new android.graphics.Matrix();
                    rotate.setRotate(120,12,12);
                    lines.transform(rotate);
                }
                break;
            case ac: snowflake(); break;
            case weather: case hourly: case compactForecast: case forecast: cloud(); break;
            case prevTrack: line(19,5,8,12,19,19,19,5); line(5,5,5,19); break;
            case nextTrack: line(5,5,16,12,5,19,5,5); line(19,5,19,19); break;
            case playPause: line(7,4,20,12,7,20,7,4); break;
            case cover: case track: case source:
                line(9,17,9,5,21,2,21,14);
                lines.addCircle(5.5f,17,3.5f,Path.Direction.CW);
                lines.addCircle(17.5f,14,3.5f,Path.Direction.CW); break;
            case shortcut:
                lines.addRoundRect(3,3,21,21,4,4,Path.Direction.CW); line(9,15,15,9,9,9); line(15,9,15,15); break;
            default: throw new IllegalArgumentException(kind.name());
        }
    }

    private void cloud() {
        lines.moveTo(6,19);
        lines.cubicTo(0,19,0,10,6,10); lines.cubicTo(7,3,18,3,18,11);
        lines.cubicTo(24,11,24,19,18,19); lines.close();
    }

    private void snowflake() {
        line(12,2,12,22); line(3,7,21,17); line(3,17,21,7);
        line(9,4,12,7,15,4); line(9,20,12,17,15,20);
    }

    void weather(int code, boolean day) {
        lines.reset();
        if (code == 0 && day) {
            lines.addCircle(12,12,5,Path.Direction.CW);
            for (int i = 0; i < 8; i++) {
                float x=(float)Math.cos(i*Math.PI/4), y=(float)Math.sin(i*Math.PI/4);
                line(12+8*x,12+8*y,12+10*x,12+10*y);
            }
        } else if (code == 0) {
            lines.moveTo(9,3); lines.cubicTo(6,11,13,18,21,15);
            lines.cubicTo(16,28,-5,9,9,3);
        } else if ((code >= 71 && code <= 77) || code == 85 || code == 86) snowflake();
        else {
            cloud();
            if (code >= 51) for (int i=8; i<=18; i+=5) line(i,18,i-2,22);
        }
        invalidateSelf();
    }

    void playing(boolean playing) {
        lines.reset();
        if (playing) { line(8,5,8,19); line(16,5,16,19); }
        else glyph(Kind.playPause);
        invalidateSelf();
    }

    void setCharge(double value) { charge = value; }
    void setColor(int color) { paint.setColor(color); invalidateSelf(); }

    @Override public void draw(Canvas canvas) {
        Rect bounds = getBounds();
        float scale = Math.min(bounds.width() / (wide ? 48f : 24f), bounds.height() / (wide ? 32f : 24f));
        int save = canvas.save();
        canvas.translate(bounds.exactCenterX() - (wide ? 24 : 12) * scale, bounds.exactCenterY() - (wide ? 16 : 12) * scale);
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
