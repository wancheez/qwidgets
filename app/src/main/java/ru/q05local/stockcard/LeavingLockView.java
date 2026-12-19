package ru.q05local.stockcard;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

/** The footer is shared by native artwork and the inactive launcher placeholder. */
final class LeavingLockView extends FrameLayout {
    private final boolean light = WidgetTheme.isLight(getContext());
    private static final String LABEL = "Автозакрытие при уходе";
    private final Track track;

    LeavingLockView(Context context) {
        super(context);
        LinearLayout row = new LinearLayout(context);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(30), 0, dp(30), dp(6));
        addView(row, new LayoutParams(-1, -1));
        TextView label = new TextView(context);
        label.setText(LABEL);
        label.setTextColor((light ? 0xff203b5a : 0xfff1f4fa));
        label.setGravity(Gravity.CENTER_VERTICAL);
        label.setSingleLine();
        label.setAutoSizeTextTypeUniformWithConfiguration(12, 24, 1, android.util.TypedValue.COMPLEX_UNIT_SP);
        LinearLayout.LayoutParams labelParams = new LinearLayout.LayoutParams(0, dp(68), 2);
        labelParams.rightMargin = dp(10);
        label.setIncludeFontPadding(false);
        row.addView(label, labelParams);
        track = new Track(context);
        row.addView(track, new LinearLayout.LayoutParams(0, dp(68), 1));
        update(null, false);
    }

    void addStockView(View source) {
        // Measure and attach the stock hierarchy for its lifecycle and touch logic.
        // The only input it receives is the explicitly forwarded tap to the lock switch.
        FrameLayout stock = new FrameLayout(getContext()) {
            @Override public boolean dispatchTouchEvent(MotionEvent event) { return false; }
        };
        stock.setAlpha(0f);
        stock.setDescendantFocusability(FOCUS_BLOCK_DESCENDANTS);
        stock.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);
        stock.addView(source, new LayoutParams(-1, -2));
        addView(stock, 0, new LayoutParams(-1, -2));
    }

    void onToggle(Runnable action) {
        track.setOnClickListener(view -> action.run());
    }

    void update(Boolean confirmed, boolean enabled) {
        track.update(confirmed, enabled);
    }

    private int dp(int value) { return CardFrame.dp(getContext(), value); }

    private final class Track extends View {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final android.graphics.Rect glyphs = new android.graphics.Rect();
        private final RectF bounds = new RectF();
        private Boolean confirmed;
        private float position;
        private ValueAnimator animation;

        Track(Context context) {
            super(context);
            paint.setStrokeCap(Paint.Cap.ROUND);
        }

        void update(Boolean value, boolean enabled) {
            if (!java.util.Objects.equals(confirmed, value)) {
                if (animation != null) animation.cancel();
                if (confirmed != null && value != null) {
                    animation = ValueAnimator.ofFloat(position, value ? 1f : 0f);
                    animation.setDuration(180);
                    animation.addUpdateListener(frame -> {
                        position = (float) frame.getAnimatedValue();
                        invalidate();
                    });
                    animation.start();
                } else {
                    position = Boolean.TRUE.equals(value) ? 1f : 0f;
                }
                confirmed = value;
            }
            setEnabled(enabled);
            setContentDescription(LABEL + ": " + status());
            invalidate();
        }

        private String status() {
            if (confirmed == null) return "Нет данных";
            return confirmed ? "Вкл." : "Выкл.";
        }

        @Override protected void onDraw(Canvas canvas) {
            super.onDraw(canvas);
            float width = getWidth(), height = getHeight();
            boolean on = Boolean.TRUE.equals(confirmed);
            float radius = Math.min(height, width) / 2f - dp(2);
            if (radius <= 0) return;
            bounds.set(dp(1), dp(1), width - dp(1), height - dp(1));
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(on ? (light ? 0xffffe6d3 : 0xff433317) : (light ? 0xffdae6f4 : 0xff172332));
            canvas.drawRoundRect(bounds, radius, radius, paint);
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(dp(1));
            paint.setColor(on ? (light ? WidgetTheme.LIGHT_ACTIVE_CONTROL : 0xffa67723) : (light ? 0xff9cacc1 : 0xff53657b));
            canvas.drawRoundRect(bounds, radius, radius, paint);
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(isEnabled() ? (light ? 0xff203b5a : 0xfff1f4fa) : (light ? 0xff657994 : 0xffb8c1cf));
            paint.setTextAlign(Paint.Align.CENTER);
            float textWidth = confirmed == null ? width : Math.max(1f, width - 2 * radius);
            paint.setTextSize(Math.min(dp(19), textWidth / (confirmed == null ? 6f : 3.3f)));
            float textCenter = confirmed == null ? width / 2 : width / 2 + (on ? -height / 4 : height / 4);
            String text = status();
            paint.getTextBounds(text, 0, text.length(), glyphs);
            canvas.drawText(text, textCenter, (height - glyphs.top - glyphs.bottom) / 2, paint);
            if (confirmed == null) return;
            float x = radius + dp(2) + (width - 2 * (radius + dp(2))) * position;
            float y = height / 2;
            paint.setColor(on ? (light ? WidgetTheme.LIGHT_ACTIVE_CONTROL : 0xffa77720) : (light ? 0xffb7cde6 : 0xff334358));
            canvas.drawCircle(x, y, radius - dp(2), paint);
            drawLock(canvas, x, y, radius * .43f, on);
        }

        private void drawLock(Canvas canvas, float x, float y, float size, boolean closed) {
            paint.setColor((light ? 0xff203b5a : 0xfff1f4fa));
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(dp(2));
            canvas.drawRoundRect(x - size, y, x + size, y + size, size / 5, size / 5, paint);
            float shift = closed ? 0 : size / 2;
            float arcRadius = size * .62f;
            bounds.set(x + shift - arcRadius, y - size, x + shift + arcRadius, y - size + 2 * arcRadius);
            canvas.drawArc(bounds, 180, 180, false, paint);
            canvas.drawLine(x + shift - arcRadius, bounds.centerY(), x + shift - arcRadius, y, paint);
            canvas.drawLine(x + shift + arcRadius, bounds.centerY(), x + shift + arcRadius,
                    closed ? y : y - size / 3, paint);
            paint.setStyle(Paint.Style.FILL);
            canvas.drawCircle(x, y + size / 2, dp(2), paint);
        }
    }
}
