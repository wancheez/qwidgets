package ru.wancheez.b216widgets;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

/** The launcher stores only native cards. Our list contains visible cards in display order. */
final class CardLayout {
    static final String CLIMATE = "ru.wancheez.b216widgets.ClimateCard";
    static final String MUSIC = "ru.wancheez.b216widgets.MusicCard";
    static final String WEATHER = "ru.wancheez.b216widgets.WeatherCard";
    static final String COMFORT = "ru.wancheez.b216widgets.ComfortCard";
    static final String ENERGY = "ru.wancheez.b216widgets.EnergyCard";
    static final String WIPERS = "ru.wancheez.b216widgets.WipersCard";
    static final String PRESETS = "ru.wancheez.b216widgets.ClimatePresets";
    static final String TRIP = "ru.wancheez.b216widgets.TripCard";
    static final String GRID_COMFORT = "ru.wancheez.b216widgets.ComfortGrid";
    static final String MORNING = "ru.wancheez.b216widgets.MorningCard";
    static final String GRID_MUSIC = "ru.wancheez.b216widgets.MusicGrid";
    static final String SYSTEM = "ru.wancheez.b216widgets.SystemCard";
    private static final Set<String> IDS = Set.of(CLIMATE, MUSIC, WEATHER, COMFORT, PRESETS);
    static final Map<String, String> GRIDS;
    static {
        Map<String, String> grids = new LinkedHashMap<>();
        grids.put(TRIP, "Поездка");
        grids.put(GRID_COMFORT, "Комфорт");
        grids.put(MORNING, "Утро");
        grids.put(GRID_MUSIC, "Музыка");
        grids.put(ENERGY, "Энергия");
        grids.put(WIPERS, "Дворники");
        grids.put(SYSTEM, "Система");
        GRIDS = Collections.unmodifiableMap(grids);
    }

    static boolean custom(String id) {
        return id != null && (id.startsWith(WidgetSpec.PREFIX) || IDS.contains(id) || GRIDS.containsKey(id));
    }

    static final class Saved {
        final String nativeCards;
        final String state;

        Saved(String nativeCards, String state) {
            this.nativeCards = nativeCards;
            this.state = state;
        }
    }

    static String initialize(String state, List<String> stock) throws JSONException {
        if (!state.isEmpty()) return state;
        JSONArray defaults = new JSONArray();
        defaults.put(placement(CLIMATE, stock.size(), stock));
        return defaults.toString();
    }

    private static JSONObject placement(String id, int index, List<String> stock) throws JSONException {
        return new JSONObject().put("id", id).put("index", index)
                .put("before", index == 0 ? "" : stock.get(index - 1))
                .put("after", index == stock.size() ? "" : stock.get(index));
    }

    static Saved save(String json) throws JSONException {
        JSONArray selected = new JSONArray(json);
        JSONArray nativeCards = new JSONArray();
        List<String> stock = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        for (int i = 0; i < selected.length(); i++) {
            JSONObject card = selected.getJSONObject(i);
            String id = card.getString("className");
            if (!seen.add(id)) throw new IllegalArgumentException("Duplicate card: " + id);
            if (!custom(id)) {
                stock.add(id);
                nativeCards.put(card);
            }
        }
        JSONArray placements = new JSONArray();
        for (int i = 0; i < selected.length(); i++) {
            String id = selected.getJSONObject(i).getString("className");
            if (custom(id)) placements.put(placement(id, i - placements.length(), stock));
        }
        return new Saved(placements.length() == 0 ? json : nativeCards.toString(), placements.toString());
    }

    static List<String> restore(String state, List<String> stock, Set<String> available) {
        List<String> visible = restore(state, stock);
        // Ignore deleted widgets without rewriting placement on a transient provider failure.
        visible.removeIf(id -> custom(id) && !available.contains(id));
        return visible;
    }

    static List<String> restore(String state, List<String> stock) {
        List<String> result = new ArrayList<>();
        try {
            JSONArray placements = new JSONArray(state);
            for (int position = 0; position <= stock.size(); position++) {
                for (int i = 0; i < placements.length(); i++) {
                    JSONObject place = placements.getJSONObject(i);
                    String id = place.getString("id");
                    if (custom(id) && !result.contains(id) && restoreIndex(place, stock) == position) {
                        result.add(id);
                    }
                }
                if (position < stock.size()) result.add(stock.get(position));
            }
        } catch (JSONException invalid) {
            return new ArrayList<>(stock);
        }
        return result;
    }

    private static int restoreIndex(JSONObject place, List<String> stock) throws JSONException {
        int after = stock.indexOf(place.getString("after"));
        if (after >= 0) return after;
        int before = stock.indexOf(place.getString("before"));
        if (before >= 0) return before + 1;
        return Math.min(place.getInt("index"), stock.size());
    }
}
