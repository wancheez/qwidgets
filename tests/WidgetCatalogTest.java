package ru.wancheez.b216widgets;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.json.JSONArray;
import org.json.JSONObject;

/** Fake B216 entities and manager, using the same reflection path as the launcher. */
public final class WidgetCatalogTest {
    public static final class Card {
        final String id, name;
        boolean visible;
        Card(String id, String name) { this.id = id; this.name = name; }
        public String getClassName() { return id; }
        public void setDisplayed(boolean value) { visible = value; }
    }

    public static final class Manager {
        public List<Card> all, displayed;
        public Map<String,Object> cache = new HashMap<>();
        private boolean isDynamicEdit;
        int redraws;
        public void updateCards() { redraws++; }
    }

    public static List<Card> parse(String json, Class<?> type) throws Exception {
        assert type == Card.class;
        List<Card> result = new ArrayList<>();
        JSONArray data = new JSONArray(json);
        for (int i = 0; i < data.length(); i++) {
            JSONObject item = data.getJSONObject(i);
            String key = item.getString("className");
            assert key.equals(item.getString("previewClassName"));
            assert !item.getBoolean("isDisplayed") && item.getInt("priority") > 0;
            result.add(new Card(key, item.getString("cardName")));
        }
        return result;
    }

    public static void main(String[] args) throws Exception {
        Manager m = new Manager();
        WidgetCatalog live = new WidgetCatalog(Manager.class, Card.class,
                WidgetCatalogTest.class.getMethod("parse", String.class, Class.class),
                Card.class.getMethod("getClassName"), Card.class.getMethod("setDisplayed", boolean.class),
                Manager.class.getField("all"), Manager.class.getField("displayed"), Manager.class.getField("cache"));
        Card music = new Card(CardLayout.MUSIC, "Music");
        Card stock = new Card("stock", "Stock");
        Card hidden = new Card("hidden", "Hidden");
        m.all = List.of(music, stock, hidden);
        m.displayed = List.of(stock, music);
        music.visible = stock.visible = true;
        live.loaded(m, Map.of());

        WidgetSpec a = new WidgetSpec(), b = new WidgetSpec();
        a.name = "Первая";
        live.queue(Map.of(a.id, a));
        assert live.flush(null, false).get(a.id) == a;
        Card first = m.all.get(1);
        assert first.id.equals(a.id) && !first.visible && m.redraws == 0;
        assert m.all.equals(List.of(music, first, stock, hidden));
        assert m.displayed.equals(List.of(stock, music));
        assert stock.visible && !hidden.visible;

        // The OEM editor moved both a stock card and a widget.
        m.displayed = List.of(music, first, stock);
        first.visible = true;
        m.cache.put(a.id, first);
        m.cache.put(stock.id, stock);
        a.name = "Поездка";
        live.queue(Map.of(a.id, a));
        live.flush(null, false);
        Card renamed = m.all.get(1);
        assert renamed.visible && renamed.name.equals(a.name);
        assert m.displayed.equals(List.of(music, renamed, stock)) && m.cache.get(a.id) == first;
        List<Card> same = m.all;
        a.blocks.add(new WidgetSpec.Block(WidgetSpec.Kind.clock, 0));
        live.queue(Map.of(a.id, a));
        assert live.flush(null, false) != null && m.all == same && m.redraws == 0;

        m.isDynamicEdit = true;
        live.queue(Map.of());
        assert live.flush(null, false) == null && m.all == same;
        live.queue(Map.of(b.id, b));
        assert live.flush(m, true) == null;
        m.isDynamicEdit = false;
        assert live.flush(new Manager(), false) == null;
        // Cancel restored the launcher's original order before the hook ran.
        m.displayed = List.of(stock, renamed, music);
        assert live.flush(m, false).get(b.id) == b;
        assert m.displayed.equals(List.of(stock, music)) && m.redraws == 1;
        assert m.cache.equals(Map.of(stock.id, stock));
        assert m.all.get(1).id.equals(b.id) && !m.all.get(1).visible;
        assert live.flush(m, true) == null;

        // Done already invokes updateCards. Do not schedule a second refresh.
        m.isDynamicEdit = true;
        live.queue(Map.of());
        m.displayed = List.of(m.all.get(1), music, stock);
        m.isDynamicEdit = false;
        assert live.flush(m, true).isEmpty();
        assert m.displayed.equals(List.of(music, stock)) && m.redraws == 1;
        assert m.all.equals(List.of(music, stock, hidden));
        // Cold start can precede the provider. Preserve only previously placed
        // IDs until a real catalog arrives, including saves made during the delay.
        String layout = new JSONArray()
                .put(new JSONObject().put("className", a.id))
                .put(new JSONObject().put("className", "stock"))
                .put(new JSONObject().put("className", CardLayout.MUSIC))
                .put(new JSONObject().put("className", b.id)).toString();
        CardLayout.Saved saved = CardLayout.save(layout);
        Map<String,String> waiting = WidgetCatalog.reserved(saved.state);
        assert waiting.keySet().equals(java.util.Set.of(a.id, b.id));
        assert WidgetCatalog.reserved("bad json").isEmpty();
        assert !saved.nativeCards.contains(WidgetSpec.PREFIX);
        Card pendingA = new Card(a.id, waiting.get(a.id));
        Card pendingB = new Card(b.id, waiting.get(b.id));
        live.loaded(m, waiting);
        m.all = List.of(music, pendingA, pendingB, stock, hidden);
        m.displayed = List.of(pendingA, stock, music, pendingB);
        m.isDynamicEdit = true;
        live.queue(Map.of(a.id, a, b.id, b));
        assert live.flush(null, false) == null;
        assert m.displayed.get(0) == pendingA;
        m.isDynamicEdit = false;
        int before = m.redraws;
        live.flush(m, false);
        assert m.redraws == before && m.displayed.get(0).name.equals(a.name);
        assert m.displayed.get(3).name.equals(b.name);
        assert m.displayed.get(1) == stock && m.displayed.get(2) == music;
        live.loaded(m, waiting);
        live.queue(Map.of(b.id, b));
        live.flush(null, false);
        assert m.redraws == before + 1 && m.displayed.size() == 3;
        assert m.displayed.get(0) == stock && m.displayed.get(2).id.equals(b.id);
        System.out.println("Live widget catalog, editor save/cancel and placement passed");
    }
}
