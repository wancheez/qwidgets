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
        for (int i = 8; i < getChildCount(); i++)
            ((WidgetCell) getChildAt(i)).colors(colors.mode);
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
            WidgetCell cell = new WidgetCell(getContext(), b, preview);
            cell.divideFrom(card);
            addView(cell, slot(b.pos, b.width, b.height));
        }
        if (getParent() != null) applySkin(CardSkin.read(getContext(), null));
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
