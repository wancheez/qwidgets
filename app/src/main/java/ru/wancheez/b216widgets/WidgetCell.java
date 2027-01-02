package ru.wancheez.b216widgets;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.drawable.Drawable;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextClock;
import android.widget.TextView;
import ru.wancheez.b216widgets.WidgetSpec.*;

/** Shared by the launcher, its read-only picker and the editor's sample grid. */
final class WidgetCell extends LinearLayout {
    private final Block block;
    private final View content;
    private final TextView caption;
    private boolean divider;
    private int dividerColor;
    private final boolean preview;

    WidgetCell(Context context, Block b, boolean preview) {
        super(context);
        this.block = b;
        this.preview = preview;
        setOrientation(VERTICAL);
        setGravity(Gravity.CENTER);
        Kind k = b.kind;
        boolean music = k.category == Category.MUSIC;
        if (k.signal != null || k.system != null) content = new WidgetReading(context, b, preview);
        else if (k == Kind.shortcut) content = AppShortcuts.bind(this, b, preview);
        else if (k.category == Category.CLOCK) content = clock(context, k, preview);
        else if (k.category == Category.WEATHER) content = new WeatherLabel(context, k, preview);
        else if (preview) content = sample(context, k);
        else if (music) content = MusicBlocks.create(this, k);
        else content = new NativeSurfaceCard(context, false, k.name());

        addView(content, new LayoutParams(-1, 0, 1));
        if (b.caption == Caption.TEXT && !(content instanceof WidgetReading)) {
            caption = text(context, b.label, 20);
            int pad = CardFrame.dp(context, 6);
            caption.setPadding(pad, 0, pad, pad);
            boolean wrap = b.width == 1 && b.label.length() > 13;
            if (wrap) {
                caption.setSingleLine(false);
                caption.setMaxLines(2);
            }
            addView(caption, new LayoutParams(-1, CardFrame.dp(context, wrap ? 48 : 34)));
        } else {
            caption = null;
            if (!(content instanceof WidgetReading)) content.setContentDescription(b.label);
        }
    }

    static TextView text(Context context, String value, int max) {
        TextView t = new TextView(context);
        WidgetGrid.styleText(t, value);
        t.setHorizontallyScrolling(false);
        t.setIncludeFontPadding(false);
        t.setEllipsize(android.text.TextUtils.TruncateAt.END);
        t.setAutoSizeTextTypeUniformWithConfiguration(11, max, 1, TypedValue.COMPLEX_UNIT_SP);
        return t;
    }

    private static View clock(Context context, Kind k, boolean preview) {
        int max = k == Kind.clock ? 56 : 28;
        if (preview) return text(context, k == Kind.clock ? "08:42" : k == Kind.date ? "12.03.2027" : "пятница", max);
        TextClock t = new TextClock(context);
        WidgetGrid.styleText(t, "");
        t.setHorizontallyScrolling(false);
        String format = k == Kind.clock ? "HH:mm" : k == Kind.date ? "dd.MM.yyyy" : "EEEE";
        t.setFormat12Hour(format);
        t.setFormat24Hour(format);
        t.setAutoSizeTextTypeUniformWithConfiguration(11, max, 1, TypedValue.COMPLEX_UNIT_SP);
        return t;
    }

    private static View sample(Context context, Kind k) {
        switch (k) {
            case track:
                TextView track = text(context, "Линия света\nРассвет", 27);
                track.setSingleLine(false);
                track.setMaxLines(2);
                return track;
            case source: return text(context, "Музыка", 24);
            case setTemp: return text(context, "−    22 °C    +", 32);
            case fan: return text(context, "−    3    +", 32);
            case sensitivity: return text(context, "1       2       ●       4       5", 29);
            case ac: return text(context, "A/C", 28);
            case autoAir: return text(context, "AUTO", 28);
            default:
                ImageView view = new ImageView(context);
                view.setContentDescription(k.title);
                view.setImageDrawable(new WidgetIcon(k, 0xffffffff));
                int pad = CardFrame.dp(context, 23);
                view.setPadding(pad, pad, pad, pad);
                return view;
        }
    }

    void colors(ClimateTheme mode) {
        boolean night = mode == ClimateTheme.NIGHT;
        boolean hot = preview && block.kind == Kind.heatDriver;
        int fill = night ? 0x70496686 : 0xb5e1ecf7;
        int glyph = night ? 0xffa0d4ff : 0xff1d5999;
        if (hot) {
            fill = night ? 0xff554037 : 0xfffff0df;
            glyph = night ? 0xffffb581 : 0xffa34511;
        }
        if (block.kind.button()) setBackground(CardFrame.background(getContext(), fill, mode.border));
        dividerColor = mode.border;
        invalidate();
        if (caption != null) caption.setTextColor(hot ? glyph : mode.status);
        if (content instanceof WidgetReading) ((WidgetReading) content).colors(mode);
        else if (content instanceof WeatherLabel) ((WeatherLabel) content).colors(mode);
        else if (content instanceof TextView) ((TextView) content).setTextColor(mode.text);
        else if (content instanceof ImageView) {
            Drawable image = ((ImageView) content).getDrawable();
            if (image instanceof WidgetIcon) ((WidgetIcon) image).setColor(glyph);
        } else if (content instanceof NativeSurfaceCard) ((NativeSurfaceCard) content).applyColors(mode);
    }

    void divideFrom(WidgetSpec card) {
        if (block.pos % 4 == 0 || block.kind.button()) return;
        Block left = card.at(block.pos-1);
        divider = left != null && !left.kind.button() && left.height == block.height;
        setWillNotDraw(!divider);
    }

    @Override protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        if (!divider) return;
        int inset = CardFrame.dp(getContext(), 24);
        int save = canvas.save();
        canvas.clipRect(0, inset, CardFrame.dp(getContext(), 1), getHeight() - inset);
        canvas.drawColor(dividerColor);
        canvas.restoreToCount(save);
    }
}
