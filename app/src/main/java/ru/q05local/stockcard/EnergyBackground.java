package ru.q05local.stockcard;

import android.content.Context;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteOpenHelper;
import android.os.Bundle;
import android.os.Handler;
import java.lang.reflect.*;
import java.util.List;
import java.util.concurrent.ExecutorService;
import static ru.q05local.stockcard.EnergyContract.field;

/** Confined to EnergySource's handler. Never attach a window or change overlay preferences. */
final class EnergyBackground {
    private Object reader;
    private Method poll, close;
    private long retry;
    private final Runnable idle=this::release;

    private static Method method(Class<?> type,String name,Class<?> result,Class<?>... args)
            throws ReflectiveOperationException {
        Method m=type.getDeclaredMethod(name,args);
        if(m.getReturnType()!=result) throw new NoSuchMethodException(name);
        m.setAccessible(true);
        return m;
    }

    static Object open(Context context, Class<?> panel) throws ReflectiveOperationException {
        EnergyContract.parser(panel);
        Class<?> type=panel.getDeclaredField("p").getType();
        Class<?> slot=type.getDeclaredField("f").getType();
        if(type.getDeclaredField("h").getType()!=slot || slot.getDeclaredField("e").getType()!=long.class
                || slot.getDeclaredField("f").getType()!=double.class
                || type.getDeclaredField("d").getType()!=boolean.class
                || !ExecutorService.class.isAssignableFrom(type.getDeclaredField("b").getType()))
            throw new NoSuchFieldException();
        method(type,"a",double.class,long.class);
        method(type.getDeclaredField("a").getType(),"f",void.class);
        Constructor<?> ctor=type.getDeclaredConstructor(Context.class);
        ctor.setAccessible(true);
        return ctor.newInstance(context.getApplicationContext());
    }

    void request(Context app,Class<?> panel,Handler handler,long now,Bundle data) {
        if(now<retry) return;
        try {
            if(reader==null) {
                reader=open(app,panel);
                poll=method(reader.getClass(),"a",double.class,long.class);
                close=method(reader.getClass().getDeclaredField("a").getType(),"f",void.class);
            }
            handler.removeCallbacks(idle);
            handler.postDelayed(idle,10000);
            // The original method queues a bounded asynchronous refresh and returns cached power.
            poll.invoke(reader,now);
            double power=EnergyContract.live(reader,"f",now,15000);
            double temp=EnergyContract.live(reader,"h",now,60000);
            if(Math.abs(power)<=500) data.putDouble("livePower",power);
            if(temp>=-60 && temp<=100) data.putDouble("liveTemp",temp);
        } catch(Exception | LinkageError unavailable) {
            retry=now+60000;
            release();
        }
    }

    void release() {
        Object current=reader;
        if(current==null) return;
        reader=null;
        try {
            synchronized(current) {
                ExecutorService executor=(ExecutorService)field(current,"b");
                try {
                    Field stopped=current.getClass().getDeclaredField("d");
                    stopped.setAccessible(true);
                    stopped.setBoolean(current,true);
                    Object transport=field(current,"a");
                    Method disconnect=close;
                    executor.execute(()->{
                        try { disconnect.invoke(transport); } catch(Exception | LinkageError ignored) {}
                    });
                } finally { executor.shutdown(); }
            }
        } catch(Exception | LinkageError ignored) {}
    }

    static double dailyRate(double wh,double covered,double km) {
        if(!Double.isFinite(wh) || !Double.isFinite(covered) || !Double.isFinite(km)
                || covered<0.5 || km<=0 || covered+1e-9<km*0.9
                || covered>Math.max(km+0.05,km/0.9)+1e-9) return Double.NaN;
        return wh/covered/10;
    }

    static Bundle totals(SQLiteOpenHelper db,long epoch,boolean dailyRate,boolean dailyKm) {
        Bundle result=new Bundle();
        result.putBoolean("dailyRate",dailyRate);
        result.putBoolean("dailyKm",dailyKm);
        Class<?> type=db.getClass();
        if(!dailyRate || !dailyKm) try {
            List<?> trips=(List<?>)method(type,"h0",java.util.ArrayList.class,long.class,long.class,long.class)
                    .invoke(db,epoch-120,epoch+1,epoch);
            if(!trips.isEmpty()) {
                Object trip=trips.get(0);
                long end=(long)field(trip,"b");
                if(!(boolean)field(trip,"x") && end<=epoch && end>=epoch-120) {
                    if(!dailyKm) put(result,"distance",(double)field(trip,"c"));
                    if(!dailyRate) put(result,"consumption",(double)method(trip.getClass(),"a",double.class).invoke(trip));
                }
            }
        } catch(Exception | LinkageError ignored) {}
        if(dailyRate || dailyKm) try {
            long start=(long)method(type,"n0",long.class,long.class).invoke(null,epoch);
            List<?> rows=(List<?>)method(type,"E",java.util.ArrayList.class,long.class,long.class)
                    .invoke(db,start,epoch+1);
            Method sum=type.getDeclaredMethod("F",List.class);
            sum.setAccessible(true);
            Object totals=sum.invoke(null,rows);
            double km=(double)field(totals,"a");
            if(dailyKm && (int)field(totals,"d")>0) put(result,"distance",km);
            if(dailyRate) {
                double wh=0,covered=0;
                for(Object row:rows) {
                    double distance=(double)field(row,"o"), energy=(double)field(row,"q");
                    if((double)field(row,"r")>0 && Double.isFinite(distance) && distance>=0 && Double.isFinite(energy)) {
                        wh+=energy;
                        covered+=distance;
                    }
                }
                put(result,"consumption",dailyRate(wh,covered,km));
            }
        } catch(Exception | LinkageError ignored) {}
        return result;
    }

    static final String TRIP_SQL = "SELECT km,matched_km,matched_net FROM (SELECT * FROM trip WHERE demo=0 AND t<=? ORDER BY t DESC LIMIT 1) WHERE end BETWEEN ? AND ? AND stopped=0";

    static void fillTrip(Context app,long epoch,Bundle out) {
        boolean distance=!out.getBoolean("dailyKm") && !out.containsKey("distance");
        boolean rate=!out.getBoolean("dailyRate") && !out.containsKey("consumption");
        if (!distance && !rate) return;
        String end=Long.toString(epoch);
        try (SQLiteDatabase db=SQLiteDatabase.openDatabase(app.getDatabasePath("energy.db").getPath(),
                     null,SQLiteDatabase.OPEN_READONLY,ignored->{});
             Cursor row=db.rawQuery(TRIP_SQL,new String[]{end,Long.toString(epoch-120),end})) {
            if (!row.moveToFirst() || row.isNull(0)) return;
            double km=row.getDouble(0);
            if (distance) put(out,"distance",km);
            if (rate && !row.isNull(1) && !row.isNull(2))
                put(out,"consumption",dailyRate(row.getDouble(2),row.getDouble(1),km));
        } catch (RuntimeException unavailable) { /* Missing schema or locked database. */ }
    }

    private static void put(Bundle b,String key,double value) {
        if(Double.isFinite(value) && (!key.equals("distance") || value>=0))
            b.putString(key,String.format(java.util.Locale.ROOT,"%.1f",value).replace('.',',').replace('-','−'));
    }
}
