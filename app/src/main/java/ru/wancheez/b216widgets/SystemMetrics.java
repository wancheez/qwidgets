package ru.wancheez.b216widgets;

import java.util.Arrays;
import java.util.Locale;
import ru.wancheez.b216widgets.WidgetSpec.Kind;

/** One snapshot per source. Both capacity cells use the same available/total pair. */
final class SystemMetrics {
    enum Source {
        CPU(2000), TEMPERATURE(10_000), FREQUENCY(2000), UPTIME(10_000), MEMORY(10_000), STORAGE(60_000);

        final int pollMs;
        Source(int pollMs) { this.pollMs = pollMs; }
    }

    static final int HISTORY = 60_000 / Source.CPU.pollMs;
    static final SystemMetrics MISSING = new SystemMetrics(Double.NaN);
    private static final long GIB = 1L << 30;
    private final double value, used;
    final float[] history;

    SystemMetrics(double value) { this(value, Double.NaN, null); }

    private SystemMetrics(double value, double used, float[] history) {
        this.value = value;
        this.used = used;
        this.history = history;
    }

    static SystemMetrics capacity(long available, long total) {
        if (total <= 0 || available < 0 || available > total) return MISSING;
        return new SystemMetrics(available / (double) GIB, (total - available) * 100.0 / total, null);
    }

    double number(Kind kind) {
        return kind == Kind.memoryUsed || kind == Kind.storageUsed ? used : value;
    }

    String label(Kind kind) {
        double n = number(kind);
        if (!Double.isFinite(n)) return "—";
        switch (kind) {
            case cpuLoad: case memoryUsed: case storageUsed: return Math.round(n) + " %";
            case memoryAvailable: case storageAvailable:
                if (n < 1) return Math.round(n * 1024) + " МБ";
                return String.format(Locale.ROOT, "%.1f ГБ", n);
            case cpuTemperature: return Math.round(n) + " °C";
            case cpuFrequency: return String.format(Locale.ROOT, "%.2f ГГц", n);
            case uptime:
                long minutes = (long) n / 60_000;
                return String.format(Locale.ROOT, "%02d:%02d", minutes / 60, minutes % 60);
            default: throw new IllegalArgumentException(kind.name());
        }
    }

    static SystemMetrics example(Source source) {
        switch (source) {
            case CPU: return new SystemMetrics(32, Double.NaN, new float[] {
                    21, 28, 17, 26, 42, 30, 26, 46, 34, 30, 35, 21, 17, 40, 61,
                    78, 42, 35, 38, 28, 30, 26, 48, 63, 48, 36, 44, 28, 23, 32});
            case TEMPERATURE: return new SystemMetrics(54);
            case FREQUENCY: return new SystemMetrics(1.86);
            case UPTIME: return new SystemMetrics(138 * 60_000);
            case MEMORY: return capacity(3200L << 20, 8 * GIB);
            case STORAGE: return capacity(47 * GIB, 112 * GIB);
            default: throw new AssertionError(source);
        }
    }

    static final class Ticks {
        final long busy, total, cores;
        Ticks(long busy, long total, long cores) {
            this.busy = busy;
            this.total = total;
            this.cores = cores;
        }

        // Aggregate /proc/stat line. guest and guest_nice are already in user and nice.
        static Ticks parse(String line) {
            if (line == null) return null;
            String[] fields = line.trim().split("\\s+");
            if (fields.length < 5 || !fields[0].equals("cpu")) return null;
            long total = 0, idle = 0;
            try {
                for (int i = 1; i < fields.length && i <= 8; i++) {
                    long ticks = Long.parseLong(fields[i]);
                    if (ticks < 0) return null;
                    total = Math.addExact(total, ticks);
                    if (i == 4 || i == 5) idle += ticks;
                }
            } catch (NumberFormatException | ArithmeticException invalid) { return null; }
            return new Ticks(total - idle, total, 0);
        }
    }

    static final class Cpu {
        private Ticks last;
        private long at;
        private final float[] samples = new float[HISTORY];
        private int size;

        SystemMetrics sample(Ticks current, long now) {
            Ticks before = last;
            long gap = now - at;
            last = current;
            at = now;
            // Do not average across sleep, missing reads or a change of counter source.
            if (before != null && current != null && before.cores == current.cores
                    && gap > 0 && gap <= Source.CPU.pollMs * 3L) {
                long busy = current.busy - before.busy, total = current.total - before.total;
                if (total > 0 && busy >= 0 && busy <= total) {
                    double percent = 100.0 * busy / total;
                    if (size == HISTORY) {
                        size--;
                        System.arraycopy(samples, 1, samples, 0, size);
                    }
                    samples[size++] = (float) percent;
                    return new SystemMetrics(percent, Double.NaN, Arrays.copyOf(samples, size));
                }
            }
            size = 0;
            return MISSING;
        }
    }
}
