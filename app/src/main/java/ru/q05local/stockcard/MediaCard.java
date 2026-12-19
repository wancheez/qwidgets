package ru.q05local.stockcard;

import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.view.Gravity;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

final class MediaCard extends LinearLayout {
    private final boolean light = WidgetTheme.isLight(getContext());
    private final boolean preview;
    private final SharedPreferences preferences;
    private final RadioCard[] players;
    private final TextView[] tabs = new TextView[2];
    private final FrameLayout content;
    private final LinearLayout sourceControls;
    private final TextView stations;
    private RadioCard activePlayer;
    private EqualizerPanel equalizer;

    MediaCard(Context context, boolean preview) {
        super(context);
        this.preview = preview;
        preferences = context.getSharedPreferences("q05_media_card", Context.MODE_PRIVATE);
        players = new RadioCard[] {
                new RadioCard(context, preview, false, this::toggleEqualizer),
                new RadioCard(context, preview, true, this::toggleEqualizer)
        };
        setOrientation(VERTICAL);
        GradientDrawable backdrop = new GradientDrawable(GradientDrawable.Orientation.TL_BR,
                new int[] {(light ? 0xfff7faff : 0xeb26364f), (light ? 0xffedf3fb : 0xee172337), (light ? 0xffe5edf8 : 0xf0121d2f)});
        backdrop.setCornerRadius(dp(18));
        backdrop.setStroke(dp(1), (light ? 0xffb4c5db : 0x695c7497));
        setBackground(backdrop);
        setClipToOutline(true);

        sourceControls = new LinearLayout(context);
        LinearLayout segment = sourceControls;
        segment.setGravity(Gravity.CENTER_VERTICAL);
        segment.setPadding(dp(4), dp(4), dp(4), dp(4));
        segment.setBackground(surface((light ? 0xffd9e5f4 : 0x99152036), 20));
        for (int i = 0; i < tabs.length; i++) {
            final int source = i;
            TextView tab = new TextView(context);
            tab.setText(i == 0 ? "Радио" : "Музыка");
            tab.setTextSize(18);
            tab.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
            tab.setGravity(Gravity.CENTER);
            tab.setOnClickListener(view -> select(source));
            tabs[i] = tab;
            segment.addView(tab, new LayoutParams(dp(91), dp(46)));
        }
        stations = new TextView(context);
        stations.setText("Радиостанции");
        stations.setTextSize(18);
        stations.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        stations.setTextColor((light ? 0xff163154 : 0xfff6f8ff));
        stations.setGravity(Gravity.CENTER);
        stations.setBackground(new android.graphics.drawable.RippleDrawable(
                android.content.res.ColorStateList.valueOf((light ? 0x261d4a84 : 0x26ffffff)), surface((light ? 0xffcfdef0 : 0xff344964), 15), null));
        stations.setOnClickListener(view -> players[0].showStations());
        stations.setEnabled(!preview);
        content = new FrameLayout(context) {
            @Override protected void onLayout(boolean changed, int left, int top, int right, int bottom) {
                super.onLayout(changed, left, top, right, bottom);
                if (stations.getVisibility() != VISIBLE || !sourceControls.isShown()) return;
                android.graphics.Rect bounds = new android.graphics.Rect(
                        0, 0, sourceControls.getWidth(), sourceControls.getHeight());
                offsetDescendantRectToMyCoords(sourceControls, bounds);
                int y = bounds.bottom + dp(6);
                stations.layout(bounds.left, y, bounds.right, y + dp(48));
            }
        };
        int stationWidth = dp(4) * 2 + dp(91) * 2;
        content.addView(stations, new FrameLayout.LayoutParams(stationWidth, dp(48), Gravity.TOP | Gravity.END));
        addView(content, new LayoutParams(-1, 0, 1));
        select(!preview && preferences.getBoolean("music", false) ? 1 : 0);
        if (!preview && preferences.getBoolean("equalizer_expanded", false)) setEqualizerExpanded(true);
    }

    boolean isExpanded() {
        return equalizer != null;
    }

    private void toggleEqualizer() {
        setEqualizerExpanded(!isExpanded());
    }

    private void setEqualizerExpanded(boolean expanded) {
        if (expanded == isExpanded()) return;
        if (expanded) {
            EqualizerPanel panel = new EqualizerPanel(getContext(), () -> setEqualizerExpanded(false));
            equalizer = panel;
            addView(panel, new LayoutParams(-1, 0, 1));
            if (!preview) panel.post(() -> {
                if (equalizer == panel && panel.isAttachedToWindow()) panel.read();
            });
        } else {
            removeView(equalizer);
            equalizer = null;
        }
        if (!preview) preferences.edit().putBoolean("equalizer_expanded", expanded).apply();
        requestLayout();
    }

    private void select(int source) {
        RadioCard active = players[source];
        if (activePlayer == active) return;
        if (activePlayer != null) activePlayer.setSourceSelector(null, null);
        activePlayer = active;
        if (active.getParent() == null) content.addView(active, 0, new FrameLayout.LayoutParams(-1, -1));
        for (int i = 0; i < players.length; i++) {
            boolean selected = i == source;
            players[i].setVisibility(selected ? VISIBLE : GONE);
            tabs[i].setSelected(selected);
            tabs[i].setTextColor(selected ? (light ? 0xff163154 : 0xfff6f8ff) : (light ? 0xff365170 : 0xffbac9e8));
            if (selected) {
                GradientDrawable fill = new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
                        new int[] {(light ? 0xffb7d1f6 : 0xff627ea8), (light ? 0xff91b7ec : 0xff405c87)});
                fill.setCornerRadius(dp(16));
                fill.setStroke(dp(1), (light ? 0xff89a9d2 : 0x887d9bca));
                tabs[i].setBackground(fill);
            } else {
                tabs[i].setBackground(null);
            }
        }
        stations.setVisibility(source == 0 ? VISIBLE : GONE);
        active.setSourceSelector(sourceControls, source == 0 ? stations : null);
        if (!preview) preferences.edit().putBoolean("music", source == 1).apply();
    }

    private GradientDrawable surface(int color, int radius) {
        GradientDrawable shape = new GradientDrawable();
        shape.setColor(color);
        shape.setCornerRadius(dp(radius));
        return shape;
    }

    private int dp(int value) {
        return CardFrame.dp(getContext(), value);
    }
}
