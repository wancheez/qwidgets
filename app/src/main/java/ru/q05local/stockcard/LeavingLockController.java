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

/** Reads the B216 setting through VehicleCenter and uses its own restricted switch for input. */
final class LeavingLockController implements AutoCloseable {
    private static final String ALIAS = "vc_alias_smart_leaving_lock";
    private static final long READ_INTERVAL_MS = 800;
    private static final long CONFIRM_TIMEOUT_MS = 3200;
    private final LeavingLockView footer;
    private final Object subview, model;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final ExecutorService reader = Executors.newSingleThreadExecutor();
    private final Runnable poll = this::read;
    private final Runnable expire = this::render;
    private Boolean confirmed, requested;
    private long readAt, pendingUntil;
    private int generation;
    private boolean closed;

    LeavingLockController(LeavingLockView footer, Object subview, Object model) {
        this.footer = footer;
        this.subview = subview;
        this.model = model;
        footer.onToggle(this::toggle);
        main.post(poll);
    }

    private CompoundButton switcher() {
        View title = (View) XposedHelpers.getObjectField(subview, "mLeavingLockSwitch");
        if (title == null || !title.isShown() || !title.isEnabled()) return null;
        CompoundButton button = (CompoundButton) XposedHelpers.callMethod(title, "getSwitcher");
        return button.isShown() && button.isEnabled() && button.getWidth() > 0 && button.getHeight() > 0
                ? button : null;
    }

    private void read() {
        if (closed) return;
        int ticket = generation;
        long started = SystemClock.elapsedRealtime();
        reader.execute(() -> {
            Boolean value = null;
            try {
                // The local StateFlow starts at false and is updated optimistically by the stock setter.
                // Read from the stock service, which returns null on a failed request.
                value = LeavingLockState.decode(XposedHelpers.callMethod(model, "getVirtualCarValue", ALIAS, null));
            } catch (Throwable failure) {
                NativeSurfaceHost.log("leaving lock read: " + failure.getClass().getSimpleName());
            }
            Boolean result = value;
            main.post(() -> accept(ticket, started, result));
        });
    }

    private void accept(int ticket, long started, Boolean result) {
        if (closed) return;
        if (ticket == generation) {
            if (requested == null || requested.equals(result) || SystemClock.elapsedRealtime() >= pendingUntil) {
                requested = null;
                confirmed = result;
                readAt = started;
            }
            render();
        }
        main.postDelayed(poll, READ_INTERVAL_MS);
    }

    private void render() {
        long now = SystemClock.elapsedRealtime();
        long validUntil = requested == null ? readAt + READ_INTERVAL_MS * 2 : pendingUntil;
        boolean current = now < validUntil;
        footer.update(current ? confirmed : null, canToggle(switcher()));
        main.removeCallbacks(expire);
        if (current) main.postDelayed(expire, validUntil - now);
    }

    private boolean canToggle(CompoundButton button) {
        return LeavingLockState.canToggle(confirmed, requested, button == null ? null : button.isChecked(),
                SystemClock.elapsedRealtime() - readAt, READ_INTERVAL_MS * 2);
    }

    private void toggle() {
        CompoundButton button = switcher();
        if (closed || !canToggle(button)) return;
        requested = !confirmed;
        pendingUntil = SystemClock.elapsedRealtime() + CONFIRM_TIMEOUT_MS;
        generation++;
        render();
        long now = SystemClock.uptimeMillis();
        MotionEvent event = MotionEvent.obtain(now, now, MotionEvent.ACTION_DOWN,
                button.getWidth() / 2f, button.getHeight() / 2f, 0);
        try {
            if (button.dispatchTouchEvent(event)) {
                event.setAction(MotionEvent.ACTION_UP);
                button.dispatchTouchEvent(event);
            }
        } finally {
            event.recycle();
        }
    }

    @Override public void close() {
        closed = true;
        main.removeCallbacksAndMessages(null);
        reader.shutdownNow();
    }
}
