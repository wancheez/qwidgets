package ru.wancheez.b216widgets;

/** One opportunity per boot or screen-off/on cycle. All times use elapsedRealtime. */
final class Autoplay {
    private boolean asleep;
    private boolean previous;
    private long since = -1;
    private long restoreSince = -1;
    private String pendingSource;
    private long confirmUntil;

    void boot(int boot, int handled, boolean interactive, boolean playing, long now) {
        asleep = !interactive;
        if (boot >= 0 && boot != handled && interactive) begin(playing, now);
    }

    void sleep() {
        asleep = true;
        cancel();
    }

    boolean wake(boolean playing, long now) {
        if (!asleep) return false;
        asleep = false;
        begin(playing, now);
        return true;
    }

    private void begin(boolean playing, long now) {
        previous = playing;
        since = restoreSince = now;
    }

    void cancel() {
        since = restoreSince = -1;
        cancelConfirmation();
    }

    void cancelConfirmation() { pendingSource = null; }

    // A cold player can create its session after the launcher restores the card.
    // Only the first PLAYING event after our own Play command may confirm it.
    void sentPlay(String pkg, long now) {
        pendingSource = pkg;
        confirmUntil = now + 15000L;
    }

    boolean confirmPlaying(String pkg, long now) {
        boolean matches = pendingSource != null && pendingSource.equals(pkg) && now <= confirmUntil;
        cancelConfirmation();
        return matches;
    }

    boolean playingAtStartup(MusicOptions options, long now) {
        return since >= 0 && pendingSource == null && restoring(options, now);
    }

    void consumePlay() { since = -1; }

    // Let a late phone connection settle, but do not police later source changes.
    boolean restoring(MusicOptions options, long now) {
        long window = 15000L + (options.enabled(previous) ? options.seconds * 1000L : 0L);
        return restoreSince >= 0 && now - restoreSince <= window;
    }

    long remaining(MusicOptions options, long now) {
        if (since < 0 || !options.enabled(previous)) return -1;
        return Math.max(0, since + options.seconds * 1000L - now);
    }
}
