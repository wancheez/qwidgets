package ru.q05local.stockcard;

import android.app.BroadcastOptions;
import android.content.*;
import java.util.function.BiConsumer;

// Runs in the stock A/C process, under the existing NativeControls APK check.
final class ClimateBridge {
    private static final String ACTION = "ru.q05local.stockcard.CLIMATE_PRESET_V2";
    private static final String PLATFORM = "com.wt.airconditioner.platform.";
    private static final String LAUNCHER = "com.tinnove.launcher";

    static void request(Context context, ClimatePreset apply, ClimateApply.Step step, int mask, BiConsumer<ClimatePreset,Boolean> callback) {
        Intent intent = new Intent(ACTION).setPackage(NativeControls.CLIMATE)
                .addFlags(Intent.FLAG_RECEIVER_REGISTERED_ONLY);
        intent.putExtra("mask",mask);
        if (apply != null) intent.putExtra("apply", apply.encode()).putExtra("step", step.name());
        try {
            context.sendOrderedBroadcast(intent, null,
                    BroadcastOptions.makeBasic().setShareIdentityEnabled(true).toBundle(),
                    new BroadcastReceiver() {
                        @Override public void onReceive(Context c, Intent i) {
                            callback.accept(ClimatePreset.decode(getResultData()), getResultCode() == 1);
                        }
                    }, null, 0, null, null);
        } catch (RuntimeException failure) { callback.accept(null, false); }
    }

    static void register(Context app) {
        try {
            app.registerReceiver(new BroadcastReceiver() {
                @Override public void onReceive(Context context, Intent intent) {
                    if (!isOrderedBroadcast() || !ACTION.equals(intent.getAction())
                            || !LAUNCHER.equals(getSentFromPackage())) return;
                    try {
                        if (getSentFromUid() != app.getPackageManager().getPackageUid(LAUNCHER, 0)) return;
                        ClassLoader loader = app.getClassLoader();
                        Class<?> api = loader.loadClass(PLATFORM + "manager.PlatformManager");
                        Object manager = api.getMethod("getInstance").invoke(null);
                        Class<?> seat = loader.loadClass(PLATFORM + "data.AirConst$Seat");
                        Object driver = seat.getField("MAIN").get(null);
                        boolean power = (boolean) api.getMethod("isACPowerOn").invoke(manager);
                        if (intent.hasExtra("apply")) {
                            ClimatePreset p = ClimatePreset.decode(intent.getStringExtra("apply"));
                            if (p == null) return;
                            ClimateApply.Step step = ClimateApply.Step.valueOf(intent.getStringExtra("step"));
                            if (!power && step != ClimateApply.Step.POWER) return;
                            switch (step) {
                                case POWER:
                                    if (!power) api.getMethod("setACPower", boolean.class).invoke(manager, true);
                                    break;
                                case AUTO:
                                    if (!p.auto()) return;
                                    api.getMethod("setAuto", boolean.class).invoke(manager, true);
                                    break;
                                case MANUAL:
                                    if (p.auto()) return;
                                    ClimateApply.leaveAuto(api,manager,p.speed);
                                    break;
                                case DIRECTION:
                                    Class<?> mode = loader.loadClass(PLATFORM + "data.AirConst$FanDirection");
                                    Class<?> config=loader.loadClass("com.wt.airconditioner.config.CarConfigUtils");
                                    Object options=config.getMethod("getInstance").invoke(null);
                                    String command=p.direction;
                                    if ((boolean)config.getMethod("isSevenWindMode").invoke(options)) {
                                        String from=((Enum<?>)api.getMethod("getFanDirection").invoke(manager)).name();
                                        command=ClimatePreset.ventButton(from,p.direction);
                                        if (command==null) break;
                                    } else if ("FACE_DEFROST".equals(command) || "FACE_FLOOR_DEFROST".equals(command)) {
                                        return; // No such direct commands on the five-mode panel.
                                    }
                                    api.getMethod("setFanDirection", mode).invoke(manager, mode.getField(command).get(null));
                                    break;
                                case SPEED:
                                    api.getMethod("setFanSpeed", int.class).invoke(manager, p.speed);
                                    break;
                                case AC:
                                    api.getMethod("setAC", boolean.class).invoke(manager, p.ac);
                                    break;
                                case TEMPERATURE:
                                    api.getMethod("setTemperature", seat, float.class).invoke(manager, driver, p.temperature);
                                    break;
                                case DRIVER: case PASSENGER: case LOOP: case REAR:
                                    new ClimateComfort(api,manager,seat).apply(step,p);
                                    break;
                                default: return;
                            }
                            setResultCode(1); // Dispatched only. Confirmation comes from the next read.
                            return;
                        }
                        if (!power) { setResultCode(1); return; }
                        float temp = (float) api.getMethod("getTemperature", seat).invoke(manager, driver);
                        boolean auto = (boolean) api.getMethod("isAuto").invoke(manager);
                        ClimatePreset state = auto ? new ClimatePreset(temp, "AUTO", 0, false)
                                : new ClimatePreset(temp, ((Enum<?>) api.getMethod("getFanDirection").invoke(manager)).name(),
                                (int) api.getMethod("getFanSpeed").invoke(manager),
                                (boolean) api.getMethod("isACOpen").invoke(manager));
                        int mask=intent.getIntExtra("mask",0);
                        if(mask!=0) state=new ClimateComfort(api,manager,seat).read(state,mask);
                        setResultData(state.encode());
                    } catch (Exception | LinkageError ignored) { setResultData(null); }
                }
            }, new IntentFilter(ACTION), Context.RECEIVER_EXPORTED);
        } catch (RuntimeException ignored) { NativeSurfaceHost.log("Climate presets unavailable"); }
    }
}
