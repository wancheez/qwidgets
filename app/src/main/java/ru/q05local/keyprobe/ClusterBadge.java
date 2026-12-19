package ru.q05local.keyprobe;

import android.app.Presentation;
import android.content.Context;
import android.graphics.Color;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.GradientDrawable;
import android.hardware.display.DisplayManager;
import android.os.Handler;
import android.os.Looper;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.*;
import android.widget.TextView;

/** A short, non-interactive window on the known B216 display. Never starts projection. */
final class ClusterBadge {
    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static Presentation current;
    private static TextView label;
    private static final Runnable HIDE = ClusterBadge::hide;

    static boolean enabled(Context c) {
        return c.getSharedPreferences("wheel", 0).getBoolean("badge", false);
    }

    static void enable(Context c, boolean value) {
        c.getSharedPreferences("wheel", 0).edit().putBoolean("badge", value).apply();
        if (!value) hide();
    }

    static void hide() {
        MAIN.removeCallbacks(HIDE);
        Presentation p = current;
        current = null;
        label = null;
        if (p != null) {
            try { p.dismiss(); } catch (RuntimeException ignored) {}
        }
    }

    private static Display target(Context c) {
        if (!WheelBoot.supported()) return null;
        Display found = null;
        for (Display d : c.getSystemService(DisplayManager.class).getDisplays(
                DisplayManager.DISPLAY_CATEGORY_PRESENTATION)) {
            if (d.getDisplayId() == Display.DEFAULT_DISPLAY || !d.isValid()
                    || d.getState() != Display.STATE_ON || !"MeterDisplay#0".equals(d.getName())) continue;
            Display.Mode m = d.getMode();
            if (m.getPhysicalWidth() != 1920 || m.getPhysicalHeight() != 532) continue;
            if (found != null) return null;
            found = d;
        }
        return found;
    }

    static String show(Context context, String message) {
        BadgeLink.show(message);
        try {
            Display display = target(context);
            if (display == null) {
                hide();
                return "MeterDisplay#0 недоступен";
            }
            if (current == null || !current.isShowing() || !current.getDisplay().isValid()
                    || current.getDisplay().getDisplayId() != display.getDisplayId()) {
                hide();
                Presentation p = new Presentation(context.getApplicationContext(), display,
                        android.R.style.Theme_Material_Dialog_NoActionBar);
                Window w = p.getWindow();
                if (w == null) return "Нет окна приборки";
                w.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
                w.clearFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND);
                w.addFlags(WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                        | WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE);
                w.setGravity(Gravity.CENTER);
                w.setWindowAnimations(0);
                WindowManager.LayoutParams lp = w.getAttributes();
                lp.y = 0;
                lp.dimAmount = 0;
                w.setAttributes(lp);
                TextView text = new TextView(p.getContext());
                text.setSingleLine(true);
                text.setEllipsize(TextUtils.TruncateAt.END);
                text.setTextSize(TypedValue.COMPLEX_UNIT_PX, 26);
                text.setTextColor(Color.WHITE);
                text.setGravity(Gravity.CENTER);
                text.setPadding(18, 0, 18, 0);
                GradientDrawable chip = new GradientDrawable();
                chip.setColor(0xed101923);
                chip.setCornerRadius(27);
                chip.setStroke(2, 0xff52d4c5);
                text.setBackground(chip);
                p.setContentView(text);
                w.setLayout(356, 56);
                current = p;
                label = text;
                p.setOnDismissListener(dialog -> {
                    if (current == p) { current = null; label = null; }
                });
                text.setText(message);
                p.show();
                w.setLayout(356, 56);
            } else {
                label.setText(message);
            }
            MAIN.removeCallbacks(HIDE);
            MAIN.postDelayed(HIDE, 1700);
            return "Окно принято Android · проверь приборку";
        } catch (RuntimeException e) {
            hide();
            return "Приборка · " + e.getClass().getSimpleName();
        }
    }
}
