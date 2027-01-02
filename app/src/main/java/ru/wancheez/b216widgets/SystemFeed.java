package ru.wancheez.b216widgets;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.Consumer;
import ru.wancheez.b216widgets.SystemMetrics.Source;

/** Exactly one poll per visible source, shared across all launcher cards. */
final class SystemFeed implements Runnable {
    private static final Handler ui = new Handler(Looper.getMainLooper());
    private static final ExecutorService worker = Executors.newSingleThreadExecutor();
    private static final EnumMap<Source, SystemFeed> active = new EnumMap<>(Source.class);

    private final List<Consumer<SystemMetrics>> listeners = new ArrayList<>();
    private final SystemReader reader;
    private SystemMetrics current = SystemMetrics.MISSING;

    private SystemFeed(Context app, Source source) {
        reader = new SystemReader(app, source);
    }

    static Runnable subscribe(Context context, Source source, Consumer<SystemMetrics> listener) {
        SystemFeed feed = active.computeIfAbsent(source, s -> new SystemFeed(context.getApplicationContext(), s));
        feed.listeners.add(listener);
        listener.accept(feed.current);
        if (feed.listeners.size() == 1) ui.post(feed);
        return () -> {
            if (feed.listeners.remove(listener) && feed.listeners.isEmpty()) {
                active.remove(source);
                ui.removeCallbacks(feed);
            }
        };
    }

    @Override public void run() {
        worker.execute(() -> {
            SystemMetrics sample = reader.read();
            ui.post(() -> {
                // A new subscription after the last detach has its own reader and CPU baseline.
                if (listeners.isEmpty()) return;
                current = sample;
                for (Consumer<SystemMetrics> listener : new ArrayList<>(listeners)) listener.accept(sample);
                if (!listeners.isEmpty()) ui.postDelayed(this, reader.delayMs);
            });
        });
    }
}
