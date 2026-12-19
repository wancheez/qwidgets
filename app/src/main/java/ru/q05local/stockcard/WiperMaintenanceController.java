package ru.q05local.stockcard;

import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.view.MotionEvent;
import android.view.View;
import android.widget.CompoundButton;
import de.robv.android.xposed.XposedHelpers;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Keeps the painted track tied to service readback and routes input through VehSwitch. */
final class WiperMaintenanceController implements AutoCloseable {
    private static final String ALIAS = "vc_alias_wiper_maintenance_mode";
    private static final long POLL_MS = 500, FRESH_MS = 1500, CONFIRM_MS = 3200;
    private final WiperMaintenanceView footer;
    private final Object subview, viewModel, model;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final ExecutorService reader = Executors.newSingleThreadExecutor();
    private Boolean confirmed, requested;
    private long sampledAt, pendingUntil;
    private int generation;
    private boolean closed;

    WiperMaintenanceController(WiperMaintenanceView footer, Object subview, Object viewModel) {
        this.footer = footer;
        this.subview = subview;
        this.viewModel = viewModel;
        model = XposedHelpers.getObjectField(viewModel, "securityModel");
        footer.onToggle(this::toggle);
        main.post(this::read);
        main.post(this::refresh);
    }

    private void read() {
        int ticket = generation;
        long started = SystemClock.elapsedRealtime();
        reader.execute(() -> {
            Boolean value = null;
            try {
                value = LeavingLockState.decode(XposedHelpers.callMethod(model, "getVirtualCarValue", ALIAS, null));
            } catch (Throwable failure) {
                NativeSurfaceHost.log("wiper maintenance read: " + failure.getClass().getSimpleName());
            }
            Boolean result = value;
            main.post(() -> {
                if (closed) return;
                if (ticket == generation) {
                    confirmed = result;
                    sampledAt = started;
                    if (result != null && result.equals(requested)) requested = null;
                }
                main.postDelayed(this::read, ticket == generation ? POLL_MS : 0);
            });
        });
    }

    private Object stockValue(String getter) {
        return XposedHelpers.callMethod(XposedHelpers.callMethod(viewModel, getter), "getValue");
    }

    private CompoundButton availableSwitch() {
        try {
            View title = (View) XposedHelpers.getObjectField(subview, "wiperMaintenanceModeView");
            if (title == null || !title.isShown() || !title.isEnabled()) return null;
            // The stock observers can run independently. Require all live guards at the tap.
            if (!Boolean.TRUE.equals(stockValue("isAccOn"))
                    || !Integer.valueOf(4).equals(stockValue("getVehGear"))
                    || !Integer.valueOf(0).equals(stockValue("getWiperWorkStatus"))
                    || !Integer.valueOf(0).equals(stockValue("getExhibitionMode"))
                    || Boolean.TRUE.equals(XposedHelpers.callMethod(subview, "isExhibitionMode"))) return null;
            CompoundButton button = (CompoundButton) XposedHelpers.callMethod(title, "getSwitcher");
            return button != null && button.isShown() && button.isEnabled()
                    && button.getWidth() > 0 && button.getHeight() > 0 ? button : null;
        } catch (Throwable failure) {
            return null;
        }
    }

    private boolean canToggle(CompoundButton button, long now) {
        return LeavingLockState.canToggle(confirmed, requested, button == null ? null : button.isChecked(),
                now - sampledAt, FRESH_MS);
    }

    private void refresh() {
        if (closed) return;
        long now = SystemClock.elapsedRealtime();
        if (requested != null && now >= pendingUntil) requested = null;
        footer.update(now - sampledAt < FRESH_MS ? confirmed : null, canToggle(availableSwitch(), now));
        main.postDelayed(this::refresh, 150);
    }

    private void toggle() {
        if (closed) return;
        long now = SystemClock.elapsedRealtime();
        CompoundButton button = availableSwitch();
        if (!canToggle(button, now)) return;
        requested = !confirmed;
        pendingUntil = now + CONFIRM_MS;
        generation++;
        footer.update(confirmed, false);

        long uptime = SystemClock.uptimeMillis();
        MotionEvent tap = MotionEvent.obtain(uptime, uptime, MotionEvent.ACTION_DOWN,
                button.getWidth() / 2f, button.getHeight() / 2f, 0);
        try {
            // ACTION_DOWN runs the native touch interceptor. performClick bypasses it.
            if (button.dispatchTouchEvent(tap)) {
                tap.setAction(MotionEvent.ACTION_UP);
                button.dispatchTouchEvent(tap);
            }
        } finally {
            tap.recycle();
        }
    }

    @Override public void close() {
        closed = true;
        main.removeCallbacksAndMessages(null);
        reader.shutdownNow();
    }
}
