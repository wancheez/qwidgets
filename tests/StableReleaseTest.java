package ru.wancheez.b216widgets;

import java.io.IOException;
import java.util.Properties;
import org.json.JSONArray;
import org.json.JSONObject;

public final class StableReleaseTest {
    private static void rejectRollback(Properties info, String installed) {
        try {
            StableRelease.rollback(info, installed);
            throw new AssertionError("Invalid rollback accepted: " + installed + " " + info);
        } catch (IOException expected) { }
    }

    private static void testRollback() throws IOException {
        String beta = "1.1.2-beta.4";
        Properties info = new Properties();
        info.setProperty("version", "1.1.1");
        info.setProperty("size", "456000");
        info.setProperty("sha256", "a".repeat(64));
        StableRelease stable = StableRelease.rollback(info, beta);
        assert stable.rollback() && !stable.prerelease && stable.url == null;
        assert stable.version.equals("1.1.1") && stable.size == 456000;
        assert stable.acceptsCode(beta, 26, 26);
        assert !stable.acceptsCode(beta, 26, 22);
        assert !stable.acceptsCode(beta, 26, 27);
        assert !stable.acceptsCode("1.1.2", 26, 26);
        for (String installed : new String[]{null, "—", "beta", "1.1.2", "1.1.0-beta.3"})
            rejectRollback(info, installed);
        for (String[] bad : new String[][]{{"version", "1.1.1-rc.2"}, {"version", "1.1.3"},
                {"version", "v1.1.1"}, {"sha256", "bad"}, {"size", "-1"}, {"size", "67108865"},
                {"size", "unknown"}}) {
            Properties invalid = new Properties(info);
            invalid.setProperty(bad[0], bad[1]);
            rejectRollback(invalid, beta);
        }
    }

    public static void main(String[] args) throws Exception {
        testRollback();
        String url = "https://github.com/wancheez/qwidgets/releases/download/v1.0.10/QWidgets-1.0.10.apk";
        JSONArray assets = new JSONArray()
                .put(new JSONObject().put("browser_download_url", url).put("size", 1234))
                .put(new JSONObject().put("browser_download_url", url + ".sha256"));
        JSONObject data = new JSONObject().put("tag_name", "v1.0.10").put("assets", assets)
                .put("draft", false).put("prerelease", false).put("body", "Новости");
        StableRelease release = StableRelease.parse(data.toString(), "1.0.9", false);
        assert !release.rollback() && release.acceptsCode("1.0.9-beta.1", 25, 26);
        assert !release.acceptsCode("1.0.9-beta.1", 25, 25);
        assert !release.acceptsCode("1.0.9-beta.1", 25, 24);
        assert release.notes.equals("Новости") && release.size == 1234 && release.url.equals(url);
        assert StableRelease.parse(data.toString(), "1.0.10", false) == null;
        assert StableRelease.parse(data.toString(), "1.1.0", false) == null;
        for (String flag : new String[]{"draft", "prerelease"}) {
            assert StableRelease.parse(data.put(flag, true).toString(), "1.0.2", false) == null;
            data.put(flag, false);
        }
        JSONObject beta = new JSONObject(data.toString().replace("1.0.10", "1.1.0-beta.10"))
                .put("prerelease", true);
        JSONObject older = new JSONObject(beta.toString().replace("beta.10", "beta.2"));
        JSONObject draft = new JSONObject(beta.toString().replace("1.1.0", "2.0.0")).put("draft", true);
        JSONObject incomplete = new JSONObject(beta.toString().replace("1.1.0", "3.0.0"));
        incomplete.getJSONArray("assets").remove(1);
        assert StableRelease.select(new JSONArray().put(draft).put(incomplete), null) == null;
        JSONObject best = StableRelease.select(new JSONArray().put(older).put(data), null);
        assert StableRelease.select(new JSONArray().put(beta).put(draft).put(incomplete), best) == beta;
        assert StableRelease.parse(beta.toString(), "1.0.10", false) == null;
        assert StableRelease.parse(beta.toString(), "1.1.0-beta.2", true).prerelease;
        assert StableRelease.parse(beta.toString(), "1.1.0", true) == null;
        assert StableRelease.parse(data.toString(), "1.0.10-rc.2", false) != null;
        JSONObject flagged = new JSONObject(data.toString()).put("prerelease", true);
        assert StableRelease.parse(flagged.toString(), "1.0.9", true).prerelease;
        assert StableRelease.select(new JSONArray().put(flagged).put(data), null) == data;
        JSONObject stable = new JSONObject(data.toString().replace("1.0.10", "1.1.0"));
        assert StableRelease.select(new JSONArray().put(stable).put(beta), null) == stable;
        assets.remove(1);
        try {
            StableRelease.parse(data.toString(), "1.0.2", false);
            throw new AssertionError("Missing checksum accepted");
        } catch (IOException expected) {
            System.out.println("Stable and pre-release selection and checksum asset passed");
        }
    }
}
