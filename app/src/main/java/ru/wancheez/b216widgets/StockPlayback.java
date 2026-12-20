package ru.wancheez.b216widgets;

import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.ResolveInfo;
import android.media.session.MediaController;
import android.media.session.MediaSessionManager;
import android.media.session.PlaybackState;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.view.KeyEvent;
import android.widget.Toast;
import de.robv.android.xposed.XposedBridge;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

final class StockPlayback {
    private final Handler main = new Handler(Looper.getMainLooper());
    // All mutable session state and retry timers belong to this looper. A newer
    // UI command invalidates an in-flight Binder lookup before it can act.
    private final PlaybackQueue worker = new PlaybackQueue();
    private final AtomicInteger commands = new AtomicInteger();
    private int currentCommand;
    private volatile String last;
    private final Context app;
    private SharedPreferences prefs;
    private MediaSessionManager manager;
    private final SourceChoice selection = new SourceChoice();
    // Only keep the destination of a Play we actually issued from the source menu.
    private MediaController pendingSession;
    private ComponentName pendingReceiver;
    private MediaController.Callback pendingCallback;
    private StockSources sources;
    private MediaController tracked;
    private final MediaController.Callback changes = new MediaController.Callback() {
        @Override public void onPlaybackStateChanged(PlaybackState state) {
            if (tracked != null && state != null) state(tracked.getPackageName(), state.getState());
        }

        @Override public void onSessionDestroyed() {
            if (tracked != null) {
                state(tracked.getPackageName(), PlaybackState.STATE_STOPPED);
                tracked = null;
            }
        }
    };
    volatile MusicOptions options = MusicOptions.DEFAULT;
    private MusicStartup startup;

    StockPlayback(Context context) {
        app = context.getApplicationContext();
        worker.post(() -> {
            manager = app.getSystemService(MediaSessionManager.class);
            prefs = app.getSharedPreferences("b216_stock_music", Context.MODE_PRIVATE);
            last = prefs.getString("last", null);
            available();
        });
    }

    List<String> available() {
        return Thread.currentThread() == worker ? AppShortcuts.players(app) : AppShortcuts.cachedPlayers();
    }

    void installStartup(java.util.function.Supplier<StockSources> registry, MusicStartup.SourceCheck source) {
        worker.post(() -> {
            if (startup != null) return;
            sources = registry.get();
            startup = new MusicStartup(app, prefs, this, sources, source, worker.handler());
            startup.install();
        });
    }

    void bluetoothConnected() {
        worker.post(() -> { if (startup != null) startup.bluetoothConnected(); });
    }

    void rememberNative(Object pkg) {
        worker.post(() -> {
            try {
                if (sources != null) sources.remember(prefs, pkg);
            } catch (ReflectiveOperationException failure) {
                log("native source unavailable " + failure);
            }
        });
    }

    boolean superseded() { return currentCommand != commands.get(); }

    void observe(Object controller, java.lang.reflect.Method getPackage, int status) {
        worker.post(() -> {
            try {
                state((String) getPackage.invoke(controller), status);
            } catch (ReflectiveOperationException failure) {
                log("session unavailable " + failure);
            }
        });
    }

    private void confirm(String pkg) {
        if (superseded()) return;
        boolean switching = selection.switchingTo(pkg);
        boolean selected = selection.confirmed(pkg, SystemClock.elapsedRealtime());
        if (!switching) return;
        clearSwitch();
        if (selected && !superseded() && sources != null) sources.confirm(pkg, prefs, true);
    }

    void syncPlaying() {
        try {
            for (MediaController session : manager.getActiveSessions(null)) {
                PlaybackState status = session.getPlaybackState();
                if (status != null && status.getState() == PlaybackState.STATE_PLAYING) {
                    state(session.getPackageName(), status.getState());
                    return;
                }
            }
        } catch (RuntimeException failure) {
            log("session snapshot unavailable " + failure.getClass().getSimpleName());
        }
    }

    private void track(String pkg) {
        try {
            if (tracked != null && pkg.equals(tracked.getPackageName()) && playing(tracked)) return;
            for (MediaController session : manager.getActiveSessions(null)) {
                if (!pkg.equals(session.getPackageName()) || !playing(session)) continue;
                if (tracked != null && tracked.getSessionToken().equals(session.getSessionToken())) return;
                if (tracked != null) tracked.unregisterCallback(changes);
                tracked = session;
                tracked.registerCallback(changes, worker.handler());
                return;
            }
        } catch (RuntimeException failure) {
            log("session tracking unavailable " + failure.getClass().getSimpleName());
        }
    }

    private void state(String pkg, int state) {
        if (pkg == null) return;
        boolean supported = MediaPackages.PLAYERS.contains(pkg);
        if (state == PlaybackState.STATE_PLAYING) {
            if (supported) {
                track(pkg);
                confirm(pkg);
            }
            if (supported && !pkg.equals(last)) {
                last = pkg;
                prefs.edit().putString("last", pkg).apply();
            }
            if (startup != null) {
                startup.playing(pkg);
                startup.state(supported);
            }
        } else if (startup != null && pkg.equals(last)
                && (state == PlaybackState.STATE_PAUSED || state == PlaybackState.STATE_STOPPED)) {
            startup.state(false);
        }
    }

    String preferred() {
        return options.choose(last, available());
    }

    // Never open an activity or retry Play on an unattended launch.
    boolean autoplay(String pkg) {
        if (pkg == null) return false;
        MediaController session = find(pkg, false);
        if (superseded()) return false;
        if (session != null) {
            if (!pkg.equals(session.getPackageName()) || playing(session) || superseded()) return false;
            session.getTransportControls().play();
            log("autoplay session " + pkg);
            return true;
        }
        boolean sent = sendPlay(pkg);
        log("autoplay media button " + pkg + " sent=" + sent);
        return sent;
    }

    static boolean playing(MediaController session) {
        return playing(session.getPlaybackState());
    }

    static boolean playing(PlaybackState state) {
        return state != null && (state.getState() == PlaybackState.STATE_PLAYING
                || state.getState() == PlaybackState.STATE_BUFFERING
                || state.getState() == PlaybackState.STATE_CONNECTING);
    }

    boolean busy() {
        for (MediaController session : manager.getActiveSessions(null)) {
            if (playing(session)) return true;
        }
        return false;
    }

    private MediaController find(String pkg, boolean explicit) {
        MediaController found = null;
        for (MediaController session : manager.getActiveSessions(null)) {
            boolean matches = pkg.equals(session.getPackageName());
            if (explicit && !matches) continue;
            if (playing(session)) return session;
            if (matches && found == null) found = session;
        }
        return found;
    }

    boolean start(String requested) {
        return start(requested, null);
    }

    boolean start(String requested, Runnable fallback) {
        return enqueue(requested, false, fallback);
    }

    void select(String pkg) {
        enqueue(pkg, true, null);
    }

    private boolean enqueue(String requested, boolean manual, Runnable fallback) {
        if (requested == null && preferred() == null) return false;
        long tappedAt = SystemClock.elapsedRealtime();
        int command = commands.incrementAndGet();
        worker.post(() -> {
            if (command != commands.get()) return;
            if (manual && selection.switchingTo(requested) && !selection.expired(tappedAt)) {
                currentCommand = command; // Repeated taps do not extend the deadline.
                // A timer racing this tap may have skipped its superseded command.
                if (selection.expired(SystemClock.elapsedRealtime())) checkSwitch(requested, true);
                return;
            }
            stopPending(command);
            if (start(requested, manual, tappedAt) || superseded()) return;
            if (manual) notifyUser("Откройте " + MediaPackages.label(requested) + " и запустите музыку");
            else if (fallback != null) main.post(() -> {
                if (command == commands.get()) fallback.run();
            });
        });
        return true;
    }

    private void notifyUser(String message) {
        int command = currentCommand;
        main.post(() -> {
            if (command == commands.get()) Toast.makeText(app, message, Toast.LENGTH_SHORT).show();
        });
    }

    private boolean start(String requested, boolean manual, long tappedAt) {
        try {
            if (manual) log("selected " + requested);
            String pkg = requested != null ? requested : preferred();
            if (pkg == null) return false;
            boolean explicit = requested != null;
            int id = selection.begin(pkg, manual, tappedAt);
            if (superseded() || selection.expired(SystemClock.elapsedRealtime())) {
                selection.cancel();
                return false;
            }
            MediaController session = find(pkg, explicit);
            PlaybackState state = session == null ? null : session.getPlaybackState();
            if (superseded() || selection.expired(SystemClock.elapsedRealtime())) {
                selection.cancel();
                return false;
            }
            if (playing(state)) {
                if (state.getState() == PlaybackState.STATE_PLAYING) {
                    confirm(session.getPackageName());
                    return explicit;
                }
                if (!manual) {
                    selection.cancel();
                    return explicit;
                }
            } else if (session != null) {
                session.getTransportControls().play();
                if (manual) watchSwitch(pkg, session);
                log("resume " + pkg);
                if (!manual) {
                    selection.cancel();
                    return true;
                }
            } else if (sendPlay(pkg)) {
                log("media button " + pkg);
            } else if (manual) {
                selection.cancel();
                return false;
            } else {
                return open(pkg, id, explicit);
            }
            if (manual) {
                long remaining = selection.remaining(SystemClock.elapsedRealtime());
                if (remaining > 1000)
                    worker.handler().postDelayed(() -> checkSwitch(pkg, false), selection, 1000);
                worker.handler().postDelayed(() -> checkSwitch(pkg, true), selection, remaining);
            } else retryAfter(pkg, id, true, explicit, false, 1800);
            return true;
        } catch (RuntimeException failure) {
            cancelSelection();
            log("play failed " + failure.getClass().getSimpleName());
            return false;
        }
    }

    // Keep tracking the previous player until this session really starts.
    private void watchSwitch(String pkg, MediaController session) {
        pendingSession = session;
        pendingCallback = new MediaController.Callback() {
            @Override public void onPlaybackStateChanged(PlaybackState status) {
                if (pendingCallback != this || superseded() || status == null) return;
                if (status.getState() == PlaybackState.STATE_PLAYING) confirm(pkg);
                else if (status.getState() == PlaybackState.STATE_ERROR) checkSwitch(pkg, true);
            }
        };
        try {
            session.registerCallback(pendingCallback, worker.handler());
        } catch (RuntimeException unavailable) {
            pendingCallback = null; // The scheduled snapshots still run.
        }
    }

    private void checkSwitch(String pkg, boolean lastCheck) {
        if (superseded() || !selection.switchingTo(pkg)) return;
        try {
            MediaController session = find(pkg, true);
            PlaybackState state = session == null ? null : session.getPlaybackState();
            if (superseded()) return;
            if (state != null && state.getState() == PlaybackState.STATE_PLAYING) {
                confirm(pkg);
                return;
            }
            if (!lastCheck && !selection.expired(SystemClock.elapsedRealtime())
                    && (state == null || state.getState() != PlaybackState.STATE_ERROR)) {
                if (pendingReceiver != null && pendingSession == null && session != null)
                    watchSwitch(pkg, session);
                notifyUser("Подключаем " + MediaPackages.label(pkg) + "…");
                return;
            }
        } catch (RuntimeException unavailable) {
            log("source check unavailable " + unavailable.getClass().getSimpleName());
        }
        if (superseded()) return;
        cancelSelection();
        notifyUser("Не удалось переключиться на " + MediaPackages.label(pkg));
        log("source switch not confirmed " + pkg);
    }

    private void clearSwitch() {
        worker.handler().removeCallbacksAndMessages(selection);
        if (pendingCallback != null) {
            try { pendingSession.unregisterCallback(pendingCallback); }
            catch (RuntimeException unavailable) { log("switch session gone"); }
            pendingCallback = null;
        }
        pendingSession = null;
        pendingReceiver = null;
    }

    private void cancelSelection() {
        MediaController session = pendingSession;
        ComponentName receiver = pendingReceiver;
        selection.cancel();
        clearSwitch();
        if (session == null && receiver == null) return;
        try {
            // Cancel the player's queued Play, never the current global media key target.
            if (session == null) session = find(receiver.getPackageName(), true);
            if (session == null) {
                sendKey(receiver, KeyEvent.KEYCODE_MEDIA_PAUSE);
            } else {
                PlaybackState status = session.getPlaybackState();
                if (status == null || status.getState() != PlaybackState.STATE_PLAYING)
                    session.getTransportControls().pause();
            }
        } catch (RuntimeException unavailable) {
            log("pending play cancellation unavailable " + unavailable.getClass().getSimpleName());
        }
    }

    void skip(MediaController session, SkipPress.Direction direction) {
        cancel();
        worker.post(() -> sendSkip(session, direction));
    }

    void toggle(MediaController session) {
        cancel();
        worker.post(() -> {
            if (playing(session)) session.getTransportControls().pause();
            else session.getTransportControls().play();
        });
    }

    private void sendSkip(MediaController session, SkipPress.Direction direction) {
        boolean next = direction == SkipPress.Direction.NEXT;
        String command = next ? "next" : "previous";
        long action = next ? PlaybackState.ACTION_SKIP_TO_NEXT : PlaybackState.ACTION_SKIP_TO_PREVIOUS;
        try {
            PlaybackState state = session.getPlaybackState();
            if (state != null && (state.getActions() & action) != 0) {
                if (next) session.getTransportControls().skipToNext();
                else session.getTransportControls().skipToPrevious();
                log(command + " " + session.getPackageName());
                return;
            }
            // Some players handle a media key without advertising the transport action.
            int key = next ? KeyEvent.KEYCODE_MEDIA_NEXT : KeyEvent.KEYCODE_MEDIA_PREVIOUS;
            boolean accepted = session.dispatchMediaButtonEvent(new KeyEvent(KeyEvent.ACTION_DOWN, key));
            session.dispatchMediaButtonEvent(new KeyEvent(KeyEvent.ACTION_UP, key));
            log(command + " key " + session.getPackageName() + " accepted=" + accepted);
        } catch (RuntimeException failure) {
            log(command + " failed " + failure.getClass().getSimpleName());
        }
    }

    private boolean sendPlay(String pkg) {
        Intent button = new Intent(Intent.ACTION_MEDIA_BUTTON).setPackage(pkg);
        for (ResolveInfo receiver : app.getPackageManager().queryBroadcastReceivers(button, 0)) {
            android.content.pm.ActivityInfo info = receiver.activityInfo;
            if (info == null || !info.exported || !info.enabled || !pkg.equals(info.packageName)) continue;
            if (superseded() || selection.expired(SystemClock.elapsedRealtime())) return false;
            ComponentName target = new ComponentName(pkg, info.name);
            try {
                sendKey(target, KeyEvent.KEYCODE_MEDIA_PLAY);
                if (selection.switchingTo(pkg)) pendingReceiver = target;
                return true;
            } catch (SecurityException unavailable) {
                log("receiver unavailable");
            }
        }
        return false;
    }

    private void sendKey(ComponentName receiver, int key) {
        Intent button = new Intent(Intent.ACTION_MEDIA_BUTTON).setComponent(receiver);
        for (int action : new int[]{KeyEvent.ACTION_DOWN, KeyEvent.ACTION_UP})
            app.sendBroadcast(button.putExtra(Intent.EXTRA_KEY_EVENT, new KeyEvent(action, key)));
    }

    private boolean open(String pkg, int id, boolean explicit) {
        Intent intent = app.getPackageManager().getLaunchIntentForPackage(pkg);
        if (superseded()) return false;
        if (intent == null) {
            selection.cancel();
            return false;
        }
        app.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        log("opened " + pkg);
        for (int delay : new int[]{500, 1400, 3000, 5500, 7000}) {
            retryAfter(pkg, id, false, explicit, delay == 7000, delay);
        }
        return true;
    }

    private void retryAfter(String pkg, int id, boolean beforeOpen, boolean explicit, boolean last, int delay) {
        worker.handler().postDelayed(() -> retry(pkg, id, beforeOpen, explicit, last), selection, delay);
    }

    private void retry(String pkg, int id, boolean beforeOpen, boolean explicit, boolean last) {
        if (superseded() || !selection.pending(id)) return;
        try {
            MediaController session = find(pkg, explicit);
            PlaybackState state = session == null ? null : session.getPlaybackState();
            if (superseded()) return;
            if (state != null && state.getState() == PlaybackState.STATE_PLAYING) {
                confirm(session.getPackageName());
                selection.cancel();
                return;
            }
            switch (selection.retry(id, beforeOpen, playing(state), session != null, last)) {
                case OPEN:
                    if (!open(pkg, id, explicit))
                        notifyUser("Плеер недоступен");
                    break;
                case PLAY:
                    session.getTransportControls().play();
                    break;
                case WAIT:
                    if (beforeOpen) retryAfter(pkg, id, true, explicit, true, 4000);
                    break;
                case STOP:
                    selection.cancel();
                    log("no playback confirmation " + pkg);
                    break;
            }
        } catch (RuntimeException failure) {
            selection.cancel();
            log("retry failed " + failure.getClass().getSimpleName());
        }
    }

    void cancel() {
        int command = commands.incrementAndGet();
        if (Thread.currentThread() == worker) stopPending(command);
        else worker.post(() -> stopPending(command));
    }

    private void stopPending(int command) {
        currentCommand = command;
        cancelSelection();
        if (startup != null) startup.cancel();
    }

    static void log(String message) { XposedBridge.log("B216StockPlayer: " + message); }
}
