package ru.q05local.stockcard;

/** Main thread. VehicleCenter replies can span several Energy snapshots. */
final class VehicleReading {
    private long serial, started, sampled;
    private boolean pending;
    double battery = Double.NaN, health = Double.NaN;

    long begin(long now) {
        if (pending && now - started < 15000) return 0;
        pending = true;
        started = now;
        return ++serial;
    }

    boolean finish(long token, long now, double temp, double soh) {
        if (!pending || serial != token) return false;
        pending = false;
        if (now - started >= 15000) return false;
        sampled = started;
        battery = temp;
        health = soh;
        return true;
    }

    boolean fresh(long now) {
        return now - sampled < 15000;
    }

    void reset() {
        pending = false;
        battery = health = Double.NaN;
    }
}
