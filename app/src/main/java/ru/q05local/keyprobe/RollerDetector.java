package ru.q05local.keyprobe;

import java.util.ArrayDeque;
import java.util.Arrays;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** B216 observation only. All times are Android uptime milliseconds. */
final class RollerDetector {
    private static final Pattern KEY = Pattern.compile(
            "RX_MCU:2100 (00 3[DE]|01 6[BC]) 0([01]), len: 3, ch: ([0-9A-F]{1,2}), sn: (\\d{1,2})\\b");
    private static final Pattern MODE = Pattern.compile(
            "RX_MCU:09FF 06 0([0-3]), len: 2, ch: [0-9A-F]{1,2}, sn: \\d+\\b");
    private final long start;
    private final java.util.function.IntConsumer onStep;
    private final ArrayDeque<String> history = new ArrayDeque<>();
    private final int[] last = new int[16], ordinal = new int[16];
    private final long[] read = new long[16];
    private final int[] steps = new int[4];
    private final boolean[] pressed = new boolean[4];
    private final long[] pressedAt = new long[4];
    private final String[] names = {"Левый ↑", "Левый ↓", "Правый ↑", "Правый ↓"};
    private int unique, duplicates, held, mode = -1, dropped, samples, uncertain, rightKeys;
    private long total;
    private String latest = "Жду вращения", delay = "нет пар";
    private final Pair[] pairs = {new Pair(), new Pair()};

    RollerDetector(long now) {
        this(now, ignored -> {});
    }

    RollerDetector(long now, java.util.function.IntConsumer callback) {
        onStep = callback;
        start = now;
        Arrays.fill(last, -1);
    }

    private void note(long time, String line) {
        if (history.size() == 160) {
            history.removeFirst();
            dropped++;
        }
        history.addLast("+" + (time - start) + " ms " + line);
    }

    synchronized void line(String text, long now) {
        if (text.contains("RX_MCU:09FF")) {
            Matcher mirror = MODE.matcher(text);
            if (mirror.find()) {
                mode = Integer.parseInt(mirror.group(1));
                note(now, "mirror=" + mode);
            }
            return;
        }
        if (!text.contains("RX_MCU:2100")) return;
        Matcher m = KEY.matcher(text);
        if (!m.find()) return;
        int sn = Integer.parseInt(m.group(4));
        if (sn > 15) return;
        int code = Integer.parseInt(m.group(1).replace(" ", ""), 16);
        int i = code == 363 ? 0 : code == 364 ? 1 : code == 62 ? 2 : 3;
        boolean down = m.group(2).equals("1");
        int signature = 2 * i + (down ? 1 : 0);
        String detail = "scan=" + code + " state=" + m.group(2) + " ch=" + m.group(3) + " sn=" + sn;
        // A second transport can repeat a whole down/up pair. Do not merge different SNs.
        if (last[sn] == signature && unique - ordinal[sn] < 15 && now - read[sn] <= 750) {
            duplicates++;
            note(now, detail + " duplicate");
            return;
        }
        last[sn] = signature;
        read[sn] = now;
        ordinal[sn] = ++unique;
        if (down && pressed[i] && now - pressedAt[i] <= 750) {
            held++;
            note(now, detail + " repeated-down");
            return;
        }
        pressed[i] = down;
        note(now, detail);
        if (!down) return;
        pressedAt[i] = now;
        steps[i]++;
        latest = names[i] + " · +" + (now - start) + " мс";
        if (i < 2 && (mode == -1 || mode == 0)) onStep.accept(i == 0 ? 1 : -1);
        if (i >= 2) pairs[i-2].add(false, now, now);
    }

    synchronized void car(int scan, long event, long now) {
        if ((scan != 62 && scan != 61) || event < start || event > now) return;
        note(now, "CAR scan=" + scan + " event=+" + (event - start));
        rightKeys++;
        pairs[scan == 62 ? 0 : 1].add(true, event, now);
    }

    // Require one isolated observation on each side, including when log lines arrive in batches.
    private final class Pair {
        int keys, frames;
        long key, frame, updated;
        void add(boolean car, long time, long now) {
            flush(now, false);
            updated = now;
            if (car) { key = time; keys++; }
            else { frame = time; frames++; }
        }
        void flush(long now, boolean stop) {
            if (keys + frames == 0 || (!stop && now - updated < 1500)) return;
            long diff = frame - key;
            if (keys == 1 && frames == 1 && diff >= 0 && diff <= 1500) {
                total += diff;
                samples++;
                delay = diff + " мс · среднее " + total / samples + " мс (" + samples + ")";
                note(now, "log-CAR=" + diff + " ms");
            } else {
                uncertain++;
                note(now, "unmatched CAR=" + keys + " MCU=" + frames
                        + (keys == 1 && frames == 1 ? " delta=" + diff : ""));
            }
            keys = frames = 0;
        }
    }

    synchronized void restartStream() {
        mode = -1;
        Arrays.fill(last, -1);
        Arrays.fill(pressed, false);
    }

    synchronized void action(long now, String message) {
        note(now, "wheel " + message);
    }

    synchronized String counters() {
        return "Левый  ↑ " + steps[0] + "   ↓ " + steps[1]
                + "     Правый  ↑ " + steps[2] + "   ↓ " + steps[3];
    }

    synchronized String summary(long now, boolean stop) {
        for (Pair p : pairs) p.flush(now, stop);
        return latest + "\n" + counters()
                + "\nДубли пакетов " + duplicates + " · повторы нажатия " + held
                + "\nЖурнал − CAR  " + delay + "\nCAR " + rightKeys + " · без точной пары " + uncertain
                + " · режим зеркала " + (mode < 0 ? "неизвестен" : mode);
    }

    synchronized String report(long now, boolean stop) {
        return "\nФоновый детектор B216\n" + summary(now, stop) + "\nПропущено старых строк " + dropped
                + "\n" + String.join("\n", history) + "\n";
    }
}
