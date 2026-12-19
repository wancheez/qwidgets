package ru.q05local.stockcard;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.os.Handler;
import de.robv.android.xposed.XposedHelpers;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.DoubleConsumer;

/** Read-only query to the stock VehicleCenter process. */
final class CabinTemperature {
    private static final String ACTION = "ru.q05local.stockcard.READ_CABIN_TEMPERATURE";
    private static final int RESPONSE = 1;
    // B216 VirtualCarHvacManager.ID_INOUT_AIR_TEMP, cabin zone.
    private static final int AIR_TEMPERATURE = 0x38600112;
    private static final int CABIN_AREA = 1;
    private static final ExecutorService READER = Executors.newSingleThreadExecutor();

    static void request(Context context, Handler main, DoubleConsumer callback) {
        request(context, main, false, (temperature, power, battery, health) -> callback.accept(temperature));
    }

    interface Reading { void accept(double temperature, double power, double battery, double health); }

    static void requestEnergy(Context context, Handler main, Reading callback) {
        request(context, main, true, callback);
    }

    private static void request(Context context, Handler main, boolean energy, Reading callback) {
        READER.execute(() -> {
            try (android.content.ContentProviderClient client = context.getContentResolver()
                    .acquireUnstableContentProviderClient(NativeControls.VEHICLE + ".androidx-startup")) {
                if (client != null) {
                    context.sendOrderedBroadcast(new Intent(ACTION).putExtra("power",energy).setPackage(NativeControls.VEHICLE),
                            null, new BroadcastReceiver() {
                                @Override public void onReceive(Context ignored, Intent intent) {
                                    if (getResultCode() != RESPONSE) {
                                        NativeSurfaceHost.log("cabin: no response from VehicleCenter receiver");
                                    }
                                    android.os.Bundle extra = getResultExtras(false);
                                    callback.accept(decode(getResultData()), reading(extra,"kw"),
                                            reading(extra,"temp"), reading(extra,"soh"));
                                }
                            }, main, 0, null, null);
                    return;
                }
                NativeSurfaceHost.log("cabin: VehicleCenter startup provider unavailable");
            } catch (RuntimeException failure) {
                NativeSurfaceHost.log("cabin request: " + failure.getClass().getSimpleName());
            }
            main.post(() -> callback.accept(Double.NaN, Double.NaN, Double.NaN, Double.NaN));
        });
    }

    private static double reading(android.os.Bundle b, String key) {
        return b == null ? Double.NaN : b.getDouble(key, Double.NaN);
    }

    static void register(Context app, Handler main) {
        app.registerReceiver(new BroadcastReceiver() {
            @Override public void onReceive(Context context, Intent intent) {
                if (!ACTION.equals(intent.getAction()) || !isOrderedBroadcast()) return;
                PendingResult result = goAsync();
                READER.execute(() -> {
                    try {
                        result.setResultCode(RESPONSE);
                        if (intent.getBooleanExtra("power", false)) {
                            android.os.Bundle values = result.getResultExtras(true);
                            double mw = readSignal(app, 0x1160030c);
                            double temp = readSignal(app, 0x1160030e);
                            double health = readSignal(app, 0x214036cb);
                            if (Math.abs(mw)<=500_000_000) values.putDouble("kw", mw/1_000_000);
                            if (temp>=-60 && temp<=100) values.putDouble("temp", temp);
                            if (health>0 && health<=1000) values.putDouble("soh", health/10);
                        }
                        Object properties = properties(app);
                        if (properties == null) return;
                        Object reading = XposedHelpers.callMethod(properties, "getValue", AIR_TEMPERATURE, CABIN_AREA);
                        double value = decode(reading);
                        if (Double.isFinite(value)) {
                            result.setResultData(Double.toString(value));
                        } else {
                            NativeSurfaceHost.log("cabin: unusable reading ("
                                    + (reading == null ? "null" : reading.getClass().getSimpleName()) + ")");
                        }
                    } catch (Exception | LinkageError failure) {
                        NativeSurfaceHost.log("cabin read: " + failure.getClass().getSimpleName());
                    } finally {
                        result.finish();
                    }
                });
            }
        }, new IntentFilter(ACTION), NativeSurfaceHost.PERMISSION, main, Context.RECEIVER_EXPORTED);
    }

    // VehicleCenter reader thread only. Same public Car API and global property as Energy 217.
    private static Object carConnection;
    private static double readSignal(Context app, int id) {
        try {
            Class<?> type = app.getClassLoader().loadClass("android.car.Car");
            if (carConnection == null) carConnection = type.getMethod("createCar", Context.class).invoke(null, app);
            Object manager = type.getMethod("getCarManager", String.class).invoke(carConnection, "property");
            Object property = manager.getClass().getMethod("getProperty", int.class, int.class)
                    .invoke(manager, id, 0);
            if (property == null || (int)property.getClass().getMethod("getStatus").invoke(property) != 0)
                return Double.NaN;
            return ((Number)property.getClass().getMethod("getValue").invoke(property)).doubleValue();
        } catch (Exception | LinkageError failure) {
            if (carConnection != null && id == 0x1160030c) {
                try { carConnection.getClass().getMethod("disconnect").invoke(carConnection); }
                catch (Exception | LinkageError ignored) {}
                carConnection = null;
            }
            return Double.NaN;
        }
    }

    private static Object properties(Context app) throws ClassNotFoundException {
        Class<?> type = app.getClassLoader().loadClass("com.openos.virtualcar.VirtualCar");
        Object car = XposedHelpers.callStaticMethod(type, "createVirtualCar");
        if (car == null) return null;
        Object properties = XposedHelpers.callMethod(car, "getVirtualCarManager", "virtualcar_property_service");
        return properties;
    }

    private static double decode(Object value) {
        try {
            double temperature = value instanceof Number ? ((Number) value).doubleValue()
                    : value instanceof String ? Double.parseDouble((String) value) : Double.NaN;
            return temperature >= -50 && temperature <= 85 ? temperature : Double.NaN;
        } catch (NumberFormatException invalid) {
            return Double.NaN;
        }
    }
}
