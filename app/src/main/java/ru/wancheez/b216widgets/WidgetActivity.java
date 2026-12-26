package ru.wancheez.b216widgets;

import android.app.*;
import android.os.Bundle;
import android.view.*;
import android.widget.*;
import java.util.*;
import ru.wancheez.b216widgets.WidgetSpec.*;

public final class WidgetActivity extends QWidgetsActivity {
    private Map<String, WidgetSpec> cards;
    private WidgetSpec draft;
    private LinearLayout page;
    private EditText name;
    private GridLayout grid;
    private Block moving;

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        list();
    }

    private LinearLayout side;

    private void page() {
        LinearLayout root = new LinearLayout(this);
        root.setBackgroundColor(bg);
        int width = getResources().getConfiguration().screenWidthDp;
        int gutter = dp(Math.max(16, (width - 1640) / 2));
        root.setPadding(gutter, dp(22), gutter, dp(22));
        side = column();
        root.addView(side, new LinearLayout.LayoutParams(dp(Math.min(330, width / 3)), -1));
        line(side, "QWidgets", 30, ink, true);
        line(side, "Мои виджеты", 20, muted, false);
        ScrollView scroll = new ScrollView(this);
        root.addView(scroll, new LinearLayout.LayoutParams(0, -1, 1));
        page = column();
        page.setPadding(dp(24), 0, dp(8), dp(24));
        scroll.addView(page);
        setContentView(root);
    }

    private TextView button(String title, boolean selected, Runnable click) {
        TextView view = new TextView(this);
        view.setText(title);
        view.setTextSize(20);
        if (selected) view.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        view.setTextColor(selected ? accent : ink);
        view.setGravity(Gravity.CENTER);
        view.setPadding(dp(8), dp(8), dp(8), dp(8));
        view.setMinHeight(dp(68));
        view.setFocusable(true);
        style(view, selected);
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
        input.setPadding(dp(20), dp(14), dp(20), dp(14));
        input.setMinHeight(dp(68));
        style(input, false);
        return input;
    }

    private void choice(String title, String[] items, java.util.function.IntConsumer select) {
        choice(title, items, select, null, null);
    }

    private void choice(String title, String[] items, java.util.function.IntConsumer select, EditText field, List<AppShortcuts> apps) {
        Dialog dialog = new Dialog(this);
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);
        LinearLayout panel = column();
        panel.setBackgroundColor(bg);
        panel.setPadding(dp(20), dp(12), dp(20), dp(20));
        line(panel, title, 26, ink, true);
        if (field != null) panel.addView(field);
        if (apps == null) {
            for (int i = 0; i < items.length; i++) {
                int index = i;
                action(panel, items[i], false, v -> {
                    dialog.dismiss();
                    select.accept(index);
                });
            }
            action(panel, "Отмена", true, v -> dialog.dismiss());
            ScrollView scroll = new ScrollView(this);
            scroll.addView(panel);
            dialog.setContentView(scroll);
        } else {
            ListView list = new ListView(this);
            list.setAdapter(new BaseAdapter() {
                @Override public int getCount() { return apps.size(); }
                @Override public AppShortcuts getItem(int position) { return apps.get(position); }
                @Override public long getItemId(int position) { return position; }
                @Override public View getView(int position, View recycled, ViewGroup parent) {
                    TextView row = recycled == null ? button("", false, () -> {}) : (TextView) recycled;
                    row.setClickable(false);
                    row.setFocusable(false);
                    row.setText(items[position]);
                    row.setCompoundDrawablePadding(dp(18));
                    getItem(position).bindIcon(row);
                    return row;
                }
            });
            list.setOnItemClickListener((parent, view, position, id) -> {
                dialog.dismiss();
                select.accept(position);
            });
            panel.addView(list, new LinearLayout.LayoutParams(-1, dp(420)));
            action(panel, "Отмена", true, v -> dialog.dismiss());
            dialog.setContentView(panel);
        }
        dialog.show();
        dialog.getWindow().setLayout(Math.min(dp(560), getResources().getDisplayMetrics().widthPixels), -2);
    }

    private void list() {
        draft = null;
        page();
        try { cards = WidgetSpec.parse(MusicProvider.widgets(this)); }
        catch (Exception e) { message("Ошибка чтения виджетов"); finish(); return; }
        action(side, "＋ Создать виджет", true, v -> edit(new WidgetSpec()));
        action(side, "‹   Настройки", false, v -> finish());
        line(page, "Мои виджеты", 32, ink, true);
        line(page, cards.isEmpty() ? "Создайте первую карточку из элементов каталога."
                : "Нажмите на название, чтобы изменить карточку.", 20, muted, false);
        for (WidgetSpec card : cards.values()) {
            LinearLayout row = new LinearLayout(this);
            row.setBaselineAligned(false);
            LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(-1, -2);
            params.topMargin = dp(12);
            page.addView(row, params);
            row.addView(button(card.name, true, () -> edit(card)), new LinearLayout.LayoutParams(0, -2, 1));
            LinearLayout.LayoutParams copy = new LinearLayout.LayoutParams(-2, -1);
            copy.setMargins(dp(8), 0, dp(8), 0);
            row.addView(button("Дублировать", false, () -> {
                card.id = new WidgetSpec().id;
                card.name += " · копия";
                edit(card);
            }), copy);
            row.addView(button("Удалить", false, () ->
                    choice("Удалить «" + card.name + "»?", new String[]{"Удалить"}, i -> {
                        cards.remove(card.id);
                        save();
                    })));
        }
    }

    private void message(String text) { Toast.makeText(this, text, Toast.LENGTH_LONG).show(); }

    private void save() {
        try {
            MusicProvider.saveWidgets(this, WidgetSpec.encode(cards.values()));
            message("Изменения сохранены");
            list();
        } catch (Exception e) { message("Ошибка сохранения"); }
    }

    private void edit(WidgetSpec card) {
        draft = card;
        moving = null;
        page();
        line(page, "Название виджета", 26, ink, true);
        name = field(card.name);
        name.setHint("Название виджета");

        page.addView(name);
        grid = new GridLayout(this);
        grid.setBackground(CardFrame.background(this, tint, muted));
        int available = getResources().getConfiguration().screenWidthDp;
        int width = dp(Math.min(682, available - Math.min(330, available / 3) - 64));
        LinearLayout.LayoutParams size = new LinearLayout.LayoutParams(width, width*330/682);
        size.topMargin = dp(20);
        size.gravity = Gravity.CENTER_HORIZONTAL;
        page.addView(grid, size);
        draw();
        action(side, "Сохранить", true, v -> {
            card.name = name.getText().toString().trim();
            if (card.name.isEmpty() || card.blocks.isEmpty()) { message("Задайте название и добавьте элемент"); return; }
            try {
                cards = WidgetSpec.parse(MusicProvider.widgets(this));
                cards.put(card.id, card);
                save();
            } catch (Exception e) { message("Ошибка чтения виджетов"); }
        });
        action(side, "Отмена", false, v -> list());
        line(side, "Выберите свободную ячейку или нажмите на элемент для настройки.", 18, muted, false);
    }

    private void draw() {
        grid.removeAllViews();
        WidgetGrid.setup(grid);
        for (int i = 0; i < 8; i++) {
            int pos = i;
            if (draft.blocks.stream().noneMatch(b -> b != moving && b.covers(pos)))
                grid.addView(button("＋", false, () -> select(pos)), WidgetGrid.slot(i,1,1));
        }
        for (Block b : draft.blocks) if (b != moving) {
            if (b.caption == Caption.ICON) {
                ImageButton tile = new ImageButton(this);
                tile.setContentDescription(b.label);
                tile.setImageDrawable(new WidgetIcon(b.kind, accent));
                tile.setBackground(CardFrame.background(this, surface, accent));
                tile.setPadding(dp(32), dp(32), dp(32), dp(32));
                tile.setOnClickListener(v -> options(b));
                grid.addView(tile, WidgetGrid.slot(b.pos,b.width,b.height));
                continue;
            }
            String title = b.kind.title;
            if (b.caption == Caption.HIDDEN) {
                if (b.kind == Kind.shortcut) title = b.label;
                title += "\nБез подписи";
            } else if (!b.kind.title.equals(b.label)) title += "\n" + b.label;
            TextView tile = button(title, true, () -> options(b));
            tile.setBackground(CardFrame.background(this, surface, accent));
            tile.setMaxLines(3);
            tile.setAutoSizeTextTypeUniformWithConfiguration(11, 21, 1, android.util.TypedValue.COMPLEX_UNIT_SP);
            grid.addView(tile, WidgetGrid.slot(b.pos,b.width,b.height));
        }
    }

    private void select(int pos) {
        if (moving != null) {
            int previous = moving.pos;
            moving.pos = pos;
            if (!draft.fits(moving)) { moving.pos = previous; message("Недостаточно места"); return; }
            moving = null;
            draw();
            return;
        }
        Category[] categories = Category.values();
        choice("Каталог", Arrays.stream(categories).map(c -> c.title).toArray(String[]::new),
                i -> catalog(pos, categories[i]));
    }

    private void catalog(int pos, Category category) {
        if (category == Category.APPS) {
            pickApp(new Block(Kind.shortcut, pos));
            return;
        }
        List<Kind> kinds = new ArrayList<>();
        for (Kind k : Kind.values()) if (k.category == category) kinds.add(k);
        String[] items = kinds.stream().map(k -> k.title + "   " + k.min + "×1").toArray(String[]::new);
        choice(category.title, items, i -> {
            Block b = new Block(kinds.get(i), pos);
            if (!draft.fits(b)) { message("Выберите свободное место от левой границы элемента"); return; }
            draft.blocks.add(b);
            draw();
        });
    }

    private void pickApp(Block block) {
        Dialog loading = new Dialog(this);
        loading.requestWindowFeature(Window.FEATURE_NO_TITLE);
        LinearLayout panel = column();
        panel.setBackgroundColor(bg);
        line(panel, "Загрузка приложений…", 20, ink, false);
        loading.setContentView(panel);
        loading.show();
        AppShortcuts.loader.execute(() -> {
            try {
                List<AppShortcuts> apps = AppShortcuts.installed(getApplicationContext());
                runOnUiThread(() -> {
                    if (isFinishing() || isDestroyed() || !loading.isShowing()) return;
                    loading.dismiss();
                    if (apps.isEmpty()) { message("Нет доступных приложений"); return; }
                    String[] labels = apps.stream().map(a -> a.label).toArray(String[]::new);
                    choice("Ярлыки приложений", labels, index -> {
                        if (!draft.fits(block)) { message("Ячейка занята"); return; }
                        AppShortcuts app = apps.get(index);
                        block.component = app.component.flattenToString();
                        block.label = app.label;
                        if (!draft.blocks.contains(block)) draft.blocks.add(block);
                        draw();
                    }, null, apps);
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

    private void options(Block b) {
        String toggle = b.caption != Caption.TEXT ? "Показать подпись"
                : b.nativeIcon() ? "Значок вместо подписи" : "Скрыть подпись";
        List<String> actions = new ArrayList<>(List.of("Подпись", toggle, "Размер", "Переместить", "Удалить"));
        if (b.kind == Kind.shortcut) actions.add("Выбрать приложение");
        if (b.battery()) actions.add(b.caption == Caption.ICON ? "Скрыть значок" : "Значок вместо подписи");
        choice(b.kind.title, actions.toArray(new String[0]), i -> {
            if (i == 0) {
                EditText input = field(b.label);
                choice("Подпись", new String[]{b.caption == Caption.TEXT ? "Готово" : "Сохранить и показать"}, ignored -> {
                    String label = input.getText().toString().trim();
                    b.caption = label.isEmpty() ? b.withoutText() : Caption.TEXT;
                    if (!label.isEmpty()) b.label = label;
                    draw();
                }, input, null);
            } else if (i == 1) {
                b.caption = b.caption == Caption.TEXT ? b.withoutText() : Caption.TEXT;
                draw();
            } else if (i == 2) {
                resize(b);
            } else if (i == 5 && b.battery()) {
                b.caption = b.caption == Caption.ICON ? Caption.HIDDEN : Caption.ICON;
                draw();
            } else if (i == 5) {
                pickApp(b);
            } else {
                if (i == 3) {
                    moving = b;
                    message("Выберите левую верхнюю ячейку");
                } else draft.blocks.remove(b);
                draw();
            }
        });
    }

    private void resize(Block b) {
        List<String> sizes = new ArrayList<>();
        int w = b.width, h = b.height;
        for (b.width = b.kind.min; b.width <= 4; b.width++)
            for (b.height = 1; b.height <= 2; b.height++)
                if (draft.fits(b)) sizes.add(b.width + "×" + b.height);
        b.width = w;
        b.height = h;
        choice("Размер", sizes.toArray(new String[0]), i -> {
            String[] size = sizes.get(i).split("×");
            b.width = Integer.parseInt(size[0]);
            b.height = Integer.parseInt(size[1]);
            draw();
        });
    }

    @Override public void onBackPressed() {
        if (draft == null) finish();
        else if (moving != null) { moving = null; draw(); }
        else list();
    }
}
