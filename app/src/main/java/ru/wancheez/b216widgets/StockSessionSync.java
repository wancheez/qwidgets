package ru.wancheez.b216widgets;

import android.media.MediaMetadata;
import android.media.session.PlaybackState;
import android.os.Handler;
import android.os.Looper;
import java.lang.ref.WeakReference;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.concurrent.ConcurrentHashMap;

/** Re-read the session on the B216 MediaSessionRepo looper, where the OEM model is owned. */
final class StockSessionSync {
    private final ConcurrentHashMap<String, WeakReference<Object>> callbacks = new ConcurrentHashMap<>();
    private final Field controller, packageName, owner;
    private final Method handler, playback, state, metadata, title, onPlayback, onMetadata;
    final Class<?> callback;

    StockSessionSync(ClassLoader loader, String base) throws ReflectiveOperationException {
        Class<?> wrapper = loader.loadClass(base + "repos.MediaSessionScopeWrapper");
        callback = loader.loadClass(wrapper.getName() + "$generateSourceModel$callback$1");
        controller = field("$this_generateSourceModel");
        packageName = field("$pkgName");
        owner = field("this$0");
        handler = wrapper.getDeclaredMethod("getHandler");
        handler.setAccessible(true);
        playback = controller.getType().getMethod("getPlaybackState");
        state = playback.getReturnType().getMethod("getState");
        metadata = controller.getType().getMethod("getMetadata");
        title = metadata.getReturnType().getMethod("getString", String.class);
        onPlayback = callback.getMethod("onPlaybackStateChanged", playback.getReturnType());
        onMetadata = callback.getMethod("onMetadataChanged", metadata.getReturnType());
        onPlayback.setAccessible(true);
        onMetadata.setAccessible(true);
    }

    private Field field(String name) throws ReflectiveOperationException {
        Field result = callback.getDeclaredField(name);
        result.setAccessible(true);
        return result;
    }

    String packageId(Object listener) throws IllegalAccessException {
        return (String) packageName.get(listener);
    }

    void registered(Object listener) throws ReflectiveOperationException {
        String id = packageId(listener);
        if (!MediaPackages.PLAYERS.contains(id)) return;
        callbacks.put(id, new WeakReference<>(listener));
        // The OEM reads state and metadata before registering. Close that gap.
        refresh(id);
    }

    void disposed(Object listener) throws ReflectiveOperationException {
        String id = packageId(listener);
        WeakReference<Object> ref = callbacks.get(id);
        if (ref != null && ref.get() == listener) callbacks.remove(id, ref);
    }

    void refresh(String id) throws ReflectiveOperationException {
        WeakReference<Object> ref = callbacks.get(id);
        Object listener = ref == null ? null : ref.get();
        if (listener == null) return;
        Handler queue = (Handler) handler.invoke(owner.get(listener));
        if (queue.getLooper() == Looper.getMainLooper()) return;
        queue.post(() -> {
            queue.removeCallbacksAndMessages(ref);
            snapshot(id, ref, queue, 0);
        });
    }

    private void snapshot(String id, WeakReference<Object> ref, Handler queue, int attempt) {
        Object listener = ref.get();
        if (listener == null || callbacks.get(id) != ref) return;
        try {
            Object session = controller.get(listener);
            Object status = playback.invoke(session);
            if (status == null || (int) state.invoke(status) != PlaybackState.STATE_PLAYING) return;
            if (attempt == 0) onPlayback.invoke(listener, status);
            Object track = metadata.invoke(session);
            String name = track == null ? null : (String) title.invoke(track, MediaMetadata.METADATA_KEY_TITLE);
            boolean ready = name != null && !name.isEmpty();
            if (ready) onMetadata.invoke(listener, track);
            else if (attempt < 2) {
                // PLAYING can precede the title. Only re-read data, never issue a media key.
                queue.postDelayed(() -> snapshot(id, ref, queue, attempt + 1), ref, attempt == 0 ? 1800 : 5200);
            }
            StockPlayback.log("session refreshed " + id + " title=" + ready);
        } catch (ReflectiveOperationException | RuntimeException | LinkageError failure) {
            StockPlayback.log("session refresh failed " + failure);
        }
    }
}
