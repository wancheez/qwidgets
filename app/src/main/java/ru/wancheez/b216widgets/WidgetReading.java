package ru.wancheez.b216widgets;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Typeface;
import android.text.TextPaint;
import android.text.TextUtils;
import android.view.View;
import ru.wancheez.b216widgets.VehicleReadings.Signal;
import ru.wancheez.b216widgets.WidgetSpec.*;

/** One or two independent subscriptions. Previews use local examples only. */
final class WidgetReading extends View {
    private final Block block;
    private final boolean preview;
    private final Sample first, second;
    private final Paint number = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final TextPaint detail = new TextPaint(Paint.ANTI_ALIAS_FLAG);
    private final WidgetIcon icon;
    private final Path chart;
    private ClimateTheme theme = ClimateTheme.DAY;

    WidgetReading(Context context, Block block, boolean preview) {
        super(context);
        this.block = block;
        this.preview = preview;
        number.setTypeface(Typeface.DEFAULT_BOLD);
        chart = block.kind == Kind.cpuLoad ? new Path() : null;
        first = new Sample(block.kind.signal);
        second = block.kind.second == null ? null : new Sample(block.kind.second);
        icon = new WidgetIcon(block.kind, theme.text);
        describe();
    }

    private static double example(Signal signal) {
        switch (signal) {
            case SOC: return 78;
            case RANGE: return 361;
            case CABIN: return 22;
            case OUTSIDE: return -4;
            case DISTANCE: return 426;
            case ODOMETER: return 12850;
            case DURATION: return 48;
            case SPEED: return 53;
            case CONSUMPTION: return 364;
            case RAIN: return 4;
            case PM_IN: return 7;
            case PM_OUT: return 19;
            default: throw new AssertionError(signal);
        }
    }

    private final class Sample {
        final Signal signal;
        double raw;
        String label;
        float[] history;
        Runnable unsubscribe;
        final Runnable clear = () -> update(Double.NaN);

        Sample(Signal signal) {
            this.signal = signal;
            if (signal == null) {
                system(preview ? SystemMetrics.example(block.kind.system) : SystemMetrics.MISSING);
            } else {
                raw = preview ? example(signal) : Double.NaN;
                label = signal.label(raw);
            }
        }

        private void system(SystemMetrics sample) {
            raw = sample.number(block.kind);
            label = sample.label(block.kind);
            history = sample.history;
        }

        void visible(boolean visible) {
            if (preview) return;
            if (!visible) {
                removeCallbacks(clear);
                if (unsubscribe != null) unsubscribe.run();
                unsubscribe = null;
            } else if (unsubscribe == null && signal == null) {
                unsubscribe = SystemFeed.subscribe(getContext(), block.kind.system, sample -> {
                    system(sample);
                    describe();
                    invalidate();
                });
            } else if (unsubscribe == null) {
                unsubscribe = VehicleFeed.subscribe(getContext(), signal, value -> {
                    removeCallbacks(clear);
                    // An expired synchronous snapshot can precede a fresh sample on reattach.
                    if (unsubscribe == null && !Double.isFinite(value)) postDelayed(clear, 5500);
                    else update(value);
                });
            }
        }

        void update(double value) {
            raw = value;
            label = signal.label(value);
            describe();
            invalidate();
        }
    }

    private void describe() {
        setContentDescription(block.label + " " + first.label + (second == null ? "" : ", " + second.label));
    }

    private void visible(boolean shown) {
        first.visible(shown);
        if (second != null) second.visible(shown);
    }

    @Override public void onVisibilityAggregated(boolean shown) {
        super.onVisibilityAggregated(shown);
        visible(shown);
    }

    @Override protected void onDetachedFromWindow() {
        visible(false);
        super.onDetachedFromWindow();
    }

    void colors(ClimateTheme mode) { theme = mode; invalidate(); }

    private int dp(int size) { return CardFrame.dp(getContext(), size); }

    private static float baseline(Paint p, float center) {
        return center - (p.ascent() + p.descent()) / 2;
    }

    private void heading(Canvas c, float center, float width, int color) {
        boolean text = block.caption == Caption.TEXT;
        boolean system = block.kind.system != null;
        int symbol = dp(text ? (system ? 20 : 23) : 36);
        if (!text && block.battery()) symbol = dp(50);
        float gap = text ? dp(system ? 5 : 7) : 0;
        int titleSize = dp(system ? 17 : 20);
        detail.setTextSize(titleSize);
        String title = block.label;
        float full = detail.measureText(title);
        if (text && full + symbol + gap > width) {
            if (full * .85f + symbol + gap > width) { symbol = 0; gap = 0; }
            detail.setTextSize(Math.max(dp(15), titleSize * Math.min(1, (width - symbol - gap) / Math.max(1, full))));
            title = TextUtils.ellipsize(title, detail, width - symbol - gap, TextUtils.TruncateAt.END).toString();
        }
        float x = (getWidth() - symbol - gap - (text ? detail.measureText(title) : 0)) / 2;
        if (symbol > 0) {
            icon.setColor(block.battery() ? color : theme.status);
            icon.setCharge(first.raw);
            int top = Math.round(center - symbol / 2f);
            icon.setBounds((int)x, top, (int)x + symbol, top + symbol);
            icon.draw(c);
        }
        if (text) {
            detail.setColor(theme.status);
            c.drawText(title, x + symbol + gap, baseline(detail, center), detail);
        }
    }

    private void value(Canvas c, Sample sample, float centerX, float centerY, float width, int size, int color) {
        String label = sample.label;
        int split = label.indexOf(' ');
        String main = split < 0 ? label : label.substring(0, split);
        String unit = split < 0 ? "" : label.substring(split);
        number.setTextSize(dp(size));
        detail.setTextSize(dp(size > 42 ? 24 : 20));
        float fit = Math.min(1, width / (number.measureText(main) + detail.measureText(unit)));
        number.setTextSize(number.getTextSize() * fit);
        detail.setTextSize(detail.getTextSize() * fit);
        number.setColor(color);
        detail.setColor(theme.status);
        float x = centerX - (number.measureText(main) + detail.measureText(unit)) / 2;
        float y = baseline(number, centerY);
        c.drawText(main, x, y, number);
        c.drawText(unit, x + number.measureText(main), y, detail);
    }

    @Override protected void onDraw(Canvas c) {
        float w = getWidth(), h = getHeight(), mid = w / 2;
        float width = w - dp(14);
        if (width <= 0 || h <= 0) return;
        boolean usage = block.kind == Kind.memoryUsed || block.kind == Kind.storageUsed;
        boolean gauge = usage || block.kind == Kind.batteryBar || block.kind == Kind.chargeRange;
        boolean day = theme == ClimateTheme.DAY;
        long percent = Math.round(first.raw);
        boolean high = (usage || chart != null) && percent >= 75;
        boolean low = first.signal == Signal.SOC && first.raw <= 20;
        int accent = high || low ? (day ? 0xffaa4300 : 0xffffb274) : (day ? 0xff007965 : 0xff72e5c4);
        if (high && percent >= 90) accent = day ? 0xffbd2b34 : 0xffff8c90;
        int color = low ? accent : theme.text;
        float header = block.caption == Caption.HIDDEN ? 0 : dp(block.caption == Caption.ICON ? 45 : 35);
        int size = block.height > 1 ? 64 : 48;
        float bar = gauge || block.kind.system != null ? dp(21) : 0;
        float y = (h + header - bar) / 2;
        if (header != 0) heading(c, y - dp(size)/2f - header/2, width, accent);
        if (second == null) value(c, first, mid, y, width, size, color);
        else {
            // Keep the two columns in the same order as the title, even when one signal is missing.
            value(c, first, w*.25f, y, width*.49f, size, color);
            value(c, second, w*.75f, y, width*.49f, size - 6, theme.text);
        }
        if (chart != null && first.history != null) {
            graph(c, w * .08f, y + dp(size)/2f + dp(4), w * .84f, dp(block.height > 1 ? 50 : 24), accent);
        } else if (gauge && Double.isFinite(first.raw)) {
            float x = w * .08f, top = y + dp(size)/2f + dp(9);
            int r = dp(5);
            detail.setColor(theme.outline);
            c.drawRoundRect(x, top, w-x, top+2*r, r, r, detail);
            detail.setColor(accent);
            c.drawRoundRect(x, top, x+(w-2*x)*(float)first.raw/100, top+2*r, r, r, detail);
        }
    }

    private void graph(Canvas c, float left, float top, float width, float height, int color) {
        float[] history = first.history;
        float step = width / (SystemMetrics.HISTORY - 1);
        float right = left + width;
        float start = right - (history.length - 1) * step;
        float last = top + height;
        chart.rewind();
        for (int i = 0; i < history.length; i++) {
            last = top + height * (1 - history[i] / 100);
            if (i == 0) chart.moveTo(start, last);
            else chart.lineTo(start + i * step, last);
        }
        detail.setStyle(Paint.Style.STROKE);
        detail.setStrokeWidth(dp(2));
        detail.setColor(color);
        c.drawPath(chart, detail);
        detail.setStyle(Paint.Style.FILL);
        c.drawCircle(right, last, dp(3), detail);
        chart.lineTo(right, top + height);
        chart.lineTo(start, top + height);
        chart.close();
        detail.setAlpha(40);
        c.drawPath(chart, detail);
    }
}
