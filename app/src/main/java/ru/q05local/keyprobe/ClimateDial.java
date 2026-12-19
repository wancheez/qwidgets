package ru.q05local.keyprobe;

/** Temperatures are in half degrees. No writes while the dial is moving. */
final class ClimateDial {
    static final int QUIET = 300;
    final boolean fan;
    private final int min, max;
    int base = -1, target = -1;
    long last;
    private int lower, upper, shift, zero;

    ClimateDial(boolean fan) {
        this.fan = fan;
        min = fan ? 1 : 35;
        max = fan ? 8 : 65;
        lower = min;
        upper = max;
    }

    static boolean valid(boolean fan, int value) {
        return fan ? value >= 0 && value <= 8 : value >= 35 && value <= 65;
    }

    private int step(int value, int delta) {
        if (fan && value == 0 && delta < 0) return 0;
        return Math.max(min, Math.min(max, value + delta));
    }

    void turn(int delta, long time) {
        last = time;
        if (base >= 0) target = step(target, delta);
        else {
            // Preserve direction reversals at a limit even before the first read completes.
            if (fan) zero = step(zero, delta);
            lower = step(lower, delta);
            upper = step(upper, delta);
            shift += delta;
        }
    }

    boolean initial(int value) {
        if (!valid(fan, value)) return false;
        base = value;
        target = value == 0 ? zero : Math.max(lower, Math.min(upper, value + shift));
        return true;
    }

    String preview() {
        return fan ? "Обдув · " + target : "Климат   " + target / 2f + " °C";
    }
}
