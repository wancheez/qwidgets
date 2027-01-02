package ru.wancheez.b216widgets;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import org.json.JSONArray;
import org.json.JSONObject;
import ru.wancheez.b216widgets.WidgetSpec.Caption;

public final class CardLayoutTest {
    private static final String CLIMATE = CardLayout.CLIMATE;
    private static final List<String> STOCK = Arrays.asList("a", Navigation.CARD, "c");
    private static int checks;

    public static void main(String[] args) throws Exception {
        String initial = CardLayout.initialize("", STOCK);
        List<String> all = new ArrayList<>(STOCK);
        all.add(CLIMATE);
        check(CardLayout.restore(initial, STOCK).equals(all), "default cards");
        permutations(new ArrayList<>(), all);
        List<String> deck = List.of(CardLayout.MUSIC, "a", CardLayout.COMFORT, CardLayout.WEATHER,
                CardLayout.GRID_MUSIC, CardLayout.TRIP, Navigation.CARD, CardLayout.ENERGY, CLIMATE,
                CardLayout.MORNING, CardLayout.WIPERS, CardLayout.GRID_COMFORT, "c", CardLayout.PRESETS, CardLayout.SYSTEM);
        for (String id : CardLayout.GRIDS.keySet()) {
            check(deck.contains(id) && CardLayout.custom(id), "registered grid " + id);
            WidgetSpec fixed = WidgetSpec.builtIn(id);
            check(fixed.id.equals(id) && !id.startsWith(WidgetSpec.PREFIX), "fixed id");
            int cells = 0;
            for (WidgetSpec.Block block : fixed.blocks) {
                check(fixed.fits(block), "fixed block fits");
                cells += block.width * block.height;
            }
            check(cells == 8, "full 4x2 card");
        }
        CardLayout.Saved combined = CardLayout.save(json(deck));
        check(new JSONArray(combined.nativeCards).similar(new JSONArray(json(STOCK))), "stock cards only");
        check(CardLayout.restore(combined.state, STOCK).equals(deck), "independent preset positions");
        check(CardLayout.initialize(initial, STOCK).equals(initial), "preserve pre-existing layout");

        CardLayout.Saved saved = CardLayout.save(json(Arrays.asList("a", CLIMATE, Navigation.CARD, "c")));
        String restarted = CardLayout.initialize(saved.state, STOCK);
        check(CardLayout.restore(restarted, STOCK).equals(Arrays.asList("a", CLIMATE, Navigation.CARD, "c")),
                "hidden climate stays hidden");
        check(CardLayout.restore(restarted, Arrays.asList("a", "c")).equals(Arrays.asList("a", CLIMATE, "c")),
                "missing right neighbour");
        check(CardLayout.restore(restarted, List.of()).equals(Arrays.asList(CLIMATE)), "no native cards");
        List<String> withoutMap = List.of(CLIMATE, "a", "c");
        CardLayout.Saved removed = CardLayout.save(json(withoutMap));
        check(!removed.nativeCards.contains(Navigation.CARD), "hide navigation");
        check(CardLayout.restore(removed.state, List.of("a", "c")).equals(withoutMap), "hidden on restart");
        List<String> readded = List.of(CLIMATE, "a", "c", Navigation.CARD);
        CardLayout.Saved end = CardLayout.save(json(readded));
        check(CardLayout.restore(end.state, List.of("a", "c", Navigation.CARD)).equals(readded),
                "restore navigation at the end");
        String hidden = CardLayout.save(json(STOCK)).state;
        check(CardLayout.restore(CardLayout.initialize(hidden, STOCK), STOCK).equals(STOCK), "hide all");
        check(CardLayout.restore("broken", STOCK).equals(STOCK), "corrupted state");
        try {
            CardLayout.save(json(Arrays.asList(CLIMATE, CLIMATE)));
            throw new AssertionError("duplicate accepted");
        } catch (IllegalArgumentException expected) {
            checks++;
        }
        WidgetSpec one = new WidgetSpec(), two = new WidgetSpec();
        WidgetSpec.Block service = new WidgetSpec.Block(WidgetSpec.Kind.service, 0);
        one.blocks.add(service);
        check(service.width == 1 && one.fits(new WidgetSpec.Block(WidgetSpec.Kind.cabin, 1)), "service 1x1");
        service.width = 2; // Existing widgets keep their saved dimensions.
        check(!one.fits(new WidgetSpec.Block(WidgetSpec.Kind.cabin, 1)), "overlap");
        check(!one.fits(new WidgetSpec.Block(WidgetSpec.Kind.rain, 3)), "overflow");
        check(one.fits(new WidgetSpec.Block(WidgetSpec.Kind.sensitivity, 4)), "second row");
        WidgetSpec.Block shortcut = new WidgetSpec.Block(WidgetSpec.Kind.shortcut, 0);
        shortcut.component = "example.app/example.app.Main";
        shortcut.label = "Карты";
        two.blocks.add(shortcut);
        two.blocks.add(new WidgetSpec.Block(WidgetSpec.Kind.tripDistance, 1));
        two.blocks.add(new WidgetSpec.Block(WidgetSpec.Kind.tripSpeed, 2));
        two.blocks.add(new WidgetSpec.Block(WidgetSpec.Kind.tripTime, 3));
        two.blocks.add(new WidgetSpec.Block(WidgetSpec.Kind.tripConsumption, 4));
        check(!two.fits(new WidgetSpec.Block(WidgetSpec.Kind.shortcut, 5)), "consumption spans two cells");
        String encoded = WidgetSpec.encode(List.of(one, two));
        check(WidgetSpec.parse(encoded).get(one.id).blocks.get(0).width == 2, "legacy service 2x1");
        check(WidgetSpec.parse(encoded).get(one.id).blocks.get(0).kind == WidgetSpec.Kind.service, "catalog");
        WidgetSpec restored = WidgetSpec.parse(encoded).get(two.id);
        check(shortcut.component.equals(restored.blocks.get(0).component), "launcher component");
        check(shortcut.label.equals(restored.blocks.get(0).label), "shortcut label");
        check(restored.blocks.get(0).caption == Caption.TEXT, "legacy visible label");
        shortcut.caption = Caption.HIDDEN;
        check(!two.sameLayout(restored), "label toggle invalidates cached grid");
        String hiddenJson = WidgetSpec.encode(List.of(two));
        WidgetSpec noCaption = WidgetSpec.parse(hiddenJson).get(two.id);
        check(noCaption.blocks.get(0).caption == Caption.HIDDEN && noCaption.blocks.get(1).caption == Caption.TEXT, "visibility per block");
        check(noCaption.sameLayout(two), "hidden caption survives reload");
        noCaption.blocks.get(0).caption = Caption.TEXT;
        check(noCaption.sameLayout(restored), "restore original caption");
        JSONArray oldCards = new JSONArray(hiddenJson);
        JSONObject oldBlock = oldCards.getJSONObject(0).getJSONArray("items").getJSONObject(0);
        check(oldBlock.getString("label").isEmpty(), "older launchers hide caption");
        oldBlock.remove("hiddenLabel");
        WidgetSpec.Block blank = WidgetSpec.parse(oldCards.toString()).get(two.id).blocks.get(0);
        check(blank.caption == Caption.HIDDEN && blank.label.equals(blank.kind.title), "legacy blank label remains hidden");
        check(restored.blocks.get(4).kind.signal == VehicleReadings.Signal.CONSUMPTION, "EV trip");
        List<WidgetSpec.Kind> icons = List.of(WidgetSpec.Kind.battery, WidgetSpec.Kind.batteryBar,
                WidgetSpec.Kind.recycle, WidgetSpec.Kind.defrost);
        for (WidgetSpec.Kind kind : WidgetSpec.Kind.values()) {
            WidgetSpec.Block block = new WidgetSpec.Block(kind, 0);
            check(block.caption == (icons.contains(kind) ? Caption.ICON : Caption.TEXT), "default caption " + kind);
        }
        for (WidgetSpec.Kind kind : icons) {
            WidgetSpec card = new WidgetSpec();
            WidgetSpec.Block block = new WidgetSpec.Block(kind, 0);
            card.blocks.add(block);
            check(WidgetSpec.parse(WidgetSpec.encode(List.of(card))).get(card.id).sameLayout(card),
                    "new icon survives first save");
            block.caption = Caption.TEXT;
            check(WidgetSpec.parse(WidgetSpec.encode(List.of(card))).get(card.id).sameLayout(card),
                    "show default label survives reload");
            block.label = "Моя подпись";
            WidgetSpec original = WidgetSpec.parse(WidgetSpec.encode(List.of(card))).get(card.id);
            check(original.sameLayout(card), "existing text preserved");
            block.caption = Caption.ICON;
            String data = WidgetSpec.encode(List.of(card));
            WidgetSpec parsed = WidgetSpec.parse(data).get(card.id);
            check(!original.sameLayout(parsed) && parsed.sameLayout(card), "icon survives catalog reload");
            check(new JSONArray(data).getJSONObject(0).getJSONArray("items").getJSONObject(0)
                    .getString("label").isEmpty(), "old launcher hides caption");
            parsed.blocks.get(0).caption = Caption.TEXT;
            check(original.sameLayout(parsed), "return to custom text");
            block.caption = block.withoutText();
            check(WidgetSpec.parse(WidgetSpec.encode(List.of(card))).get(card.id).sameLayout(card),
                    "no extra icon on a hidden battery label");
        }
        List<String> mixed = List.of(one.id, two.id, "a", CLIMATE, "c");
        CardLayout.Saved custom = CardLayout.save(json(mixed));
        check(CardLayout.restore(custom.state, List.of("a","c")).equals(mixed), "two widgets");
        List<String> nativeIds = List.of("a", "c");
        java.util.Set<String> available = new java.util.HashSet<>(List.of(one.id, two.id, CLIMATE,
                CardLayout.MUSIC, CardLayout.COMFORT, CardLayout.WEATHER));
        check(CardLayout.restore(custom.state, nativeIds, available).equals(mixed), "two saved cards after upgrade");
        available.remove(two.id);
        List<String> afterDelete = CardLayout.restore(custom.state, nativeIds, available);
        check(afterDelete.equals(List.of(one.id, "a", CLIMATE, "c")), "deleted card ignored");
        List<String> catalog = new ArrayList<>(STOCK);
        catalog.addAll(available);
        catalog.removeAll(afterDelete);
        check(catalog.size() == 4 && catalog.containsAll(List.of(Navigation.CARD, CardLayout.MUSIC,
                CardLayout.COMFORT, CardLayout.WEATHER)), "hidden OEM and presets stay selectable");
        check(!custom.nativeCards.contains(WidgetSpec.PREFIX), "native only");
        check(WiperState.canToggle(true, null, true, 100, 1500), "confirmed");
        check(!WiperState.canToggle(true, false, true, 100, 1500), "pending");
        check(!WiperState.canToggle(true, null, true, 1500, 1500), "stale");
        System.out.println("CardLayoutTest passed: " + checks + " assertions");
    }

    private static void permutations(List<String> prefix, List<String> remaining) throws Exception {
        if (remaining.isEmpty()) {
            List<String> stock = new ArrayList<>(prefix);
            stock.removeIf(CardLayout::custom);
            CardLayout.Saved saved = CardLayout.save(json(prefix));
            check(CardLayout.restore(saved.state, stock).equals(prefix), "order " + prefix);
            check(new JSONArray(saved.nativeCards).similar(new JSONArray(json(stock))), "native deck " + stock);
            return;
        }
        for (int i = 0; i < remaining.size(); i++) {
            String item = remaining.remove(i);
            prefix.add(item);
            permutations(prefix, remaining);
            prefix.remove(prefix.size() - 1);
            remaining.add(i, item);
        }
    }

    private static String json(List<String> ids) throws Exception {
        JSONArray array = new JSONArray();
        for (String id : ids) array.put(new JSONObject().put("className", id).put("priority", 17));
        return array.toString();
    }

    private static void check(boolean value, String message) {
        checks++;
        if (!value) throw new AssertionError(message);
    }
}
