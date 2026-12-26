package ru.wancheez.b216widgets;

/** Exercise the real reflection adapter with a responding, disconnected and cancelled B216. */
public final class ClimatePlatformTest {
    public enum Seat { MAIN, DEPUTY }
    public enum Window { BACK }
    public enum Mode { FACE, FLOOR, FACE_FLOOR, FACE_SV, FLOOR_SV }
    public enum Loop { OUTSIDE_LOOP, INNER_LOOP, AUTO_LOOP }

    private static final ClimatePlatformTest car = new ClimatePlatformTest();
    private boolean ready, power, auto = true, ac, rear;
    private Mode direction = Mode.FACE;
    private Loop loop = Loop.OUTSIDE_LOOP;
    private int fan = 1, writes;
    private float temp = 20;
    private final int[] heat = {2, 0}, vent = {0, 0};

    public static ClimatePlatformTest getInstance() { return car; }
    public boolean isSevenWindMode() { return true; }
    public boolean isPlatformReady() { return ready; }
    public Boolean isACPowerOn() { return power; }
    public Boolean isAuto() { return auto; }
    public Boolean isACOpen() { return ac; }
    public Integer getFanSpeed() { return fan; }
    public Mode getFanDirection() { return direction; }
    public Float getTemperature(Seat seat) { assert seat == Seat.MAIN; return temp; }
    public Integer getSeatHeatLevel(Seat seat) { return heat[seat.ordinal()]; }
    public Integer getSeatVentLevel(Seat seat) { return vent[seat.ordinal()]; }
    public Loop getRecycleMode() { return loop; }
    public Boolean isWindowDefrosterOpen(Window window) { return rear; }

    public void setACPower(boolean on) { writes++; power = on; }
    public void setAuto(boolean on) { writes++; auto = on; }
    public void setAC(boolean on) { writes++; ac = on; }
    public void setFanSpeed(int speed) { writes++; auto = false; fan = speed; }
    public void setFanDirection(Mode mode) {
        writes++;
        if (mode == Mode.FLOOR_SV && direction == Mode.FACE) direction = Mode.FACE_FLOOR;
        else if (mode == Mode.FACE_SV && direction == Mode.FACE_FLOOR) direction = Mode.FLOOR;
        else throw new AssertionError(mode);
    }
    public void setTemperature(Seat seat, float value) { assert seat == Seat.MAIN; writes++; temp = value; }
    public void setSeatHeatLevel(Seat seat, int value) {
        assert vent[seat.ordinal()] == 0;
        writes++;
        heat[seat.ordinal()] = value;
    }
    public void setSeatVentLevel(Seat seat, int value) {
        assert heat[seat.ordinal()] == 0;
        writes++;
        vent[seat.ordinal()] = value;
    }
    public void setRecycleMode(Loop mode) { writes++; loop = mode; }
    public void setWindowDefroster(Window window, int op) { assert op == 3; writes++; rear = !rear; }

    public static void main(String[] args) throws Exception {
        ClimatePlatform platform = new ClimatePlatform(new ClassLoader() {
            @Override public Class<?> loadClass(String name) throws ClassNotFoundException {
                switch (name) {
                    case "com.wt.airconditioner.platform.manager.PlatformManager":
                    case "com.wt.airconditioner.config.CarConfigUtils": return ClimatePlatformTest.class;
                    case "com.wt.airconditioner.platform.data.AirConst$Seat": return Seat.class;
                    case "com.wt.airconditioner.platform.data.AirConst$Window": return Window.class;
                    case "com.wt.airconditioner.platform.data.AirConst$FanDirection": return Mode.class;
                    case "com.wt.airconditioner.platform.data.AirConst$RecycleMode": return Loop.class;
                    default: return super.loadClass(name);
                }
            }
        });
        try {
            platform.read(0);
            throw new AssertionError("Disconnected platform treated as power off");
        } catch (IllegalStateException expected) { assert car.writes == 0; }
        car.ready = true;
        ClimatePreset target = new ClimatePreset(23.5f, "FLOOR", 5, true, -2, 1, 1, 1);
        platform.apply(ClimateApply.Step.POWER, null, target, () -> false);
        assert car.writes == 0;
        ClimateApply apply = new ClimateApply(target, 0);
        for (int i = 0; i < 16; i++) {
            ClimatePreset actual = platform.read(target.mask);
            ClimateApply.Step step = apply.next(actual, 250L * i);
            if (step == ClimateApply.Step.DONE) break;
            platform.apply(step, actual, target, () -> true);
        }
        assert target.matches(platform.read(target.mask)) && car.writes == 12;
        assert target.filter(0).matches(platform.read(0));
        System.out.println("Climate adapter, readback and cancellation passed");
    }
}
