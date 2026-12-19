package ru.q05local.washer;

import android.os.SystemClock;
import java.io.*;

/** Private stream from WasherService. No intents, no arbitrary property commands. */
public final class WasherLoop {
    private volatile boolean closed;
    private volatile Sample latest;
    private static final class Sample {
        final long at;
        final boolean wet;
        final int seconds;
        final long rise;
        Sample(long at, boolean wet, int seconds, Sample previous) {
            this.at=at;
            this.wet=wet;
            this.seconds=seconds;
            rise=wet && (previous==null || !previous.wet) ? at : previous==null ? -1 : previous.rise;
        }
    }

    private void input(InputStream frames) {
        try (DataInputStream in=new DataInputStream(frames)) {
            while (true) {
                long time=in.readLong();
                int delay=in.readUnsignedByte();
                boolean wet=in.readBoolean();
                if (!Recirc.validDrivingDuration(delay)) break;
                if (latest!=null && (time<latest.at || time-latest.at>800)) break;
                latest=new Sample(time,wet,delay,latest);
            }
        } catch (IOException ignored) {
            // EOF, disabled feature or lost connection. Finish only our owned cycle.
        } finally { closed=true; }
    }

    private static long now() { return SystemClock.elapsedRealtime(); }
    private boolean fresh(Sample s) {
        long age=s==null ? -1 : now()-s.at;
        return !closed && age>=0 && age<800;
    }

    interface Port {
        int read(int id,int area) throws Exception;
        void write(int command) throws Exception;
    }

    void run(InputStream frames,PrintStream status,Port car) throws Exception {
        if (!"B216".equals(android.os.Build.MODEL) || android.os.Build.VERSION.SDK_INT!=34) return;
        Thread reader=new Thread(() -> input(frames));
        reader.setDaemon(true);
        reader.start();
        if (car.read(0x31400231,0)<0) { status.println("gear"); return; }
        if (car.read(ClimatePort.LOOP,1)<0) { status.println("mode"); return; }
        status.println("connected");
        long start=now(), consumed=-1;
        while (!closed) {
            Sample s=latest;
            if (s==null && now()-start<18000) { Thread.sleep(60); continue; }
            if (!fresh(s)) return;
            if (s.rise<=consumed || now()-s.rise>700) { Thread.sleep(40); continue; }
            consumed=s.rise;
            Recirc cycle=new Recirc(s.seconds,true);
            long begin=now();
            boolean stopping=false;
            while (!cycle.done) {
                long before=now();
                int power=car.read(0x35400101,1), air=car.read(0x35400107,1);
                int auto=car.read(ClimatePort.FRONT_AUTO,1), frost=car.read(0x33400103,1);
                int gear=car.read(0x31400231,0), mode=car.read(ClimatePort.LOOP,1);
                Sample frame=latest;
                long t=now()-begin;
                if (now()-before>500) { cycle.end("stale"); break; }
                boolean pulse=frame.rise>consumed;
                consumed=frame.rise;
                stopping |= !fresh(frame) || (frame.wet && now()-frame.rise>20000) || t>60000+cycle.delay;
                int cmd=cycle.bitStep(t,!stopping,gear,power,frost,air,auto,mode,
                        frame.wet || pulse || cycle.original==0);
                if (cmd==Recirc.INNER && !fresh(latest)) return;
                if (cmd!=0) car.write(cmd);
                if (!cycle.done) Thread.sleep(cycle.pollDelay(t));
            }
            status.println(cycle.result);
            if (stopping) return;
        }
    }
}
