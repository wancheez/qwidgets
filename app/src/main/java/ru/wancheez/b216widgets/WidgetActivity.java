package ru.wancheez.b216widgets;

import android.app.AlertDialog;
import android.content.res.Configuration;
import android.graphics.Typeface;
import android.os.Bundle;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.*;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import ru.wancheez.b216widgets.WidgetSpec.*;

public final class WidgetActivity extends QWidgetsActivity implements WidgetPreview.Actions {
    private WidgetEditor editor;
    private WidgetPreview preview;
    private ClimateTheme theme;
    private EditText name;
    private LinearLayout panel;
    private ScrollView inspector;
    private TextView undo, themeButton, viewButton;
    private int selected = -1;
    private Block moving;
    private boolean replacing, viewing;
    private Category category;
    private int width;

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        theme = (getResources().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK)
                == Configuration.UI_MODE_NIGHT_YES ? ClimateTheme.NIGHT : ClimateTheme.DAY;
        width = Math.min(1640, getResources().getConfiguration().screenWidthDp - 48);
        if (state != null && state.getString("draft") != null) {
            try {
                WidgetSpec draft = WidgetSpec.parse(state.getString("draft")).values().iterator().next();
                theme = state.getBoolean("night") ? ClimateTheme.NIGHT : ClimateTheme.DAY;
                edit(draft);
                name.setText(state.getString("name", draft.name));
                return;
            } catch (Exception invalid) { message("Не удалось восстановить черновик"); }
        }
        list();
    }

    @Override protected void onSaveInstanceState(Bundle state) {
        if (editor != null) {
            try {
                state.putString("draft", WidgetSpec.encode(List.of(editor.card())));
                state.putString("name", name.getText().toString());
                state.putBoolean("night", theme == ClimateTheme.NIGHT);
            } catch (org.json.JSONException invalid) { message("Ошибка сохранения черновика"); }
        }
        super.onSaveInstanceState(state);
    }

    private void message(String text) { Toast.makeText(this, text, Toast.LENGTH_SHORT).show(); }

    private LinearLayout page() {
        LinearLayout root = column();
        root.setBackgroundColor(bg);
        int gutter = dp(Math.max(24, (getResources().getConfiguration().screenWidthDp - width) / 2));
        root.setPadding(gutter, dp(18), gutter, dp(18));
        setContentView(root);
        return root;
    }

    private LinearLayout row(LinearLayout parent) {
        LinearLayout row = new LinearLayout(this);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setBaselineAligned(false);
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(-1, -2);
        params.topMargin = dp(8);
        parent.addView(row, params);
        return row;
    }

    private void share(LinearLayout row, View view) {
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(0, -2, 1);
        params.setMargins(dp(4), 0, dp(4), 0);
        row.addView(view, params);
    }

    private TextView button(String title, boolean active, Runnable click) {
        TextView view = WidgetCell.text(this, title, 21);
        // wrap_content otherwise measures the smallest autosize preset.
        view.setMinWidth(dp(Math.min(210, 42 + title.length() * 12)));
        if (active) view.setTypeface(Typeface.DEFAULT_BOLD);
        view.setTextColor(active ? accent : ink);
        view.setPadding(dp(12), dp(8), dp(12), dp(8));
        view.setMinHeight(dp(64));
        view.setFocusable(true);
        view.setGravity(Gravity.CENTER);
        view.setSelected(active);
        style(view, active);
        view.setOnClickListener(v -> click.run());
        return view;
    }

    private EditText field(String value) {
        EditText input = new EditText(this);
        input.setSingleLine();
        input.setText(value);
        input.setTextColor(ink);
        input.setHintTextColor(muted);
        input.setTextSize(23);
        input.setPadding(dp(20), dp(12), dp(20), dp(12));
        input.setMinHeight(dp(64));
        style(input, false);
        return input;
    }

    private void list() {
        editor = null;
        preview = null;
        panel = null;
        name = null;
        undo = themeButton = viewButton = null;
        inspector = null;
        final Map<String, WidgetSpec> cards;
        try { cards = WidgetSpec.parse(MusicProvider.widgets(this)); }
        catch (Exception e) { message("Ошибка чтения виджетов"); finish(); return; }
        LinearLayout root = page();
        LinearLayout top = row(root);
        share(top, button("‹ Настройки", false, this::finish));
        share(top, button("＋ Создать виджет", true, () -> edit(new WidgetSpec())));
        ScrollView scroll = new ScrollView(this);
        root.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1));
        LinearLayout gallery = column();
        scroll.addView(gallery);
        line(gallery, "Мои виджеты", 32, ink, true);
        if (!cards.isEmpty()) gallery(gallery, new ArrayList<>(cards.values()), false);
        line(gallery, "Шаблоны", 27, ink, true);
        line(gallery, "Все шаблоны доступны в лаунчере как готовые виджеты. Здесь можно создать свою копию. Данные для примера.", 19, muted, false);
        gallery(gallery, WidgetEditor.templates(), true);
    }

    private void gallery(LinearLayout gallery, List<WidgetSpec> cards, boolean templates) {
        int count = Math.max(1, Math.min(3, width / 470));
        for (int i = 0; i < cards.size(); i += count) {
            LinearLayout strip = row(gallery);
            for (int j = 0; j < count; j++) {
                if (i+j >= cards.size()) { share(strip, new Space(this)); continue; }
                WidgetSpec card = cards.get(i+j);
                LinearLayout item = column();
                item.setPadding(dp(8), dp(10), dp(8), dp(14));
                share(strip, item);
                WidgetPreview picture = new WidgetPreview(this);
                picture.show(card, theme, -1, null, null);
                picture.setContentDescription(card.name);
                Runnable open = () -> edit(templates ? card.copy(true) : card);
                picture.setOnClickListener(v -> open.run());
                item.addView(picture, new LinearLayout.LayoutParams(-1, -2));
                LinearLayout actions = row(item);
                share(actions, button((templates ? "＋ " : "") + card.name, true, open));
                if (!templates) {
                    actions.addView(button("Дублировать", false, () -> {
                        WidgetSpec copy = card.copy(true);
                        copy.name += " · копия";
                        edit(copy);
                    }));
                    actions.addView(button("Удалить", false, () -> new AlertDialog.Builder(this)
                            .setTitle("Удалить «" + card.name + "»?")
                            .setNegativeButton("Отмена", null)
                            .setPositiveButton("Удалить", (d, which) -> save(card, true)).show()));
                }
            }
        }
    }

    private void save(WidgetSpec card, boolean delete) {
        try {
            Map<String, WidgetSpec> cards = WidgetSpec.parse(MusicProvider.widgets(this));
            if (delete) cards.remove(card.id);
            else {
                String title = name.getText().toString().trim();
                if (title.isEmpty() || card.blocks.isEmpty()) {
                    message("Задайте название и добавьте элемент");
                    return;
                }
                card.name = title;
                cards.put(card.id, card);
            }
            MusicProvider.saveWidgets(this, WidgetSpec.encode(cards.values()));
            message("Изменения сохранены");
            list();
        } catch (Exception e) { message("Ошибка сохранения"); }
    }

    private void edit(WidgetSpec card) {
        editor = new WidgetEditor(card);
        viewing = false;
        LinearLayout root = page();
        LinearLayout top = row(root);
        name = field(card.name);
        top.addView(button("‹ Назад", false, this::list));
        if (width >= 700) share(top, name);
        else root.addView(name);
        name.setHint("Название виджета");
        name.setContentDescription("Название виджета");
        undo = button("Отменить шаг", false, () -> {
            editor.undo();
            Block restored = editor.card().at(selected);
            focus(restored == null ? selected : restored.pos);
        });
        TextView save = button("Сохранить", true, () -> save(editor.card(), false));
        if (width >= 700) {
            top.addView(undo);
            top.addView(save);
        } else {
            share(top, undo);
            share(top, save);
        }
        boolean wide = width >= 1050;
        LinearLayout body = wide ? new LinearLayout(this) : column();
        body.setPadding(0, dp(16), 0, 0);
        root.addView(body, new LinearLayout.LayoutParams(-1, 0, 1));
        LinearLayout left = column();
        int height = getResources().getConfiguration().screenHeightDp;
        int pane = wide ? Math.min(710, width / 2) : Math.min(width, Math.max(260, (height - 420)*2));
        body.addView(left, new LinearLayout.LayoutParams(dp(pane), -2));
        preview = new WidgetPreview(this);
        LinearLayout.LayoutParams size = new LinearLayout.LayoutParams(dp(Math.min(682, pane)), -2);
        size.gravity = Gravity.CENTER_HORIZONTAL;
        left.addView(preview, size);
        LinearLayout modes = row(left);
        themeButton = button("", false, () -> {
            theme = theme == ClimateTheme.DAY ? ClimateTheme.NIGHT : ClimateTheme.DAY;
            draw();
        });
        viewButton = button("", false, () -> {
            viewing = !viewing;
            moving = null;
            draw();
        });
        share(modes, themeButton);
        share(modes, viewButton);
        if (wide) line(left, "Данные для примера. Удерживайте блок, чтобы перетащить его. Блоки одного размера можно менять местами.", 18, muted, false);

        inspector = new ScrollView(this);
        LinearLayout.LayoutParams params = wide ? new LinearLayout.LayoutParams(0, -1, 1)
                : new LinearLayout.LayoutParams(-1, 0, 1);
        params.leftMargin = wide ? dp(28) : 0;
        body.addView(inspector, params);
        panel = column();
        panel.setPadding(0, 0, 0, dp(20));
        inspector.addView(panel);
        focus(card.blocks.isEmpty() ? 0 : card.blocks.get(0).pos);
    }

    private void focus(int pos) {
        selected = pos;
        moving = null;
        category = null;
        replacing = false;
        draw();
    }

    @Override public void select(int pos) {
        if (moving != null) move(moving, pos);
        else focus(pos);
    }

    @Override public boolean canMove(Block from, int pos) {
        return editor != null && editor.canMove(from, pos);
    }

    @Override public int dropPosition(Block from, int touched) {
        return editor == null ? -1 : editor.dropPosition(from, touched);
    }

    @Override public void move(Block from, int pos) {
        if (editor == null || viewing || !editor.card().blocks.contains(from)) return;
        if (pos == from.pos) focus(pos);
        else if (editor.move(from, pos)) focus(from.pos);
        else message("Выберите свободное место или блок того же размера");
    }

    private void draw() {
        undo.setEnabled(editor.canUndo());
        undo.setAlpha(undo.isEnabled() ? 1f : .45f);
        themeButton.setText(theme == ClimateTheme.DAY ? "Включить ночь" : "Включить день");
        viewButton.setText(viewing ? "В редактор" : "Предпросмотр");
        preview.show(editor.card(), theme, viewing ? -1 : selected, moving, viewing ? null : this);
        panel.removeAllViews();
        inspector.scrollTo(0, 0);
        Block b = selected < 0 ? null : editor.card().at(selected);
        if (viewing) {
            line(panel, "Предпросмотр", 28, ink, true);
            line(panel, "Данные демонстрационные. Кнопки автомобиля и приложений отключены.", 20, muted, false);
        } else if (moving != null) {
            line(panel, "Переместить блок", 28, ink, true);
            line(panel, "Выберите левую верхнюю ячейку или блок такого же размера для обмена.", 20, muted, false);
            action(panel, "Отмена", true, v -> focus(moving.pos));
        } else if (selected < 0) line(panel, "Выберите ячейку на карточке", 23, muted, false);
        else if (b == null || replacing) catalog(b);
        else options(b);
    }

    private void catalog(Block old) {
        LinearLayout title = row(panel);
        if (old != null) title.addView(button("‹ Назад", false, () -> focus(old.pos)));
        line(title, old == null ? "Добавить блок" : "Заменить " + size(old), 26, ink, true);
        List<Category> categories = new ArrayList<>();
        List<Block> candidates = new ArrayList<>();
        for (Kind k : Kind.values()) {
            if (old != null && old.kind == k) continue;
            Block next = editor.candidate(selected, k);
            if (next == null) continue;
            if (!categories.contains(k.category)) categories.add(k.category);
            candidates.add(next);
        }
        if (category == null || !categories.contains(category))
            category = categories.contains(Category.ELECTRIC) ? Category.ELECTRIC : categories.get(0);
        int cols = width < 600 ? 2 : 3;
        for (int i = 0; i < categories.size(); i += cols) {
            LinearLayout choices = row(panel);
            for (int j = 0; j < cols && i+j < categories.size(); j++) {
                Category c = categories.get(i+j);
                share(choices, button(c.title, category == c, () -> { category = c; draw(); }));
            }
        }
        if (category == Category.SYSTEM)
            line(panel, "Данные головного устройства. Если прошивка закрывает доступ к датчику, появится «—».", 18, muted, false);
        for (Block next : candidates) {
            if (next.kind.category != category) continue;
            TextView item = action(panel, next.kind.title + "    " + size(next), false, v -> {
                if (next.kind == Kind.shortcut) pickApp(next);
                else put(next);
            });
            WidgetIcon icon = new WidgetIcon(next.kind, accent);
            icon.setBounds(0, 0, dp(36), dp(36));
            item.setCompoundDrawables(icon, null, null, null);
            item.setCompoundDrawablePadding(dp(16));
        }
    }

    private static String size(Block b) { return b.width + "×" + b.height; }

    private void put(Block b) {
        if (editor.put(b)) focus(b.pos);
        else message("Недостаточно места");
    }

    private void options(Block block) {
        line(panel, block.kind.title, 28, ink, true);
        LinearLayout tools = row(panel);
        share(tools, button("Заменить", true, () -> { replacing = true; draw(); }));
        share(tools, button("Переместить", false, () -> { moving = block; draw(); }));
        share(tools, button("Удалить", false, () -> { editor.remove(block); focus(block.pos); }));
        if (block.kind == Kind.shortcut)
            action(panel, "Выбрать приложение", false, v -> pickApp(new Block(block)));

        line(panel, "Размер", 20, muted, false);
        LinearLayout sizes = null;
        int i = 0;
        for (Block option : editor.sizes(block)) {
            if (i++ % 4 == 0) sizes = row(panel);
            boolean active = block.width == option.width && block.height == option.height;
            share(sizes, button(size(option), active, () -> { if (!active) put(option); }));
        }
        line(panel, "Подпись", 20, muted, false);
        LinearLayout captions = row(panel);
        for (Caption c : Caption.values()) {
            if (c == Caption.ICON && !block.battery() && !block.nativeIcon()) continue;
            if (c == Caption.HIDDEN && block.nativeIcon()) continue;
            String title = c == Caption.ICON ? "Значок" : c == Caption.TEXT ? "Показать" : "Скрыть";
            share(captions, button(title, block.caption == c, () -> {
                if (block.caption == c) return;
                Block next = new Block(block);
                next.caption = c;
                put(next);
            }));
        }
        action(panel, "Изменить подпись   ·   " + block.label, false, v -> {
            EditText input = field(block.label);
            new AlertDialog.Builder(this).setTitle("Подпись").setView(input)
                    .setNegativeButton("Отмена", null).setPositiveButton("Готово", (d, which) -> {
                        Block next = new Block(block);
                        String text = input.getText().toString().trim();
                        next.caption = text.isEmpty() ? next.withoutText() : Caption.TEXT;
                        if (!text.isEmpty()) next.label = text;
                        put(next);
                    }).show();
        });
    }

    private void pickApp(Block block) {
        AlertDialog loading = new AlertDialog.Builder(this).setMessage("Загрузка приложений…").show();
        AppShortcuts.loader.execute(() -> {
            try {
                List<AppShortcuts> apps = AppShortcuts.installed(getApplicationContext());
                runOnUiThread(() -> {
                    if (isFinishing() || isDestroyed() || !loading.isShowing()) return;
                    loading.dismiss();
                    if (apps.isEmpty()) { message("Нет доступных приложений"); return; }
                    BaseAdapter adapter = new BaseAdapter() {
                        @Override public int getCount() { return apps.size(); }
                        @Override public AppShortcuts getItem(int position) { return apps.get(position); }
                        @Override public long getItemId(int position) { return position; }
                        @Override public View getView(int position, View recycled, ViewGroup parent) {
                            TextView row = recycled == null ? button("", false, () -> {}) : (TextView)recycled;
                            row.setClickable(false);
                            row.setFocusable(false);
                            row.setText(getItem(position).label);
                            row.setCompoundDrawablePadding(dp(18));
                            getItem(position).bindIcon(row);
                            return row;
                        }
                    };
                    new AlertDialog.Builder(this).setTitle("Ярлыки приложений")
                            .setNegativeButton("Отмена", null).setAdapter(adapter, (d, i) -> {
                                AppShortcuts app = apps.get(i);
                                block.component = app.component.flattenToString();
                                block.label = app.label;
                                put(block);
                            }).show();
                });
            } catch (RuntimeException unavailable) {
                runOnUiThread(() -> {
                    if (isFinishing() || isDestroyed() || !loading.isShowing()) return;
                    loading.dismiss();
                    message("Не удалось получить список приложений");
                });
            }
        });
    }

    @Override public void onBackPressed() {
        if (editor == null) finish();
        else if (viewing) { viewing = false; draw(); }
        else if (moving != null || replacing) focus(selected);
        else list();
    }
}
