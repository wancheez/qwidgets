package ru.wancheez.b216widgets;

import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ActivityInfo;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.graphics.drawable.Drawable;
import android.view.View;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.Toast;
import java.text.Collator;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.Executor;
import ru.wancheez.b216widgets.WidgetSpec.Block;

final class AppShortcuts {
    static final Executor loader = WidgetCaches.local;
    final ComponentName component;
    final String label;
    private static volatile List<AppShortcuts> catalog;
    private static volatile List<String> players;
    private static volatile List<String> previousPlayers = List.of();
    private static volatile Context playerContext;
    private static volatile int revision;
    private static final android.util.LruCache<String, Drawable.ConstantState> icons =
            new android.util.LruCache<>(48);

    static synchronized void invalidate() {
        revision++;
        catalog = null;
        players = null;
        icons.evictAll();
        Context app = playerContext;
        if (app != null) loader.execute(() -> players(app));
    }

    static List<String> cachedPlayers() {
        return previousPlayers;
    }

    static List<String> players(Context context) {
        playerContext = context.getApplicationContext();
        WidgetCaches.install(context);
        int start = revision;
        List<String> cached = players;
        if (cached != null) return cached;
        List<String> result = new ArrayList<>();
        for (String pkg : MediaPackages.PLAYERS) {
            if (context.getPackageManager().getLaunchIntentForPackage(pkg) != null) result.add(pkg);
        }
        List<String> snapshot = List.copyOf(result);
        synchronized (AppShortcuts.class) {
            if (revision == start) previousPlayers = players = snapshot;
        }
        return snapshot;
    }

    static Drawable cachedIcon(Context context, String key) {
        Drawable.ConstantState cached = icons.get(key);
        return cached == null ? null : cached.newDrawable(context.getResources()).mutate();
    }

    static Drawable icon(Context context, String pkg, ComponentName component)
            throws PackageManager.NameNotFoundException {
        int start = revision;
        String key = component == null ? pkg : component.flattenToString();
        Drawable cached = cachedIcon(context, key);
        if (cached != null) return cached;
        PackageManager pm = context.getPackageManager();
        Drawable result;
        if (component == null) result = pm.getApplicationIcon(pkg);
        else {
            ResolveInfo info = resolve(context, component);
            if (info == null) return null;
            result = info.loadIcon(pm);
        }
        synchronized (AppShortcuts.class) {
            if (revision == start && result != null && result.getConstantState() != null)
                icons.put(key, result.getConstantState());
        }
        return result;
    }

    void bindIcon(android.widget.TextView row) {
        row.setTag(component);
        row.setCompoundDrawables(null, null, null, null);
        Context app = row.getContext().getApplicationContext();
        loader.execute(() -> {
            try {
                Drawable image = icon(app, component.getPackageName(), component);
                if (image == null) return;
                row.post(() -> {
                    if (!component.equals(row.getTag())) return;
                    int side = CardFrame.dp(app, 44);
                    image.setBounds(0, 0, side, side);
                    row.setCompoundDrawables(image, null, null, null);
                });
            } catch (PackageManager.NameNotFoundException | RuntimeException unavailable) {
                // App removed while the chooser was open.
            }
        });
    }

    private AppShortcuts(PackageManager pm, ResolveInfo info) {
        ActivityInfo activity = info.activityInfo;
        component = new ComponentName(activity.packageName, activity.name);
        label = info.loadLabel(pm).toString().trim();
    }

    private static Intent launcher() {
        return new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER);
    }

    static List<AppShortcuts> installed(Context app) {
        WidgetCaches.install(app);
        int start = revision;
        List<AppShortcuts> cached = catalog;
        if (cached != null) return cached;
        PackageManager pm = app.getPackageManager();
        List<AppShortcuts> result = new ArrayList<>();
        Set<ComponentName> seen = new HashSet<>();
        for (ResolveInfo info : pm.queryIntentActivities(launcher(), PackageManager.ResolveInfoFlags.of(0))) {
            if (!info.activityInfo.exported || !info.activityInfo.enabled) continue;
            AppShortcuts entry = new AppShortcuts(pm, info);
            if (seen.add(entry.component)) result.add(entry);
        }
        Collator order = Collator.getInstance();
        result.sort((a, b) -> order.compare(a.label, b.label));
        List<AppShortcuts> snapshot = List.copyOf(result);
        synchronized (AppShortcuts.class) {
            if (revision == start) catalog = snapshot;
        }
        return snapshot;
    }

    // Only allow current launcher entries, even if a saved component has changed after an update.
    private static ResolveInfo resolve(Context context, ComponentName component) {
        if (component == null) return null;
        Intent intent = launcher().setPackage(component.getPackageName());
        for (ResolveInfo info : context.getPackageManager().queryIntentActivities(intent,
                PackageManager.ResolveInfoFlags.of(0))) {
            ActivityInfo a = info.activityInfo;
            if (a.exported && a.enabled && component.equals(new ComponentName(a.packageName, a.name))) return info;
        }
        return null;
    }

    static View bind(LinearLayout cell, Block block, boolean preview) {
        Context context = cell.getContext();
        ImageView image = new ImageView(context);
        image.setScaleType(ImageView.ScaleType.FIT_CENTER);
        int inset = CardFrame.dp(context, 12);
        image.setPadding(inset, inset, inset, inset);
        image.setImageResource(android.R.drawable.sym_def_app_icon);
        image.setContentDescription(block.label);
        ComponentName target = block.component == null ? null : ComponentName.unflattenFromString(block.component);
        loader.execute(() -> {
            Drawable icon = null;
            try {
                if (target != null) icon = icon(context, target.getPackageName(), target);
            } catch (PackageManager.NameNotFoundException | RuntimeException unavailable) {
                android.util.Log.w("QWidgets", "shortcut icon unavailable");
            }
            Drawable loaded = icon;
            image.post(() -> {
                if (loaded == null) image.setAlpha(.4f);
                else image.setImageDrawable(loaded);
            });
        });
        if (!preview) cell.setOnClickListener(v -> {
            try {
                if (resolve(context, target) != null) {
                    context.startActivity(Intent.makeMainActivity(target)
                            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED));
                    return;
                }
            } catch (RuntimeException unavailable) {
                NativeSurfaceHost.log("shortcut launch unavailable");
            }
            Toast.makeText(context, "Приложение недоступно", Toast.LENGTH_SHORT).show();
        });
        return image;
    }
}
