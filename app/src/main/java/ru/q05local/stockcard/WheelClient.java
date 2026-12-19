package ru.q05local.stockcard;

import android.app.Application;
import android.content.*;
import android.content.pm.*;
import android.net.Uri;
import android.os.*;
import java.util.concurrent.*;
import de.robv.android.xposed.*;

final class WheelClient extends BroadcastReceiver {
    static final String PKG = "ru.wancheez.b216widgets";
    private static final String CERT = ru.wancheez.b216widgets.BuildSigner.SHA256;
    private static final Uri API = Uri.parse("content://" + PKG + ".wheel");
    private static WheelClient instance;
    private final Context app;
    private final ScheduledExecutorService worker = Executors.newSingleThreadScheduledExecutor();
    private ScheduledFuture<?> pending;
    private int generation;

    static void install() {
        try {
            XposedHelpers.findAndHookMethod(Application.class, "attach", Context.class, new XC_MethodHook() {
                @Override protected void afterHookedMethod(MethodHookParam p) {
                    Application a = (Application) p.thisObject;
                    if (instance != null || !"com.tinnove.launcher".equals(a.getPackageName())) return;
                    WheelClient client = new WheelClient(a);
                    IntentFilter filter = new IntentFilter(Intent.ACTION_SCREEN_ON);
                    filter.addAction(Intent.ACTION_SCREEN_OFF);
                    filter.addAction(Intent.ACTION_USER_UNLOCKED);
                    a.registerReceiver(client, filter, Context.RECEIVER_NOT_EXPORTED);
                    instance = client;
                    client.schedule(true);
                }
            });
        } catch (Throwable e) { XposedBridge.log("Q05Wheel: " + e.getClass().getSimpleName()); }
    }

    private WheelClient(Context app) { this.app = app; }
    @Override public void onReceive(Context c, Intent i) {
        schedule(!Intent.ACTION_SCREEN_OFF.equals(i.getAction()));
    }

    private synchronized void schedule(boolean awake) {
        generation++;
        if (pending != null) pending.cancel(false);
        if (awake) check(generation, 0);
    }

    private synchronized void check(int ticket, int attempt) {
        if (ticket != generation || attempt > 2) return;
        pending = worker.schedule(() -> {
            Bundle b = request(app, "ensure");
            if ("unavailable".equals(b.getString("state"))
                    || (b.getBoolean("auto") && !b.getBoolean("controls"))) check(ticket, attempt + 1);
        }, attempt == 0 ? 2 : attempt * 5, TimeUnit.SECONDS);
    }

    // Invoke from a worker thread. A successful start request is not proof of running controls.
    static Bundle status(Context c) { return request(c, "status"); }
    static Bundle setEnabled(Context c, boolean on) { return request(c, on ? "enable" : "disable"); }

    private static PackageInfo verified(Context c) throws PackageManager.NameNotFoundException {
        PackageManager pm = c.getPackageManager();
        PackageInfo info = pm.getPackageInfo(PKG, 0);
        byte[] bytes = new byte[32];
        for (int i = 0; i < bytes.length; i++)
            bytes[i] = (byte) Integer.parseInt(CERT.substring(i*2, i*2+2), 16);
        if (!pm.hasSigningCertificate(PKG, bytes, PackageManager.CERT_INPUT_SHA256))
            throw new SecurityException();
        return info;
    }

    static Bundle request(Context c, String method) {
        Bundle result = new Bundle();
        try {
            verified(c);
            ProviderInfo provider = c.getPackageManager().resolveContentProvider(API.getAuthority(), 0);
            if (provider == null || !PKG.equals(provider.packageName)) throw new SecurityException();
            Bundle reply = c.getContentResolver().call(API, method, null, null);
            if (reply == null) throw new IllegalStateException();
            reply.putString("state", reply.getLong("activatedVersion") > 0 ? "ready" : "setup");
            return reply;
        } catch (PackageManager.NameNotFoundException e) {
            result.putString("state", "missing");
        } catch (SecurityException e) {
            result.putString("state", "denied");
        } catch (RuntimeException e) {
            result.putString("state", "unavailable");
        }
        return result;
    }
}
