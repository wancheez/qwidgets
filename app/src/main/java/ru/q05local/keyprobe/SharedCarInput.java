package ru.q05local.keyprobe;

import android.content.Context;
import android.view.KeyEvent;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.BiConsumer;
import java.util.function.Consumer;

/** The activity and foreground detector share one stock Binder registration. */
final class SharedCarInput implements AutoCloseable {
    private static final CopyOnWriteArrayList<SharedCarInput> clients = new CopyOnWriteArrayList<>();
    private static StockCarInput source;
    private final Consumer<String> status;
    private final BiConsumer<KeyEvent, Integer> keys;

    // Activity and service lifecycle methods run on the main thread.
    SharedCarInput(Context context, Consumer<String> status, BiConsumer<KeyEvent, Integer> keys) {
        this.status = status;
        this.keys = keys;
        clients.add(this);
        if (source == null) reconnect(context);
    }

    static boolean connected() {
        return source != null && source.connected();
    }

    static void reconnect(Context context) {
        if (source != null) source.close();
        if (!clients.isEmpty()) {
            source = new StockCarInput(context,
                    line -> { for (SharedCarInput c : clients) c.status.accept(line); },
                    (event, display) -> { for (SharedCarInput c : clients) c.keys.accept(event, display); });
            source.start();
        }
    }

    @Override public void close() {
        if (clients.remove(this) && clients.isEmpty()) {
            source.close();
            source = null;
        }
    }
}
