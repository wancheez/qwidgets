package ru.wancheez.b216widgets;

import java.util.*;
import org.json.*;

final class WidgetSpec {
    static final String PREFIX = "ru.wancheez.b216widgets.Widget_";
    enum Category {
        WIPERS("Дворники"), CLIMATE("Климат"), APPS("Ярлыки приложений"), TRIP("Текущая поездка"),
        CAR("Автомобиль"), ELECTRIC("Электро"), MUSIC("Музыка"), CLOCK("Часы"), WEATHER("Погода"),
        SYSTEM("Система");
        final String title;
        Category(String title) { this.title = title; }
    }

    enum Kind {
        heatDriver("Подогрев водителя"), ventDriver("Вентиляция водителя"),
        heatPassenger("Подогрев пассажира"), ventPassenger("Вентиляция пассажира"),
        recycle("Рециркуляция"), defrost("Обогрев стекла"),
        cabin("Салон", Category.CLIMATE, VehicleReadings.Signal.CABIN),
        sensitivity("Чувствительность", Category.WIPERS, 4, null),
        service("Сервисный режим", Category.WIPERS, 1, null),
        rain("Осадки", Category.WIPERS, 2, VehicleReadings.Signal.RAIN),
        shortcut("Ярлык", Category.APPS, 1, null),
        tripDistance("Пробег", Category.TRIP, VehicleReadings.Signal.DISTANCE),
        tripTime("Время в пути", Category.TRIP, VehicleReadings.Signal.DURATION),
        tripSpeed("Средняя скорость", Category.TRIP, VehicleReadings.Signal.SPEED),
        tripConsumption("Средний расход", Category.TRIP, 2, VehicleReadings.Signal.CONSUMPTION),
        battery("Батарея", Category.ELECTRIC, VehicleReadings.Signal.SOC),
        batteryBar("Шкала батареи", Category.ELECTRIC, 2, VehicleReadings.Signal.SOC),
        range("Запас хода", Category.ELECTRIC, VehicleReadings.Signal.RANGE),
        odometer("Общий пробег", Category.ELECTRIC, VehicleReadings.Signal.ODOMETER),
        outside("На улице", Category.CLIMATE, VehicleReadings.Signal.OUTSIDE),
        setTemp("Температура водителя", Category.CLIMATE, 2, null),
        fan("Вентилятор", Category.CLIMATE, 2, null),
        ac("Кондиционер"), autoAir("Авто"), airPower("Питание климата"),
        leavingLock("Автозакрытие при уходе", Category.CAR, 1, null),
        pmInside("PM2.5 в салоне", Category.CLIMATE, VehicleReadings.Signal.PM_IN),
        pmOutside("PM2.5 на улице", Category.CLIMATE, VehicleReadings.Signal.PM_OUT),
        playPause("Пуск / пауза", Category.MUSIC, 1, null),
        nextTrack("Следующий", Category.MUSIC, 1, null),
        prevTrack("Предыдущий", Category.MUSIC, 1, null),
        cover("Обложка", Category.MUSIC, 1, null),
        track("Трек и исполнитель", Category.MUSIC, 2, null),
        source("Источник", Category.MUSIC, 1, null),
        clock("Часы", Category.CLOCK, 2, null),
        date("Дата", Category.CLOCK, 1, null),
        weekday("День недели", Category.CLOCK, 1, null),
        weather("Погода", Category.WEATHER, 1, null),
        forecast("Прогноз по дням", Category.WEATHER, 4, null),
        hourly("Прогноз по часам", Category.WEATHER, 4, null),
        chargeRange("Заряд и запас хода", batteryBar, VehicleReadings.Signal.RANGE),
        tripSummary("За поездку", tripDistance, VehicleReadings.Signal.DURATION),
        temperatures("Салон и улица", cabin, VehicleReadings.Signal.OUTSIDE),
        compactForecast("Ближайшие часы", weather, null),
        cpuLoad("Загрузка CPU", SystemMetrics.Source.CPU),
        cpuTemperature("Температура CPU", SystemMetrics.Source.TEMPERATURE),
        cpuFrequency("Частота CPU", SystemMetrics.Source.FREQUENCY),
        uptime("Время работы", SystemMetrics.Source.UPTIME),
        memoryAvailable("Доступно ОЗУ", SystemMetrics.Source.MEMORY),
        memoryUsed("Занято ОЗУ", SystemMetrics.Source.MEMORY),
        storageAvailable("Свободно на диске", SystemMetrics.Source.STORAGE),
        storageUsed("Занято на диске", SystemMetrics.Source.STORAGE);

        final String title;
        final Category category;
        final int min;
        final VehicleReadings.Signal signal;
        final VehicleReadings.Signal second;
        final SystemMetrics.Source system;
        final Kind fallback;
        Kind(String title) { this(title, Category.CLIMATE, 1, null); }
        Kind(String title, Category category, VehicleReadings.Signal signal) {
            this(title, category, 1, signal);
        }
        Kind(String title, Category category, int min, VehicleReadings.Signal signal) {
            this(title, category, min, signal, null);
        }
        Kind(String title, SystemMetrics.Source system) {
            this(title, Category.SYSTEM, 1, null, system);
        }
        Kind(String title, Category category, int min, VehicleReadings.Signal signal, SystemMetrics.Source system) {
            this.title = title;
            this.category = category;
            this.min = min;
            this.signal = signal;
            this.system = system;
            second = null;
            fallback = null;
        }
        Kind(String title, Kind fallback, VehicleReadings.Signal second) {
            this.title = title;
            this.category = fallback.category;
            this.min = 2;
            this.signal = fallback.signal;
            this.second = second;
            this.system = null;
            this.fallback = fallback;
        }

        boolean button() {
            return signal == null && system == null && category != Category.CLOCK && category != Category.WEATHER
                    && this != cover && this != track;
        }
    }

    static int controlIndex(String key) {
        int i = Kind.valueOf(key).ordinal();
        if (i >= 6) throw new IllegalArgumentException(key);
        return i;
    }

    enum Caption { TEXT, HIDDEN, ICON }

    static final class Block {
        final Kind kind;
        String label;
        Caption caption;
        String component;
        int pos, width, height;
        Block(Kind kind, int pos) {
            this.kind = kind;
            label = kind.title;
            caption = battery() || nativeIcon() ? Caption.ICON : Caption.TEXT;
            this.pos = pos;
            width = kind.min;
            height = 1;
        }
        Block(Block from) {
            this(from.kind, from.pos);
            label = from.label;
            caption = from.caption;
            component = from.component;
            width = from.width;
            height = from.height;
        }
        boolean battery() { return kind == Kind.battery || kind == Kind.batteryBar; }
        boolean nativeIcon() { return kind == Kind.recycle || kind == Kind.defrost; }
        Caption withoutText() { return nativeIcon() ? Caption.ICON : Caption.HIDDEN; }

        boolean covers(int i) {
            return i%4 >= pos%4 && i%4 < pos%4 + width && i/4 >= pos/4 && i/4 < pos/4 + height;
        }
    }

    String id, name = "Мой виджет";
    WidgetSpec() { this(PREFIX + UUID.randomUUID()); }
    private WidgetSpec(String id) { this.id = id; }
    final List<Block> blocks = new ArrayList<>();

    WidgetSpec copy(boolean duplicate) {
        WidgetSpec card = duplicate ? new WidgetSpec() : new WidgetSpec(id);
        card.name = name;
        for (Block b : blocks) card.blocks.add(new Block(b));
        return card;
    }

    Block at(int pos) {
        if (pos < 0 || pos >= 8) return null;
        for (Block b : blocks) if (b.covers(pos)) return b;
        return null;
    }

    // Built-ins share the editor's renderer, but never enter the editable catalog.
    static WidgetSpec builtIn(String id) {
        if (!CardLayout.GRIDS.containsKey(id)) return null;
        WidgetSpec card = new WidgetSpec(id);
        card.name = CardLayout.GRIDS.get(id);
        if (CardLayout.ENERGY.equals(id)) {
            card.add(Kind.batteryBar, 0, 2, "Заряд");
            card.add(Kind.range, 2, 1, "Запас хода");
            card.add(Kind.tripDistance, 3, 1, "За поездку");
            card.add(Kind.tripConsumption, 4, 2, "Средний расход");
            card.add(Kind.tripTime, 6, 1, "Время в пути");
            card.add(Kind.tripSpeed, 7, 1, "Ср. скорость");
        } else if (CardLayout.WIPERS.equals(id)) {
            card.add(Kind.sensitivity, 0, 4, "Чувствительность дворников · AUTO");
            card.add(Kind.rain, 4, 2, "Осадки");
            card.add(Kind.service, 6, 2, "Сервисный режим");
        } else if (CardLayout.TRIP.equals(id)) {
            card.add(Kind.chargeRange, 0, 2, "Заряд и запас хода");
            card.add(Kind.temperatures, 2, 2, "Салон и улица");
            card.add(Kind.tripSummary, 4, 2, "За поездку");
            card.add(Kind.tripConsumption, 6, 2, "Средний расход");
        } else if (CardLayout.GRID_COMFORT.equals(id)) {
            card.add(Kind.setTemp, 0, 2, "Температура водителя");
            card.add(Kind.temperatures, 2, 2, "Салон и улица");
            card.add(Kind.heatDriver, 4, 1, "Водитель");
            card.add(Kind.heatPassenger, 5, 1, "Пассажир");
            card.add(Kind.recycle, 6, 1, "Рециркуляция");
            card.add(Kind.defrost, 7, 1, "Обогрев стекла");
        } else if (CardLayout.MORNING.equals(id)) {
            card.add(Kind.clock, 0, 2, "Время");
            card.add(Kind.compactForecast, 2, 2, "Ближайшие часы");
            card.add(Kind.chargeRange, 4, 2, "Заряд и запас хода");
            card.add(Kind.cabin, 6, 1, "В салоне");
            card.add(Kind.outside, 7, 1, "На улице");
        } else if (CardLayout.GRID_MUSIC.equals(id)) {
            card.add(Kind.cover, 0, 1, "Обложка");
            card.add(Kind.track, 1, 3, "Сейчас играет");
            card.add(Kind.source, 4, 1, "Источник");
            card.add(Kind.prevTrack, 5, 1, "Назад");
            card.add(Kind.playPause, 6, 1, "Пуск / пауза");
            card.add(Kind.nextTrack, 7, 1, "Вперёд");
        } else if (CardLayout.SYSTEM.equals(id)) {
            card.add(Kind.cpuLoad, 0, 1, "Загрузка CPU");
            card.add(Kind.cpuTemperature, 1, 1, "Темп. CPU");
            card.add(Kind.cpuFrequency, 2, 1, "Частота CPU");
            card.add(Kind.uptime, 3, 1, "Время работы");
            card.add(Kind.memoryAvailable, 4, 1, "ОЗУ · доступно");
            card.add(Kind.memoryUsed, 5, 1, "ОЗУ · занято");
            card.add(Kind.storageAvailable, 6, 1, "Диск · свободно");
            card.add(Kind.storageUsed, 7, 1, "Диск · занято");
        }
        return card;
    }

    void add(Kind kind, int pos, int width, String label) {
        Block block = new Block(kind, pos);
        block.width = width;
        block.label = label;
        blocks.add(block);
    }

    boolean sameLayout(WidgetSpec other) {
        if (other == null || blocks.size() != other.blocks.size()) return false;
        for (int i = 0; i < blocks.size(); i++) {
            Block a = blocks.get(i), b = other.blocks.get(i);
            if (a.kind != b.kind || a.pos != b.pos || a.width != b.width || a.height != b.height
                    || a.caption != b.caption || !a.label.equals(b.label)
                    || !Objects.equals(a.component, b.component)) return false;
        }
        return true;
    }

    boolean fits(Block b) {
        return fits(b, b);
    }

    boolean fits(Block b, Block replaced) {
        if (b.pos < 0 || b.pos >= 8 || b.width < b.kind.min || b.width > 4 - b.pos%4
                || b.height < 1 || b.height > 2 - b.pos/4) return false;
        for (Block other : blocks) if (replaced != other)
            for (int i = 0; i < 8; i++) if (other.covers(i) && b.covers(i)) return false;
        return true;
    }

    static String encode(Collection<WidgetSpec> cards) throws JSONException {
        JSONArray array = new JSONArray();
        for (WidgetSpec card : cards) {
            JSONArray items = new JSONArray(), system = new JSONArray();
            for (int i = 0; i < card.blocks.size(); i++) {
                Block b = card.blocks.get(i);
                // A launcher still running the previous module must be able to read the entire catalog.
                Kind legacy = b.kind.fallback != null ? b.kind.fallback : b.kind;
                JSONObject item = new JSONObject().put("type", legacy.name()).put("component", b.component)
                        .put("label", b.caption == Caption.TEXT ? b.label : "").put("pos", b.pos).put("w", b.width).put("h", b.height);
                if (legacy != b.kind) item.put("combined", b.kind.name());
                if (b.caption != Caption.TEXT) item.put("hiddenLabel", b.label);
                if (b.caption == Caption.ICON && b.battery()) item.put("batteryIcon", true);
                // Older launchers reject the entire catalog on an unknown type. They can
                // leave these cells empty while continuing to show all familiar blocks.
                if (b.kind.category == Category.SYSTEM) system.put(item.put("index", i));
                else items.put(item);
            }
            JSONObject obj = new JSONObject().put("id", card.id).put("name", card.name).put("items", items);
            if (system.length() > 0) obj.put("systemItems", system);
            array.put(obj);
        }
        return array.toString();
    }

    static Map<String, WidgetSpec> parse(String json) throws JSONException {
        Map<String, WidgetSpec> result = new LinkedHashMap<>();
        JSONArray cards = new JSONArray(json);
        for (int i = 0; i < cards.length(); i++) {
            JSONObject obj = cards.getJSONObject(i);
            WidgetSpec card = new WidgetSpec(obj.getString("id"));
            card.name = obj.getString("name");
            if (!card.id.startsWith(PREFIX) || card.name.trim().isEmpty() || result.put(card.id, card) != null)
                throw new JSONException("Invalid widget");
            UUID.fromString(card.id.substring(PREFIX.length()));
            JSONArray items = obj.getJSONArray("items");
            JSONArray system = obj.optJSONArray("systemItems");
            int count = items.length() + (system == null ? 0 : system.length());
            for (int j = 0; j < count; j++) {
                boolean extra = j >= items.length();
                JSONObject item = extra ? system.getJSONObject(j - items.length()) : items.getJSONObject(j);
                String type = item.getString("type");
                if ("wheelHeat".equals(type)) continue; // Removed block in early drafts.
                Kind kind = Kind.valueOf(type);
                String combined = item.optString("combined");
                if (!combined.isEmpty()) {
                    for (Kind k : Kind.values())
                        if (k.fallback == kind && k.name().equals(combined)) { kind = k; break; }
                }
                Block b = new Block(kind, item.getInt("pos"));
                b.label = item.getString("label");
                // Saved captions take precedence over the defaults for new blocks.
                if (!b.label.isEmpty()) {
                    b.caption = Caption.TEXT;
                } else {
                    b.label = item.optString("hiddenLabel", b.kind.title);
                    b.caption = b.battery() && item.optBoolean("batteryIcon") ? Caption.ICON : b.withoutText();
                }
                if (b.kind == Kind.shortcut) b.component = item.optString("component", "");
                b.width = item.getInt("w");
                b.height = item.getInt("h");
                if (!card.fits(b)) throw new JSONException("Invalid grid");
                int index = extra ? item.getInt("index") : card.blocks.size();
                if (index < 0 || index > card.blocks.size() || (extra && kind.category != Category.SYSTEM))
                    throw new JSONException("Invalid system block");
                card.blocks.add(index, b);
            }
        }
        return result;
    }
}
