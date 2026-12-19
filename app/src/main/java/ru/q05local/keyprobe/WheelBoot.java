package ru.q05local.keyprobe;

import android.content.*;

public final class WheelBoot extends BroadcastReceiver {
    static boolean supported() {
        return "B216".equals(android.os.Build.MODEL) && android.os.Build.VERSION.SDK_INT == 34
                && android.os.UserHandle.getUserHandleForUid(android.os.Process.myUid())
                    .equals(android.os.UserHandle.getUserHandleForUid(0));
    }

    static boolean enabled(Context c) {
        return supported()
                && !c.getSharedPreferences("ProbeActivity", 0).getBoolean("pendingRemoval", false)
                && c.getSharedPreferences("wheel", 0).getBoolean("auto", false);
    }

    static int choices(Context c) {
        return c.getSharedPreferences("wheel", 0).getInt("choices", WheelRequest.BOTH);
    }

    static synchronized void save(Context c, boolean enabled) {
        c.getSharedPreferences("wheel", 0).edit().putBoolean("auto", enabled).apply();
    }

    @Override public void onReceive(Context c, Intent intent) {
        String action = intent.getAction();
        if ((Intent.ACTION_BOOT_COMPLETED.equals(action) || Intent.ACTION_MY_PACKAGE_REPLACED.equals(action))
                && enabled(c)) {
            try {
                c.startForegroundService(new Intent(c, RollerService.class).setAction("auto"));
            } catch (RuntimeException e) {
                android.util.Log.w("Q05Wheel", "boot " + e.getClass().getSimpleName());
            }
        }
    }
}
