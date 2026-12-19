package ru.wancheez.b216widgets;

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
import android.media.session.PlaybackState;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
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

/** Q05 Widgets 0.41 player and station browser, embedded in the B216 music slot. */
final class RadioCard extends LinearLayout implements View.OnAttachStateChangeListener {
    private final String mediaPackage, label, appLabel;
    private final boolean music;
    private final LinearLayout transport;
    private final IconButton open;
    private CardSkin skin;
    private View sourceSelector;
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
    private final LinearLayout rows, controls, header, catalogHeader;
    private final ScrollView catalog;
    private final boolean preview;
    private final List<String> path = new ArrayList<>();
    private List<MediaBrowser.MediaItem> stationList = new ArrayList<>();
    private MediaBrowser browser;
    private MediaBrowser.SubscriptionCallback subscription;
    private String subscribedId;
    private MediaController controller;
    private SessionObserver observer;
    private PlaybackState state;
    private MediaMetadata metadata;
    private boolean discovering;
    private String lastStation;
    private boolean attached;
    private boolean connectionFailed, catalogRequested;
    private int generation;
    private volatile long playRequestedAt;
    private boolean playCommandSent, resumeKeySent, triedPlayWithoutState, triedResumeKey;
    private final Runnable advancePlay = this::advancePlayRequest;
    private String selectedId;
    private final java.util.ArrayDeque<String> stationFolders = new java.util.ArrayDeque<>();
    private final java.util.Set<String> visitedFolders = new java.util.HashSet<>();
    private MediaBrowser.SubscriptionCallback startupSubscription;
    private String startupFolder;
    private boolean searchedStations;
    private long lastStationAttemptAt;

    RadioCard(Context context, boolean preview, boolean music) {
        super(context);
        this.preview = preview;
        this.music = music;
        skin = CardSkin.read(context, null);
        mediaPackage = music ? MediaPackages.YANDEX_MUSIC : MediaPackages.YANDEX_RADIO;
        label = music ? "Музыка" : "Радио";
        appLabel = music ? "Яндекс Музыка" : "Яндекс Радио";
        setOrientation(VERTICAL);
        setPadding(dp(24), dp(22), dp(24), dp(20));
        header = new LinearLayout(context);
        header.setGravity(Gravity.CENTER_VERTICAL);
        badge = new ImageView(context);
        badge.setImageDrawable(new ControlIcon(ControlIcon.RADIO));
        badge.setPadding(dp(15), dp(15), dp(15), dp(15));
        badge.setClipToOutline(true);
        badge.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
        int artworkSize = dp(72);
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
        subtitle = text(appLabel, 19);
        subtitle.setMaxLines(1);
        subtitle.setEllipsize(TextUtils.TruncateAt.END);
        captions.addView(subtitle, new LayoutParams(-1, -2));
        header.addView(captions, new LayoutParams(0, -2, 1));
        open = iconButton(ControlIcon.OPEN, "Открыть " + appLabel, this::openRadio);
        open.setEnabled(!preview);
        addView(header, new LayoutParams(-1, 0, 1));
        controls = new LinearLayout(context);
        controls.setBaselineAligned(false);
        controls.setGravity(Gravity.CENTER_VERTICAL);
        previous = iconButton(ControlIcon.PREVIOUS, music ? "Предыдущий трек" : "Предыдущая станция", () -> skip(-1));
        toggle = iconButton(ControlIcon.PLAY, "Включить радио", this::togglePlayback);
        next = iconButton(ControlIcon.NEXT, music ? "Следующий трек" : "Следующая станция", () -> skip(1));
        stations = iconButton(ControlIcon.LIST, "Станции", this::showStations);
        transport = new LinearLayout(context);
        transport.setGravity(Gravity.CENTER);
        transport.setBaselineAligned(false);
        LayoutParams previousParams = new LayoutParams(dp(86), dp(64));
        previousParams.setMarginEnd(dp(14));
        transport.addView(previous, previousParams);
        transport.addView(toggle, new LayoutParams(dp(64), dp(64)));
        LayoutParams nextParams = new LayoutParams(dp(86), dp(64));
        nextParams.setMarginStart(dp(14));
        transport.addView(next, nextParams);
        FrameLayout actions = new FrameLayout(context);
        actions.addView(transport, new FrameLayout.LayoutParams(-2, -2, Gravity.CENTER));
        actions.addView(open, new FrameLayout.LayoutParams(dp(54), dp(54),
                Gravity.START | Gravity.CENTER_VERTICAL));
        if (!music) {
            actions.addView(stations, new FrameLayout.LayoutParams(dp(54), dp(54),
                    Gravity.END | Gravity.CENTER_VERTICAL));
        }
        controls.addView(actions, new LayoutParams(-1, -1));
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
        catalogHeader.setVisibility(GONE);
        addView(catalogHeader, new LayoutParams(-1, dp(70)));
        catalog = new ScrollView(context);
        rows = new LinearLayout(context);
        rows.setOrientation(VERTICAL);
        rows.setDividerDrawable(new ColorDrawable(0x12ffffff));
        rows.setShowDividers(SHOW_DIVIDER_MIDDLE);
        catalog.addView(rows);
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
        view.setTextColor(skin.text);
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
    void applySkin(CardSkin skin) {
        this.skin = skin;
        title.setTextColor(skin.text);
        subtitle.setTextColor(skin.mode.status);
        badge.setBackground(surface(skin.accent, 13));
        if (badge.getDrawable() instanceof ControlIcon) ((ControlIcon) badge.getDrawable()).color(skin.text);
        transport.setBackground(surface(skin.mode.button, 36));
        for (IconButton button : new IconButton[]{previous, toggle, next, stations, open})
            button.icon.color(skin.text);
        toggle.setBackground(ripple(skin.accent, 34));
        open.setBackground(ripple(skin.button, 12));
        stations.setBackground(ripple(skin.mode.button, 14));
        rows.setDividerDrawable(new ColorDrawable(skin.outline));
        styleRow(back);
        for (int i = 0; i < rows.getChildCount(); i++)
            styleRow((TextView) rows.getChildAt(i));
    }

    private RippleDrawable ripple(int fill, int radius) {
        return new RippleDrawable(ColorStateList.valueOf(skin.outline), surface(fill, radius), null);
    }

    private void styleRow(TextView row) {
        row.setTextColor(new ColorStateList(new int[][] {
                new int[] {-android.R.attr.state_enabled}, new int[0]},
                new int[] {skin.mode.status, skin.text}));
        Drawable icon = row.getCompoundDrawables()[2];
        if (icon instanceof ControlIcon) ((ControlIcon) icon).color(skin.text);
        row.setBackground(ripple(row.isSelected() ? skin.accent : 0, 10));
    }

    private void styleButton(Button button) {
        button.setAllCaps(false);
        styleRow(button);
        button.setMinWidth(0);
        button.setMinHeight(0);
        button.setMinimumWidth(0);
        button.setMinimumHeight(0);
        button.setStateListAnimator(null);
        button.setElevation(0);
        button.setBackgroundTintList(null);
    }
    private IconButton iconButton(int kind, String description, Runnable action) {
        IconButton button = new IconButton(getContext(), kind);
        button.setContentDescription(description);
        action(button, action);
        return button;
    }

    private void action(View button, Runnable action) {
        if (preview) return;
        button.setOnClickListener(v -> {
            try { action.run(); }
            catch (RuntimeException failure) { fail("Команда недоступна", failure); }
        });
    }

    private final class IconButton extends ImageButton {
        private final ControlIcon icon;

        IconButton(Context context, int kind) {
            super(context);
            int size = kind == ControlIcon.PREVIOUS || kind == ControlIcon.NEXT ? 36
                    : kind == ControlIcon.OPEN ? 26 : kind == ControlIcon.PLAY ? 34 : 30;
            icon = new ControlIcon(kind, dp(size));
            setImageDrawable(icon);
            setScaleType(ImageView.ScaleType.CENTER_INSIDE);
            setPadding(0, 0, 0, 0);
            setMinimumWidth(0);
            setMinimumHeight(0);
            setStateListAnimator(null);
            setBackgroundTintList(null);
            setBackground(new RippleDrawable(ColorStateList.valueOf(0x26ffffff),
                    null, surface(0xffffffff, 14)));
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
    private static final class ControlIcon extends Drawable {
        static final int PLAY = 0, PAUSE = 1, PREVIOUS = 2, NEXT = 3, LIST = 4, RADIO = 5, OPEN = 6;
        int kind;
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final int size;
        ControlIcon(int kind) { this(kind, 32); }
        ControlIcon(int kind, int size) {
            this.kind = kind;
            this.size = size;
            paint.setColor(0xffffffff);
            paint.setAlpha(220);
            paint.setStrokeWidth(1.8f);
            paint.setStrokeCap(Paint.Cap.ROUND);
            paint.setStrokeJoin(Paint.Join.ROUND);
            paint.setStyle(Paint.Style.STROKE);
        }
        void color(int color) {
            int alpha = paint.getAlpha();
            paint.setColor(color);
            setAlpha(alpha);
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
        XposedBridge.log("B216Radio: " + message + ": " + failure.getClass().getSimpleName());
    }

    @Override public void onViewAttachedToWindow(View view) {
        if (preview || attached) return;
        attached = true;
        connectionFailed = false;
        catalogRequested = false;
        generation++;
        observer = new SessionObserver(getContext(), mediaPackage, null, true, this::show);
        if (!music) {
            int epoch = generation;
            Context app = getContext().getApplicationContext();
            observer.execute(() -> {
                String saved = app.getSharedPreferences("q05_radio", Context.MODE_PRIVATE).getString(LAST_STATION, null);
                main.post(() -> {
                    if (generation == epoch && selectedId == null) lastStation = saved;
                });
            });
        }
    }

    private void connectBrowser(int epoch) {
        if (discovering) return;
        discovering = true;
        observer.execute(() -> {
            ComponentName service = findBrowserService();
            main.post(() -> {
                if (!attached || generation != epoch) return;
                discovering = false;
                if (service == null && catalogRequested) {
                    catalogRequested = false;
                    openRadio();
                    return;
                }
                if (catalogRequested || playRequestedAt != 0) connectBrowser(epoch, service);
            });
        });
    }

    private void connectBrowser(int epoch, ComponentName service) {
        if (service == null) {
            if (playRequestedAt == 0) subtitle.setText(music ? appLabel : "Каталог недоступен");
            XposedBridge.log("B216Radio: no exported browser service");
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
                            observer.browser(browser.getSessionToken());
                            XposedBridge.log("B216Radio: browser connected");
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
                        XposedBridge.log("B216Radio: browser connection failed");
                        observer.refresh();
                        if (playRequestedAt != 0) advancePlayRequest();
                    }
                    @Override public void onConnectionSuspended() {
                        if (generation != epoch || !attached) return;
                        connectionFailed = true;
                        subtitle.setText("Связь с радио прервана");
                        observer.browser(null);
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
            if (music) XposedBridge.log("B216Music: library service exported=" + known.exported
                    + " enabled=" + enabled + " override=" + override);
            return known.exported && enabled && known.applicationInfo.enabled ? component : null;
        } catch (android.content.pm.PackageManager.NameNotFoundException | RuntimeException failure) {
            XposedBridge.log("B216Radio: browser discovery failed: " + failure.getClass().getSimpleName());
            return null;
        }
    }

    @Override public void onViewDetachedFromWindow(View view) {
        if (!attached) return;
        attached = false;
        clearPlayRequest();
        generation++;
        discovering = false;
        observer.close();
        observer = null;
        controller = null;
        state = null;
        metadata = null;
        render();
        if (browser != null) {
            try { browser.disconnect(); }
            catch (RuntimeException failure) { fail("Ошибка отключения каталога", failure); }
        }
        browser = null;
        subscription = null;
        subscribedId = null;
        hideCatalog();
        path.clear();
    }

    private void show(MediaController value, PlaybackState status, MediaMetadata data, String pkg, String name) {
        if (controller != value && playRequestedAt != 0) {
            playCommandSent = false;
            triedPlayWithoutState = false;
        }
        controller = value;
        state = status;
        metadata = data;
        render();
        if (playRequestedAt != 0) advancePlayRequest();
    }

    private int stationIndex() {
        String id = null;
        if (metadata != null) id = metadata.getString(MediaMetadata.METADATA_KEY_MEDIA_ID);
        // When metadata has an ID it is authoritative, including external station changes.
        if (id == null) id = selectedId;
        if (id == null) return -1;
        for (int i = 0; i < stationList.size(); i++)
            if (id.equals(stationList.get(i).getMediaId())) return i;
        return -1;
    }

    private void showArtwork(android.graphics.Bitmap bitmap) {
        if (bitmap == null) {
            if (badge.getDrawable() instanceof ControlIcon) return;
            badge.setPadding(dp(15), dp(15), dp(15), dp(15));
            ControlIcon placeholder = new ControlIcon(ControlIcon.RADIO);
            placeholder.color(skin.text);
            badge.setImageDrawable(placeholder);
        } else {
            badge.setPadding(0, 0, 0, 0);
            badge.setImageBitmap(bitmap);
        }
    }

    private void render() {
        long actions = state == null ? 0 : state.getActions();
        boolean playing = isPlaying(state);
        if (metadata == null) {
            title.setText(label);
            subtitle.setText(appLabel);
            if (music) showArtwork(null);
        } else {
            MediaDescription description = metadata.getDescription();
            title.setText(description.getTitle() == null ? label : description.getTitle());
            CharSequence detail = description.getSubtitle();
            if (music) showArtwork(description.getIconBitmap());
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
        String currentId = metadata == null ? selectedId : metadata.getString(MediaMetadata.METADATA_KEY_MEDIA_ID);
        for (int i = 0; i < rows.getChildCount(); i++) {
            View row = rows.getChildAt(i);
            boolean selected = currentId != null && currentId.equals(row.getTag());
            if (row.isSelected() != selected) {
                row.setSelected(selected);
                if (row instanceof Button) styleRow((Button) row);
            }
        }
    }

    private void togglePlayback() {
        if (isPlaying(state)) {
            clearPlayRequest();
            if ((state.getActions() & (PlaybackState.ACTION_PAUSE | PlaybackState.ACTION_PLAY_PAUSE)) != 0)
                observer.command(controller, controls -> controls.pause());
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
        observer.refresh();
        if (controller == null || !music || state == null
                || state.getState() == PlaybackState.STATE_NONE || state.getState() == PlaybackState.STATE_STOPPED) {
            if (browser == null) connectBrowser(generation);
            else if (connectionFailed) {
                try {
                    browser.disconnect();
                    connectionFailed = false;
                    browser.connect();
                } catch (RuntimeException failure) {
                    connectionFailed = true;
                    XposedBridge.log("B216Radio: cold browser retry " + failure.getClass().getSimpleName());
                }
            }
        }
        advancePlayRequest();
    }

    private void advancePlayRequest() {
        main.removeCallbacks(advancePlay);
        if (!attached || playRequestedAt == 0) return;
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
            XposedBridge.log("B216Radio: cold play timed out");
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
                String last = lastStation;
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
                observer.command(controller, controls -> controls.play());
                XposedBridge.log("B216Radio: cold play through media session");
            } else if (music && !playCommandSent && !resumeKeySent && elapsed >= 2200 && controller != null
                    && !triedPlayWithoutState && (state == null || state.getState() == PlaybackState.STATE_NONE)) {
                triedPlayWithoutState = true;
                observer.command(controller, controls -> controls.play());
                XposedBridge.log("B216Radio: play requested on initializing session");
            } else if (!triedResumeKey && elapsed >= 3800 && !isPlaying(state)
                    && (lastStationAttemptAt == 0 || searchedStations)) {
                triedResumeKey = true;
                long requested = playRequestedAt;
                resumeKeySent = true;
                observer.execute(() -> {
                    if (playRequestedAt != requested) return;
                    boolean sent = sendResumeKey(requested);
                    main.post(() -> {
                        if (playRequestedAt == requested) resumeKeySent = sent;
                    });
                });
            }
        } catch (RuntimeException failure) {
            XposedBridge.log("B216Radio: cold play request failed " + failure.getClass().getSimpleName());
        }
        main.postDelayed(advancePlay, 650);
    }

    private boolean sendResumeKey(long requested) {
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
                XposedBridge.log("B216Radio: no media button receiver for " + mediaPackage);
                return false;
            }
            android.content.pm.ActivityInfo info = packages.getReceiverInfo(receiver, 0);
            if (!info.exported || !info.enabled || !info.applicationInfo.enabled) return false;
            open.setComponent(receiver)
                    .putExtra(Intent.EXTRA_KEY_EVENT, new KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_MEDIA_PLAY));
            if (requested != playRequestedAt) return false;
            context.sendBroadcast(open);
            XposedBridge.log("B216Radio: cold play sent to media button receiver for " + mediaPackage);
            return true;
        } catch (PackageManager.NameNotFoundException | RuntimeException failure) {
            XposedBridge.log("B216Radio: resume receiver unavailable " + failure.getClass().getSimpleName());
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
                        String id = children.get(0).getMediaId();
                        observer.command(controller, controls -> controls.playFromMediaId(id, null));
                        playCommandSent = true;
                        XposedBridge.log("B216Music: requested recent item");
                    } catch (RuntimeException failure) {
                        XposedBridge.log("B216Music: recent item rejected " + failure.getClass().getSimpleName());
                    }
                } else {
                    XposedBridge.log("B216Music: recent item unavailable, children=" + children.size());
                }
                main.post(advancePlay);
            }

            @Override public void onError(String parentId) {
                if (startupSubscription != this) return;
                cancelStartupBrowse();
                searchedStations = true;
                XposedBridge.log("B216Music: recent library request rejected");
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
                            XposedBridge.log("B216Radio: default station failed " + failure.getClass().getSimpleName());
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
        long actions = state == null ? 0 : state.getActions();
        int index = stationIndex();
        if ((actions & PlaybackState.ACTION_PLAY_FROM_MEDIA_ID) != 0 && index >= 0 && stationList.size() > 1) {
            play(stationList.get((index + direction + stationList.size()) % stationList.size()));
        } else if (direction > 0 && (actions & PlaybackState.ACTION_SKIP_TO_NEXT) != 0) {
            observer.command(controller, controls -> controls.skipToNext());
        } else if (direction < 0 && (actions & PlaybackState.ACTION_SKIP_TO_PREVIOUS) != 0) {
            observer.command(controller, controls -> controls.skipToPrevious());
        }
    }

    private void openRadio() {
        Context app = getContext().getApplicationContext();
        int epoch = generation;
        observer.execute(() -> {
            Intent intent = app.getPackageManager().getLaunchIntentForPackage(mediaPackage);
            main.post(() -> {
                if (!attached || generation != epoch) return;
                if (intent == null) { subtitle.setText("Приложение недоступно"); return; }
                try { app.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)); }
                catch (RuntimeException missing) { fail("Приложение недоступно", missing); }
            });
        });
    }

    private void showStations() {
        if (catalog.getVisibility() == VISIBLE) { hideCatalog(); return; }
        clearPlayRequest();
        if (browser == null) {
            catalogRequested = true;
            subtitle.setText("Подключение к каталогу…");
            connectBrowser(generation);
            return;
        }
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

    void setSourceSelector(View selector) {
        if (sourceSelector != null) detachSourceSelector();
        sourceSelector = selector;
        placeSourceSelector();
    }

    private void detachSourceSelector() {
        if (sourceSelector.getParent() instanceof LinearLayout) {
            ((LinearLayout) sourceSelector.getParent()).removeView(sourceSelector);
        }
    }

    private void placeSourceSelector() {
        if (sourceSelector == null) return;
        LinearLayout target = catalog.getVisibility() == VISIBLE ? catalogHeader : header;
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
                        play.color(skin.text);
                        play.setBounds(0, 0, dp(20), dp(20));
                        row.setCompoundDrawables(null, null, play, null);
                    }
                    rows.addView(row, new LayoutParams(-1, dp(74)));
                }
                if (children.isEmpty()) rows.addView(text("Список пуст", 23));
                render();
                XposedBridge.log("B216Radio: catalog items=" + children.size() + " playable=" + playable.size());
            }
            @Override public void onError(String parentId) {
                if (!attached || generation != epoch || !id.equals(subscribedId)) return;
                rows.removeAllViews();
                rows.addView(text("Не удалось загрузить станции", 23));
                XposedBridge.log("B216Radio: catalog load failed");
            }
        };
        browser.subscribe(id, subscription);
    }

    private void play(MediaBrowser.MediaItem item) {
        if (controller == null) { subtitle.setText("Плеер ещё не подключён"); return; }
        if (state == null || (state.getActions() & PlaybackState.ACTION_PLAY_FROM_MEDIA_ID) == 0) {
            subtitle.setText("Плеер не разрешил выбор станции"); return;
        }
        clearPlayRequest();
        requestStation(item.getMediaId());
        hideCatalog();
        render();
    }

    private void requestStation(String id) {
        selectedId = lastStation = id;
        Context app = getContext().getApplicationContext();
        observer.command(controller, controls -> {
            controls.playFromMediaId(id, null);
            app.getSharedPreferences("q05_radio", Context.MODE_PRIVATE)
                    .edit().putString(LAST_STATION, id).apply();
        });
        XposedBridge.log("B216Radio: station play requested");
    }
}
