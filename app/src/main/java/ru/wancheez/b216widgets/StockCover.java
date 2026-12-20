package ru.wancheez.b216widgets;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.drawable.BitmapDrawable;
import android.os.Handler;
import android.os.Looper;
import java.lang.ref.WeakReference;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import android.widget.ImageView;
import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedBridge;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.util.List;
import java.util.WeakHashMap;

/** Keep the last rendered cover above Glide's placeholder until the replacement is ready. */
final class StockCover {
    private final Handler main = new Handler(Looper.getMainLooper());
    private final ThreadPoolExecutor frames = new ThreadPoolExecutor(0, 1, 10, TimeUnit.SECONDS,
            new ArrayBlockingQueue<>(1), new ThreadPoolExecutor.DiscardOldestPolicy());
    private final WeakHashMap<ImageView, CoverTransition> states = new WeakHashMap<>();
    private final WeakHashMap<ImageView, BitmapDrawable> overlays = new WeakHashMap<>();

    static void install(ClassLoader loader, String base) {
        try {
            new StockCover().bind(loader, base);
        } catch (ReflectiveOperationException | LinkageError | RuntimeException e) {
            StockPlayback.log("cover hook unavailable " + e);
        }
    }

    private void bind(ClassLoader loader, String base) throws ReflectiveOperationException {
        Class<?> panel = loader.loadClass(base + "widget.media.BaseMediaPanel");
        Class<?> collector = loader.loadClass(panel.getName() + "$listenAlbumPath$1$3");
        Field owner = collector.getDeclaredField("this$0");
        Field binding = panel.getDeclaredField("binding");
        owner.setAccessible(true);
        binding.setAccessible(true);
        Method cover = panel.getMethod("getMediaCover", binding.getType());
        Class<?> pair = loader.loadClass("kotlin.Pair");
        Method pkg = pair.getMethod("component2");
        Method name = loader.loadClass(base + "enums.PKG").getMethod("getPackageName");
        Method emit = collector.getDeclaredMethod("emit", pair, loader.loadClass("kotlin.coroutines.Continuation"));
        Class<?> listener = loader.loadClass(base + "util.WtRequestListener");
        Method load = loader.loadClass(base + "util.GlideUtilKt").getDeclaredMethod("load",
                ImageView.class, Object.class, List.class, listener);
        XposedBridge.hookMethod(load, new XC_MethodHook() {
            @Override protected void beforeHookedMethod(MethodHookParam p) {
                if (Looper.myLooper() != Looper.getMainLooper()) return;
                ImageView view = (ImageView) p.args[0];
                CoverTransition state = states.get(view);
                if (state == null) return;
                int request = state.revision();
                Object original = p.args[3];
                p.args[3] = Proxy.newProxyInstance(loader, new Class<?>[]{listener}, (proxy, method, args) -> {
                    if (method.getDeclaringClass() == Object.class) {
                        if ("equals".equals(method.getName())) return proxy == args[0];
                        if ("hashCode".equals(method.getName())) return System.identityHashCode(proxy);
                        return "QWidgetsCover";
                    }
                    if ("onSuccess".equals(method.getName())) {
                        // Glide delivers the drawable immediately after its listener returns.
                        main.post(() -> finish(view, state, request, true));
                    }
                    return original == null ? null : method.invoke(original, args);
                });
            }
        });
        XposedBridge.hookMethod(emit, new XC_MethodHook() {
            @Override protected void beforeHookedMethod(MethodHookParam p) throws Throwable {
                if (Looper.myLooper() != Looper.getMainLooper()) return;
                Object target = owner.get(p.thisObject);
                ImageView view = (ImageView) cover.invoke(target, binding.get(target));
                String id = (String) name.invoke(pkg.invoke(p.args[0]));
                begin(view, id);
            }
        });
    }

    private void begin(ImageView view, String id) {
        if (id == null || !MediaPackages.PLAYERS.contains(id)) {
            CoverTransition old = states.remove(view);
            if (old != null) WidgetCaches.images.remove(old);
            clear(view);
            return;
        }
        CoverTransition state = states.computeIfAbsent(view, unused -> new CoverTransition());
        if (!state.begin(id)) {
            WidgetCaches.images.remove(state);
            clear(view);
        } else if (!overlays.containsKey(view)) showPrevious(view, state);
        if (overlays.containsKey(view)) {
            int request = state.revision();
            main.postDelayed(() -> finish(view, state, request, false), CoverTransition.TIMEOUT_MS);
        }
    }

    private void showPrevious(ImageView view, CoverTransition state) {
        Bitmap copy = WidgetCaches.images.get(state);
        if (copy == null || copy.isRecycled() || copy.getConfig() == Bitmap.Config.HARDWARE
                || !view.isShown()) return;
        BitmapDrawable frame = new BitmapDrawable(view.getResources(), copy);
        frame.setBounds(0, 0, view.getWidth(), view.getHeight());
        overlays.put(view, frame);
        view.getOverlay().add(frame);
    }

    private void finish(ImageView view, CoverTransition state, int request, boolean success) {
        if (states.get(view) != state || !state.finish(request, success)) return;
        clear(view);
        if (!success) {
            WidgetCaches.images.remove(state);
            return;
        }
        // Keep the last complete frame for rapid skips within this source
        // until its replacement is ready. begin() drops it on source change.
        // Record after Glide delivers the cover. The next track never waits for a snapshot.
        int w = view.getWidth(), h = view.getHeight();
        if (w <= 0 || h <= 0 || !view.isShown() || view.getDrawable() == null) return;
        float scale = Math.min(1f, 256f / Math.max(w, h));
        android.graphics.Picture picture = new android.graphics.Picture();
        try {
            Canvas canvas = picture.beginRecording(Math.max(1, Math.round(w * scale)),
                    Math.max(1, Math.round(h * scale)));
            canvas.scale(scale, scale);
            view.draw(canvas);
            picture.endRecording();
        } catch (RuntimeException unsupported) {
            return;
        }
        int revision = state.revision();
        WeakReference<ImageView> target = new WeakReference<>(view);
        frames.execute(() -> {
            try {
                // The one-argument overload produces HARDWARE even for a software
                // source. A launcher snapshot draws the overlay on a software Canvas.
                Bitmap copy = Bitmap.createBitmap(picture, picture.getWidth(), picture.getHeight(),
                        Bitmap.Config.ARGB_8888);
                main.post(() -> {
                    ImageView current = target.get();
                    if (current != null && states.get(current) == state && state.revision() == revision)
                        WidgetCaches.images.put(state, copy);
                });
            } catch (RuntimeException unsupported) {
                // A missing cached frame leaves the OEM loader in charge.
            }
        });
    }

    private void clear(ImageView view) {
        BitmapDrawable previous = overlays.remove(view);
        if (previous != null) view.getOverlay().remove(previous);
    }
}
