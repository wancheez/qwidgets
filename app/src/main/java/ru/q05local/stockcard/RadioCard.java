package ru.q05local.stockcard;

import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.res.ColorStateList;
import android.graphics.Canvas;
import android.graphics.ColorFilter;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PixelFormat;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.media.MediaDescription;
import android.media.MediaMetadata;
import android.media.browse.MediaBrowser;
import android.media.session.MediaController;
import android.media.session.MediaSessionManager;
import android.media.session.PlaybackState;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.text.TextUtils;
import android.widget.Button;
import android.widget.ImageView;
import android.widget.ImageButton;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import de.robv.android.xposed.XposedBridge;
import java.util.ArrayList;
import java.util.List;

/** Controls the installed radio through its exported automotive browser service. */
final class RadioCard extends LinearLayout implements View.OnAttachStateChangeListener {
    private final boolean light = WidgetTheme.isLight(getContext());
    private static final String RADIO_PACKAGE = "ru.yandex.mobile.fmradio";
    static final String MUSIC_PACKAGE = "ru.yandex.music";
    private final String mediaPackage, label, appLabel;
    private final TrackProgress progress;
    private final Runnable progressTick = this::refreshTrackProgress;
    private final boolean music, embedded;
    private View sourceSelector, sourceStations;
    private final ImageView badge;
    private static final String SERVICE =
            "ru.yandex.radio.android.auto.service.RadioMediaBrowserService";
    private static final String MUSIC_SERVICE =
            "com.yandex.music.shared.media.session.session.Media3LibraryService";
    private static final String BUTTON_RECEIVER =
            "com.yandex.music.shared.media.session.session.MusicMediaButtonReceiver";
    private static final long PLAY_TIMEOUT_MS = 14_000;
    private static final String LAST_STATION = "last_station";
    private final Handler main = new Handler(Looper.getMainLooper());
    private final TextView title, subtitle;
    private final IconButton previous, toggle, next, stations;
    private final Button back;
    private final Button scrollUp, scrollDown;
    static final String CATALOG_TAG = "q05:station-list";
    private final LinearLayout rows, controls, header, catalogHeader;
    private final ScrollView catalog;
    private final boolean preview;
    private final List<String> path = new ArrayList<>();
    private List<MediaBrowser.MediaItem> stationList = new ArrayList<>();
    private MediaBrowser browser;
    private MediaBrowser.SubscriptionCallback subscription;
    private String subscribedId;
    private MediaController controller;
    private MediaSessionManager sessions;
    private boolean attached;
    private boolean connectionFailed, catalogRequested;
    private int generation;
    private long playRequestedAt;
    private boolean playCommandSent, resumeKeySent, triedPlayWithoutState, triedResumeKey;
    private final Runnable advancePlay = this::advancePlayRequest;
    private String selectedId;
    private final java.util.ArrayDeque<String> stationFolders = new java.util.ArrayDeque<>();
    private final java.util.Set<String> visitedFolders = new java.util.HashSet<>();
    private MediaBrowser.SubscriptionCallback startupSubscription;
    private String startupFolder;
    private boolean searchedStations;
    private long lastStationAttemptAt;

    private final MediaController.Callback playback = new MediaController.Callback() {
        @Override public void onPlaybackStateChanged(PlaybackState state) {
            logState(state);
            render();
            if (playRequestedAt != 0) advancePlayRequest();
        }
        @Override public void onMetadataChanged(MediaMetadata metadata) { render(); }
        @Override public void onSessionDestroyed() { useController(null); findSession(); }
    };
    private final MediaSessionManager.OnActiveSessionsChangedListener sessionListener =
            list -> findSession();

    RadioCard(Context context, boolean preview) {
        this(context, preview, false, null);
    }

    RadioCard(Context context, boolean preview, boolean music) {
        this(context, preview, music, null);
    }

    RadioCard(Context context, boolean preview, boolean music, Runnable equalizer) {
        super(context);
        this.preview = preview;
        this.music = music;
        boolean embedded = equalizer != null;
        this.embedded = embedded;
        mediaPackage = music ? MUSIC_PACKAGE : RADIO_PACKAGE;
        label = music ? "Музыка" : "Радио";
        appLabel = music ? "Яндекс Музыка" : "Яндекс Радио";
        setOrientation(VERTICAL);
        setPadding(dp(24), dp(22), dp(24), dp(20));
        if (!embedded) {
            setBackground(CardFrame.background(context));
            setClipToOutline(true);
        }
        header = new LinearLayout(context);
        header.setGravity(Gravity.CENTER_VERTICAL);
        header.setBackground(new RippleDrawable(ColorStateList.valueOf((light ? 0x261d4a84 : 0x26ffffff)),
                null, surface((light ? 0xff203e65 : 0xffffffff), 12)));
        header.setEnabled(!preview);
        if (!embedded) {
            header.setContentDescription("Открыть " + appLabel);
            header.setOnClickListener(v -> {
                try { openRadio(); }
                catch (RuntimeException failure) { fail("Не удалось открыть " + appLabel, failure); }
            });
        }
        badge = new ImageView(context);
        badge.setImageDrawable(new ControlIcon(ControlIcon.RADIO));
        badge.setPadding(dp(15), dp(15), dp(15), dp(15));
        badge.setBackground(surface(embedded ? (light ? 0xffcbdcf2 : 0xff344964) : (light ? 0xffd7e5f6 : 0x16ffffff), 13));
        if (embedded) badge.setClipToOutline(true);
        badge.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
        int artworkSize = dp(embedded ? 72 : 62);
        LayoutParams badgeLayout = new LayoutParams(artworkSize, artworkSize);
        badgeLayout.rightMargin = dp(20);
        header.addView(badge, badgeLayout);
        LinearLayout captions = new LinearLayout(context);
        captions.setOrientation(VERTICAL);
        title = text(label, 29);
        title.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        title.setMaxLines(1);
        title.setEllipsize(TextUtils.TruncateAt.END);
        captions.addView(title, new LayoutParams(-1, -2));
        subtitle = text(appLabel, embedded ? 19 : 21);
        subtitle.setTextColor(embedded ? (light ? 0xff3c587a : 0xffaebed6) : (light ? 0xff415979 : 0x99ffffff));
        subtitle.setMaxLines(1);
        subtitle.setEllipsize(TextUtils.TruncateAt.END);
        captions.addView(subtitle, new LayoutParams(-1, -2));
        header.addView(captions, new LayoutParams(0, -2, 1));
        IconButton open = iconButton(ControlIcon.OPEN, "Открыть " + appLabel, this::openRadio);
        open.setEnabled(!preview);
        if (embedded) open.setBackground(new RippleDrawable(ColorStateList.valueOf((light ? 0x261d4a84 : 0x26ffffff)),
                surface((light ? 0xffd4e1f1 : 0x263d577d), 12), null));
        if (!embedded) header.addView(open, new LayoutParams(dp(62), dp(62)));
        addView(header, new LayoutParams(-1, 0, 1));
        controls = new LinearLayout(context);
        controls.setBaselineAligned(false);
        controls.setGravity(Gravity.CENTER_VERTICAL);
        previous = iconButton(ControlIcon.PREVIOUS, music ? "Предыдущий трек" : "Предыдущая станция", () -> skip(-1));
        toggle = iconButton(ControlIcon.PLAY, "Включить радио", this::togglePlayback);
        next = iconButton(ControlIcon.NEXT, music ? "Следующий трек" : "Следующая станция", () -> skip(1));
        stations = iconButton(ControlIcon.LIST, "Станции", this::showStations);
        if (embedded) {
            LinearLayout transport = new LinearLayout(context);
            transport.setGravity(Gravity.CENTER);
            transport.setBaselineAligned(false);
            transport.setBackground(surface((light ? 0xffd9e6f4 : 0x66323f57), 36));
            LayoutParams previousParams = new LayoutParams(dp(86), dp(64));
            previousParams.setMarginEnd(dp(14));
            transport.addView(previous, previousParams);
            toggle.setBackground(new RippleDrawable(ColorStateList.valueOf((light ? 0x381d4a84 : 0x38ffffff)),
                    surface((light ? 0xff9ebfe9 : 0xff4e6c99), 34), null));
            transport.addView(toggle, new LayoutParams(dp(64), dp(64)));
            LayoutParams nextParams = new LayoutParams(dp(86), dp(64));
            nextParams.setMarginStart(dp(14));
            transport.addView(next, nextParams);
            FrameLayout actions = new FrameLayout(context);
            actions.addView(transport, new FrameLayout.LayoutParams(-2, -2, Gravity.CENTER));
            actions.addView(open, new FrameLayout.LayoutParams(dp(54), dp(54),
                    Gravity.START | Gravity.CENTER_VERTICAL));
            TextView eq = text("EQ", 18);
            eq.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
            eq.setGravity(Gravity.CENTER);
            eq.setContentDescription("Эквалайзер автомобиля");
            eq.setBackground(new RippleDrawable(ColorStateList.valueOf((light ? 0x261d4a84 : 0x26ffffff)),
                    surface((light ? 0xffd4e1f1 : 0x263d577d), 12), null));
            eq.setOnClickListener(v -> equalizer.run());
            eq.setEnabled(!preview);
            actions.addView(eq, new FrameLayout.LayoutParams(dp(54), dp(54),
                    Gravity.END | Gravity.CENTER_VERTICAL));
            controls.addView(actions, new LayoutParams(-1, -1));
        } else {
            controls.addView(previous, new LayoutParams(0, -1, 1));
            controls.addView(toggle, new LayoutParams(0, -1, 1));
            controls.addView(next, new LayoutParams(0, -1, 1));
            if (!music) controls.addView(stations, new LayoutParams(0, -1, 1));
        }
        progress = music && embedded ? new TrackProgress(context) : null;
        if (progress != null) {
            progress.setVisibility(GONE);
            addView(progress, new LayoutParams(-1, dp(22)));
        }
        addView(controls, new LayoutParams(-1, 0, 1));
        back = button("‹ Станции", () -> {
            if (path.size() > 1) {
                path.remove(path.size() - 1);
                browse(path.get(path.size() - 1));
            } else hideCatalog();
        });
        catalogHeader = new LinearLayout(context);
        catalogHeader.setGravity(Gravity.CENTER_VERTICAL);
        catalogHeader.addView(back, new LayoutParams(0, -1, 1));
        scrollUp = button("↑", () -> scrollCatalog(-1));
        scrollDown = button("↓", () -> scrollCatalog(1));
        scrollUp.setContentDescription("Предыдущие радиостанции");
        scrollDown.setContentDescription("Следующие радиостанции");
        catalogHeader.addView(scrollUp, new LayoutParams(dp(54), -1));
        catalogHeader.addView(scrollDown, new LayoutParams(dp(54), -1));
        IconButton openCatalog = iconButton(ControlIcon.OPEN, "Открыть " + appLabel, this::openRadio);
        openCatalog.setEnabled(!preview);
        if (!embedded) catalogHeader.addView(openCatalog, new LayoutParams(dp(62), dp(62)));
        catalogHeader.setVisibility(GONE);
        addView(catalogHeader, new LayoutParams(-1, dp(70)));
        catalog = new ScrollView(context) {
            private final int slop = ViewConfiguration.get(context).getScaledTouchSlop();
            private int lastY;
            private boolean dragging;

            @Override public boolean dispatchTouchEvent(MotionEvent event) {
                int action = event.getActionMasked();
                if (action == MotionEvent.ACTION_DOWN) {
                    lastY = Math.round(event.getRawY());
                    dragging = false;
                }
                // Keep the gesture in the catalog even when it reaches either end.
                android.view.ViewParent owner = getParent();
                owner.requestDisallowInterceptTouchEvent(true);
                if (action == MotionEvent.ACTION_DOWN || action == MotionEvent.ACTION_MOVE) {
                    for (android.view.ViewParent parent = getParent(); parent instanceof View;
                            parent = parent.getParent()) {
                        ((View) parent).cancelLongPress();
                    }
                }
                try {
                    if (action == MotionEvent.ACTION_MOVE && event.getPointerCount() == 1) {
                        int y = Math.round(event.getRawY());
                        int delta = lastY - y;
                        if (!dragging && Math.abs(delta) > slop) {
                            dragging = true;
                            MotionEvent cancel = MotionEvent.obtain(event);
                            try {
                                cancel.setAction(MotionEvent.ACTION_CANCEL);
                                super.dispatchTouchEvent(cancel);
                            } finally {
                                cancel.recycle();
                            }
                            delta -= Integer.signum(delta) * slop;
                        }
                        if (dragging) {
                            scrollBy(0, delta);
                            lastY = y;
                            return true;
                        }
                    }
                    if (dragging) {
                        if (action == MotionEvent.ACTION_POINTER_UP) {
                            int remaining = event.getActionIndex() == 0 ? 1 : 0;
                            lastY = Math.round(event.getRawY() - event.getY() + event.getY(remaining));
                        }
                        return true;
                    }
                    return super.dispatchTouchEvent(event) || action == MotionEvent.ACTION_DOWN;
                } finally {
                    owner.requestDisallowInterceptTouchEvent(
                            action != MotionEvent.ACTION_UP && action != MotionEvent.ACTION_CANCEL);
                }
            }
        };
        catalog.setNestedScrollingEnabled(false);
        catalog.setOverScrollMode(OVER_SCROLL_NEVER);
        if (!preview) catalog.setTag(CATALOG_TAG);
        rows = new LinearLayout(context);
        rows.setOrientation(VERTICAL);
        rows.setDividerDrawable(new ColorDrawable((light ? 0x24375783 : 0x12ffffff)));
        rows.setShowDividers(SHOW_DIVIDER_MIDDLE);
        catalog.addView(rows);
        catalog.setOnScrollChangeListener((view, x, y, oldX, oldY) -> updateCatalogArrows());
        catalog.addOnLayoutChangeListener((view, l, t, r, b, oldL, oldT, oldR, oldB) -> updateCatalogArrows());
        rows.addOnLayoutChangeListener((view, l, t, r, b, oldL, oldT, oldR, oldB) -> updateCatalogArrows());
        catalog.setVisibility(GONE);
        addView(catalog, new LayoutParams(-1, 0, 1));
        addOnAttachStateChangeListener(this);
        render();
    }

    private int dp(int n) { return Math.round(n * getResources().getDisplayMetrics().density); }
    private TextView text(String label, int size) {
        TextView view = new TextView(getContext());
        view.setText(label);
        view.setTextSize(size);
        view.setTextColor((light ? 0xff203e65 : 0xffffffff));
        view.setMaxLines(2);
        return view;
    }
    private Button button(String label, Runnable action) {
        Button button = new Button(getContext());
        button.setText(label);
        button.setTextSize(27);
        button.setSingleLine(true);
        button.setEllipsize(TextUtils.TruncateAt.END);
        styleButton(button);
        button.setPadding(dp(16), 0, dp(16), 0);
        button.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
        action(button, action);
        return button;
    }
    private GradientDrawable surface(int color, int radius) {
        GradientDrawable shape = new GradientDrawable();
        shape.setColor(color);
        shape.setCornerRadius(dp(radius));
        return shape;
    }
    private void styleButton(Button button) {
        button.setAllCaps(false);
        button.setTextColor(new ColorStateList(new int[][] {
                new int[] {-android.R.attr.state_enabled}, new int[0]},
                new int[] {(light ? 0x77203e65 : 0x55ffffff), (light ? 0xff203e65 : 0xe6ffffff)}));
        button.setMinWidth(0);
        button.setMinHeight(0);
        button.setMinimumWidth(0);
        button.setMinimumHeight(0);
        button.setStateListAnimator(null);
        button.setElevation(0);
        button.setBackgroundTintList(null);
        button.setBackground(new RippleDrawable(ColorStateList.valueOf((light ? 0x261d4a84 : 0x26ffffff)),
                null, surface((light ? 0xff203e65 : 0xffffffff), 12)));
    }
    private IconButton iconButton(int kind, String description, Runnable action) {
        IconButton button = new IconButton(getContext(), kind);
        button.setContentDescription(description);
        action(button, action);
        return button;
    }

    private void action(View button, Runnable action) {
        button.setOnClickListener(v -> {
            try { action.run(); }
            catch (RuntimeException failure) { fail("Команда недоступна", failure); }
        });
    }

    private final class IconButton extends ImageButton {
        private final ControlIcon icon;

        IconButton(Context context, int kind) {
            super(context);
            int size = kind == ControlIcon.OPEN ? 36 : 48;
            if (embedded) {
                if (kind == ControlIcon.PREVIOUS || kind == ControlIcon.NEXT) size = 36;
                else size = kind == ControlIcon.OPEN ? 26 : kind == ControlIcon.PLAY ? 34 : 30;
            }
            icon = new ControlIcon(kind, dp(size));
            setImageDrawable(icon);
            setScaleType(ImageView.ScaleType.CENTER_INSIDE);
            setPadding(0, 0, 0, 0);
            setMinimumWidth(0);
            setMinimumHeight(0);
            setStateListAnimator(null);
            setBackgroundTintList(null);
            setBackground(new RippleDrawable(ColorStateList.valueOf((light ? 0x261d4a84 : 0x26ffffff)),
                    null, surface((light ? 0xff203e65 : 0xffffffff), 14)));
        }

        void setKind(int kind) {
            if (icon.kind != kind) {
                icon.kind = kind;
                invalidate();
            }
        }

        @Override protected void drawableStateChanged() {
            super.drawableStateChanged();
            if (icon != null) icon.setAlpha(preview || isEnabled() ? 245 : 148);
        }
    }

    /** Outline symbols use the same stroke at every screen density. */
    private final class ControlIcon extends Drawable {
        static final int PLAY = 0, PAUSE = 1, PREVIOUS = 2, NEXT = 3, LIST = 4, RADIO = 5, OPEN = 6;
        int kind;
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final int size;
        ControlIcon(int kind) { this(kind, 32); }
        ControlIcon(int kind, int size) {
            this.kind = kind;
            this.size = size;
            paint.setColor((light ? 0xff203e65 : 0xffffffff));
            paint.setAlpha(220);
            paint.setStrokeWidth(1.8f);
            paint.setStrokeCap(Paint.Cap.ROUND);
            paint.setStrokeJoin(Paint.Join.ROUND);
            paint.setStyle(Paint.Style.STROKE);
        }
        @Override public void draw(Canvas canvas) {
            int save = canvas.save();
            canvas.translate(getBounds().left, getBounds().top);
            canvas.scale(getBounds().width() / 32f, getBounds().height() / 32f);
            Path path = new Path();
            switch (kind) {
                case OPEN:
                    path.moveTo(19, 6); path.lineTo(27, 6); path.lineTo(27, 14);
                    path.moveTo(27, 6); path.lineTo(14, 19);
                    canvas.drawPath(path, paint);
                    path.reset(); path.moveTo(12, 7); path.lineTo(6, 7); path.lineTo(6, 27);
                    path.lineTo(26, 27); path.lineTo(26, 21); canvas.drawPath(path, paint); break;
                case PLAY:
                    path.moveTo(11, 6); path.lineTo(26, 16); path.lineTo(11, 26); path.close();
                    canvas.drawPath(path, paint); break;
                case PAUSE:
                    canvas.drawLine(12, 7, 12, 25, paint);
                    canvas.drawLine(21, 7, 21, 25, paint); break;
                case PREVIOUS: case NEXT:
                    if (kind == NEXT) { canvas.translate(32, 0); canvas.scale(-1, 1); }
                    canvas.drawLine(7, 7, 7, 25, paint);
                    path.moveTo(25, 7); path.lineTo(12, 16); path.lineTo(25, 25); path.close();
                    canvas.drawPath(path, paint); break;
                case LIST:
                    canvas.drawRoundRect(5, 5, 27, 27, 3, 3, paint);
                    canvas.drawLine(10, 11, 22, 11, paint);
                    canvas.drawLine(10, 16, 17, 16, paint);
                    canvas.drawLine(21, 17, 21, 23, paint);
                    canvas.drawOval(17, 21, 21, 25, paint); break;
                default:
                    path.moveTo(11, 23); path.lineTo(11, 9); path.lineTo(24, 6);
                    path.lineTo(24, 20); canvas.drawPath(path, paint);
                    canvas.drawOval(6, 21, 11, 26, paint);
                    canvas.drawOval(19, 18, 24, 23, paint); break;
            }
            canvas.restoreToCount(save);
        }
        @Override public int getIntrinsicWidth() { return size; }
        @Override public int getIntrinsicHeight() { return size; }
        @Override public void setAlpha(int alpha) { paint.setAlpha(alpha); invalidateSelf(); }
        @Override public void setColorFilter(ColorFilter filter) { paint.setColorFilter(filter); }
        @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }
    }
    private void fail(String message, Exception failure) {
        subtitle.setText(message);
        XposedBridge.log("Q05Radio: " + message + ": " + failure.getClass().getSimpleName());
    }

    @Override public void onViewAttachedToWindow(View view) {
        if (preview || attached) return;
        attached = true;
        connectionFailed = false;
        catalogRequested = false;
        final int epoch = ++generation;
        sessions = (MediaSessionManager) getContext().getSystemService(Context.MEDIA_SESSION_SERVICE);
        try {
            sessions.addOnActiveSessionsChangedListener(sessionListener, null, main);
            findSession();
        } catch (RuntimeException failure) { fail("Нет доступа к плееру", failure); }
        connectBrowser(epoch);
    }

    private void connectBrowser(int epoch) {
        ComponentName service = findBrowserService();
        if (service == null) {
            if (playRequestedAt == 0) subtitle.setText(music ? appLabel : "Каталог недоступен");
            XposedBridge.log("Q05Radio: no exported browser service");
            return; // The active-session listener still supplies player controls.
        }
        Bundle hints = null;
        if (music) {
            hints = new Bundle();
            hints.putBoolean(android.service.media.MediaBrowserService.BrowserRoot.EXTRA_RECENT, true);
        }
        browser = new MediaBrowser(getContext(), service,
                new MediaBrowser.ConnectionCallback() {
                    @Override public void onConnected() {
                        if (!attached || generation != epoch) return;
                        try {
                            connectionFailed = false;
                            useController(new MediaController(getContext(), browser.getSessionToken()));
                            XposedBridge.log("Q05Radio: browser connected");
                            if (playRequestedAt != 0) advancePlayRequest();
                            if (catalogRequested) {
                                catalogRequested = false;
                                showStations();
                            }
                        } catch (RuntimeException failure) { fail("Ошибка подключения плеера", failure); }
                    }
                    @Override public void onConnectionFailed() {
                        if (generation != epoch || !attached) return;
                        connectionFailed = true;
                        if (playRequestedAt == 0) subtitle.setText(music ? appLabel : "Каталог недоступен");
                        XposedBridge.log("Q05Radio: browser connection failed");
                        findSession();
                        if (playRequestedAt != 0) advancePlayRequest();
                    }
                    @Override public void onConnectionSuspended() {
                        if (generation != epoch || !attached) return;
                        connectionFailed = true;
                        subtitle.setText("Связь с радио прервана");
                        useController(null);
                        findSession();
                        if (playRequestedAt != 0) advancePlayRequest();
                    }
                }, hints);
        try { browser.connect(); }
        catch (RuntimeException failure) { connectionFailed = true; fail("Радиосервис ещё не готов", failure); }
    }

    private ComponentName findBrowserService() {
        android.content.Intent intent = new android.content.Intent(
                "android.media.browse.MediaBrowserService").setPackage(mediaPackage);
        try {
            ComponentName candidate = null;
            for (android.content.pm.ResolveInfo resolved :
                    getContext().getPackageManager().queryIntentServices(intent, 0)) {
                android.content.pm.ServiceInfo service = resolved.serviceInfo;
                if (service == null || !mediaPackage.equals(service.packageName)
                        || !service.exported || !service.applicationInfo.enabled) continue;
                ComponentName name = new ComponentName(service.packageName, service.name);
                if (!music && SERVICE.equals(service.name)) return name;
                if (candidate == null) candidate = name;
            }
            if (candidate != null) return candidate;
            // Some system builds restrict package queries; retain the verified component
            // only when PackageManager confirms it is present and enabled.
            android.content.pm.ServiceInfo known = getContext().getPackageManager()
                    .getServiceInfo(new ComponentName(mediaPackage, music ? MUSIC_SERVICE : SERVICE), 0);
            ComponentName component = new ComponentName(mediaPackage, known.name);
            int override = getContext().getPackageManager().getComponentEnabledSetting(component);
            boolean enabled = override == PackageManager.COMPONENT_ENABLED_STATE_ENABLED
                    || (override == PackageManager.COMPONENT_ENABLED_STATE_DEFAULT && known.enabled);
            if (music) XposedBridge.log("Q05Music: library service exported=" + known.exported
                    + " enabled=" + enabled + " override=" + override);
            return known.exported && enabled && known.applicationInfo.enabled ? component : null;
        } catch (android.content.pm.PackageManager.NameNotFoundException | RuntimeException failure) {
            XposedBridge.log("Q05Radio: browser discovery failed: " + failure.getClass().getSimpleName());
            return null;
        }
    }

    @Override public void onViewDetachedFromWindow(View view) {
        main.removeCallbacks(progressTick);
        attached = false;
        clearPlayRequest();
        generation++;
        try {
            if (sessions != null) sessions.removeOnActiveSessionsChangedListener(sessionListener);
        } catch (RuntimeException failure) { fail("Ошибка отключения плеера", failure); }
        useController(null);
        if (browser != null) browser.disconnect();
        browser = null;
        subscription = null;
        subscribedId = null;
        hideCatalog();
        path.clear();
    }

    private void findSession() {
        if (!attached || sessions == null) return;
        try {
            for (MediaController candidate : sessions.getActiveSessions(null)) {
                if (mediaPackage.equals(candidate.getPackageName())) {
                    if (controller == null || !controller.getSessionToken().equals(candidate.getSessionToken())) {
                        useController(candidate);
                    }
                    if (playRequestedAt != 0) main.post(advancePlay);
                    return;
                }
            }
        } catch (RuntimeException failure) { fail("Нет доступа к плееру", failure); }
    }

    private void useController(MediaController value) {
        boolean changed = controller == null || value == null
                || !controller.getSessionToken().equals(value.getSessionToken());
        if (controller != null) controller.unregisterCallback(playback);
        controller = value;
        if (changed && playRequestedAt != 0) {
            playCommandSent = false;
            triedPlayWithoutState = false;
        }
        if (controller != null) {
            controller.registerCallback(playback, main);
            logState(controller.getPlaybackState());
        }
        render();
    }

    private void logState(PlaybackState state) {
        XposedBridge.log("Q05Radio: state=" + (state == null ? "none" : state.getState())
                + " actions=" + (state == null ? 0 : state.getActions()));
    }

    private int stationIndex() {
        String id = null;
        MediaMetadata metadata = controller == null ? null : controller.getMetadata();
        if (metadata != null) id = metadata.getString(MediaMetadata.METADATA_KEY_MEDIA_ID);
        // When metadata has an ID it is authoritative, including external station changes.
        if (id == null) id = selectedId;
        if (id == null) return -1;
        for (int i = 0; i < stationList.size(); i++)
            if (id.equals(stationList.get(i).getMediaId())) return i;
        return -1;
    }

    private void render() {
        if (toggle == null) return;
        PlaybackState state = controller == null ? null : controller.getPlaybackState();
        MediaMetadata metadata = controller == null ? null : controller.getMetadata();
        long actions = state == null ? 0 : state.getActions();
        boolean playing = state != null && (state.getState() == PlaybackState.STATE_PLAYING
                || state.getState() == PlaybackState.STATE_BUFFERING
                || state.getState() == PlaybackState.STATE_CONNECTING);
        if (metadata != null) {
            MediaDescription description = metadata.getDescription();
            title.setText(description.getTitle() == null ? label : description.getTitle());
            CharSequence detail = description.getSubtitle();
            if (music) {
                android.graphics.Bitmap artwork = description.getIconBitmap();
                if (artwork == null) {
                    badge.setPadding(dp(15), dp(15), dp(15), dp(15));
                    badge.setImageDrawable(new ControlIcon(ControlIcon.RADIO));
                } else {
                    badge.setPadding(0, 0, 0, 0);
                    badge.setImageBitmap(artwork);
                }
            }
            subtitle.setText(detail == null ? appLabel : detail);
        }
        toggle.setKind(playing ? ControlIcon.PAUSE : ControlIcon.PLAY);
        toggle.setContentDescription(playing ? "Пауза" : "Воспроизвести");
        toggle.setEnabled(!preview && (playing
                ? (actions & (PlaybackState.ACTION_PAUSE | PlaybackState.ACTION_PLAY_PAUSE)) != 0
                : playRequestedAt == 0));
        if (playRequestedAt != 0 && !playing) subtitle.setText(music ? "Запускаем музыку…" : "Запускаем радио…");
        int index = stationIndex();
        boolean byId = (actions & PlaybackState.ACTION_PLAY_FROM_MEDIA_ID) != 0;
        previous.setEnabled(!preview && controller != null && (byId && index >= 0 && stationList.size() > 1
                || (actions & PlaybackState.ACTION_SKIP_TO_PREVIOUS) != 0));
        next.setEnabled(!preview && controller != null && (byId && index >= 0 && stationList.size() > 1
                || (actions & PlaybackState.ACTION_SKIP_TO_NEXT) != 0));
        previous.setContentDescription(music ? "Предыдущий трек" : "Предыдущая станция");
        next.setContentDescription(music ? "Следующий трек" : "Следующая станция");
        stations.setEnabled(!preview);
        refreshTrackProgress();
        String currentId = metadata == null ? selectedId : metadata.getString(MediaMetadata.METADATA_KEY_MEDIA_ID);
        for (int i = 0; i < rows.getChildCount(); i++) {
            View row = rows.getChildAt(i);
            boolean selected = currentId != null && currentId.equals(row.getTag());
            row.setSelected(selected);
            if (row instanceof Button) row.setBackground(new RippleDrawable(ColorStateList.valueOf((light ? 0x261d4a84 : 0x26ffffff)),
                    surface(selected ? (light ? 0x285084c3 : 0x18ffffff) : 0x00ffffff, 10), surface((light ? 0xff203e65 : 0xffffffff), 10)));
        }
    }

    @Override public void onVisibilityAggregated(boolean visible) {
        super.onVisibilityAggregated(visible);
        if (visible) refreshTrackProgress();
        else main.removeCallbacks(progressTick);
    }

    private void refreshTrackProgress() {
        if (progress == null) return;
        main.removeCallbacks(progressTick);
        PlaybackState state = controller == null ? null : controller.getPlaybackState();
        MediaMetadata metadata = controller == null ? null : controller.getMetadata();
        long duration = metadata == null ? 0 : metadata.getLong(MediaMetadata.METADATA_KEY_DURATION);
        if (state == null || duration <= 0 || state.getPosition() < 0) {
            progress.setVisibility(GONE);
            return;
        }
        boolean advancing = state.getState() == PlaybackState.STATE_PLAYING && state.getPlaybackSpeed() > 0;
        long position = state.getPosition();
        long updated = state.getLastPositionUpdateTime();
        if (advancing && updated > 0) {
            position += (long) (Math.max(0, SystemClock.elapsedRealtime() - updated) * state.getPlaybackSpeed());
        }
        progress.update(Math.min(position, duration), duration);
        if (advancing && position < duration && isAttachedToWindow() && isShown()) {
            main.postDelayed(progressTick, 1000);
        }
    }

    private final class TrackProgress extends View {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private String elapsed = "", remaining = "";
        private float fraction;

        TrackProgress(Context context) {
            super(context);
            paint.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        }

        void update(long position, long duration) {
            elapsed = timeLabel(position);
            remaining = "−" + timeLabel(duration - position);
            fraction = (float) position / duration;
            setContentDescription("Прошло " + elapsed + ", осталось " + timeLabel(duration - position));
            setVisibility(VISIBLE);
            invalidate();
        }

        @Override protected void onDraw(Canvas canvas) {
            float y = getHeight() / 2f;
            paint.setTextSize(android.util.TypedValue.applyDimension(android.util.TypedValue.COMPLEX_UNIT_SP,
                    13, getResources().getDisplayMetrics()));
            float baseline = y - (paint.ascent() + paint.descent()) / 2f;
            float left = paint.measureText(elapsed) + dp(12);
            float right = getWidth() - paint.measureText(remaining) - dp(12);
            paint.setColor(light ? 0xff415979 : 0xffaebed6);
            canvas.drawText(elapsed, 0, baseline, paint);
            canvas.drawText(remaining, getWidth() - paint.measureText(remaining), baseline, paint);
            if (right <= left) return;
            paint.setStrokeWidth(dp(3));
            paint.setStrokeCap(Paint.Cap.ROUND);
            paint.setColor(light ? 0xffc7d7e9 : 0xff3d506d);
            canvas.drawLine(left, y, right, y, paint);
            if (fraction <= 0) return;
            paint.setColor(light ? 0xff4b78ad : 0xff94b8ec);
            canvas.drawLine(left, y, left + (right - left) * fraction, y, paint);
        }
    }

    private static String timeLabel(long millis) {
        long seconds = millis / 1000;
        return String.format(java.util.Locale.ROOT, "%d:%02d", seconds / 60, seconds % 60);
    }

    private void togglePlayback() {
        PlaybackState state = controller == null ? null : controller.getPlaybackState();
        if (isPlaying(state)) {
            clearPlayRequest();
            if ((state.getActions() & (PlaybackState.ACTION_PAUSE | PlaybackState.ACTION_PLAY_PAUSE)) != 0)
                controller.getTransportControls().pause();
            return;
        }
        if (playRequestedAt != 0) return;
        if (subscribedId != null && subscription != null && browser != null && browser.isConnected()) {
            browser.unsubscribe(subscribedId, subscription);
            subscribedId = null;
            subscription = null;
        }
        playRequestedAt = SystemClock.elapsedRealtime();
        render();
        findSession();
        if (controller == null) {
            if (browser == null) connectBrowser(generation);
            else if (connectionFailed) {
                try {
                    browser.disconnect();
                    connectionFailed = false;
                    browser.connect();
                } catch (RuntimeException failure) {
                    connectionFailed = true;
                    XposedBridge.log("Q05Radio: cold browser retry " + failure.getClass().getSimpleName());
                }
            }
        }
        advancePlayRequest();
    }

    private void advancePlayRequest() {
        main.removeCallbacks(advancePlay);
        if (!attached || playRequestedAt == 0) return;
        PlaybackState state = controller == null ? null : controller.getPlaybackState();
        if (state != null && state.getState() == PlaybackState.STATE_PLAYING) {
            clearPlayRequest();
            render();
            return;
        }
        long elapsed = SystemClock.elapsedRealtime() - playRequestedAt;
        if (elapsed >= PLAY_TIMEOUT_MS) {
            clearPlayRequest();
            render();
            subtitle.setText(music ? "Откройте Яндекс Музыку" : "Радио не запустилось · повторить");
            XposedBridge.log("Q05Radio: cold play timed out");
            return;
        }
        long actions = state == null ? 0 : state.getActions();
        try {
            if (music && !playCommandSent && !searchedStations && elapsed < 6000
                    && (state == null || state.getState() == PlaybackState.STATE_NONE
                    || state.getState() == PlaybackState.STATE_STOPPED)
                    && browser != null && browser.isConnected()) {
                if (startupSubscription == null) requestRecentMusic();
                main.postDelayed(advancePlay, 650);
                return;
            }
            if (lastStationAttemptAt != 0 && !searchedStations && !isPlaying(state)
                    && SystemClock.elapsedRealtime() - lastStationAttemptAt >= 5000) {
                playCommandSent = false;
            }
            if (!music && !playCommandSent && !searchedStations && controller != null
                    && (actions & PlaybackState.ACTION_PLAY_FROM_MEDIA_ID) != 0) {
                if (startupSubscription != null) {
                    main.postDelayed(advancePlay, 650);
                    return;
                }
                String last = getContext().getSharedPreferences("q05_radio", Context.MODE_PRIVATE)
                        .getString(LAST_STATION, null);
                if (last != null && lastStationAttemptAt == 0) {
                    lastStationAttemptAt = SystemClock.elapsedRealtime();
                    requestStation(last);
                    playCommandSent = true;
                } else if (browser != null && browser.isConnected()) {
                    stationFolders.add(browser.getRoot());
                    findStartupStation();
                    main.postDelayed(advancePlay, 650);
                    return;
                }
            }
            if (!playCommandSent && (!resumeKeySent || !music) && controller != null
                    && (music || searchedStations || (elapsed >= 6500 && (actions & PlaybackState.ACTION_PLAY_FROM_MEDIA_ID) == 0))
                    && (actions & (PlaybackState.ACTION_PLAY | PlaybackState.ACTION_PLAY_PAUSE)) != 0) {
                playCommandSent = true;
                controller.getTransportControls().play();
                XposedBridge.log("Q05Radio: cold play through media session");
            } else if (music && !playCommandSent && !resumeKeySent && elapsed >= 2200 && controller != null
                    && !triedPlayWithoutState && (state == null || state.getState() == PlaybackState.STATE_NONE)) {
                triedPlayWithoutState = true;
                controller.getTransportControls().play();
                XposedBridge.log("Q05Radio: play requested on initializing session");
            } else if (!triedResumeKey && elapsed >= 3800 && !isPlaying(state)
                    && (lastStationAttemptAt == 0 || searchedStations)) {
                triedResumeKey = true;
                resumeKeySent = sendResumeKey();
            }
        } catch (RuntimeException failure) {
            XposedBridge.log("Q05Radio: cold play request failed " + failure.getClass().getSimpleName());
        }
        main.postDelayed(advancePlay, 650);
    }

    private boolean sendResumeKey() {
        Context context = getContext();
        try {
            PackageManager packages = context.getPackageManager();
            Intent open = new Intent(Intent.ACTION_MEDIA_BUTTON).setPackage(mediaPackage);
            ComponentName receiver = new ComponentName(mediaPackage, BUTTON_RECEIVER);
            if (music) {
                List<android.content.pm.ResolveInfo> candidates = packages.queryBroadcastReceivers(open, 0);
                receiver = null;
                for (android.content.pm.ResolveInfo candidate : candidates) {
                    android.content.pm.ActivityInfo info = candidate.activityInfo;
                    if (info == null || !mediaPackage.equals(info.packageName) || !info.exported) continue;
                    ComponentName match = new ComponentName(info.packageName, info.name);
                    if (BUTTON_RECEIVER.equals(info.name)) { receiver = match; break; }
                    if (receiver == null) receiver = match;
                }
            }
            if (receiver == null) {
                XposedBridge.log("Q05Radio: no media button receiver for " + mediaPackage);
                return false;
            }
            android.content.pm.ActivityInfo info = packages.getReceiverInfo(receiver, 0);
            if (!info.exported || !info.enabled || !info.applicationInfo.enabled) return false;
            open.setComponent(receiver)
                    .putExtra(Intent.EXTRA_KEY_EVENT, new KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_MEDIA_PLAY));
            context.sendBroadcast(open);
            XposedBridge.log("Q05Radio: cold play sent to media button receiver for " + mediaPackage);
            return true;
        } catch (PackageManager.NameNotFoundException | RuntimeException failure) {
            XposedBridge.log("Q05Radio: resume receiver unavailable " + failure.getClass().getSimpleName());
            return false;
        }
    }

    private void clearPlayRequest() {
        playRequestedAt = 0;
        playCommandSent = false;
        triedPlayWithoutState = false;
        resumeKeySent = false;
        triedResumeKey = false;
        searchedStations = false;
        lastStationAttemptAt = 0;
        cancelStartupBrowse();
        stationFolders.clear();
        visitedFolders.clear();
        main.removeCallbacks(advancePlay);
    }

    private void cancelStartupBrowse() {
        if (startupSubscription != null && browser != null && browser.isConnected()) {
            browser.unsubscribe(startupFolder, startupSubscription);
        }
        startupSubscription = null;
        startupFolder = null;
    }

    private void requestRecentMusic() {
        startupFolder = browser.getRoot();
        startupSubscription = new MediaBrowser.SubscriptionCallback() {
            @Override public void onChildrenLoaded(String parentId, List<MediaBrowser.MediaItem> children) {
                if (startupSubscription != this || playRequestedAt == 0) return;
                cancelStartupBrowse();
                searchedStations = true;
                if (controller != null && children.size() == 1 && children.get(0).isPlayable()
                        && !children.get(0).isBrowsable()) {
                    try {
                        controller.getTransportControls().playFromMediaId(children.get(0).getMediaId(), null);
                        playCommandSent = true;
                        XposedBridge.log("Q05Music: requested recent item");
                    } catch (RuntimeException failure) {
                        XposedBridge.log("Q05Music: recent item rejected " + failure.getClass().getSimpleName());
                    }
                } else {
                    XposedBridge.log("Q05Music: recent item unavailable, children=" + children.size());
                }
                main.post(advancePlay);
            }

            @Override public void onError(String parentId) {
                if (startupSubscription != this) return;
                cancelStartupBrowse();
                searchedStations = true;
                XposedBridge.log("Q05Music: recent library request rejected");
                main.post(advancePlay);
            }
        };
        browser.subscribe(startupFolder, startupSubscription);
    }

    private void findStartupStation() {
        String folder;
        do {
            folder = stationFolders.poll();
        } while (folder != null && !visitedFolders.add(folder));
        if (folder == null || visitedFolders.size() > 24 || browser == null || !browser.isConnected()) {
            searchedStations = true;
            return;
        }
        startupFolder = folder;
        startupSubscription = new MediaBrowser.SubscriptionCallback() {
            @Override public void onChildrenLoaded(String parentId, List<MediaBrowser.MediaItem> children) {
                if (startupSubscription != this || playRequestedAt == 0) return;
                cancelStartupBrowse();
                for (MediaBrowser.MediaItem item : children) {
                    if (item.isPlayable() && !item.isBrowsable() && controller != null) {
                        try {
                            requestStation(item.getMediaId());
                            playCommandSent = true;
                        } catch (RuntimeException failure) {
                            XposedBridge.log("Q05Radio: default station failed " + failure.getClass().getSimpleName());
                        }
                        searchedStations = true;
                        return;
                    }
                }
                // The radio root can expose both Home and Collection. Prefer Collection.
                for (MediaBrowser.MediaItem item : children) {
                    if (!item.isBrowsable()) continue;
                    CharSequence name = item.getDescription().getTitle();
                    if (name != null && ("Коллекция".contentEquals(name) || "Collection".contentEquals(name))) {
                        stationFolders.addFirst(item.getMediaId());
                    } else {
                        stationFolders.addLast(item.getMediaId());
                    }
                }
                findStartupStation();
            }

            @Override public void onError(String parentId) {
                if (startupSubscription != this || playRequestedAt == 0) return;
                cancelStartupBrowse();
                findStartupStation();
            }
        };
        browser.subscribe(folder, startupSubscription);
    }

    private static boolean isPlaying(PlaybackState state) {
        return state != null && (state.getState() == PlaybackState.STATE_PLAYING
                || state.getState() == PlaybackState.STATE_BUFFERING
                || state.getState() == PlaybackState.STATE_CONNECTING);
    }

    private void skip(int direction) {
        if (controller == null) return;
        PlaybackState state = controller.getPlaybackState();
        long actions = state == null ? 0 : state.getActions();
        int index = stationIndex();
        if ((actions & PlaybackState.ACTION_PLAY_FROM_MEDIA_ID) != 0 && index >= 0 && stationList.size() > 1) {
            play(stationList.get((index + direction + stationList.size()) % stationList.size()));
        } else if (direction > 0 && (actions & PlaybackState.ACTION_SKIP_TO_NEXT) != 0) {
            controller.getTransportControls().skipToNext();
        } else if (direction < 0 && (actions & PlaybackState.ACTION_SKIP_TO_PREVIOUS) != 0) {
            controller.getTransportControls().skipToPrevious();
        }
    }

    private void openRadio() {
        android.content.Intent intent = getContext().getPackageManager().getLaunchIntentForPackage(mediaPackage);
        if (intent == null) { subtitle.setText("Приложение недоступно"); return; }
        getContext().startActivity(intent.addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK));
    }

    void showStations() {
        if (catalog.getVisibility() == VISIBLE) { hideCatalog(); return; }
        clearPlayRequest();
        if (browser == null) { openRadio(); return; }
        if (!browser.isConnected()) {
            catalogRequested = true;
            if (connectionFailed) {
                browser.disconnect();
                connectionFailed = false;
                browser.connect();
            }
            subtitle.setText("Подключение к каталогу…");
            return;
        }
        path.clear();
        path.add(browser.getRoot());
        browse(browser.getRoot());
    }

    void setSourceSelector(View selector, View stationButton) {
        if (sourceSelector != null) detachSourceSelector();
        sourceSelector = selector;
        sourceStations = stationButton;
        placeSourceSelector();
    }

    private void detachSourceSelector() {
        if (sourceSelector.getParent() instanceof LinearLayout) {
            ((LinearLayout) sourceSelector.getParent()).removeView(sourceSelector);
        }
    }

    void refreshSourceSelector() {
        placeSourceSelector();
    }

    private void placeSourceSelector() {
        if (sourceSelector == null) return;
        boolean inCatalog = catalog.getVisibility() == VISIBLE;
        if (sourceStations != null) sourceStations.setVisibility(inCatalog ? GONE : VISIBLE);
        LinearLayout target = inCatalog ? catalogHeader : header;
        if (sourceSelector.getParent() == target) return;
        detachSourceSelector();
        LayoutParams params = new LayoutParams(-2, -2);
        params.setMarginStart(dp(12));
        target.addView(sourceSelector, params);
    }

    private void hideCatalog() {
        catalog.setVisibility(GONE);
        catalogHeader.setVisibility(GONE);
        header.setVisibility(VISIBLE);
        controls.setVisibility(VISIBLE);
        subtitle.setVisibility(VISIBLE);
        placeSourceSelector();
    }

    private void browse(String id) {
        if (browser == null || !browser.isConnected()) return;
        if (subscribedId != null && subscription != null) browser.unsubscribe(subscribedId, subscription);
        subscribedId = id;
        rows.removeAllViews();
        catalog.scrollTo(0, 0);
        rows.addView(text("Загрузка станций…", 23));
        catalog.setVisibility(VISIBLE);
        catalogHeader.setVisibility(VISIBLE);
        back.setText(path.size() > 1 ? "‹ Назад" : "‹ Станции");
        header.setVisibility(GONE);
        controls.setVisibility(GONE);
        subtitle.setVisibility(GONE);
        placeSourceSelector();
        final int epoch = generation;
        subscription = new MediaBrowser.SubscriptionCallback() {
            @Override public void onChildrenLoaded(String parentId, List<MediaBrowser.MediaItem> children) {
                if (!attached || generation != epoch || !id.equals(subscribedId)) return;
                rows.removeAllViews();
                List<MediaBrowser.MediaItem> playable = new ArrayList<>();
                for (MediaBrowser.MediaItem item : children) if (item.isPlayable()) playable.add(item);
                if (!playable.isEmpty()) stationList = playable;
                for (MediaBrowser.MediaItem item : children) {
                    CharSequence label = item.getDescription().getTitle();
                    Button row = button((label == null ? "Станция" : label.toString())
                            + (item.isBrowsable() ? " ›" : ""), () -> {
                        if (item.isBrowsable()) { path.add(item.getMediaId()); browse(item.getMediaId()); }
                        else if (item.isPlayable()) play(item);
                    });
                    row.setTag(item.getMediaId());
                    row.setEnabled(item.isBrowsable() || item.isPlayable());
                    if (item.isPlayable() && !item.isBrowsable()) {
                        ControlIcon play = new ControlIcon(ControlIcon.PLAY);
                        play.setBounds(0, 0, dp(20), dp(20));
                        row.setCompoundDrawables(null, null, play, null);
                    }
                    rows.addView(row, new LayoutParams(-1, dp(74)));
                }
                if (children.isEmpty()) rows.addView(text("Список пуст", 23));
                render();
                XposedBridge.log("Q05Radio: catalog items=" + children.size() + " playable=" + playable.size());
            }
            @Override public void onError(String parentId) {
                if (!attached || generation != epoch || !id.equals(subscribedId)) return;
                rows.removeAllViews();
                rows.addView(text("Не удалось загрузить станции", 23));
                XposedBridge.log("Q05Radio: catalog load failed");
            }
        };
        browser.subscribe(id, subscription);
    }

    private void scrollCatalog(int direction) {
        int distance = Math.max(dp(74), catalog.getHeight() - dp(74));
        catalog.scrollBy(0, direction * distance);
    }

    private void updateCatalogArrows() {
        scrollUp.setEnabled(catalog.canScrollVertically(-1));
        scrollDown.setEnabled(catalog.canScrollVertically(1));
    }

    private void play(MediaBrowser.MediaItem item) {
        if (controller == null) { subtitle.setText("Плеер ещё не подключён"); return; }
        PlaybackState state = controller.getPlaybackState();
        if (state == null || (state.getActions() & PlaybackState.ACTION_PLAY_FROM_MEDIA_ID) == 0) {
            subtitle.setText("Плеер не разрешил выбор станции"); return;
        }
        clearPlayRequest();
        requestStation(item.getMediaId());
        hideCatalog();
        render();
    }

    private void requestStation(String id) {
        controller.getTransportControls().playFromMediaId(id, null);
        selectedId = id;
        getContext().getSharedPreferences("q05_radio", Context.MODE_PRIVATE)
                .edit().putString(LAST_STATION, id).apply();
        XposedBridge.log("Q05Radio: station play requested");
    }
}
