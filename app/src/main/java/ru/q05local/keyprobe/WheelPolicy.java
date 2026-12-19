package ru.q05local.keyprobe;

final class WheelPolicy {
    static final String AUTO = "com.wt.cardesktop3d", NAV = "com.tinnove.wecarnavi";
    static final String[] LABEL = {"Авто", "Навигация", "Навигация + карта", "Авто + карта"};

    static int mode(String desktop, int map) {
        if (map < 0 || map > 3) return -1;
        boolean visible = map == 2 || map == 3;
        if (AUTO.equals(desktop)) return visible ? 3 : 0;
        if (NAV.equals(desktop)) return visible ? 2 : 1;
        return -1;
    }

    static boolean confirmed(int goal, String previous, String status) {
        // The toggle controls only the cluster. The OEM launcher may change separately.
        return matchesMap(goal, previous) && matchesMap(goal, status);
    }

    private static boolean matchesMap(int goal, String status) {
        if (goal == 2) return "mode=2".equals(status) || "mode=3".equals(status);
        if (goal == 0) return "mode=0".equals(status) || "mode=1".equals(status);
        return false;
    }

    static int next(int current) {
        return current < 0 || current > 3 ? -1 : (current + 1) % 4;
    }

    static float temperature(Object mirror, Object value, int steps) {
        if (!Integer.valueOf(0).equals(mirror) || !(value instanceof Number)
                || steps == 0 || steps < -4 || steps > 4) return Float.NaN;
        float old = ((Number)value).floatValue();
        if (!Float.isFinite(old) || old < 17.5f || old > 32.5f || old * 2 != Math.round(old * 2))
            return Float.NaN;
        return Math.max(17.5f, Math.min(32.5f, old + steps * .5f));
    }

    // B216 maps both left favourite scan codes to wheel_custom_mode.
    static boolean navigationKey(int code, int scan) {
        return code == 1005 && (scan == 315 || scan == 768);
    }

    static final int LEFT = 370, RIGHT = 369;

    static boolean joystick(int code, int scan) {
        return (scan == LEFT && code == 1055) || (scan == RIGHT && code == 1054);
    }

    static String badge(String message) {
        if (message.startsWith("Обдув · ")) return message;
        for (String label : LABEL) if (label.equals(message)) return label;
        if (message.startsWith("Водитель · ")) return message.replace("Водитель · ", "Климат   ");
        if (message.startsWith("Достигнут предел обдува · "))
            return message.replace("Достигнут предел обдува · ", "Обдув · ");
        if (message.startsWith("Достигнут предел ")) return message.replace("Достигнут предел ", "Климат   ");
        return null;
    }

    // B216 VirtualCarAssisFunction. Only known inactive modes release the joystick.
    // 0..2: OFF, PASSIVE and STANDBY (IACC uses REJECT instead of STANDBY).
    // PROHIBITION is 6 for IACC and 5 for HWA, but 6 for ACC is FAILURE_MODE.
    private static boolean inactive(Object value) {
        return value instanceof Integer && (Integer)value >= 0 && (Integer)value <= 2;
    }

    static boolean climateAllowed(Object acc, Object iacc, Object hwa) {
        return inactive(acc) && (inactive(iacc) || Integer.valueOf(6).equals(iacc))
                && (inactive(hwa) || Integer.valueOf(5).equals(hwa));
    }

    static boolean mirrorIdle(Object value) {
        return Integer.valueOf(0).equals(value);
    }

    static boolean leaseLost(long until, long now, boolean armed) {
        return armed && until > 0 && now >= until;
    }

    static boolean resumed(long elapsed, long uptime, long previousDifference) {
        return previousDifference >= 0 && elapsed - uptime - previousDifference > 1500;
    }

    static boolean fresh(long sent, long now) {
        return sent > 0 && now >= sent && now - sent <= 1200;
    }
}
