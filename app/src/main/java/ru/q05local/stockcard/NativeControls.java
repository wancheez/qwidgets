package ru.q05local.stockcard;

import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.content.Context;
import android.graphics.drawable.Drawable;
import android.os.Handler;
import android.os.Looper;
import android.widget.ImageView;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import de.robv.android.xposed.XposedHelpers;
import de.robv.android.xposed.callbacks.XC_LoadPackage;
import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.List;

/** Adapters to exact B216 UI classes. No raw vehicle-property writes or copied callbacks. */
final class NativeControls implements AutoCloseable {
    static final String CLIMATE = "com.wt.airconditioner", VEHICLE = "com.wt.vehiclecenter";
    static final String CLIMATE_SHA = "03d95d885aa4c3de3090dabac6865ea81b7b16f50c73f62ec1a047cac7a6caf0";
    static final String VEHICLE_SHA = "72acfb7174627db868c0881f81a86b9ee9147e7e90a07daf93c95ae3a5d45cd8";
    final LinearLayout root;
    private final Context context;
    private final ClassLoader loader;
    private final List<Object> owners = new ArrayList<>(), skinAdded = new ArrayList<>();
    private final Handler main = new Handler(Looper.getMainLooper());
    private Object skin;
    private StockSubview primary, maintenance;
    private WiperMaintenanceController wiperMaintenance;
    private LeavingLockController leavingLock;
    private boolean closed;

    static boolean accepts(XC_LoadPackage.LoadPackageParam load) {
        if (!CLIMATE.equals(load.packageName) && !VEHICLE.equals(load.packageName)) return false;
        try {
            return load.packageName.equals(load.processName) && load.appInfo != null
                    && (CLIMATE.equals(load.packageName) ? CLIMATE_SHA : VEHICLE_SHA)
                    .equals(StockCardHook.sha256(load.appInfo.sourceDir));
        } catch (Exception failure) { NativeSurfaceHost.log("unsupported source: " + failure); return false; }
    }
    NativeControls(Context context, boolean comfort, boolean lockSlot) {
        this.context = context;
        loader = context.getClassLoader();
        root = VehicleCardViews.content(context);
        try {
            if (lockSlot) leavingLock();
            else if (comfort) comfort();
            else wipers();
        } catch (Throwable failure) {
            close(); throw new IllegalStateException("Native controls unavailable", failure);
        }
    }
    private Object binding(String name) throws Exception {
        Class<?> type = loader.loadClass(name);
        return XposedHelpers.callStaticMethod(type, "inflate", LayoutInflater.from(context));
    }
    private View fieldView(Object object, String name) { return (View) XposedHelpers.getObjectField(object, name); }
    @SuppressWarnings("unchecked") private void comfort() throws Exception {
        skin = XposedHelpers.callStaticMethod(loader.loadClass("com.openos.skin.WTSkinManager"), "g");
        List<Object> listeners = (List<Object>) XposedHelpers.getObjectField(skin, "h");
        List<Object> before;
        synchronized (listeners) { before = new ArrayList<>(listeners); }
        Object seats, air;
        try {
            seats = binding("com.wt.airconditioner.databinding.ContainerSeatVentHeatBinding");
            owners.add(XposedHelpers.callMethod(seats, "getRoot"));
            air = binding("com.wt.airconditioner.databinding.PageFrontAirBinding");
            owners.add(XposedHelpers.callMethod(air, "getRoot"));
        } finally {
            synchronized (listeners) { for (Object entry : listeners) if (!before.contains(entry)) skinAdded.add(entry); }
        }
        // Retain each control UNDER its original native owner. Recursive native enable/disable
        // and touch guards must still reach the very same buttons after rearrangement.
        LinearLayout groups = VehicleCardViews.comfortRow(root);
        FrameLayout seatsOwner = (FrameLayout) owners.get(0), airOwner = (FrameLayout) owners.get(1);
        detachOriginalLayout(seatsOwner);
        detachOriginalLayout(airOwner);
        LinearLayout seatGroups = new LinearLayout(context), airGroups = new LinearLayout(context);
        seatsOwner.addView(seatGroups, new FrameLayout.LayoutParams(-1, -1));
        airOwner.addView(airGroups, new FrameLayout.LayoutParams(-1, -1));
        groups.addView(seatsOwner, new LinearLayout.LayoutParams(0, -1, 2));
        groups.addView(airOwner, new LinearLayout.LayoutParams(0, -1, 1));
        String[][] buttons = {{"btnMainSeatHeat", "btnMainSeatVent"},
                {"btnCopilotSeatHeat", "btnCopilotSeatVent"}, {"lavRecycleMode", "lavRearDefrost"}};
        String[][] overlays = {{"animMainHeat", "animMainVent"}, {"animCopilotHeat", "animCopilotVent"}};
        String[][] descriptions = {{"Подогрев водительского сиденья", "Вентиляция водительского сиденья"},
                {"Подогрев пассажирского сиденья", "Вентиляция пассажирского сиденья"},
                {"Рециркуляция воздуха", "Обогрев заднего стекла"}};
        for (int col = 0; col < 3; col++) {
            FrameLayout[] cells = VehicleCardViews.comfortColumn(col < 2 ? seatGroups : airGroups, col);
            for (int row = 0; row < cells.length; row++) {
                View button = fieldView(col == 2 ? air : seats, buttons[col][row]);
                button.setContentDescription(descriptions[col][row]);
                if (button instanceof ImageView) ((ImageView) button).setScaleType(ImageView.ScaleType.FIT_CENTER);
                move(button, cells[row], col == 2 ? 8 : 2);
                if (col == 2 && row == 1) restoreRearDefrostAfterAnimation(airOwner, button);
                if (col < 2) move(fieldView(seats, overlays[col][row]), cells[row], 2);
            }
        }
        root.getViewTreeObserver().addOnPreDrawListener(() -> {
            clearPanelBackdrop(seatsOwner);
            clearPanelBackdrop(airOwner);
            return true;
        });
        NativeSurfaceHost.log("comfort: original six controls and presenters created");
    }
    private void detachOriginalLayout(FrameLayout owner) {
        // Binding holds the auxiliaries needed by the native presenter. Leaving them detached
        // prevents its video/animation surfaces from appearing inside the widget.
        owner.removeAllViews();
        owner.setPadding(0, 0, 0, 0);
        clearPanelBackdrop(owner);
    }

    private static void clearPanelBackdrop(FrameLayout owner) {
        if (owner.getBackground() != null) owner.setBackground(null);
        if (owner.getForeground() != null) owner.setForeground(null);
    }

    private void restoreRearDefrostAfterAnimation(View owner, View button) {
        XposedHelpers.callMethod(button, "addAnimatorListener", new AnimatorListenerAdapter() {
            @Override public void onAnimationEnd(Animator animation) {
                main.post(() -> {
                    if (closed || button.isActivated()
                            || Boolean.TRUE.equals(XposedHelpers.callMethod(button, "isAnimating"))) return;
                    XposedHelpers.callMethod(owner, "refreshRearDefrostUI");
                });
            }
        });
    }

    private void move(View view, FrameLayout cell, int inset) {
        if (view.getParent() instanceof ViewGroup) ((ViewGroup) view.getParent()).removeView(view);
        VehicleCardViews.placeComfort(view, cell, inset);
    }

    private void wipers() throws Exception {
        Object binding = binding("com.wt.vehiclecenter.vehiclesetting.databinding.ViewholderTitleContentLayoutBinding");
        Class<?> sub = loader.loadClass("com.wt.vehiclecenter.vehiclesetting.carbody.views.RainWipersSubView");
        Object subview = XposedHelpers.newInstance(sub, binding);
        Object model = loader.loadClass("com.wt.vehiclecenter.vehiclesetting.carbody.viewmodels.CarBodyElseViewModel")
                .getConstructor().newInstance();
        primary = new StockSubview(subview);
        primary.start(model, "Q05Wipers", "Q05WipersCard");
        Object control = XposedHelpers.getObjectField(subview, "autoWiperSensitivity");
        if (control == null) throw new IllegalStateException("Native sensitivity function not supported");
        ViewGroup nav = (ViewGroup) XposedHelpers.callMethod(control, "getCapsuleView");
        if (nav.getParent() instanceof ViewGroup) ((ViewGroup) nav.getParent()).removeView(nav);
        View source = (View) XposedHelpers.callMethod(binding, "getRoot");
        root.addView(source, new LinearLayout.LayoutParams(0, 0));
        FrameLayout choices = VehicleCardViews.wiperArea(root);
        nav.setAlpha(0f);
        nav.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);
        choices.addView(nav, new FrameLayout.LayoutParams(-1, -1));
        int iconId = context.getResources().getIdentifier("ic_cockpit_wiper_normal", "drawable", VEHICLE);
        Drawable stockIcon = context.getDrawable(iconId);
        if (stockIcon == null) throw new IllegalStateException("Stock windshield icon missing");
        LinearLayout dials = VehicleCardViews.dials(context, stockIcon);
        choices.addView(dials, new FrameLayout.LayoutParams(-1, -1));
        for (int i = 0; i < dials.getChildCount(); i++) {
            View dial = dials.getChildAt(i);
            dial.setContentDescription("Чувствительность дворников: " + (i + 1) + " из 5");
            dial.setOnTouchListener(new NativeTabTouch(nav, (position, hit) -> {
                for (int child = 0; child < nav.getChildCount(); child++) {
                    View item = nav.getChildAt(child);
                    if (((Number) XposedHelpers.callMethod(nav, "getChildAdapterPosition", item)).intValue() == position) {
                        item.getHitRect(hit);
                        return hit.intersect(0, 0, nav.getWidth(), nav.getHeight());
                    }
                }
                NativeSurfaceHost.log("wipers: native tab unavailable index=" + position);
                return false;
            }, i));
        }
        Runnable redraw = new Runnable() {
            private int previousSelection = Integer.MIN_VALUE;
            @Override public void run() {
                if (closed) return;
                int selected = ((Number) XposedHelpers.callMethod(control, "getSelectedItem")).intValue();
                boolean enabled = !XposedHelpers.getBooleanField(nav, "isUnable");
                VehicleCardViews.updateDials(dials, enabled, selected);
                if (selected != previousSelection) {
                    NativeSurfaceHost.log("wipers: native selected index=" + selected);
                    previousSelection = selected;
                }
                main.postDelayed(this, 200);
            }
        };
        main.post(redraw);
        wiperMaintenance();
        NativeSurfaceHost.log("wipers: native RainWipersSubView, five original tabs created");
    }
    private void wiperMaintenance() {
        WiperMaintenanceView footer = VehicleCardViews.wiperMaintenance(root);
        try {
            String security = "com.wt.vehiclecenter.vehiclesetting.security.";
            Object binding = binding("com.wt.vehiclecenter.vehiclesetting.databinding.ViewholderTitleContentLayoutBinding");
            Object view = XposedHelpers.newInstance(loader.loadClass(security + "views.SecurityOtherView"), binding);
            Object model = loader.loadClass(security + "viewmodels.SecurityViewModel").getConstructor().newInstance();
            View source = (View) XposedHelpers.callMethod(binding, "getRoot");
            footer.addStockView(source);
            maintenance = new StockSubview(view);
            maintenance.start(model, "Q05WiperMaintenance", "Q05WipersCard");
            wiperMaintenance = new WiperMaintenanceController(footer, view, model);
        } catch (Throwable failure) {
            if (maintenance != null) maintenance.close();
            maintenance = null;
            NativeSurfaceHost.log("wiper maintenance unavailable: " + failure);
        }
    }

    private void leavingLock() throws Exception {
        root.setPadding(0, 0, 0, 0);
        Object binding = binding("com.wt.vehiclecenter.common.databinding.FragmentViewholderCarmodelBinding");
        Class<?> sub = loader.loadClass("com.wt.vehiclecenter.vehiclesetting.carbody.views.DoorAndWindowLockSubView");
        Object subview = XposedHelpers.newInstance(sub, binding);
        Object model = loader.loadClass("com.wt.vehiclecenter.vehiclesetting.carbody.viewmodels.CarBodySeatAndWindowViewModel")
                .getConstructor().newInstance();
        View source = (View) XposedHelpers.callMethod(binding, "getRoot");
        LeavingLockView footer = new LeavingLockView(context);
        footer.addStockView(source);
        root.addView(footer, new LinearLayout.LayoutParams(-1, -1));
        primary = new StockSubview(subview);
        primary.start(model, "Q05LeavingLock", "Q05LeavingLockCard");
        leavingLock = new LeavingLockController(footer, subview, XposedHelpers.getObjectField(model, "model"));
    }

    private final class StockSubview implements AutoCloseable {
        private final Object subview;
        private Object lifecycle, modelStore;

        StockSubview(Object subview) { this.subview = subview; }

        void start(Object model, String key, String page) throws Exception {
            modelStore = loader.loadClass("androidx.lifecycle.ViewModelStore").getConstructor().newInstance();
            XposedHelpers.callMethod(modelStore, "put", key, model);
            Class<?> ownerType = loader.loadClass("androidx.lifecycle.LifecycleOwner");
            final Object[] registry = new Object[1];
            Object owner = Proxy.newProxyInstance(loader, new Class<?>[]{ownerType}, (p, m, a) -> {
                if (m.getName().equals("getLifecycle")) return registry[0];
                return objectMethod(p, m.getName(), a);
            });
            lifecycle = registry[0] = XposedHelpers.newInstance(loader.loadClass("androidx.lifecycle.LifecycleRegistry"), owner);
            Class<?> containerType = loader.loadClass("com.wt.vehiclecenter.common.arc.IPageViewContainer");
            Object container = Proxy.newProxyInstance(loader, new Class<?>[]{containerType}, (p, m, a) -> {
                switch (m.getName()) {
                    case "getLifecycleOwner": return owner;
                    case "getViewModelOfPage": return model;
                    case "getPageName": return page;
                    case "getContainerActivity": case "getOnCarModelChangeListener": return null;
                    default: return objectMethod(p, m.getName(), a);
                }
            });
            XposedHelpers.callMethod(subview, "init", container, null);
            // Native onCreate builds its functions, requests state and installs ACC/model observers.
            lifecycle("ON_CREATE"); lifecycle("ON_START"); lifecycle("ON_RESUME");
        }
        @SuppressWarnings({"unchecked", "rawtypes"}) private void lifecycle(String event) throws Exception {
            Class<?> type = loader.loadClass("androidx.lifecycle.Lifecycle$Event");
            XposedHelpers.callMethod(lifecycle, "handleLifecycleEvent", Enum.valueOf((Class) type, event));
        }

        @Override public void close() {
            if (lifecycle != null) try { lifecycle("ON_DESTROY"); } catch (Throwable f) { NativeSurfaceHost.log("lifecycle cleanup: " + f); }
            try { XposedHelpers.callMethod(subview, "release"); } catch (Throwable f) { NativeSurfaceHost.log("subview cleanup: " + f); }
            if (modelStore != null) try { XposedHelpers.callMethod(modelStore, "clear"); } catch (Throwable f) { NativeSurfaceHost.log("model cleanup: " + f); }
        }
    }

    private static Object objectMethod(Object p, String method, Object[] args) {
        switch (method) {
            case "toString": return "Q05CardOwner";
            case "hashCode": return System.identityHashCode(p);
            case "equals": return p == args[0];
            default: throw new UnsupportedOperationException(method);
        }
    }
    @SuppressWarnings("unchecked") @Override public void close() {
        closed = true; main.removeCallbacksAndMessages(null);
        if (leavingLock != null) leavingLock.close();
        if (wiperMaintenance != null) wiperMaintenance.close();
        if (maintenance != null) maintenance.close();
        if (primary != null) primary.close();
        for (Object owner : owners) try {
            Object presenter = XposedHelpers.getObjectField(owner, "mPresenter");
            if (presenter != null) { XposedHelpers.callMethod(presenter, "detachView"); XposedHelpers.callMethod(presenter, "onDestroy"); }
            Object config = XposedHelpers.callStaticMethod(loader.loadClass("com.wt.airconditioner.config.CarConfigUtils"), "getInstance");
            XposedHelpers.callMethod(config, "removeOnCarConfigChangedListener", owner);
        } catch (Throwable f) { NativeSurfaceHost.log("presenter cleanup: " + f); }
        if (skin != null) try {
            List<Object> entries = (List<Object>) XposedHelpers.getObjectField(skin, "h");
            synchronized (entries) { entries.removeAll(skinAdded); }
        } catch (Throwable f) { NativeSurfaceHost.log("skin cleanup: " + f); }
    }
}
