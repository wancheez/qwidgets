package ru.q05local.stockcard;

import android.content.Context;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;

/** Resource-only preview. No connection to the automotive services is made. */
final class ControlsPreview extends FrameLayout {
    ControlsPreview(Context context, boolean comfort) {
        super(context);
        LinearLayout root = VehicleCardViews.content(context);
        addView(root, new LayoutParams(-1, -1));
        try {
            Context source = context.createPackageContext(comfort ? NativeControls.CLIMATE : NativeControls.VEHICLE, 0);
            if (comfort) addComfort(root, source); else addWipers(root, source, -1);
        } catch (Exception failure) { NativeSurfaceHost.log("preview resource: " + failure); }
        setContentDescription(comfort ? "Комфорт: водитель, пассажир, салон" : "Пять уровней чувствительности автодворников");
    }

    static void addWipers(LinearLayout root, Context source, int selected) {
        FrameLayout area = VehicleCardViews.wiperArea(root);
        Drawable glyph = drawable(source, "ic_cockpit_wiper_normal");
        VehicleCardViews.wiperMaintenance(root);
        if (glyph == null) return;
        LinearLayout row = VehicleCardViews.dials(root.getContext(), glyph);
        area.addView(row, new LayoutParams(-1, -1));
        VehicleCardViews.updateDials(row, true, selected);
    }

    static void addComfort(LinearLayout root, Context source) {
        LinearLayout row = VehicleCardViews.comfortRow(root);
        String[][] names = {{"icon_seat_heat_3", "icon_seat_vent_3"},
                {"icon_seat_heat_3", "icon_seat_vent_3"},
                {"icon_in_cycle_normal", "icon_rear_defrost_normal"}};
        for (int column = 0; column < names.length; column++) {
            FrameLayout[] cells = VehicleCardViews.comfortColumn(row, column);
            for (int i = 0; i < cells.length; i++) {
                ImageView icon = new ImageView(root.getContext());
                icon.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
                Drawable glyph = drawable(source, names[column][i]);
                if (glyph == null && column < 2) glyph = drawable(source,
                        i == 0 ? "icon_seat_heat_0" : "icon_seat_vent_0");
                icon.setImageDrawable(glyph);
                boolean light = WidgetTheme.isLight(root.getContext());
                if (light) icon.setColorFilter(0xff24476e);
                icon.setScaleType(ImageView.ScaleType.FIT_CENTER);
                int padding = CardFrame.dp(root.getContext(), 19);
                icon.setPadding(padding, padding, padding, padding);
                GradientDrawable button = new GradientDrawable();
                button.setColor(light ? 0xffdce9f8 : 0x64101d2b);
                button.setCornerRadius(CardFrame.dp(root.getContext(), column < 2 ? 60 : 28));
                button.setStroke(CardFrame.dp(root.getContext(), 1), light ? 0xffa1b7d1 : 0x63c8d9e9);
                icon.setBackground(button);
                VehicleCardViews.placeComfort(icon, cells[i]);
            }
        }
    }

    private static Drawable drawable(Context source, String name) {
        int id = source.getResources().getIdentifier(name, "drawable", source.getPackageName());
        return id == 0 ? null : source.getDrawable(id).mutate();
    }
}
