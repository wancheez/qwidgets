package ru.q05local.stockcard;

import android.content.Context;
import android.content.res.Configuration;

final class WidgetTheme {
    static final int LIGHT_ACTIVE_CONTROL = 0xfff78b27;
    static boolean isLight(Context context) {
        try {
            Class<?> type = context.getClassLoader().loadClass("com.openos.skin.WTSkinManager");
            Object manager = type.getMethod("get").invoke(null);
            Object night = type.getMethod("getNightMode").invoke(manager);
            if (night instanceof Boolean) return !(Boolean) night;
        } catch (ReflectiveOperationException | RuntimeException | LinkageError unavailable) {
            // Use Android's theme when the OEM manager is absent.
        }
        return (context.getResources().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK)
                == Configuration.UI_MODE_NIGHT_NO;
    }

    private WidgetTheme() {}
}
