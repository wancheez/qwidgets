package ru.wancheez.b216widgets;

import android.content.BroadcastReceiver;
import android.content.ComponentCallbacks2;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.res.Configuration;
import android.graphics.Bitmap;
import android.util.LruCache;

/** Process-local caches. Never keep a detached view as the key of a bitmap. */
final class WidgetCaches implements ComponentCallbacks2 {
    // Local assets and app icons must not wait behind network timeouts.
    static final java.util.concurrent.Executor local = java.util.concurrent.Executors.newSingleThreadExecutor();
    private static final java.util.concurrent.atomic.AtomicBoolean installed = new java.util.concurrent.atomic.AtomicBoolean();
    private static volatile boolean launcher;
    static final LruCache<Object, Bitmap> images = new LruCache<Object, Bitmap>(8 * 1024 * 1024) {
        @Override protected int sizeOf(Object key, Bitmap value) {
            return value.getAllocationByteCount();
        }
    };

    static void install(Context context) {
        if (!installed.compareAndSet(false, true)) return;
        Context app = context.getApplicationContext();
        local.execute(() -> {
            try {
                register(app);
            } catch (RuntimeException unavailable) {
                installed.set(false);
                android.util.Log.w("QWidgets", "cache registration failed", unavailable);
            }
        });
    }

    private static void register(Context app) {
        launcher = "com.tinnove.launcher".equals(app.getPackageName());
        IntentFilter filter = new IntentFilter(Intent.ACTION_PACKAGE_ADDED);
        filter.addAction(Intent.ACTION_PACKAGE_REMOVED);
        filter.addAction(Intent.ACTION_PACKAGE_CHANGED);
        filter.addAction(Intent.ACTION_PACKAGE_REPLACED);
        filter.addDataScheme("package");
        app.registerReceiver(new BroadcastReceiver() {
            @Override public void onReceive(Context context, Intent intent) {
                AppShortcuts.invalidate();
            }
        }, filter, Context.RECEIVER_NOT_EXPORTED);
        app.registerComponentCallbacks(new WidgetCaches());
    }

    @Override public void onConfigurationChanged(Configuration config) {
        AppShortcuts.invalidate();
        if (launcher) CardFrame.skinChanged();
    }

    @Override public void onTrimMemory(int level) {
        if (level >= TRIM_MEMORY_RUNNING_LOW) onLowMemory();
    }

    @Override public void onLowMemory() {
        if (launcher) NativeSurfaceCard.releaseHidden();
        images.evictAll();
        AppShortcuts.invalidate();
        CardSkin.clearCache();
    }
}
