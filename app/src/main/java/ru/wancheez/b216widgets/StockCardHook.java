package ru.wancheez.b216widgets;

import android.content.Context;
import android.content.SharedPreferences;
import android.content.pm.ApplicationInfo;
import android.os.Bundle;
import de.robv.android.xposed.IXposedHookLoadPackage;
import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedBridge;
import de.robv.android.xposed.XposedHelpers;
import de.robv.android.xposed.callbacks.XC_LoadPackage;
import java.io.FileInputStream;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import org.json.JSONArray;
import org.json.JSONObject;

/** Native B216 cards, persisted separately from stock card lists. */
public final class StockCardHook implements IXposedHookLoadPackage {
    private static final String LAUNCHER = "com.tinnove.launcher";
    static final Map<String, String> LAUNCHER_BLUETOOTH = Map.of(
            // SWC.1371, 2.2.0.267_beta
            "6c9222306af43c32741677020c83b05d6b3f58cb775e8258cce61c7955109f50", "PKG$MEDIA_BT",
            // SWC.1460, 2.2.0.282_beta
            "98fe6f631c1bf1b874d0b056f363d1ccfc85ed1db4d355d7ab20c929fff51923", "PKG$WT_MEDIA_BT");
    private static final String CARDS = "key_shared_preferences_cards";
    private static final String DISPLAY = "key_shared_preferences_cards_display";
    private static final String PLACEMENT = "b216_widgets_layout_v1";
    private final ThreadLocal<Boolean> loading = new ThreadLocal<>();
    private volatile boolean ready;

    @Override public void handleLoadPackage(XC_LoadPackage.LoadPackageParam load) {
        if (NativeControls.accepts(load)) { NativeSurfaceHost.install(load); return; }
        if (!LAUNCHER.equals(load.packageName)) return;
        try {
            if (!LAUNCHER.equals(load.getClass().getField("processName").get(load))) return;
            ApplicationInfo app = (ApplicationInfo) load.getClass().getField("appInfo").get(load);
            if (app == null || app.sourceDir == null) {
                XposedBridge.log("B216StockCard: launcher APK path unavailable");
                return;
            }
            String hash = sha256(app.sourceDir);
            String bluetoothClass = LAUNCHER_BLUETOOTH.get(hash);
            if (bluetoothClass == null) {
                XposedBridge.log("B216StockCard: skipped unsupported launcher APK SHA-256=" + hash);
                return;
            }
            StockMediaHook.install(load.classLoader);
            StockPlayerHook.install(load.classLoader, bluetoothClass);
            StockWeatherHook.install(load.classLoader);
            NavigationHook.install(load.classLoader);
            install(load.classLoader);
            installWeatherDragGuard(load.classLoader);
            ready = true;
            XposedBridge.log("B216StockCard: hooks ready");
        } catch (Exception | LinkageError failure) {
            XposedBridge.log("B216StockCard: setup failed: " + failure);
        }
    }

    private void installWeatherDragGuard(ClassLoader loader) {
        try {
            XposedHelpers.findAndHookMethod("com.tinnove.servicearea.vertical.DynamicView", loader,
                    "longPress", "androidx.recyclerview.widget.RecyclerView$ViewHolder",
                    new XC_MethodHook() {
                        @Override protected void beforeHookedMethod(MethodHookParam param) {
                            if (param.args[0] == null) return;
                            android.view.View item = (android.view.View)
                                    XposedHelpers.getObjectField(param.args[0], "itemView");
                            if (item != null && (item.findViewWithTag(NativeSurfaceCard.class) != null
                                    || item.findViewWithTag(WeatherCard.class) != null)) {
                                param.setResult(null);
                            }
                        }
                    });
        } catch (RuntimeException | LinkageError failure) {
            XposedBridge.log("B216StockCard: weather drag guard unavailable: " + failure);
        }
    }

    private void install(ClassLoader loader) throws Exception {
        Class<?> manager = loader.loadClass("com.tinnove.servicearea.DynamicManager");
        Class<?> previewCache = loader.loadClass(
                "com.tinnove.servicearea.vertical.adapter.EditCardPreviewCache");
        Class<?> prefs = loader.loadClass("com.tinnove.comlib.utils.SharedPreferencesUtil");
        Class<?> entity = loader.loadClass("com.tinnove.servicecard.CardEntity");
        Class<?> liveCard = loader.loadClass("com.tinnove.servicecard.IServiceCard");
        Class<?> previewCard = loader.loadClass("com.tinnove.servicecard.IServicePreviewCard");
        Method getContext = loader.loadClass("com.tinnove.comlib.BaseApp").getMethod("getApp");
        Method parseCards = loader.loadClass("com.tinnove.comlib.utils.GsonUtils")
                .getMethod("strToList", String.class, Class.class);
        Method getId = entity.getMethod("getClassName");
        Method setDisplayed = entity.getMethod("setDisplayed", boolean.class);
        Field catalog = manager.getDeclaredField("mAllCards");
        Field cache = manager.getDeclaredField("mServiceCardMap");
        Field displayed = manager.getDeclaredField("mDisplayCards");
        Field sharedPreferences = prefs.getDeclaredField("sSharedPrefrences");
        catalog.setAccessible(true);
        cache.setAccessible(true);
        displayed.setAccessible(true);
        sharedPreferences.setAccessible(true);
        Method serializeCards = loader.loadClass("com.tinnove.comlib.utils.GsonUtils")
                .getMethod("listToStr", List.class, Class.class);

        XposedHelpers.findAndHookMethod(prefs, "putDataApply", String.class, Object.class,
                new XC_MethodHook() {
                    @Override protected void beforeHookedMethod(MethodHookParam param) {
                        Object key = param.args[0];
                        if (!ready || (!CARDS.equals(key) && !DISPLAY.equals(key))) return;
                        try {
                            if (DISPLAY.equals(key) && !Boolean.TRUE.equals(loading.get())) {
                                Object value = param.args[1];
                                String json = value instanceof String ? (String) value
                                        : (String) serializeCards.invoke(null, value, entity);
                                SharedPreferences storage = (SharedPreferences) sharedPreferences.get(null);
                                CardLayout.Saved saved = CardLayout.save(json);
                                // Store the native list and our placement in one transaction.
                                if (!saved.nativeCards.equals(storage.getString(DISPLAY, ""))
                                        || !saved.state.equals(storage.getString(PLACEMENT, ""))) {
                                    storage.edit().putString(DISPLAY, saved.nativeCards)
                                            .putString(PLACEMENT, saved.state).apply();
                                }
                                param.setResult(true);
                                return;
                            }
                            param.args[1] = withoutModuleCards(param.args[1], getId);
                        } catch (Exception failure) {
                            // Keep the last saved layout if a test entry cannot be removed safely.
                            param.setResult(false);
                            XposedBridge.log("B216StockCard: blocked invalid layout write: " + failure);
                        }
                    }
                });

        XposedHelpers.findAndHookMethod(manager, "createCard", String.class, Bundle.class,
                new XC_MethodHook() {
                    @Override protected void beforeHookedMethod(MethodHookParam param) throws Exception {
                        if (!ready || !CardLayout.custom((String) param.args[0])) return;
                        Context context = (Context) getContext.invoke(null);
                        if (context == null) {
                            param.setResult(null);
                            return;
                        }
                        String id = (String) param.args[0];
                        Object card = cardView(liveCard, context, id);
                        @SuppressWarnings("unchecked")
                        Map<String, Object> views = (Map<String, Object>) cache.get(param.thisObject);
                        views.put(id, card);
                        param.setResult(card);
                    }
                });

        XposedHelpers.findAndHookMethod(previewCache, "getPreviewCard", Context.class, String.class,
                new XC_MethodHook() {
                    @Override protected void beforeHookedMethod(MethodHookParam param) {
                        String id = (String) param.args[1];
                        if (!ready || !CardLayout.custom(id)) return;
                        // B216 asks twice on first bind, then caches rootView(inflater, parent)
                        // separately. Keep the same proxy for theme callbacks and the view.
                        try {
                            @SuppressWarnings("unchecked")
                            Map<String, Object> previews = (Map<String, Object>)
                                    XposedHelpers.getObjectField(param.thisObject, "mPreviewCardEntities");
                            Context context = (Context) param.args[0];
                            param.setResult(previews.computeIfAbsent(id,
                                    key -> cardView(previewCard, context, key)));
                        } catch (RuntimeException | LinkageError failure) {
                            // A null preview selects the adapter's stock cardResName fallback.
                            param.setResult(null);
                            XposedBridge.log("B216StockCard: preview fallback " + id + ": " + failure);
                        }
                    }
                });

        // Some launcher paths refresh only built-in cards in the display adapter.
        try {
            XposedHelpers.findAndHookMethod(manager, "skinChangeCards", new XC_MethodHook() {
                @Override protected void afterHookedMethod(MethodHookParam param) {
                    CardFrame.skinChanged();
                }
            });
        } catch (RuntimeException | LinkageError unavailable) {
            XposedBridge.log("B216StockCard: skin refresh hook unavailable");
        }

        WidgetCatalog live = new WidgetCatalog(manager, entity, parseCards, getId, setDisplayed,
                catalog, displayed, cache);
        WidgetGrid.onChange = next -> {
            if (!live.initialized()) {
                WidgetGrid.publish(next);
                return;
            }
            live.queue(next);
            refresh(live, null, false);
        };
        XposedHelpers.findAndHookMethod(android.app.Instrumentation.class, "callApplicationOnCreate",
                android.app.Application.class, new XC_MethodHook() {
                    @Override protected void afterHookedMethod(MethodHookParam param) {
                        Context app = (Context) param.args[0];
                        if (LAUNCHER.equals(app.getPackageName())) WidgetGrid.start(app);
                    }
                });
        XposedHelpers.findAndHookMethod(manager, "updateCards", new XC_MethodHook() {
            @Override protected void beforeHookedMethod(MethodHookParam param) {
                refresh(live, param.thisObject, true);
            }
        });
        XposedHelpers.findAndHookMethod(manager, "cancelEdit", new XC_MethodHook() {
            @Override protected void afterHookedMethod(MethodHookParam param) {
                refresh(live, param.thisObject, false);
            }
        });

        XposedHelpers.findAndHookMethod(manager, "loadCardMap", new XC_MethodHook() {
            @Override protected void beforeHookedMethod(MethodHookParam param) {
                loading.set(true);
            }

            @Override protected void afterHookedMethod(MethodHookParam param) throws Exception {
                try {
                    if (!ready || param.hasThrowable()) return;
                    List<?> cards = (List<?>) catalog.get(param.thisObject);
                    if (cards == null) return;
                    Map<String, Object> custom = new java.util.LinkedHashMap<>();
                    WidgetGrid.start((Context) getContext.invoke(null));
                    SharedPreferences storage = (SharedPreferences) sharedPreferences.get(null);
                    Map<String, String> names = WidgetGrid.labels(storage.getString(PLACEMENT, ""));
                    List<?> entries = (List<?>) parseCards.invoke(null, cardJson(names), entity);
                    for (Object entry : entries) custom.put((String) getId.invoke(entry), entry);
                    List<Object> updated = new ArrayList<>(custom.values());
                    for (Object card : cards) {
                        String id = (String) getId.invoke(card);
                        if (!CardLayout.custom(id)) {
                            updated.add(card);
                        }
                    }
                    List<?> current = (List<?>) displayed.get(param.thisObject);
                    if (current != null) {
                        Map<String, Object> nativeCards = new java.util.LinkedHashMap<>();
                        for (Object card : current) {
                            String id = (String) getId.invoke(card);
                            if (!CardLayout.custom(id)) nativeCards.put(id, card);
                        }
                        List<String> ids = new ArrayList<>(nativeCards.keySet());
                        String state = CardLayout.initialize(storage.getString(PLACEMENT, ""), ids);
                        if (!state.equals(storage.getString(PLACEMENT, "")))
                            storage.edit().putString(PLACEMENT, state).apply();
                        List<Object> restored = new ArrayList<>();
                        List<String> visible = CardLayout.restore(state, ids, custom.keySet());
                        // The editor excludes every isDisplayed entry. Both OEM lists can
                        // be deserialized separately and disagree after an interrupted edit.
                        for (Object card : updated) {
                            setDisplayed.invoke(card, visible.contains((String) getId.invoke(card)));
                        }
                        for (String id : visible) {
                            Object card = custom.containsKey(id) ? custom.get(id) : nativeCards.get(id);
                            if (card != null) { setDisplayed.invoke(card, true); restored.add(card); }
                        }
                        displayed.set(param.thisObject, restored);
                        catalog.set(param.thisObject, updated);
                        live.loaded(param.thisObject, names);
                        XposedBridge.log("B216StockCard: catalog ready total=" + updated.size()
                                + " custom=" + custom.size() + " displayed=" + restored.size());
                    }
                } catch (Exception failure) {
                    XposedBridge.log("B216StockCard: restore failed: " + failure);
                } finally {
                    loading.remove();
                }
            }
        });
    }

    private static void refresh(WidgetCatalog live, Object caller, boolean alreadyUpdating) {
        try {
            Map<String, WidgetSpec> next = live.flush(caller, alreadyUpdating);
            if (next != null) WidgetGrid.publish(next);
        } catch (Exception failure) {
            XposedBridge.log("B216StockCard: catalog refresh failed: " + failure);
        }
    }

    private static String cardJson(Map<String, String> widgets) throws Exception {
        Map<String, String> labels = new java.util.LinkedHashMap<>();
        labels.put(CardLayout.CLIMATE, "Климат");
        labels.put(CardLayout.MUSIC, "Музыка QWidgets");
        labels.put(CardLayout.WEATHER, "Погода QWidgets");
        labels.put(CardLayout.COMFORT, "Комфорт QWidgets");
        labels.put(CardLayout.ENERGY, "Энергия");
        labels.put(CardLayout.WIPERS, "Дворники");
        labels.put(CardLayout.PRESETS, "Память климата");
        labels.putAll(widgets);
        return WidgetCatalog.json(labels);
    }

    static Object withoutModuleCards(Object value, Method getId) throws Exception {
        if (value instanceof String) {
            JSONArray original = new JSONArray((String) value);
            JSONArray remaining = new JSONArray();
            for (int i = 0; i < original.length(); i++) {
                JSONObject entry = original.optJSONObject(i);
                if (entry == null || !CardLayout.custom(entry.optString("className"))) {
                    remaining.put(original.get(i));
                }
            }
            return remaining.length() == original.length() ? value : remaining.toString();
        }
        if (value instanceof List<?>) {
            List<?> original = (List<?>) value;
            List<Object> remaining = new ArrayList<>(original.size());
            for (Object entry : original) {
                if (!getId.getDeclaringClass().isInstance(entry) || !CardLayout.custom((String) getId.invoke(entry))) {
                    remaining.add(entry);
                }
            }
            return remaining.size() == original.size() ? value : remaining;
        }
        return value;
    }

    private static Object cardView(Class<?> api, Context context, String id) {
        boolean preview = api.getName().endsWith("IServicePreviewCard");
        android.view.View content;
        if (CardLayout.CLIMATE.equals(id)) content = new NativeSurfaceCard(context, preview);
        else if (CardLayout.PRESETS.equals(id)) content = new NativeSurfaceCard(context, preview, "presets");
        else if (CardLayout.MUSIC.equals(id)) content = new MusicCard(context, preview);
        else if (CardLayout.WEATHER.equals(id)) content = new WeatherCard(context, preview);
        else if (CardLayout.COMFORT.equals(id)) content = new ComfortCard(context, preview);
        else content = new WidgetGrid(context, id, preview);
        CardFrame view = new CardFrame(content, preview);
        return Proxy.newProxyInstance(api.getClassLoader(), new Class<?>[] {api},
                (proxy, method, args) -> {
                    switch (method.getName()) {
                        case "rootView": return view;
                        case "onSkinChange":
                        case "applyTheme":
                            view.theme(args[0]);
                            return null;
                        case "equals": return proxy == args[0];
                        case "hashCode": return System.identityHashCode(proxy);
                        case "toString": return id;
                        default: return null; // Theme and visibility callbacks return void.
                    }
                });
    }

    private static android.util.LruCache<String, String> digests;

    private static String identity(android.system.StructStat stat) {
        return stat.st_dev + ":" + stat.st_ino + ":" + stat.st_size + ":" + stat.st_mtim.tv_sec
                + ":" + stat.st_mtim.tv_nsec + ":" + stat.st_ctim.tv_sec + ":" + stat.st_ctim.tv_nsec;
    }

    static synchronized String sha256(String path) throws Exception {
        if (digests == null) digests = new android.util.LruCache<>(4);
        String key = identity(android.system.Os.stat(path));
        String known = digests.get(key);
        if (known != null) return known;
        MessageDigest digest = MessageDigest.getInstance("SHA-256");
        try (FileInputStream input = new FileInputStream(path)) {
            byte[] bytes = new byte[65536];
            int count;
            while ((count = input.read(bytes)) != -1) digest.update(bytes, 0, count);
        }
        StringBuilder hex = new StringBuilder();
        for (byte value : digest.digest()) hex.append(String.format(Locale.ROOT, "%02x", value & 255));
        if (!key.equals(identity(android.system.Os.stat(path))))
            throw new java.io.IOException("APK changed during verification");
        String hash = hex.toString();
        digests.put(key, hash);
        return hash;
    }
}
