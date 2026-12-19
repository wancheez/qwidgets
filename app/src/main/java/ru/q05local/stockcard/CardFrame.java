package ru.q05local.stockcard;

import android.content.Context;
import android.content.res.Configuration;
import java.util.function.Supplier;
import android.graphics.drawable.GradientDrawable;
import android.view.Gravity;
import android.view.View;
import android.widget.FrameLayout;

/** Gives wrap-content launcher slots the same footprint as the built-in small cards. */
final class CardFrame extends FrameLayout {
    private final int width;
    private final int height;
    private Supplier<View> contentFactory;
    private boolean light;

    CardFrame(View content, boolean preview) {
        super(content.getContext());
        Context context = getContext();
        width = dimension(context, "card_width", 682);
        height = dimension(context, "card_height", 330);
        int gap = preview ? 0 : dp(context, 12);
        addView(content, new LayoutParams(-1, -1, Gravity.TOP | Gravity.CENTER_HORIZONTAL));
        setPadding(0, 0, 0, gap);
    }

    CardFrame(Supplier<View> factory, boolean preview) {
        this(factory.get(), preview);
        contentFactory = factory;
    }

    void refreshTheme() {
        if (contentFactory == null) return;
        boolean newLight = WidgetTheme.isLight(getContext());
        if (light == newLight) return;
        View content = contentFactory.get();
        light = newLight;
        removeAllViews();
        addView(content, new LayoutParams(-1, -1, Gravity.TOP | Gravity.CENTER_HORIZONTAL));
    }

    @Override protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        refreshTheme();
    }

    @Override protected void onConfigurationChanged(Configuration configuration) {
        super.onConfigurationChanged(configuration);
        post(this::refreshTheme);
    }

    @Override protected void onMeasure(int widthSpec, int heightSpec) {
        int slotWidth = resolveSize(width, widthSpec);
        View card = getChildAt(0);
        boolean expanded = (card instanceof NavigatorCard && ((NavigatorCard) card).isExpanded())
                || (card instanceof MediaCard && ((MediaCard) card).isExpanded());
        int rows = expanded ? 2 : 1;
        int extra = card instanceof NativeSurfaceCard ? ((NativeSurfaceCard) card).extraHeight(Math.min(width, slotWidth)) : 0;
        int cardHeight = card instanceof MediaCard ? height - dp(getContext(), 42) : height;
        if (card instanceof ClimateCard) cardHeight = Math.round(height * 0.82f) + ((ClimateCard)card).extraHeight();
        int slotHeight = resolveSize(cardHeight * rows + extra + getPaddingBottom(), heightSpec);
        card.getLayoutParams().width = Math.min(width, slotWidth);
        super.onMeasure(MeasureSpec.makeMeasureSpec(slotWidth, MeasureSpec.EXACTLY),
                MeasureSpec.makeMeasureSpec(slotHeight, MeasureSpec.EXACTLY));
    }

    static GradientDrawable background(Context context) {
        GradientDrawable panel = new GradientDrawable();
        boolean light = WidgetTheme.isLight(context);
        panel.setColor(light ? 0xffedf4fc : 0xc9242e40);
        panel.setCornerRadius(dimension(context, "card_background_radius", 16));
        panel.setStroke(dp(context, 1), light ? 0xffaec2dc : 0x38dce5ef);
        return panel;
    }

    static int dp(Context context, int value) {
        return Math.round(context.getResources().getDisplayMetrics().density * value);
    }

    private static int dimension(Context context, String name, int fallback) {
        int id = context.getResources().getIdentifier(name, "dimen", "com.tinnove.launcher");
        return id == 0 ? dp(context, fallback) : context.getResources().getDimensionPixelSize(id);
    }
}
