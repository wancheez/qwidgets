package ru.q05local.stockcard;

import android.app.Service;
import android.content.Context;
import android.content.SharedPreferences;
import android.util.Log;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.Arrays;

/** Called serially on the snapshot receiver thread inside Energy. */
final class EnergyRecovery {
    private long first=-1, last=-1, nextAllowed;
    private boolean attempted;

    boolean due(long now, boolean missing) {
        if (!missing || last<0 || now-last>5000) {
            first=now;
            attempted=false;
        }
        last=missing ? now : -1;
        if (!missing || attempted || now-first<3000 || now<nextAllowed) return false;
        attempted=true;
        nextAllowed=now+60000;
        return true;
    }

    private static Method unique(Class<?> type, Class<?> result, Class<?>... args)
            throws NoSuchMethodException {
        Method match=null;
        for (Method m:type.getDeclaredMethods()) {
            if (!Modifier.isStatic(m.getModifiers()) || m.getReturnType()!=result
                    || !Arrays.equals(m.getParameterTypes(),args)) continue;
            if (match!=null) throw new NoSuchMethodException("Ambiguous capture API");
            match=m;
        }
        if (match==null) throw new NoSuchMethodException("Missing capture API");
        match.setAccessible(true);
        return match;
    }

    static Method recovery(Class<?> type) throws NoSuchMethodException {
        type.asSubclass(Service.class);
        unique(type,void.class,Context.class,long.class,boolean.class,String.class);
        unique(type,SharedPreferences.class,Context.class);
        return unique(type,void.class,Context.class,String.class);
    }

    static void recoverIfEnabled(Class<?> type, Context app) throws Exception {
        Method start=recovery(type);
        SharedPreferences prefs=(SharedPreferences)unique(type,SharedPreferences.class,Context.class)
                .invoke(null,app);
        if (!prefs.getBoolean("autoStart",true) || prefs.getBoolean("captureManualPaused",false)) return;
        // Energy retains its setup and capture policy. Never modify user preferences.
        start.invoke(null,app,"widget_recovery");
    }

    void request(Context app, int uid) {
        try {
            if (uid!=app.getPackageManager().getPackageUid("com.tinnove.launcher",0)) return;
            Class<?> type=app.getClassLoader().loadClass("dev.q05.energy.CaptureService");
            recoverIfEnabled(type,app);
        } catch (Exception | LinkageError e) {
            Log.w("Q05Widgets","Energy recovery unavailable",e);
        }
    }
}
