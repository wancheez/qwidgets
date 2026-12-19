package ru.q05local.stockcard;

import java.lang.reflect.*;

/** Match the data model without initializing candidates or calling unknown getters. */
final class EnergyContract {
    static boolean sample(Class<?> type) {
        try {
            Field slot=type.getDeclaredField("l");
            Class<?> s=slot.getType();
            s.getDeclaredConstructor(double.class,long.class,long.class,long.class,boolean.class);
            return Modifier.isStatic(slot.getModifiers()) && s.getDeclaredField("a").getType()==double.class
                    && s.getDeclaredField("b").getType()==long.class && s.getDeclaredField("c").getType()==long.class
                    && type.getDeclaredField("c").getType()==long.class
                    && type.getDeclaredField("j").getType()==boolean.class
                    && type.getDeclaredField("k").getType()==boolean.class;
        } catch (ReflectiveOperationException | LinkageError e) { return false; }
    }

    static boolean panel(Class<?> type) {
        try {
            Class<?> v=type.getDeclaredField("f").getType();
            return v.getDeclaredField("P").getType()==Double.class
                    && v.getDeclaredField("Q").getType()==Double.class
                    && v.getDeclaredField("A").getType()==String.class
                    && type.getDeclaredMethod("q").getReturnType()==void.class
                    && !Modifier.isStatic(type.getDeclaredMethod("q").getModifiers());
        } catch (ReflectiveOperationException | LinkageError e) { return false; }
    }

    static Object field(Object target, String name) throws ReflectiveOperationException {
        Class<?> type = target instanceof Class ? (Class<?>)target : target.getClass();
        Field f = type.getDeclaredField(name);
        f.setAccessible(true);
        return f.get(target);
    }

    // Same lock, session gates and time window as Energy's own SOC getter.
    static Object current(Class<?> type,long now) throws ReflectiveOperationException {
        synchronized(type) {
            if (!(boolean)field(type,"j") || !(boolean)field(type,"k") || now >= (long)field(type,"c")) return null;
            Object s=field(type,"l");
            if (s==null) return null;
            long time=(long)field(s,"c");
            double soc=(double)field(s,"a");
            return time<=now && time>=now-15000 && soc>=0 && soc<=100 ? s : null;
        }
    }

    static double live(Object cache,String key,long now,long ttl) {
        try {
            synchronized(cache) {
                Object value=field(cache,key);
                if ((long)field(value,"a")!=ttl) return Double.NaN;
                long end=(long)field(value,"e");
                return end>now && end-now<=ttl ? (double)field(value,"f") : Double.NaN;
            }
        } catch (Exception | LinkageError e) { return Double.NaN; }
    }

    // CaptureService and the battery tab both parse this model, even without a window.
    static Method parser(Class<?> panel) throws ReflectiveOperationException {
        Class<?> reader=panel.getDeclaredField("p").getType().getDeclaredField("a").getType();
        for (Method m:reader.getDeclaredMethods()) {
            Class<?>[] args=m.getParameterTypes();
            if (!Modifier.isStatic(m.getModifiers()) || m.getReturnType()!=void.class
                    || args.length!=2 || args[0]!=String.class) continue;
            try {
                Class<?> model=args[1];
                if (model.getDeclaredField("o").getType()==java.time.LocalDateTime.class
                        && model.getDeclaredField("q").getType()==java.time.LocalDateTime.class
                        && model.getDeclaredField("p").getType()==long.class
                        && model.getDeclaredField("r").getType()==long.class
                        && model.getDeclaredField("c").getType()==double.class
                        && model.getDeclaredField("i").getType()==double.class) return m;
            } catch (NoSuchFieldException ignored) {}
        }
        throw new NoSuchMethodException();
    }

    static final class Reading {
        private long at,expires;
        private java.time.LocalDateTime stamp;
        private String token;
        private double value;
        synchronized void accept(Object model,boolean power,long now) {
            try {
                long ttl=power?15000:60000;
                long age=(long)field(model,power?"p":"r");
                double next=(double)field(model,power?"i":"c");
                java.time.LocalDateTime time=(java.time.LocalDateTime)field(model,power?"o":"q");
                String id=(String)field(model,power?"w":"x");
                if (time==null || age<0 || age>=ttl || !Double.isFinite(next)
                        || (power ? Math.abs(next)>500 : next< -60 || next>100)) return;
                boolean same=id!=null ? id.equals(token) : time.equals(stamp);
                if (!same && (id!=null ? now-age<at : stamp!=null && time.isBefore(stamp))) return;
                if (!same) at=now-age;
                expires=Math.min(same?expires:Long.MAX_VALUE,now-age+ttl);
                stamp=time;
                token=id;
                value=next;
            } catch (Exception | LinkageError ignored) {}
        }
        synchronized double get(long now) { return now>=at && now<expires ? value : Double.NaN; }
    }
}
