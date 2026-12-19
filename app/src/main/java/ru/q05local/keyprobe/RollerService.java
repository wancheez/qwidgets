package ru.q05local.keyprobe;

import android.app.*;
import android.content.Intent;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.SystemClock;
import android.view.KeyEvent;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.TimeUnit;

/** Persistent wheel controls or an explicitly time-limited diagnostic session. */
public final class RollerService extends Service {
    private static final String CHANNEL = "roller";
    private static final int ID = 2100;
    private static volatile RollerService active;
    private static volatile String saved = "", state = "Остановлен";
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final MapWarmup warmup = new MapWarmup(this, handler);
    static void updateWarmup() {
        RollerService s = active;
        if (s != null && s.controls) s.warmup.schedule();
    }
    private volatile int generation;
    private volatile boolean stopped, controls;
    private volatile String feedback = "";
    static String latest() {
        RollerService s = active;
        return s == null ? "" : s.feedback;
    }

    static void trace(String msg) {
        RollerService s = active;
        if (s != null) s.recordAction(msg);
    }
    private final WheelActions actions = new WheelActions(this, handler, message -> {
        feedback = message;
        recordAction(message);
        String badge = WheelPolicy.badge(message);
        if (badge != null && ClusterBadge.enabled(this))
            recordAction(ClusterBadge.show(this, badge));
        if (message.startsWith("Блокировка ACC")) return;
        android.widget.Toast.makeText(this, message, android.widget.Toast.LENGTH_SHORT).show();
    });
    private final RollerDetector detector = new RollerDetector(SystemClock.uptimeMillis(), delta -> {
        if (controls && !stopped) {
            long time = SystemClock.elapsedRealtime();
            lastRoll = time;
            int reader = generation;
            handler.post(() -> {
                if (reader == generation && !stopped) actions.roller(delta, time);
            });
        }
    });
    private String recent = "";
    private final Runnable saveRecent = () -> getSharedPreferences("wheel", 0).edit()
            .putString("recentActions", recent).apply();

    private void recordAction(String message) {
        detector.action(SystemClock.uptimeMillis(), message);
        // Batch disk writes while the wheel is turning. Preserve the last actions across process death.
        recent = WheelIncident.tail(recent + SystemClock.elapsedRealtime() + " " + message + "\n", 4096);
        if (!handler.hasCallbacks(saveRecent)) handler.postDelayed(saveRecent, 750);
    }
    private volatile Process process;
    private long nextBind;
    private boolean watching;
    private final android.content.BroadcastReceiver screen = new android.content.BroadcastReceiver() {
        @Override public void onReceive(android.content.Context c, Intent intent) {
            if (Intent.ACTION_SCREEN_ON.equals(intent.getAction())) recover("экран ГУ");
        }
    };

    private volatile long lastKey, lastStar, lastFan, lastRoll;
    private volatile long lastTick;
    private volatile long lastLine;
    private final Runnable settle = () -> {
        if (stopped || !controls || lastKey > this.lastRecovery) return;
        history(this, "rebind after wake");
        SharedCarInput.reconnect(this);
    };

    static void history(android.content.Context c, String event) {
        android.content.SharedPreferences prefs = c.getSharedPreferences("wheel", 0);
        String log = prefs.getString("wakeHistory", "") + System.currentTimeMillis() + " elapsed="
                + SystemClock.elapsedRealtime() + " uptime=" + SystemClock.uptimeMillis()
                + " pid=" + android.os.Process.myPid() + " " + event + "\n";
        if (log.length() > 4096) log = log.substring(log.indexOf('\n', log.length() - 4096) + 1);
        prefs.edit().putString("wakeHistory", log).apply();
    }

    static String health() {
        RollerService s = active;
        return s == null ? "service=absent" : "controls=" + s.controls + " " + s.status()
                + " lastKey=" + s.lastKey + " lastLine=" + s.lastLine + " recovery=" + s.lastRecovery
                + " CARstar=" + s.lastStar + " fan=" + s.lastFan + " roll=" + s.lastRoll
                + " tick=" + s.lastTick + " reader=" + s.generation + " " + s.actions.mapState();
    }

    private long sleepDifference = -1, lastRecovery;
    private final Runnable retryReader = this::startReader;

    private void recover(String reason) {
        long now = SystemClock.elapsedRealtime();
        if (stopped || !controls || (lastRecovery != 0 && now - lastRecovery < 1500)) return;
        history(this, "recover " + reason + " " + health());
        lastRecovery = now;
        handler.removeCallbacks(settle);
        handler.postDelayed(settle, 12000);
        sleepDifference = now - SystemClock.uptimeMillis();
        BadgeLink.stop();
        BadgeLink.start();
        actions.resume();
        warmup.schedule();
        nextBind = SystemClock.uptimeMillis() + 8000;
        SharedCarInput.reconnect(this);
        handler.removeCallbacks(retryReader);
        Process previous = process;
        startReader();
        if (previous != null) new Thread(() -> closeReader(previous), "q05-old-reader").start();
        recordAction("Пробуждение · " + reason);
    }

    private volatile String readerIssue = "";
    private volatile long connectingSince;
    private boolean useRoot;

    static String rollerIssue() {
        RollerService s = active;
        if (s == null) return "";
        long since = s.connectingSince;
        if (since != 0 && SystemClock.elapsedRealtime() - since > 12000)
            return "Проверьте доступ «Q05 Виджеты» в Magisk · повторить";
        return s.readerIssue;
    }

    static void retryRoller() {
        RollerService s = active;
        if (s == null) return;
        s.handler.post(() -> {
            if (s != active || s.stopped || !s.controls || rollerIssue().isEmpty()) return;
            s.handler.removeCallbacks(s.retryReader);
            Process old = s.process;
            s.readerIssue = "";
            s.startReader();
            if (old != null) new Thread(() -> closeReader(old), "q05-reader-retry").start();
        });
    }

    private volatile boolean receiving;
    private volatile String phase = "Запрашиваю доступ к журналу";
    private SharedCarInput input;
    private long deadline;
    private String reason = "Остановлен";

    static boolean running() { return active != null; }
    static boolean controlling() { RollerService s = active; return s != null && s.controls && !s.stopped; }
    static String display() {
        RollerService s = active;
        if (s == null) return state;
        String title = s.controls ? "Управление · " + s.feedback
                : "Диагностика · " + Math.max(0, (s.deadline - SystemClock.uptimeMillis()+999)/1000) + " с";
        return title + "\n" + s.status() + "\n" + s.detector.summary(SystemClock.uptimeMillis(), false);
    }
    static String snapshot() {
        RollerService s = active;
        return s == null ? saved : s.detector.report(SystemClock.uptimeMillis(), false) + s.status() + "\n";
    }

    private String status() {
        return (receiving ? "Слушаю журнал · есть данные" : phase)
                + (SharedCarInput.connected() ? " · CAR подключён" : " · CAR ожидание")
                + " · Linux " + BadgeLink.status();
    }

    private String lastCounts = "";
    private final Runnable refresh = new Runnable() {
        public void run() {
            if (stopped) return;
            long elapsed = SystemClock.elapsedRealtime(), uptime = SystemClock.uptimeMillis();
            lastTick = elapsed;
            if (WheelPolicy.resumed(elapsed, uptime, sleepDifference)) recover("сон ГУ");
            sleepDifference = elapsed - uptime;
            if (controls && !SharedCarInput.connected() && uptime >= nextBind) {
                nextBind = uptime + 10000;
                recordAction("CAR · повторная подписка");
                SharedCarInput.reconnect(RollerService.this);
            }
            String counts = controls + feedback + detector.counters();
            if (!counts.equals(lastCounts)) {
                lastCounts = counts;
                getSystemService(NotificationManager.class).notify(ID, notification());
            }
            handler.postDelayed(this, 1000);
        }
    };

    private Notification notification() {
        PendingIntent open = PendingIntent.getActivity(this, 0,
                (WheelHost.EMBEDDED ? new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
                        .setPackage("com.tinnove.launcher") : new Intent().setClassName(this, "ru.q05local.keyprobe.ProbeActivity"))
                        .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
                PendingIntent.FLAG_IMMUTABLE);
        PendingIntent stop = PendingIntent.getService(this, 1,
                new Intent(this, RollerService.class).setAction("stop"), PendingIntent.FLAG_IMMUTABLE);
        return new Notification.Builder(this, CHANNEL).setSmallIcon(android.R.drawable.ic_menu_compass)
                .setContentTitle(controls ? "Q05 · Кнопки руля" : "Q05 · Диагностика").setContentText(controls && !feedback.isEmpty() ? feedback : detector.counters())
                .setContentIntent(open).setOnlyAlertOnce(true).setOngoing(true)
                .addAction(new Notification.Action.Builder(null, "Остановить", stop).build()).build();
    }

    @Override public int onStartCommand(Intent intent, int flags, int id) {
        history(this, "start " + (intent == null ? "sticky" : intent.getAction()) + " " + health());
        boolean wake = intent != null && "wake".equals(intent.getAction());
        boolean auto = intent != null && "auto".equals(intent.getAction());
        if ((wake || auto) && !WheelBoot.enabled(this)) {
            if (active != this || controls) stopSelfResult(id);
            return START_NOT_STICKY;
        }
        if (((intent == null || wake) && !WheelBoot.enabled(this)) || (intent != null && "stop".equals(intent.getAction()))) {
            if (controls) WheelBoot.save(this, false);
            stopSelf();
            return START_NOT_STICKY;
        }
        boolean run = (wake || intent == null || auto) && WheelBoot.enabled(this);
        if (active == this) {
            if (run && !controls) enableActions();
            if (wake) recover("экран");
            return controls ? START_STICKY : START_NOT_STICKY;
        }
        recent = getSharedPreferences("wheel", 0).getString("recentActions", "")
                + "pid=" + android.os.Process.myPid() + " start=" + SystemClock.elapsedRealtime() + "\n";
        if (run) enableActions();
        try {
            getSystemService(NotificationManager.class).createNotificationChannel(
                    new NotificationChannel(CHANNEL, "Детектор роликов", NotificationManager.IMPORTANCE_LOW));
            startForeground(ID, notification());
        } catch (RuntimeException e) {
            state = "Запуск недоступен · " + e.getClass().getSimpleName();
            stopSelf();
            return START_NOT_STICKY;
        }
        deadline = SystemClock.uptimeMillis() + 180000L;
        active = this;
        saved = "";
        input = new SharedCarInput(this, msg -> handler.post(() -> {
            if (!stopped) history(this, msg.split(":", 2)[0]);
        }), (key, display) -> {
            lastKey = SystemClock.elapsedRealtime();
            if (controls && !stopped && key.getAction() == KeyEvent.ACTION_DOWN
                    && key.getRepeatCount() == 0 && WheelPolicy.joystick(key.getKeyCode(), key.getScanCode())) {
                int scan = key.getScanCode();
                long time = SystemClock.elapsedRealtime();
                lastFan = time;
                handler.post(() -> actions.air(scan, time));
            }
            if (controls && !stopped && WheelPolicy.navigationKey(key.getKeyCode(), key.getScanCode())
                    && key.getAction() == KeyEvent.ACTION_DOWN && key.getRepeatCount() == 0) {
                long time = SystemClock.elapsedRealtime();
                lastStar = time;
                handler.post(() -> actions.favourite(time));
            }
            if (!stopped && key.getAction() == KeyEvent.ACTION_DOWN && key.getRepeatCount() == 0
                    && ((key.getKeyCode() == 24 && key.getScanCode() == 62)
                    || (key.getKeyCode() == 25 && key.getScanCode() == 61))) {
                detector.car(key.getScanCode(), key.getEventTime(), SystemClock.uptimeMillis());
            }
        });
        if (wake) recordAction("Запуск после сна");
        if (controls) {
            lastRecovery = SystemClock.elapsedRealtime();
            handler.postDelayed(settle, 12000);
        }
        handler.post(refresh);
        handler.postDelayed(() -> { if (!controls) finish("Время истекло"); }, 180000);
        startReader();
        return controls ? START_STICKY : START_NOT_STICKY;
    }

    static void refreshChoices() {
        RollerService s = active;
        if (s != null) s.handler.post(() -> {
            if (s == active && !s.stopped && s.controls) {
                s.actions.resume();
                s.describeChoices();
                if (WheelHost.EMBEDDED) {
                    boolean climate = (WheelBoot.choices(s) & WheelRequest.CLIMATE) != 0;
                    if (climate && s.readerPaused) s.startReader();
                    else if (!climate && !s.readerPaused) {
                        s.handler.removeCallbacks(s.retryReader);
                        ++s.generation;
                        Process old = s.process;
                        s.readerPaused = true;
                        if (old != null) new Thread(() -> closeReader(old), "q05-reader-off").start();
                    }
                }
            }
        });
    }

    private void describeChoices() {
        int selected = WheelBoot.choices(this);
        feedback = selected == WheelRequest.CLIMATE ? "Левый ролик · климат"
                : selected == WheelRequest.STAR ? "Избранное · экран" : "Избранное · экран, левый ролик · климат";
    }

    private void enableActions() {
        if (!watching) {
            registerReceiver(screen, new android.content.IntentFilter(Intent.ACTION_SCREEN_ON),
                    RECEIVER_NOT_EXPORTED);
            watching = true;
        }
        nextBind = SystemClock.uptimeMillis() + 8000;
        BadgeLink.start();
        controls = true;
        actions.enable(true);
        warmup.schedule();
        describeChoices();
    }

    private boolean readerPaused;
    private void startReader() {
        if (stopped) return;
        readerPaused = WheelHost.EMBEDDED && controls && (WheelBoot.choices(this) & WheelRequest.CLIMATE) == 0;
        if (readerPaused) return;
        receiving = false;
        int token = ++generation;
        detector.restartStream();
        connectingSince = SystemClock.elapsedRealtime();
        phase = "Подключение к журналу";
        new Thread(() -> observe(token), "q05-roller-log").start();
    }

    private void finish(String message) {
        if (active != this || stopped) return;
        reason = message;
        stopSelf();
    }

    private void observe(int token) {
        Process opened = null;
        String result = "Чтение прервано";
        boolean access = false, ready = false, direct = false;
        try {
            direct = !useRoot && new File(RollerStream.FILE).canRead();
            Process job = new ProcessBuilder(direct ? "/system/bin/sh" : "su", "-c", RollerStream.COMMAND)
                    .redirectErrorStream(true).start();
            opened = job;
            if (stopped || token != generation) return;
            process = job;
            new Thread(() -> {
                try (OutputStream out = job.getOutputStream()) {
                    while (!stopped && generation == token && job.isAlive()) {
                        out.write(10);
                        out.flush();
                        Thread.sleep(1000);
                    }
                } catch (IOException | InterruptedException ignored) {}
            }, "q05-roller-watch").start();
            try (BufferedReader reader = new BufferedReader(new InputStreamReader(
                    job.getInputStream(), StandardCharsets.UTF_8))) {
                String line;
                while (!stopped && token == generation && (line = reader.readLine()) != null) {
                    if (token != generation || stopped) break;
                    if ("Q05_ACCESS".equals(line)) {
                        access = true;
                    } else if ("Q05_READY".equals(line)) {
                        connectingSince = 0;
                        readerIssue = "";
                        phase = "Слушаю журнал";
                        ready = true;
                    } else if ("Q05_ROTATED".equals(line)) {
                        result = "Журнал сменился · запусти заново";
                        break;
                    } else if (ready) {
                        lastLine = SystemClock.elapsedRealtime();
                        if (!receiving) receiving = true;
                        synchronized (detector) {
                            if (token != generation || stopped) break;
                            detector.line(line, SystemClock.uptimeMillis());
                        }
                    }
                }
                if (!ready) result = "Нет доступа к vehiclelog · проверь Magisk";
            }
        } catch (IOException e) {
            result = "Не удалось прочитать vehiclelog";
        } finally {
            closeReader(opened);
            String message = result;
            boolean fallback = direct && !ready;
            String issue = !access ? "Разрешите «Q05 Виджеты» в Magisk · повторить"
                    : !ready ? "Журнал ролика недоступен · повторить" : "Связь с роликом прервана · повторить";
            handler.post(() -> {
                if (generation != token || stopped) return;
                connectingSince = 0;
                if (fallback) {
                    useRoot = true;
                    startReader();
                    return;
                }
                readerIssue = issue;
                if (controls) {
                    receiving = false;
                    phase = message + " · повтор через 5 с";
                    handler.postDelayed(retryReader, 5000);
                } else finish(message);
            });
        }
    }

    private static void closeReader(Process p) {
        if (p == null) return;
        try {
            p.getOutputStream().close();
            if (!p.waitFor(2, TimeUnit.SECONDS)) p.destroyForcibly();
        } catch (IOException | InterruptedException e) { p.destroy(); }
    }

    @Override public void onDestroy() {
        if (active == this) saveRecent.run();
        history(this, "destroy " + health());
        stopped = true;
        BadgeLink.stop();
        if (watching) unregisterReceiver(screen);
        ClusterBadge.hide();
        warmup.stop();
        actions.enable(false);
        handler.removeCallbacksAndMessages(null);
        if (input != null) input.close();
        if (active == this) {
            long now = SystemClock.uptimeMillis();
            state = reason + "\n" + detector.summary(now, true);
            saved = detector.report(now, true) + status() + " · " + reason + "\n";
            active = null;
        }
        new Thread(() -> closeReader(process), "q05-roller-stop").start();
        super.onDestroy();
    }

    @Override public IBinder onBind(Intent intent) { return null; }
}
