package ru.q05local.keyprobe;

/** Limit by UTF-16 units, at most three UTF-8 bytes each. Keep the newest events. */
final class WheelIncident {
    static String tail(String s, int max) {
        if (s.length() <= max) return s;
        int start = s.length() - max;
        if (Character.isLowSurrogate(s.charAt(start))) start++;
        return s.substring(start);
    }

    static String compose(String header, String before, String now, String history,
                          String events, String readings, boolean complete) {
        return tail(header, 512) + "\nwheel-incident v1\nBEFORE_UI " + tail(before, 4096)
                + "\nAT_TAP " + tail(now, 4096) + "\nLIFECYCLE\n" + tail(history, 8192)
                + "\nEVENTS\n" + tail(events, 48000) + "\nLIVE " + (complete ? "ok" : "timeout")
                + "\n" + tail(readings, 8192) + "\n";
    }
}
