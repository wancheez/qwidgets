package ru.wancheez.b216widgets;

import java.io.IOException;
import java.util.Properties;
import org.json.JSONArray;
import org.json.JSONObject;

final class StableRelease {
    final String version, notes, url;
    final long size;
    final boolean prerelease;
    final String bundledHash;
    private static final long MAX_SIZE = 64L * 1024 * 1024;
    private static final String VERSION = "[0-9]+[.][0-9]+[.][0-9]+(?:-[0-9A-Za-z-]+(?:[.][0-9A-Za-z-]+)*)?";

    private StableRelease(String version, String notes, String url, long size, boolean prerelease, String bundledHash) {
        this.version = version;
        this.notes = notes;
        this.url = url;
        this.size = size;
        this.prerelease = prerelease;
        this.bundledHash = bundledHash;
    }

    static boolean previewInstalled(String version) {
        return version != null && version.contains("-") && version.matches(VERSION);
    }

    // Only the signed app's own assets can supply a same-code replacement.
    static StableRelease rollback(Properties info, String installed) throws IOException {
        String version = info.getProperty("version", "");
        String hash = info.getProperty("sha256", "");
        long size;
        try {
            size = Long.parseLong(info.getProperty("size", ""));
        } catch (NumberFormatException invalid) {
            throw new IOException("Неизвестный размер стабильной сборки");
        }
        if (!previewInstalled(installed) || !version.matches(VERSION) || version.contains("-")
                || !newer(installed, version) || size <= 0 || size > MAX_SIZE || !hash.matches("[a-f0-9]{64}"))
            throw new IOException("Нет подходящей стабильной сборки для отката");
        return new StableRelease(version, "", null, size, false, hash);
    }

    boolean rollback() { return bundledHash != null; }

    boolean acceptsCode(String installed, long currentCode, long nextCode) {
        if (!rollback()) return nextCode > currentCode;
        return previewInstalled(installed) && newer(installed, version) && nextCode == currentCode;
    }

    private static int comparePart(String a, String b) {
        boolean x = a.matches("[0-9]+"), y = b.matches("[0-9]+");
        if (x != y) return x ? -1 : 1;
        if (!x) return a.compareTo(b);
        return new java.math.BigInteger(a).compareTo(new java.math.BigInteger(b));
    }

    static boolean newer(String candidate, String installed) {
        String[] a = candidate.split("-", 2), b = installed.split("-", 2);
        String[] left = a[0].split("[.]"), right = b[0].split("[.]");
        for (int i = 0; i < 3; i++) {
            int diff = comparePart(left[i], right[i]);
            if (diff != 0) return diff > 0;
        }
        // A final release follows all pre-release builds of the same version.
        if (a.length != b.length) return a.length == 1;
        if (a.length == 1) return false;
        left = a[1].split("[.]");
        right = b[1].split("[.]");
        for (int i = 0; i < Math.min(left.length, right.length); i++) {
            int diff = comparePart(left[i], right[i]);
            if (diff != 0) return diff > 0;
        }
        return left.length > right.length;
    }

    // Keep only one release in SharedPreferences, as for the stable endpoint.
    static JSONObject select(JSONArray page, JSONObject best) {
        for (int i = 0; i < page.length(); i++) {
            JSONObject item = page.optJSONObject(i);
            if (item == null || item.optBoolean("draft", true)) continue;
            String tag = item.optString("tag_name");
            if (!tag.matches("v" + VERSION)) continue;
            String version = tag.substring(1);
            String current = best == null ? null : best.optString("tag_name").substring(1);
            if (current != null && !newer(version, current)
                    && !(version.equals(current) && best.optBoolean("prerelease") && !item.optBoolean("prerelease")))
                continue;
            try {
                fromAssets(item, version);
                best = item;
            } catch (IOException | org.json.JSONException incomplete) {
                // A release may be visible before the checksum upload finishes.
            }
        }
        return best;
    }

    static StableRelease parse(String json, String installed, boolean includePreviews) throws Exception {
        JSONObject data = new JSONObject(json);
        if (data.getBoolean("draft")) return null;
        String tag = data.getString("tag_name");
        if (!tag.matches("v" + VERSION)) throw new IOException("Неизвестный формат версии");
        if (!includePreviews && (data.getBoolean("prerelease") || tag.contains("-"))) return null;
        String version = tag.substring(1);
        if (!newer(version, installed)) return null;
        return fromAssets(data, version);
    }

    private static StableRelease fromAssets(JSONObject data, String version)
            throws IOException, org.json.JSONException {
        String tag = "v" + version;
        String name = "QWidgets-" + version + ".apk";
        String url = "https://github.com/wancheez/qwidgets/releases/download/" + tag + "/" + name;
        JSONArray files = data.getJSONArray("assets");
        long size = 0;
        boolean checksum = false;
        for (int i = 0; i < files.length(); i++) {
            JSONObject file = files.getJSONObject(i);
            String link = file.optString("browser_download_url");
            if (link.equals(url)) size = file.getLong("size");
            if (link.equals(url + ".sha256")) checksum = true;
        }
        if (!checksum || size <= 0 || size > MAX_SIZE)
            throw new IOException("Проверьте APK и файл SHA-256 в релизе");
        return new StableRelease(version, data.optString("body", "").trim(), url, size,
                data.getBoolean("prerelease") || version.contains("-"), null);
    }
}
