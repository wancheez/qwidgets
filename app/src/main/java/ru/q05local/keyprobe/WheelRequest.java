package ru.q05local.keyprobe;

final class WheelRequest {
    static final int CLIMATE = 1, STAR = 2, BOTH = 3;

    static int choose(String method, int active) {
        switch (method) {
            case "climateOn": return active | CLIMATE;
            case "climateOff": return active & ~CLIMATE;
            case "starOn": return active | STAR;
            case "starOff": return active & ~STAR;
            default: throw new IllegalArgumentException();
        }
    }

    static final int NONE = 0, START = 1, STOP = 2;
    static int operation(String method, boolean enabled, boolean configured, boolean controlling) {
        switch (method) {
            case "status": return NONE;
            case "disable": return controlling ? STOP : NONE;
            case "enable": return configured && !controlling ? START : NONE;
            case "ensure": return enabled && !controlling ? START : NONE;
            default: throw new IllegalArgumentException();
        }
    }
}
