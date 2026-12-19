package ru.wancheez.b216widgets;

/** Only the latest request for this view can release its previous image. */
final class CoverTransition {
    static final int TIMEOUT_MS = 1800;
    private String source;
    private boolean ready;
    private int revision;

    boolean begin(String pkg) {
        if (pkg == null || !pkg.equals(source)) ready = false;
        source = pkg;
        revision++;
        return ready;
    }

    int revision() { return revision; }

    boolean finish(int request, boolean success) {
        if (request != revision) return false;
        if (success) revision++; // Retire the pending timeout as well.
        ready = success;
        return true;
    }
}
