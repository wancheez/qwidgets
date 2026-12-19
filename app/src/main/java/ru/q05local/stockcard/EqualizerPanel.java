package ru.q05local.stockcard;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;
import java.util.Locale;

final class EqualizerPanel extends LinearLayout {
    static final String BANDS_TAG = "q05:eq-bands";
    private final boolean light = WidgetTheme.isLight(getContext());
    private final String[] bands = {"62", "125", "250", "500", "1k", "2k", "4k", "8k", "16k"};
    private final String[] names = {"Классика", "Бас", "Вокал", "Рок", "Свой"};
    private final int[][] curves = {
            {1,1,0,0,0,1,2,2,1}, {4,3,2,0,0,0,0,0,0},
            {-2,-1,0,2,3,3,2,0,-1}, {3,2,1,-1,-1,1,2,3,2}
    };
    private final Band[] sliders = new Band[bands.length];
    private final TextView[] presets = new TextView[names.length];
    private final TextView subtitle;
    private final LinearLayout graph;
    private final android.content.SharedPreferences profiles;
    private static final String CUSTOM_PROFILE = "custom";
    private float[] actual, custom;
    private boolean pending;

    EqualizerPanel(Context context, Runnable close) {
        super(context);
        profiles = context.getSharedPreferences("q05_vehicle_equalizer", Context.MODE_PRIVATE);
        custom = loadCustom();
        setOrientation(VERTICAL);
        setPadding(dp(23), dp(13), dp(23), dp(15));
        GradientDrawable surface = new GradientDrawable(GradientDrawable.Orientation.TL_BR,
                new int[] {(light ? 0xfff7faff : 0xff273952),(light ? 0xffe4edf9 : 0xff141f32)});
        surface.setCornerRadius(dp(18));
        surface.setStroke(dp(1),(light ? 0xffa7bbd5 : 0xff536a8a));
        setBackground(surface);
        LinearLayout header = new LinearLayout(context);
        header.setGravity(Gravity.CENTER_VERTICAL);
        View back = new View(context) {
            private final Paint arrow = new Paint(Paint.ANTI_ALIAS_FLAG);

            @Override protected void onDraw(Canvas canvas) {
                super.onDraw(canvas);
                float x = getWidth() / 2f;
                float y = getHeight() / 2f;
                arrow.setColor((light ? 0xff163154 : 0xfff6f9ff));
                arrow.setStrokeWidth(dp(3));
                arrow.setStrokeCap(Paint.Cap.ROUND);
                canvas.drawLine(x - dp(9), y + dp(4), x, y - dp(5), arrow);
                canvas.drawLine(x, y - dp(5), x + dp(9), y + dp(4), arrow);
            }
        };
        back.setContentDescription("Свернуть эквалайзер");
        back.setFocusable(true);
        back.setOnClickListener(v -> close.run());
        back.setBackground(chip((light ? 0xffcfdef0 : 0x573d587b)));
        header.addView(back, new LayoutParams(dp(58), dp(50)));
        TextView title = label("Эквалайзер", 25);
        title.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
        title.setPadding(dp(14), 0, 0, 0);
        header.addView(title, new LayoutParams(0, dp(42), 1));
        subtitle = label("Звук автомобиля", 15);
        subtitle.setTextColor((light ? 0xff426080 : 0xffb8cae3));
        header.addView(subtitle);
        addView(header, new LayoutParams(-1,dp(50)));

        graph = new LinearLayout(context);
        graph.setPadding(dp(8), dp(5), dp(8), dp(4));
        graph.setBackground(chip((light ? 0xffdce8f6 : 0x6a101b2c)));
        LayoutParams graphParams = new LayoutParams(-1,0,1);
        graphParams.topMargin = dp(9);
        graphParams.bottomMargin = dp(10);
        addView(graph, graphParams);
        for (int i=0;i<bands.length;i++) {
            Band slider = new Band(context,i);
            sliders[i] = slider;
            graph.addView(slider,new LayoutParams(0,-1,1));
        }
        LinearLayout choices = new LinearLayout(context);
        addView(choices,new LayoutParams(-1,dp(44)));
        for (int i=0;i<names.length;i++) {
            final int index = i;
            TextView button = label(names[i],17);
            button.setSingleLine(true);
            button.setAutoSizeTextTypeUniformWithConfiguration(12, 17, 1, android.util.TypedValue.COMPLEX_UNIT_SP);
            LayoutParams pos = new LayoutParams(0,-1,1);
            if (i != 0) pos.setMarginStart(dp(7));
            choices.addView(button,pos);
            button.setOnClickListener(v -> applyPreset(index));
            presets[i]=button;
        }
        select(-1);
    }

    void read() {
        request(null, -1);
    }

    private void applyPreset(int index) {
        if (pending) return;
        if (index == curves.length) {
            request(custom, index);
            return;
        }
        float[] values = new float[bands.length];
        for (int i = 0; i < values.length; i++) values[i] = curves[index][i];
        readBeforePreset(values, index);
    }

    private float[] loadCustom() {
        String[] parts = profiles.getString(CUSTOM_PROFILE, "").split(",");
        if (parts.length != bands.length) return null;
        float[] values = new float[parts.length];
        try {
            for (int i = 0; i < parts.length; i++) values[i] = Float.parseFloat(parts[i]);
        } catch (NumberFormatException invalid) {
            return null;
        }
        return VehicleEqualizer.valid(values) ? values : null;
    }

    private void saveCustom(float[] values) {
        custom = values.clone();
        StringBuilder text = new StringBuilder();
        for (float value : values) {
            if (text.length() > 0) text.append(',');
            text.append(value);
        }
        profiles.edit().putString(CUSTOM_PROFILE, text.toString()).apply();
    }

    private void readBeforePreset(float[] values, int preset) {
        pending = true;
        subtitle.setText("Читаю настройки…");
        VehicleEqualizer.request(getContext(), null, (response, failure) -> {
            if (response == null) {
                showUnavailable(failure);
                return;
            }
            actual = response;
            if (custom == null || matchingPreset(response) == curves.length) saveCustom(response);
            request(values, preset);
        });
    }

    private void request(float[] values, int preset) {
        pending = true;
        subtitle.setText(values == null ? "Читаю настройки…" : "Применяю…");
        try {
            VehicleEqualizer.request(getContext(), values, (response, failure) -> {
                confirmLevels(values, preset, response, failure, 3);
            });
        } catch (RuntimeException failure) {
            showUnavailable("Не удалось обратиться к «Звуку»");
        }
    }

    private void confirmLevels(float[] requested, int preset, float[] response, String failure, int retries) {
        if (response == null) {
            showUnavailable(failure);
            return;
        }
        boolean matches = requested == null || java.util.Arrays.equals(requested, response);
        if (!matches && retries > 0) {
            postDelayed(() -> VehicleEqualizer.request(getContext(), null, (latest, error) ->
                    confirmLevels(requested, preset, latest, error, retries - 1)), 350);
            return;
        }
        pending = false;
        actual = response;
        graph.setTag(BANDS_TAG);
        int confirmed = matchingPreset(response);
        if ((preset == curves.length && matches) || (requested == null
                && (custom == null || confirmed == curves.length))) {
            saveCustom(response);
        }
        restoreSliders();
        subtitle.setText(matches ? "Звук автомобиля" : "ГУ не подтвердило пресет");
        select(matches && preset >= 0 ? preset : !matches && confirmed == curves.length ? -1 : confirmed);
    }

    private void showUnavailable(String failure) {
        pending = false;
        subtitle.setText(failure);
        restoreSliders();
    }

    private int matchingPreset(float[] response) {
        for (int profile = 0; profile < curves.length; profile++) {
            boolean matches = true;
            for (int i = 0; i < response.length; i++) matches &= curves[profile][i] == response[i];
            if (matches) return profile;
        }
        return curves.length;
    }

    private void restoreSliders() {
        if (actual == null) return;
        for (int i = 0; i < sliders.length; i++) sliders[i].setGain(Math.round(actual[i]));
    }

    private void select(int selected) {
        for (int i=0;i<presets.length;i++) {
            presets[i].setSelected(i==selected);
            presets[i].setBackground(chip(i==selected ? (light ? 0xffafcaf1 : 0xff466998) : (light ? 0xffd6e4f5 : 0xff24344e)));
            presets[i].setTextColor(i==selected ? (light ? 0xff163154 : 0xfff6f9ff) : (light ? 0xff294865 : 0xffbacbe4));
        }
    }

    private GradientDrawable chip(int color) {
        GradientDrawable bg=new GradientDrawable();
        bg.setColor(color);
        bg.setCornerRadius(dp(12));
        return bg;
    }

    private TextView label(String text,int size) {
        TextView view=new TextView(getContext());
        view.setGravity(Gravity.CENTER);
        view.setTypeface(Typeface.DEFAULT,Typeface.BOLD);
        view.setTextSize(size);
        view.setTextColor((light ? 0xff163154 : 0xfff6f9ff));
        view.setText(text);
        return view;
    }

    private int dp(int value) { return CardFrame.dp(getContext(),value); }

    private final class Band extends View {
        private final Paint paint=new Paint(Paint.ANTI_ALIAS_FLAG);
        private final int index;
        private int gain;

        Band(Context context,int index) {
            super(context);
            this.index=index;
            setClickable(true);
            setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_YES);
            paint.setStrokeCap(Paint.Cap.ROUND);
            paint.setTextAlign(Paint.Align.CENTER);
        }
        void setGain(int value) {
            gain=value;
            setContentDescription(bands[index]+" Гц, "+gain+" дБ");
            invalidate();
        }
        private float top() { return dp(28); }
        private float bottom() { return Math.max(top()+1,getHeight()-dp(24)); }
        @Override protected void onDraw(Canvas canvas) {
            float x=getWidth()/2f;
            float middle=(top()+bottom())/2;
            float marker=middle-gain*(bottom()-top())/(2f * VehicleEqualizer.MAX_GAIN);
            paint.setColor((light ? 0x50617da3 : 0x4f6f92b5));
            paint.setStrokeWidth(dp(1));
            canvas.drawLine(0,middle,getWidth(),middle,paint);
            paint.setColor((light ? 0xff8ca6c8 : 0xff445975));
            paint.setStrokeWidth(dp(4));
            canvas.drawLine(x,top(),x,bottom(),paint);
            paint.setColor((light ? 0xff4f77aa : 0xff769acf));
            canvas.drawLine(x,middle,x,marker,paint);
            paint.setColor((light ? 0xff35679d : 0xff92b6ed));
            canvas.drawCircle(x,marker,dp(7),paint);
            paint.setTextSize(dp(14));
            paint.setColor((light ? 0xff173a62 : 0xffe7f0ff));
            canvas.drawText(String.format(Locale.ROOT,"%+d",gain),x,dp(17),paint);
            paint.setColor((light ? 0xff375677 : 0xffb0c5e3));
            canvas.drawText(bands[index],x,getHeight()-dp(5),paint);
        }
        @Override public boolean onTouchEvent(MotionEvent event) {
            if (actual == null || pending) return false;
            int action = event.getActionMasked();
            if (action == MotionEvent.ACTION_DOWN) getParent().requestDisallowInterceptTouchEvent(true);
            if (action == MotionEvent.ACTION_CANCEL || action == MotionEvent.ACTION_UP) {
                getParent().requestDisallowInterceptTouchEvent(false);
            }
            if (action == MotionEvent.ACTION_CANCEL) {
                restoreSliders();
                return true;
            }
            int limit = VehicleEqualizer.MAX_GAIN;
            int value = Math.max(-limit, Math.min(limit,
                    Math.round(limit - 2 * limit * (event.getY() - top()) / (bottom() - top()))));
            setGain(value);
            if (action == MotionEvent.ACTION_UP) {
                performClick();
                float[] levels = actual.clone();
                levels[index] = value;
                request(levels, curves.length);
            }
            return true;
        }
        @Override public boolean performClick() { super.performClick(); return true; }
    }
}
