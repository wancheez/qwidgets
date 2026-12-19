package ru.q05local.washer;

import android.os.IBinder;
import dalvik.system.PathClassLoader;
import java.lang.reflect.*;

class ClimatePort {
    static final int LOOP=0x35400108, FRONT_AUTO=0x35400104;
    static final String NS="com.openos.virtualcar.";
    final Object service;
    final Class<?> value,api;
    final Method get;
    static Object bind(ClassLoader loader, String name, IBinder binder) throws Exception {
        if (binder == null || !(NS + name).equals(binder.getInterfaceDescriptor()))
            throw new IllegalStateException("missing binder");
        return loader.loadClass(NS + name + "$Stub").getMethod("asInterface", IBinder.class).invoke(null, binder);
    }

    ClimatePort() throws Exception {
        ClassLoader l=new PathClassLoader("/system/app/WT_NewLauncher/WT_NewLauncher.apk",
            ClimatePort.class.getClassLoader().getParent());
        IBinder root=(IBinder)Class.forName("android.os.ServiceManager").getMethod("getService",String.class)
                .invoke(null,"virtualcar_service");
        Object car=bind(l,"IVirtualCar",root);
        IBinder binder=(IBinder)l.loadClass(NS+"IVirtualCar").getMethod("getVirtualCarService",String.class)
                .invoke(car,"virtualcar_property_service");
        service=bind(l,"IVirturalCarProperty",binder);
        api=l.loadClass(NS+"IVirturalCarProperty");
        value=l.loadClass(NS+"entity.VirtualCarValue");
        get=api.getMethod("getValue",int.class,int.class);
    }
    int read(int key,int area) throws Exception {
        Object v=get.invoke(service,key,area);
        if(v==null || !Integer.valueOf(0).equals(value.getMethod("getCode").invoke(v))
                || !Integer.valueOf(key).equals(value.getMethod("getFuncId").invoke(v))
                || !Integer.valueOf(area).equals(value.getMethod("getAreaId").invoke(v)))return -1;
        Object n=value.getMethod("getValue").invoke(v);
        return n instanceof Integer?(int)n:-1;
    }
    void write(int command) throws Exception {
        boolean auto=command==Recirc.ENABLE_CLIMATE_AUTO;
        int target=auto?2:command;
        if(target<1 || target>3)throw new IllegalArgumentException();
        Object v=value.getConstructor(int.class,int.class,Object.class).newInstance(auto?FRONT_AUTO:LOOP,1,target);
        report((auto?"auto_target=":"loop_target=")+target+" rc="+api.getMethod("setValue",value).invoke(service,v));
    }
    void report(String text) {}
}
