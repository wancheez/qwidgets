package ru.wancheez.b216widgets;

import java.util.Map;

/** Feed the class selected by the real launcher allowlist into the DEX check. */
public final class FirmwareTest {
    public static void main(String[] hashes) throws ReflectiveOperationException {
        String launcher = hashes[0], climate = hashes[1], vehicle = hashes[2];
        String bluetooth = StockCardHook.LAUNCHER_BLUETOOTH.get(launcher);
        assert bluetooth != null : "Unsupported launcher " + launcher;
        assert NativeControls.supported(NativeControls.CLIMATE, climate) : "Unsupported climate " + climate;
        assert NativeControls.supported(NativeControls.VEHICLE, vehicle) : "Unsupported VehicleCenter " + vehicle;
        if (hashes.length == 4) {
            assert ClusterMediaHook.APK_HASHES.contains(hashes[3]) : "Unsupported SystemService " + hashes[3];
        }

        assert !NativeControls.supported(NativeControls.CLIMATE, vehicle);
        assert !NativeControls.supported(NativeControls.VEHICLE, climate);
        assert !NativeControls.supported("unknown", climate);
        String unknown = "0".repeat(64);
        assert !StockCardHook.LAUNCHER_BLUETOOTH.containsKey(unknown);
        assert !NativeControls.supported(NativeControls.CLIMATE, unknown);
        assert !NativeControls.supported(NativeControls.VEHICLE, unknown);
        assert !ClusterMediaHook.APK_HASHES.contains(unknown);
        checkSources(bluetooth);
        System.out.println(bluetooth);
    }

    // Expose only the selected Bluetooth class. USB has the same package and a different type.
    private static void checkSources(String bluetooth) throws ReflectiveOperationException {
        String base = "com.tinnove.mediacenter.cards.";
        Map<String, Class<?>> classes = Map.of(
                base + "enums.PKG", Pkg.class,
                base + "enums.PKG$DEFAULT", Empty.class,
                base + "enums." + bluetooth, Bluetooth.class,
                base + "repos.GlobalRepo", Repo.class,
                "kotlinx.coroutines.flow.StateFlow", Repo.class);
        ClassLoader loader = new ClassLoader() {
            @Override public Class<?> loadClass(String name) throws ClassNotFoundException {
                if (!classes.containsKey(name)) throw new ClassNotFoundException(name);
                return classes.get(name);
            }
        };
        StockSources sources = new StockSources(loader, base, bluetooth, Map.of(), null);
        assert !sources.isBluetooth(sources.current());
        sources.activation().invoke(Repo.INSTANCE, new Bluetooth());
        assert sources.isBluetooth(sources.current());
    }

    public static class Pkg {
        public static final Pkg Companion = new Pkg();
        public Pkg[] values() { return new Pkg[]{new Empty(), new Bluetooth(), new Pkg()}; }
        public String getPackageName() { return "com.tinnove.mediacenter"; }
        public int getSourceType() { return this instanceof Bluetooth ? 1 : 2; }
    }

    public static final class Empty extends Pkg {}
    public static final class Bluetooth extends Pkg {}

    public static final class Repo {
        public static final Repo INSTANCE = new Repo();
        private Pkg current = new Pkg();
        public void active(Pkg pkg) { current = pkg; }
        public Repo getActivePkg() { return this; }
        public Pkg getValue() { return current; }
    }
}
