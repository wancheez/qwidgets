package ru.q05local.stockcard;

import android.content.Context;
import android.view.View;
import java.io.*;
import java.security.MessageDigest;
import java.util.Locale;
import java.util.concurrent.CopyOnWriteArrayList;
import de.robv.android.xposed.*;
import de.robv.android.xposed.callbacks.XC_LoadPackage;

/** B216 extensions; the QWidgets launcher hook owns catalog registration. */
public final class StockCardHook {
    public static boolean installHost(XC_LoadPackage.LoadPackageParam load) {
        if (EnergySource.PACKAGE.equals(load.packageName)) { EnergySource.install(load); return true; }
        if (VehicleEqualizer.SOUND_PACKAGE.equals(load.packageName)) { VehicleEqualizer.install(load); return true; }
        if (NativeControls.accepts(load)) NativeSurfaceHost.install(load);
        return false;
    }

    public void installLauncher(ClassLoader loader) {
        installPhoneFavorites(loader);
        PhoneFavoritesBackup.install(loader);
        WheelClient.install();
    }

    public static boolean holding(View item) {
        return item.findViewWithTag(ClimateCard.HOLD) != null
                || item.findViewWithTag(RadioCard.CATALOG_TAG) != null;
    }

    public static View card(Context context, String kind, boolean preview) {
        return new CardFrame(() -> {
            switch (kind) {
                case "energy": return new EnergyCard(context, preview);
                case "presets": return new ClimateCard(context, preview);
                case "wipers": return new NativeSurfaceCard(context, CardLayout.IDS[1], preview);
                case "comfort": return new NativeSurfaceCard(context, CardLayout.IDS[2], preview);
                case "navigator": return new NavigatorCard(context, preview);
                case "media": return new MediaCard(context, preview);
                default: throw new IllegalArgumentException(kind);
            }
        }, preview);
    }

    public static void refresh(View view) {
        if (view instanceof CardFrame) ((CardFrame)view).refreshTheme();
    }

    private void installPhoneFavorites(ClassLoader loader) {
        try {
            XposedHelpers.findAndHookMethod("com.autopai.card.bean.SaveCardInfo", loader,
                    "getFrequentContactsItemList", new XC_MethodHook() {
                @Override protected void afterHookedMethod(MethodHookParam param) {
                    if (!(param.getResult() instanceof CopyOnWriteArrayList<?>)) return;
                    // B216 prunes unmatched numbers even during a partial PBAP download.
                    // Isolate structural changes only in that coroutine. Shared entries
                    // still receive name updates. The editor keeps the real per-phone list.
                    if (PhoneFavoritesBackup.fromSync()) {
                        param.setResult(new CopyOnWriteArrayList<>(
                                (CopyOnWriteArrayList<?>) param.getResult()));
                    }
                }
            });
        } catch (RuntimeException | LinkageError failure) {
            XposedBridge.log("Q05StockCard: phone favorites hook unavailable");
        }
    }

    static String sha256(String path) throws Exception {
        MessageDigest digest = MessageDigest.getInstance("SHA-256");
        try (FileInputStream input = new FileInputStream(path)) {
            byte[] bytes = new byte[65536];
            int count;
            while ((count = input.read(bytes)) != -1) digest.update(bytes, 0, count);
        }
        StringBuilder hex = new StringBuilder();
        for (byte value : digest.digest()) hex.append(String.format(Locale.ROOT, "%02x", value & 255));
        return hex.toString();
    }
}
