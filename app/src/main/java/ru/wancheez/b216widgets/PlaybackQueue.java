package ru.wancheez.b216widgets;

import android.os.Handler;
import android.os.HandlerThread;
import java.util.ArrayDeque;

/** Serializes session callbacks, user commands and timers without waiting for a Looper on the UI. */
final class PlaybackQueue extends HandlerThread {
    private final ArrayDeque<Runnable> pending = new ArrayDeque<>();
    private volatile Handler handler;

    PlaybackQueue() {
        this("QWidgets-music");
    }

    PlaybackQueue(String name) {
        super(name);
        start();
    }

    @Override protected void onLooperPrepared() {
        Handler ready = new Handler(getLooper());
        synchronized (pending) {
            while (!pending.isEmpty()) ready.post(pending.removeFirst());
            handler = ready;
        }
    }

    Handler handler() { return handler; }

    void post(Runnable action) {
        Runnable guarded = () -> {
            try {
                action.run();
            } catch (RuntimeException | LinkageError failure) {
                NativeSurfaceHost.log("music task failed " + failure);
            }
        };
        synchronized (pending) {
            if (handler == null) pending.addLast(guarded);
            else handler.post(guarded);
        }
    }
}
