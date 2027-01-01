package ru.wancheez.b216widgets;

import android.content.Context;
import android.graphics.Rect;
import android.graphics.drawable.Drawable;
import android.media.session.MediaController;
import android.view.MotionEvent;
import android.view.ViewConfiguration;
import android.view.ViewGroup;
import android.os.Handler;
import android.os.Looper;
import android.view.View;
import android.widget.ImageView;
import android.widget.TextView;
import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedBridge;
import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.WeakHashMap;

final class StockPlayerHook {
    private static final String BASE = "com.tinnove.mediacenter.cards.";
    private final ClassLoader loader;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final Map<String, Object> entries = new LinkedHashMap<>();
    private final Map<View, Boolean> forced = new WeakHashMap<>();
    private final Class<?> continuation;
    private final Method context, flow, value, source, sourcePkg, packageId;
    private final Field instance;
    private static volatile StockPlayback playback;
    private StockSessionSync sessions;

    static synchronized StockPlayback widgetPlayer(Context context) {
        if (playback == null) playback = new StockPlayback(context);
        return playback;
    }

    static void install(ClassLoader loader, String bluetoothClass) {
        try {
            StockPlayerHook hook = new StockPlayerHook(loader);
            hook.observe();
            hook.controls();
            hook.sources();
            hook.skipButtons();
            hook.sourceIcon();
            hook.sessionUpdates();
            hook.startup(bluetoothClass);
            StockCover.install(loader, BASE);
            StockPlayback.log("hooks ready");
        } catch (Exception | LinkageError failure) {
            StockPlayback.log("setup failed " + failure);
        }
    }

    private StockPlayerHook(ClassLoader loader) throws ReflectiveOperationException {
        this.loader = loader;
        continuation = loader.loadClass("kotlin.coroutines.Continuation");
        context = type("util.GlobalContext").getMethod("get");
        Class<?> vm = type("ui.CardViewModel");
        instance = vm.getField("INSTANCE");
        flow = vm.getMethod("getCardUiState");
        value = loader.loadClass("kotlinx.coroutines.flow.StateFlow").getMethod("getValue");
        sourcePkg = type("model.SourceModel").getMethod("getPkg");
        packageId = type("enums.PKG").getMethod("getPackageName");
        source = type("ui.CardUiState").getMethod("getSourceModel");
    }

    private Class<?> type(String name) throws ClassNotFoundException {
        return loader.loadClass(BASE + name);
    }

    private StockPlayback player() throws ReflectiveOperationException {
        return playback != null ? playback : widgetPlayer((Context) context.invoke(null));
    }

    private List<String> available() throws ReflectiveOperationException {
        return player().available();
    }

    private interface Callback {
        void run(XC_MethodHook.MethodHookParam param) throws Exception;
    }

    private static void hook(Method method, boolean before, Callback callback) {
        XposedBridge.hookMethod(method, new XC_MethodHook() {
            private void safely(MethodHookParam param) {
                try {
                    callback.run(param);
                } catch (Exception | LinkageError failure) {
                    StockPlayback.log(method.getName() + " failed " + failure.getClass().getSimpleName());
                }
            }
            @Override protected void beforeHookedMethod(MethodHookParam p) {
                if (before) safely(p);
            }
            @Override protected void afterHookedMethod(MethodHookParam p) {
                if (!before && !p.hasThrowable()) safely(p);
            }
        });
    }

    private void startup(String bluetoothClass) throws ReflectiveOperationException {
        Method getPkg = type("model.SourceModel").getMethod("getPkg");
        Method name = type("enums.PKG").getMethod("getPackageName");
        Class<?> empty = type("enums.PKG$DEFAULT");
        Class<?> other = type("enums.PKG$DEFAULT_OTHER");
        hook(android.app.Instrumentation.class.getMethod("callApplicationOnCreate",
                android.app.Application.class), false, p -> {
            Context app = (Context) p.args[0];
            if (!"com.tinnove.launcher".equals(app.getPackageName())) return;
            widgetPlayer(app).installStartup(() -> sourceRegistry(bluetoothClass), () -> {
                Object pkg = getPkg.invoke(currentSource());
                if (empty.isInstance(pkg) || other.isInstance(pkg)) return true;
                String id = (String) name.invoke(pkg);
                return id != null && MediaPackages.PLAYERS.contains(id);
            });
        });
    }

    private StockSources sourceRegistry(String bluetoothClass) {
        try {
            StockSources registry = new StockSources(loader, BASE, bluetoothClass, entries, sessions);
            hook(registry.activation(), false, p -> {
                if (registry.isBluetooth(p.args[0]) && playback != null) playback.bluetoothConnected();
            });
            return registry;
        } catch (ReflectiveOperationException | LinkageError | RuntimeException e) {
            StockPlayback.log("source memory unavailable " + e);
            return null;
        }
    }

    private void sessionUpdates() {
        try {
            StockSessionSync sync = new StockSessionSync(loader, BASE);
            Class<?> callback = sync.callback;
            Method registered = callback.getDeclaredMethod("doAfterRegister");
            Method disposed = callback.getDeclaredMethod("dispose");
            Method playing = callback.getDeclaredMethod("startUpdateProgress");
            hook(disposed, true, p -> sync.disposed(p.thisObject));
            hook(registered, false, p -> sync.registered(p.thisObject));
            // B216 calls this once on entry to PLAYING, not on each progress tick.
            // generateMediaModel only reports the initial state of a cold session.
            hook(playing, false, p -> {
                StockPlayback current = playback;
                if (current != null) current.playingSource(sync.packageId(p.thisObject));
            });
            sessions = sync;
        } catch (ReflectiveOperationException | RuntimeException | LinkageError failure) {
            StockPlayback.log("session refresh unavailable " + failure);
        }
    }

    private void observe() throws ReflectiveOperationException {
        Class<?> controller = loader.loadClass("android.support.v4.media.session.MediaControllerCompat");
        Class<?> model = type("model.MediaModel");
        Method packageName = controller.getMethod("getPackageName");
        Method state = model.getMethod("getState");
        Method generate = type("repos.MediaSessionScopeWrapper").getDeclaredMethod("generateMediaModel",
                controller, loader.loadClass("android.support.v4.media.MediaMetadataCompat"),
                loader.loadClass("android.support.v4.media.session.PlaybackStateCompat"),
                android.os.Bundle.class, String.class);
        hook(generate, false, p -> {
            Object media = p.getResult();
            if (media == null) return;
            int status = (int) state.invoke(media);
            StockPlayback current = playback;
            if (current != null) current.observe(p.args[0], packageName, status);
        });
    }

    private Object currentSource() throws ReflectiveOperationException {
        return source.invoke(value.invoke(flow.invoke(instance.get(null))));
    }

    private MediaController skipTarget(Method extra, Class<?> compat, Method unwrap)
            throws ReflectiveOperationException {
        Object sourceModel = currentSource();
        if (sourceModel == null) return null;
        Object controller = extra.invoke(sourceModel);
        if (!compat.isInstance(controller)) return null;
        Object raw = unwrap.invoke(controller);
        if (!(raw instanceof MediaController)) return null;
        MediaController session = (MediaController) raw;
        String id = (String) packageId.invoke(sourcePkg.invoke(sourceModel));
        return id != null && MediaPackages.PLAYERS.contains(id) ? session : null;
    }

    private void controls() throws ReflectiveOperationException {
        Class<?> panel = type("widget.media.BaseMediaPanel");
        Method toggle = panel.getMethod("getMediaToggleButton");
        Class<?> collector = type("widget.media.BaseMediaPanel$listenMediaEnabled$1$3");
        Field owner = collector.getDeclaredField("this$0");
        owner.setAccessible(true);
        Method hasData = type("model.SourceModel").getMethod("getHasData");
        Method getPkg = type("model.SourceModel").getMethod("getPkg");
        Method name = type("enums.PKG").getMethod("getPackageName");
        Class<?> empty = type("enums.PKG$DEFAULT");

        hook(collector.getDeclaredMethod("emit", boolean.class, continuation), false, p -> {
            View button = (View) toggle.invoke(owner.get(p.thisObject));
            boolean fallback = !(boolean) p.args[0] && !available().isEmpty();
            if (fallback) {
                button.setEnabled(true);
                button.setClickable(true);
            }
            forced.put(button, fallback);
        });
        hook(panel.getMethod("onClick", View.class), true, p -> {
            View button = (View) p.args[0];
            if (button != toggle.invoke(p.thisObject)) return;
            if (Boolean.TRUE.equals(button.getTag())) {
                player().cancel();
                return; // OEM pause
            }
            Object current = currentSource();
            Object pkg = getPkg.invoke(current);
            String id = (String) name.invoke(pkg);
            boolean ours = id != null && MediaPackages.PLAYERS.contains(id);
            if (ours || empty.isInstance(pkg) || Boolean.TRUE.equals(forced.get(button))
                    || !(boolean) hasData.invoke(current)) {
                Object ownerPanel = p.thisObject;
                java.lang.reflect.Member click = p.method;
                Runnable fallback = () -> {
                    try {
                        if (button.isAttachedToWindow() && current == currentSource()
                                && !Boolean.TRUE.equals(button.getTag()))
                            XposedBridge.invokeOriginalMethod(click, ownerPanel, new Object[]{button});
                    } catch (Throwable failure) {
                        StockPlayback.log("native play unavailable " + failure);
                    }
                };
                if (player().start(ours && (boolean) hasData.invoke(current) ? id : null, fallback)) {
                    p.setResult(null);
                    return;
                }
            }
            player().cancel();
        });
    }

    // The card itself opens the player. Consume taps in either visible skip button
    // before either the panel's key listener or the parent card can handle them.
    private void skipButtons() throws ReflectiveOperationException {
        Class<?> panel = type("widget.media.BaseMediaPanel");
        Method next = panel.getMethod("getMediaNextButton");
        Method previous = panel.getMethod("getMediaPreButton");
        Class<?> layout = type("view.LifecycleConstraintLayout");
        Class<?> compat = loader.loadClass("android.support.v4.media.session.MediaControllerCompat");
        Method unwrap = compat.getMethod("getMediaController");
        Method extra = type("model.SourceModel").getMethod("getExtra");
        Map<View, SkipPress> presses = new WeakHashMap<>();

        hook(layout.getDeclaredMethod("dispatchTouchEvent", MotionEvent.class), true, p -> {
            if (!panel.isInstance(p.thisObject)) return;
            ViewGroup group = (ViewGroup) p.thisObject;
            MotionEvent event = (MotionEvent) p.args[0];
            int action = event.getActionMasked();
            if (action == MotionEvent.ACTION_DOWN) {
                presses.remove(group);
                SkipPress.Direction direction;
                if (inside(group, (View) next.invoke(group), event)) direction = SkipPress.Direction.NEXT;
                else if (inside(group, (View) previous.invoke(group), event)) direction = SkipPress.Direction.PREVIOUS;
                else return;
                MediaController target = skipTarget(extra, compat, unwrap);
                if (target == null) return;
                presses.put(group, new SkipPress(direction, target.getSessionToken(), event.getX(), event.getY(),
                        ViewConfiguration.get(group.getContext()).getScaledTouchSlop()));
                p.setResult(true);
                return;
            }
            SkipPress press = presses.get(group);
            if (press == null) return;
            p.setResult(true);
            if (action == MotionEvent.ACTION_CANCEL || action == MotionEvent.ACTION_UP) presses.remove(group);
            press.move(event.getX(), event.getY(), event.getPointerCount());
            if (action != MotionEvent.ACTION_UP || press.cancelled()) return;
            Method original = press.direction == SkipPress.Direction.NEXT ? next : previous;
            View button = (View) original.invoke(group);
            if (!inside(group, button, event)) return;
            MediaController current = skipTarget(extra, compat, unwrap);
            if (current != null && press.matches(current.getSessionToken()))
                player().skip(current, press.direction);
        });

        // Accessibility and programmatic clicks do not pass through dispatchTouchEvent.
        hook(panel.getMethod("onClick", View.class), true, p -> {
            SkipPress.Direction direction;
            if (p.args[0] == next.invoke(p.thisObject)) direction = SkipPress.Direction.NEXT;
            else if (p.args[0] == previous.invoke(p.thisObject)) direction = SkipPress.Direction.PREVIOUS;
            else return;
            MediaController target = skipTarget(extra, compat, unwrap);
            if (target == null) return;
            p.setResult(null);
            player().skip(target, direction);
        });
    }

    private static boolean inside(ViewGroup panel, View button, MotionEvent event) {
        if (button == null || !button.isShown() || button.getAlpha() == 0) return false;
        Rect bounds = new Rect();
        if (!button.getLocalVisibleRect(bounds)) return false;
        panel.offsetDescendantRectToMyCoords(button, bounds);
        return bounds.contains((int) event.getX(), (int) event.getY());
    }

    // Only the list returned to the adapter is extended. Never change PKG.OTHER.canActive,
    // the launcher's useCaseList, or the OEM action for any existing source.
    private String entry(Object pkg) {
        for (Map.Entry<String, Object> e : entries.entrySet()) if (e.getValue() == pkg) return e.getKey();
        return null;
    }

    private final Map<ImageView, String> pendingIcons = new WeakHashMap<>();

    private void applyAppIcon(ImageView image, String id) {
        if (id == null || !MediaPackages.PLAYERS.contains(id)) {
            pendingIcons.remove(image);
            return;
        }
        Drawable cached = AppShortcuts.cachedIcon(image.getContext(), id);
        if (cached != null) {
            pendingIcons.remove(image);
            image.setImageDrawable(cached);
            return;
        }
        if (id.equals(pendingIcons.put(image, id))) return;
        Context app = image.getContext().getApplicationContext();
        AppShortcuts.loader.execute(() -> {
            try {
                Drawable icon = AppShortcuts.icon(app, id, null);
                main.post(() -> {
                    if (pendingIcons.remove(image, id)) image.setImageDrawable(icon);
                });
            } catch (android.content.pm.PackageManager.NameNotFoundException | RuntimeException missing) {
                main.post(() -> pendingIcons.remove(image, id));
            }
        });
    }

    private void sourceIcon() throws ReflectiveOperationException {
        Class<?> panel = type("widget.media.BaseMediaPanel");
        Class<?> collector = type("widget.media.BaseMediaPanel$listenSourceIcon$1$2");
        Class<?> pair = loader.loadClass("kotlin.Pair");
        Method first = pair.getMethod("component1");
        Method name = type("enums.PKG").getMethod("getPackageName");
        Field owner = collector.getDeclaredField("this$0");
        Field binding = panel.getDeclaredField("binding");
        owner.setAccessible(true);
        binding.setAccessible(true);
        Method icon = panel.getMethod("getMediaSourceIcon", binding.getType());

        // The launcher resets the icon on both source and enabled-state changes.
        hook(collector.getDeclaredMethod("emit", pair, continuation), false, p -> {
            String id = (String) name.invoke(first.invoke(p.args[0]));
            Object target = owner.get(p.thisObject);
            applyAppIcon((ImageView) icon.invoke(target, binding.get(target)), id);
        });
    }

    private void sources() throws ReflectiveOperationException {
        Class<?> pkg = type("enums.PKG");
        Class<?> state = type("ui.SourceUiState");
        Class<?> card = type("ui.CardUiState");
        Class<?> action = type("ui.UiAction$ActiveSourceAction");
        Constructor<?> other = type("enums.PKG$OTHER").getConstructor(String.class);
        Constructor<?> item = state.getConstructor(pkg, boolean.class, boolean.class, boolean.class);
        Method itemPkg = state.getMethod("getPkg");
        Method actionPkg = action.getMethod("getPkg");
        Method enabled = action.getMethod("getEnable");
        Method name = pkg.getMethod("getPackageName");
        Field unit = loader.loadClass("kotlin.Unit").getField("INSTANCE");
        Class<?> binder = type("widget.source.BaseSourcePanel$createSourceAdapter$2");
        Field owner = binder.getDeclaredField("this$0");
        owner.setAccessible(true);
        Class<?> binding = loader.loadClass("androidx.viewbinding.ViewBinding");
        Class<?> panel = type("widget.source.BaseSourcePanel");
        Method label = panel.getMethod("getItemSourceName", binding);
        Method icon = panel.getMethod("getItemSourceIcon", binding);
        for (String id : MediaPackages.PLAYERS) entries.put(id, other.newInstance(id));

        hook(binder.getDeclaredMethod("invoke", binding, state), false, p -> {
            String id = entry(itemPkg.invoke(p.args[1]));
            Object target = owner.get(p.thisObject);
            applyAppIcon((ImageView) icon.invoke(target, p.args[0]), id);
            if (id != null) {
                TextView text = (TextView) label.invoke(target, p.args[0]);
                text.setText(MediaPackages.label(id));
            }
        });
        hook(type("ui.AbsViewModel").getDeclaredMethod("doAction", type("ui.UiAction"), continuation),
                true, p -> {
            if (!action.isInstance(p.args[0])) return;
            Object selected = actionPkg.invoke(p.args[0]);
            String id = entry(selected);
            if (id == null) {
                player().cancel();
                if ((boolean) enabled.invoke(p.args[0])) player().rememberNative(selected);
                return;
            }
            p.setResult(unit.get(null));
            player().select(id);
        });
        hook(card.getMethod("getSourceStateList"), false, p -> {
            List<String> installed = available();
            if (installed.isEmpty()) return;
            Object current = sourcePkg.invoke(source.invoke(p.thisObject));
            String selected = (String) name.invoke(current);
            List<Object> rows = new ArrayList<>();
            for (String id : installed) {
                rows.add(item.newInstance(entries.get(id), id.equals(selected), true, true));
            }
            rows.addAll((List<?>) p.getResult());
            p.setResult(rows);
        });
    }
}
