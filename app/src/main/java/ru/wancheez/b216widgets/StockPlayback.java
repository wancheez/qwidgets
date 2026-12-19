package ru.wancheez.b216widgets;

import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.ResolveInfo;
import android.media.session.MediaController;
import android.media.session.MediaSessionManager;
import android.media.session.PlaybackState;
import android.os.Handler;
import android.os.Looper;
import android.view.KeyEvent;
import android.widget.Toast;
import de.robv.android.xposed.XposedBridge;
import java.util.List;

final class StockPlayback {
    private final Handler main = new Handler(Looper.getMainLooper());
    private final Context app;
    private final SharedPreferences prefs;
    private final MediaSessionManager manager;
    private final SourceChoice selection = new SourceChoice();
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
    MusicOptions options = MusicOptions.DEFAULT;
    private MusicStartup startup;

    StockPlayback(Context context) {
        app = context.getApplicationContext();
        prefs = app.getSharedPreferences("b216_stock_music", Context.MODE_PRIVATE);
        manager = app.getSystemService(MediaSessionManager.class);
    }

    List<String> available() {
        return AppShortcuts.players(app);
    }

    void installStartup(StockSources sources, MusicStartup.SourceCheck source) {
        if (startup != null) return;
        this.sources = sources;
        startup = new MusicStartup(app, prefs, this, sources, source);
        startup.install();
    }

    void bluetoothConnected() {
        if (startup != null) startup.bluetoothConnected();
    }

    void rememberNative(Object pkg) throws ReflectiveOperationException {
        if (sources != null) sources.remember(prefs, pkg);
    }

    private void confirm(String pkg) {
        if (selection.confirmed(pkg) && sources != null) sources.confirm(pkg, prefs);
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
                tracked.registerCallback(changes, main);
                return;
            }
        } catch (RuntimeException failure) {
            log("session tracking unavailable " + failure.getClass().getSimpleName());
        }
    }

    void state(String pkg, int state) {
        if (pkg == null) return;
        boolean supported = MediaPackages.PLAYERS.contains(pkg);
        if (state == PlaybackState.STATE_PLAYING) {
            if (supported) {
                track(pkg);
                confirm(pkg);
            }
            if (supported && !pkg.equals(prefs.getString("last", null)))
                prefs.edit().putString("last", pkg).apply();
            if (startup != null) {
                startup.cancel();
                startup.state(supported);
            }
        } else if (startup != null && pkg.equals(prefs.getString("last", null))
                && (state == PlaybackState.STATE_PAUSED || state == PlaybackState.STATE_STOPPED)) {
            startup.state(false);
        }
    }

    String preferred() {
        return options.choose(prefs.getString("last", null), available());
    }

    // Never open an activity or queue retries on an unattended launch.
    void autoplay(String pkg) {
        if (pkg == null) return;
        MediaController session = find(pkg, false);
        if (session != null) {
            if (playing(session)) return;
            session.getTransportControls().play();
            log("autoplay session " + pkg);
        } else {
            log("autoplay media button " + pkg + " sent=" + sendPlay(pkg));
        }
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
            if (playing(session) && (!explicit || pkg.equals(session.getPackageName()))) return session;
            if (pkg.equals(session.getPackageName()) && found == null) found = session;
        }
        return found;
    }

    boolean start(String requested) {
        return start(requested, false);
    }

    boolean select(String pkg) {
        return start(pkg, true);
    }

    private boolean start(String requested, boolean manual) {
        try {
            cancel();
            String pkg = requested != null ? requested : preferred();
            if (pkg == null) return false;
            boolean explicit = requested != null;
            MediaController session = find(pkg, explicit);
            int id = selection.begin(pkg, manual);
            PlaybackState state = session == null ? null : session.getPlaybackState();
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
                log("resume " + pkg);
                if (!manual) {
                    selection.cancel();
                    return true;
                }
            } else if (sendPlay(pkg)) {
                log("media button " + pkg);
            } else {
                return open(pkg, id, explicit);
            }
            main.postDelayed(() -> retry(pkg, id, true, explicit, false), 1800);
            return true;
        } catch (RuntimeException failure) {
            selection.cancel();
            log("play failed " + failure.getClass().getSimpleName());
            return false;
        }
    }

    void skip(MediaController session, SkipPress.Direction direction) {
        cancel();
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
            button.setClassName(pkg, info.name);
            try {
                for (int action : new int[]{KeyEvent.ACTION_DOWN, KeyEvent.ACTION_UP}) {
                    app.sendBroadcast(button.putExtra(Intent.EXTRA_KEY_EVENT,
                            new KeyEvent(action, KeyEvent.KEYCODE_MEDIA_PLAY)));
                }
                return true;
            } catch (SecurityException unavailable) {
                log("receiver unavailable");
            }
        }
        return false;
    }

    private boolean open(String pkg, int id, boolean explicit) {
        Intent intent = app.getPackageManager().getLaunchIntentForPackage(pkg);
        if (intent == null) {
            selection.cancel();
            return false;
        }
        app.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        log("opened " + pkg);
        for (int delay : new int[]{500, 1400, 3000, 5500, 7000}) {
            main.postDelayed(() -> retry(pkg, id, false, explicit, delay == 7000), delay);
        }
        return true;
    }

    private void retry(String pkg, int id, boolean beforeOpen, boolean explicit, boolean last) {
        if (!selection.pending(id)) return;
        try {
            MediaController session = find(pkg, explicit);
            PlaybackState state = session == null ? null : session.getPlaybackState();
            if (state != null && state.getState() == PlaybackState.STATE_PLAYING) {
                confirm(session.getPackageName());
                selection.cancel();
                return;
            }
            switch (selection.retry(id, beforeOpen, playing(state), session != null, last)) {
                case OPEN:
                    if (!open(pkg, id, explicit))
                        Toast.makeText(app, "Плеер недоступен", Toast.LENGTH_SHORT).show();
                    break;
                case PLAY:
                    session.getTransportControls().play();
                    break;
                case WAIT:
                    if (beforeOpen) main.postDelayed(() -> retry(pkg, id, true, explicit, true), 4000);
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
        selection.cancel();
        if (startup != null) startup.cancel();
    }

    static void log(String message) { XposedBridge.log("B216StockPlayer: " + message); }
}
