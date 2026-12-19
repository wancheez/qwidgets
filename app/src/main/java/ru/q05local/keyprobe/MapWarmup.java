package ru.q05local.keyprobe;

import android.content.*;
import android.content.pm.PackageManager;
import android.os.*;
import java.util.ArrayList;

/** Start processes only. No projection handshake, route, Activity or toggle command. */
final class MapWarmup {
    private final Context app;
    private final Handler main;
    private final ArrayList<ServiceConnection> links = new ArrayList<>();
    private final Runnable release = this::stop;
    private final Runnable prepare = this::bind;
    private int generation;

    MapWarmup(Context app, Handler main) { this.app = app; this.main = main; }

    private boolean enabled() {
        return WheelHost.EMBEDDED || app.getSharedPreferences("wheel", 0).getBoolean("warmNav", false);
    }

    void schedule() {
        stop();
        if (enabled())
            main.postDelayed(prepare, 2500);
    }

    void stop() {
        generation++;
        main.removeCallbacks(prepare);
        main.removeCallbacks(release);
        for (ServiceConnection link : links) {
            try { app.unbindService(link); } catch (RuntimeException ignored) {}
        }
        links.clear();
    }

    private void bind() {
        if (!WheelBoot.enabled(app)
                || !enabled()) return;
        String bridge = "local.maps.clusterbridge";
        if (app.getPackageManager().checkSignatures(bridge, bridge + ".toggle")
                != PackageManager.SIGNATURE_MATCH) {
            RollerService.trace("warm: bridge pair unavailable");
            return;
        }
        connect("bridge", new Intent().setClassName(bridge, bridge + ".BridgeService"));
        String nav = "ru.yandex.yandexnavi";
        connect("nav", new Intent("androidx.car.app.CarAppService")
                .setClassName(nav, nav + ".projected.platformkit.presentation.service.NavigationCarAppService"));
        main.postDelayed(release, 90000);
    }

    private void connect(String name, Intent intent) {
        final int id = generation;
        ServiceConnection link = new ServiceConnection() {
            private void note(String state) {
                if (id == generation) RollerService.trace("warm " + name + " " + state);
            }
            public void onServiceConnected(ComponentName component, IBinder binder) { note("connected"); }
            public void onServiceDisconnected(ComponentName component) { note("disconnected"); }
            public void onNullBinding(ComponentName component) { note("null"); }
            public void onBindingDied(ComponentName component) { note("died"); }
        };
        try {
            if (app.bindService(intent, link, Context.BIND_AUTO_CREATE | Context.BIND_NOT_FOREGROUND))
                links.add(link);
            else RollerService.trace("warm " + name + " unavailable");
        } catch (RuntimeException e) {
            RollerService.trace("warm " + name + " " + e.getClass().getSimpleName());
        }
    }
}
