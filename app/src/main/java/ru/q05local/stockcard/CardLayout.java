package ru.q05local.stockcard;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import org.json.JSONArray;
import org.json.JSONObject;

/** Independent placements; stock preferences never contain module class names. */
final class CardLayout {
    static final String NAVIGATOR = "ru.q05local.stockcard.NavigatorCard";
    static final String MUSIC = "ru.q05local.stockcard.MusicCard";
    static final String FACTORY_NAV = "com.tinnove.outgoingcard.sdk.business.ServiceAreaCard.TBTCard.view.StateCardView";
    static final int NAVIGATOR_FLAG = 8;
    static final String WEATHER = "ru.q05local.stockcard.WeatherCard";
    static final int WEATHER_FLAG = 32;
    static final String CLIMATE = "ru.q05local.stockcard.ClimateCard";
    static final int CLIMATE_FLAG = 64;
    static final String ENERGY = "ru.q05local.stockcard.EnergyCard";
    static final int ENERGY_FLAG = 128;
    static final int ALL_FLAGS = 255;
    static final String[] IDS = {"ru.q05local.stockcard.TestCard",
            "ru.q05local.stockcard.WipersCard", "ru.q05local.stockcard.ComfortCard", NAVIGATOR, MUSIC, WEATHER, CLIMATE, ENERGY};
    static int combinedMediaMask(int mask) {
        return (mask & 16) == 0 ? mask : (mask & ~16) | 1;
    }

    static boolean custom(String id) { return Arrays.asList(IDS).contains(id); }
    static boolean enabled(int mask, String id) {
        int i = Arrays.asList(IDS).indexOf(id);
        return i >= 0 && (mask & (1 << i)) != 0;
    }
    static final class Saved {
        final String nativeCards, state;
        Saved(String nativeCards, String state) { this.nativeCards = nativeCards; this.state = state; }
    }
    static JSONObject state(String json) {
        try {
            JSONObject state = new JSONObject(json);
            state.getJSONObject("placements"); state.getJSONArray("sequence");
            return state;
        } catch (Exception invalid) {
            // Invalid data must not resurrect cards explicitly removed by the user.
            JSONObject empty = new JSONObject();
            try {
                JSONObject places = new JSONObject();
                if (json != null && !json.isEmpty()) for (String id : IDS) places.put(id, "");
                empty.put("placements", places).put("sequence", new JSONArray(Arrays.asList(IDS)));
            } catch (Exception impossible) { throw new IllegalStateException(impossible); }
            return empty;
        }
    }
    static String initialize(String json, int mask, List<String> nativeIds,
            boolean legacyExists, String legacy) throws Exception {
        JSONObject state = state(json), places = state.getJSONObject("placements");
        if ((json == null || json.isEmpty()) && legacyExists) places.put(IDS[0], legacy);
        if (enabled(mask, IDS[0]) && !state.optBoolean("combinedMedia")) {
            String music = places.optString(MUSIC, "");
            if (!music.isEmpty() && places.optString(IDS[0], "").isEmpty()) {
                places.put(IDS[0], music);
                JSONArray sequence = state.getJSONArray("sequence"), migrated = new JSONArray();
                for (int i = 0; i < sequence.length(); i++) {
                    String id = sequence.getString(i);
                    if (MUSIC.equals(id)) migrated.put(IDS[0]);
                    else if (!IDS[0].equals(id)) migrated.put(id);
                }
                state.put("sequence", migrated);
            }
            state.put("combinedMedia", true);
        }
        for (String id : IDS) {
            if (enabled(mask, id) && !places.has(id)) {
                int index = NAVIGATOR.equals(id) ? nativeIds.indexOf(FACTORY_NAV) : nativeIds.size();
                if (index < 0) index = 0;
                places.put(id, new JSONObject().put("index", index)
                        .put("before", index == 0 ? "" : nativeIds.get(index - 1))
                        .put("after", index == nativeIds.size() ? "" : nativeIds.get(index)).toString());
            }
        }
        JSONArray sequence = state.getJSONArray("sequence");
        List<String> existing = new ArrayList<>();
        for (int i = 0; i < sequence.length(); i++) {
            existing.add(sequence.getString(i));
        }
        for (String id : IDS) if (!existing.contains(id)) sequence.put(id);
        return state.toString();
    }

    /** Preserve the factory slot in saved stock preferences for a clean opt-out or rollback. */
    static String retainFactoryNavigation(String deck, String factoryCard, int position) throws Exception {
        if (factoryCard == null) return deck;
        JSONArray rows = new JSONArray(deck);
        for (int i = 0; i < rows.length(); i++) {
            if (FACTORY_NAV.equals(rows.getJSONObject(i).optString("className"))) return deck;
        }
        JSONArray result = new JSONArray();
        int index = Math.max(0, Math.min(position, rows.length()));
        for (int i = 0; i <= rows.length(); i++) {
            if (i == index) result.put(new JSONObject(factoryCard));
            if (i < rows.length()) result.put(rows.get(i));
        }
        return result.toString();
    }

    static Saved save(String selectedJson, String prior, int mask) throws Exception {
        JSONObject state = state(prior), places = state.getJSONObject("placements");
        JSONArray selected = new JSONArray(selectedJson), nativeCards = new JSONArray();
        List<String> all = new ArrayList<>(), stock = new ArrayList<>(), order = new ArrayList<>();
        for (int i = 0; i < selected.length(); i++) {
            JSONObject card = selected.getJSONObject(i);
            String id = card.getString("className");
            if (all.contains(id)) throw new IllegalArgumentException("Duplicate card: " + id);
            all.add(id);
            if (!custom(id)) { stock.add(id); nativeCards.put(card); }
            else order.add(id);
        }
        for (String id : IDS) if (enabled(mask, id)) {
            int index = all.indexOf(id);
            if (index < 0) { places.put(id, ""); continue; }
            String before = "", after = ""; int count = 0;
            for (int j = 0; j < all.size(); j++) if (!custom(all.get(j))) {
                if (j < index) { count++; before = all.get(j); }
                else if (after.isEmpty()) after = all.get(j);
            }
            places.put(id, new JSONObject().put("index", count).put("before", before)
                    .put("after", after).toString());
        }
        JSONArray previous = state.getJSONArray("sequence");
        for (int i = 0; i < previous.length(); i++) {
            String id = previous.getString(i);
            if (!order.contains(id) && custom(id)) order.add(Math.min(i, order.size()), id);
        }
        for (String id : IDS) if (!order.contains(id)) order.add(id);
        state.put("sequence", new JSONArray(order));
        return new Saved(nativeCards.length() == selected.length() ? selectedJson : nativeCards.toString(),
                state.toString());
    }
    static List<String> restore(String json, int mask, List<String> stock) throws Exception {
        JSONObject state = state(json), places = state.getJSONObject("placements");
        JSONArray sequence = state.getJSONArray("sequence");
        List<String> restored = new ArrayList<>();
        for (int pos = 0; pos <= stock.size(); pos++) {
            for (int i = 0; i < sequence.length(); i++) {
                String id = sequence.getString(i);
                if (enabled(mask, id) && !restored.contains(id)
                        && CardPlacement.restoreIndex(places.optString(id, ""), stock) == pos)
                    restored.add(id);
            }
            if (pos < stock.size()) {
                String id = stock.get(pos);
                if (!FACTORY_NAV.equals(id) || !enabled(mask, NAVIGATOR)) restored.add(id);
            }
        }
        return restored;
    }
}
