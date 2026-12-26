package ru.wancheez.b216widgets;

/** One B216 driver climate snapshot. In AUTO the car owns the fan, outlets and A/C. */
final class ClimatePreset {
    static final int NONE = -99, DRIVER = 1, PASSENGER = 2, LOOP = 4, REAR = 8;
    private static final String[] MODES = {"AUTO", "FACE", "FLOOR", "FACE_FLOOR", "DEFROST",
            "FACE_DEFROST", "FLOOR_DEFROST", "FACE_FLOOR_DEFROST"};
    private static final String[] LABELS = {"AUTO", "Лицо", "Ноги", "Лицо и ноги", "Стекло",
            "Лицо и стекло", "Стекло и ноги", "Все зоны"};
    final float temperature;
    final int vents, speed;
    final boolean ac;
    // Positive seat levels heat, negative levels ventilate. Zero explicitly switches off.
    final int driver, passenger, loop, rear, mask;

    ClimatePreset(float temperature, String direction, int speed, boolean ac) {
        this(temperature, direction, speed, ac, NONE, NONE, NONE, NONE);
    }

    ClimatePreset(float temperature, String direction, int speed, boolean ac,
                  int driver, int passenger, int loop, int rear) {
        vents = java.util.Arrays.asList(MODES).indexOf(direction);
        if (vents < 0 || !(temperature >= 17.5f && temperature <= 32.5f) || temperature % .5f != 0
                || (auto() ? speed != 0 || ac : speed < 1 || speed > 8)
                || !valid(driver, -3, 3) || !valid(passenger, -3, 3) || !valid(loop, 0, 2)
                || !valid(rear, 0, 1)) throw new IllegalArgumentException("Invalid climate snapshot");
        this.temperature = temperature;
        this.speed = speed;
        this.ac = ac;
        this.driver = driver;
        this.passenger = passenger;
        this.loop = loop;
        this.rear = rear;
        mask = (driver == NONE ? 0 : DRIVER) | (passenger == NONE ? 0 : PASSENGER)
                | (loop == NONE ? 0 : LOOP) | (rear == NONE ? 0 : REAR);
    }

    private static boolean valid(int n, int low, int high) { return n == NONE || n >= low && n <= high; }
    boolean auto() { return vents == 0; }
    String direction() { return MODES[vents]; }
    String label() { return LABELS[vents]; }

    ClimatePreset filter(int keep) {
        return new ClimatePreset(temperature, direction(), speed, ac, (keep & DRIVER) == 0 ? NONE : driver,
                (keep & PASSENGER) == 0 ? NONE : passenger, (keep & LOOP) == 0 ? NONE : loop,
                (keep & REAR) == 0 ? NONE : rear);
    }

    boolean matches(ClimatePreset other) {
        return other != null && temperature == other.temperature && vents == other.vents
                && speed == other.speed && ac == other.ac && driver == other.driver
                && passenger == other.passenger && loop == other.loop && rear == other.rear;
    }

    // The seven-mode panel toggles single outlets. Open the new outlet before closing the old one.
    int nextVent(int from) {
        int add = vents & ~from;
        return Integer.lowestOneBit(add != 0 ? add : from & ~vents);
    }

    String encode() {
        return temperature + ":" + direction() + ":" + speed + ":" + ac + ":"
                + driver + ":" + passenger + ":" + loop + ":" + rear;
    }

    static ClimatePreset decode(String value) {
        if (value == null) return null;
        try {
            String[] p = value.split(":", -1);
            if (p.length != 8 || !("true".equals(p[3]) || "false".equals(p[3]))) return null;
            return new ClimatePreset(Float.parseFloat(p[0]), p[1], Integer.parseInt(p[2]),
                    Boolean.parseBoolean(p[3]), Integer.parseInt(p[4]), Integer.parseInt(p[5]),
                    Integer.parseInt(p[6]), Integer.parseInt(p[7]));
        } catch (IllegalArgumentException bad) { return null; }
    }
}
