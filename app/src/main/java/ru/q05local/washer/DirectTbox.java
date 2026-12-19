package ru.q05local.washer;

import com.jcraft.jsch.*;
import java.io.*;
import java.security.MessageDigest;
import java.util.Base64;
import java.util.concurrent.TimeUnit;

/** Same host verification and SSH negotiation as PanelInstaller. One fixed subscription. */
final class DirectTbox implements AutoCloseable {
    private static final String ADDRESS="192.168.100.1";
    private final Session session;
    private volatile String offered;
    private volatile boolean closed;
    static final class Trust extends IOException {
        final String pin;
        Trust(String value){pin=value;}
    }
    DirectTbox()throws JSchException{
        session=new JSch().getSession("root",ADDRESS,22);
    }
    void bindHeadUnit() {
        session.setSocketFactory(new com.jcraft.jsch.SocketFactory() {
            public java.net.Socket createSocket(String host,int port) throws IOException {
                if (!ADDRESS.equals(host) || port!=22) throw new IOException("unexpected TBox address");
                java.net.Socket socket=new java.net.Socket();
                try {
                    socket.bind(new java.net.InetSocketAddress("192.168.100.110",0));
                    socket.connect(new java.net.InetSocketAddress(ADDRESS,22),5000);
                    return socket;
                } catch (IOException e) { socket.close(); throw e; }
            }
            public InputStream getInputStream(java.net.Socket s) throws IOException { return s.getInputStream(); }
            public OutputStream getOutputStream(java.net.Socket s) throws IOException { return s.getOutputStream(); }
        });
    }
    static String fingerprint(byte[] key){
        try{
            return "SHA256:"+Base64.getEncoder().withoutPadding().encodeToString(
                MessageDigest.getInstance("SHA-256").digest(key));
        }catch(Exception e){throw new IllegalStateException(e);}
    }
    HostKeyRepository pins(String trusted){
        return new HostKeyRepository(){
            public int check(String name,byte[] key){
                if(!ADDRESS.equals(name))return CHANGED;
                offered=fingerprint(key);
                return trusted.equals(offered)?OK:CHANGED;
            }
            public void add(HostKey k,UserInfo ui){}
            public void remove(String h,String t){}
            public void remove(String h,String t,byte[] k){}
            public String getKnownHostsRepositoryID(){return "Q05";}
            public HostKey[] getHostKey(){return new HostKey[0];}
            public HostKey[] getHostKey(String h,String t){return new HostKey[0];}
        };
    }
    void connect(String trusted)throws Exception{
        session.setHostKeyAlias(ADDRESS);
        session.setConfig("StrictHostKeyChecking","yes");
        session.setConfig("PreferredAuthentications","none");
        session.setConfig("server_host_key","ecdsa-sha2-nistp256,rsa-sha2-512,rsa-sha2-256");
        session.setConfig("kex","ecdh-sha2-nistp256,diffie-hellman-group14-sha256");
        session.setHostKeyRepository(pins(trusted));
        try{
            session.connect(10000);
            if(closed || !trusted.equals(offered))throw new IOException();
            session.setServerAliveInterval(10000);
            session.setServerAliveCountMax(4);
        }catch(Exception e){
            close();
            if(offered!=null && trusted.isEmpty())throw new Trust(offered);
            if(offered!=null && !trusted.equals(offered))throw new IOException("changed");
            throw e;
        }
    }
    boolean collect(InputStream script,Tbox387 output)throws Exception{
        return collect(script,output,false);
    }
    boolean collect(InputStream script,Tbox387 output,boolean trial)throws Exception{
        return receive(script,output,trial?205:43,trial);
    }
    boolean documents(InputStream script,OutputStream output)throws Exception{
        return receive(script,output,60,false);
    }
    boolean snapshot(InputStream script,OutputStream output)throws Exception{
        return receive(script,output,30,false);
    }
    boolean focus(InputStream script,OutputStream output)throws Exception{ return receive(script,output,109,false); }
    boolean rain(InputStream script,OutputStream output)throws Exception{
        return receive(script,output,90,false);
    }
    void monitor(InputStream script, OutputStream output) throws Exception {
        receive(script,output,0,false);
    }
    private boolean receive(InputStream script,OutputStream output,int seconds,boolean trial)throws Exception{
        ChannelExec channel=(ChannelExec)session.openChannel("exec");
        try{
            channel.setCommand(seconds==0?"python3 -u -B - widgets":trial?"python3 -u -B - trial":"python3 -u -B -");
            channel.setInputStream(script,false);
            channel.setOutputStream(output,true);
            channel.setErrStream(new OutputStream(){public void write(int c){}},true);
            channel.connect(4000);
            long start=System.nanoTime();
            while(!channel.isClosed() && !closed && (seconds==0 || System.nanoTime()-start<TimeUnit.SECONDS.toNanos(seconds)))
                Thread.sleep(80);
            return !closed && channel.isClosed() && channel.getExitStatus()==0;
        }finally{channel.disconnect();}
    }
    public void close(){closed=true;session.disconnect();}
}
