package ru.wancheez.b216widgets;

import android.Manifest;
import android.app.AlertDialog;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.location.LocationManager;
import android.os.Bundle;
import android.os.CancellationSignal;
import android.text.InputType;
import android.view.View;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.TextView;
import android.widget.Toast;
import ru.wancheez.b216widgets.Navigation.Maps;
import ru.wancheez.b216widgets.Navigation.Point;

public final class SettingsActivity extends QWidgetsActivity {
    private SharedPreferences prefs;
    private Updates updates;
    private TextView updateMenu, updateStatus;
    private int section;
    private String version;
    private String editing;
    private EditText lat, lon;
    private CancellationSignal lookup;
    private AlertDialog editor;

    @Override protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        prefs = NavigationActivity.prefs(this);
        try {
            version = getPackageManager().getPackageInfo(getPackageName(),
                    PackageManager.PackageInfoFlags.of(0)).versionName;
        } catch (PackageManager.NameNotFoundException unavailable) {
            version = "—";
        }
        updates = new Updates(this, version);
        if (saved != null) {
            section = saved.getInt("section");
            String key = saved.getString("editing");
            if (key != null) editPoint(key, saved.getString("lat"), saved.getString("lon"));
        }
    }

    @Override protected void onResume() {
        super.onResume();
        updates.resume();
        render();
    }

    @Override protected void onSaveInstanceState(Bundle out) {
        super.onSaveInstanceState(out);
        out.putInt("section", section);
        if (editing != null) {
            out.putString("editing", editing);
            out.putString("lat", lat.getText().toString());
            out.putString("lon", lon.getText().toString());
        }
    }

    @Override protected void onPause() {
        updates.pause();
        super.onPause();
    }

    private String updateTitle() {
        return updates.release == null ? "Обновления" : "Обновления  ●";
    }

    void refreshUpdates() {
        if (section == 2) render();
        else if (updateMenu != null) updateMenu.setText(updateTitle());
    }

    void progress(String text) {
        if (section == 2) updateStatus.setText(text);
    }

    private void updatePanel(LinearLayout content) {
        line(content, "Обновления", 30, ink, true);
        line(content, "Установлена версия " + version, 21, muted, false);
        StableRelease release = updates.release;
        if (release != null) line(content, (release.prerelease ? "Предварительная версия " : "Доступна версия ") + release.version, 24, accent, true);
        updateStatus = line(content, updates.status, 21, ink, false);
        action(content, "Автопроверка раз в сутки   ·   " + (updates.automatic() ? "Вкл" : "Выкл"),
                updates.automatic(), v -> updates.toggle());
        if (!updates.downloading) {
            action(content, "Предварительные версии   ·   " + (updates.previews() ? "Вкл" : "Выкл"),
                    updates.previews(), v -> updates.togglePreviews());
            if (StableRelease.previewInstalled(version)) {
                action(content, "Вернуться к стабильной версии", false, v -> updates.rollback());
            } else if (updates.previews()) {
                line(content, "Тестовые сборки могут работать нестабильно.", 18, muted, false);
            }
        }
        if (updates.downloading) action(content, "Отменить загрузку", false, v -> updates.cancel());
        if (!updates.busy()) {
            action(content, "Проверить обновления", false, v -> updates.check(true));
            if (release != null) action(content, "Скачать и установить", true, v -> updates.download(release));
        }
        if (release != null && !release.notes.isEmpty()) {
            line(content, "Что нового", 24, ink, true);
            line(content, release.notes, 19, muted, false);
        }
    }

    void render() {
        LinearLayout root = new LinearLayout(this);
        root.setBackgroundColor(bg);
        int width = getResources().getConfiguration().screenWidthDp;
        int gutter = dp(Math.max(16, (width - 1640) / 2));
        root.setPadding(gutter, dp(22), gutter, dp(22));
        LinearLayout menu = column();
        root.addView(menu, new LinearLayout.LayoutParams(dp(Math.min(380, width / 3)), -1));
        line(menu, "QWidgets", 30, ink, true);
        line(menu, "Q05   /   " + version, 18, muted, false);
        String[] sections = {"Навигация", "Музыка", updateTitle(), "О приложении", "Мои виджеты"};
        for (int i = 0; i < sections.length; i++) {
            int index = i;
            TextView entry = action(menu, sections[i], section == i, v -> { if (index == 4) startActivity(new Intent(this, WidgetActivity.class)); else { section = index; render(); } });
            if (index == 2) updateMenu = entry;
        }
        ScrollView scroll = new ScrollView(this);
        root.addView(scroll, new LinearLayout.LayoutParams(0, -1, 1));
        LinearLayout content = column();
        content.setPadding(dp(28), 0, dp(8), dp(28));
        scroll.addView(content);
        if (section == 1) {
            music(content);
        } else if (section == 2) {
            updatePanel(content);
        } else if (section == 3) {
            line(content, "О приложении", 32, ink, true);
            line(content, "Версия " + version + "  ·  Q05 B216  ·  Android 14", 21, muted, false);
            line(content, "Модуль LSPosed расширяет штатные карточки музыки и погоды и добавляет карточку климата. "
                    + "Штатную навигацию можно перемещать и скрывать в редакторе лаунчера.", 22, ink, false);
            line(content, "Координаты хранятся на ГУ. При построении маршрута выбранное приложение "
                    + "получает координаты пункта назначения.", 20, muted, false);
        } else {
            line(content, "Приложение карт", 32, ink, true);
            line(content, "Выбор сразу применяется ко всем четырём кнопкам.", 20, muted, false);
            Maps chosen = Maps.find(prefs.getString("app", null));
            for (Maps app : Maps.values()) {
                boolean available = NavigationActivity.installed(this, app);
                boolean selected = chosen == app && available;
                String status = !available ? "    ·    Не установлено" : selected ? "    ✓" : "";
                TextView row = action(content, app.label + status, selected, v -> {
                    prefs.edit().putString("app", app.pkg).apply();
                    render();
                });
                if (!available) {
                    row.setEnabled(false);
                    row.setTextColor(muted);
                } else try {
                    android.graphics.drawable.Drawable icon = getPackageManager().getApplicationIcon(app.pkg);
                    icon.setBounds(0, 0, dp(44), dp(44));
                    row.setCompoundDrawables(icon, null, null, null);
                    row.setCompoundDrawablePadding(dp(18));
                } catch (PackageManager.NameNotFoundException ignored) { }
            }
            line(content, "Сохранённые места", 27, ink, true);
            for (String key : new String[]{Navigation.HOME, Navigation.WORK}) {
                String saved = prefs.getString(key, null);
                action(content, label(key) + "     ·     " + (saved == null ? "Настроить" : saved) + "     ›",
                        false, v -> editPoint(key, null, null));
            }
            if (NavigationActivity.installed(this, chosen)) {
                action(content, "Проверить запуск карт  ↗", true, v -> startActivity(
                        new Intent(this, NavigationActivity.class).setAction(Navigation.OPEN)));
            } else line(content, "Установите и выберите одно из приложений карт.", 20, muted, false);
        }
        setContentView(root);
    }

    private void music(LinearLayout content) {
        MusicOptions options = MusicProvider.load(this);
        String[] players = {"Последнее активное", "Spotify", "Яндекс Музыка Lite", "Яндекс Музыка", "Яндекс Радио"};
        for (int i = 1; i < players.length; i++) {
            if (getPackageManager().getLaunchIntentForPackage(MediaPackages.PLAYERS.get(i - 1)) == null)
                players[i] += " (не установлено)";
        }
        int selected = MediaPackages.PLAYERS.indexOf(options.preferred) + 1;
        line(content, "Приложение по умолчанию", 27, ink, true);
        action(content, players[selected] + "     ›", true, v -> new AlertDialog.Builder(this)
                .setTitle("Приложение по умолчанию")
                .setSingleChoiceItems(players, selected, (dialog, index) -> {
                    String pkg = index == 0 ? "" : MediaPackages.PLAYERS.get(index - 1);
                    MusicOptions current = MusicProvider.load(this);
                    MusicProvider.save(this, new MusicOptions(pkg, current.mode, current.seconds));
                    dialog.dismiss();
                    render();
                }).show());
        line(content, "«Последнее активное» запоминает выбор в штатном виджете, включая Bluetooth. Указанный плеер имеет приоритет при запуске.",
                19, muted, false);
        line(content, "Автовоспроизведение", 27, ink, true);
        String[] modes = {"Выключено", "Если музыка играла до выключения", "Всегда"};
        action(content, modes[options.mode] + "     ›", true, v -> new AlertDialog.Builder(this)
                .setTitle("Автовоспроизведение")
                .setSingleChoiceItems(modes, options.mode, (dialog, mode) -> {
                    MusicOptions current = MusicProvider.load(this);
                    MusicProvider.save(this, new MusicOptions(current.preferred, mode, current.seconds));
                    dialog.dismiss();
                    render();
                }).show());
        TextView delay = line(content, delayLabel(options.seconds), 24, ink, true);
        SeekBar slider = new SeekBar(this);
        slider.setContentDescription("Задержка автовоспроизведения");
        slider.setMax(MusicOptions.MAX_DELAY);
        slider.setProgress(options.seconds);
        slider.setKeyProgressIncrement(1);
        slider.setPadding(dp(24), 0, dp(24), 0);
        content.addView(slider, new LinearLayout.LayoutParams(-1, dp(68)));
        slider.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            private boolean dragging;
            @Override public void onProgressChanged(SeekBar bar, int seconds, boolean user) {
                delay.setText(delayLabel(seconds));
                if (user && !dragging) saveDelay(seconds);
            }
            @Override public void onStartTrackingTouch(SeekBar bar) { dragging = true; }
            @Override public void onStopTrackingTouch(SeekBar bar) {
                dragging = false;
                saveDelay(bar.getProgress());
            }
        });
        line(content, "От 0 до 3 минут после запуска лаунчера или пробуждения ГУ.", 19, muted, false);
    }

    private void saveDelay(int seconds) {
        MusicOptions current = MusicProvider.load(this);
        MusicProvider.save(this, new MusicOptions(current.preferred, current.mode, seconds));
    }

    private static String delayLabel(int seconds) {
        return "Задержка запуска     " + seconds / 60 + " мин " + seconds % 60 + " с";
    }

    private String label(String key) { return Navigation.HOME.equals(key) ? "Дом" : "Работа"; }

    private EditText coordinate(LinearLayout fields, String hint, String value) {
        EditText field = new EditText(this);
        field.setInputType(InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_FLAG_DECIMAL
                | InputType.TYPE_NUMBER_FLAG_SIGNED);
        field.setHint(hint);
        field.setText(value);
        field.setTextSize(22);
        field.setMinHeight(dp(64));
        fields.addView(field, new LinearLayout.LayoutParams(-1, -2));
        return field;
    }

    private void editPoint(String key, String latitude, String longitude) {
        editing = key;
        Point saved = Point.parse(prefs.getString(key, null));
        LinearLayout fields = column();
        fields.setPadding(dp(24), dp(12), dp(24), 0);
        lat = coordinate(fields, "Широта от −90 до 90", latitude != null || saved == null
                ? latitude : Double.toString(saved.lat));
        lon = coordinate(fields, "Долгота от −180 до 180", longitude != null || saved == null
                ? longitude : Double.toString(saved.lon));
        Button here = new Button(this);
        here.setText("Использовать текущее место");
        here.setAllCaps(false);
        here.setMinHeight(dp(64));
        here.setOnClickListener(v -> locate());
        fields.addView(here);
        AlertDialog.Builder builder = new AlertDialog.Builder(this).setTitle(label(key)).setView(fields)
                .setPositiveButton("Сохранить", null).setNegativeButton("Отмена", null);
        if (saved != null) builder.setNeutralButton("Удалить", (d, which) -> {
            prefs.edit().remove(key).apply();
            render();
        });
        editor = builder.create();
        editor.setOnDismissListener(d -> {
            cancelLookup();
            editing = null;
        });
        editor.show();
        editor.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
            Point point = Point.parse(lat.getText().toString().replace(',', '.') + ","
                    + lon.getText().toString().replace(',', '.'));
            if (point == null) { toast("Проверьте широту и долготу"); return; }
            prefs.edit().putString(key, point.coordinates()).apply();
            editor.dismiss();
            render();
        });
    }

    private void toast(String message) { Toast.makeText(this, message, Toast.LENGTH_LONG).show(); }

    private void cancelLookup() {
        if (lookup != null) lookup.cancel();
        lookup = null;
    }

    private void locate() {
        if (checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{Manifest.permission.ACCESS_FINE_LOCATION,
                    Manifest.permission.ACCESS_COARSE_LOCATION}, 1);
            return;
        }
        cancelLookup();
        LocationManager manager = getSystemService(LocationManager.class);
        try {
            if (manager == null || !manager.isProviderEnabled(LocationManager.GPS_PROVIDER)) {
                toast("GPS выключен. Введите координаты вручную");
                return;
            }
            CancellationSignal request = new CancellationSignal();
            lookup = request;
            toast("Определяем координаты по GPS…");
            manager.getCurrentLocation(LocationManager.GPS_PROVIDER, request, getMainExecutor(), point -> {
                if (lookup != request) return;
                lookup = null;
                if (point == null) { toast("Координаты недоступны"); return; }
                lat.setText(Double.toString(point.getLatitude()));
                lon.setText(Double.toString(point.getLongitude()));
            });
        } catch (RuntimeException unavailable) {
            cancelLookup();
            toast("GPS недоступен. Введите координаты вручную");
        }
    }

    @Override public void onRequestPermissionsResult(int code, String[] permissions, int[] results) {
        super.onRequestPermissionsResult(code, permissions, results);
        if (code != 1 || editing == null) return;
        if (checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED)
            locate();
        else toast("Для GPS нужна точная геолокация. Можно ввести координаты вручную");
    }

    @Override protected void onDestroy() {
        cancelLookup();
        if (editor != null) editor.dismiss();
        if (updates != null) updates.cancel();
        super.onDestroy();
    }
}
