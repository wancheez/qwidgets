package ru.wancheez.b216widgets;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.database.ContentObserver;
import android.media.AudioManager;
import android.os.Handler;
import android.os.PowerManager;
import android.os.SystemClock;
import android.provider.Settings;
import java.util.concurrent.Executor;
import java.util.concurrent.Executors;

final class MusicStartup extends BroadcastReceiver {
    interface SourceCheck { boolean allowed() throws ReflectiveOperationException; }

    private final Context app;
    private final SharedPreferences prefs;
    private final StockPlayback player;
    private final SourceCheck source;
    private final Handler worker;
    private final Executor reads = Executors.newSingleThreadExecutor();
    private final Autoplay cycle = new Autoplay();
    private final Runnable launch = this::launch;
    private final Runnable checkPlaying = this::checkPlaying;
    private final StockSources sources;
    private final Runnable reconnect = () -> restore(true);
    private Object target;
    private boolean sleeping;
    private int revision;

    MusicStartup(Context app, SharedPreferences prefs, StockPlayback player, StockSources sources, SourceCheck source,
                 Handler worker) {
        this.worker = worker;
        this.app = app;
        this.prefs = prefs;
        this.player = player;
        this.source = source;
        this.sources = sources;
    }

    void install() {
        int boot = Settings.Global.getInt(app.getContentResolver(), Settings.Global.BOOT_COUNT, -1);
        sleeping = !interactive();
        int handled = prefs.getInt("boot", -1);
        cycle.boot(boot, handled, !sleeping, wasPlaying(), SystemClock.elapsedRealtime());
        if (boot >= 0 && boot != handled && !sleeping) state(false);
        if (!sleeping) player.syncPlaying();
        if (boot >= 0) prefs.edit().putInt("boot", boot).apply();
        IntentFilter events = new IntentFilter(Intent.ACTION_SCREEN_OFF);
        events.addAction(Intent.ACTION_SCREEN_ON);
        events.addAction(Intent.ACTION_SHUTDOWN);
        app.registerReceiver(this, events, null, worker, Context.RECEIVER_NOT_EXPORTED);
        app.getContentResolver().registerContentObserver(MusicProvider.URI, false, new ContentObserver(worker) {
            @Override public void onChange(boolean selfChange) { refresh(); }
        });
        refresh();
    }

    private boolean interactive() { return app.getSystemService(PowerManager.class).isInteractive(); }
    private boolean wasPlaying() { return prefs.getBoolean("playing", false); }

    void state(boolean playing) {
        if (sleeping) return; // Ignore session teardown while Android goes to sleep.
        if (playing != wasPlaying()) prefs.edit().putBoolean("playing", playing).apply();
    }

    void cancel() {
        target = null;
        worker.removeCallbacks(reconnect);
        worker.removeCallbacks(checkPlaying);
        cycle.cancel();
        worker.removeCallbacks(launch);
    }

    void playing(String pkg) {
        // An external player may already be audible at boot or resume, before our Play.
        long now = SystemClock.elapsedRealtime();
        boolean confirm = cycle.playingAtStartup(player.options, now) || cycle.confirmPlaying(pkg, now);
        cancel();
        if (confirm && sources != null && !sleeping && !player.superseded())
            sources.confirm(pkg, prefs, false);
    }

    private void checkPlaying() {
        if (!sleeping && !player.superseded()) player.syncPlaying();
    }

    @Override public void onReceive(Context context, Intent intent) {
        if (Intent.ACTION_SCREEN_ON.equals(intent.getAction())) {
            sleeping = false;
            if (cycle.wake(wasPlaying(), SystemClock.elapsedRealtime())) {
                state(false);
                player.syncPlaying();
                refresh();
            }
        } else {
            sleeping = true;
            cycle.sleep();
            player.cancel();
        }
    }

    private void refresh() {
        worker.removeCallbacks(launch);
        worker.removeCallbacks(checkPlaying);
        cycle.cancelConfirmation();
        int request = ++revision;
        reads.execute(() -> {
            try {
                MusicOptions options = MusicProvider.read(app);
                worker.post(() -> {
                    if (request != revision) return;
                    player.options = options;
                    if (restoring() && sources != null) {
                        try {
                            target = sources.restoreTarget(app, prefs, player);
                            restore(false);
                        } catch (RuntimeException failure) {
                            StockPlayback.log("source lookup failed " + failure);
                        }
                    }
                    long delay = cycle.remaining(options, SystemClock.elapsedRealtime());
                    if (delay < 0) {
                        cycle.consumePlay();
                        return;
                    }
                    StockPlayback.log("autoplay scheduled " + delay + " ms");
                    worker.postDelayed(launch, delay);
                });
            } catch (RuntimeException failure) {
                worker.post(() -> { if (request == revision) cancel(); });
                StockPlayback.log("settings unavailable " + failure.getClass().getSimpleName());
            }
        });
    }

    private boolean restoring() {
        return cycle.restoring(player.options, SystemClock.elapsedRealtime());
    }

    void bluetoothConnected() {
        if (!restoring() || target == null || sources.isBluetooth(target)) return;
        worker.removeCallbacks(reconnect);
        worker.postDelayed(reconnect, 600);
    }

    private boolean idle() {
        AudioManager audio = app.getSystemService(AudioManager.class);
        return interactive() && !audio.isMusicActive() && audio.getMode() == AudioManager.MODE_NORMAL
                && !player.busy() && !player.superseded();
    }

    private void restore(boolean bluetoothOnly) {
        try {
            if (target == null || !idle()) return;
            if (bluetoothOnly && (!restoring() || !sources.isBluetooth(sources.current()))) return;
            sources.activate(target);
        } catch (Exception | LinkageError failure) {
            StockPlayback.log("restore failed " + failure);
        }
    }

    private void launch() {
        try {
            if (!idle()) {
                checkPlaying();
                cancel();
                StockPlayback.log("autoplay skipped: busy");
                return;
            }
            cycle.consumePlay();
            String id;
            if (target != null) id = sources.appId(target);
            else if (source.allowed()) id = player.preferred();
            else return;
            if (id == null || !player.autoplay(id) || player.superseded()) return;
            cycle.sentPlay(id, SystemClock.elapsedRealtime());
            // The first PLAYING callback can precede listener registration at boot.
            // These fallback reads never send a transport command.
            worker.postDelayed(checkPlaying, 1800);
            worker.postDelayed(checkPlaying, 7000);
        } catch (Exception | LinkageError failure) {
            StockPlayback.log("autoplay unavailable " + failure.getClass().getSimpleName());
        }
    }
}
