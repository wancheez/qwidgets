package ru.q05local.keyprobe;

// Bump only when a resident handler must be replaced, independently of APK version.
final class WheelProtocol {
    static String id(boolean system) { return system ? "Q05:system:1" : "Q05:core:1"; }

    static boolean compatible(String system, String core) {
        return id(true).equals(system) && id(false).equals(core);
    }
}
