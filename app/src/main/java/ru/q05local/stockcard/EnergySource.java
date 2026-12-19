package ru.q05local.stockcard;

import android.app.Application;
import android.content.*;
import android.database.Cursor;
import android.database.sqlite.*;
import android.os.*;
import de.robv.android.xposed.*;
import de.robv.android.xposed.callbacks.XC_LoadPackage;
import java.lang.reflect.*;
import java.util.concurrent.atomic.AtomicLong;

import static ru.q05local.stockcard.EnergyContract.field;

/** Energy. Runs inside the Energy process, on demand. */
final class EnergySource extends BroadcastReceiver {
    static final String PACKAGE = "dev.q05.energy";
    static final String ACTION = "ru.q05local.stockcard.ENERGY_SNAPSHOT";
    // Published from Energy's UI thread, consumed by the broadcast thread.
    private static volatile Bundle overlay;
    private Object cache;
    private long clock, loaded;
    private Bundle history;
    private long readAt, totalsAt;
    private Bundle totals;
    private Handler handler;
    private final EnergyRecovery recovery=new EnergyRecovery();
    private final EnergyBackground background=new EnergyBackground();

    static void install(XC_LoadPackage.LoadPackageParam load) {
        if (!PACKAGE.equals(load.processName)) return;
        XposedHelpers.findAndHookMethod(Application.class, "attach", Context.class, new XC_MethodHook() {
            @Override protected void afterHookedMethod(MethodHookParam param) {
                Application app = (Application)param.thisObject;
                if (!PACKAGE.equals(app.getPackageName())) return;

                HandlerThread thread = new HandlerThread("Q05EnergyReader");
                thread.start();
                EnergySource reader=new EnergySource();
                reader.handler=new Handler(thread.getLooper());
                reader.handler.post(() -> reader.discover(app));
                app.registerReceiver(reader, new IntentFilter(ACTION),
                        NativeSurfaceHost.PERMISSION, reader.handler, Context.RECEIVER_EXPORTED);
            }
        });
    }

    private final EnergyContract.Reading powerReading=new EnergyContract.Reading(), temperatureReading=new EnergyContract.Reading();
    private Class<?> source, panel, database;
    private void inspect(ClassLoader loader,String name) {
        try {
            Class<?> type=loader.loadClass(name);
            if (source==null && EnergyContract.sample(type)) source=type;
            if (panel==null && EnergyContract.panel(type)) panel=type;
            if (database==null && SQLiteOpenHelper.class.isAssignableFrom(type)
                    && type.getDeclaredField("a").getType()==AtomicLong.class) {
                Class<?> result=type.getDeclaredMethod("L",long.class).getReturnType();
                result.getDeclaredMethod("c",double.class,long.class);
                result.getDeclaredMethod("d",long.class,long.class);
                result.getDeclaredMethod("b",long.class,long.class);
                database=type;
            }
        } catch (Exception | LinkageError ignored) {}
    }

    private void discover(Application app) {
        ClassLoader loader=app.getClassLoader();
        for (String name:new String[]{"q1","ya","r3","p1","va","p3","m1","ja","k3"})
            inspect(loader,PACKAGE+"."+name);
        if (source==null || panel==null || database==null) {
            dalvik.system.DexFile dex=null;
            try {
                dex=new dalvik.system.DexFile(app.getPackageCodePath());
                java.util.Enumeration<String> names=dex.entries();
                while (names.hasMoreElements()) {
                    String name=names.nextElement();
                    if (name.startsWith(PACKAGE+".") && name.lastIndexOf('.')==PACKAGE.length())
                        inspect(loader,name);
                }
            } catch (Exception | LinkageError ignored) {}
            finally { if (dex!=null) try { dex.close(); } catch (java.io.IOException ignored) {} }
        }
        if (panel==null) return;
        try {
            Method parser=EnergyContract.parser(panel);
            XposedHelpers.findAndHookMethod(parser.getDeclaringClass(),parser.getName(),
                    String.class,parser.getParameterTypes()[1],new XC_MethodHook() {
                @Override protected void afterHookedMethod(MethodHookParam param) {
                    if (param.hasThrowable()) return;
                    long now=SystemClock.elapsedRealtime();
                    powerReading.accept(param.args[1],true,now);
                    temperatureReading.accept(param.args[1],false,now);
                }
            });
        } catch (Exception | LinkageError ignored) {}
        try {
            Class<?> type=panel;
            XposedHelpers.findAndHookMethod(type, "q", new XC_MethodHook() {
                @Override protected void afterHookedMethod(MethodHookParam param) {
                    try {
                        Object view = field(param.thisObject, "f");
                        overlay = view == null || param.hasThrowable() ? null : snapshot(view);
                    } catch (Exception | LinkageError unavailable) { overlay = null; }
                }
            });
        } catch (Exception | LinkageError unavailable) {
            android.util.Log.w("Q05Widgets", "Energy overlay unavailable");
        }
    }

    static Bundle snapshot(Object view) throws Exception {
        Object soc = field(view, "P");
        if (!(soc instanceof Double) || !((double)soc >= 0 && (double)soc <= 100)) return null;
        Bundle b = new Bundle();
        b.putDouble("soc", (double)soc);
        Object range = field(view, "Q");
        if (range instanceof Double && (double)range>=0 && (double)range<=5000) b.putDouble("range", (double)range);
        String[] keys = {"inside", "battery", "consumption", "power", "distance"};
        for (int i=0; i<keys.length; i++) {
            String text;
            try { text=(String)field(view,String.valueOf((char)('A'+i))); }
            catch (Exception missing) { continue; }
            if (text != null && !text.isBlank() && !"—".equals(text)) b.putString(keys[i], text);
        }
        b.putBoolean("dailyRate", (boolean)field(view,"G"));
        b.putBoolean("dailyKm", (boolean)field(view,"H"));
        b.putBoolean("plugged", (boolean)field(view,"M"));
        b.putBoolean("heating", (boolean)field(view,"N"));
        b.putLong("overlayAt", SystemClock.elapsedRealtime());
        return b;
    }

    @Override public void onReceive(Context app, Intent request) {
        if (!ACTION.equals(request.getAction()) || !isOrderedBroadcast()) return;
        try {
            long now=SystemClock.elapsedRealtime();
            Bundle current=overlay;
            if (current!=null && now-current.getLong("overlayAt")>=4000) current=null;
            Object sample=source==null ? null : EnergyContract.current(source,now);
            boolean missing=sample==null && current==null;
            if (source!=null && "com.tinnove.launcher".equals(getSentFromPackage())
                    && recovery.due(now,missing)) {
                recovery.request(app.getApplicationContext(),getSentFromUid());
            }
            if (missing) { setResultCode(source==null ? 2 : 3); return; }
            double soc=sample==null ? current.getDouble("soc") : (double)field(sample,"a");
            long sampled=sample==null ? current.getLong("overlayAt") : (long)field(sample,"c");
            long id=Long.MIN_VALUE;
            long epoch=(sample==null ? System.currentTimeMillis() : (long)field(sample,"b"))/1000L;
            // Energy's optional corrected wall clock. Fall back to the sample's own Unix time.
            if (sample!=null) for (String name:new String[]{"x3","v3","q3"}) {
                try {
                    Class<?> owner=app.getClassLoader().loadClass(PACKAGE+"."+name);
                    Field slot=owner.getDeclaredField("e");
                    if (!Modifier.isStatic(slot.getModifiers()) || slot.getType().isPrimitive()
                            || slot.getType().getDeclaredField("a").getType()!=long.class) continue;
                    Object correction=field(owner,"e");
                    if (correction==null) continue;
                    long delta=(long)field(correction,"a");
                    if (Math.abs(delta+sampled-epoch*1000L)>86400000L) continue;
                    id=delta;
                    epoch=(sampled+delta)/1000L;
                    break;
                } catch (Exception | LinkageError ignored) {}
            }
            if (clock != id) { cache = null; history = null; totals=null; clock = id; }
            Bundle data = new Bundle();
            data.putDouble("soc", soc);
            data.putLong("sample", sampled);

            if (current != null && now - current.getLong("overlayAt") < 4000) {
                data.putAll(current);
            }
            if (database!=null && !data.containsKey("range")) try {
                double km = forecast(app, now, epoch, soc);
                if (km >= 0 && km <= 5000) data.putDouble("range", km);
            } catch (Exception | LinkageError failure) { cache = null; }
            try {
                if (history == null || now-readAt >= 15000) {
                    history = statistics(app, epoch);
                    readAt = now;
                }
                data.putAll(history);
                data.putLong("epoch", epoch * 1000L);
            } catch (RuntimeException failure) { history = null; }
            if (!data.containsKey("distance") || !data.containsKey("consumption")) try {
                SharedPreferences prefs=app.getSharedPreferences("range_overlay",0);
                boolean rate=data.getBoolean("dailyRate",prefs.getBoolean("daily_consumption",false));
                boolean km=data.getBoolean("dailyKm",prefs.getBoolean("daily_distance",false));
                if (totals==null || now-totalsAt>=5000 || totals.getBoolean("dailyRate")!=rate
                        || totals.getBoolean("dailyKm")!=km) {
                    Bundle fresh=new Bundle();
                    if (database!=null) try {
                        Constructor<?> ctor=database.getDeclaredConstructor(Context.class);
                        ctor.setAccessible(true);
                        try (SQLiteOpenHelper db=(SQLiteOpenHelper)ctor.newInstance(app)) {
                            fresh=EnergyBackground.totals(db,epoch,rate,km);
                        }
                    } catch (Exception | LinkageError unavailable) { /* Try the stored trip below. */ }
                    fresh.putBoolean("dailyRate",rate);
                    fresh.putBoolean("dailyKm",km);
                    EnergyBackground.fillTrip(app,epoch,fresh);
                    totals=fresh;
                    totalsAt=now;
                }
                // A partially populated stock overlay still wins for every field it supplied.
                Bundle merged=new Bundle(totals);
                merged.putAll(data);
                data=merged;
            } catch (RuntimeException unavailable) { totals=null; }
            boolean active=false;
            if (panel!=null) for (Field f:panel.getDeclaredFields()) {
                if (f.getType()!=panel || !Modifier.isStatic(f.getModifiers())) continue;
                try {
                    Object readings=field(field(panel,f.getName()),"p");
                    if (readings!=null) active=true;
                    double temp=EnergyContract.live(readings,"h",now,60000);
                    double power=EnergyContract.live(readings,"f",now,15000);
                    if (temp>=-60 && temp<=100) data.putDouble("liveTemp",temp);
                    if (Math.abs(power)<=500) data.putDouble("livePower",power);
                } catch (Exception | LinkageError ignored) {}
            }
            if (active) background.release();
            else if (panel!=null) background.request(app,panel,handler,now,data);
            double power=powerReading.get(now), temp=temperatureReading.get(now);
            if (Double.isFinite(power)) data.putDouble("livePower",power);
            if (Double.isFinite(temp)) data.putDouble("liveTemp",temp);
            setResult(1, null, data);
        } catch (Exception | LinkageError failure) { setResultCode(3); }
    }

    private double forecast(Context app, long now, long epoch, double soc) throws Exception {
        Class<?> dbType = database;
        AtomicLong revisions = (AtomicLong)field(dbType, "a");
        long rev = revisions.get();
        if (cache == null || now-loaded >= 60000 || !valid(epoch, rev)) {
            Constructor<?> ctor = dbType.getDeclaredConstructor(Context.class);
            ctor.setAccessible(true);
            try (SQLiteOpenHelper helper = (SQLiteOpenHelper)ctor.newInstance(app)) {
                cache = invoke(helper, "L", new Class[]{long.class}, epoch);
                loaded = now;
            }
        }
        if (cache == null || !valid(epoch, rev)) return Double.NaN;
        Object result = invoke(cache, "c", new Class[]{double.class,long.class}, soc, epoch);
        return rev == revisions.get() && (boolean)field(result,"a") ? (double)field(result,"c") : Double.NaN;
    }

    private boolean valid(long epoch, long rev) throws Exception {
        Class<?>[] types = {long.class,long.class};
        return (boolean)invoke(cache,"d",types,epoch,rev)
                && (boolean)invoke(cache,"b",types,field(cache,"a"),epoch);
    }

    private static Object invoke(Object target, String name, Class<?>[] types, Object... args) throws Exception {
        Class<?> type = target instanceof Class ? (Class<?>)target : target.getClass();
        Method m = type.getDeclaredMethod(name,types);
        m.setAccessible(true);
        return m.invoke(target,args);
    }

    // Energy stores Unix seconds. Card timestamps and durations use milliseconds.
    static Bundle statistics(Context app, long epoch) {
        Bundle b = new Bundle();
        String end = Long.toString(epoch);
        try (SQLiteDatabase db = SQLiteDatabase.openDatabase(app.getDatabasePath("energy.db").getPath(),
                null, SQLiteDatabase.OPEN_READONLY, ignored -> {})) {
            // Sparse signals arrive independently. Never take a future or demo sample.
            try (Cursor c = db.rawQuery("SELECT (SELECT soh FROM minute WHERE demo=0 AND t BETWEEN ? AND ?"
                    + " AND soh>0 AND soh<=100 ORDER BY t DESC LIMIT 1),"
                    + " (SELECT temp FROM minute WHERE demo=0 AND t BETWEEN ? AND ?"
                    + " AND temp BETWEEN -60 AND 100 ORDER BY t DESC LIMIT 1)",
                    new String[]{Long.toString(epoch-86400), end, Long.toString(epoch-180), end})) {
                if (c.moveToFirst()) {
                    if (!c.isNull(0)) b.putDouble("soh", c.getDouble(0));
                    if (!c.isNull(1)) b.putDouble("temp", c.getDouble(1));
                }
            }
            try (Cursor c = db.rawQuery("SELECT t,end,ongoing FROM charge WHERE demo=0 AND t<=? AND wh>0 ORDER BY t DESC LIMIT 1",
                    new String[]{end})) {
                if (!c.moveToFirst()) return b;
                long last = c.getLong(1);
                if (last <= 0 || last > epoch) return b;
                if (c.getInt(2)!=0) {
                    if (epoch-last < 180) b.putLong("charging", c.getLong(0) * 1000L);
                    return b;
                }
                b.putLong("last",last * 1000L);
            }
        }
        return b;
    }
}
