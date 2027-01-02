package ru.wancheez.b216widgets;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.stream.Stream;
import ru.wancheez.b216widgets.SystemMetrics.*;
import ru.wancheez.b216widgets.WidgetSpec.Kind;

public final class SystemMetricsTest {
    public static void main(String[] args) throws Exception {
        cpu();
        labels();
        sensors();
        System.out.println("System metrics, counter resets, CPU history and sensor selection passed");
    }

    private static void cpu() {
        for (String line : new String[]{null, "", "cpu0 1 1 1 1", "cpu 1 2 3", "cpu 1 2 3 x", "cpu 1 2 -3 4",
                "cpu 9223372036854775807 1 2 3"}) assert Ticks.parse(line) == null;
        Ticks a = Ticks.parse("cpu  10 5 15 60 10 0 0 0 3 2");
        Ticks b = Ticks.parse("cpu\t20 8 20 110 20 7 10 5 12 4");
        assert a.total == 100 && a.busy == 30;
        assert b.total == 200 && b.busy == 70;
        Cpu cpu = new Cpu();
        assert cpu.sample(a, 0) == SystemMetrics.MISSING;
        SystemMetrics sample = cpu.sample(b, 2000);
        assert sample.label(Kind.cpuLoad).equals("40 %");
        assert sample.history.length == 1 && sample.history[0] == 40;
        for (int i = 1; i <= 30; i++) {
            sample = cpu.sample(new Ticks(70 + i, 200 + i, 0), 2000 + i * 2000);
            assert sample.label(Kind.cpuLoad).equals("100 %");
        }
        assert sample.history.length == 30 && sample.history[0] == 100;
        assert cpu.sample(new Ticks(100, 235, 0), 64_000).label(Kind.cpuLoad).equals("0 %");
        assert cpu.sample(a, 66_000) == SystemMetrics.MISSING; // counter reset
        assert cpu.sample(b, 86_000) == SystemMetrics.MISSING; // sleep
        assert cpu.sample(new Ticks(200, 400, 3), 88_000) == SystemMetrics.MISSING; // source change
        assert cpu.sample(new Ticks(220, 500, 3), 90_000).history.length == 1;
        assert cpu.sample(null, 92_000) == SystemMetrics.MISSING;
        assert cpu.sample(a, 94_000) == SystemMetrics.MISSING;
        assert cpu.sample(a, 96_000) == SystemMetrics.MISSING;
    }

    private static void labels() {
        for (Kind kind : Kind.values()) if (kind.system != null) {
            assert SystemMetrics.MISSING.label(kind).equals("—");
            assert !SystemMetrics.example(kind.system).label(kind).equals("—");
        }
        long gb = 1L << 30;
        SystemMetrics ram = SystemMetrics.capacity(3 * gb, 8 * gb);
        assert ram.label(Kind.memoryAvailable).equals("3.0 ГБ");
        assert ram.label(Kind.memoryUsed).equals("63 %");
        assert SystemMetrics.capacity(gb / 4, gb).label(Kind.storageAvailable).equals("256 МБ");
        assert SystemMetrics.capacity(0, gb).label(Kind.storageUsed).equals("100 %");
        assert SystemMetrics.capacity(gb, gb).label(Kind.memoryUsed).equals("0 %");
        assert SystemMetrics.capacity(-1, gb) == SystemMetrics.MISSING;
        assert SystemMetrics.capacity(0, 0) == SystemMetrics.MISSING;
        assert SystemMetrics.capacity(10, 9) == SystemMetrics.MISSING;
        assert new SystemMetrics(1505 * 60_000L).label(Kind.uptime).equals("25:05");
        assert new SystemMetrics(1.812).label(Kind.cpuFrequency).equals("1.81 ГГц");
        assert new SystemMetrics(52.6).label(Kind.cpuTemperature).equals("53 °C");
    }

    private static void sensors() throws Exception {
        Path root = Files.createTempDirectory("qwidgets-sensors");
        try {
            file(root, "thermal_zone0/type", "battery");
            file(root, "thermal_zone0/temp", "80000");
            file(root, "thermal_zone1/type", "CPU-thermal");
            file(root, "thermal_zone1/temp", "41000");
            file(root, "thermal_zone2/type", "cpu0-usr");
            file(root, "thermal_zone2/temp", "51300");
            file(root, "thermal_zone3/type", "cpu1-usr");
            file(root, "thermal_zone3/temp", "999999");
            file(root, "thermal_zone4/type", "gpu");
            file(root, "thermal_zone4/temp", "62000");
            assert maximum(root, true) == 51.3;
            assert !Double.isFinite(maximum(root, false));
            file(root, "cpu0/cpufreq/scaling_cur_freq", "720000");
            assert maximum(root, false) == 0.72;
            file(root, "cpufreq/policy0/scaling_cur_freq", "invalid");
            file(root, "cpufreq/policy4/scaling_cur_freq", "1728000");
            file(root, "cpufreq/policy6/scaling_cur_freq", "2200000");
            assert maximum(root, false) == 2.2;
            file(root, "cpufreq/policy7/cpuinfo_cur_freq", "2400000");
            assert maximum(root, false) == 2.4;
        } finally {
            try (Stream<Path> paths = Files.walk(root)) {
                for (Path path : (Iterable<Path>) paths.sorted(Comparator.reverseOrder())::iterator)
                    Files.delete(path);
            }
        }
    }

    private static void file(Path root, String path, String value) throws Exception {
        Path target = root.resolve(path);
        Files.createDirectories(target.getParent());
        Files.writeString(target, value + "\n");
    }

    private static double maximum(Path root, boolean thermal) {
        return SystemReader.maximum(SystemReader.sensors(root.toFile(), thermal), thermal);
    }
}
