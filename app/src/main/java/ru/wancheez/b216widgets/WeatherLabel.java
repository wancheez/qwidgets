package ru.wancheez.b216widgets;

import android.content.Context;
import android.view.Gravity;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.Locale;
import ru.wancheez.b216widgets.WidgetSpec.Kind;

/** All visible weather blocks share the stock card's serial forecast cache. */
final class WeatherLabel extends LinearLayout implements WeatherFeed.Listener {
    private static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("EE", new Locale("ru"));
    private static final DateTimeFormatter HOUR = DateTimeFormatter.ofPattern("HH:mm", Locale.ROOT);
    private final Kind kind;
    private final boolean preview;
    private final Column[] columns;

    WeatherLabel(Context context, Kind kind, boolean preview) {
        super(context);
        this.kind = kind;
        this.preview = preview;
        columns = new Column[kind == Kind.weather ? 1 : kind == Kind.forecast ? 3 : 4];
        setBaselineAligned(false);
        for (int i = 0; i < columns.length; i++) {
            Column col = columns[i] = new Column(context);
            addView(col, new LayoutParams(0, -1, 1));
            if (preview) {
                int code = new int[]{3,71,71,0}[i];
                String title = kind == Kind.weather ? "Пасмурно" : kind == Kind.forecast
                        ? new String[]{"пн", "вт", "ср"}[i] : (9+i) + ":00";
                col.show(title, kind == Kind.forecast ? "−4° / 2°" : "−" + (4-i) + "°", code, true);
            } else col.clear();
        }
    }

    private static final class Column extends LinearLayout {
        final TextView label, value;
        final ImageView image;
        final WidgetIcon icon = new WidgetIcon(Kind.weather, 0xffffffff);

        Column(Context context) {
            super(context);
            setOrientation(VERTICAL);
            setGravity(Gravity.CENTER);
            label = WidgetCell.text(context, "", 19);
            value = WidgetCell.text(context, "", 27);
            image = new ImageView(context);
            image.setImageDrawable(icon);
            int pad = CardFrame.dp(context, 3);
            image.setPadding(pad,pad,pad,pad);
            addView(label, new LayoutParams(-1, 0, 1));
            addView(image, new LayoutParams(-1, 0, 1.25f));
            addView(value, new LayoutParams(-1, 0, 1.2f));
        }

        void clear() {
            label.setText("");
            image.setVisibility(INVISIBLE);
            value.setText("—");
        }

        void show(String title, String degrees, int code, boolean day) {
            label.setText(title);
            icon.weather(code, day);
            image.setContentDescription(WeatherForecast.condition(code));
            image.setVisibility(VISIBLE);
            value.setText(degrees);
        }
    }

    void colors(ClimateTheme mode) {
        for (Column col : columns) {
            col.label.setTextColor(mode.status);
            col.value.setTextColor(mode.text);
            col.icon.setColor(mode == ClimateTheme.DAY ? 0xff23659b : 0xff9ed5ff);
        }
    }

    @Override public void onVisibilityAggregated(boolean shown) {
        super.onVisibilityAggregated(shown);
        if (preview) return;
        if (shown) WeatherFeed.subscribe(getContext(), this);
        else WeatherFeed.unsubscribe(this);
    }

    @Override protected void onDetachedFromWindow() {
        if (!preview) WeatherFeed.unsubscribe(this);
        super.onDetachedFromWindow();
    }

    @Override public void display(WeatherForecast current, boolean missingLocation) {
        int count = 0;
        if (current != null && current.usable(System.currentTimeMillis(), 120)) {
            if (kind == Kind.weather) {
                columns[0].show(WeatherForecast.condition(current.code),
                        Math.round(current.temperature) + " °C", current.code, current.day);
                return;
            }
            LocalDateTime now = LocalDateTime.now(current.zone);
            boolean days = kind == Kind.forecast;
            for (WeatherForecast.Period period : days ? current.days : current.hours) {
                if (!period.start.isAfter(now)) continue;
                String low = days ? Math.round(period.low) + "° / " : "";
                columns[count++].show((days ? DAY : HOUR).format(period.start),
                        low + Math.round(period.high) + "°", period.code, period.day);
                if (count == columns.length) break;
            }
        }
        while (count < columns.length) columns[count++].clear();
    }
}
