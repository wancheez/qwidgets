package ru.q05local.stockcard;

import java.util.List;
import org.json.JSONArray;
import org.json.JSONObject;

/** Keeps the native list valid when this module is disabled. */
final class CardPlacement {
    private static final String ID = "ru.q05local.stockcard.TestCard";

    static final class Saved {
        final String nativeCards;
        final String placement;

        Saved(String nativeCards, String placement) {
            this.nativeCards = nativeCards;
            this.placement = placement;
        }
    }

    static Saved save(String selectedJson) throws Exception {
        JSONArray selected = new JSONArray(selectedJson);
        JSONArray nativeCards = new JSONArray();
        int index = -1;
        String before = "";
        String after = "";
        String lastNative = "";
        for (int i = 0; i < selected.length(); i++) {
            JSONObject card = selected.getJSONObject(i);
            String id = card.getString("className");
            if (ID.equals(id)) {
                if (index < 0) {
                    index = nativeCards.length();
                    before = lastNative;
                }
            } else {
                if (index >= 0 && after.isEmpty()) after = id;
                nativeCards.put(card);
                lastNative = id;
            }
        }
        String placement = index < 0 ? "" : new JSONObject()
                .put("index", index).put("before", before).put("after", after).toString();
        return new Saved(index < 0 ? selectedJson : nativeCards.toString(), placement);
    }

    static int restoreIndex(String placement, List<String> nativeIds) {
        if (placement == null || placement.isEmpty()) return -1;
        try {
            JSONObject saved = new JSONObject(placement);
            int index = saved.getInt("index");
            if (index < 0) return -1;
            String before = saved.getString("before");
            String after = saved.getString("after");
            if (!after.isEmpty() && nativeIds.contains(after)) return nativeIds.indexOf(after);
            if (!before.isEmpty() && nativeIds.contains(before)) return nativeIds.indexOf(before) + 1;
            return Math.min(index, nativeIds.size());
        } catch (Exception invalid) {
            return -1;
        }
    }
}
