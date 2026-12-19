package ru.q05local.stockcard;

import android.content.Context;
import android.graphics.*;
import android.os.Bundle;
import android.view.*;
import android.widget.*;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Launcher-local controls for steering wheel and washer functions. */
final class ComfortSettings extends LinearLayout {
    private static final ExecutorService IO = Executors.newSingleThreadExecutor();
    private final boolean light = WidgetTheme.isLight(getContext());
    private final int ink = light ? 0xff173351 : 0xfff4f7ff;
    private final int muted = light ? 0xff506a86 : 0xffbbcadf;
    private final int accent = light ? WidgetTheme.LIGHT_ACTIVE_CONTROL : 0xffff971c;
    private final int line = light ? 0x40385879 : 0x45adc4e1;
    private final TextView notice;
    private final LinearLayout body;
    private final Toggle climate, star;
    private final TextView[] intervals = new TextView[5];
    private final Runnable refresh = () -> load("status");
    private boolean busy;
    private String state = "";
    private int generation;

    ComfortSettings(Context c) {
        super(c);
        setOrientation(VERTICAL);
        setPadding(dp(28), 0, dp(28), 0);
        divider(this);
        LinearLayout header = row(this, 61);
        label(header, "⚙   Настройки", 25, ink, true);
        View arrow = new View(c) {
            private final Paint stroke = new Paint(Paint.ANTI_ALIAS_FLAG);
            @Override protected void onDraw(Canvas canvas) {
                stroke.setColor(ink);
                stroke.setStrokeWidth(dp(3));
                stroke.setStrokeCap(Paint.Cap.ROUND);
                canvas.drawLine(dp(6), dp(12), dp(16), dp(22), stroke);
                canvas.drawLine(dp(16), dp(22), dp(26), dp(12), stroke);
            }
        };
        header.addView(arrow, new LayoutParams(dp(32), dp(32)));
        body = new LinearLayout(c);
        body.setOrientation(VERTICAL);
        addView(body, new LayoutParams(-1, -2));
        body.setVisibility(GONE);
        header.setOnClickListener(v -> {
            boolean open = body.getVisibility() != VISIBLE;
            body.setVisibility(open ? VISIBLE : GONE);
            arrow.setRotation(open ? 180 : 0);
            requestLayout();
            if (open) load("status");
            else removeCallbacks(refresh);
        });
        climate = setting("Климат с руля", "Ролик · температура и обдув", "climate");
        star = setting("Левая кнопка ★", "Смена режима навигации", "star");
        divider(body);
        LinearLayout washCaption = row(body, 74);
        captions(washCaption, "Омыватель", "Рециркуляция воздуха");
        LinearLayout wash = row(body, 60);
        String[] options = {"Выкл", "15 сек", "30 сек", "45 сек", "60 сек"};
        for (int i=0; i<options.length; i++) {
            String method = i==0 ? "washOff" : "wash"+(i*15);
            TextView choice = new TextView(c);
            choice.setText(options[i]);
            choice.setTextSize(20);
            choice.setSingleLine();
            choice.setGravity(Gravity.CENTER);
            choice.setContentDescription("Рециркуляция при омывании · "+options[i]);
            choice.setOnClickListener(v -> { if ("ready".equals(state)) load(method); });
            wash.addView(choice, new LayoutParams(0, dp(54), 1));
            intervals[i] = choice;
        }
        notice = new TextView(c);
        notice.setTextColor(muted);
        notice.setTextSize(17);
        notice.setMinHeight(dp(44));
        notice.setGravity(Gravity.CENTER_VERTICAL);
        notice.setVisibility(GONE);
        body.addView(notice, new LayoutParams(-1, -2));
        notice.setOnClickListener(v -> load("retryRoller"));
    }

    private int dp(int n) { return CardFrame.dp(getContext(), n); }
    private void divider(LinearLayout parent) {
        View v = new View(getContext());
        v.setBackgroundColor(line);
        parent.addView(v, new LayoutParams(-1, dp(1)));
    }
    private LinearLayout row(LinearLayout parent, int height) {
        LinearLayout r = new LinearLayout(getContext());
        r.setGravity(Gravity.CENTER_VERTICAL);
        parent.addView(r, new LayoutParams(-1, dp(height)));
        return r;
    }
    private TextView label(LinearLayout parent, String text, int size, int color, boolean bold) {
        TextView t = new TextView(getContext());
        t.setText(text);
        t.setTextColor(color);
        t.setTextSize(size);
        t.setSingleLine();
        t.setGravity(Gravity.CENTER_VERTICAL);
        if (bold) t.setTypeface(Typeface.DEFAULT_BOLD);
        parent.addView(t, parent.getOrientation() == VERTICAL
                ? new LayoutParams(-1, -2) : new LayoutParams(0, -1, 1));
        return t;
    }
    private void captions(LinearLayout parent, String name, String detail) {
        LinearLayout labels = new LinearLayout(getContext());
        labels.setOrientation(VERTICAL);
        parent.addView(labels, new LayoutParams(0, -2, 1));
        label(labels, name, 24, ink, true);
        label(labels, detail, 19, muted, false);
    }
    private Toggle setting(String name, String detail, String key) {
        divider(body);
        LinearLayout r = row(body, 88);
        captions(r, name, detail);
        Toggle toggle = new Toggle(getContext());
        r.addView(toggle, new LayoutParams(dp(88), dp(48)));
        r.setOnClickListener(v -> {
            if (busy) return;
            if ("ready".equals(state)) load(key + (toggle.isSelected() ? "Off" : "On"));
            else load("ensure");
        });
        return toggle;
    }
    private final class Toggle extends View {
        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        Toggle(Context c) { super(c); }
        @Override public void setSelected(boolean selected) { super.setSelected(selected); invalidate(); }
        @Override protected void onDraw(Canvas canvas) {
            float radius = getHeight()/2f;
            p.setColor(isSelected() ? accent : light ? 0xff95a9c1 : 0xff52647d);
            canvas.drawRoundRect(0, 0, getWidth(), getHeight(), radius, radius, p);
            p.setColor(Color.WHITE);
            canvas.drawCircle(isSelected() ? getWidth()-radius : radius, radius, radius-dp(5), p);
        }
    }
    private void load(String method) {
        if (busy || body.getVisibility() != VISIBLE) return;
        busy = true;
        removeCallbacks(refresh);
        int ticket = generation;
        Context c = getContext().getApplicationContext();
        IO.execute(() -> {
            Bundle result = WheelClient.request(c, method);
            post(() -> {
                if (ticket != generation) return;
                busy = false;
                state = result.getString("state", "");
                boolean ready = "ready".equals(state);
                for (int i=0; i<intervals.length; i++) {
                    boolean selected = ready && result.getInt("seconds") == i*15;
                    TextView choice = intervals[i];
                    choice.setEnabled(ready);
                    choice.setSelected(selected);
                    choice.setTextColor(selected ? (light ? Color.WHITE : 0xff132337) : muted);
                    choice.setTypeface(selected ? Typeface.DEFAULT_BOLD : Typeface.DEFAULT);
                    android.graphics.drawable.GradientDrawable bg = new android.graphics.drawable.GradientDrawable();
                    bg.setCornerRadius(dp(15));
                    bg.setColor(selected ? accent : Color.TRANSPARENT);
                    choice.setBackground(bg);
                }
                climate.setSelected(result.getBoolean("climate"));
                star.setSelected(result.getBoolean("star"));
                climate.setAlpha(ready ? 1f : .45f);
                star.setAlpha(ready ? 1f : .45f);
                String message;
                switch (state) {
                    case "setup": message = "Восстановите виджеты в апдейтере"; break;
                    case "ready": message = result.getBoolean("auto") && !result.getBoolean("controls")
                            ? "Служба не запущена · повторить" : result.getString("rollerIssue", ""); break;
                    default: message = "Нет связи со службой руля · повторить";
                }
                notice.setText(message);
                notice.setVisibility(message.isEmpty() ? GONE : VISIBLE);
                requestLayout();
                if (body.getVisibility() == VISIBLE && isShown() && hasWindowFocus())
                    postDelayed(refresh, "status".equals(method) ? 5000 : 700);
            });
        });
    }
    @Override protected void onDetachedFromWindow() {
        generation++;
        busy = false;
        removeCallbacks(refresh);
        super.onDetachedFromWindow();
    }
    @Override protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        load("status");
    }
    @Override public void onWindowFocusChanged(boolean focus) {
        super.onWindowFocusChanged(focus);
        if (focus) load("status");
        else removeCallbacks(refresh);
    }
}
