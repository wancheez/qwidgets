package ru.wancheez.b216widgets;

import android.app.ActivityManager;
import android.content.Context;
import android.os.CpuUsageInfo;
import android.os.Environment;
import android.os.HardwarePropertiesManager;
import android.os.StatFs;
import android.os.SystemClock;
import java.io.BufferedReader;
import java.io.File;
import java.io.FileReader;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import ru.wancheez.b216widgets.SystemMetrics.*;

/** Worker-only reads under the launcher's own permissions. */
final class SystemReader {
    private static final File CPU = new File("/sys/devices/system/cpu");
    private static final File THERMAL = new File("/sys/class/thermal");
    private final Context app;
    private final Source source;
    private final Cpu cpu;
    private List<File> sensors;
    private boolean hardwareDenied;
    int delayMs;

    SystemReader(Context app, Source source) {
        this.app = app;
        this.source = source;
        cpu = source == Source.CPU ? new Cpu() : null;
    }

    SystemMetrics read() {
        delayMs = source.pollMs;
        try {
            switch (source) {
                case MEMORY:
                    ActivityManager.MemoryInfo info = new ActivityManager.MemoryInfo();
                    app.getSystemService(ActivityManager.class).getMemoryInfo(info);
                    return SystemMetrics.capacity(info.availMem, info.totalMem);
                case STORAGE:
                    StatFs fs = new StatFs(Environment.getDataDirectory().getPath());
                    return SystemMetrics.capacity(fs.getAvailableBytes(), fs.getTotalBytes());
                case UPTIME: return new SystemMetrics(SystemClock.elapsedRealtime());
                case CPU:
                    Ticks ticks = Ticks.parse(line(new File("/proc/stat")));
                    if (ticks == null) ticks = hardwareTicks();
                    if (ticks != null) return cpu.sample(ticks, SystemClock.elapsedRealtime());
                    break;
                case TEMPERATURE: case FREQUENCY:
                    boolean thermal = source == Source.TEMPERATURE;
                    if (thermal) {
                        double degrees = hardwareTemperature();
                        if (Double.isFinite(degrees)) return new SystemMetrics(degrees);
                    }
                    if (sensors == null) sensors = sensors(thermal ? THERMAL : CPU, thermal);
                    double value = maximum(sensors, thermal);
                    if (Double.isFinite(value)) return new SystemMetrics(value);
                    sensors = null;
                    break;
            }
        } catch (RuntimeException unavailable) {
            // OEM services can be absent, starting up or restricted to privileged callers.
        }
        if (cpu != null) cpu.sample(null, SystemClock.elapsedRealtime());
        delayMs = 60_000;
        return SystemMetrics.MISSING;
    }

    private Ticks hardwareTicks() {
        if (hardwareDenied) return null;
        HardwarePropertiesManager hw = app.getSystemService(HardwarePropertiesManager.class);
        if (hw == null) return null;
        CpuUsageInfo[] cores;
        try { cores = hw.getCpuUsages(); }
        catch (SecurityException denied) { hardwareDenied = true; return null; }
        if (cores == null || cores.length > Long.SIZE) return null;
        long total = 0, busy = 0, mask = 0;
        for (int i = 0; i < cores.length; i++) {
            CpuUsageInfo core = cores[i];
            if (core == null || core.getTotal() <= 0) continue;
            if (core.getActive() < 0 || core.getActive() > core.getTotal()) return null;
            mask |= 1L << i;
            busy += core.getActive();
            total += core.getTotal();
        }
        return mask == 0 ? null : new Ticks(busy, total, mask);
    }

    private double hardwareTemperature() {
        if (hardwareDenied) return Double.NaN;
        try {
            HardwarePropertiesManager hw = app.getSystemService(HardwarePropertiesManager.class);
            if (hw == null) return Double.NaN;
            float[] values = hw.getDeviceTemperatures(HardwarePropertiesManager.DEVICE_TEMPERATURE_CPU,
                    HardwarePropertiesManager.TEMPERATURE_CURRENT);
            double max = Double.NEGATIVE_INFINITY;
            if (values != null) for (float value : values)
                if (validTemperature(value)) max = Math.max(max, value);
            return max;
        } catch (SecurityException denied) {
            hardwareDenied = true;
        } catch (RuntimeException unsupported) {
            // A vendor HAL may not implement temperature reporting.
        }
        return Double.NaN;
    }

    private static String line(File file) {
        try (BufferedReader input = new BufferedReader(new FileReader(file), 256)) {
            return input.readLine();
        } catch (IOException | SecurityException unavailable) { return null; }
    }

    static List<File> sensors(File root, boolean thermal) {
        List<File> files = new ArrayList<>();
        if (!thermal) {
            File[] policies = new File(root, "cpufreq").listFiles();
            if (policies != null) for (File policy : policies)
                if (policy.getName().matches("policy[0-9]+")) files.add(policy);
            if (!files.isEmpty()) return files;
        }
        File[] entries = root.listFiles();
        if (entries != null) for (File dir : entries) {
            if (thermal && dir.getName().startsWith("thermal_zone")) {
                String type = line(new File(dir, "type"));
                if (type != null && type.trim().toLowerCase(Locale.ROOT).matches("(?:.*[-_ ]|big|little)?cpu.*"))
                    files.add(dir);
            } else if (!thermal && dir.getName().matches("cpu[0-9]+")) {
                files.add(new File(dir, "cpufreq"));
            }
        }
        return files;
    }

    private static boolean validTemperature(double celsius) {
        return celsius >= -50 && celsius <= 150;
    }

    static double maximum(List<File> files, boolean thermal) {
        double max = Double.NEGATIVE_INFINITY;
        for (File dir : files) {
            String text = line(new File(dir, thermal ? "temp" : "scaling_cur_freq"));
            if (!thermal && text == null) text = line(new File(dir, "cpuinfo_cur_freq"));
            if (text == null) continue;
            try {
                long raw = Long.parseLong(text.trim());
                // Linux thermal zones report millidegrees, cpufreq reports kHz.
                double n = thermal ? raw / 1000.0 : raw / 1_000_000.0;
                if (thermal ? validTemperature(n) : n > 0 && n <= 10) max = Math.max(max, n);
            } catch (NumberFormatException ignored) { }
        }
        return max;
    }
}
