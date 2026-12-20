package ru.wancheez.b216widgets;

import android.content.Context;
import android.media.MediaMetadata;
import android.media.session.MediaController;
import android.media.session.MediaSession;
import android.media.session.MediaSessionManager;
import android.media.session.PlaybackState;
import android.os.Handler;
import android.os.Looper;
import java.util.List;
import java.util.function.Supplier;

/** One lifetime per attached card (or group of music cells). Only snapshots cross to UI. */
final class SessionObserver {
    interface Sink {
        void show(MediaController controller, PlaybackState state, MediaMetadata metadata, String pkg, String label);
    }

    private static final PlaybackQueue worker = new PlaybackQueue("QWidgets-sessions");
    private static final Handler ui = new Handler(Looper.getMainLooper());
    private final Context app;
    private final String fixed;
    private final Supplier<String> preferred;
    private final Sink sink;
    private volatile boolean closed;
    private MediaSessionManager manager;
    private final MediaSessionManager.OnActiveSessionsChangedListener listener = this::select;
    private MediaController current;
    private MediaController.Callback callback;
    private PlaybackState state;
    private MediaMetadata metadata;
    private String pkg, label;
    private boolean wantsMetadata;

    SessionObserver(Context context, String fixed, Supplier<String> preferred, boolean metadata, Sink sink) {
        this.app = context.getApplicationContext();
        this.fixed = fixed;
        this.preferred = preferred;
        this.wantsMetadata = metadata;
        this.sink = sink;
        worker.post(() -> {
            if (closed) return;
            try {
                manager = app.getSystemService(MediaSessionManager.class);
                manager.addOnActiveSessionsChangedListener(listener, null, worker.handler());
            } catch (RuntimeException unavailable) {
                manager = null; // A MediaBrowser can still supply its own token.
                NativeSurfaceHost.log("active sessions unavailable " + unavailable.getClass().getSimpleName());
            }
            scan();
        });
    }

    void execute(Runnable action) {
        worker.post(() -> { if (!closed) action.run(); });
    }

    void command(MediaController target, java.util.function.Consumer<MediaController.TransportControls> action) {
        execute(() -> {
            if (target != null && target == current) action.accept(target.getTransportControls());
        });
    }

    void browser(MediaSession.Token token) {
        execute(() -> {
            if (token != null) bind(new MediaController(app, token), null);
            else { bind(null, null); scan(); }
        });
    }

    void refresh() { execute(this::scan); }

    void metadata(boolean wanted) {
        execute(() -> {
            if (wanted == wantsMetadata) return;
            wantsMetadata = wanted;
            metadata = wanted && current != null ? current.getMetadata() : null;
            publish();
        });
    }

    private void scan() {
        if (manager != null) select(manager.getActiveSessions(null));
        else if (fixed == null) bind(null, null);
    }

    private void select(List<MediaController> sessions) {
        if (closed) return;
        try {
            String fallback = fixed == null ? preferred.get() : fixed;
            MediaController next = null;
            PlaybackState selected = null;
            if (sessions != null) for (MediaController candidate : sessions) {
                String id = candidate.getPackageName();
                if (fixed != null && !fixed.equals(id)) continue;
                PlaybackState status = candidate.getPlaybackState();
                boolean playing = status != null && status.getState() == PlaybackState.STATE_PLAYING;
                // A new player may be connecting while the previous one is still audible.
                if (playing || next == null || (!StockPlayback.playing(selected)
                        && (StockPlayback.playing(status) || id.equals(fallback)))) {
                    next = candidate;
                    selected = status;
                }
                if (playing || fixed != null) break;
            }
            // A connected browser can own a session absent from the system list.
            if (next != null || fixed == null) bind(next, selected);
        } catch (RuntimeException unavailable) {
            NativeSurfaceHost.log("session selection failed " + unavailable.getClass().getSimpleName());
        }
    }

    private void bind(MediaController next, PlaybackState initial) {
        if (closed) return;
        if (next != null && current != null && current.getSessionToken().equals(next.getSessionToken())) {
            if (initial != null) callback.onPlaybackStateChanged(initial);
            return;
        }
        unbind();
        current = next;
        pkg = next != null ? next.getPackageName() : fixed != null ? fixed : preferred.get();
        label = fixed == null ? appName(pkg) : null;
        state = initial;
        metadata = null;
        if (next != null) {
            callback = new MediaController.Callback() {
                @Override public void onPlaybackStateChanged(PlaybackState value) {
                    if (closed || callback != this) return;
                    if (state != null && value != null && state.getState() == value.getState()
                            && state.getActions() == value.getActions()) return;
                    state = value;
                    publish();
                }
                @Override public void onMetadataChanged(MediaMetadata value) {
                    if (closed || callback != this || !wantsMetadata) return;
                    // Some sessions repeat the initial metadata when registering the callback.
                    // MediaMetadata.equals ignores bitmaps, so preserve artwork-only changes.
                    if (metadata == value || (metadata != null && metadata.equals(value)
                            && metadata.getDescription().getIconBitmap() == value.getDescription().getIconBitmap()))
                        return;
                    metadata = value;
                    publish();
                }
                @Override public void onSessionDestroyed() {
                    if (closed || callback != this) return;
                    execute(() -> {
                        if (callback != this) return;
                        bind(null, null);
                        scan();
                    });
                }
            };
            next.registerCallback(callback, worker.handler());
            if (initial == null) state = next.getPlaybackState();
            if (wantsMetadata) metadata = next.getMetadata();
        }
        publish();
    }

    private String appName(String id) {
        if (id == null) return "Выбрать";
        if (MediaPackages.PLAYERS.contains(id)) return MediaPackages.label(id);
        android.content.pm.PackageManager pm = app.getPackageManager();
        try {
            return pm.getApplicationLabel(pm.getApplicationInfo(id, 0)).toString();
        } catch (android.content.pm.PackageManager.NameNotFoundException missing) {
            return id;
        }
    }

    private void publish() {
        MediaController session = current;
        PlaybackState status = state;
        MediaMetadata data = metadata;
        // Materialize the lazy description (including embedded artwork) off the UI thread.
        if (data != null) data.getDescription();
        String id = pkg, text = label;
        ui.post(() -> { if (!closed) sink.show(session, status, data, id, text); });
    }

    private void unbind() {
        if (current != null && callback != null) current.unregisterCallback(callback);
        current = null;
        callback = null;
    }

    void close() {
        closed = true;
        worker.post(() -> {
            try {
                if (manager != null) manager.removeOnActiveSessionsChangedListener(listener);
            } finally {
                unbind();
                metadata = null;
            }
        });
    }
}
