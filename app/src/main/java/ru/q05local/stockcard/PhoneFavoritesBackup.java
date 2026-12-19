package ru.q05local.stockcard;

import android.content.Context;
import android.content.SharedPreferences;
import java.util.Locale;
import org.json.JSONArray;
import org.json.JSONObject;
import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedBridge;
import de.robv.android.xposed.XposedHelpers;

final class PhoneFavoritesBackup {
    private static final String SP = "com.autopai.card.uitl.SpUtil";
    private static final String STORE = "q05_phone_favorites";

    static void install(ClassLoader loader) {
        try {
            XposedHelpers.findAndHookMethod(SP, loader, "putString", Context.class,
                    String.class, String.class, new BackupHook(true));
            XposedHelpers.findAndHookMethod(SP, loader, "getString", Context.class,
                    String.class, new BackupHook(false));
        } catch (RuntimeException | LinkageError error) {
            XposedBridge.log("Q05StockCard: phone backup hooks unavailable");
        }
    }

    private static final class BackupHook extends XC_MethodHook {
        final boolean writing;
        BackupHook(boolean writing) { this.writing = writing; }

        @Override protected void afterHookedMethod(MethodHookParam param) {
            if (param.hasThrowable()) return;
            try {
                String address = (String) param.args[1];
                if (address == null) return;
                String key = address.replace(":", "").replace("-", "").toUpperCase(Locale.ROOT);
                if (!key.matches("[0-9A-F]{12}") || key.equals("000000000000")
                        || key.equals("FFFFFFFFFFFF") || key.equals("020000000000")) return;
                Context context = (Context) param.args[0];
                SharedPreferences backup = context.getSharedPreferences(STORE, Context.MODE_PRIVATE);
                String value = (String) (writing ? param.args[2] : param.getResult());
                int count = size(value);
                if (writing) {
                    // Only explicit edits can erase the backup, never a PBAP refresh.
                    if (fromSync()) return;
                    if (count == 0) backup.edit().remove(key).apply();
                    else if (count > 0) backup.edit().putString(key, value).apply();
                } else if (count > 0) {
                    // Seed existing favorites on the first connection after upgrading.
                    if (!backup.contains(key)) backup.edit().putString(key, value).apply();
                } else if (value == null || value.isEmpty() || count == 0) {
                    String saved = backup.getString(key, null);
                    if (size(saved) > 0) param.setResult(saved);
                }
            } catch (Exception ignored) {
                XposedBridge.log("Q05StockCard: phone backup skipped");
            }
        }
    }

    static boolean fromSync() {
        for (StackTraceElement frame : Thread.currentThread().getStackTrace()) {
            String owner = frame.getClassName();
            if (owner.startsWith("com.autopai.card.manager.PhoneBookManager$updateContacts$")
                    || ("com.autopai.card.manager.PhoneBookManager".equals(owner)
                        && "updateContacts".equals(frame.getMethodName()))) return true;
        }
        return false;
    }

    private static int size(String json) throws Exception {
        if (json == null || json.isEmpty()) return -1;
        JSONArray entries = new JSONObject(json).optJSONArray("frequentContactsItemList");
        if (entries == null || entries.length() > 3) return -1;
        for (int i = 0; i < entries.length(); i++) {
            if (entries.optJSONObject(i) == null) return -1;
        }
        return entries.length();
    }
}
