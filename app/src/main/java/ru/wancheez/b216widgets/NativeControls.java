package ru.wancheez.b216widgets;

import android.graphics.drawable.Drawable;
import android.os.Handler;
import android.os.Looper;
import java.lang.reflect.Proxy;
import android.content.Context;
import android.widget.ImageView;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import de.robv.android.xposed.XposedHelpers;
import de.robv.android.xposed.callbacks.XC_LoadPackage;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Adapters to exact B216 UI classes. No raw vehicle-property writes or copied callbacks. */
final class NativeControls implements AutoCloseable {
    static final String CLIMATE = "com.wt.airconditioner", VEHICLE = "com.wt.vehiclecenter";
    // Both ends of the surface connection verify the same package-specific APKs.
    private static final Map<String, Set<String>> APK_HASHES = Map.of(
            CLIMATE, Set.of(
                    "03d95d885aa4c3de3090dabac6865ea81b7b16f50c73f62ec1a047cac7a6caf0", // 2.1.6.v
                    "4c074f980f5a49d3a7570a31626ce023a692ffba3b9f5a61f73f33329acfdb12"), // 2.1.6.aa
            VEHICLE, Set.of(
                    "72acfb7174627db868c0881f81a86b9ee9147e7e90a07daf93c95ae3a5d45cd8", // 2.2.1.278_beta
                    "a1998adf87e2907762db00928fdc9b751bdfd81b88139e9aba7d37add339d25d")); // 2.2.1.304_beta
    final LinearLayout root;
    ClimateMemoryCard memory;
    private final Context context;
    private final ClassLoader loader;
    private final List<Object> owners = new ArrayList<>(), skinAdded = new ArrayList<>();
    private Object skin;
    private final android.widget.TextView[] labels = new android.widget.TextView[3];

    void showCabin(double value) {
        if (labels[2] != null) labels[2].setText(CabinReading.label(value));
    }

    void applyTheme(boolean night) {
        int color = (night ? ClimateTheme.NIGHT : ClimateTheme.DAY).text;
        if (memory != null) memory.applyTheme(night ? ClimateTheme.NIGHT : ClimateTheme.DAY);
        if (switchView != null) switchView.applyTheme(night ? ClimateTheme.NIGHT : ClimateTheme.DAY);
        if (wiperDials != null) {
            for (int i = 0; i < wiperDials.getChildCount(); i++) {
                FrameLayout hit = (FrameLayout) wiperDials.getChildAt(i);
                ImageView icon = (ImageView) hit.getChildAt(0);
                ((WiperLevelDrawable) icon.getDrawable()).setNight(night);
            }
        }
        for (android.widget.TextView label : labels) if (label != null) label.setTextColor(color);
    }

    static boolean supported(String packageName, String hash) {
        Set<String> hashes = APK_HASHES.get(packageName);
        return hashes != null && hashes.contains(hash);
    }

    static boolean accepts(XC_LoadPackage.LoadPackageParam load) {
        if (load.packageName == null || !APK_HASHES.containsKey(load.packageName)
                || !load.packageName.equals(load.processName) || load.appInfo == null) return false;
        try {
            String hash = StockCardHook.sha256(load.appInfo.sourceDir);
            if (supported(load.packageName, hash)) return true;
            NativeSurfaceHost.log("skipped unsupported " + load.packageName + " APK SHA-256=" + hash);
            return false;
        } catch (Exception failure) { NativeSurfaceHost.log("unsupported source: " + failure); return false; }
    }
    private final Handler main = new Handler(Looper.getMainLooper());
    private StockSubview primary;
    private VehicleSwitchController switchController;
    private VehicleSwitchView switchView;
    private boolean closed, paused;
    private Runnable refreshDials;

    void setPaused(boolean paused) {
        this.paused = paused;
        root.setVisibility(paused ? View.INVISIBLE : View.VISIBLE);
        if (memory != null) {
            if (paused) memory.cancel();
            else memory.resume();
        }
        if (switchController != null) switchController.setPaused(paused);
        if (refreshDials != null) {
            main.removeCallbacks(refreshDials);
            if (!paused) main.post(refreshDials);
        }
    }
    private LinearLayout wiperDials;

    private final String block;
    NativeControls(Context context, String block) {
        this.block = block;
        this.context = context;
        loader = context.getClassLoader();
        root = VehicleCardViews.content(context);
        try {
            if (!block.isEmpty()) root.setPadding(0,0,0,0);
            if (VEHICLE.equals(context.getPackageName())) {
                if ("service".equals(block) || "leavingLock".equals(block)) vehicleSwitch();
                else if ("sensitivity".equals(block)) wipers();
                else throw new IllegalArgumentException();
            } else if ("presets".equals(block) && CLIMATE.equals(context.getPackageName())) {
                memory = new ClimateMemoryCard(context, false);
                root.addView(memory, new LinearLayout.LayoutParams(-1, -1));
            } else comfort();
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
        if (isAirBlock()) {
            groups.removeView(airOwner);
            root.removeAllViews();
            airOwner.removeAllViews();
            root.addView(airOwner, new LinearLayout.LayoutParams(-1, -1));
            airControl(air, airOwner);
        } else if (!block.isEmpty()) {
            int index = WidgetSpec.controlIndex(block);
            FrameLayout owner = index < 4 ? seatsOwner : airOwner;
            FrameLayout cell = new FrameLayout(context);
            Object source = index < 4 ? seats : air;
            View button = fieldView(source, buttons[index/2][index%2]);
            button.setContentDescription(descriptions[index/2][index%2]);
            if (button instanceof ImageView) ((ImageView) button).setScaleType(ImageView.ScaleType.FIT_CENTER);
            move(button, cell);
            if (index < 4) move(fieldView(source, overlays[index/2][index%2]), cell);
            groups.removeView(owner);
            root.removeAllViews();
            owner.removeAllViews();
            owner.addView(cell, new FrameLayout.LayoutParams(-1,-1));
            root.addView(owner, new LinearLayout.LayoutParams(-1,-1));
        } else {
            for (int col = 0; col < 3; col++) {
                FrameLayout[] cells = VehicleCardViews.comfortColumn(col < 2 ? seatGroups : airGroups, col, labels);
                for (int row = 0; row < cells.length; row++) {
                    View button = fieldView(col == 2 ? air : seats, buttons[col][row]);
                    button.setContentDescription(descriptions[col][row]);
                    if (button instanceof ImageView) ((ImageView) button).setScaleType(ImageView.ScaleType.FIT_CENTER);
                    move(button, cells[row]);
                    if (col < 2) move(fieldView(seats, overlays[col][row]), cells[row]);
                }
            }
        }
        root.getViewTreeObserver().addOnPreDrawListener(() -> {
            clearPanelBackdrop(seatsOwner);
            clearPanelBackdrop(airOwner);
            return true;
        });
        NativeSurfaceHost.log("comfort: original six controls and presenters created");
    }
    private boolean isAirBlock() {
        return block.equals("ac") || block.equals("autoAir") || block.equals("airPower")
                || block.equals("fan") || block.equals("setTemp");
    }

    private void airControl(Object air, FrameLayout owner) {
        // Keep the original presenter, enabled state and click handlers on the front-air page.
        switch (block) {
            case "fan":
                LinearLayout row = new LinearLayout(context);
                owner.addView(row, new FrameLayout.LayoutParams(-1, -1));
                for (String field : new String[]{"fivMinusFanSpeed", "ccbFanSpeedBar", "fivAddFanSpeed"}) {
                    View part = fieldView(air, field);
                    detach(part);
                    int weight = field.equals("ccbFanSpeedBar") ? 3 : 1;
                    if (part instanceof ImageView) ((ImageView)part).setScaleType(ImageView.ScaleType.FIT_CENTER);
                    row.addView(part, new LinearLayout.LayoutParams(0, -1, weight));
                }
                break;
            case "setTemp":
                View wheel = fieldView(air, "wplMainDriverTemp");
                detach(wheel);
                // The native wheel handles taps on the values above and below the selected one.
                owner.addView(wheel, new FrameLayout.LayoutParams(-1, -1));
                break;
            default:
                String field = block.equals("ac") ? "lavAc" : block.equals("autoAir") ? "lavAuto" : "lavFrontAirPower";
                View button = fieldView(air, field);
                if (button instanceof ImageView) ((ImageView)button).setScaleType(ImageView.ScaleType.FIT_CENTER);
                move(button, owner);
        }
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

    private static void detach(View view) {
        if (view.getParent() instanceof ViewGroup) ((ViewGroup) view.getParent()).removeView(view);
    }

    private void move(View view, FrameLayout cell) {
        detach(view);
        VehicleCardViews.placeComfort(view, cell);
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
        wiperDials = dials;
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
        refreshDials = new Runnable() {
            private int previousSelection = Integer.MIN_VALUE;
            @Override public void run() {
                if (closed || paused) return;
                main.removeCallbacks(this);
                int selected = ((Number) XposedHelpers.callMethod(control, "getSelectedItem")).intValue();
                boolean enabled = !XposedHelpers.getBooleanField(nav, "isUnable");
                VehicleCardViews.updateDials(dials, enabled, selected);
                if (selected != previousSelection) {
                    NativeSurfaceHost.log("wipers: native selected index=" + selected);
                    previousSelection = selected;
                }
                main.postDelayed(this, 1500);
            }
        };
        nav.getViewTreeObserver().addOnPreDrawListener(() -> {
            if (!closed && !paused) refreshDials.run();
            return true;
        });
        main.post(refreshDials);

        NativeSurfaceHost.log("wipers: native RainWipersSubView, five original tabs created");
    }

    private void vehicleSwitch() {
        boolean lock = "leavingLock".equals(block);
        switchView = new VehicleSwitchView(context, lock);
        root.addView(switchView, new LinearLayout.LayoutParams(-1, -1));
        try {
            attachSwitch(lock);
        } catch (Throwable failure) {
            if (primary != null) primary.close();
            primary = null;
            NativeSurfaceHost.log(block + " switch unavailable: " + failure);
        }
    }

    private void attachSwitch(boolean lock) throws Exception {
        String module = "com.wt.vehiclecenter.vehiclesetting." + (lock ? "carbody." : "security.");
        Object binding = binding(lock ? "com.wt.vehiclecenter.common.databinding.FragmentViewholderCarmodelBinding"
                : "com.wt.vehiclecenter.vehiclesetting.databinding.ViewholderTitleContentLayoutBinding");
        Class<?> type = loader.loadClass(module + (lock ? "views.DoorAndWindowLockSubView" : "views.SecurityOtherView"));
        Object view = XposedHelpers.newInstance(type, binding);
        Object model = loader.loadClass(module + (lock ? "viewmodels.CarBodySeatAndWindowViewModel"
                : "viewmodels.SecurityViewModel")).getConstructor().newInstance();
        switchView.addStockView((View) XposedHelpers.callMethod(binding, "getRoot"));
        primary = new StockSubview(view);
        primary.start(model, lock ? "Q05LeavingLock" : "Q05WiperMaintenance",
                lock ? "Q05LeavingLockCard" : "Q05WipersCard");
        switchController = new VehicleSwitchController(switchView, view, model, lock);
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
        if (memory != null) memory.cancel();
        if (switchController != null) switchController.close();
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
