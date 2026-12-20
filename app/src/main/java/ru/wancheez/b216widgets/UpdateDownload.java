package ru.wancheez.b216widgets;

import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageInfo;
import android.content.pm.PackageInstaller;
import android.content.pm.PackageManager;
import java.io.*;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.security.*;
import java.util.Arrays;
import java.util.Properties;
import java.util.function.IntConsumer;
import javax.net.ssl.HttpsURLConnection;

final class UpdateDownload {
    private static final String RELEASES = "https://api.github.com/repos/wancheez/qwidgets/releases";
    private static final String LATEST = RELEASES + "/latest";
    private volatile boolean cancelled;
    private volatile HttpsURLConnection active;

    void cancel() {
        cancelled = true;
        HttpsURLConnection connection = active;
        if (connection != null) new Thread(connection::disconnect).start();
    }

    private void check() throws InterruptedIOException {
        if (cancelled) throw new InterruptedIOException();
    }

    private boolean fetch(String url, OutputStream out, long limit, IntConsumer progress) throws IOException {
        check();
        HttpsURLConnection connection = (HttpsURLConnection) new URL(url).openConnection();
        active = connection;
        try {
            connection.setConnectTimeout(10000);
            connection.setReadTimeout(15000);
            connection.setRequestProperty("User-Agent", "QWidgets");
            connection.setUseCaches(false);
            int code = connection.getResponseCode();
            if (code == 404 && LATEST.equals(url)) return false;
            if (code != 200) throw new IOException("GitHub вернул код " + code);
            try (InputStream input = connection.getInputStream()) {
                copy(input, out, limit, progress);
            }
            return true;
        } finally {
            active = null;
            connection.disconnect();
        }
    }

    private void copy(InputStream input, OutputStream out, long limit, IntConsumer progress) throws IOException {
        byte[] buffer = new byte[32768];
        long total = 0;
        int last = -1;
        for (int n; (n = input.read(buffer)) != -1;) {
            check();
            total += n;
            if (total > limit) throw new IOException("Превышен размер файла");
            out.write(buffer, 0, n);
            int percent = (int) (total * 100 / limit);
            if (progress != null && percent != last) {
                progress.accept(percent);
                last = percent;
            }
        }
        if (progress != null && total != limit) throw new IOException("APK загружен не полностью");
    }

    static StableRelease bundled(Context context, String version) throws IOException {
        Properties info = new Properties();
        try (InputStream in = context.getAssets().open("rollback.properties")) {
            info.load(in);
        } catch (FileNotFoundException missing) {
            throw new IOException("В этой сборке нет стабильной версии для отката");
        }
        return StableRelease.rollback(info, version);
    }

    String latest(boolean includePreviews) throws Exception {
        if (includePreviews) {
            org.json.JSONObject best = null;
            for (int page = 1; ; page++) {
                ByteArrayOutputStream body = new ByteArrayOutputStream();
                fetch(RELEASES + "?per_page=30&page=" + page, body, 2 * 1024 * 1024, null);
                org.json.JSONArray items = new org.json.JSONArray(body.toString("UTF-8"));
                if (page == 1 && items.length() == 0) return "";
                best = StableRelease.select(items, best);
                if (items.length() < 30) break;
            }
            if (best == null) throw new IOException("Нет выпусков с подходящим APK и SHA-256");
            return best.toString();
        }
        ByteArrayOutputStream data = new ByteArrayOutputStream();
        if (!fetch(LATEST, data, 512 * 1024, null)) return "";
        return data.toString("UTF-8");
    }

    PackageInstaller.Session prepare(Context context, StableRelease release, IntConsumer progress)
            throws Exception {
        String expected = release.bundledHash;
        if (!release.rollback()) {
            ByteArrayOutputStream checksum = new ByteArrayOutputStream();
            fetch(release.url + ".sha256", checksum, 4096, null);
            expected = checksum.toString("UTF-8").trim().split("\\s+")[0];
        }
        File apk = File.createTempFile("update-", ".apk", context.getCacheDir());
        try {
            MessageDigest hash = MessageDigest.getInstance("SHA-256");
            try (OutputStream out = new DigestOutputStream(new FileOutputStream(apk), hash)) {
                if (release.rollback()) {
                    try (InputStream in = context.getAssets().open("rollback.apk")) {
                        copy(in, out, release.size, progress);
                    }
                } else fetch(release.url, out, release.size, progress);
            }
            StringBuilder actual = new StringBuilder();
            for (byte b : hash.digest()) actual.append(String.format("%02x", b & 255));
            if (!expected.equalsIgnoreCase(actual.toString())) throw new IOException("Не совпадает SHA-256");
            PackageManager pm = context.getPackageManager();
            PackageManager.PackageInfoFlags flags = PackageManager.PackageInfoFlags.of(
                    PackageManager.GET_SIGNING_CERTIFICATES);
            PackageInfo installed = pm.getPackageInfo(context.getPackageName(), flags);
            PackageInfo next = pm.getPackageArchiveInfo(apk.getPath(), flags);
            if (next == null || !installed.packageName.equals(next.packageName)
                    || !release.version.equals(next.versionName)
                    || !release.acceptsCode(installed.versionName, installed.getLongVersionCode(), next.getLongVersionCode()))
                throw new IOException("Неверный пакет или версия APK");
            if (next.signingInfo == null || installed.signingInfo == null || !Arrays.equals(
                    installed.signingInfo.getApkContentsSigners(), next.signingInfo.getApkContentsSigners()))
                throw new IOException("Подпись APK отличается от установленной");
            check();
            PackageInstaller installer = pm.getPackageInstaller();
            PackageInstaller.SessionParams params = new PackageInstaller.SessionParams(
                    PackageInstaller.SessionParams.MODE_FULL_INSTALL);
            params.setAppPackageName(installed.packageName);
            params.setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_REQUIRED);
            int id = installer.createSession(params);
            try {
                PackageInstaller.Session session = installer.openSession(id);
                try (InputStream in = new FileInputStream(apk);
                     OutputStream out = session.openWrite("base.apk", 0, release.size)) {
                    in.transferTo(out);
                    session.fsync(out);
                    check();
                } catch (Exception failure) {
                    session.close();
                    throw failure;
                }
                return session;
            } catch (Exception failure) {
                installer.abandonSession(id);
                throw failure;
            }
        } finally {
            apk.delete();
        }
    }

    static void finish(Context context, PackageInstaller.Session session, boolean install, boolean rollback) {
        try (PackageInstaller.Session opened = session) {
            if (install) {
                Intent callback = new Intent(context, InstallResult.class);
                SharedPreferences prefs = context.getSharedPreferences("updates", Context.MODE_PRIVATE);
                boolean restore = rollback && prefs.getBoolean("previews", false);
                callback.putExtra(InstallResult.RESTORE_PREVIEWS, restore);
                PendingIntent result = PendingIntent.getBroadcast(context, restore ? 1 : 0, callback,
                        PendingIntent.FLAG_MUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
                // The old release handles SUCCESS after replacement, so switch channels
                // before commit and restore the previous choice on failure/cancellation.
                try {
                    if (rollback && !prefs.edit().putBoolean("previews", false)
                            .remove("checked").remove("latest").commit())
                        throw new IllegalStateException("Не удалось сохранить настройки обновления");
                    opened.commit(result.getIntentSender());
                } catch (RuntimeException failure) {
                    if (restore) prefs.edit().putBoolean("previews", true).apply();
                    opened.abandon();
                    throw failure;
                }
            } else opened.abandon();
        }
    }
}
