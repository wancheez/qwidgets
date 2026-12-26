package ru.wancheez.b216widgets;

import android.app.Application;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Picture;
import android.os.Binder;
import android.os.Bundle;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.Parcel;
import android.os.RemoteException;
import android.os.SystemClock;
import android.view.ContextThemeWrapper;
import android.view.MotionEvent;
import android.view.SurfaceControlViewHost;
import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedBridge;
import de.robv.android.xposed.XposedHelpers;
import de.robv.android.xposed.callbacks.XC_LoadPackage;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.Executor;
import java.util.concurrent.Executors;

/** Authenticated surface transport and taps to the original native controls. */
final class NativeSurfaceHost {
    static final String ACTION = "ru.wancheez.b216widgets.OPEN_NATIVE_V1";
    static final String TOKEN = "ru.wancheez.b216widgets.SURFACE_V1";
    static final String PERMISSION = "android.permission.INTERNAL_SYSTEM_WINDOW";
    static final int READY = 1, ERROR = 2, RESIZE = 3, CLOSE = 4, TAP = 5, ARTWORK = 6, THEME = 7, CABIN = 8;
    static final int PAUSE = 9, RESUME = 10, PRESET_PRESS = 11;
    private static final Executor ART = Executors.newSingleThreadExecutor();
    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static final Map<IBinder, Session> SESSIONS = new HashMap<>();
    static void log(String message) { XposedBridge.log("B216Native: " + message); }
    static void install(XC_LoadPackage.LoadPackageParam load) {
        try {
            Class<?> app = load.classLoader.loadClass(load.appInfo.className == null
                    ? Application.class.getName() : load.appInfo.className);
            XposedHelpers.findAndHookMethod(app, "onCreate", new XC_MethodHook() {
                @Override protected void afterHookedMethod(MethodHookParam param) {
                    if (param.hasThrowable()) return;
                    Application application = (Application) param.thisObject;
                    register(application);
                }
            });
        } catch (Throwable failure) { log("hook failed: " + failure); }
    }
    static void register(Application application) {
        if (NativeControls.VEHICLE.equals(application.getPackageName())) {
            VehicleFeedHost.register(application);
        }
        application.registerReceiver(new BroadcastReceiver() {
            @Override public void onReceive(Context context, Intent intent) {
                if (!ACTION.equals(intent.getAction())) return;
                Bundle extras = intent.getExtras();
                if (extras == null) return;
                IBinder callback = extras.getBinder("callback"), host = extras.getBinder("host");
                int width = extras.getInt("width"), height = extras.getInt("height");
                if (callback == null || host == null || !dimensions(width, height)) return;
                try {
                    Session prior = SESSIONS.get(callback);
                    if (prior != null) { prior.send(); return; }
                    if (SESSIONS.size() >= 16) throw new IllegalStateException("Surface limit");
                    Context display = new ContextThemeWrapper(application.createDisplayContext(application.getSystemService(
                            android.hardware.display.DisplayManager.class).getDisplay(0)),
                            application.getApplicationInfo().theme);
                    Session session = new Session(display, host, callback, width, height, extras.getString("block", ""));
                    session.controls.applyTheme(extras.getBoolean("night", true));
                    SESSIONS.put(callback, session);
                    session.send();
                } catch (Throwable failure) {
                    log("open failed: " + android.util.Log.getStackTraceString(failure));
                    Session failed = SESSIONS.remove(callback);
                    if (failed != null) failed.close();
                    sendError(callback, failure.getClass().getSimpleName());
                }
            }
        }, new IntentFilter(ACTION), PERMISSION, MAIN, Context.RECEIVER_EXPORTED);
        log("receiver ready " + application.getPackageName());
    }
    static boolean dimensions(int width, int height) { return width >= 100 && height >= 60 && width <= 3000 && height <= 2000; }
    private static void sendError(IBinder callback, String message) {
        Parcel data = Parcel.obtain();
        try { data.writeInterfaceToken(TOKEN); data.writeString(message);
            callback.transact(ERROR, data, null, IBinder.FLAG_ONEWAY);
        } catch (RemoteException ignored) { } finally { data.recycle(); }
    }
    /** Only the artwork executor accesses the pixels. */
    static final class Frames {
        final int width, height;
        private Bitmap buffer, last;

        Frames(int width, int height) {
            this.width = width;
            this.height = height;
        }

        Bitmap changedFrame(Picture commands) {
            Bitmap pixels;
            if (commands.requiresHardwareAcceleration()) {
                pixels = Bitmap.createBitmap(commands, width, height, Bitmap.Config.ARGB_8888);
            } else {
                if (buffer == null) buffer = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888);
                buffer.eraseColor(Color.TRANSPARENT);
                new Canvas(buffer).drawPicture(commands);
                pixels = buffer;
            }
            if (last != null && pixels.sameAs(last)) return null;
            last = pixels.asShared();
            return last;
        }
    }

    private static final class Session extends Binder implements IBinder.DeathRecipient {
        final Context context;
        final IBinder callback;
        final int launcherUid;
        SurfaceControlViewHost host;
        NativeControls controls;
        // Replacing the buffer invalidates work queued before pause, resize or teardown.
        private volatile Frames frames;
        private boolean drawing, dirty;
        final Runnable drawFrame = this::drawArtwork;
        private final android.view.ViewTreeObserver.OnDrawListener onDraw = () -> requestFrame(false);
        private long scheduledAt, lastDraw, animateUntil;
        boolean closed, paused;
        Session(Context context, IBinder hostToken, IBinder callback, int width, int height, String block) throws Exception {
            this.context = context; this.callback = callback;
            launcherUid = context.getPackageManager().getApplicationInfo("com.tinnove.launcher", 0).uid;
            try {
                callback.linkToDeath(this, 0);
                controls = new NativeControls(context, block);
                host = new SurfaceControlViewHost(context, context.getDisplay(), hostToken);
                EmbeddedTouchFrame content = new EmbeddedTouchFrame(context, () -> {
                    try {
                        if (!closed && !host.transferTouchGestureToHost())
                            log("launcher rejected scroll handoff " + context.getPackageName());
                    } catch (RuntimeException failure) {
                        log("scroll handoff failed " + failure.getClass().getSimpleName());
                    }
                });
                content.addView(controls.root, new android.widget.FrameLayout.LayoutParams(-1, -1));
                host.setView(content, width, height);
                controls.root.getViewTreeObserver().addOnDrawListener(onDraw);
            } catch (Throwable failure) { close(); throw failure; }
        }
        void send() throws RemoteException {
            SurfaceControlViewHost.SurfacePackage surface = host.getSurfacePackage();
            if (surface == null) throw new IllegalStateException("Missing native surface");
            Parcel data = Parcel.obtain();
            try {
                data.writeInterfaceToken(TOKEN); data.writeStrongBinder(this);
                data.writeTypedObject(surface, 0);
                callback.transact(READY, data, null, IBinder.FLAG_ONEWAY);
                log("surface attached " + context.getPackageName());
                requestFrame(true);
            } finally { data.recycle(); surface.release(); }
        }
        @Override protected boolean onTransact(int code, Parcel data, Parcel reply, int flags) throws RemoteException {
            if (Binder.getCallingUid() != launcherUid) return false;
            data.enforceInterface(TOKEN);
            if (code == CLOSE) { MAIN.post(this::close); return true; }
            if (code == PAUSE || code == RESUME) {
                MAIN.post(() -> {
                    if (closed) return;
                    boolean hide = code == PAUSE;
                    if (paused == hide) return;
                    paused = hide;
                    controls.setPaused(hide);
                    stopArtwork();
                    if (!paused) requestFrame(true);
                });
                return true;
            }
            if (code == CABIN) {
                double value = data.readDouble();
                MAIN.post(() -> {
                    if (!closed && controls != null) controls.showCabin(value);
                });
                return true;
            }
            if (code == THEME) {
                boolean night = data.readBoolean();
                MAIN.post(() -> {
                    if (!closed && controls != null) controls.applyTheme(night);
                });
                return true;
            }
            if (code == PRESET_PRESS) {
                float x = data.readFloat(), y = data.readFloat();
                boolean save = data.readBoolean();
                long sent = data.readLong();
                MAIN.post(() -> {
                    long age = SystemClock.elapsedRealtime() - sent;
                    if (!closed && !paused && controls.memory != null && age >= 0 && age < 1000)
                        controls.memory.press(x, y, save);
                });
                return true;
            }
            if (code == TAP) {
                float x = data.readFloat(), y = data.readFloat();
                MAIN.post(() -> tap(x, y));
                return true;
            }
            if (code == RESIZE) {
                int w = data.readInt(), h = data.readInt();
                if (dimensions(w, h)) MAIN.post(() -> {
                    if (closed || host == null) return;
                    if (frames != null && (frames.width != w || frames.height != h)) frames = null;
                    host.relayout(w, h);
                });
                return true;
            }
            return false;
        }
        // Observe native invalidations. Keep one pending frame, including a watchdog
        // for stock controls that update state without invalidating the hierarchy.
        private void requestFrame(boolean immediate) {
            if (closed || paused) return;
            if (drawing) { dirty = true; return; }
            long now = SystemClock.uptimeMillis();
            scheduleFrame(immediate ? now : Math.max(now, lastDraw + (now < animateUntil ? 50 : 100)));
        }

        private void scheduleFrame(long at) {
            if (scheduledAt != 0 && scheduledAt <= at) return;
            MAIN.removeCallbacks(drawFrame);
            scheduledAt = at;
            MAIN.postAtTime(drawFrame, at);
        }

        private void drawArtwork() {
            scheduledAt = 0;
            if (closed || paused || controls == null) return;
            if (drawing) { dirty = true; return; }
            lastDraw = SystemClock.uptimeMillis();
            int width = controls.root.getWidth(), height = controls.root.getHeight();
            if (!dimensions(width, height)) {
                scheduleFrame(lastDraw + 2000);
                return;
            }
            if (frames == null || frames.width != width || frames.height != height)
                frames = new Frames(width, height);
            Frames target = frames;
            try {
                // Android Views must only be traversed by their owning thread.
                Picture commands = new Picture();
                controls.root.draw(commands.beginRecording(width, height));
                commands.endRecording();
                drawing = true;
                ART.execute(() -> render(target, commands));
            } catch (RuntimeException failure) {
                drawing = false;
                failArtwork(failure);
            }
        }

        private void render(Frames target, Picture commands) {
            try {
                if (frames != target) return;
                Bitmap frame = target.changedFrame(commands);
                if (frame == null || frames != target) return;
                Parcel data = Parcel.obtain();
                try {
                    data.writeInterfaceToken(TOKEN);
                    data.writeTypedObject(frame, 0);
                    if (frames == target) callback.transact(ARTWORK, data, null, IBinder.FLAG_ONEWAY);
                } finally {
                    data.recycle();
                }
            } catch (RemoteException failure) {
                MAIN.post(this::close);
            } catch (RuntimeException failure) {
                MAIN.post(() -> { if (frames == target) failArtwork(failure); });
            } finally {
                MAIN.post(this::frameComplete);
            }
        }

        private void frameComplete() {
            drawing = false;
            if (closed || paused) return;
            if (dirty) {
                dirty = false;
                requestFrame(false);
            } else {
                long now = SystemClock.uptimeMillis();
                scheduleFrame(now + (now < animateUntil ? 50 : 2000));
            }
        }

        private void failArtwork(RuntimeException failure) {
            log("artwork draw failed: " + android.util.Log.getStackTraceString(failure));
            sendError(callback, "Artwork " + failure.getClass().getSimpleName());
        }

        private void stopArtwork() {
            MAIN.removeCallbacks(drawFrame);
            scheduledAt = animateUntil = 0;
            frames = null;
            dirty = false;
        }
        private void tap(float x, float y) {
            if (closed || paused || controls == null || !(x >= 0 && y >= 0
                    && x < controls.root.getWidth() && y < controls.root.getHeight())) return;
            long now = SystemClock.uptimeMillis();
            MotionEvent event = MotionEvent.obtain(now, now, MotionEvent.ACTION_DOWN, x, y, 0);
            try {
                if (controls.root.dispatchTouchEvent(event)) {
                    event.setAction(MotionEvent.ACTION_UP);
                    controls.root.dispatchTouchEvent(event);
                    animateUntil = now + 400;
                    requestFrame(true);
                }
            } finally {
                event.recycle();
            }
        }
        @Override public void binderDied() { MAIN.post(this::close); }
        void close() {
            if (closed) return; closed = true;
            stopArtwork();
            if (controls != null && controls.root.getViewTreeObserver().isAlive())
                controls.root.getViewTreeObserver().removeOnDrawListener(onDraw);
            SESSIONS.remove(callback, this); callback.unlinkToDeath(this, 0);
            try { if (host != null) host.release(); } catch (Throwable f) { log("surface cleanup: " + f); }
            if (controls != null) controls.close();
            host = null; controls = null;
            log("surface released " + context.getPackageName());
        }
    }
}
