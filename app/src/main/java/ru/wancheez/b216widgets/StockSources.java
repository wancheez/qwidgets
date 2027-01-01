package ru.wancheez.b216widgets;

import android.content.Context;
import android.content.SharedPreferences;
import android.provider.Settings;
import java.lang.reflect.Method;
import java.util.HashMap;
import java.util.Map;

/** Resolve launcher PKGs by their actual B216 identities, including the native source type. */
final class StockSources {
    private static final String MANUAL = "manual_source";
    private final Map<String, Object> nativeSources = new HashMap<>();
    private final Map<String, Object> apps;
    private final Map<String, String> keys = new HashMap<>();
    private final Method name, type, active, flow, value;
    private final Object repo;
    private final Class<?> bluetooth;
    private final StockSessionSync sessions;

    StockSources(ClassLoader loader, String base, String bluetoothClass, Map<String, Object> apps,
                 StockSessionSync sessions) throws ReflectiveOperationException {
        this.sessions = sessions;
        this.apps = apps;
        Class<?> pkg = loader.loadClass(base + "enums.PKG");
        name = pkg.getMethod("getPackageName");
        type = pkg.getMethod("getSourceType");
        bluetooth = loader.loadClass(base + "enums." + bluetoothClass);
        Class<?> global = loader.loadClass(base + "repos.GlobalRepo");
        repo = global.getField("INSTANCE").get(null);
        active = global.getMethod("active", pkg);
        flow = global.getMethod("getActivePkg");
        value = loader.loadClass("kotlinx.coroutines.flow.StateFlow").getMethod("getValue");
        Object companion = pkg.getField("Companion").get(null);
        Class<?> empty = loader.loadClass(base + "enums.PKG$DEFAULT");
        for (Object item : (Object[]) companion.getClass().getMethod("values").invoke(companion)) {
            if (!empty.isInstance(item)) nativeSources.put(key(item), item);
        }
        for (String id : apps.keySet()) keys.put(id, key(apps.get(id)));
    }

    private String key(Object pkg) throws ReflectiveOperationException {
        return name.invoke(pkg) + "=" + type.invoke(pkg);
    }

    Object current() throws ReflectiveOperationException {
        return value.invoke(flow.invoke(repo));
    }

    Method activation() { return active; }
    boolean isBluetooth(Object pkg) { return bluetooth.isInstance(pkg); }

    void remember(SharedPreferences prefs, Object pkg) throws ReflectiveOperationException {
        String key = key(pkg);
        if (nativeSources.containsKey(key) || keys.containsValue(key)) {
            prefs.edit().putString(MANUAL, key).apply();
            StockPlayback.log("manual source " + key);
        }
    }

    Object restoreTarget(Context app, SharedPreferences prefs, StockPlayback player) {
        String original = Settings.Global.getString(app.getContentResolver(), "media_card_last_played_pkg");
        String target = SourceChoice.restore(player.options, player.available(), prefs.getString(MANUAL, null),
                original, nativeSources.keySet(), keys);
        if (target == null) return null;
        for (String id : keys.keySet()) if (target.equals(keys.get(id))) return apps.get(id);
        return nativeSources.get(target);
    }

    String appId(Object pkg) throws ReflectiveOperationException {
        if (pkg == null) return null;
        String id = (String) name.invoke(pkg);
        return apps.containsKey(id) ? id : null;
    }

    boolean activate(Object pkg) throws ReflectiveOperationException {
        if (pkg == null) return false;
        Object previous = current();
        if (previous != null && key(pkg).equals(key(previous))) return false;
        active.invoke(repo, pkg);
        StockPlayback.log("activated " + key(pkg));
        return true;
    }

    void confirm(String id, SharedPreferences prefs, boolean manual) {
        try {
            Object pkg = apps.get(id);
            if (pkg == null) return;
            if (manual) remember(prefs, pkg);
            boolean changed = activate(pkg);
            if (sessions != null) sessions.refresh(id);
            if (!manual) StockPlayback.log("autoplay source confirmed " + id + " changed=" + changed);
        } catch (ReflectiveOperationException | RuntimeException e) {
            StockPlayback.log("source confirmation failed " + e);
        }
    }
}
