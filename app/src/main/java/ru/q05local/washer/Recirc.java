package ru.q05local.washer;

/** One guarded cycle. The standalone trial remains park-only. Times are monotonic milliseconds relative to the wet cue. */
final class Recirc {
    static final int INNER=1, OUTSIDE=2, AUTO=3;
    final int delay;
    private boolean bitTrial;
    int bitStep(long t,boolean enabled,int gear,int power,int defrost,int air,int climateAuto,int mode,boolean wet){
        bitTrial=true;
        return step(t,enabled,gear,power,defrost,air,climateAuto,mode,wet?1:0);
    }
    static final int ENABLE_CLIMATE_AUTO=4;
    int original, originalClimate, originalAir;
    boolean autoDropped, requestedAuto, directAuto, autoSeen, outsideSeen;
    int pollDelay(long t) {
        if(done)return 0;
        if(bitTrial)return 55;
        if(restoring || (original!=0 && !owned))return 65;
        if(owned && expiry-t<=250)return (int)Math.max(1,Math.min(65,expiry-t));
        if(t>=0 && t<=7000 && !consumed)return 80;
        return 200;
    }
    long expiry, ackBy, high=-1, last=-1;
    boolean armed, consumed, owned, restoring, done;
    String result="waiting";
    private final boolean driving;
    static boolean validDrivingDuration(int seconds) {
        return seconds==15 || seconds==30 || seconds==45 || seconds==60;
    }

    Recirc(int seconds) { this(seconds, false); }
    Recirc(int seconds, boolean driving) {
        this.driving=driving;
        if(driving ? !validDrivingDuration(seconds) : seconds!=5 && seconds!=10 && seconds!=15) throw new IllegalArgumentException();
        delay=seconds*1000;
    }
    void end(String reason){done=true;result=reason;}
    int step(long t, boolean enabled, int gear,int power,int defrost,int air,int climateAuto,int mode,int wiper) {
        if(done)return 0;
        boolean gap=last!=-1 && (t-last>800 || t<last);
        last=t;
        boolean mixed=air>=5 && air<=7;
        boolean direct=air>=1 && air<=3;
        // VirtualCarSensorFunction.CurrentGear on B216. No new cycles in R/N.
        boolean permitted=gear==4 || (driving && gear==8);
        // A shift through N/R must not leave our intake setting latched.
        if (driving && original!=0 && (gear==1 || gear==2)) {
            permitted=true;
            enabled=false;
        }
        boolean safe=permitted && power==2 && defrost==1 && (direct || mixed);
        boolean known=climateAuto==1 || climateAuto==2;
        boolean allowStart=safe && known && (direct || climateAuto==2);
        if(original!=0){
            if(gap || !known || !permitted || power!=2 || defrost!=1 || mode<1 || mode>3){
                end("guard_changed");return 0;
            }
            if(restoring){
                // Only confirm success after BOTH properties match the snapshot.
                if(mode==original && climateAuto==originalClimate){end("restored");return 0;}
                if(directAuto){
                    if(mode!=INNER && mode!=original){end("override");return 0;}
                    if((autoSeen && climateAuto!=2) || (outsideSeen && mode!=OUTSIDE)){
                        end("override");return 0;
                    }
                    autoSeen |= climateAuto==2;
                    outsideSeen |= mode==OUTSIDE;
                    if(t<ackBy)return 0;
                    // Only fall back if neither property responded and our
                    // last observed state is still intact. Never fight AUTO.
                    if(mode!=INNER || climateAuto!=1 || !safe || air!=originalAir){
                        end("restore_unconfirmed");return 0;
                    }
                    directAuto=false;
                    ackBy=t+1500;
                    return original;
                }
                if(t>=ackBy){end("restore_unconfirmed");return 0;}
                if(mode!=original && mode!=INNER){end("override");return 0;}
                if(!requestedAuto && mode==original && autoDropped && climateAuto==1
                        && safe && air==originalAir){
                    requestedAuto=true;
                    ackBy=t+1800;
                    return ENABLE_CLIMATE_AUTO;
                }
                return 0;
            }
            if(!safe){end("guard_changed");return 0;}
            // The B216 drops AUTO upon entering recirculation. A subsequent
            // transition back to AUTO belongs to the driver, even if the
            // intake reading has not caught up yet.
            if(climateAuto==2 && (autoDropped || originalClimate==1)){
                end("override");return 0;
            }
            if(originalClimate==2 && climateAuto==1){
                if(!autoDropped && t>ackBy){end("override");return 0;}
                autoDropped=true;
            }
            if(mode!=INNER){
                if(owned || mode!=original)end("override");
                else if(t>=ackBy)end("inner_unconfirmed");
                return 0;
            }
            if(!owned){owned=true;expiry=t+delay;}
            result="inner_confirmed";
            // A merged series can have no intermediate release. Hold throughout,
            // then count the full selected interval from the last falling edge.
            if(bitTrial && enabled && (wiper==1 || consumed)){
                expiry=t+delay;
                consumed=wiper==1;
            }
            if(!enabled || t>=expiry){
                restoring=true;
                if(autoDropped && original==OUTSIDE && air==originalAir && enabled){
                    directAuto=true;
                    ackBy=t+1500;
                    return ENABLE_CLIMATE_AUTO;
                }
                ackBy=t+1500;
                return original;
            }
        } else if(t>7000 || !enabled && t>=0){end("no_trigger");return 0;}
        if(bitTrial){
            if(original!=0 || t<0 || !enabled || wiper!=1)return 0;
            if(!allowStart || gap){end("guard_changed");return 0;}
            consumed=true;
        }else{
        if(gap || (!allowStart && !owned) || (wiper!=0 && wiper!=1)){
            armed=false; high=-1; return 0;
        }
        if(wiper==0){
            armed=true; consumed=false; high=-1; return 0;
        }
        if(t<0 || t>7000 || !armed || consumed){armed=false;return 0;}
        if(high<0)high=t;
        if(t-high<2200)return 0;
        consumed=true;
        if(owned){expiry=t+delay;return 0;}
        }
        if(mode!=OUTSIDE && mode!=AUTO){end("already_inner_or_unknown");return 0;}
        original=mode;
        originalClimate=climateAuto;
        originalAir=air;
        expiry=t+delay;
        ackBy=t+1500;
        result="inner_requested";
        return INNER;
    }
}
