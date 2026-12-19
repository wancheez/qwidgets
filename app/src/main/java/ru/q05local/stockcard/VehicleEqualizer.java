package ru.q05local.stockcard;

import android.app.Application;
import android.app.BroadcastOptions;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.ApplicationInfo;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.Process;
import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedHelpers;
import de.robv.android.xposed.XposedBridge;
import de.robv.android.xposed.callbacks.XC_LoadPackage;

final class VehicleEqualizer {
    static final String SOUND_PACKAGE = "com.autopai.smart.sound.effect";
    static final int BANDS = 9;
    static final int MAX_GAIN = 7;

    private static final String LAUNCHER = "com.tinnove.launcher";
    private static final String ACTION = "ru.q05local.stockcard.VEHICLE_EQUALIZER";
    private static final String VALUES = "bands";
    private static final String MANAGER =
            "com.tinnove.autopai.sound.effect.model.effects.SettingEffectManager";
    private static final String BEAN =
            "com.tinnove.autopai.sound.effect.commonlibrary.bean.setting.EqualizerBean";
    private static final int OK = 1;
    private static final int SENDER_UNVERIFIED = 2;
    private static final int WRITE_FAILED = 3;
    private static final int READ_FAILED = 4;
    private static final int BRIDGE_FAILED = 5;

    interface Result {
        void receive(float[] values, String failure);
    }

    static void request(Context context, float[] gains, Result result) {
        Context app = context.getApplicationContext();
        send(app, gains, (values, code) -> {
            if (code != 0) {
                complete(result, values, code);
                return;
            }
            // The stock initializer starts SoundApplication without showing a screen.
            Intent initialize = new Intent("com.tinnove.autopai.sound.effect.intent.action.initapp")
                    .setClassName(SOUND_PACKAGE, SOUND_PACKAGE + ".SmartSoundInitAppReceiver")
                    .addFlags(Intent.FLAG_INCLUDE_STOPPED_PACKAGES);
            try {
                app.sendOrderedBroadcast(initialize, null, new BroadcastReceiver() {
                    @Override public void onReceive(Context ignored, Intent response) {
                        retry(app, gains, result, 4);
                    }
                }, null, 0, null, null);
            } catch (RuntimeException failure) {
                complete(result, null, BRIDGE_FAILED);
            }
        });
    }

    private interface Reply {
        void receive(float[] values, int code);
    }

    private static void retry(Context context, float[] gains, Result result, int attempts) {
        new Handler(Looper.getMainLooper()).postDelayed(() -> send(context, gains, (values, code) -> {
            if (attempts > 1 && (code == 0 || (code == READ_FAILED && gains == null))) {
                retry(context, gains, result, attempts - 1);
            } else {
                complete(result, values, code);
            }
        }), 350);
    }

    private static void complete(Result result, float[] values, int code) {
        if (valid(values)) result.receive(values, null);
        else result.receive(null, failureMessage(code));
    }

    private static void send(Context context, float[] gains, Reply reply) {
        Intent request = new Intent(ACTION).setPackage(SOUND_PACKAGE);
        if (gains != null) request.putExtra(VALUES, gains.clone());
        Bundle options = BroadcastOptions.makeBasic().setShareIdentityEnabled(true).toBundle();
        try {
            context.sendOrderedBroadcast(request, null, options, new BroadcastReceiver() {
                @Override public void onReceive(Context ignored, Intent response) {
                    Bundle extras = getResultExtras(false);
                    float[] levels = getResultCode() == OK && extras != null ? extras.getFloatArray(VALUES) : null;
                    reply.receive(levels, getResultCode());
                }
            }, null, 0, null, null);
        } catch (RuntimeException failure) {
            reply.receive(null, BRIDGE_FAILED);
        }
    }

    private static String failureMessage(int code) {
        switch (code) {
            case SENDER_UNVERIFIED: return "ГУ не подтвердило отправителя";
            case WRITE_FAILED: return "Штатный EQ отклонил запись";
            case READ_FAILED: return "Штатный EQ не вернул уровни";
            case BRIDGE_FAILED: return "Ошибка вызова штатного EQ";
            default: return "Нет ответа от «Звука»";
        }
    }

    static void install(XC_LoadPackage.LoadPackageParam load) {
        try {
            if (!SOUND_PACKAGE.equals(load.processName)) return;
            if (load.appInfo == null || load.appInfo.uid != Process.SYSTEM_UID
                    || (load.appInfo.flags & (ApplicationInfo.FLAG_SYSTEM
                            | ApplicationInfo.FLAG_UPDATED_SYSTEM_APP)) == 0) {
                XposedBridge.log("Q05 EQ: unsupported stock sound package");
                return;
            }
            Class<?> manager = load.classLoader.loadClass(MANAGER);
            Class<?> bean = load.classLoader.loadClass(BEAN);
            if (manager.getMethod("getEqualizer").getReturnType() != bean
                    || manager.getMethod("setEqualizer", bean).getReturnType() != boolean.class
                    || bean.getMethod("getEqualizerValues").getReturnType() != float[].class) {
                XposedBridge.log("Q05 EQ: stock sound API does not match");
                return;
            }
            Class<?> app = load.classLoader.loadClass(SOUND_PACKAGE + ".SoundApplication");
            XposedHelpers.findAndHookMethod(app, "onCreate", new XC_MethodHook() {
                @Override protected void afterHookedMethod(MethodHookParam param) {
                    if (param.hasThrowable()) return;
                    try {
                        register((Application) param.thisObject, load.classLoader);
                    } catch (RuntimeException failure) {
                        XposedBridge.log("Q05 EQ: stock sound receiver unavailable: " + failure);
                    }
                }
            });
        } catch (Exception | LinkageError failure) {
            XposedBridge.log("Q05 EQ: stock sound hook unavailable: " + failure);
        }
    }

    private static void register(Application app, ClassLoader loader) {
        app.registerReceiver(new BroadcastReceiver() {
            @Override public void onReceive(Context context, Intent intent) {
                if (!isOrderedBroadcast() || !ACTION.equals(intent.getAction())) return;
                if (getSentFromUid() != Process.SYSTEM_UID || !LAUNCHER.equals(getSentFromPackage())) {
                    setResultCode(SENDER_UNVERIFIED);
                    XposedBridge.log("Q05 EQ: sender verification failed: "
                            + getSentFromUid() + " / " + getSentFromPackage());
                    return;
                }
                try {
                    float[] requested = intent.getFloatArrayExtra(VALUES);
                    if (intent.hasExtra(VALUES) && !valid(requested)) return;
                    Class<?> type = loader.loadClass(MANAGER);
                    Object companion = type.getField("Companion").get(null);
                    Object manager = companion.getClass().getMethod("getInstance").invoke(companion);
                    if (requested != null) {
                        Class<?> beanType = loader.loadClass(BEAN);
                        Object bean = beanType.getConstructor().newInstance();
                        float[] levels = values(bean);
                        if (levels.length != BANDS) return;
                        System.arraycopy(requested, 0, levels, 0, BANDS);
                        if (!Boolean.TRUE.equals(type.getMethod("setEqualizer", beanType).invoke(manager, bean))) {
                            setResultCode(WRITE_FAILED);
                            return;
                        }
                    }
                    float[] actual = values(type.getMethod("getEqualizer").invoke(manager));
                    if (!valid(actual)) {
                        setResultCode(READ_FAILED);
                        return;
                    }
                    Bundle reply = new Bundle();
                    reply.putFloatArray(VALUES, actual.clone());
                    setResult(OK, null, reply);
                } catch (Exception | LinkageError failure) {
                    setResultCode(BRIDGE_FAILED);
                    XposedBridge.log("Q05 EQ: stock sound request failed: " + failure);
                }
            }
        }, new IntentFilter(ACTION), Context.RECEIVER_EXPORTED);
        XposedBridge.log("Q05 EQ: stock sound receiver ready");
    }

    private static float[] values(Object bean) throws ReflectiveOperationException {
        return (float[]) bean.getClass().getMethod("getEqualizerValues").invoke(bean);
    }

    static boolean valid(float[] values) {
        if (values == null || values.length != BANDS) return false;
        for (float value : values) {
            if (!Float.isFinite(value) || Math.abs(value) > MAX_GAIN) return false;
        }
        return true;
    }

    private VehicleEqualizer() {}
}
