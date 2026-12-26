package ru.wancheez.b216widgets;

/** A command is issued once. Wait for its readback before advancing, never retry a toggle. */
final class ClimateApply {
    enum Step { POWER, AUTO, MANUAL, SPEED, DIRECTION, AC, TEMPERATURE, DRIVER, PASSENGER, LOOP, REAR,
                WAIT, DONE, FAILED }

    final ClimatePreset target;
    private final long started;
    private Step pending;
    private ClimatePreset before;
    private long issued;

    ClimateApply(ClimatePreset target, long now) {
        this.target = target;
        started = now;
    }

    // null means confirmed power off. Failed or incomplete reads must abort at the caller.
    Step next(ClimatePreset actual, long now) {
        if (now - started >= 18000 || actual != null && actual.mask != target.mask) return Step.FAILED;
        if (pending != null) {
            if (now - issued >= 3200) return Step.FAILED;
            if (before == null ? actual == null : before.matches(actual)) return Step.WAIT;
            if (actual == null || !confirmed(actual)) return Step.FAILED;
        }
        before = actual;
        issued = now;
        return pending = needed(actual);
    }

    private Step needed(ClimatePreset actual) {
        if (actual == null) return Step.POWER;
        if (target.auto() != actual.auto()) return target.auto() ? Step.AUTO : Step.MANUAL;
        if (target.speed != actual.speed) return Step.SPEED;
        if (target.vents != actual.vents) return Step.DIRECTION;
        if (target.ac != actual.ac) return Step.AC;
        if (target.temperature != actual.temperature) return Step.TEMPERATURE;
        if (target.driver != actual.driver) return Step.DRIVER;
        if (target.passenger != actual.passenger) return Step.PASSENGER;
        if (target.loop != actual.loop) return Step.LOOP;
        if (target.rear != actual.rear) return Step.REAR;
        return Step.DONE;
    }

    // Stop if another control changed the car while we were waiting for this step.
    private boolean confirmed(ClimatePreset a) {
        if (pending == Step.POWER) return true;
        boolean mode = pending == Step.AUTO || pending == Step.MANUAL;
        if (mode && a.auto() != target.auto()) return false;
        int direction = before.vents;
        if (pending == Step.DIRECTION) {
            direction = before.vents ^ target.nextVent(before.vents);
            if (a.vents == target.vents) direction = target.vents; // Five-mode panel sets it directly.
        }
        return (mode || a.vents == direction && a.speed == (pending == Step.SPEED ? target.speed : before.speed)
                && a.ac == (pending == Step.AC ? target.ac : before.ac))
                && a.temperature == (pending == Step.TEMPERATURE ? target.temperature : before.temperature)
                && a.driver == (pending == Step.DRIVER ? seat(before.driver, target.driver) : before.driver)
                && a.passenger == (pending == Step.PASSENGER ? seat(before.passenger, target.passenger) : before.passenger)
                && a.loop == (pending == Step.LOOP ? target.loop : before.loop)
                && a.rear == (pending == Step.REAR ? target.rear : before.rear);
    }

    static int seat(int current, int goal) {
        return current * goal < 0 ? 0 : goal;
    }
}
