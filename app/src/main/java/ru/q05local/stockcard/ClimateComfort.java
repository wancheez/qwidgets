package ru.q05local.stockcard;

import static ru.q05local.stockcard.ClimatePreset.*;

final class ClimateComfort {
    private final Class<?> api,seat;
    private final Object manager;
    private static final String[] MODES={"OUTSIDE_LOOP","INNER_LOOP","AUTO_LOOP"};

    ClimateComfort(Class<?> api,Object manager,Class<?> seat) {
        this.api=api;
        this.manager=manager;
        this.seat=seat;
    }

    private Object position(boolean passenger) throws Exception {
        return seat.getField(passenger?"DEPUTY":"MAIN").get(null);
    }

    private int level(boolean passenger) throws Exception {
        Object pos=position(passenger);
        int heat=(int)api.getMethod("getSeatHeatLevel",seat).invoke(manager,pos);
        int vent=(int)api.getMethod("getSeatVentLevel",seat).invoke(manager,pos);
        return heat<0 || heat>3 || vent<0 || vent>3 || heat*vent!=0 ? NONE : heat-vent;
    }

    private int mode() throws Exception {
        String name=((Enum<?>)api.getMethod("getRecycleMode").invoke(manager)).name();
        for(int i=0;i<MODES.length;i++) if(MODES[i].equals(name)) return i;
        return NONE;
    }

    private Class<?> window() throws Exception {
        return seat.getClassLoader().loadClass(seat.getName().replace("$Seat","$Window"));
    }

    private int rear() throws Exception {
        Class<?> w=window();
        return (boolean)api.getMethod("isWindowDefrosterOpen",w).invoke(manager,w.getField("BACK").get(null))?1:0;
    }

    ClimatePreset read(ClimatePreset p,int mask) {
        int d=NONE,s=NONE,l=NONE,r=NONE;
        try { if((mask&DRIVER)!=0) d=level(false); } catch(Exception | LinkageError ignored) {}
        try { if((mask&PASSENGER)!=0) s=level(true); } catch(Exception | LinkageError ignored) {}
        try { if((mask&LOOP)!=0) l=mode(); } catch(Exception | LinkageError ignored) {}
        try { if((mask&REAR)!=0) r=rear(); } catch(Exception | LinkageError ignored) {}
        return new ClimatePreset(p.temperature,p.direction,p.speed,p.ac,d,s,l,r);
    }

    void apply(ClimateApply.Step step,ClimatePreset p) throws Exception {
        switch(step) {
            case DRIVER: case PASSENGER:
                boolean passenger=step==ClimateApply.Step.PASSENGER;
                int actual=level(passenger), goal=passenger?p.passenger:p.driver;
                if(actual==NONE || goal==NONE || actual==goal) return;
                // Confirm OFF before energizing the opposite system.
                boolean clear=actual*goal<0 || goal==0;
                boolean heat=(clear?actual:goal)>0;
                api.getMethod(heat?"setSeatHeatLevel":"setSeatVentLevel",seat,int.class)
                        .invoke(manager,position(passenger),clear?0:Math.abs(goal));
                break;
            case LOOP:
                int current=mode();
                if(p.loop==NONE || current==NONE || current==p.loop) return;
                Class<?> type=api.getMethod("getRecycleMode").getReturnType();
                api.getMethod("setRecycleMode",type).invoke(manager,type.getField(MODES[p.loop]).get(null));
                break;
            case REAR:
                if(p.rear==NONE || rear()==p.rear) return;
                Class<?> w=window();
                api.getMethod("setWindowDefroster",w,int.class).invoke(manager,w.getField("BACK").get(null),3);
                break;
            default: throw new IllegalArgumentException();
        }
    }
}
