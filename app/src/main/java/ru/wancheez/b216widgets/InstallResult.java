package ru.wancheez.b216widgets;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageInstaller;
import android.widget.Toast;

public final class InstallResult extends BroadcastReceiver {
    static final String RESTORE_PREVIEWS = "ru.wancheez.b216widgets.RESTORE_PREVIEWS";
    @Override public void onReceive(Context context, Intent intent) {
        int status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE);
        if (status == PackageInstaller.STATUS_SUCCESS) return;
        if (status == PackageInstaller.STATUS_PENDING_USER_ACTION) {
            Intent confirm = intent.getParcelableExtra(Intent.EXTRA_INTENT, Intent.class);
            if (confirm != null) {
                try {
                    context.startActivity(confirm.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
                    return;
                } catch (RuntimeException unavailable) {
                    status = PackageInstaller.STATUS_FAILURE_BLOCKED;
                }
            }
        }
        String message = status == PackageInstaller.STATUS_FAILURE_ABORTED
                ? "Установка отменена" : "Android не установил обновление. Код " + status;
        android.content.SharedPreferences.Editor prefs = context.getSharedPreferences("updates", 0).edit();
        if (intent.getBooleanExtra(RESTORE_PREVIEWS, false)) prefs.putBoolean("previews", true);
        prefs.putString("error", message).apply();
        Toast.makeText(context, message, Toast.LENGTH_LONG).show();
    }
}
