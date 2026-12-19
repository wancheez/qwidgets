package ru.q05local.keyprobe;

import android.app.BroadcastOptions;
import android.content.*;
import android.os.*;
import java.util.function.Consumer;

/** Single-threaded on the app main looper. Debounce without queuing stale commands. */
final class WheelActions {
    private final Context app;
    private final Handler main;
    private final Consumer<String> feedback;
    private boolean enabled, switching;
    private long lastPress;
    private int sequence;
    private final Runnable timeout = () -> finishSwitch(sequence, "Нет подтверждения переключения");
    private ClimateDial temp, fan;

    private ClimateDial current(boolean blower) { return blower ? fan : temp; }
    private void set(boolean blower, ClimateDial dial) {
        if (blower) fan = dial;
        else temp = dial;
    }

    private ClimateDial display;

    private void indicate(ClimateDial dial, int target) {
        if (!WheelHost.EMBEDDED || dial.fan) return;
        display = target > 0 ? dial : null;
        try {
            app.sendBroadcast(new Intent(WheelEndpoint.APP + ".DRIVER_DOCK_PREVIEW")
                    .setPackage("com.android.systemui").addFlags(Intent.FLAG_RECEIVER_FOREGROUND)
                    .putExtra("stamp", SystemClock.elapsedRealtimeNanos())
                    .putExtra("base", dial.base).putExtra("target", target));
        } catch (RuntimeException ignored) {
            // The display has its own deadline. Never interrupt a guarded command.
        }
    }

    private void turn(boolean blower, int delta, long when) {
        ClimateDial existing = current(blower);
        if (existing != null && !WheelPolicy.fresh(existing.last, when)) existing = null;
        ClimateDial dial = existing == null ? new ClimateDial(blower) : existing;
        set(blower, dial);
        dial.turn(delta, when);
        RollerService.trace((blower ? "fan" : "temp") + " step=" + delta);
        if (existing == null) {
            // The core serializes reads behind writes. Keep the last preview on screen
            // while the next guarded read waits, but retire the old reply callback.
            if (!blower && WheelHost.EMBEDDED) display = dial;
            deliver(app, main, WheelEndpoint.DIAL, blower ? 1 : 0, true, response -> {
                if (current(blower) != dial || !selected(WheelRequest.CLIMATE)) return;
                if (!response.matches("[0-9]{1,2}") || !dial.initial(Integer.parseInt(response))) {
                    set(blower, null);
                    if (display == dial) indicate(dial, 0);
                    feedback.accept(response);
                    return;
                }
                preview(dial);
            });
        } else if (dial.base >= 0) preview(dial);
    }

    private void preview(ClimateDial dial) {
        main.removeCallbacksAndMessages(dial);
        if (!WheelPolicy.fresh(dial.last, SystemClock.elapsedRealtime())) {
            set(dial.fan, null);
            if (display == dial) indicate(dial, 0);
            return;
        }
        if (!dial.fan) indicate(dial, dial.target);
        if (ClusterBadge.enabled(app)) ClusterBadge.show(app, dial.preview());
        long delay = Math.max(0L, ClimateDial.QUIET - (SystemClock.elapsedRealtime() - dial.last));
        main.postAtTime(() -> {
            if (current(dial.fan) != dial || !selected(WheelRequest.CLIMATE)) return;
            set(dial.fan, null);
            if (dial.base == dial.target || !WheelPolicy.fresh(dial.last, SystemClock.elapsedRealtime())) {
                if (display == dial) indicate(dial, 0);
                return;
            }
            int pair = (dial.fan ? 10000 : 0) + dial.base * 100 + dial.target;
            RollerService.trace((dial.fan ? "fan" : "temp") + " base=" + dial.base + " target=" + dial.target);
            deliver(app, main, WheelEndpoint.DIAL, pair, false, message -> {
                if (!dial.fan && WheelHost.EMBEDDED) {
                    if (display != dial) return;
                    indicate(dial, message.equals(WheelEndpoint.label(false, dial.target)) ? -dial.target : 0);
                }
                if (enabled && current(dial.fan) == null) feedback.accept(message);
            });
        }, dial, SystemClock.uptimeMillis() + delay);
    }

    private void cancelDials() {
        if (display != null) indicate(display, 0);
        if (temp != null) main.removeCallbacksAndMessages(temp);
        if (fan != null) main.removeCallbacksAndMessages(fan);
        temp = fan = null;
    }

    WheelActions(Context context, Handler handler, Consumer<String> feedback) {
        this.app = context;
        this.main = handler;
        this.feedback = feedback;
    }

    private final Runnable renew = this::lease;

    private boolean selected(int feature) {
        return enabled && WheelBoot.enabled(app) && (WheelBoot.choices(app) & feature) != 0;
    }

    private void lease() {
        main.removeCallbacks(renew);
        deliver(app, main, WheelEndpoint.LEASE, selected(WheelRequest.STAR) ? 1 : 0, false, ignored -> {});
        if (enabled) main.postDelayed(renew, 10000);
    }

    void resume() {
        cancelDials();
        resetSwitch();
        if (enabled) lease();
    }

    void air(int scan, long when) {
        if (!selected(WheelRequest.CLIMATE) || !WheelPolicy.fresh(when, SystemClock.elapsedRealtime())) return;
        if (scan == WheelPolicy.LEFT || scan == WheelPolicy.RIGHT) {
            turn(true, scan == WheelPolicy.RIGHT ? 1 : -1, when);
            return;
        }
    }

    void enable(boolean value) {
        if (enabled == value) return;
        enabled = value;
        lease();
        if (!value) { cancelDials(); resetSwitch(); }
    }

    void roller(int delta, long when) {
        if (selected(WheelRequest.CLIMATE) && WheelPolicy.fresh(when, SystemClock.elapsedRealtime())) turn(false, delta, when);
    }

    String mapState() { return "switching=" + switching + " lastPress=" + lastPress; }

    private void resetSwitch() {
        main.removeCallbacks(timeout);
        switching = false;
        sequence++;
    }

    private void finishSwitch(int id, String message) {
        if (!switching || sequence != id) return;
        resetSwitch();
        if (enabled) feedback.accept(message);
    }

    void favourite(long when) {
        long now = SystemClock.elapsedRealtime();
        if (!selected(WheelRequest.STAR) || !WheelPolicy.fresh(when, now)) return;
        if (switching || (lastPress != 0 && when - lastPress < 450)) {
            RollerService.trace("star ignored busy=" + switching);
            return;
        }
        RollerService.trace("star down delay=" + (now - when));
        lastPress = when;
        switching = true;
        int id = ++sequence;
        main.postDelayed(timeout, 5000);
        deliver(app, main, WheelEndpoint.MODE, 0, false, message -> {
            if (!switching || sequence != id) return;
            if (!"pending=2".equals(message) && !"pending=0".equals(message)) {
                finishSwitch(id, message);
                return;
            }
            int goal = "pending=2".equals(message) ? 2 : 0;
            main.removeCallbacks(timeout);
            main.postDelayed(timeout, goal == 2 ? 27000 : 6000);
            RollerService.trace("map request goal=" + goal);
            observeMode(id, goal, "");
        });
    }

    // Only read status while waiting. A second toggle would undo the first.
    private void observeMode(int id, int goal, String previous) {
        main.postDelayed(() -> {
            if (!switching || sequence != id) return;
            deliver(app, main, WheelEndpoint.MODE, -1, true, status -> {
                if (!switching || sequence != id) return;
                if (!status.equals(previous)) RollerService.trace("star target=" + goal + " " + status);
                if (WheelPolicy.confirmed(goal, previous, status)) {
                    int actual = status.charAt(5) - '0';
                    RollerService.trace("map confirmed ms=" + (SystemClock.elapsedRealtime() - lastPress));
                    finishSwitch(id, WheelPolicy.LABEL[actual]);
                } else observeMode(id, goal, status);
            });
        }, 450);
    }

    static void park(Context app, Handler main, Consumer<String> feedback) {
        deliver(app, main, WheelEndpoint.PARK, 0, true, feedback);
    }

    static void inspect(Context app, Handler main, Consumer<String> feedback) {
        inspect(app, main, feedback, false);
    }

    static void inspect(Context app, Handler main, Consumer<String> feedback, boolean history) {
        for (boolean desktop : new boolean[]{true, false}) {
            deliver(app, main, desktop ? WheelEndpoint.MODE : WheelEndpoint.TEMP, desktop && history ? -2 : 0, true, message ->
                    feedback.accept((desktop ? "Экран · " : "Климат · ") + message));
        }
    }

    private static void deliver(Context app, Handler main, String name, int delta,
                                boolean inspect, Consumer<String> feedback) {
        send(app, main, name, delta, inspect, WheelEndpoint.MODE.equals(name), feedback);
    }

    // Worker thread only. No lease, climate or display changes during this check.
    static boolean compatible(Context app) {
        Handler main = new Handler(android.os.Looper.getMainLooper());
        java.util.concurrent.CountDownLatch done = new java.util.concurrent.CountDownLatch(2);
        String[] reply = new String[2];
        for (int i = 0; i < 2; i++) {
            final int slot = i;
            send(app, main, WheelEndpoint.STATUS, 0, true, i == 0, value -> {
                reply[slot] = value;
                done.countDown();
            });
        }
        try {
            return done.await(3, java.util.concurrent.TimeUnit.SECONDS)
                    && WheelProtocol.compatible(reply[0], reply[1]);
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            return false;
        }
    }

    private static void send(Context app, Handler main, String name, int delta,
                             boolean inspect, boolean desktop, Consumer<String> feedback) {
        Intent action = new Intent(name)
                .setPackage(desktop ? WheelEndpoint.SYSTEM : WheelEndpoint.CORE)
                .putExtra("inspect", inspect).putExtra("time", SystemClock.elapsedRealtime()).putExtra("steps", delta)
                .addFlags(Intent.FLAG_RECEIVER_REGISTERED_ONLY | Intent.FLAG_RECEIVER_FOREGROUND);
        try {
            if (WheelEndpoint.LEASE.equals(name)) {
                if (WheelBoot.enabled(app)) {
                    action.putExtra("wake", android.app.PendingIntent.getForegroundService(app, 73,
                            new Intent(app, RollerService.class).setAction("wake"),
                            android.app.PendingIntent.FLAG_IMMUTABLE));
                } else action.putExtra("disableWake", true);
            }
            app.sendOrderedBroadcast(action, null,
                    BroadcastOptions.makeBasic().setShareIdentityEnabled(true).toBundle(),
                    new BroadcastReceiver() {
                        @Override public void onReceive(Context context, Intent intent) {
                            String message = getResultData();
                            feedback.accept(message != null ? message : "Нет ответа " +
                                    (desktop ? "SystemService" : "VirtualCar") + " · проверь LSPosed");
                        }
                    }, main, 0, null, null);
        } catch (RuntimeException failure) {
            feedback.accept("Команда не доставлена");
        }
    }
}
