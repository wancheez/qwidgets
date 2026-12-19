package ru.q05local.keyprobe;

import android.content.*;
import android.os.SystemClock;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.view.View;
import android.view.ViewTreeObserver;
import android.widget.TextView;

/** Own only our temporary text. Any replacement by SystemUI is a fresh readback. */
final class DriverDockLabel extends BroadcastReceiver implements View.OnAttachStateChangeListener,
        ViewTreeObserver.OnPreDrawListener, Runnable {
    private static final String ACTION = WheelEndpoint.APP + ".DRIVER_DOCK_PREVIEW";
    private final TextView label;
    private final DriverPreview state = new DriverPreview();
    private CharSequence stock, preview;
    private boolean registered;
    private ColorStateList originalColors, appliedColors;

    // Keep the OEM alpha, text metrics, layout and drawables intact.
    private void tint(float opacity) {
        ColorStateList current = label.getTextColors();
        if (current != appliedColors) originalColors = current;
        int color = originalColors.getColorForState(label.getDrawableState(), originalColors.getDefaultColor());
        int alpha = Math.round(Color.alpha(color) * opacity);
        int tinted = (color & 0x00ffffff) | (alpha << 24);
        if (label.getCurrentTextColor() != tinted) {
            label.setTextColor(tinted);
            appliedColors = label.getTextColors();
        }
    }

    private DriverDockLabel(TextView label) { this.label = label; }

    static void bind(TextView label) {
        DriverDockLabel listener = new DriverDockLabel(label);
        label.addOnAttachStateChangeListener(listener);
        if (label.isAttachedToWindow()) listener.onViewAttachedToWindow(label);
    }

    @Override public void onViewAttachedToWindow(View view) {
        if (registered) return;
        IntentFilter filter = new IntentFilter(ACTION);
        // Distinguish this resident hook from 0.78 during an in-place update.
        filter.addAction(ACTION + "_79");
        filter.addAction(Intent.ACTION_SCREEN_OFF);
        filter.addAction(Intent.ACTION_SCREEN_ON);
        try {
            view.getContext().getApplicationContext().registerReceiver(this, filter,
                    WheelEndpoint.PERMISSION, null, Context.RECEIVER_EXPORTED);
            registered = true;
        } catch (RuntimeException error) {
            android.util.Log.w("Q05Widgets", "DriverTemperatureHook registration", error);
        }
    }

    @Override public void onViewDetachedFromWindow(View view) {
        if (!registered) return;
        registered = false;
        view.getContext().getApplicationContext().unregisterReceiver(this);
        state.clear(SystemClock.elapsedRealtimeNanos());
        restore();
    }

    @Override public void onReceive(Context context, Intent intent) {
        if (!registered) return;
        long now = SystemClock.elapsedRealtimeNanos();
        if (ACTION.equals(intent.getAction())) {
            state.receive(intent.getLongExtra("stamp", 0), intent.getIntExtra("base", 0),
                    intent.getIntExtra("target", 0), now);
        } else state.clear(now);
        if (state.active() && preview == null) label.getViewTreeObserver().addOnPreDrawListener(this);
        run();
    }

    private static int units(CharSequence text) {
        String s = text.toString().trim();
        if ("LO".equals(s)) return 35;
        if ("HI".equals(s)) return 65;
        try {
            float n = Float.parseFloat(s) * 2;
            return n == (int)n ? (int)n : -1;
        } catch (NumberFormatException ignored) { return -1; }
    }

    private void restore() {
        label.removeCallbacks(this);
        ViewTreeObserver observer = label.getViewTreeObserver();
        if (observer.isAlive()) observer.removeOnPreDrawListener(this);
        if (preview != null && label.getText() == preview && preview != stock) label.setText(stock);
        if (appliedColors != null && label.getTextColors() == appliedColors)
            label.setTextColor(originalColors);
        originalColors = appliedColors = null;
        stock = preview = null;
    }

    @Override public boolean onPreDraw() {
        if (preview != null && (label.getText() != preview || label.getTextColors() != appliedColors)) run();
        return true;
    }

    @Override public void run() {
        label.removeCallbacks(this);
        if (!state.active()) { restore(); return; }
        long now = SystemClock.elapsedRealtimeNanos();
        boolean replaced = label.getText() != preview;
        if (replaced) stock = label.getText();
        int value = state.value(units(stock), now);
        if (value == 0) { restore(); return; }
        if (units(label.getText()) != value) {
            label.setText(value == 35 ? "LO" : value == 65 ? "HI" : Float.toString(value / 2f));
        }
        preview = label.getText();
        tint(state.opacity(now));
        label.postOnAnimation(this);
    }
}
