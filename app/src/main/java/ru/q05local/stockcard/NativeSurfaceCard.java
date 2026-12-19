package ru.q05local.stockcard;

import android.content.ComponentName;
import android.content.ContentProviderClient;
import android.content.Context;
import android.content.Intent;
import android.content.ServiceConnection;
import android.content.pm.ApplicationInfo;
import android.os.Binder;
import android.os.Bundle;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.Parcel;
import android.os.RemoteException;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.ViewConfiguration;
import android.view.SurfaceHolder;
import android.view.SurfaceView;
import android.widget.ImageView;
import android.graphics.Bitmap;
import android.view.SurfaceControlViewHost;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.TextView;

/** Launcher-side embedded surface. Preview never starts a native process or sends commands. */
final class NativeSurfaceCard extends FrameLayout implements SurfaceHolder.Callback {
    private final boolean light = WidgetTheme.isLight(getContext());
    static final int LEAVING_LOCK_HEIGHT = 84;
    private static final java.util.concurrent.ExecutorService SOURCE_START =
            java.util.concurrent.Executors.newSingleThreadExecutor();
    private ComfortSettings settings;
    private int settingsHeight;
    private final boolean comfort, preview, leavingLock;
    private final SurfaceView surface;
    private final ImageView artwork;
    private final TextView status;
    private final View previewContent;
    private final int touchSlop;
    private float downX, downY;
    private boolean tapPending;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final String target;
    private IBinder remote;
    private IBinder.DeathRecipient remoteDeath;
    private Binder callback;
    private ContentProviderClient provider;
    private ServiceConnection service;
    private boolean bound, started, alive, visible, incompatible;
    private int width, height, attempts, reconnects;
    private String trustedSource;
    private final Runnable restart = this::startWhenMeasured;
    NativeSurfaceCard(Context context, String id, boolean preview) {
        this(context, id, preview, false);
    }
    private NativeSurfaceCard(Context context, String id, boolean preview, boolean leavingLock) {
        super(context);
        this.preview = preview;
        this.leavingLock = leavingLock;
        comfort = CardLayout.IDS[2].equals(id);
        target = comfort ? NativeControls.CLIMATE : NativeControls.VEHICLE;
        if (!leavingLock) setBackground(CardFrame.background(context));
        setClipToOutline(true);
        previewContent = leavingLock ? new LeavingLockView(context) : new ControlsPreview(context, comfort);
        if (preview || !comfort) {
            LayoutParams previewLayout = new LayoutParams(-1, -1);
            if (comfort) previewLayout.bottomMargin = dp(LEAVING_LOCK_HEIGHT);
            addView(previewContent, previewLayout);
        }
        status = new TextView(context);
        status.setTextColor((light ? 0xff314e6c : 0xe5e9eff8));
        status.setTextSize(16);
        status.setGravity(Gravity.CENTER);
        status.setText("Подключение…");
        LayoutParams footer = new LayoutParams(-1, dp(36), Gravity.BOTTOM);
        footer.bottomMargin = dp(6);
        surface = new SurfaceView(context);
        touchSlop = ViewConfiguration.get(context).getScaledTouchSlop();
        surface.getHolder().setFormat(android.graphics.PixelFormat.TRANSLUCENT);
        surface.setAlpha(0f);
        artwork = new ImageView(context);
        artwork.setScaleType(ImageView.ScaleType.FIT_XY);
        if (!preview) {
            LayoutParams panel = new LayoutParams(-1, -1);
            int inset = leavingLock ? 0 : dp(2);
            panel.setMargins(inset, inset, inset, inset);
            if (comfort) {
                int lockHeight = dp(LEAVING_LOCK_HEIGHT);
                panel.bottomMargin += lockHeight;
                footer.bottomMargin += lockHeight;
            }
            addView(surface, panel);
            addView(artwork, new LayoutParams(panel));
            if (!leavingLock) addView(status, footer);
            surface.getHolder().addCallback(this);
            artwork.setOnTouchListener((view, event) -> handleSurfaceTouch(event));
            status.setOnClickListener(v -> {
                if (canConnect() && remote == null && !incompatible) {
                    main.removeCallbacks(restart);
                    if (callback != null) { attempts = 0; request(); }
                    else startWhenMeasured();
                }
            });
        }
        if (comfort) {
            View lock = preview ? new LeavingLockView(context) : new NativeSurfaceCard(context, "", false, true);
            addView(lock, new LayoutParams(-1, dp(LEAVING_LOCK_HEIGHT), Gravity.BOTTOM));
            settings = new ComfortSettings(context);
            addView(settings, new LayoutParams(-1, -2, Gravity.BOTTOM));
        }
        addOnAttachStateChangeListener(new OnAttachStateChangeListener() {
            @Override public void onViewAttachedToWindow(View view) {
                alive = true;
            }
            @Override public void onViewDetachedFromWindow(View view) {
                alive = false;
                stop();
            }
        });
    }
    int extraHeight(int width) {
        if (!comfort) return 0;
        // The status text wraps. Reserve its measured height before laying out the lock row.
        settings.measure(MeasureSpec.makeMeasureSpec(width, MeasureSpec.EXACTLY),
                MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED));
        int next = settings.getMeasuredHeight();
        for (int i = 0; i < getChildCount(); i++) {
            View child = getChildAt(i);
            if (child != settings) ((LayoutParams)child.getLayoutParams()).bottomMargin += next - settingsHeight;
        }
        settingsHeight = next;
        return dp(LEAVING_LOCK_HEIGHT) + settingsHeight;
    }

    private boolean handleSurfaceTouch(MotionEvent event) {
        if (remote == null) return false;
        int action = event.getActionMasked();
        if (action == MotionEvent.ACTION_DOWN) {
            downX = event.getX();
            downY = event.getY();
            tapPending = true;
            return true;
        }
        if (action == MotionEvent.ACTION_CANCEL || event.getPointerCount() != 1
                || Math.abs(event.getX() - downX) > touchSlop
                || Math.abs(event.getY() - downY) > touchSlop) {
            tapPending = false;
        }
        if (action == MotionEvent.ACTION_UP) {
            if (tapPending) sendTap(downX, downY);
            tapPending = false;
        }
        return true;
    }

    private void sendTap(float x, float y) {
        Parcel data = Parcel.obtain();
        try {
            data.writeInterfaceToken(NativeSurfaceHost.TOKEN);
            data.writeFloat(x);
            data.writeFloat(y);
            remote.transact(NativeSurfaceHost.TAP, data, null, IBinder.FLAG_ONEWAY);
        } catch (RemoteException failure) {
            NativeSurfaceHost.log("tap IPC: " + failure.getClass().getSimpleName());
        } finally {
            data.recycle();
        }
    }

    @Override public void onVisibilityAggregated(boolean visible) {
        super.onVisibilityAggregated(visible);
        if (surface == null || preview) return;
        this.visible = visible;
        if (!visible) { surface.setVisibility(INVISIBLE); stop(); }
        else {
            surface.setVisibility(VISIBLE);
            surface.post(restart);
        }
    }
    @Override public void surfaceCreated(SurfaceHolder holder) {
        alive = isAttachedToWindow();
        surface.post(this::startWhenMeasured);
    }
    @Override public void surfaceChanged(SurfaceHolder holder, int format, int w, int h) {
        width = w; height = h;
        if (remote != null) command(NativeSurfaceHost.RESIZE);
        else surface.post(this::startWhenMeasured);
    }
    @Override public void surfaceDestroyed(SurfaceHolder holder) {
        width = 0;
        height = 0;
        stop();
    }

    private boolean canConnect() {
        return alive && visible && !preview && isShown() && surface.getHolder().getSurface().isValid()
                && NativeSurfaceHost.dimensions(width, height);
    }

    private void startWhenMeasured() {
        if (!canConnect() || started || incompatible) return;
        started = true;
        NativeSurfaceHost.log("slot " + target + " " + width + "x" + height);
        start();
    }
    private void start() {
        try {
            String expected = comfort ? NativeControls.CLIMATE_SHA : NativeControls.VEHICLE_SHA;
            ApplicationInfo app = getContext().getPackageManager().getApplicationInfo(target, 0);
            if (!app.sourceDir.equals(trustedSource)) {
                if (!expected.equals(StockCardHook.sha256(app.sourceDir))) {
                    incompatible = true;
                    stop();
                    fail("Версия штатного приложения не поддерживается");
                    NativeSurfaceHost.log("unsupported native APK for " + target);
                    return;
                }
                trustedSource = app.sourceDir;
            }
            int uid = app.uid;
            final Binder receiver = new Binder() {
                @Override protected boolean onTransact(int code, Parcel data, Parcel reply, int flags) throws RemoteException {
                    if (Binder.getCallingUid() != uid) return false;
                    data.enforceInterface(NativeSurfaceHost.TOKEN);
                    if (code == NativeSurfaceHost.READY) {
                        IBinder session = data.readStrongBinder();
                        SurfaceControlViewHost.SurfacePackage pkg = data.readTypedObject(SurfaceControlViewHost.SurfacePackage.CREATOR);
                        main.post(() -> {
                            if (!canConnect() || callback != this) {
                                closeSession(session);
                                if (pkg != null) pkg.release();
                                return;
                            }
                            if (remote != null && remote.equals(session)) {
                                if (pkg != null) pkg.release();
                                return;
                            }
                            if (remote != null) releaseSession();
                            if (pkg == null || session == null) {
                                closeSession(session);
                                if (pkg != null) pkg.release();
                                reconnect("Кнопки не загрузились");
                                return;
                            }
                            pkg.release();
                            remote = session;
                            remoteDeath = () -> main.post(() -> {
                                if (remote == session) reconnect("Связь прервана");
                            });
                            try {
                                session.linkToDeath(remoteDeath, 0);
                            } catch (RemoteException failure) {
                                reconnect("Связь прервана");
                                return;
                            }
                            reconnects = 0;
                            main.removeCallbacks(restart);
                            main.removeCallbacks(retry);
                            command(NativeSurfaceHost.RESIZE);
                            NativeSurfaceHost.log("slot attached " + target);

                        });
                        return true;
                    }
                    if (code == NativeSurfaceHost.ARTWORK) {
                        Bitmap frame = data.readTypedObject(Bitmap.CREATOR);
                        main.post(() -> {
                            if (callback == this && remote != null && frame != null) {
                                artwork.setImageBitmap(frame);
                                previewContent.setVisibility(INVISIBLE);
                                status.setVisibility(GONE);
                            }
                        });
                        return true;
                    }
                    if (code == NativeSurfaceHost.ERROR) {
                        String error = data.readString(); main.post(() -> {
                            if (callback == this && (remote == null
                                    || (error != null && error.startsWith("Artwork ")))) {
                                reconnect("Компонент ещё не готов");
                            }
                            NativeSurfaceHost.log("remote error " + error);
                        }); return true;
                    }
                    return false;
                }
            };
            callback = receiver;
            if (comfort) {
                service = new ServiceConnection() {
                    @Override public void onServiceConnected(ComponentName name, IBinder binder) {
                        if (service == this && attempts == 0) request();
                    }
                    @Override public void onNullBinding(ComponentName name) {
                        if (service == this && attempts == 0) request();
                    }
                    @Override public void onServiceDisconnected(ComponentName name) {
                        if (service == this) reconnect("Связь прервана");
                    }
                    @Override public void onBindingDied(ComponentName name) {
                        if (service == this) reconnect("Штатный компонент перезапускается");
                    }
                };
                bound = getContext().bindService(new Intent().setComponent(new ComponentName(target,
                        "com.wt.airconditioner.AirConditionerService")), service, Context.BIND_AUTO_CREATE);
                if (!bound) throw new IllegalStateException("Native climate service binding refused");
            } else {
                SOURCE_START.execute(() -> acquireVehicleProvider(receiver));
                return;
            }
            attempts = 0; request();
        } catch (Exception failure) {
            NativeSurfaceHost.log("client: " + failure);
            reconnect("Штатный компонент пока недоступен");
        }
    }

    private void acquireVehicleProvider(Binder receiver) {
        ContentProviderClient client = null;
        try {
            client = getContext().getContentResolver()
                    .acquireUnstableContentProviderClient(target + ".androidx-startup");
        } catch (RuntimeException failure) {
            NativeSurfaceHost.log("vehicle provider: " + failure);
        }
        ContentProviderClient acquired = client;
        main.post(() -> {
            if (callback != receiver || !canConnect()) {
                if (acquired != null) acquired.close();
            } else if (acquired == null) {
                reconnect("Настройки автомобиля ещё загружаются");
            } else {
                provider = acquired;
                attempts = 0;
                request();
            }
        });
    }
    private final Runnable retry = this::request;
    private void request() {
        main.removeCallbacks(retry);
        if (!canConnect() || remote != null) return;
        if (callback == null) {
            startWhenMeasured();
            return;
        }
        if (!comfort && provider == null) return;
        if (++attempts > 5) {
            NativeSurfaceHost.log("slot timeout " + target + " host=" + (surface.getHostToken() != null));
            reconnect("Ожидание штатного компонента");
            return;
        }
        if (surface.getHostToken() == null || !NativeSurfaceHost.dimensions(width, height)) {
            main.postDelayed(retry, 350);
            return;
        }
        Bundle extras = new Bundle(); extras.putBinder("callback", callback); extras.putBinder("host", surface.getHostToken());
        if (leavingLock) extras.putBoolean("leavingLock", true);
        extras.putInt("width", width); extras.putInt("height", height);
        try {
            getContext().sendBroadcast(new Intent(NativeSurfaceHost.ACTION).setPackage(target).putExtras(extras));
        } catch (RuntimeException failure) {
            NativeSurfaceHost.log("open request failed " + failure.getClass().getSimpleName());
            reconnect("Не удалось подключиться");
            return;
        }
        main.postDelayed(retry, attempts * 1200L);
    }
    private void fail(String text) {
        surface.setAlpha(0f);
        previewContent.setVisibility(VISIBLE);
        status.setText(text);
        status.setVisibility(VISIBLE);
    }
    private void command(int code) {
        if (remote == null) return;
        Parcel p = Parcel.obtain();
        try {
            p.writeInterfaceToken(NativeSurfaceHost.TOKEN);
            if (code == NativeSurfaceHost.RESIZE) { p.writeInt(width); p.writeInt(height); }
            remote.transact(code, p, null, IBinder.FLAG_ONEWAY);
        } catch (RemoteException failure) { NativeSurfaceHost.log("client IPC: " + failure); }
        finally { p.recycle(); }
    }
    private static void closeSession(IBinder session) {
        if (session == null) return;
        Parcel p = Parcel.obtain();
        try { p.writeInterfaceToken(NativeSurfaceHost.TOKEN); session.transact(NativeSurfaceHost.CLOSE, p, null, IBinder.FLAG_ONEWAY); }
        catch (RemoteException ignored) { } finally { p.recycle(); }
    }
    private void reconnect(String reason) {
        stop();
        if (!canConnect() || incompatible) return;
        fail("Переподключение…");
        long delay = Math.min(15_000L, 1000L << Math.min(reconnects++, 4));
        NativeSurfaceHost.log("retry " + target + " in " + delay + "ms: " + reason);
        main.postDelayed(restart, delay);
    }

    private void releaseSession() {
        if (remote != null && remoteDeath != null) {
            try { remote.unlinkToDeath(remoteDeath, 0); } catch (java.util.NoSuchElementException ignored) { }
        }
        closeSession(remote);
        remote = null;
        remoteDeath = null;
    }

    private void stop() {
        main.removeCallbacks(retry);
        main.removeCallbacks(restart);
        callback = null;
        tapPending = false;
        releaseSession();
        artwork.setImageDrawable(null);
        surface.setAlpha(0f);
        previewContent.setVisibility(VISIBLE);
        status.setText("Подключение…");
        status.setVisibility(VISIBLE);
        started = false;
        attempts = 0;
        if (provider != null) provider.close();
        provider = null;
        if (bound && service != null) try { getContext().unbindService(service); } catch (RuntimeException ignored) { }
        bound = false;
        service = null;
    }
    private int dp(int n) { return Math.round(n * getResources().getDisplayMetrics().density); }
}
