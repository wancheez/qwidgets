package ru.q05local.keyprobe;

import android.app.Application;
import android.app.Instrumentation;
import android.content.*;
import android.content.pm.PackageManager;
import android.os.*;
import android.provider.Settings;
import java.lang.reflect.Method;
import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedHelpers;

/** Fixed B216 actions. Only the signed Key Probe app may request them. */
final class WheelEndpoint extends BroadcastReceiver {
    static final String CORE = "com.wt.tinnovecoreservice";
    static final String SYSTEM = "com.tinnove.systemservice";
    static final String APP = WheelHost.APP;
    static final String PERMISSION = APP + ".permission.WHEEL";
    static final String STATUS = APP + ".BRIDGE_STATUS";
    static final String MODE = APP + ".NEXT_DESKTOP", TEMP = APP + ".GUARDED_TEMPERATURE";
    static final String LEASE = APP + ".FAVOURITE_LEASE";
    static final String DIAL = APP + ".DIAL";
    static final String PARK = APP + ".PARK";
    private static volatile long leaseUntil, heartbeatUntil, lastStar;
    private static volatile boolean starLeased;
    private static volatile android.app.PendingIntent wake;
    private static volatile long lastWake;
    private static final BroadcastReceiver screen = new BroadcastReceiver() {
        @Override public void onReceive(Context c, Intent intent) {
            if (!Intent.ACTION_SCREEN_ON.equals(intent.getAction())) return;
            lastWake = SystemClock.elapsedRealtime();
            android.app.PendingIntent token = wake;
            if (token != null) {
                try { token.send(); }
                catch (android.app.PendingIntent.CanceledException | RuntimeException e) {
                    android.util.Log.w("Q05Wheel", "wake token unavailable", e);
                }
            }
        }
    };
    private static volatile boolean hooked;
    private static final String TOGGLE = "local.maps.clusterbridge.toggle";
    private static final String BRIDGE = "local.maps.clusterbridge";
    private final boolean system;
    private final ClassLoader loader;
    private Object manager;
    private long lastMode;
    private static boolean registered;

    private WheelEndpoint(boolean system, ClassLoader loader) {
        this.system = system;
        this.loader = loader;
    }

    private static void hookFavourite(ClassLoader loader) {
        try {
            Class<?> type = loader.loadClass(
                    "com.tinnove.polymericservice.vehiclecenter.customkey.WTCustomKeyManager");
            XposedHelpers.findAndHookMethod(type, "handleInputEvent", android.view.KeyEvent.class,
                    new XC_MethodHook() {
                        @Override protected void beforeHookedMethod(MethodHookParam p) {
                            android.view.KeyEvent key = (android.view.KeyEvent)p.args[0];
                            if (key != null && WheelPolicy.navigationKey(key.getKeyCode(), key.getScanCode())) {
                                long now = SystemClock.elapsedRealtime();
                                if (key.getAction() == android.view.KeyEvent.ACTION_DOWN && key.getRepeatCount() == 0) {
                                    starLeased = now < leaseUntil;
                                    lastStar = now;
                                }
                                if (now < leaseUntil) p.setResult(null);
                            }
                        }
                    });
            hooked = true;
        } catch (Exception | LinkageError e) {
            android.util.Log.w("Q05Wheel", "Favourite hook unavailable", e);
        }
    }

    static void install(String pkg, ClassLoader loader) {
        if (!SYSTEM.equals(pkg)) hookFavourite(loader);
        try {
            XposedHelpers.findAndHookMethod(Instrumentation.class, "callApplicationOnCreate",
                    Application.class, new XC_MethodHook() {
                @Override protected void afterHookedMethod(MethodHookParam p) {
                    try {
                        Application app = (Application)p.args[0];
                        if (registered || !pkg.equals(app.getPackageName())) return;
                        boolean system = SYSTEM.equals(pkg);
                        HandlerThread worker = new HandlerThread("q05-wheel-actions");
                        worker.start();
                        IntentFilter filter = new IntentFilter(system ? MODE : TEMP);
                        filter.addAction(STATUS);
                        if (!system) {
                            filter.addAction(PARK);
                            filter.addAction(DIAL);
                            filter.addAction(LEASE);
                        }
                        app.registerReceiver(new WheelEndpoint(system, loader), filter, PERMISSION,
                                new Handler(worker.getLooper()), Context.RECEIVER_EXPORTED);
                        registered = true;
                        if (!system) app.registerReceiver(screen, new IntentFilter(Intent.ACTION_SCREEN_ON),
                                Context.RECEIVER_NOT_EXPORTED);
                    } catch (RuntimeException | LinkageError e) {
                        android.util.Log.w("Q05Wheel", "receiver " + e.getClass().getSimpleName());
                    }
                }
            });
        } catch (RuntimeException | LinkageError e) {
            android.util.Log.w("Q05Wheel", "setup " + e.getClass().getSimpleName());
        }
    }

    @Override public void onReceive(Context context, Intent intent) {
        String name = intent.getAction();
        if (!isOrderedBroadcast() || (!STATUS.equals(name) && (system ? !MODE.equals(name)
                : !(TEMP.equals(name) || LEASE.equals(name) || PARK.equals(name) || DIAL.equals(name))))) return;
        try {
            if (!APP.equals(getSentFromPackage()) || getSentFromUid() < 0
                    || context.getPackageManager().getPackageUid(APP, 0) != getSentFromUid()) return;
            long sent = intent.getLongExtra("time", 0);
            if (!WheelPolicy.fresh(sent, SystemClock.elapsedRealtime())) {
                setResultData("Пропущена устаревшая команда");
                return;
            }
            if (STATUS.equals(name)) {
                setResultData(system || hooked ? WheelProtocol.id(system) : "unavailable");
                return;
            }
            if (DIAL.equals(name)) {
                setResultData(adjust(intent.getIntExtra("steps", -1), sent,
                        intent.getBooleanExtra("inspect", false) ? -3 : -4));
                return;
            }
            if (PARK.equals(name)) {
                setResultData(adjust(0, sent, -2));
                return;
            }
            if (LEASE.equals(name)) {
                android.app.PendingIntent token = intent.getParcelableExtra("wake", android.app.PendingIntent.class);
                if (token != null && token.isImmutable() && APP.equals(token.getCreatorPackage())
                        && token.getCreatorUid() == getSentFromUid()) wake = token;
                else if (intent.getBooleanExtra("disableWake", false)) wake = null;
                if (heartbeatUntil > 0 && sent >= heartbeatUntil) manager = null;
                heartbeatUntil = wake != null ? sent + 30000 : 0;
                leaseUntil = intent.getIntExtra("steps", 0) == 1 ? sent + 30000 : 0;
                if (watchdog == null) watchdog = new Handler(Looper.myLooper());
                watchdog.removeCallbacks(checkLease);
                if (wake != null && heartbeatUntil > 0) watchdog.postDelayed(checkLease, 5000);
                return;
            }
            if (intent.getBooleanExtra("inspect", false)) {
                if (system) {
                    int mode = current(context);
                    if (intent.getIntExtra("steps", 0) == -1) {
                        setResultData("mode=" + mode);
                        return;
                    }
                    String description = mode < 0 ? "Неизвестный рабочий стол или режим карты"
                            : WheelPolicy.LABEL[mode] + (bridgePresent(context) ? " · ярлык есть" : " · нет ярлыка Моста");
                    if (intent.getIntExtra("steps", 0) == -2)
                        description += "\nmap history\n" + String.join("\n", transitions);
                    setResultData(description);
                } else setResultData(adjust(0, sent, 0) + " · Левая ★ " + (!hooked ? "нет перехвата"
                        : SystemClock.elapsedRealtime() < leaseUntil ? "перехват активен" : "штатная")
                        + (wake == null ? " · нет сигнала запуска" : " · запуск после сна настроен")
                        + " · watchdog=" + recovery + " screenOn=" + lastWake
                        + " OEMstar=" + lastStar + " leasedAtPress=" + starLeased);
            } else {
                if (system) setResultData(next(context));
            }
        } catch (Exception | LinkageError e) {
            manager = null;
            setResultData("Ошибка " + (system ? "режима" : "климата") + " · " + e.getClass().getSimpleName());
        }
    }

    // Read-only samples on the existing receiver worker, never launch a second Activity.
    private final java.util.ArrayDeque<String> transitions = new java.util.ArrayDeque<>();
    private int observation;

    @SuppressWarnings("deprecation")
    private String foreground(Context c) {
        try {
            android.app.ActivityManager am = c.getSystemService(android.app.ActivityManager.class);
            ComponentName top = am.getRunningTasks(1).get(0).topActivity;
            if (top == null) return "?";
            switch (top.getPackageName()) {
                case TOGGLE: return "shortcut";
                case BRIDGE: return "bridge";
                case "ru.yandex.yandexnavi": return "yandex";
                case WheelPolicy.NAV: return "nav";
                case WheelPolicy.AUTO: return "auto";
                case "com.tinnove.launcher": return "launcher";
                default: return "other";
            }
        } catch (RuntimeException e) { return "?"; }
    }

    private void sampleMode(Context c, String tag) {
        try {
            int raw = rawMap();
            int mode = WheelPolicy.mode(Settings.Global.getString(c.getContentResolver(), "memory_launcher"), raw);
            if (transitions.size() == 32) transitions.removeFirst();
            transitions.addLast(SystemClock.elapsedRealtime() + " " + tag + " mode=" + mode
                    + " IP=" + raw + " top=" + foreground(c));
        } catch (Exception | LinkageError ignored) {}
    }

    private void observeTransition(Context c, int goal) {
        int id = ++observation;
        Handler worker = new Handler(Looper.myLooper());
        for (int delay : new int[]{350, 1200, 3000, 7000, 15000, 30000}) {
            worker.postDelayed(() -> {
                if (id == observation) sampleMode(c, "goal=" + goal);
            }, delay);
        }
    }

    private int rawMap() throws Exception {
        return loader.loadClass(SYSTEM + ".interactive.navigate.DoubleNavigateManager")
                .getField("IP_MAP_STATUS").getInt(null);
    }

    private int current(Context c) throws Exception {
        String home = Settings.Global.getString(c.getContentResolver(), "memory_launcher");
        return WheelPolicy.mode(home, rawMap());
    }

    private boolean bridgePresent(Context c) {
        return c.getPackageManager().checkSignatures(TOGGLE, BRIDGE) == PackageManager.SIGNATURE_MATCH;
    }

    private String next(Context c) throws Exception {
        long now = SystemClock.elapsedRealtime();
        if (lastMode != 0 && now - lastMode < 450) return "Дождись переключения";
        int before = current(c), goal = WheelPolicy.next(before);
        if (goal < 0) return "В шторке выбери Авто или Навигацию";
        lastMode = now;
        sampleMode(c, "star=" + before + "->" + goal);
        observeTransition(c, goal);
        if (before == 0 || before == 2) {
            String name = before == 0 ? WheelPolicy.NAV : WheelPolicy.AUTO;
            if (!Settings.Global.putString(c.getContentResolver(), "memory_launcher", name))
                return "Рабочий стол не переключился";
        } else {
            if (!bridgePresent(c))
                return "Проверь Мост и ярлык «Карта на приборке»";
            c.startActivity(new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
                    .setClassName(TOGGLE, TOGGLE + ".ToggleActivity")
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_NO_ANIMATION));
            return "pending=" + goal;
        }
        for (int n = 0; n < 15; n++) {
            Thread.sleep(150);
            if (current(c) == goal) return WheelPolicy.LABEL[goal];
        }
        return "Нет подтверждения · " + WheelPolicy.LABEL[goal];
    }

    private Object sample(Method get, int id, int area) {
        try { return get.invoke(manager, id, area); }
        catch (Exception e) { return "error:" + e.getClass().getSimpleName(); }
    }

    private boolean writable(long sent, long epoch) {
        return epoch == lastWake && sent > epoch && WheelPolicy.fresh(sent, SystemClock.elapsedRealtime());
    }

    static String label(boolean fan, int value) {
        return fan ? "Обдув · " + value : "Водитель · " + value / 2f + " °C";
    }

    private static int units(boolean fan, Object value) {
        if (fan) return value instanceof Integer && ClimateDial.valid(true, (Integer)value) ? (Integer)value : -1;
        return Float.isFinite(WheelPolicy.temperature(0, value, 1)) ? (int)(((Number)value).floatValue() * 2) : -1;
    }

    // This runs on the receiver worker. Handler time stops in suspend.
    // One attempt per expired lease, never repeat a button action.
    private Handler watchdog;
    private String recovery = "none";
    private final Runnable checkLease = new Runnable() {
        public void run() {
            android.app.PendingIntent token = wake;
            if (token == null || heartbeatUntil == 0) return;
            if (!WheelPolicy.leaseLost(heartbeatUntil, SystemClock.elapsedRealtime(), true)) {
                watchdog.postDelayed(this, 5000);
                return;
            }
            manager = null;
            try {
                token.send();
                recovery = "requested";
            } catch (android.app.PendingIntent.CanceledException | RuntimeException e) {
                recovery = e.getClass().getSimpleName();
            }
        }
    };

    private long checkedWake;
    private String adjust(int steps, long sent, int scan) throws Exception {
        long epoch = lastWake;
        if (epoch != checkedWake) {
            manager = null;
            checkedWake = epoch;
        }
        if (manager == null) {
            Class<?> type = loader.loadClass("com.openos.virtualcar.VirtualCar");
            Object car = type.getMethod("createVirtualCar").invoke(null);
            if (car == null) return "VirtualCar недоступен";
            manager = type.getMethod("getVirtualCarManager", String.class)
                    .invoke(car, "virtualcar_property_service");
        }
        if (manager == null) return "Свойства VirtualCar недоступны";
        Method get = manager.getClass().getMethod("getValue", int.class, int.class);
        if (scan == -2) return Integer.valueOf(4).equals(get.invoke(manager, 0x31400231, 0)) ? "P" : "—";
        Object acc = sample(get, 0x31400408, 0);
        Object iacc = sample(get, 0x31400409, 0);
        Object hwa = sample(get, 0x3140040A, 0);
        Object gear = sample(get, 0x31400231, 0);
        String modes = "ACC/IACC/HWA " + acc + "/" + iacc + "/" + hwa + " · gear=" + gear;
        String lock = WheelPolicy.climateAllowed(acc, iacc, hwa) ? null : "Блокировка " + modes;
        if ((scan != 0 || steps != 0) && lock != null) return lock;
        if (scan == -3 || scan == -4) {
            boolean read = scan == -3;
            boolean fan = read ? steps == 1 : steps >= 10000;
            int property = fan ? 0x35400109 : 0x35600105;
            Object value = sample(get, property, 1);
            int actual = units(fan, value);
            if (!WheelPolicy.mirrorIdle(get.invoke(manager, 0x31400608, 0)))
                return "Регулировка зеркала или режим недоступен";
            if (actual < 0) return "Нет данных климата · " + value;
            if (read) return Integer.toString(actual);
            int expected = (steps % 10000) / 100, target = steps % 100;
            if (steps < 0 || steps >= 20000 || !ClimateDial.valid(fan, target) || target == 0)
                return "Вне диапазона климата";
            if (expected != actual) return "Изменено на ГУ · " + label(fan, actual);
            if (actual == target) return label(fan, actual);
            if (!writable(sent, epoch)) return "Шаг устарел";
            Object goal;
            if (fan) goal = Integer.valueOf(target);
            else goal = Float.valueOf(target / 2f);
            Object result = manager.getClass().getMethod("setValue", int.class, int.class, Object.class)
                    .invoke(manager, property, 1, goal);
            for (int i = 0; i < 8; i++) {
                Thread.sleep(60);
                actual = units(fan, get.invoke(manager, property, 1));
                if (actual == target) break;
            }
            if (actual != target) return "Не подтверждено · код " + result + " · факт " + actual + " · цель " + target;
            return label(fan, actual);
        }
        Object old = sample(get, 0x35600105, 1);
        Object fanValue = sample(get, 0x35400109, 1);
        Object mirror = sample(get, 0x31400608, 0);
        return (lock == null ? modes : lock) + " · температура=" + old
                + " · обдув=" + fanValue + " · зеркало=" + mirror;
    }
}
