package ru.q05local.keyprobe;

/** Main-thread display state. Negative targets acknowledge a verified readback. */
final class DriverPreview {
    private long stamp, deadline, fade, start;
    private int base, target, previousBase;
    private long previousDeadline;
    private float initialOpacity = 1f;
    private boolean confirmed, reached;

    void clear(long now) {
        stamp = Math.max(now, stamp);
        target = 0;
    }

    void receive(long sent, int from, int to, long now) {
        if (sent <= stamp || sent > now || now - sent > 300_000_000L) return;
        stamp = sent;
        if (to < 0) {
            if (target != 0 && target == -to && from == base) confirmed = true;
            return;
        }
        if (!ClimateDial.valid(false, from) || !ClimateDial.valid(false, to)) {
            clear(sent);
            return;
        }
        boolean active = target != 0 && now < deadline;
        if (!active || fade != 0) {
            initialOpacity = active ? opacity(now) : 1f;
            start = now;
        }
        // A fresh car read can already equal the last command while the stock
        // TextView is one command behind. Carry only that specific predecessor.
        if (!active || (from != target && from != base)) previousBase = 0;
        else if (from != base) {
            previousBase = reached ? 0 : base;
            previousDeadline = deadline;
        }
        base = from;
        target = to;
        deadline = sent + 1_200_000_000L;
        fade = 0;
        confirmed = reached = false;
    }

    int value(int actual, long now) {
        if (previousBase != 0 && actual != previousBase) previousBase = 0;
        boolean lagging = previousBase != 0 && now < previousDeadline;
        if (target == 0 || now >= deadline || (!lagging && actual != target && (actual != base || reached))) {
            clear(now);
            return 0;
        }
        // On a reversal the pre-command label may already equal the new goal.
        if (actual == target && base != target && (!lagging || confirmed)) reached = true;
        if (confirmed && reached && fade == 0) fade = now;
        if (fade != 0 && now - fade >= 160_000_000L) target = 0;
        return target;
    }

    float opacity(long now) {
        // Ease in once per turn sequence, then ease out after native readback.
        if (fade == 0) return initialOpacity + (.82f - initialOpacity) * smooth((now - start) / 90_000_000f);
        return .82f + .18f * smooth((now - fade) / 160_000_000f);
    }

    private static float smooth(float t) {
        t = Math.max(0f, Math.min(1f, t));
        return t * t * (3 - 2 * t);
    }

    boolean active() { return target != 0; }
}
