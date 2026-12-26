package ru.wancheez.b216widgets;

import android.content.Context;
import android.database.*;
import android.os.*;
import android.view.*;
import android.widget.*;
import java.util.*;
import ru.wancheez.b216widgets.WidgetSpec.*;

final class WidgetGrid extends GridLayout {
    static final long RETAIN_MS = 15_000;
    private final String id;
    private final WidgetSpec builtIn;
    private final boolean preview;
    private static final Handler ui = new Handler(Looper.getMainLooper());
    private static final java.util.concurrent.ExecutorService reader =
            java.util.concurrent.Executors.newSingleThreadExecutor();
    private static final Set<WidgetGrid> attached = Collections.newSetFromMap(new WeakHashMap<>());
    private static volatile Map<String, WidgetSpec> catalog = Collections.emptyMap();
    private static ContentObserver observer;
    private static boolean registered; // reader thread only
    private static boolean loaded;
    private static int revision;
    private static final long[] RETRIES = {1000, 3000, 10000, 30000};
    static java.util.function.Consumer<Map<String, WidgetSpec>> onChange = WidgetGrid::publish;
    private WidgetSpec rendered;
    // Called on the launcher's main looper. Neither registration nor the first
    // provider start may hold up loadCardMap, even if the module process is cold.
    static void start(Context context) {
        if (observer != null) return;
        Context app = context.getApplicationContext();
        observer = new ContentObserver(ui) {
            @Override public void onChange(boolean self) { request(app, 0); }
        };
        request(app, 0);
    }

    private static void request(Context app, int attempt) {
        int ticket = ++revision;
        reader.execute(() -> {
            if (!registered) {
                try {
                    app.getContentResolver().registerContentObserver(MusicProvider.WIDGETS, false, observer);
                    registered = true;
                } catch (RuntimeException error) {
                    NativeSurfaceHost.log("widget observer: " + error);
                }
            }
            Map<String, WidgetSpec> next = query(app);
            boolean retry = next == null || !registered;
            ui.post(() -> {
                if (ticket != revision) return;
                if (next != null) onChange.accept(next);
                if (retry && attempt < RETRIES.length) ui.postDelayed(() -> {
                    if (ticket == revision) request(app, attempt + 1);
                }, RETRIES[attempt]);
            });
        });
    }

    static Map<String, String> labels(String placement) {
        return loaded ? WidgetCatalog.labels(catalog) : WidgetCatalog.reserved(placement);
    }

    private static Map<String, WidgetSpec> query(Context app) {
        try (Cursor cursor = app.getContentResolver().query(MusicProvider.WIDGETS, null, null, null, null)) {
            if (cursor != null && cursor.moveToFirst()) return WidgetSpec.parse(cursor.getString(0));
        } catch (Exception e) { NativeSurfaceHost.log("widget catalog: " + e); }
        return null; // A provider error must never look like deleting all widgets.
    }

    static void publish(Map<String, WidgetSpec> next) {
        loaded = true;
        catalog = next;
        for (WidgetGrid grid : new ArrayList<>(attached)) grid.reload();
    }

    WidgetGrid(Context context, String id, boolean preview) {
        super(context);
        WidgetCaches.install(context);
        this.id = id;
        builtIn = WidgetSpec.builtIn(id);
        this.preview = preview;
        reload();
    }

    static void setup(GridLayout grid) {
        inset(grid);
        grid.setColumnCount(4);
        grid.setRowCount(2);
        // Keep even empty tracks in the weighted grid.
        for (int i = 0; i < 8; i++) {
            LayoutParams p = new LayoutParams(spec(i/4, 1, FILL, 1f), spec(i%4, 1, FILL, 1f));
            p.width = p.height = 0;
            grid.addView(new Space(grid.getContext()), p);
        }
    }

    private static void inset(GridLayout grid) {
        // The outer cells also contribute their normal half-gap.
        int padding = CardFrame.dp(grid.getContext(), 12);
        grid.setPadding(padding, padding, padding, padding);
    }

    static LayoutParams slot(int pos, int w, int h) {
        LayoutParams p = new LayoutParams(spec(pos/4, h, FILL), spec(pos%4, w, FILL));
        p.width = p.height = 0;
        p.setMargins(4,4,4,4);
        return p;
    }

    void applySkin(CardSkin colors) {
        inset(this);
        for (int i = 8; i < getChildCount(); i++) {
            LinearLayout cell = (LinearLayout)getChildAt(i);
            cell.setBackground(CardFrame.background(getContext(), colors.button, colors.outline));
            for (int j = 0; j < cell.getChildCount(); j++) {
                View v = cell.getChildAt(j);
                if (v instanceof TextView) ((TextView)v).setTextColor(colors.text);
                if (v instanceof ImageView && ((ImageView)v).getDrawable() instanceof WidgetIcon)
                    ((ImageView)v).setColorFilter(colors.text);
                if (v instanceof NativeSurfaceCard) ((NativeSurfaceCard)v).applyColors(colors.mode);
            }
        }
    }

    private TextView text(String value) {
        TextView t = new TextView(getContext());
        styleText(t, value);
        // Let autosizing measure the actual cell width even for single-line captions.
        t.setHorizontallyScrolling(false);
        t.setEllipsize(android.text.TextUtils.TruncateAt.END);
        int side = CardFrame.dp(getContext(), 8);
        t.setPadding(side, 0, side, CardFrame.dp(getContext(), 6));
        return t;
    }

    static void styleText(TextView t, String value) {
        t.setGravity(Gravity.CENTER);
        t.setText(value);
        t.setSingleLine();
        t.setAutoSizeTextTypeUniformWithConfiguration(10, 24, 1, android.util.TypedValue.COMPLEX_UNIT_SP);
    }

    private void reload() {
        WidgetSpec card = builtIn != null ? builtIn : catalog.get(id);
        if (rendered == card || (card != null && card.sameLayout(rendered))) return;
        rendered = card;
        removeAllViews();
        setup(this);
        if (card == null) return;
        for (Block b : card.blocks) {
            LinearLayout cell = new LinearLayout(getContext());
            cell.setOrientation(LinearLayout.VERTICAL);
            addView(cell, slot(b.pos, b.width, b.height));
            View content;
            if (b.kind == Kind.shortcut) content = AppShortcuts.bind(cell, b, preview);
            else if (preview && b.caption == Caption.ICON) {
                ImageView icon = new ImageView(getContext());
                icon.setImageDrawable(new WidgetIcon(b.kind, 0xffffffff));
                int inset = CardFrame.dp(getContext(), 32);
                icon.setPadding(inset, inset, inset, inset);
                content = icon;
            } else if (preview) content = text(builtIn != null ? b.label : b.kind.title);
            else if (b.kind.signal != null) content = new ReadingLabel(getContext(), b);
            else if (b.kind.category == Category.CLOCK) content = clock(b.kind);
            else if (b.kind.category == Category.WEATHER) content = new WeatherLabel(getContext(), b.kind);
            else if (b.kind.category == Category.MUSIC) content = MusicBlocks.create(cell, b.kind);
            else content = new NativeSurfaceCard(getContext(), false, b.kind.name());
            if (b.caption == Caption.ICON && (preview || b.nativeIcon())) content.setContentDescription(b.label);
            cell.addView(content, new LinearLayout.LayoutParams(-1,0,1));
            if (b.caption == Caption.TEXT && (!preview || b.kind == Kind.shortcut || (builtIn == null && !b.label.equals(b.kind.title))))
                cell.addView(text(b.label), new LinearLayout.LayoutParams(-1, CardFrame.dp(getContext(), 36)));
        }
        if (getParent() != null) applySkin(CardSkin.read(getContext(), null));
    }

    private TextClock clock(Kind kind) {
        TextClock view = new TextClock(getContext());
        styleText(view, "");
        String pattern = kind == Kind.clock ? "HH:mm" : kind == Kind.date ? "dd.MM.yyyy" : "EEEE";
        view.setFormat12Hour(pattern);
        view.setFormat24Hour(pattern);
        if (kind == Kind.clock) view.setAutoSizeTextTypeUniformWithConfiguration(
                16, 56, 1, android.util.TypedValue.COMPLEX_UNIT_SP);
        return view;
    }

    private static final class ReadingLabel extends TextView {
        private final VehicleReadings.Signal signal;
        private Runnable unsubscribe;
        private final Runnable clearReading = () -> {
            charge = Double.NaN;
            display("—");
        };

        private final android.graphics.Paint bar = new android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG);
        private final boolean gauge;
        private final WidgetIcon battery;
        private final int iconHeight;
        private final String caption;
        private double charge = Double.NaN;

        ReadingLabel(Context context, Block block) {
            super(context);
            signal = block.kind.signal;
            caption = block.label;
            gauge = block.kind == Kind.batteryBar;
            battery = block.caption == Caption.ICON ? new WidgetIcon(block.kind, 0xffffffff) : null;
            iconHeight = CardFrame.dp(context, 40);
            styleText(this, "—");
            if (battery != null || gauge) {
                // A centered single-line TextView scrolls its canvas far outside the viewport.
                setHorizontallyScrolling(false);
                setPadding(0, 0, 0, battery != null ? iconHeight : CardFrame.dp(context, 16));
            }
            if (battery != null) setContentDescription(block.label + " —");
        }

        private void display(String value) {
            if (value.contentEquals(getText())) return;
            setText(value);
            if (battery != null) setContentDescription(caption + " " + value);
        }

        @Override protected void onDraw(android.graphics.Canvas canvas) {
            super.onDraw(canvas);
            if (battery != null) {
                int center = getHeight() / 2 + iconHeight / 2;
                battery.setBounds(0, center - iconHeight / 2, getWidth(), center + iconHeight / 2);
                battery.setColor(getCurrentTextColor());
                battery.setCharge(charge);
                battery.draw(canvas);
                return;
            }
            if (!gauge || !Double.isFinite(charge)) return;
            float left = getWidth() * .08f, width = getWidth() - 2 * left;
            float r = CardFrame.dp(getContext(), 4), y = getHeight() - 3 * r;
            bar.setColor(getCurrentTextColor());
            bar.setAlpha(50);
            canvas.drawRoundRect(left, y - r, left + width, y + r, r, r, bar);
            bar.setAlpha(255);
            canvas.drawRoundRect(left, y - r, left + width * (float)charge / 100, y + r, r, r, bar);
        }

        @Override public void onVisibilityAggregated(boolean visible) {
            super.onVisibilityAggregated(visible);
            if (!visible) {
                stop();
                return;
            }
            if (unsubscribe == null) {
                unsubscribe = VehicleFeed.subscribe(getContext(), signal, value -> {
                    // The initial synchronous snapshot can be expired. Keep the last
                    // label until the fresh sample arrives or the feed times out.
                    ui.removeCallbacks(clearReading);
                    if (unsubscribe == null && !Double.isFinite(value)) {
                        ui.postDelayed(clearReading, 5500);
                        return;
                    }
                    charge = value;
                    display(signal.label(value));
                });
            }
        }

        private void stop() {
            ui.removeCallbacks(clearReading);
            if (unsubscribe == null) return;
            unsubscribe.run();
            unsubscribe = null;
        }

        @Override protected void onDetachedFromWindow() {
            stop();
            super.onDetachedFromWindow();
        }
    }

    @Override protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        if (builtIn == null) attached.add(this);
        reload();
    }

    @Override protected void onDetachedFromWindow() {
        attached.remove(this);
        super.onDetachedFromWindow();
    }
}
