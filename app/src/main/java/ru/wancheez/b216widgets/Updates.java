package ru.wancheez.b216widgets;

import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageInstaller;
import android.net.Uri;
import android.provider.Settings;

final class Updates {
    private final SettingsActivity activity;
    private final SharedPreferences prefs;
    private final String version;
    private volatile UpdateDownload task;
    private volatile boolean foreground;
    private StableRelease awaitingPermission;
    StableRelease release;
    String status = "Проверка ещё не выполнялась";
    boolean downloading;

    Updates(SettingsActivity activity, String version) {
        this.activity = activity;
        this.version = version;
        prefs = activity.getSharedPreferences("updates", Context.MODE_PRIVATE);
        String previous = prefs.getString("installed", version);
        prefs.edit().putString("installed", version).apply();
        if (!previous.equals(version)) {
            prefs.edit().remove("error").apply();
            new android.app.AlertDialog.Builder(activity).setTitle("QWidgets обновлён")
                    .setMessage("Перезагрузите ГУ, чтобы применить изменения модуля LSPosed.")
                    .setPositiveButton("Понятно", null).show();
        }
        try {
            if (prefs.contains("latest")) accept(prefs.getString("latest", ""));
        } catch (Exception invalid) {
            prefs.edit().remove("checked").remove("latest").apply();
        }
    }

    boolean automatic() { return prefs.getBoolean("auto", true); }
    boolean previews() { return prefs.getBoolean("previews", false); }

    void togglePreviews() {
        if (downloading) return;
        if (task != null) task.cancel();
        task = null;
        release = null;
        prefs.edit().putBoolean("previews", !previews()).remove("latest").remove("checked").apply();
        check(true);
    }

    boolean busy() { return task != null; }

    void toggle() {
        prefs.edit().putBoolean("auto", !automatic()).apply();
        if (automatic()) check(false);
        activity.render();
    }

    void resume() {
        foreground = true;
        if (prefs.contains("error")) {
            status = prefs.getString("error", "");
            prefs.edit().remove("error").apply();
        }
        if (awaitingPermission != null) {
            StableRelease selected = awaitingPermission;
            awaitingPermission = null;
            if (activity.getPackageManager().canRequestPackageInstalls()) download(selected);
            else status = "Разрешите установку из QWidgets и повторите попытку";
        } else if (automatic()) check(false);
    }

    void pause() { foreground = false; }

    private void accept(String json) throws Exception {
        release = json.isEmpty() ? null : StableRelease.parse(json, version, previews());
        status = json.isEmpty() ? "Выпусков пока нет"
                : release == null ? "Установлена актуальная версия" : "Доступно обновление";
    }

    void check(boolean manual) {
        long age = System.currentTimeMillis() - prefs.getLong("checked", 0);
        if (busy() || (!manual && age >= 0 && age < 86400000L)) return;
        UpdateDownload request = new UpdateDownload();
        task = request;
        boolean includePreviews = previews();
        status = "Проверяем GitHub…";
        prefs.edit().putLong("checked", System.currentTimeMillis()).apply();
        if (manual) activity.render();
        new Thread(() -> {
            try {
                String json = request.latest(includePreviews);
                activity.runOnUiThread(() -> {
                    if (task != request) return;
                    try {
                        accept(json);
                        prefs.edit().putString("latest", json).putLong("checked", System.currentTimeMillis()).apply();
                    } catch (Exception invalid) {
                        status = "Не удалось проверить данные выпуска";
                    }
                    complete();
                });
            } catch (Exception failure) { failed(request, failure); }
        }, "QWidgets-check").start();
    }

    void rollback() {
        if (downloading || !StableRelease.previewInstalled(version)) return;
        // An offline rollback must not wait for the startup check on GitHub.
        if (task != null) task.cancel();
        UpdateDownload request = new UpdateDownload();
        task = request;
        Context app = activity.getApplicationContext();
        new Thread(() -> {
            try {
                StableRelease stable = UpdateDownload.bundled(app, version);
                activity.runOnUiThread(() -> {
                    if (task != request) return;
                    status = "Для возврата доступна стабильная версия " + stable.version;
                    complete();
                    if (!foreground || activity.isFinishing()) return;
                    new android.app.AlertDialog.Builder(activity)
                            .setTitle("Вернуться к QWidgets " + stable.version + "?")
                            .setMessage("Настройки и виджеты сохранятся. Предварительные обновления будут отключены.")
                            .setNegativeButton("Отмена", null)
                            .setPositiveButton("Установить", (dialog, which) -> download(stable))
                            .show();
                });
            } catch (Exception failure) { failed(request, failure); }
        }, "QWidgets-rollback").start();
    }

    void download(StableRelease selected) {
        if (busy() || selected == null) return;
        if (!activity.getPackageManager().canRequestPackageInstalls()) {
            try {
                awaitingPermission = selected;
                activity.startActivity(new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                        Uri.parse("package:" + activity.getPackageName())));
            } catch (RuntimeException blocked) {
                awaitingPermission = null;
                status = "ГУ не позволяет открыть разрешение на установку приложений";
                activity.render();
            }
            return;
        }
        UpdateDownload request = new UpdateDownload();
        task = request;
        downloading = true;
        status = selected.rollback() ? "Подготовка стабильной версии…" : "Загрузка…";
        activity.render();
        Context app = activity.getApplicationContext();
        new Thread(() -> {
            try {
                PackageInstaller.Session session = request.prepare(app, selected, percent ->
                        activity.runOnUiThread(() -> {
                            if (task != request) return;
                            status = percent == 100 ? "Проверяем APK…"
                                    : (selected.rollback() ? "Подготовка " : "Загрузка ") + percent + "%";
                            activity.progress(status);
                        }));
                boolean install = task == request && foreground;
                try {
                    UpdateDownload.finish(app, session, install, selected.rollback());
                } catch (RuntimeException blocked) {
                    throw new java.io.IOException("Не удалось открыть установщик Android", blocked);
                }
                activity.runOnUiThread(() -> {
                    if (task != request) return;
                    status = install ? "APK проверен. Подтвердите установку в Android" : "Загрузка отменена";
                    complete();
                });
            } catch (Exception failure) { failed(request, failure); }
        }, "QWidgets-download").start();
    }

    private void failed(UpdateDownload request, Exception failure) {
        activity.runOnUiThread(() -> {
            if (task != request) return;
            status = failure.getClass() == java.io.IOException.class && failure.getMessage() != null
                    ? failure.getMessage() : "Ошибка обновления. Проверьте подключение и повторите попытку";
            complete();
        });
    }

    void cancel() {
        if (task != null) task.cancel();
        status = "Загрузка отменена";
        complete();
    }

    private void complete() {
        downloading = false;
        task = null;
        if (foreground) activity.refreshUpdates();
    }
}
