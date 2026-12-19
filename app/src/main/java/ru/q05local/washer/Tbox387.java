package ru.q05local.washer;

import java.io.*;
import java.util.function.Consumer;

/** Strict, bounded decoder. Never include remote diagnostics or raw packets. */
final class Tbox387 extends OutputStream {
    static boolean allowed(String s){
        return s.matches("ack [02]|edge [0-9]{1,6} (17|19) [0-7] [0-9a-f]{16}|end [0-9]{1,8} [0-9]{1,8}");
    }
    private final StringBuilder rows=new StringBuilder(), buf=new StringBuilder();
    private final Consumer<String> status;
    final java.util.concurrent.BlockingQueue<Integer> signals=new java.util.concurrent.ArrayBlockingQueue<>(128);
    volatile boolean offline;
    private final WashSignal wash=new WashSignal();
    private int edges, acks, bytes;
    private boolean ended, bad, wet;
    volatile boolean hasSignal;
    private long lastMs=-1;

    interface Samples { void frame(long ms, boolean wet) throws IOException; }
    private final Samples samples;
    Tbox387(Consumer<String> status){this.status=status; samples=null;}
    Tbox387(Samples samples){this.samples=samples; status=ignored->{};}

    @Override public synchronized void write(int c)throws IOException{
        c &= 255;
        if(bad || ended || (samples==null && ++bytes>100000) || (c!='\n' && (c<32 || c>126 || buf.length()>=64))){
            bad=true;
            throw new IOException("invalid stream");
        }
        if(c!='\n'){buf.append((char)c);return;}
        String line=buf.toString();
        buf.setLength(0);
        if(samples!=null && line.matches("sample [0-9]{1,14} [0-7]|live [0-9]{1,14}")){
            if(acks!=3)return;
            String[] fields=line.split(" ");
            long ms=Long.parseLong(fields[1]);
            if(ms<lastMs)throw new IOException("invalid time");
            lastMs=ms;
            if(fields.length==3){
                wet=(wash.frame(ms,Integer.parseInt(fields[2]))&4)!=0;
                hasSignal=true;
            }
            samples.frame(ms,wet);
            return;
        }
        if(samples!=null && !line.startsWith("ack "))throw new IOException("unexpected record");
        if(!allowed(line)){bad=true;throw new IOException("invalid record");}
        if(line.startsWith("ack ")){
            int mask=line.endsWith("0")?1:2;
            if((acks&mask)!=0){bad=true;throw new IOException("duplicate ack");}
            acks|=mask;
            if(acks==3)signals.offer((int)'R');
            if(edges==0)status.accept("TBox • подписка подтверждена");
        }else if(line.startsWith("edge ")){
            String[] fields=line.split(" ");
            if(acks==3 && fields[2].equals("17")){
                int ms=Integer.parseInt(fields[1]),code=Integer.parseInt(fields[3]);
                try{
                    int filtered=wash.frame(ms,code);
                    if(!signals.offer(65+filtered))offline=true;
                }catch(IllegalArgumentException ex){offline=true;throw new IOException("invalid time");}
            }
            if(++edges==1)status.accept("TBox • 0x387 получен");
            if(edges>600)return;
        }else{
            ended=true;
            line+=" omitted="+Math.max(0,edges-600);
        }
        if(samples!=null)return;
        rows.append("WASH_SOA ").append(System.currentTimeMillis()).append(" tbox387 ").append(line).append('\n');
    }

    synchronized String trialResult(){
        return rows.toString()+"WASH_SOA "+System.currentTimeMillis()+" tbox387 trial_stop acks="+acks+
            " accepted="+wash.rises+" blocked="+wash.blocked+" offline="+offline+" omitted="+Math.max(0,edges-600)+"\n";
    }

    synchronized String result(boolean ok){
        return rows.toString()+"WASH_SOA "+System.currentTimeMillis()+" tbox387 "+
            (ok && ended && !bad?"complete":"incomplete")+" acks="+acks+"\n";
    }
}
