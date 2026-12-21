package ru.wancheez.b216widgets;

import java.util.List;
import java.util.Map;
import java.util.Set;

final class SourceChoice {
    // Native source keys include the source type. Bluetooth and USB share a package.
    static String restore(MusicOptions options, List<String> installed, String manual,
                          String original, Set<String> nativeKeys, Map<String, String> appKeys) {
        if (installed.contains(options.preferred)) return appKeys.get(options.preferred);
        for (String key : new String[]{manual, original}) {
            if (key == null) continue;
            if (nativeKeys.contains(key)) return key;
            for (String id : installed) if (key.equals(appKeys.get(id))) return key;
        }
        return null;
    }

    private int generation;
    private String requested;
    private boolean manual;
    private boolean retried;

    int begin(String pkg, boolean manual) {
        this.manual = manual;
        retried = false;
        requested = pkg;
        return ++generation;
    }

    boolean pending(int id) { return id == generation && requested != null; }

    boolean switchingTo(String pkg) { return manual && requested != null && requested.equals(pkg); }

    boolean confirmed(String pkg) {
        if (requested == null || !requested.equals(pkg)) return false;
        cancel();
        return manual;
    }

    enum Step { WAIT, OPEN, PLAY, STOP }

    Step retry(int id, boolean beforeOpen, boolean connecting, boolean hasSession, boolean last) {
        // Only a direct Play may fall back to opening an app or retrying Play.
        if (manual || !pending(id) || last) return Step.STOP;
        if (connecting) return Step.WAIT;
        if (beforeOpen) return Step.OPEN;
        if (!hasSession || retried) return Step.WAIT;
        retried = true;
        return Step.PLAY;
    }

    void cancel() {
        requested = null;
        generation++;
    }
}
