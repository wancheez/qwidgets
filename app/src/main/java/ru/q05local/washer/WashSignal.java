package ru.q05local.washer;

/** 0x387 route 17, time from TBox. Never start from a level at connection. */
final class WashSignal {
    // In capture 44, the wash bit followed motion by 0, 491 or 590 ms.
    static final int START_MS=650;
    private int previous=-1;
    private long motion=-1,last=-1;
    private boolean accepted;
    int rises,blocked;

    int frame(long ms,int code){
        if(ms<last || code<0 || code>7)throw new IllegalArgumentException();
        last=ms;
        int wiper=code&3;
        // Only a known stopped state may open a new start window.
        if(wiper!=1 || previous<0)motion=-1;
        else if(previous==0)motion=ms;
        if((code&4)==0)accepted=false;
        else if(previous>=0 && (previous&4)==0){
            accepted=previous==0 && wiper==0 ||
                wiper==1 && motion>=0 && ms-motion<=START_MS;
            if(accepted)rises++;else blocked++;
            motion=-1;
        }
        previous=code;
        // A rejected high must stay rejected even when the wipers subsequently stop.
        return wiper | (accepted?4:0);
    }
}
