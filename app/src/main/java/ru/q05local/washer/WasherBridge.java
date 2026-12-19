package ru.q05local.washer;

import android.content.*;
import android.os.*;
import java.io.*;
import java.util.concurrent.atomic.AtomicBoolean;

/** Single-use socket handoff to the verified VehicleCenter hook. Only timed wash
 * samples cross the socket. Property selection and all guards stay local. */
public final class WasherBridge {
    private static final String ACTION="ru.wancheez.b216widgets.WASH_STREAM";
    private static final String VEHICLE="com.wt.vehiclecenter";
    private static final AtomicBoolean active=new AtomicBoolean();

    static ParcelFileDescriptor open(Context c) throws Exception {
        int uid=c.getPackageManager().getPackageUid(VEHICLE,0);
        ParcelFileDescriptor[] pair=ParcelFileDescriptor.createSocketPair();
        Binder offer=new Binder() {
            private boolean used;
            @Override protected synchronized boolean onTransact(int code,Parcel data,Parcel reply,int flags)
                    throws RemoteException {
                if (code!=FIRST_CALL_TRANSACTION || used || Binder.getCallingUid()!=uid || reply==null) return false;
                used=true;
                reply.writeNoException();
                pair[1].writeToParcel(reply,Parcelable.PARCELABLE_WRITE_RETURN_VALUE);
                return true;
            }
        };
        Bundle args=new Bundle();
        args.putBinder("offer",offer);
        try {
            c.sendBroadcast(new Intent(ACTION).setPackage(VEHICLE).putExtras(args));
            new Handler(Looper.getMainLooper()).postDelayed(()->{
                try { pair[1].close(); } catch(IOException ignored) {}
            },12000);
            return pair[0];
        } catch (RuntimeException e) {
            pair[0].close(); pair[1].close(); throw e;
        }
    }

    public static void register(Context c) {
        c.registerReceiver(new BroadcastReceiver() {
            @Override public void onReceive(Context app,Intent intent) {
                if (!ACTION.equals(intent.getAction()) || intent.getExtras()==null) return;
                IBinder offer=intent.getExtras().getBinder("offer");
                if (offer==null || !active.compareAndSet(false,true)) return;
                new Thread(()->{
                    Parcel in=Parcel.obtain(),out=Parcel.obtain();
                    try {
                        if (!offer.transact(IBinder.FIRST_CALL_TRANSACTION,in,out,0)) return;
                        out.readException();
                        try (ParcelFileDescriptor fd=ParcelFileDescriptor.CREATOR.createFromParcel(out);
                             PrintStream status=new PrintStream(new ParcelFileDescriptor.AutoCloseOutputStream(fd.dup()),true);
                             InputStream frames=new ParcelFileDescriptor.AutoCloseInputStream(fd)) {
                            try {
                                Class<?> api=c.getClassLoader().loadClass("com.openos.virtualcar.VirtualCar");
                                Object car=api.getMethod("createVirtualCar").invoke(null);
                                Object manager=api.getMethod("getVirtualCarManager",String.class)
                                        .invoke(car,"virtualcar_property_service");
                                new WasherLoop().run(frames,status,new VehiclePort(manager));
                            } catch (Exception | LinkageError failure) {
                                status.println("virtualcar");
                            }
                        }
                    } catch (Exception | LinkageError ignored) {
                        // Sender disconnected. No new cycles without a fresh stream.
                    } finally { in.recycle(); out.recycle(); active.set(false); }
                },"Q05-WashClimate").start();
            }
        },new IntentFilter(ACTION),"ru.wancheez.b216widgets.permission.WHEEL",null,Context.RECEIVER_EXPORTED);
    }

    private static final class VehiclePort implements WasherLoop.Port {
        final Object manager;
        final java.lang.reflect.Method get,set;
        VehiclePort(Object manager) throws Exception {
            this.manager=manager;
            get=manager.getClass().getMethod("getValue",int.class,int.class);
            set=manager.getClass().getMethod("setValue",int.class,int.class,Object.class);
        }
        public int read(int id,int area) throws Exception {
            Object value=get.invoke(manager,id,area);
            return value instanceof Integer ? (int)value : -1;
        }
        public void write(int cmd) throws Exception {
            if (cmd==Recirc.ENABLE_CLIMATE_AUTO) set.invoke(manager,ClimatePort.FRONT_AUTO,1,2);
            else if (cmd>=1 && cmd<=3) set.invoke(manager,ClimatePort.LOOP,1,cmd);
            else throw new IllegalArgumentException();
        }
    }
}
