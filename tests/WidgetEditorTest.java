package ru.wancheez.b216widgets;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.json.JSONArray;
import org.json.JSONObject;
import ru.wancheez.b216widgets.WidgetSpec.*;

public final class WidgetEditorTest {
    public static void main(String[] args) throws Exception {
        legacy();
        edits();
        templates();
        systemBlocks();
        System.out.println("Widget editor, legacy cards, templates and rollback representation passed");
    }

    private static void legacy() throws Exception {
        String id = WidgetSpec.PREFIX + "2292ff6c-b85b-4016-a434-94246d100001";
        String json = "[{\"id\":\"" + id + "\",\"name\":\"Старая\",\"items\":["
                + "{\"type\":\"batteryBar\",\"label\":\"\",\"hiddenLabel\":\"Мой заряд\",\"batteryIcon\":true,\"pos\":0,\"w\":2,\"h\":1},"
                + "{\"type\":\"shortcut\",\"label\":\"Карты\",\"component\":\"maps/maps.Main\",\"pos\":2,\"w\":1,\"h\":2},"
                + "{\"type\":\"defrost\",\"label\":\"\",\"pos\":3,\"w\":1,\"h\":1},"
                + "{\"type\":\"service\",\"label\":\"Дворники\",\"pos\":4,\"w\":2,\"h\":1},"
                + "{\"type\":\"range\",\"label\":\"\",\"pos\":7,\"w\":1,\"h\":1}]}]";
        WidgetSpec original = WidgetSpec.parse(json).get(id);
        assert original.at(1).caption == Caption.ICON && original.at(1).label.equals("Мой заряд");
        assert original.at(6).pos == 2 && original.at(6).component.equals("maps/maps.Main");
        assert original.at(3).caption == Caption.ICON && original.at(7).caption == Caption.HIDDEN;
        assert original.at(4).width == 2 && original.at(5).label.equals("Дворники");
        WidgetEditor editor = new WidgetEditor(original);
        assert editor.move(editor.card().at(4), 1);
        assert editor.card().at(0).kind == Kind.service && original.at(0).kind == Kind.batteryBar;
        editor.undo();
        assert editor.card().sameLayout(original) && editor.card().id.equals(id);
        WidgetSpec copy = editor.card().copy(true);
        assert !copy.id.equals(id) && copy.sameLayout(original);
        copy.at(2).label = "Другая подпись";
        assert !copy.sameLayout(original);
        Map<String,WidgetSpec> saved = WidgetSpec.parse(WidgetSpec.encode(List.of(editor.card(), copy)));
        assert saved.size() == 2 && saved.get(id).sameLayout(original);
        assert saved.get(id).at(2).label.equals("Карты");
        for (int i=0; i<6; i++) assert WidgetSpec.controlIndex(Kind.values()[i].name()) == i;
        assert WidgetSpec.controlIndex("recycle") == 4 && WidgetSpec.controlIndex("defrost") == 5;
    }

    private static void edits() {
        WidgetEditor editor = new WidgetEditor(new WidgetSpec());
        assert editor.candidate(3, Kind.chargeRange) == null;
        assert editor.candidate(1, Kind.forecast) == null;
        assert editor.candidate(7, Kind.cabin) != null;
        assert editor.put(editor.candidate(0, Kind.tripSummary));
        assert editor.put(editor.candidate(3, Kind.range));
        assert editor.candidate(2, Kind.temperatures) == null;
        Block trip = editor.card().at(0);
        assert editor.dropPosition(trip, 7) == 6;
        assert editor.dropPosition(trip, 3) == -1;
        assert editor.dropPosition(trip, 2) == 1;
        assert editor.sizes(trip).size() == 4;
        assert !editor.move(trip, 2) && !editor.move(trip, 3) && !editor.move(trip, -1);
        assert editor.move(trip, 1); // Partial overlap with the old position.
        assert editor.card().at(0) == null && editor.card().at(2) == trip;
        Block replacement = editor.candidate(2, Kind.battery);
        assert replacement.pos == 1 && replacement.width == 2;
        assert editor.put(replacement) && editor.card().at(1).kind == Kind.battery;
        Block invalid = new Block(replacement);
        invalid.width = 3;
        assert !editor.put(invalid);
        editor.remove(replacement);
        assert editor.card().at(1) == null;
        editor.undo();
        assert editor.card().at(1).kind == Kind.battery;
        editor.undo();
        assert editor.card().at(1).kind == Kind.tripSummary;
        editor.undo();
        assert editor.card().at(0).kind == Kind.tripSummary;
        editor.undo();
        editor.undo();
        assert !editor.canUndo() && editor.card().blocks.isEmpty();
        Block strip = editor.candidate(0, Kind.hourly);
        assert editor.put(strip);
        for (int p=4; p<8; p++) assert editor.dropPosition(strip, p) == 4;
        assert editor.move(strip, 4);
        assert editor.card().at(7) == strip;
    }

    private static void templates() throws Exception {
        List<WidgetSpec> cards = WidgetEditor.templates();
        assert cards.size() == CardLayout.GRIDS.size();
        assert new HashSet<>(CardLayout.GRIDS.values()).equals(
                Set.of("Поездка", "Комфорт", "Утро", "Музыка", "Энергия", "Дворники", "Система"));
        assert WidgetSpec.builtIn(CardLayout.MUSIC) == null && WidgetSpec.builtIn(CardLayout.COMFORT) == null;
        int index = 0;
        for (String key : CardLayout.GRIDS.keySet()) {
            WidgetSpec fixed = WidgetSpec.builtIn(key);
            WidgetSpec template = cards.get(index++);
            assert fixed.name.equals(template.name) && fixed.sameLayout(template);
            assert WidgetSpec.builtIn(template.id) == null;
            fixed.at(0).label = "Изменено";
            assert WidgetSpec.builtIn(key).sameLayout(template);
        }
        Set<String> ids = new HashSet<>();
        Set<Kind> combined = new HashSet<>();
        for (WidgetSpec card : cards) {
            assert card.id.startsWith(WidgetSpec.PREFIX) && ids.add(card.id);
            for (int i=0; i<8; i++) assert card.at(i) != null;
            WidgetEditor editor = new WidgetEditor(card);
            for (Block block : card.blocks) {
                assert card.fits(block);
                if (block.kind.fallback != null) combined.add(block.kind);
                for (Kind kind : Kind.values()) {
                    Block option = editor.candidate(block.pos, kind);
                    assert (option != null) == (kind.min <= block.width);
                    if (option != null) assert option.width == block.width && option.height == block.height;
                }
            }
        }
        assert combined.equals(Set.of(Kind.chargeRange, Kind.tripSummary, Kind.temperatures, Kind.compactForecast));
        String json = WidgetSpec.encode(cards);
        Map<String,WidgetSpec> saved = WidgetSpec.parse(json);
        for (WidgetSpec card : cards) assert card.sameLayout(saved.get(card.id));
        JSONArray legacy = new JSONArray(json);
        for (int i=0; i<legacy.length(); i++) {
            JSONArray items = legacy.getJSONObject(i).getJSONArray("items");
            for (int j=0; j<items.length(); j++) {
                JSONObject item = items.getJSONObject(j);
                Kind type = Kind.valueOf(item.getString("type"));
                assert type.fallback == null && item.getInt("w") >= type.min;
                item.remove("combined");
            }
        }
        Map<String,WidgetSpec> older = WidgetSpec.parse(legacy.toString());
        assert older.keySet().equals(ids);
        for (WidgetSpec card : cards)
            for (Block block : card.blocks) {
                Block old = older.get(card.id).at(block.pos);
                assert old.kind == (block.kind.fallback == null ? block.kind : block.kind.fallback);
                assert old.width == block.width && old.height == block.height;
            }
        List<String> placements = new ArrayList<>(ids);
        placements.add("stock");
        JSONArray deck = new JSONArray();
        for (String id : placements) deck.put(new JSONObject().put("className", id));
        CardLayout.Saved placement = CardLayout.save(deck.toString());
        assert !placement.nativeCards.contains(WidgetSpec.PREFIX);
        ids.add("stock");
        assert CardLayout.restore(placement.state, List.of("stock"), ids).equals(placements);
    }

    private static void systemBlocks() throws Exception {
        WidgetSpec ready = WidgetSpec.builtIn(CardLayout.SYSTEM);
        assert ready.blocks.size() == 8;
        for (Kind k : Kind.values()) {
            if (k.category != Category.SYSTEM) continue;
            assert k.system != null && !k.button() && k.signal == null;
            assert ready.blocks.stream().anyMatch(b -> b.kind == k);
        }
        WidgetSpec mixed = new WidgetSpec();
        mixed.add(Kind.memoryUsed, 4, 1, "Память");
        mixed.add(Kind.chargeRange, 0, 2, "Заряд");
        mixed.add(Kind.cpuLoad, 2, 2, "Процессор");
        mixed.at(2).caption = Caption.HIDDEN;
        mixed.add(Kind.tripTime, 6, 1, "В пути");
        String encoded = WidgetSpec.encode(List.of(mixed));
        assert mixed.sameLayout(WidgetSpec.parse(encoded).get(mixed.id));
        JSONArray json = new JSONArray(encoded);
        // A launcher still running the previous module sees the same id and the original vehicle data.
        json.getJSONObject(0).remove("systemItems");
        WidgetSpec older = WidgetSpec.parse(json.toString()).get(mixed.id);
        assert older.blocks.size() == 2 && older.at(0).kind == Kind.chargeRange && older.at(6).kind == Kind.tripTime;
        assert older.at(4) == null && older.at(2) == null;
    }
}
