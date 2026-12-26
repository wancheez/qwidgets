package ru.wancheez.b216widgets;

import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Rect;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

/** An embedded panel in the verified A/C process. The launcher preview is display-only. */
final class ClimateMemoryCard extends LinearLayout {
    private static final int INSET = 12;
    private static final float HEADER = 1, SLOTS = 3, OPTIONS_ROW = 1.25f;
    private static final String HINT = "Память климата  ·  Удерживайте 2 с для записи";
    private static final String[] OPTIONS = {"Водитель", "Пассажир", "Рециркуляция", "Заднее стекло"};
    private static final ScheduledExecutorService worker = Executors.newSingleThreadScheduledExecutor();
    private static final Handler ui = new Handler(Looper.getMainLooper());
    private static volatile Object active; // Only one preset can control the car across recycled panels.
    private final TextView header;
    private final TextView[] slots = new TextView[3];
    private final View[] options = new View[4];
    private final boolean preview;
    private ClimateTheme theme = ClimateTheme.DAY;
    private ClimatePreset[] saved = new ClimatePreset[3];
    private int mask;
    private boolean ready;
    private volatile int generation;
    private Object operation;
    private final Runnable hint = this::showHint;
    private final Runnable timeout = () -> {
        cancel();
        message("Нет ответа от климата");
    };

    // Reserve long presses only over the slots. The header remains a launcher drag handle.
    static boolean slotRow(Context context, int height, float y) {
        int inset = CardFrame.dp(context, INSET);
        float unit = (height - 2 * inset) / (HEADER + SLOTS + OPTIONS_ROW);
        return y >= inset + HEADER * unit && y < inset + (HEADER + SLOTS) * unit;
    }

    ClimateMemoryCard(Context context, boolean preview) {
        super(context);
        this.preview = preview;
        setOrientation(VERTICAL);
        int inset = CardFrame.dp(context, INSET);
        setPadding(inset, inset, inset, inset);
        header = label(22, 1);
        addView(header, new LayoutParams(-1, 0, HEADER));
        row(slots, SLOTS, 26);
        row(options, OPTIONS_ROW, 18);
        render();
        if (preview) showHint();
        else resume();
    }

    private TextView label(int size, int lines) {
        TextView text = new TextView(getContext());
        text.setGravity(Gravity.CENTER);
        text.setAutoSizeTextTypeUniformWithConfiguration(10, size, 1, TypedValue.COMPLEX_UNIT_SP);
        text.setMaxLines(lines);
        return text;
    }

    private void row(View[] cells, float weight, int size) {
        LinearLayout row = new LinearLayout(getContext());
        addView(row, new LayoutParams(-1, 0, weight));
        int gap = CardFrame.dp(getContext(), 4);
        for (int i = 0; i < cells.length; i++) {
            LayoutParams params = new LayoutParams(0, -1, 1);
            params.setMargins(gap, gap, gap, gap);
            if (cells == options && i >= 2) {
                ImageView icon = new ImageView(getContext());
                icon.setImageDrawable(new WidgetIcon(i == 2 ? WidgetSpec.Kind.recycle : WidgetSpec.Kind.defrost, theme.text));
                int inset = CardFrame.dp(getContext(), 10);
                icon.setPadding(inset, inset, inset, inset);
                cells[i] = icon;
            } else {
                cells[i] = label(size, cells == slots ? 4 : 1);
                cells[i].setPadding(gap, gap, gap, gap);
            }
            row.addView(cells[i], params);
        }
    }

    void applyTheme(ClimateTheme next) {
        theme = next;
        render();
    }

    private void render() {
        header.setTextColor(theme.status);
        for (int i = 0; i < slots.length; i++) {
            TextView slot = slots[i];
            ClimatePreset p = saved[i];
            String title = "Свободно";
            if (p != null) {
                title = p.temperature + " °C\n" + p.label();
                if (!p.auto()) title += "\nВент. " + p.speed + (p.ac ? "  ·  A/C" : "  ·  Без A/C");
                ClimatePreset extra = p.filter(mask);
                if (extra.mask != 0) title += "\n" + extras(extra);
            }
            slot.setText(title);
            slot.setTextColor(theme.text);
            slot.setBackground(CardFrame.background(getContext(), theme.button, theme.outline));
        }
        for (int i = 0; i < options.length; i++) {
            boolean on = (mask & (1 << i)) != 0;
            int color = on ? 0xffffffff : theme.text;
            if (options[i] instanceof ImageView) {
                ((ImageView) options[i]).setColorFilter(color);
            } else {
                TextView text = (TextView) options[i];
                text.setText((on ? "✓ " : "") + OPTIONS[i]);
                text.setTextColor(color);
            }
            options[i].setContentDescription(OPTIONS[i]);
            options[i].setSelected(on);
            options[i].setBackground(CardFrame.background(getContext(), on ? 0xff1565ad : theme.button, theme.outline));
        }
    }

    private static String extras(ClimatePreset p) {
        java.util.List<String> values = new java.util.ArrayList<>();
        if (p.driver != ClimatePreset.NONE) values.add("Вод. " + level(p.driver));
        if (p.passenger != ClimatePreset.NONE) values.add("Пас. " + level(p.passenger));
        if (p.loop != ClimatePreset.NONE) values.add(p.loop == 0 ? "Улица" : p.loop == 1 ? "Внутри" : "Авто");
        if (p.rear != ClimatePreset.NONE) values.add(p.rear == 1 ? "Стекло +" : "Стекло −");
        return String.join(" · ", values);
    }

    private static String level(int level) { return level > 0 ? "+" + level : String.valueOf(level); }

    private void showHint() { header.setText(HINT); }

    private void message(String text) {
        ui.removeCallbacks(hint);
        header.setText(text);
        ui.postDelayed(hint, 3000);
    }

    private int hit(View[] row, float x, float y) {
        Rect rect = new Rect();
        for (int i = 0; i < row.length; i++) {
            row[i].getDrawingRect(rect);
            offsetDescendantRectToMyCoords(row[i], rect);
            if (rect.contains((int) x, (int) y)) return i;
        }
        return -1;
    }

    void press(float x, float y, boolean save) {
        if (preview || !ready || !(x >= 0 && x < getWidth() && y >= 0 && y < getHeight())) return;
        int slot = hit(slots, x, y);
        int option = hit(options, x, y);
        if (slot < 0 && (save || option < 0)) return;
        if (operation != null) {
            cancel();
            message("Действие отменено");
            return;
        }
        cancel();
        if (slot < 0) {
            load(mask ^ (1 << option));
        } else if (!save && saved[slot] == null) {
            message("Удерживайте 2 с для записи");
        } else {
            operation = active = new Object();
            header.setText((save ? "Сохраняю профиль" : "Применяю профиль") + "…  Нажмите для отмены");
            ui.postDelayed(timeout, save ? 3000 : 18500);
            worker.execute(new Request(slot, save));
        }
    }

    void cancel() {
        ++generation;
        if (operation == active) active = null;
        operation = null;
        ui.removeCallbacks(timeout);
        ui.removeCallbacks(hint);
    }

    void resume() { load(-1); }

    // Use a dedicated private file, separate from both the OEM settings and launcher layout.
    private SharedPreferences prefs() {
        return getContext().getSharedPreferences("b216_widgets_climate_v1", Context.MODE_PRIVATE);
    }

    private void load(int updateMask) {
        ready = false;
        int ticket = ++generation;
        header.setText("Память климата");
        worker.execute(() -> {
            try {
                SharedPreferences prefs = prefs();
                if (updateMask >= 0 && !prefs.edit().putInt("mask", updateMask).commit())
                    throw new IllegalStateException();
                int enabled = prefs.getInt("mask", 0) & 15;
                ClimatePreset[] data = new ClimatePreset[3];
                for (int i = 0; i < data.length; i++)
                    data[i] = ClimatePreset.decode(prefs.getString("slot" + i, null));
                ui.post(() -> {
                    if (ticket != generation) return;
                    saved = data;
                    mask = enabled;
                    ready = true;
                    render();
                    showHint();
                });
            } catch (RuntimeException error) {
                ui.post(() -> { if (ticket == generation) header.setText("Память недоступна"); });
            }
        });
    }

    private final class Request implements Runnable {
        final Object token = operation;
        final int ticket = generation;
        final int enabled = mask;
        final long start = SystemClock.elapsedRealtime();
        final int slot;
        final ClimateApply apply;
        ClimatePlatform platform;
        ClimatePreset first;

        Request(int slot, boolean save) {
            this.slot = slot;
            apply = save ? null : new ClimateApply(saved[slot].filter(enabled), start);
        }

        boolean current() { return ticket == generation && token == active; }

        @Override public void run() {
            if (!current()) return;
            try {
                long readStarted = SystemClock.elapsedRealtime();
                if (platform == null) {
                    if (readStarted - start >= 1000) { finish("Повторите нажатие", null); return; }
                    platform = new ClimatePlatform(getContext().getClassLoader());
                }
                int fields = apply == null ? enabled : apply.target.mask;
                ClimatePreset actual = platform.read(fields);
                if (!current()) return;
                long now = SystemClock.elapsedRealtime();
                if (now - readStarted >= 1000) { finish("Нет свежих данных", null); return; }
                if (apply == null) {
                    if (actual == null) { finish("Включите климат для записи", null); return; }
                    if (now - start >= 3000 || actual.mask != fields || first != null && !first.matches(actual)) {
                        finish("Показания изменились. Повторите запись", null);
                        return;
                    }
                    if (first != null) {
                        if (!prefs().edit().putString("slot" + slot, actual.encode()).commit())
                            throw new IllegalStateException();
                        finish("Профиль сохранён", actual);
                        return;
                    }
                    first = actual;
                } else {
                    ClimateApply.Step step = apply.next(actual, now);
                    if (step == ClimateApply.Step.DONE) { finish("Профиль применён", null); return; }
                    if (step == ClimateApply.Step.FAILED) { finish("Применение прервано", null); return; }
                    if (step != ClimateApply.Step.WAIT)
                        platform.apply(step, actual, apply.target, () -> current() && SystemClock.elapsedRealtime() - now < 500);
                }
                if (current()) worker.schedule(this, 250, TimeUnit.MILLISECONDS);
            } catch (Exception | LinkageError failure) {
                NativeSurfaceHost.log("climate preset: " + failure.getClass().getSimpleName());
                finish("Не удалось подтвердить настройки", null);
            }
        }

        private void finish(String text, ClimatePreset recorded) {
            ui.post(() -> {
                if (!current()) return;
                cancel();
                if (recorded != null) {
                    saved[slot] = recorded;
                    render();
                }
                message(text);
            });
        }
    }
}
