package ru.wancheez.b216widgets;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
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

/** Updates only user-created cards in the launcher's current lists, without reloading OEM preferences. */
final class WidgetCatalog {
    private final Field all, displayed, cache, editing;
    private final Class<?> entity;
    private final Method parse, id, setDisplayed, update;
    private Object owner;
    private Map<String, String> names;
    private Map<String, WidgetSpec> pending;

    WidgetCatalog(Class<?> manager, Class<?> entity, Method parse, Method id, Method setDisplayed,
                  Field all, Field displayed, Field cache) throws ReflectiveOperationException {
        this.entity = entity;
        this.parse = parse;
        this.id = id;
        this.setDisplayed = setDisplayed;
        this.all = all;
        this.displayed = displayed;
        this.cache = cache;
        editing = manager.getDeclaredField("isDynamicEdit");
        editing.setAccessible(true);
        update = manager.getMethod("updateCards");
    }

    boolean initialized() { return owner != null; }

    void loaded(Object owner, Map<String, String> names) {
        this.owner = owner;
        this.names = names;
        pending = null;
    }

    void queue(Map<String, WidgetSpec> widgets) {
        pending = widgets;
    }

    // The editor saves or restores its own copies of both lists. Defer changes until
    // Done (updateCards) or Cancel (cancelEdit), keeping only the latest snapshot.
    Map<String, WidgetSpec> flush(Object caller, boolean alreadyUpdating) throws Exception {
        if (pending == null || owner == null || (caller != null && caller != owner)
                || editing.getBoolean(owner)) return null;
        Map<String, WidgetSpec> next = pending;
        Map<String, String> labels = labels(next);
        pending = null; // updateCards can re-enter this hook synchronously.
        if (!labels.equals(names)) {
            replace(labels, alreadyUpdating);
            names = labels;
        }
        return next;
    }

    // Reserve only previously placed cards until we receive an authoritative
    // snapshot. An early OEM layout save must not erase a user's positions.
    static Map<String, String> reserved(String placement) {
        Map<String, String> labels = new LinkedHashMap<>();
        for (String id : CardLayout.restore(placement, Collections.emptyList())) {
            if (!isWidget(id)) continue;
            try {
                java.util.UUID.fromString(id.substring(WidgetSpec.PREFIX.length()));
                labels.put(id, "Мой виджет");
            } catch (IllegalArgumentException invalid) {
                // A stale or malformed placement is not a new card.
            }
        }
        return labels;
    }

    static Map<String, String> labels(Map<String, WidgetSpec> widgets) {
        Map<String, String> names = new LinkedHashMap<>();
        for (WidgetSpec widget : widgets.values()) names.put(widget.id, widget.name);
        return names;
    }

    static String json(Map<String, String> labels) throws JSONException {
        JSONArray result = new JSONArray();
        for (String id : labels.keySet()) {
            JSONObject card = new JSONObject();
            card.put("className", id);
            card.put("verticalClassName", id);
            card.put("previewClassName", id);
            card.put("packageName", "com.tinnove.launcher");
            card.put("isDefault", false);
            card.put("isDisplayed", false);
            card.put("priority", 1);
            card.put("cardResName", "ic_card_weather");
            card.put("verticalCardResName", "");
            card.put("cardShowType", "SDK");
            card.put("cardName", labels.get(id));
            card.put("type", "SMALL");
            result.put(card);
        }
        return result.toString();
    }

    // Work on copies. The display order may have changed since loadCardMap, including
    // positions of stock cards which the launcher changes on its own.
    private void replace(Map<String, String> names, boolean alreadyUpdating) throws Exception {
        List<?> oldAll = (List<?>) all.get(owner);
        List<?> oldDisplay = (List<?>) displayed.get(owner);
        Map<String, Object> widgets = new LinkedHashMap<>();
        List<?> entries = names.isEmpty() ? Collections.emptyList() : (List<?>) parse.invoke(null, json(names), entity);
        for (Object card : entries) {
            String key = (String) id.invoke(card);
            if (!names.containsKey(key) || widgets.put(key, card) != null)
                throw new IllegalStateException("Unexpected widget entry");
        }
        if (widgets.size() != names.size()) throw new IllegalStateException("Incomplete widget catalog");

        List<Object> nextAll = new ArrayList<>();
        int insert = 0;
        Set<String> removed = new HashSet<>();
        for (Object card : oldAll) {
            String key = (String) id.invoke(card);
            if (isWidget(key)) {
                if (!widgets.containsKey(key)) removed.add(key);
            } else {
                nextAll.add(card);
                if (CardLayout.custom(key)) insert = nextAll.size();
            }
        }
        nextAll.addAll(insert, widgets.values());
        List<Object> nextDisplay = new ArrayList<>();
        for (Object card : oldDisplay) {
            String key = (String) id.invoke(card);
            if (!isWidget(key)) {
                nextDisplay.add(card);
            } else if (widgets.containsKey(key)) {
                Object replacement = widgets.get(key);
                setDisplayed.invoke(replacement, true);
                nextDisplay.add(replacement);
            } else removed.add(key);
        }
        Map<?, ?> views = (Map<?, ?>) cache.get(owner);
        all.set(owner, nextAll);
        displayed.set(owner, nextDisplay);
        if (views != null) for (String key : removed) views.remove(key);
        // Only a removal from the visible list needs a full adapter refresh.
        if (!alreadyUpdating && nextDisplay.size() != oldDisplay.size()) update.invoke(owner);
    }

    private static boolean isWidget(String key) {
        return key != null && key.startsWith(WidgetSpec.PREFIX);
    }
}
