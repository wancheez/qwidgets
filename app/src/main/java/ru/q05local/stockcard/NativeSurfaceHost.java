package ru.q05local.stockcard;

import android.app.Application;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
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

/** Authenticated surface transport and taps to the original native controls. */
final class NativeSurfaceHost {
    static final String ACTION = "ru.q05local.stockcard.OPEN_NATIVE_V1";
    static final String TOKEN = "ru.q05local.stockcard.SURFACE_V1";
    static final String PERMISSION = "android.permission.INTERNAL_SYSTEM_WINDOW";
    static final int READY = 1, ERROR = 2, RESIZE = 3, CLOSE = 4, TAP = 5, ARTWORK = 6;
    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static final Map<IBinder, Session> SESSIONS = new HashMap<>();
    static void log(String message) { XposedBridge.log("Q05Native: " + message); }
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
            CabinTemperature.register(application, MAIN);
            ru.q05local.washer.WasherBridge.register(application);
        } else if (NativeControls.CLIMATE.equals(application.getPackageName())) {
            ClimateBridge.register(application);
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
                                boolean leavingLock = extras.getBoolean("leavingLock");
                                if (leavingLock && !NativeControls.VEHICLE.equals(application.getPackageName())) return;
                                if (SESSIONS.values().stream().filter(session -> session.leavingLock == leavingLock).count() >= (leavingLock ? 1 : 2)) throw new IllegalStateException("Surface limit");
                                Context display = new ContextThemeWrapper(application.createDisplayContext(application.getSystemService(
                                        android.hardware.display.DisplayManager.class).getDisplay(0)),
                                        application.getApplicationInfo().theme);
                                Session session = new Session(display, host, callback, width, height, leavingLock);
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
    private static final class Session extends Binder implements IBinder.DeathRecipient {
        final Context context;
        final IBinder callback;
        final int launcherUid;
        SurfaceControlViewHost host;
        NativeControls controls;
        Bitmap renderBuffer, lastFrame;
        final Runnable drawFrame = this::drawArtwork;
        final boolean leavingLock, animateComfort;
        boolean closed;
        long fastFramesUntil;
        Session(Context context, IBinder hostToken, IBinder callback, int width, int height, boolean leavingLock) throws Exception {
            this.leavingLock = leavingLock;
            animateComfort = !leavingLock && NativeControls.CLIMATE.equals(context.getPackageName());
            this.context = context; this.callback = callback;
            launcherUid = context.getPackageManager().getApplicationInfo("com.tinnove.launcher", 0).uid;
            try {
                callback.linkToDeath(this, 0);
                controls = new NativeControls(context, NativeControls.CLIMATE.equals(context.getPackageName()), leavingLock);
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
                MAIN.removeCallbacks(drawFrame);
                MAIN.post(drawFrame);
            } finally { data.recycle(); surface.release(); }
        }
        @Override protected boolean onTransact(int code, Parcel data, Parcel reply, int flags) throws RemoteException {
            if (Binder.getCallingUid() != launcherUid) return false;
            data.enforceInterface(TOKEN);
            if (code == CLOSE) { MAIN.post(this::close); return true; }
            if (code == TAP) {
                float x = data.readFloat(), y = data.readFloat();
                MAIN.post(() -> tap(x, y));
                return true;
            }
            if (code == RESIZE) {
                int w = data.readInt(), h = data.readInt();
                if (dimensions(w, h)) MAIN.post(() -> { if (!closed && host != null) host.relayout(w, h); });
                return true;
            }
            return false;
        }
        private void drawArtwork() {
            if (closed || controls == null) return;
            int width = controls.root.getWidth(), height = controls.root.getHeight();
            try {
                if (dimensions(width, height)) {
                    if (renderBuffer == null || renderBuffer.getWidth() != width
                            || renderBuffer.getHeight() != height) {
                        renderBuffer = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888);
                    }
                    renderBuffer.eraseColor(Color.TRANSPARENT);
                    controls.root.draw(new Canvas(renderBuffer));
                    if (lastFrame == null || !renderBuffer.sameAs(lastFrame)) {
                        Bitmap frame = renderBuffer.asShared();
                        Parcel data = Parcel.obtain();
                        try {
                            data.writeInterfaceToken(TOKEN);
                            data.writeTypedObject(frame, 0);
                            callback.transact(ARTWORK, data, null, IBinder.FLAG_ONEWAY);
                            lastFrame = frame;
                        } finally {
                            data.recycle();
                        }
                    }
                }
                long interval = SystemClock.uptimeMillis() < fastFramesUntil ? 33 : 200;
                MAIN.postDelayed(drawFrame, interval);
            } catch (RemoteException failure) {
                close();
            } catch (RuntimeException failure) {
                log("artwork draw failed: " + android.util.Log.getStackTraceString(failure));
                sendError(callback, "Artwork " + failure.getClass().getSimpleName());
            }
        }
        private void stopArtwork() {
            MAIN.removeCallbacks(drawFrame);
            renderBuffer = null;
            lastFrame = null;
        }
        private void tap(float x, float y) {
            if (closed || controls == null || !(x >= 0 && y >= 0
                    && x < controls.root.getWidth() && y < controls.root.getHeight())) return;
            long now = SystemClock.uptimeMillis();
            MotionEvent event = MotionEvent.obtain(now, now, MotionEvent.ACTION_DOWN, x, y, 0);
            try {
                if (controls.root.dispatchTouchEvent(event)) {
                    event.setAction(MotionEvent.ACTION_UP);
                    controls.root.dispatchTouchEvent(event);
                    if (animateComfort) fastFramesUntil = now + 800;
                    MAIN.removeCallbacks(drawFrame);
                    MAIN.post(drawFrame);
                }
            } finally {
                event.recycle();
            }
        }
        @Override public void binderDied() { MAIN.post(this::close); }
        void close() {
            if (closed) return; closed = true;
            stopArtwork();
            SESSIONS.remove(callback, this); callback.unlinkToDeath(this, 0);
            try { if (host != null) host.release(); } catch (Throwable f) { log("surface cleanup: " + f); }
            if (controls != null) controls.close();
            host = null; controls = null;
            log("surface released " + context.getPackageName());
        }
    }
}
