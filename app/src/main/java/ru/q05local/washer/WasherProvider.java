package ru.q05local.washer;

import android.content.*;
import android.os.Bundle;
import ru.q05local.keyprobe.WheelWidgetProvider;

/** Invoked only after WheelWidgetProvider verifies the launcher APK, UID and activation. */
public final class WasherProvider extends WheelWidgetProvider {
    @Override protected void settings(Context c, String method, Bundle reply) {
        SharedPreferences p=WasherService.prefs(c);
        if ("washOff".equals(method)) {
            p.edit().putBoolean("enabled",false).apply();
            c.stopService(new Intent(c,WasherService.class));
        } else if (method.matches("wash(15|30|45|60)")) {
            p.edit().putBoolean("enabled",true).putInt("seconds",Integer.parseInt(method.substring(4))).apply();
            WasherService.ensure(c);
        } else if ("ensure".equals(method)) {
            WasherService.ensure(c);
        }
        boolean enabled=p.getBoolean("enabled",false);
        reply.putBoolean("loopAvailable",WasherService.loopAvailable());
        reply.putInt("seconds",enabled ? WasherService.seconds(p) : 0);
        if (enabled) reply.putString("washIssue",WasherService.issue());
    }
}
