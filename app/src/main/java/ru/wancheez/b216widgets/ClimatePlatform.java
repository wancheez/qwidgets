package ru.wancheez.b216widgets;

import java.util.function.BooleanSupplier;
import static ru.wancheez.b216widgets.ClimatePreset.*;

/** Runs only on the preset worker inside the verified B216 A/C process. */
final class ClimatePlatform {
    private static final String PLATFORM = "com.wt.airconditioner.platform.";
    private static final String[] LOOPS = {"OUTSIDE_LOOP", "INNER_LOOP", "AUTO_LOOP"};
    private final Class<?> api, seat, direction, recycle, window;
    private final Object manager, driver, passenger, rear;
    private final boolean seven;

    ClimatePlatform(ClassLoader loader) throws ReflectiveOperationException {
        api = loader.loadClass(PLATFORM + "manager.PlatformManager");
        manager = api.getMethod("getInstance").invoke(null);
        seat = loader.loadClass(PLATFORM + "data.AirConst$Seat");
        driver = seat.getField("MAIN").get(null);
        passenger = seat.getField("DEPUTY").get(null);
        direction = loader.loadClass(PLATFORM + "data.AirConst$FanDirection");
        recycle = loader.loadClass(PLATFORM + "data.AirConst$RecycleMode");
        window = loader.loadClass(PLATFORM + "data.AirConst$Window");
        rear = window.getField("BACK").get(null);
        Class<?> config = loader.loadClass("com.wt.airconditioner.config.CarConfigUtils");
        seven = (boolean) config.getMethod("isSevenWindMode").invoke(config.getMethod("getInstance").invoke(null));
    }

    private Object get(String name) throws ReflectiveOperationException {
        return api.getMethod(name).invoke(manager);
    }

    private int level(Object position) throws ReflectiveOperationException {
        int heat = (int) api.getMethod("getSeatHeatLevel", seat).invoke(manager, position);
        int vent = (int) api.getMethod("getSeatVentLevel", seat).invoke(manager, position);
        if (heat < 0 || heat > 3 || vent < 0 || vent > 3 || heat * vent != 0)
            throw new IllegalStateException("Unconfirmed seat level");
        return heat - vent;
    }

    private boolean powered() throws ReflectiveOperationException {
        if (!(boolean) get("isPlatformReady")) throw new IllegalStateException("Platform unavailable");
        return (boolean) get("isACPowerOn");
    }

    ClimatePreset read(int mask) throws ReflectiveOperationException {
        if (!powered()) return null;
        float temp = (float) api.getMethod("getTemperature", seat).invoke(manager, driver);
        boolean auto = (boolean) get("isAuto");
        String mode = auto ? "AUTO" : ((Enum<?>) get("getFanDirection")).name();
        int speed = auto ? 0 : (int) get("getFanSpeed");
        boolean ac = !auto && (boolean) get("isACOpen");
        int d = (mask & DRIVER) == 0 ? NONE : level(driver);
        int p = (mask & PASSENGER) == 0 ? NONE : level(passenger);
        int loop = (mask & LOOP) == 0 ? NONE
                : java.util.Arrays.asList(LOOPS).indexOf(((Enum<?>) get("getRecycleMode")).name());
        int back = (mask & REAR) == 0 ? NONE
                : (boolean) api.getMethod("isWindowDefrosterOpen", window).invoke(manager, rear) ? 1 : 0;
        return new ClimatePreset(temp, mode, speed, ac, d, p, loop, back);
    }

    void apply(ClimateApply.Step step, ClimatePreset from, ClimatePreset goal, BooleanSupplier active)
            throws ReflectiveOperationException {
        if (powered() != (from != null)) throw new IllegalStateException("Power changed");
        if (!active.getAsBoolean()) return;
        switch (step) {
            case POWER:
                api.getMethod("setACPower", boolean.class).invoke(manager, true);
                break;
            case AUTO:
                api.getMethod("setAuto", boolean.class).invoke(manager, true);
                break;
            case MANUAL:
                // FrontAirPresenter.switchAuto exits AUTO by reapplying the current fan speed.
                int fan = (int) get("getFanSpeed");
                if (fan < 1 || fan > 8) throw new IllegalStateException("No fan level");
                if (active.getAsBoolean()) api.getMethod("setFanSpeed", int.class).invoke(manager, fan);
                break;
            case SPEED:
                api.getMethod("setFanSpeed", int.class).invoke(manager, goal.speed);
                break;
            case DIRECTION:
                String command = goal.direction();
                if (seven) {
                    int bit = goal.nextVent(from.vents);
                    command = bit == 1 ? "FACE_SV" : bit == 2 ? "FLOOR_SV" : "DEFROST_SV";
                } else if (goal.vents == 5 || goal.vents == 7) {
                    throw new IllegalStateException("Unsupported outlet combination");
                }
                api.getMethod("setFanDirection", direction).invoke(manager, direction.getField(command).get(null));
                break;
            case AC:
                api.getMethod("setAC", boolean.class).invoke(manager, goal.ac);
                break;
            case TEMPERATURE:
                api.getMethod("setTemperature", seat, float.class).invoke(manager, driver, goal.temperature);
                break;
            case DRIVER: case PASSENGER:
                boolean main = step == ClimateApply.Step.DRIVER;
                int current = main ? from.driver : from.passenger;
                int next = ClimateApply.seat(current, main ? goal.driver : goal.passenger);
                String setter = (next == 0 ? current : next) > 0 ? "setSeatHeatLevel" : "setSeatVentLevel";
                api.getMethod(setter, seat, int.class).invoke(manager, main ? driver : passenger, Math.abs(next));
                break;
            case LOOP:
                api.getMethod("setRecycleMode", recycle).invoke(manager, recycle.getField(LOOPS[goal.loop]).get(null));
                break;
            case REAR:
                // Same toggle as FrontAirPresenter.switchWindowDefroster(BACK).
                api.getMethod("setWindowDefroster", window, int.class).invoke(manager, rear, 3);
                break;
            default: throw new IllegalArgumentException();
        }
    }
}
