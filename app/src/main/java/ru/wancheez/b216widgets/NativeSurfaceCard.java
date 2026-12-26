package ru.wancheez.b216widgets;
import android.content.ContentProviderClient;

import android.content.ComponentName;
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
    private final boolean preview;
    private ClimateTheme theme;
    private View sample;
    private final SurfaceView surface;
    private final ImageView artwork;
    private final TextView status;
    private final int touchSlop;
    private float downX, downY;
    private boolean tapPending;
    private boolean paused, frameReady;
    // Reserve room for a full visible 4×2 grid within the host's 16-session limit.
    private static final java.util.ArrayDeque<NativeSurfaceCard> hidden = new java.util.ArrayDeque<>();
    private final Runnable expire = this::stop;
    private final Runnable frameTimeout = () -> reconnect("Нет изображения");
    private final Handler main = new Handler(Looper.getMainLooper());
    private final String target;
    private IBinder remote;
    private IBinder.DeathRecipient remoteDeath;
    private Binder callback;
    private ServiceConnection service;
    private boolean bound, started, alive, visible, incompatible;
    private int width, height, attempts, reconnects;
    // One sequential verifier per launcher. Never hash an APK on the scrolling thread.
    private static final java.util.concurrent.ExecutorService verifier =
            java.util.concurrent.Executors.newSingleThreadExecutor();
    private final Object frameKey = new Object();
    private int generation;
    private Runnable unsubscribeCabin;
    private double cabin = Double.NaN;
    private final Runnable restart = this::startWhenMeasured;
    private final String block;
    NativeSurfaceCard(Context context, boolean preview) {
        this(context, preview, "");
    }
    NativeSurfaceCard(Context context, boolean preview, String block) {
        super(context);
        WidgetCaches.install(context);
        this.preview = preview;
        this.block = block;
        target = block.equals("service") || block.equals("sensitivity") || block.equals("leavingLock")
                ? NativeControls.VEHICLE : NativeControls.CLIMATE;
        setClipToOutline(true);
        status = new TextView(context);
        applyColors(CardSkin.read(context, null).mode);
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
            int inset = dp(2);
            panel.setMargins(inset, inset, inset, inset);
            addView(surface, panel);
            addView(artwork, new LayoutParams(panel));
            addView(status, footer);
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
        addOnAttachStateChangeListener(new OnAttachStateChangeListener() {
            @Override public void onViewAttachedToWindow(View view) {
                alive = true;
            }
            @Override public void onViewDetachedFromWindow(View view) {
                alive = false;
                visible = false;
                hideCard();
            }
        });
    }

    void applyColors(ClimateTheme next) {
        if (next == theme) return;
        theme = next;
        status.setTextColor(theme.status);
        if (preview) {
            if (sample != null) removeView(sample);
            if ("presets".equals(block)) {
                ClimateMemoryCard memory = new ClimateMemoryCard(getContext(), true);
                memory.applyTheme(theme);
                sample = memory;
            } else sample = new ControlsPreview(getContext(), theme);
            addView(sample, new LayoutParams(-1, -1));
        } else {
            command(NativeSurfaceHost.THEME);
            NativeSurfaceHost.log("climate theme " + theme);
        }
    }

    private final Runnable hold = this::savePreset;

    private void savePreset() {
        if (!tapPending || remote == null || !frameReady || !visible) return;
        tapPending = false;
        sendTap(downX, downY, true);
    }

    private void cancelTouch() {
        tapPending = false;
        main.removeCallbacks(hold);
        artwork.setTag(null);
    }

    private boolean handleSurfaceTouch(MotionEvent event) {
        if (remote == null || !frameReady || !visible) return false;
        int action = event.getActionMasked();
        if (action == MotionEvent.ACTION_DOWN) {
            downX = event.getX();
            downY = event.getY();
            tapPending = true;
            if ("presets".equals(block) && ClimateMemoryCard.slotRow(getContext(), artwork.getHeight(), downY)) {
                artwork.setTag(NativeSurfaceCard.class);
                main.postDelayed(hold, 2000);
            }
            return true;
        }
        if (action == MotionEvent.ACTION_CANCEL || event.getPointerCount() != 1
                || Math.abs(event.getX() - downX) > touchSlop
                || Math.abs(event.getY() - downY) > touchSlop) {
            cancelTouch();
        }
        if (action == MotionEvent.ACTION_UP) {
            if (tapPending && (!"presets".equals(block) || event.getEventTime() - event.getDownTime() < 500))
                sendTap(downX, downY, false);
            cancelTouch();
        }
        return true;
    }

    private void sendTap(float x, float y, boolean save) {
        Parcel data = Parcel.obtain();
        try {
            data.writeInterfaceToken(NativeSurfaceHost.TOKEN);
            data.writeFloat(x);
            data.writeFloat(y);
            int code = NativeSurfaceHost.TAP;
            if ("presets".equals(block)) {
                code = NativeSurfaceHost.PRESET_PRESS;
                data.writeBoolean(save);
                data.writeLong(android.os.SystemClock.elapsedRealtime());
            }
            remote.transact(code, data, null, IBinder.FLAG_ONEWAY);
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
        if (!visible) { hideCard(); surface.setVisibility(INVISIBLE); }
        else {
            restoreFrame();
            surface.setVisibility(VISIBLE);
            surface.post(restart);
        }
    }
    @Override public void surfaceCreated(SurfaceHolder holder) {
        alive = isAttachedToWindow();
        surface.post(this::startWhenMeasured);
    }
    @Override public void surfaceChanged(SurfaceHolder holder, int format, int w, int h) {
        if (tapPending && (width != w || height != h)) cancelTouch();
        width = w; height = h;
        if (remote != null && !paused) command(NativeSurfaceHost.RESIZE);
        else surface.post(this::startWhenMeasured);
    }
    @Override public void surfaceDestroyed(SurfaceHolder holder) {
        width = 0;
        height = 0;
        hideCard();
    }

    private Object cacheKey() {
        if (!block.isEmpty()) return frameKey;
        // A recycled holder can receive a new card instance. The two panels have different heights.
        String slot = getParent() instanceof ComfortCard ? CardLayout.COMFORT : CardLayout.CLIMATE;
        return slot + "/" + theme;
    }

    private void restoreFrame() {
        if (incompatible || artwork.getDrawable() != null) return;
        Bitmap last = WidgetCaches.images.remove(cacheKey());
        if (last == null) return;
        // A snapshot is visual only. ARTWORK enables taps after the host resumes.
        artwork.setImageBitmap(last);
        status.setVisibility(GONE);
    }

    private void hideCard() {
        if (preview || paused) return;
        if (artwork.getDrawable() instanceof android.graphics.drawable.BitmapDrawable) {
            Bitmap last = ((android.graphics.drawable.BitmapDrawable) artwork.getDrawable()).getBitmap();
            WidgetCaches.images.put(cacheKey(), last);
            artwork.setImageDrawable(null);
        }
        if (remote == null) {
            stop();
            return;
        }
        // Frames and taps travel over Binder, independently of the local SurfaceView.
        paused = true;
        stopCabin();
        frameReady = false;
        cancelTouch();
        main.removeCallbacks(frameTimeout);
        command(NativeSurfaceHost.PAUSE);
        hidden.addLast(this);
        if (hidden.size() > 8) hidden.getFirst().stop();
        main.postDelayed(expire, WidgetGrid.RETAIN_MS);
    }

    static void releaseHidden() {
        while (!hidden.isEmpty()) hidden.getFirst().stop();
    }

    private boolean canConnect() {
        return alive && visible && !preview && isShown() && surface.getHolder().getSurface().isValid()
                && NativeSurfaceHost.dimensions(width, height);
    }

    private void startWhenMeasured() {
        if (!canConnect() || incompatible) return;
        restoreFrame();
        if (artwork.getDrawable() == null) status.setVisibility(VISIBLE);
        if (paused) {
            hidden.remove(this);
            main.removeCallbacks(expire);
            paused = false;
            command(NativeSurfaceHost.RESIZE);
            if (block.isEmpty()) subscribeCabin();
            command(NativeSurfaceHost.RESUME);
            main.postDelayed(frameTimeout, 5000);
            return;
        }
        if (started) return;
        started = true;
        NativeSurfaceHost.log("slot " + target + " " + width + "x" + height);
        int ticket = ++generation;
        verifier.execute(() -> {
            try {
                String expected = target.equals(NativeControls.VEHICLE)
                        ? NativeControls.VEHICLE_SHA : NativeControls.CLIMATE_SHA;
                ApplicationInfo app = getContext().getPackageManager().getApplicationInfo(target, 0);
                boolean trusted = expected.equals(StockCardHook.sha256(app.sourceDir));
                main.post(() -> {
                    if (ticket != generation) return;
                    if (!trusted) {
                        incompatible = true;
                        stop();
                        fail("Версия штатного приложения не поддерживается");
                    } else if (canConnect()) start(app.uid);
                    else stop();
                });
            } catch (Exception failure) {
                main.post(() -> {
                    if (ticket == generation) reconnect("Не удалось проверить штатное приложение");
                });
            }
        });
    }

    private void start(int uid) {
        try {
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
                            command(NativeSurfaceHost.THEME);
                            main.removeCallbacks(frameTimeout);
                            main.postDelayed(frameTimeout, 5000);
                            if (block.isEmpty()) subscribeCabin();
                            NativeSurfaceHost.log("slot attached " + target);

                        });
                        return true;
                    }
                    if (code == NativeSurfaceHost.ARTWORK) {
                        Bitmap frame = data.readTypedObject(Bitmap.CREATOR);
                        main.post(() -> {
                            if (callback == this && remote != null && !paused && frame != null) {
                                main.removeCallbacks(frameTimeout);
                                frameReady = true;
                                artwork.setImageBitmap(frame);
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
            if (NativeControls.VEHICLE.equals(target)) {
                new Thread(() -> acquireVehicleProvider(receiver), "WidgetVehicle").start();
                return;
            }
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
            attempts = 0; request();
        } catch (Exception failure) {
            NativeSurfaceHost.log("client: " + failure);
            reconnect("Штатный компонент пока недоступен");
        }
    }

    private ContentProviderClient provider;
    private final Runnable retry = this::request;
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
    private void request() {
        main.removeCallbacks(retry);
        if (!canConnect() || remote != null) return;
        if (callback == null) {
            startWhenMeasured();
            return;
        }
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
        extras.putString("block", block);
        extras.putBoolean("night", theme == ClimateTheme.NIGHT);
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
        artwork.setImageDrawable(null);
        surface.setAlpha(0f);
        status.setText(text);
        status.setVisibility(VISIBLE);
    }
    private void subscribeCabin() {
        IBinder session = remote;
        if (session == null || !visible || !alive || preview || unsubscribeCabin != null) return;
        unsubscribeCabin = VehicleFeed.subscribe(getContext(), VehicleReadings.Signal.CABIN, value -> {
            if (remote != session || paused || !alive || !visible) return;
            cabin = value;
            command(NativeSurfaceHost.CABIN);
        });
    }

    private void command(int code) {
        if (remote == null) return;
        Parcel p = Parcel.obtain();
        try {
            p.writeInterfaceToken(NativeSurfaceHost.TOKEN);
            if (code == NativeSurfaceHost.RESIZE) { p.writeInt(width); p.writeInt(height); }
            if (code == NativeSurfaceHost.CABIN) p.writeDouble(cabin);
            if (code == NativeSurfaceHost.THEME) p.writeBoolean(theme == ClimateTheme.NIGHT);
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

    private void stopCabin() {
        if (unsubscribeCabin != null) {
            unsubscribeCabin.run();
            unsubscribeCabin = null;
        }
    }

    private void releaseSession() {
        cancelTouch();
        frameReady = false;
        stopCabin();
        if (remote != null && remoteDeath != null) {
            try { remote.unlinkToDeath(remoteDeath, 0); } catch (java.util.NoSuchElementException ignored) { }
        }
        closeSession(remote);
        remote = null;
        remoteDeath = null;
    }

    private void stop() {
        hidden.remove(this);
        main.removeCallbacks(expire);
        main.removeCallbacks(frameTimeout);
        paused = frameReady = false;
        generation++;
        main.removeCallbacks(retry);
        main.removeCallbacks(restart);
        callback = null;
        releaseSession();
        surface.setAlpha(0f);
        if (!incompatible && artwork.getDrawable() == null) {
            status.setText("Подключение…");
            status.setVisibility(VISIBLE);
        }
        started = false;
        attempts = 0;
        if (bound && service != null) try { getContext().unbindService(service); } catch (RuntimeException ignored) { }
        bound = false;
        if (provider != null) { provider.close(); provider = null; }
        service = null;
    }
    private int dp(int n) { return Math.round(n * getResources().getDisplayMetrics().density); }
}
