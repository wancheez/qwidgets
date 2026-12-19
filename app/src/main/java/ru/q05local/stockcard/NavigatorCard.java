package ru.q05local.stockcard;

import android.content.Context;
import android.app.ActivityManager;
import android.app.ActivityOptions;
import android.content.ComponentName;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.content.res.ColorStateList;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Rect;
import android.graphics.SurfaceTexture;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.net.Uri;
import android.hardware.display.DisplayManager;
import android.hardware.display.VirtualDisplay;
import android.os.Handler;
import android.os.Looper;
import android.view.Display;
import android.view.Gravity;
import android.view.Surface;
import android.view.TextureView;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;
import de.robv.android.xposed.XposedBridge;
import de.robv.android.xposed.XposedHelpers;

final class NavigatorCard extends FrameLayout implements TextureView.SurfaceTextureListener {
    private final boolean light = WidgetTheme.isLight(getContext());
    private static final String PACKAGE = "ru.yandex.yandexnavi";
    private static final int MAP_WIDTH = 560, MAP_HEIGHT = 315, MAP_DENSITY = 140;
    private static final String EXPANDED = "expanded";
    private final Handler main = new Handler(Looper.getMainLooper());
    private final Runnable connect = this::connectMap;
    private final Runnable confirm = this::confirmMap;
    private final Rect visibleMap = new Rect();
    private boolean visible, opening, hasFrame, confirmed, inCardViewport;
    private final android.view.ViewTreeObserver.OnPreDrawListener trackViewport = () -> {
        boolean inViewport = getLocalVisibleRect(visibleMap);
        if (inViewport != inCardViewport) {
            inCardViewport = inViewport;
            if (!opening) {
                if (inViewport) scheduleMap(); else detachOutput();
            }
        }
        return true;
    };
    private final LinearLayout content;
    private final TextView action;
    private final TextureView map;
    private final android.content.SharedPreferences preferences;
    private boolean expanded;
    // The task stays on this display when the launcher recycles the card.
    private static VirtualDisplay display;
    private static NavigatorCard owner;
    private static int taskId = -1, displayHeight;
    private static ComponentName mapActivity;
    private Surface output;
    private int checks;

    NavigatorCard(Context context, boolean preview) {
        super(context);
        preferences = context.getSharedPreferences("q05_navigator_card", Context.MODE_PRIVATE);
        expanded = !preview && preferences.getBoolean(EXPANDED, false);
        setBackground(CardFrame.background(context));
        setClipToOutline(true);
        setContentDescription("Открыть Яндекс Навигатор");

        map = preview ? null : new TextureView(context);
        if (map != null) {
            map.setOpaque(false);
            map.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
            map.setSurfaceTextureListener(this);
            addView(map, new LayoutParams(-1, -1));
        }
        content = new LinearLayout(context);
        content.setOrientation(LinearLayout.VERTICAL);
        content.setGravity(Gravity.CENTER);
        content.setPadding(dp(24), dp(12), dp(24), dp(12));
        addView(content, new LayoutParams(-1, -1));
        content.addView(new DirectionIcon(context), new LinearLayout.LayoutParams(dp(70), dp(70)));

        TextView title = text("Яндекс Навигатор", 31, (light ? 0xff183554 : 0xfff1f4fa));
        LinearLayout.LayoutParams titleLayout = new LinearLayout.LayoutParams(-1, -2);
        titleLayout.topMargin = dp(8);
        content.addView(title, titleLayout);

        action = text("Открыть Навигатор", 23, (light ? 0xff1c406b : 0xffedf2fc));
        GradientDrawable pill = new GradientDrawable();
        pill.setColor((light ? 0xffcddff6 : 0x363e5f98));
        pill.setCornerRadius(dp(32));
        action.setBackground(pill);
        action.setPadding(dp(26), dp(9), dp(26), dp(9));
        LinearLayout.LayoutParams actionLayout = new LinearLayout.LayoutParams(-2, -2);
        actionLayout.topMargin = dp(14);
        content.addView(action, actionLayout);

        if (!preview) {
            GradientDrawable mask = new GradientDrawable();
            mask.setCornerRadius(dp(16));
            mask.setColor(0xffffffff);
            setForeground(new RippleDrawable(ColorStateList.valueOf((light ? 0x2e1d4a84 : 0x2effffff)), null, mask));
            setOnClickListener(v -> openFullScreen());
            TextView resize = text("", 25, (light ? 0xff183554 : 0xfff1f4fa));
            GradientDrawable resizeBackground = new GradientDrawable();
            resizeBackground.setColor((light ? 0xffe0eaf8 : 0xee263246));
            resizeBackground.setCornerRadius(dp(14));
            resize.setBackground(new RippleDrawable(ColorStateList.valueOf((light ? 0x341d4a84 : 0x34ffffff)), resizeBackground, null));
            LayoutParams resizeLayout = new LayoutParams(dp(54), dp(54), Gravity.BOTTOM | Gravity.END);
            resizeLayout.setMargins(dp(10), dp(10), dp(10), dp(10));
            addView(resize, resizeLayout);
            updateResizeButton(resize);
            resize.setOnClickListener(v -> {
                expanded = !expanded;
                preferences.edit().putBoolean(EXPANDED, expanded).apply();
                updateResizeButton(resize);
                requestLayout();
            });
        }
    }

    boolean isExpanded() { return expanded; }

    private void updateResizeButton(TextView button) {
        button.setText(expanded ? "−" : "+");
        button.setContentDescription(expanded ? "Свернуть карту" : "Увеличить карту");
    }

    private int mapHeight() { return expanded ? MAP_HEIGHT * 2 : MAP_HEIGHT; }

    private void resizeMap() {
        if (display == null || owner != this || output == null) return;
        int height = mapHeight();
        if (displayHeight == height) return;
        SurfaceTexture texture = map.getSurfaceTexture();
        if (texture == null) return;
        try {
            texture.setDefaultBufferSize(MAP_WIDTH, height);
            display.resize(MAP_WIDTH, height, MAP_DENSITY);
            displayHeight = height;
        } catch (RuntimeException failure) {
            log("resize failed: " + failure.getClass().getSimpleName());
        }
    }

    private void openFullScreen() {
        try {
            Intent target = mapActivity == null ? launchIntent(getContext()) : mapIntent(mapActivity);
            if (target == null) {
                action.setText("Навигатор недоступен");
                return;
            }
            opening = true;
            main.removeCallbacks(connect);
            ActivityOptions options = ActivityOptions.makeBasic();
            options.setLaunchDisplayId(Display.DEFAULT_DISPLAY);
            getContext().startActivity(target, options.toBundle());
            // Keep the old display until Android has processed the full-screen launch.
            main.postDelayed(() -> {
                if (opening) {
                    opening = false;
                    releaseMap();
                    if (visible && hasWindowFocus()) scheduleMap();
                }
            }, 800);
        } catch (RuntimeException failure) {
            opening = false;
            action.setText("Не удалось открыть Навигатор");
            log("full screen failed: " + failure.getClass().getSimpleName());
        }
    }
    @Override public void onWindowFocusChanged(boolean focus) {
        super.onWindowFocusChanged(focus);
        if (focus && map != null && !opening) scheduleMap();
    }

    @Override public void onVisibilityAggregated(boolean shown) {
        super.onVisibilityAggregated(shown);
        if (map == null) return;
        visible = shown;
        if (!shown && !opening) detachOutput();
        if (shown && !opening) scheduleMap();
    }

    @Override protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        if (map != null) getViewTreeObserver().addOnPreDrawListener(trackViewport);
    }

    @Override protected void onDetachedFromWindow() {
        if (map != null) {
            getViewTreeObserver().removeOnPreDrawListener(trackViewport);
            detachOutput();
            inCardViewport = false;
        }
        super.onDetachedFromWindow();
    }

    private void scheduleMap() {
        main.removeCallbacks(connect);
        main.postDelayed(connect, 500);
    }

    private ActivityManager.RunningTaskInfo runningMap() {
        ActivityManager manager = getContext().getSystemService(ActivityManager.class);
        for (ActivityManager.RunningTaskInfo task : manager.getRunningTasks(32)) {
            ComponentName component = task.topActivity;
            if (component == null || !PACKAGE.equals(component.getPackageName())) continue;
            String name = component.getClassName();
            if ("ru.yandex.yandexnavi.core.NavigatorActivity".equals(name)
                    || "ru.yandex.yandexmaps.app.MapActivity".equals(name)) return task;
        }
        return null;
    }

    private static Intent mapIntent(ComponentName component) {
        return new Intent().setComponent(component).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
    }

    private void connectMap() {
        if (!visible || !getLocalVisibleRect(visibleMap) || opening || output != null || !map.isAvailable()
                || (owner != null && owner != this)) return;
        try {
            ActivityManager.RunningTaskInfo task = runningMap();
            if (task == null) { log("no running Navigator map task"); return; }
            ActivityManager manager = getContext().getSystemService(ActivityManager.class);
            SurfaceTexture texture = map.getSurfaceTexture();
            if (texture == null) return;
            int height = mapHeight();
            texture.setDefaultBufferSize(MAP_WIDTH, height);
            output = new Surface(texture);
            owner = this;
            if (display != null) {
                if (task.taskId == taskId && XposedHelpers.getIntField(task, "displayId")
                        == display.getDisplay().getDisplayId()) {
                    display.setSurface(output);
                    resizeMap();
                    confirmed = true;
                    checks = 0;
                    main.postDelayed(confirm, 400);
                    return;
                }
                display.release();
                display = null;
                mapActivity = null;
                taskId = -1;
            }
            DisplayManager displays = getContext().getSystemService(DisplayManager.class);
            display = displays.createVirtualDisplay("Q05 Navigator card", MAP_WIDTH, height, MAP_DENSITY, output,
                    DisplayManager.VIRTUAL_DISPLAY_FLAG_PUBLIC | DisplayManager.VIRTUAL_DISPLAY_FLAG_OWN_CONTENT_ONLY);
            if (display == null) { releaseMap(); log("virtual display unavailable"); return; }
            displayHeight = height;
            int id = display.getDisplay().getDisplayId();
            Intent target = mapIntent(task.topActivity);
            if (!manager.isActivityStartAllowedOnDisplay(getContext(), id, target)) {
                releaseMap();
                log("Navigator launch on card display denied");
                return;
            }
            mapActivity = task.topActivity;
            taskId = task.taskId;
            ActivityOptions options = ActivityOptions.makeBasic();
            options.setLaunchDisplayId(id);
            getContext().startActivity(target, options.toBundle());
            checks = 0;
            main.postDelayed(confirm, 400);
        } catch (RuntimeException failure) {
            if (owner == this) releaseMap();
            log("card display failed: " + failure.getClass().getSimpleName());
        }
    }

    private void confirmMap() {
        if (display == null || owner != this || opening) return;
        try {
            ActivityManager.RunningTaskInfo task = runningMap();
            int id = display.getDisplay().getDisplayId();
            if (hasFrame && task != null && task.taskId == taskId
                    && XposedHelpers.getIntField(task, "displayId") == id) {
                content.setVisibility(INVISIBLE);
                confirmed = true;
                log("task " + taskId + " displayed on " + id);
                return;
            }
            if (++checks < 7) {
                main.postDelayed(confirm, 400);
                return;
            }
        } catch (RuntimeException failure) {
            log("task display check failed: " + failure.getClass().getSimpleName());
        }
        if (confirmed) detachOutput(); else releaseMap();
        log("could not verify the existing Navigator task on card display");
    }

    private void detachOutput() {
        main.removeCallbacks(connect);
        main.removeCallbacks(confirm);
        content.setVisibility(VISIBLE);
        if (owner == this) {
            if (display != null) display.setSurface(null);
            owner = null;
        }
        if (output != null) output.release();
        output = null;
        hasFrame = false;
        confirmed = false;
    }

    private void releaseMap() {
        if ((owner == this || owner == null) && display != null) {
            display.release();
            display = null;
            taskId = -1;
            mapActivity = null;
        }
        detachOutput();
    }

    @Override public void onSurfaceTextureAvailable(SurfaceTexture surface, int width, int height) { scheduleMap(); }
    @Override public void onSurfaceTextureSizeChanged(SurfaceTexture surface, int width, int height) { resizeMap(); }
    @Override public void onSurfaceTextureUpdated(SurfaceTexture surface) { if (display != null) hasFrame = true; }
    @Override public boolean onSurfaceTextureDestroyed(SurfaceTexture surface) { detachOutput(); return true; }

    private static void log(String message) { XposedBridge.log("Q05Navigator: " + message); }

    static Intent launchIntent(Context context) {
        PackageManager packages = context.getPackageManager();
        Intent open = new Intent(Intent.ACTION_VIEW, Uri.parse("yandexnavi://"))
                .setPackage(PACKAGE).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        try {
            ResolveInfo activity = packages.resolveActivity(open, PackageManager.MATCH_DEFAULT_ONLY);
            if (activity != null && activity.activityInfo != null && activity.activityInfo.exported) {
                return open;
            }
            Intent launcher = packages.getLaunchIntentForPackage(PACKAGE);
            return launcher == null ? null : launcher.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        } catch (RuntimeException unavailable) {
            return null;
        }
    }

    private TextView text(String copy, int size, int color) {
        TextView view = new TextView(getContext());
        view.setText(copy);
        view.setTextSize(size);
        view.setTextColor(color);
        view.setGravity(Gravity.CENTER);
        return view;
    }

    private int dp(int value) { return CardFrame.dp(getContext(), value); }

    private final class DirectionIcon extends View {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Path arrow = new Path();

        DirectionIcon(Context context) {
            super(context);
            setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
            arrow.moveTo(22, 35);
            arrow.lineTo(53, 17);
            arrow.lineTo(42, 53);
            arrow.lineTo(33, 40);
            arrow.close();
        }

        @Override protected void onDraw(Canvas canvas) {
            int save = canvas.save();
            canvas.scale(getWidth() / 70f, getHeight() / 70f);
            paint.setColor((light ? 0xffc6d9f4 : 0x365d7bab));
            canvas.drawRoundRect(1, 1, 69, 69, 20, 20, paint);
            paint.setColor((light ? 0xff244b78 : 0xffebf2ff));
            canvas.drawPath(arrow, paint);
            canvas.restoreToCount(save);
        }
    }
}
