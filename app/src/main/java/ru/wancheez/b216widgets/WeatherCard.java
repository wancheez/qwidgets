package ru.wancheez.b216widgets;

import static ru.wancheez.b216widgets.WeatherForecast.condition;
import static ru.wancheez.b216widgets.WeatherForecast.snow;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Rect;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.ViewTreeObserver;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.Locale;

final class WeatherCard extends FrameLayout implements WeatherFeed.Listener {
    private CardSkin skin;
    private final TextView outdoorLabel, cabinLabel;
    private final View separator, rule;
    private static final Locale RU = Locale.forLanguageTag("ru");
    private static final DateTimeFormatter DATE = DateTimeFormatter.ofPattern("EEE d MMM", RU);
    private final Handler main = new Handler(Looper.getMainLooper());
    private final Rect visibleRect = new Rect();
    private final boolean preview;
    private final Sky sky;
    private final LinearLayout header, toggle, inlineToggle;
    private final TextView title, temperature, cabin, icon, today, week, status, weatherCondition;
    private final LinearLayout periods;
    private final FrameLayout bottom;
    private final HorizontalScrollView strip;
    private final ViewTreeObserver.OnPreDrawListener visibility = this::beforeDraw;
    private WeatherForecast forecast;
    private boolean weekly, visible;
    private Runnable unsubscribeCabin;
    private android.graphics.Bitmap cityAtlas;
    private boolean loadingAtlas;
    private static final Object ATLAS = new Object();
    private String error;
    private long renderedHour = -1;

    WeatherCard(Context context, boolean preview) {
        super(context);
        this.preview = preview;
        WidgetCaches.install(context);
        if (!preview) setTag(WeatherCard.class);
        skin = CardSkin.read(context, null);
        sky = new Sky(context);
        addView(sky, new LayoutParams(-1, -1));

        LinearLayout panel = column();
        panel.setPadding(dp(18), dp(12), dp(18), dp(8));
        addView(panel, new LayoutParams(-1, -1));
        header = row();
        header.setGravity(Gravity.CENTER_VERTICAL);
        panel.addView(header, new LinearLayout.LayoutParams(-1, -2));
        LinearLayout heading = column();
        header.addView(heading, new LinearLayout.LayoutParams(0, -2, 1));
        title = text(28, skin.text, true);
        title.setEllipsize(TextUtils.TruncateAt.END);
        title.setSingleLine(true);
        heading.addView(title);
        toggle = row();
        toggle.setPadding(dp(4), dp(4), dp(4), dp(4));
        header.addView(toggle);
        today = tab(toggle, "Сегодня", false);
        week = tab(toggle, "Неделя", true);

        LinearLayout summary = row();
        summary.setGravity(Gravity.CENTER_VERTICAL);
        panel.addView(summary, new LinearLayout.LayoutParams(-1, 0, 1));
        icon = text(52, skin.text, false);
        icon.setGravity(Gravity.CENTER);
        icon.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
        summary.addView(icon, new LinearLayout.LayoutParams(dp(86), -1));
        LinearLayout outdoor = column();
        summary.addView(outdoor, new LinearLayout.LayoutParams(-2, -2));
        outdoorLabel = text(18, skin.mode.status, true);
        outdoorLabel.setIncludeFontPadding(false);
        outdoorLabel.setText("На улице");
        outdoor.addView(outdoorLabel);
        temperature = text(38, skin.text, true);
        temperature.setIncludeFontPadding(false);
        outdoor.addView(temperature);
        weatherCondition = text(16, skin.text, true);
        weatherCondition.setIncludeFontPadding(false);
        outdoor.addView(weatherCondition);

        LinearLayout interior = column();
        LinearLayout.LayoutParams interiorParams = new LinearLayout.LayoutParams(-2, -2);
        separator = new View(context);
        LinearLayout.LayoutParams separatorParams = new LinearLayout.LayoutParams(dp(1), dp(54));
        separatorParams.setMargins(dp(18), 0, dp(18), 0);
        summary.addView(separator, separatorParams);
        summary.addView(interior, interiorParams);
        cabinLabel = text(18, skin.mode.status, true);
        cabinLabel.setIncludeFontPadding(false);
        cabinLabel.setText("В салоне");
        interior.addView(cabinLabel);
        cabin = text(38, skin.text, true);
        cabin.setIncludeFontPadding(false);
        cabin.setText("—");
        interior.addView(cabin);
        TextView baseline = text(16, skin.text, true);
        baseline.setIncludeFontPadding(false);
        baseline.setText(" ");
        baseline.setVisibility(INVISIBLE);
        interior.addView(baseline);
        inlineToggle = row();
        inlineToggle.setGravity(Gravity.END | Gravity.CENTER_VERTICAL);
        summary.addView(inlineToggle, new LinearLayout.LayoutParams(0, -2, 1));

        rule = new View(context);
        panel.addView(rule, new LinearLayout.LayoutParams(-1, dp(1)));
        bottom = new FrameLayout(context);
        panel.addView(bottom, new LinearLayout.LayoutParams(-1, dp(115)));
        strip = new ForecastStrip(context);
        strip.setHorizontalScrollBarEnabled(false);
        strip.setHorizontalFadingEdgeEnabled(true);
        strip.setFadingEdgeLength(dp(18));
        periods = row();
        strip.addView(periods, new HorizontalScrollView.LayoutParams(-2, -1));
        bottom.addView(strip, new LayoutParams(-1, -1));
        status = text(16, skin.mode.status, false);
        status.setGravity(Gravity.CENTER_VERTICAL);
        bottom.addView(status, new LayoutParams(-1, -1));
        render(true);
    }

    void applySkin(CardSkin next) {
        boolean recolor = skin.mode != next.mode;
        skin = next;
        toggle.setBackground(CardFrame.background(getContext(), skin.mode.button, skin.outline));
        bottom.setBackground(CardFrame.background(getContext(), skin.button, skin.outline));
        separator.setBackgroundColor(skin.outline);
        rule.setBackgroundColor(skin.outline);
        if (!recolor) return;
        for (TextView label : new TextView[]{title, temperature, cabin, icon, weatherCondition})
            label.setTextColor(skin.text);
        for (TextView label : new TextView[]{status, outdoorLabel, cabinLabel})
            label.setTextColor(skin.mode.status);
        styleTab(today, !weekly);
        styleTab(week, weekly);
        // Keep the selected forecast and scroll position while the launcher swaps skins.
        for (int i = 0; i < periods.getChildCount(); i++) {
            View item = periods.getChildAt(i);
            if (item instanceof LinearLayout) {
                LinearLayout cell = (LinearLayout) item;
                for (int j = 0; j < cell.getChildCount(); j++)
                    ((TextView) cell.getChildAt(j)).setTextColor(skin.text);
            } else item.setBackgroundColor(skin.outline);
        }
        sky.invalidate();
    }

    @Override protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        if (!preview) getViewTreeObserver().addOnPreDrawListener(visibility);
    }

    @Override protected void onDetachedFromWindow() {
        getViewTreeObserver().removeOnPreDrawListener(visibility);
        stop();
        super.onDetachedFromWindow();
    }

    private boolean beforeDraw() {
        boolean shown = isShown() && getWindowVisibility() == VISIBLE && getGlobalVisibleRect(visibleRect);
        if (shown != visible) {
            if (shown) {
                visible = true;
                loadAtlas();
                WeatherFeed.subscribe(getContext(), this);
                unsubscribeCabin = VehicleFeed.subscribe(getContext(), VehicleReadings.Signal.CABIN,
                        value -> cabin.setText(Double.isFinite(value) ? degrees(value) : "—"));
                sky.invalidate();
            } else stop();
        }
        return true;
    }

    @Override public void onVisibilityAggregated(boolean shown) {
        super.onVisibilityAggregated(shown);
        if (!shown) stop();
    }

    private void stop() {
        if (!visible) return;
        visible = false;
        WeatherFeed.unsubscribe(this);
        if (unsubscribeCabin != null) unsubscribeCabin.run();
        unsubscribeCabin = null;
        cityAtlas = null;
        sky.pause();
    }

    private void loadAtlas() {
        cityAtlas = WidgetCaches.images.get(ATLAS);
        if (cityAtlas != null || loadingAtlas) return;
        loadingAtlas = true;
        Context app = getContext().getApplicationContext();
        WidgetCaches.local.execute(() -> {
            android.graphics.Bitmap image = readAtlas(app);
            main.post(() -> {
                loadingAtlas = false;
                if (visible && image != null) {
                    cityAtlas = image;
                    WidgetCaches.images.put(ATLAS, image);
                    sky.invalidate();
                }
            });
        });
    }

    private static android.graphics.Bitmap readAtlas(Context app) {
        try (java.io.InputStream stream = WeatherForecast.assets(app).open("weather-city.webp")) {
            return android.graphics.BitmapFactory.decodeStream(stream);
        } catch (android.content.pm.PackageManager.NameNotFoundException | java.io.IOException unavailable) {
            return null;
        }
    }

    @Override public void display(WeatherForecast current, boolean missingLocation) {
        long now = System.currentTimeMillis();
        if (current != null && !current.usable(now, 120)) current = null;
        String message = missingLocation ? "Местоположение недоступно" : "Прогноз недоступен";
        long hour = current == null ? -1 : now / 3_600_000L;
        if (forecast == current && renderedHour == hour && message.equals(error)) return;
        renderedHour = hour;
        forecast = current;
        error = message;
        render(false);
    }

    private void render(boolean resetScroll) {
        styleTab(today, !weekly);
        styleTab(week, weekly);
        int scroll = resetScroll ? 0 : strip.getScrollX();
        periods.removeAllViews();
        String place = forecast == null || "Погода".equals(forecast.place) ? "" : forecast.place;
        title.setText(place);
        LinearLayout toggleHost = place.isEmpty() ? inlineToggle : header;
        if (toggle.getParent() != toggleHost) {
            ((LinearLayout) toggle.getParent()).removeView(toggle);
            toggleHost.addView(toggle, new LinearLayout.LayoutParams(-2, -2));
        }
        header.setVisibility(place.isEmpty() ? GONE : VISIBLE);
        temperature.setText(forecast == null ? "—" : degrees(forecast.temperature));
        temperature.setContentDescription(forecast == null ? "Нет температуры на улице"
                : "На улице " + degrees(forecast.temperature) + ", " + condition(forecast.code));
        icon.setText(forecast == null ? "" : symbol(forecast.code, forecast.day));
        weatherCondition.setText(forecast == null ? "" : sky.description());
        if (forecast != null) {
            LocalDateTime now = forecast.now();
            if (!weekly && now.isBefore(Instant.ofEpochMilli(forecast.updated)
                    .atZone(forecast.zone).toLocalDateTime().plusHours(1))) {
                period("Сейчас", forecast.code, forecast.day, degrees(forecast.temperature));
            }
            if (weekly) {
                for (WeatherForecast.Period item : forecast.days) {
                    LocalDate date = item.start.toLocalDate();
                    if (date.isBefore(now.toLocalDate())) continue;
                    period(date.equals(now.toLocalDate()) ? "Сегодня" : DATE.format(date),
                            item.code, item.day, degrees(item.high) + " / " + degrees(item.low));
                }
            } else {
                for (WeatherForecast.Period item : forecast.hours) {
                    LocalDateTime time = item.start;
                    if (!time.isAfter(now)) continue;
                    if (time.isAfter(now.plusHours(24))) break;
                    period(item.time.substring(11), item.code, item.day, degrees(item.high));
                }
            }
        }
        boolean empty = periods.getChildCount() == 0;
        strip.setVisibility(empty ? GONE : VISIBLE);
        status.setVisibility(empty ? VISIBLE : GONE);
        status.setText(error != null ? error : preview ? "Прогноз погоды"
                : forecast == null ? "Загружаем прогноз…" : "Нет прогноза на этот период");
        strip.scrollTo(scroll, 0);
        sky.invalidate();
    }

    private void period(String label, int code, boolean day, String value) {
        if (periods.getChildCount() > 0) {
            View line = new View(getContext());
            line.setBackgroundColor(skin.outline);
            LinearLayout.LayoutParams divider = new LinearLayout.LayoutParams(dp(1), -1);
            divider.setMargins(0, dp(13), 0, dp(13));
            periods.addView(line, divider);
        }
        LinearLayout cell = column();
        cell.setGravity(Gravity.CENTER);
        cell.setPadding(dp(12), dp(8), dp(12), dp(8));
        periods.addView(cell, new LinearLayout.LayoutParams(dp(weekly ? 164 : 126), -1));
        TextView time = text(18, skin.text, true);
        time.setGravity(Gravity.CENTER);
        time.setText(label);
        cell.addView(time);
        TextView detail = text(weekly ? 20 : 24, skin.text, true);
        detail.setGravity(Gravity.CENTER);
        detail.setText(symbol(code, day) + "  " + value);
        detail.setContentDescription(condition(code) + ", " + value);
        cell.addView(detail);
    }

    private static String degrees(double value) {
        long rounded = Math.round(value);
        return (rounded > 0 ? "+" : rounded < 0 ? "−" : "") + Math.abs(rounded) + "°";
    }

    private static String symbol(int code, boolean day) {
        if (code == 0) return day ? "☀" : "☾";
        if (code < 3) return day ? "🌤" : "☁";
        if (code < 45) return "☁";
        if (code < 51) return "🌫";
        if (snow(code)) return "🌨";
        return code >= 95 ? "⛈" : "🌧";
    }

    private TextView tab(LinearLayout parent, String label, boolean target) {
        TextView button = text(18, skin.text, true);
        button.setGravity(Gravity.CENTER);
        button.setText(label);
        button.setMinimumHeight(dp(50));
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(dp(98), -2);
        parent.addView(button, params);
        if (!preview) button.setOnClickListener(view -> {
            if (weekly != target) {
                weekly = target;
                render(true);
            }
        });
        return button;
    }

    private void styleTab(TextView tab, boolean selected) {
        GradientDrawable button = new GradientDrawable();
        button.setCornerRadius(dp(16));
        button.setColor(selected ? skin.accent : 0);
        tab.setTextColor(selected ? skin.text : skin.mode.status);
        tab.setSelected(selected);
        tab.setBackground(button);
    }

    private int dp(int value) { return CardFrame.dp(getContext(), value); }

    private LinearLayout column() {
        LinearLayout layout = row();
        layout.setOrientation(LinearLayout.VERTICAL);
        return layout;
    }

    private LinearLayout row() { return new LinearLayout(getContext()); }

    private TextView text(int size, int color, boolean bold) {
        TextView text = new TextView(getContext());
        text.setTextSize(size);
        text.setTextColor(color);
        if (bold) text.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        return text;
    }

    private static final class ForecastStrip extends HorizontalScrollView {
        private final int slop;
        private float downX, downY;
        private boolean vertical, horizontal;

        ForecastStrip(Context context) {
            super(context);
            slop = ViewConfiguration.get(context).getScaledTouchSlop();
        }

        private void cancelCardLongPress() {
            for (android.view.ViewParent parent = getParent(); parent instanceof View;
                    parent = parent.getParent()) {
                View ancestor = (View) parent;
                ancestor.cancelLongPress();
                if (ancestor.getClass().getName().contains("RecyclerView")) break;
            }
        }

        @Override public boolean dispatchTouchEvent(MotionEvent event) {
            int action = event.getActionMasked();
            if (action == MotionEvent.ACTION_DOWN) {
                downX = event.getX();
                downY = event.getY();
                vertical = false;
                horizontal = false;
                boolean handled = super.dispatchTouchEvent(event);
                if (handled && (canScrollHorizontally(-1) || canScrollHorizontally(1))) {
                    cancelCardLongPress();
                    // Keep the first move in the strip until the swipe direction is known.
                    getParent().requestDisallowInterceptTouchEvent(true);
                }
                return handled;
            }
            if (action == MotionEvent.ACTION_MOVE && !vertical && !horizontal) {
                float dx = Math.abs(event.getX() - downX);
                float dy = Math.abs(event.getY() - downY);
                if (dx > slop && dx >= dy * 0.85f) {
                    horizontal = true;
                    cancelCardLongPress();
                    getParent().requestDisallowInterceptTouchEvent(true);
                } else if (dy > slop && dy > dx / 0.85f) {
                    vertical = true;
                    MotionEvent cancel = MotionEvent.obtain(event);
                    cancel.setAction(MotionEvent.ACTION_CANCEL);
                    super.dispatchTouchEvent(cancel);
                    cancel.recycle();
                    getParent().requestDisallowInterceptTouchEvent(false);
                } else {
                    return true;
                }
            }
            boolean handled = vertical || super.dispatchTouchEvent(event);
            if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) {
                getParent().requestDisallowInterceptTouchEvent(false);
            }
            return handled;
        }
    }

    private final class Sky extends View {
        private static final long FRAME_MS = 50;
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Path bolt = new Path();
        private Shader backdrop;
        private final android.graphics.Rect tile = new android.graphics.Rect();
        private final android.graphics.RectF portrait = new android.graphics.RectF();
        private int lastScene = -1;
        private long elapsed, lastFrame = -1;
        private int lastCode = -1;

        Sky(Context context) { super(context); }

        void pause() { lastFrame = -1; }

        @Override protected void onSizeChanged(int width, int height, int oldW, int oldH) {
            if (height <= 0) return;
            lastScene = -1;
            bolt.reset();
            bolt.moveTo(width * 0.84f, height * 0.18f);
            bolt.lineTo(width * 0.79f, height * 0.33f);
            bolt.lineTo(width * 0.82f, height * 0.32f);
            bolt.lineTo(width * 0.77f, height * 0.48f);
        }

        @Override protected void onDraw(Canvas canvas) {
            float width = getWidth(), height = getHeight();
            if (width == 0 || height == 0 || forecast == null) return;
            int code = forecast.code;
            int phase = solarPhase();
            int scene = phase * 100 + code;
            if (scene != lastScene || backdrop == null) {
                lastScene = scene;
                backdrop = makeBackdrop(width, height, phase, code);
            }
            // The city and sky tint the OEM panel. Keep precipitation at full contrast.
            paint.setShader(backdrop);
            paint.setAlpha(cityAtlas == null ? 56 : 20);
            canvas.drawRect(0, 0, width, bottom.getTop(), paint);
            paint.setShader(null);

            boolean animate = visible && isShown() && getGlobalVisibleRect(visibleRect)
                    && ValueAnimator.areAnimatorsEnabled();
            if (lastCode != code) {
                lastCode = code;
                elapsed = 0;
                pause();
            }
            if (animate) {
                long now = SystemClock.uptimeMillis();
                if (lastFrame >= 0) elapsed += Math.min(now - lastFrame, FRAME_MS * 2);
                lastFrame = now;
            } else {
                pause();
            }

            int sceneIndex = sceneIndex(phase, code);
            drawCity(canvas, width, height, sceneIndex);
            float sceneryHeight = portrait.bottom;
            if (sceneIndex == 4) drawFog(canvas, width, sceneryHeight);
            if (snow(code)) {
                drawSnow(canvas, width, sceneryHeight);
            } else if (code >= 51) {
                drawRain(canvas, width, sceneryHeight, code >= 95);
                if (code == 96 || code == 99) drawHail(canvas, width, sceneryHeight);
            } else if (forecast.wind >= 35) {
                drawWind(canvas, width, sceneryHeight);
            }
            if (animate && (sceneIndex == 4 || code >= 51 || forecast.wind >= 35))
                postInvalidateDelayed(FRAME_MS);
        }

        private void drawSnow(Canvas canvas, float width, float height) {
            for (int i = 0; i < 34; i++) {
                float y = progress(i * 53L, 4300 + i % 5 * 720L);
                double sway = Math.sin(y * 5 + i * 1.8);
                float x = (i * 0.137f % 1f) * width + (float) sway * dp(14);
                paint.setColor(i % 3 == 0 ? 0x90e6f5ff : 0x58c6e5ff);
                canvas.drawCircle(x, y * height, dp(1) * (i % 3 == 0 ? 2f : 1f), paint);
            }
        }

        private void drawRain(Canvas canvas, float width, float height, boolean storm) {
            int drops = storm ? 42 : 30;
            paint.setStrokeWidth(dp(1));
            for (int i = 0; i < drops; i++) {
                float y = progress(i * 83L, 820 + i % 5 * 125L);
                float x = (i * 0.137f % 1f) * width - y * dp(22);
                paint.setColor(i % 3 == 0 ? 0x907bbdff : 0x486fbfff);
                float length = dp(8 + i % 4 * 3);
                canvas.drawLine(x, y * height, x - length * 0.2f, y * height + length, paint);
            }
            if (storm) drawLightning(canvas, width, height);
        }

        private void drawLightning(Canvas canvas, float width, float height) {
            long phase = (elapsed + 10_000) % 16_000;
            if (phase >= 460) return;
            float brightness = (float) Math.sin(Math.PI * phase / 460);
            paint.setColor((Math.round(24 * brightness) << 24) | 0x00a9caff);
            canvas.drawRect(0, 0, width, height, paint);
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(dp(2));
            paint.setColor((Math.round(160 * brightness) << 24) | 0x00d6e6ff);
            canvas.drawPath(bolt, paint);
            paint.setStyle(Paint.Style.FILL);
        }

        private int solarPhase() {
            if (forecast == null) return 0;
            LocalDateTime now = forecast.now();
            if (near(now, forecast.sunrise)) return 2;
            if (near(now, forecast.sunset)) return 3;
            if (forecast.sunset != null && now.isAfter(forecast.sunset.plusMinutes(50))
                    && now.isBefore(forecast.sunset.plusMinutes(120))) return 4;
            return forecast.day ? 1 : 0;
        }

        private boolean near(LocalDateTime now, LocalDateTime event) {
            return event != null && Math.abs(java.time.Duration.between(now, event).toMinutes()) <= 50;
        }

        private Shader makeBackdrop(float w, float h, int phase, int code) {
            int[] colors;
            if (phase == 2) colors = new int[] {0xff131d42, 0xff47567e, 0xffdb8e82};
            else if (phase == 3) colors = new int[] {0xff1c163e, 0xff73517b, 0xffd67c66};
            else if (phase == 0) colors = new int[] {0xff090f24, 0xff17294d, 0xff405275};
            else if (code >= 95) colors = new int[] {0xff12192f, 0xff28334f, 0xff626a8b};
            else if (snow(code)) colors = new int[] {0xff1d3455, 0xff506f93, 0xffa0bbd1};
            else if (code >= 45) colors = new int[] {0xff192d47, 0xff405b72, 0xff8295a7};
            else colors = new int[] {0xff17325b, 0xff2c6799, 0xff7ab9d5};
            return new LinearGradient(w * .18f, 0, w * .78f, h, colors,
                    new float[] {0f, .52f, 1f}, Shader.TileMode.CLAMP);
        }

        private int sceneIndex(int phase, int code) {
            if (code == 96 || code == 99) return 10;
            if (code >= 95) return 9;
            if (snow(code)) return 2;
            if (code >= 51) return 1;
            if (code == 45 || code == 48) return 4;
            if (forecast.wind >= 35) return 11;
            if (phase == 2) return 3;
            if (phase == 3) return 5;
            if (phase == 4) return 6;
            if (phase == 0) return 7;
            return code >= 2 ? 8 : 0;
        }

        private String description() {
            switch (sceneIndex(solarPhase(), forecast.code)) {
                case 0: return forecast.code == 0 ? "Солнечно" : "Малооблачно";
                case 1: return "Дождь";
                case 2: return "Снег";
                case 3: return "Рассвет";
                case 4: return "Туман";
                case 5: return "Закат";
                case 6: return "Вечер";
                case 7: return forecast.code == 0 ? "Ясная ночь" : "Облачно ночью";
                case 8: return "Облачно";
                case 9: return "Гроза";
                case 10: return "Град";
                default: return "Сильный ветер";
            }
        }

        private void drawCity(Canvas canvas, float width, float height, int scene) {
            float scenicHeight = Math.min(height, bottom.getTop());
            portrait.set(0, 0, width, scenicHeight);
            if (cityAtlas != null) {
                int w = cityAtlas.getWidth() / 3;
                int h = cityAtlas.getHeight() / 4;
                int x = scene % 3 * w;
                int y = scene / 3 * h;
                int cropHeight = Math.max(1, Math.min(h - 2, Math.round(w * scenicHeight / width)));
                tile.set(x + 1, y + h - 1 - cropHeight, x + w - 1, y + h - 1);
                paint.setFilterBitmap(true);
                paint.setAlpha(skin.mode == ClimateTheme.DAY ? 58 : 70);
                canvas.drawBitmap(cityAtlas, tile, portrait, paint);
            }
        }

        private void drawFog(Canvas canvas, float w, float h) {
            for (int i = 0; i < 6; i++) {
                float x = w * progress(i * 4100L, 34_000);
                float y = h * (.37f + i * .055f);
                paint.setColor(0x288fa8bb);
                canvas.drawRoundRect(x - w * .28f, y, x + w * .35f, y + dp(7), dp(4), dp(4), paint);
            }
        }

        private void drawHail(Canvas canvas, float w, float h) {
            paint.setColor(0xb0e5f0ff);
            for (int i = 0; i < 15; i++) {
                float y = progress(i * 169L, 940 + i % 4 * 110);
                float x = (i * .173f % 1f) * w - y * dp(12);
                canvas.drawCircle(x, y * h, dp(1) * (2f + i % 2), paint);
            }
        }

        private void drawWind(Canvas canvas, float w, float h) {
            paint.setColor(0x55b1e3ec);
            paint.setStrokeWidth(dp(1));
            for (int i = 0; i < 12; i++) {
                float x = (progress(i * 770L, 2500) * 1.2f - .1f) * w;
                float y = h * (.2f + i * .045f);
                canvas.drawLine(x, y, x + dp(20 + i % 3 * 20), y, paint);
            }
        }

        private float progress(long offset, long period) {
            return ((elapsed + offset) % period) / (float) period;
        }
    }
}
