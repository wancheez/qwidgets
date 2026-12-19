package ru.q05local.washer;

import android.app.*;
import android.content.*;
import android.os.*;
import java.io.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicLong;

/** Independent of wheel choices. Never runs the parked probe or exports a control endpoint. */
public final class WasherService extends Service {
    private static final String CHANNEL="washer";
    private static final ExecutorService IO=Executors.newSingleThreadExecutor();
    private static volatile String state="Служба не запущена";
    private static volatile long lastFrame;
    private static volatile long washUntil;
    static boolean loopAvailable() { return SystemClock.elapsedRealtime()>=washUntil; }
    private volatile boolean stopped;
    private boolean started;
    private Future<?> job;

    static SharedPreferences prefs(Context c) { return c.getSharedPreferences("washer",0); }
    private static boolean supported(Context c) {
        String firmware="SWC.1371.RB216000004";
        return (firmware.equals(Build.DISPLAY) || firmware.equals(Build.ID) || firmware.equals(Build.VERSION.INCREMENTAL))
                && "B216".equals(Build.MODEL) && Build.VERSION.SDK_INT==34
                && android.os.Process.myUserHandle().equals(UserHandle.getUserHandleForUid(0))
                && c.getSharedPreferences("wheel",0).getBoolean("integrated",false);
    }
    static int seconds(SharedPreferences p) {
        int seconds=p.getInt("seconds",15);
        return Recirc.validDrivingDuration(seconds) ? seconds : 15;
    }
    static String issue() {
        if (lastFrame!=0 && SystemClock.elapsedRealtime()-lastFrame>800) return "Нет свежего сигнала TBox";
        switch (state) {
            case "Сигнал есть · P и D": case "Исходный режим восстановлен":
            case "Ручное управление": case "Режим без изменений":
            case "Блокировка климата или передачи": return "";
            default: return "Омыватель · "+state;
        }
    }
    static void ensure(Context c) {
        if (!supported(c) || !prefs(c).getBoolean("enabled",false)) return;
        try { c.startForegroundService(new Intent(c,WasherService.class)); }
        catch (RuntimeException e) { state="Запуск службы недоступен"; }
    }
    public static final class Boot extends BroadcastReceiver {
        @Override public void onReceive(Context c,Intent intent) { ensure(c); }
    }
    @Override public IBinder onBind(Intent intent) { return null; }
    @Override public int onStartCommand(Intent intent,int flags,int id) {
        if (!supported(this) || !prefs(this).getBoolean("enabled",false)) {
            stopSelf(); return START_NOT_STICKY;
        }
        getSystemService(NotificationManager.class).createNotificationChannel(
                new NotificationChannel(CHANNEL,"Омыватель",NotificationManager.IMPORTANCE_LOW));
        startForeground(387,new Notification.Builder(this,CHANNEL)
                .setSmallIcon(android.R.drawable.ic_menu_rotate)
                .setContentTitle("Q05 · Рециркуляция при омывании")
                .setContentText("Состояние в «Комфорт» → «Настройки»").setOngoing(true).build());
        if (!started) { started=true; job=IO.submit(this::run); }
        return START_STICKY;
    }
    @Override public void onDestroy() {
        stopped=true;
        if (job!=null) job.cancel(true);
        super.onDestroy();
    }
    private boolean enabled() { return !stopped && prefs(this).getBoolean("enabled",false); }

    private void run() {
        int pause=2;
        while (enabled()) {
            state="Подключение к TBox…";
            try (DirectTbox box=new DirectTbox()) {
                box.bindHeadUnit();
                box.connect(prefs(this).getString("pin",""));
                if (!enabled()) break;
                monitor(box);
            } catch (DirectTbox.Trust first) {
                // Trust on first use, only on the dedicated HU-to-TBox link.
                // Reconnect with strict verification before starting any subscription.
                SharedPreferences p=prefs(this);
                if (enabled() && p.getString("pin","").isEmpty()
                        && p.edit().putString("pin",first.pin).commit()) continue;
                state="Не удалось сохранить ключ TBox";
            } catch (Exception | LinkageError e) {
                if ("changed".equals(e.getMessage())) {
                    state="Ключ TBox изменился · отказ";
                    stopSelf(); return;
                }
                if (!stopped) state=e instanceof Startup ? e.getMessage() : "Нет связи с TBox · повторю";
            } finally {
                if (lastFrame!=0) pause=2;
                lastFrame=0;
            }
            if (!enabled()) break;
            try { Thread.sleep(pause*1000L); } catch (InterruptedException done) { break; }
            pause=Math.min(60,pause*2);
        }
    }

    private static final class Startup extends IOException {
        Startup(String message) { super(message); }
    }

    private void monitor(DirectTbox box) throws Exception {
        state="Подключение к VehicleCenter…";
        // Warm the same host as the native card after boot, even when HOME is hidden.
        try (ContentProviderClient ignored=getContentResolver().acquireUnstableContentProviderClient(
                "com.wt.vehiclecenter.androidx-startup")) {
            // The provider can be private. A running host still accepts the signed broadcast.
        } catch (RuntimeException ignored) {}
        try (ParcelFileDescriptor fd=WasherBridge.open(this);
             DataOutputStream pipe=new DataOutputStream(new ParcelFileDescriptor.AutoCloseOutputStream(fd.dup()));
             BufferedReader feedback=new BufferedReader(new InputStreamReader(new ParcelFileDescriptor.AutoCloseInputStream(fd)));
             InputStream script=getAssets().open("listen.py")) {
            long until=SystemClock.elapsedRealtime()+12000;
            boolean connected=false;
            while (enabled() && SystemClock.elapsedRealtime()<until) {
                if (!feedback.ready()) { Thread.sleep(100); continue; }
                String line=feedback.readLine();
                if ("connected".equals(line)) { connected=true; break; }
                if ("gear".equals(line)) throw new Startup("Нет данных о передаче");
                if ("mode".equals(line)) throw new Startup("Нет данных о рециркуляции");
                throw new Startup("VirtualCar недоступен");
            }
            if (!connected) throw new Startup("VehicleCenter не ответил");
            state="Жду сигнал 0x387";
            long start=SystemClock.elapsedRealtime();
            AtomicLong offset=new AtomicLong(Long.MAX_VALUE);
            Tbox387 stream=new Tbox387((ms,wet)->{
                long now=SystemClock.elapsedRealtime();
                long first=offset.accumulateAndGet(now-ms,Math::min);
                if (!enabled() || now-ms-first>500 || now-ms<start-500 || (lastFrame!=0 && now-lastFrame>=800))
                    throw new IOException("stale");
                int duration=seconds(prefs(this));
                // Protect the temporary intake mode through restoration, even after disconnect.
                if (wet) washUntil=Math.max(washUntil,now+duration*1000L+3500);
                pipe.writeLong(now);
                pipe.writeByte(duration);
                pipe.writeBoolean(wet);
                pipe.flush();
                lastFrame=now;
            });
            Thread receiver=new Thread(()->{
                try { box.monitor(script,stream); } catch (Exception ignored) { }
            },"Q05-WashSignal");
            receiver.start();
            while (enabled() && receiver.isAlive()) {
                long frame=lastFrame;
                if (frame==0 ? SystemClock.elapsedRealtime()-start>8000 : SystemClock.elapsedRealtime()-frame>800) break;
                if (stream.hasSignal && state.equals("Жду сигнал 0x387")) state="Сигнал есть · P и D";
                if (feedback.ready()) {
                    String result=feedback.readLine();
                    if (result==null) break;
                    state="restored".equals(result)?"Исходный режим восстановлен":
                            "override".equals(result)?"Ручное управление":
                            "guard_changed".equals(result)?"Блокировка климата или передачи":
                            "already_inner_or_unknown".equals(result)?"Режим без изменений":"Проверьте климат";
                }
                Thread.sleep(100);
            }
            receiver.interrupt();
            if (enabled()) state=lastFrame==0 ? "Нет данных от TBox" :
                    SystemClock.elapsedRealtime()-lastFrame>=800 ? "Поток TBox остановился" :
                    "Канал TBox или VehicleCenter закрыт";
        }
    }
}
