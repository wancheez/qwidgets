package ru.q05local.keyprobe;

import android.os.Build;
import de.robv.android.xposed.IXposedHookLoadPackage;
import de.robv.android.xposed.callbacks.XC_LoadPackage;

/** Install only the two command receivers. CAR events use StockCarInput. */
public final class CarInputHook implements IXposedHookLoadPackage {
    @Override public void handleLoadPackage(XC_LoadPackage.LoadPackageParam pkg) {
        if (!"B216".equals(Build.MODEL) || !pkg.packageName.equals(pkg.processName)) return;
        if (WheelEndpoint.CORE.equals(pkg.packageName) || WheelEndpoint.SYSTEM.equals(pkg.packageName))
            WheelEndpoint.install(pkg.packageName, pkg.classLoader);
    }
}
