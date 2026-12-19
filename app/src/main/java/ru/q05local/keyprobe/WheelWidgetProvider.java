package ru.q05local.keyprobe;

import android.content.*;
import android.content.pm.*;
import android.database.Cursor;
import android.net.Uri;
import android.os.*;
import java.io.FileInputStream;
import java.security.MessageDigest;
import java.util.Arrays;

public class WheelWidgetProvider extends ContentProvider {
    private static final String HOME = "com.tinnove.launcher";
    private static final String APK = "6c9222306af43c32741677020c83b05d6b3f58cb775e8258cce61c7955109f50";
    private String verified;

    private synchronized boolean trusted(Context c) {
        try {
            int uid = Binder.getCallingUid();
            if (!HOME.equals(getCallingPackage()) || !WheelBoot.supported()) return false;
            PackageManager pm = c.getPackageManager();
            int flags = PackageManager.GET_SIGNING_CERTIFICATES;
            PackageInfo info = pm.getPackageInfo(HOME, flags);
            if (info.applicationInfo.uid != uid || info.signingInfo == null) return false;
            String path = info.applicationInfo.sourceDir;
            String key = uid + ":" + path + ":" + info.lastUpdateTime;
            if (key.equals(verified)) return true;
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            try (FileInputStream in = new FileInputStream(path)) {
                byte[] buf = new byte[65536];
                for (int n; (n = in.read(buf)) > 0;) digest.update(buf, 0, n);
            }
            if (!APK.equals(String.format("%064x", new java.math.BigInteger(1, digest.digest())))) return false;
            PackageInfo pinned = pm.getPackageArchiveInfo(path, flags);
            if (pinned == null || pinned.signingInfo == null || !HOME.equals(pinned.packageName)
                    || !Arrays.equals(info.signingInfo.getApkContentsSigners(),
                                      pinned.signingInfo.getApkContentsSigners())) return false;
            verified = key;
            return true;
        } catch (Exception e) { return false; }
    }

    protected void settings(Context c, String method, Bundle result) {}

    @Override public Bundle call(String method, String arg, Bundle extras) {
        Context c = getContext();
        if (WheelHost.EMBEDDED && "compatible".equals(method) && Binder.getCallingUid() == 0) {
            long identity = Binder.clearCallingIdentity();
            try {
                Bundle reply = new Bundle();
                reply.putBoolean("compatible", WheelActions.compatible(c));
                return reply;
            } finally { Binder.restoreCallingIdentity(identity); }
        }
        if (WheelHost.EMBEDDED && "migrate".equals(method) && Binder.getCallingUid() == 0) {
            synchronized (WheelBoot.class) {
                SharedPreferences prefs = c.getSharedPreferences("wheel", 0);
                if (!prefs.getBoolean("integrated", false)) {
                    int flags = Integer.parseInt(arg);
                    if (flags < 0 || flags > 31) throw new IllegalArgumentException();
                    int choices = flags & WheelRequest.BOTH;
                    if (!prefs.edit().putBoolean("auto", choices != 0)
                            .putInt("choices", choices == 0 ? WheelRequest.BOTH : choices)
                            .putBoolean("badge", (flags & 8) != 0)
                            .putBoolean("integrated", true).commit()) throw new IllegalStateException();
                }
                Bundle done = new Bundle();
                done.putBoolean("migrated", true);
                return done;
            }
        }
        if (!trusted(c)) throw new SecurityException();
        long token = Binder.clearCallingIdentity();
        try {
            synchronized (WheelBoot.class) {
                Bundle result = new Bundle();
                SharedPreferences setup = c.getSharedPreferences("ProbeActivity", 0);
                if (setup.getBoolean("pendingRemoval", false)) {
                    result.putBoolean("pendingRemoval", true);
                    return result;
                }
                long activated = WheelHost.EMBEDDED
                        ? (c.getSharedPreferences("wheel", 0).getBoolean("integrated", false) ? 1 : 0)
                        : setup.getLong("activated_version", 0);
                if (WheelHost.EMBEDDED && activated == 0) return result;
                if ("retryRoller".equals(method)) {
                    if (WheelBoot.enabled(c) && (WheelBoot.choices(c) & WheelRequest.CLIMATE) != 0)
                        RollerService.retryRoller();
                    method = "ensure";
                }
                result.putLong("activatedVersion", activated);
                settings(c, method, result);
                if (method.startsWith("wash")) method = "status";
                if (method.startsWith("climate") || method.startsWith("star")) {
                    int next = WheelRequest.choose(method, WheelBoot.enabled(c) ? WheelBoot.choices(c) : 0);
                    if (activated != 0 && next != 0) {
                        c.getSharedPreferences("wheel", 0).edit().putInt("choices", next).apply();
                    }
                    method = next == 0 ? "disable" : "enable";
                }
                int op = WheelRequest.operation(method, WheelBoot.enabled(c), activated > 0, RollerService.controlling());
                if ("disable".equals(method)) WheelBoot.save(c, false);
                if ("enable".equals(method) && activated > 0) WheelBoot.save(c, true);
                try {
                    if (op == WheelRequest.START)
                        c.startForegroundService(new Intent(c, RollerService.class).setAction("auto"));
                    if (op == WheelRequest.STOP) c.stopService(new Intent(c, RollerService.class));
                } catch (RuntimeException e) {
                    result.putString("error", e.getClass().getSimpleName());
                }
                if ("enable".equals(method)) RollerService.refreshChoices();
                int selected = WheelBoot.enabled(c) ? WheelBoot.choices(c) : 0;
                result.putBoolean("climate", (selected & WheelRequest.CLIMATE) != 0);
                if ((selected & WheelRequest.CLIMATE) != 0)
                    result.putString("rollerIssue", RollerService.rollerIssue());
                result.putBoolean("star", (selected & WheelRequest.STAR) != 0);
                result.putBoolean("auto", WheelBoot.enabled(c));
                result.putBoolean("running", RollerService.running());
                result.putBoolean("controls", RollerService.controlling());
                return result;
            }
        } finally { Binder.restoreCallingIdentity(token); }
    }

    @Override public boolean onCreate() { return true; }
    @Override public String getType(Uri u) { return null; }
    @Override public Cursor query(Uri u, String[] p, String s, String[] a, String o) { return null; }
    @Override public Uri insert(Uri u, ContentValues v) { throw new UnsupportedOperationException(); }
    @Override public int update(Uri u, ContentValues v, String s, String[] a) { throw new UnsupportedOperationException(); }
    @Override public int delete(Uri u, String s, String[] a) { throw new UnsupportedOperationException(); }
}
