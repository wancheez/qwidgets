package ru.q05local.keyprobe;

import android.os.Build;
import android.widget.TextView;
import java.lang.reflect.Field;
import de.robv.android.xposed.*;
import de.robv.android.xposed.callbacks.XC_LoadPackage;

/** B216's permanent dock label is separate from the transient gesture picker. */
public final class DriverTemperatureHook implements IXposedHookLoadPackage {
    @Override public void handleLoadPackage(XC_LoadPackage.LoadPackageParam pkg) throws Throwable {
        if (!"B216".equals(Build.MODEL) || !"com.android.systemui".equals(pkg.packageName)
                || !pkg.packageName.equals(pkg.processName)) return;
        install(pkg.classLoader);
    }

    private void install(ClassLoader loader) throws Throwable {
        String items = "com.tinnove.systemui.hvacwidget.item.";
        Class<?> driver = loader.loadClass(items + "DriverTempButtonControlView");
        Class<?> button = loader.loadClass(items + "base.TempButtonControlView");
        Field label = XposedHelpers.findField(button, "mCurrentTempView");
        XposedHelpers.findAndHookMethod(button, "initView", new XC_MethodHook() {
            @Override protected void afterHookedMethod(MethodHookParam p) throws Throwable {
                if (!p.hasThrowable() && driver.isInstance(p.thisObject)) {
                    TextView text = (TextView)label.get(p.thisObject);
                    if (text != null) DriverDockLabel.bind(text);
                }
            }
        });
    }
}
