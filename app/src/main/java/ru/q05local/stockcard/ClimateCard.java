package ru.q05local.stockcard;

import android.content.*;
import android.graphics.*;
import android.graphics.drawable.Drawable;
import android.os.IBinder;
import android.os.SystemClock;
import android.view.*;
import android.widget.*;

final class ClimateCard extends LinearLayout {
    private static final int HEADER_HEIGHT_DP = 42;
    static final String HOLD = "q05.climate.hold";
    private final ClimatePreset[] saved = new ClimatePreset[3];
    private final SharedPreferences prefs;
    private final boolean preview, light;
    private ClimatePreset live;
    private final LinearLayout slots;
    private int mask;
    private boolean expanded;
    private static final java.util.concurrent.ExecutorService IO=java.util.concurrent.Executors.newSingleThreadExecutor();
    private boolean bound;
    private int generation, lifetime;
    private ClimateApply applying;
    private static final int HOLD_DELAY = 500, SAVE_DELAY = 2000;
    private int selected = -1;
    private final ServiceConnection service = new ServiceConnection() {
        public void onServiceConnected(ComponentName name, IBinder binder) { refresh(); }
        public void onServiceDisconnected(ComponentName name) { update(null); }
    };

    ClimateCard(Context context, boolean preview) {
        super(context);
        this.preview = preview;
        prefs = context.getSharedPreferences("q05_climate_v1", Context.MODE_PRIVATE);
        light = WidgetTheme.isLight(context);
        if (light) setBackground(CardFrame.background(context));
        else {
            android.graphics.drawable.GradientDrawable panel = new android.graphics.drawable.GradientDrawable(
                    android.graphics.drawable.GradientDrawable.Orientation.TOP_BOTTOM,
                    new int[]{0xff12365b, 0xff09223b, 0xff041122, 0xff0a2039});
            panel.setCornerRadius(CardFrame.dp(context, 23));
            panel.setStroke(CardFrame.dp(context, 1), 0xff23517f);
            setBackground(panel);
        }
        int inset = CardFrame.dp(context, 16);
        int vertical = CardFrame.dp(context, 15);
        setOrientation(VERTICAL);
        LinearLayout caption = new LinearLayout(context);
        caption.setGravity(Gravity.CENTER_VERTICAL);
        caption.setPadding(inset, 0, inset, 0);
        int color = light ? 0xff193750 : 0xfff4f9ff;
        TextView title = new TextView(context);
        title.setText("Климат");
        title.setTextColor(color);
        title.setTextSize(22);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        title.setSingleLine(true);
        caption.addView(title, new LayoutParams(-2, -2));

        TextView hint = new TextView(context);
        hint.setText("Удерживайте 2 с для записи");
        hint.setTextColor(color);
        hint.setGravity(Gravity.RIGHT | Gravity.CENTER_VERTICAL);
        hint.setSingleLine(true);
        hint.setAutoSizeTextTypeUniformWithConfiguration(12, 18, 1, android.util.TypedValue.COMPLEX_UNIT_SP);
        LayoutParams hintParams = new LayoutParams(0, -1, 1);
        hintParams.leftMargin = CardFrame.dp(context, 12);
        caption.addView(hint, hintParams);
        addView(caption, new LayoutParams(-1, CardFrame.dp(context, HEADER_HEIGHT_DP)));

        slots=new LinearLayout(context);
        slots.setPadding(inset,vertical,inset,vertical);
        addView(slots,new LayoutParams(-1,0,1));
        mask=prefs.getInt("comfortMask",0)&15;
        if(!preview) settings(context);
        for (int i = 0; i < 3; i++) {
            saved[i] = ClimatePreset.decode(prefs.getString("slot" + i, null));
            LayoutParams lp = new LayoutParams(0, -1, 1);
            if (i > 0) lp.leftMargin = CardFrame.dp(context, 14);
            slots.addView(new Slot(i), lp);
        }
        if (preview) update(new ClimatePreset(19, "DEFROST", 2, false));
    }

    int extraHeight() { return CardFrame.dp(getContext(), HEADER_HEIGHT_DP + (preview ? 0 : 56 + (expanded ? 4 * 60 : 0))); }

    private void settings(Context context) {
        int inset=CardFrame.dp(context,26);
        TextView header=new TextView(context) {
            private final Paint arrow=new Paint(Paint.ANTI_ALIAS_FLAG);
            private final Path chevron=new Path();
            @Override protected void onDraw(Canvas canvas) {
                super.onDraw(canvas);
                float half=CardFrame.dp(getContext(),10);
                float x=getWidth()-inset-half, y=getHeight()/2f;
                float dy=expanded ? -half/2 : half/2;
                arrow.setColor(getCurrentTextColor());
                arrow.setStyle(Paint.Style.STROKE);
                arrow.setStrokeWidth(CardFrame.dp(getContext(),3));
                arrow.setStrokeCap(Paint.Cap.ROUND);
                arrow.setStrokeJoin(Paint.Join.ROUND);
                chevron.reset();
                chevron.moveTo(x-half,y-dy);
                chevron.lineTo(x,y+dy);
                chevron.lineTo(x+half,y-dy);
                canvas.drawPath(chevron,arrow);
            }
        };
        header.setGravity(Gravity.CENTER_VERTICAL);
        header.setTextSize(22);
        header.setTextColor(light?0xff193750:0xfff4f9ff);
        header.setPadding(inset,0,inset+CardFrame.dp(context,36),0);
        header.setText("⚙   Запоминать дополнительно");
        header.setStateDescription("Свернуто");
        addView(header,new LayoutParams(-1,CardFrame.dp(context,56)));
        LinearLayout body=new LinearLayout(context);
        body.setOrientation(VERTICAL);
        body.setVisibility(GONE);
        addView(body,new LayoutParams(-1,-2));
        header.setOnClickListener(v->{
            expanded=!expanded;
            body.setVisibility(expanded?VISIBLE:GONE);
            header.setStateDescription(expanded?"Развернуто":"Свернуто");
            header.invalidate();
            requestLayout();
        });
        String[] names={"Сиденье водителя","Сиденье пассажира","Рециркуляция","Обогрев заднего стекла"};
        for(int i=0;i<names.length;i++) {
            int bit=1<<i;
            TextView toggle=new TextView(context) {
                final Paint paint=new Paint(Paint.ANTI_ALIAS_FLAG);
                @Override protected void onDraw(Canvas canvas) {
                    super.onDraw(canvas);
                    float right=getWidth()-inset, mid=getHeight()/2f;
                    float radius=CardFrame.dp(context,19), left=right-CardFrame.dp(context,74);
                    paint.setColor(isSelected()?(light?WidgetTheme.LIGHT_ACTIVE_CONTROL:0xffff971c)
                            :(light?0xff95a9c1:0xff52647d));
                    canvas.drawRoundRect(left,mid-radius,right,mid+radius,radius,radius,paint);
                    paint.setColor(Color.WHITE);
                    canvas.drawCircle(isSelected()?right-radius:left+radius,mid,radius-CardFrame.dp(context,4),paint);
                }
            };
            toggle.setGravity(Gravity.CENTER_VERTICAL);
            toggle.setText(names[i]);
            toggle.setTextSize(22);
            toggle.setTextColor(header.getCurrentTextColor());
            toggle.setPadding(inset,0,inset,0);
            toggle.setSelected((mask&bit)!=0);
            toggle.setStateDescription(toggle.isSelected()?"Вкл":"Выкл");
            toggle.setOnClickListener(button->{
                boolean checked=!button.isSelected();
                button.setSelected(checked);
                button.setStateDescription(checked?"Вкл":"Выкл");
                mask=checked?mask|bit:mask&~bit;
                prefs.edit().putInt("comfortMask",mask).apply();
                lifetime++;
                if(applying!=null) { generation++; applying=null; ((Slot)slots.getChildAt(selected)).clear.run(); refresh(); }
                update(live);
            });
            body.addView(toggle,new LayoutParams(-1,CardFrame.dp(context,60)));
        }
    }

    private void checkLoop(int fields,Runnable proceed,Runnable unavailable) {
        if((fields&ClimatePreset.LOOP)==0) { proceed.run(); return; }
        int token=lifetime;
        Context app=getContext().getApplicationContext();
        IO.execute(()->{
            boolean safe=WheelClient.status(app).getBoolean("loopAvailable",false);
            post(()->{
                if(token==lifetime && isAttachedToWindow()) (safe?proceed:unavailable).run();
            });
        });
    }

    private final java.util.Map<String,Drawable> icons=new java.util.HashMap<>();
    private android.content.res.Resources climateResources;

    private boolean stockIcon(Canvas canvas,String name,float x,float y,int size,int color) {
        if(!icons.containsKey(name)) {
            Drawable icon=null;
            try {
                if(climateResources==null) climateResources=getContext().getPackageManager()
                        .getResourcesForApplication(NativeControls.CLIMATE);
                int id=climateResources.getIdentifier(name,"drawable",NativeControls.CLIMATE);
                if(id!=0) icon=climateResources.getDrawable(id,null).mutate();
            } catch(RuntimeException | android.content.pm.PackageManager.NameNotFoundException ignored) {}
            icons.put(name,icon);
        }
        Drawable icon=icons.get(name);
        if(icon==null) return false;
        int left=Math.round(x-size/2f),top=Math.round(y-size/2f);
        icon.setBounds(left,top,left+size,top+size);
        icon.setTint(color);
        icon.draw(canvas);
        return true;
    }

    private int next() {
        for (int i = 0; i < 3; i++) if (saved[i] == null) return i;
        return -1;
    }

    private void update(ClimatePreset value) {
        live = value;
        for (int i = 0; i < 3; i++) slots.getChildAt(i).invalidate();
    }

    @Override protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        if (preview) return;
        try {
            bound = getContext().bindService(new Intent().setComponent(new ComponentName(
                    NativeControls.CLIMATE, "com.wt.airconditioner.AirConditionerService")),
                    service, Context.BIND_AUTO_CREATE);
        } catch (RuntimeException ignored) { bound = false; }
        refresh();
    }

    private final Runnable poll = () -> refresh();
    private void refresh() {
        removeCallbacks(poll);
        if (!isAttachedToWindow() || preview) return;
        int id = ++generation;
        ClimateBridge.request(getContext(), null, null, applying==null?mask:applying.target.mask, (value, off) -> {
            if (id != generation) return;
            update(value);
            if (applying == null) { postDelayed(poll, 1200); return; }
            ClimateApply.Step step = applying.next(off, value, SystemClock.elapsedRealtime());
            if (step == ClimateApply.Step.DONE || step == ClimateApply.Step.FAILED) {
                finishApply(step == ClimateApply.Step.DONE);
            } else if (step == ClimateApply.Step.WAIT) {
                postDelayed(poll, 220);
            } else {
                checkLoop(step==ClimateApply.Step.LOOP?ClimatePreset.LOOP:0,()->{
                    if(id!=generation) return;
                    ClimateBridge.request(getContext(), applying.target, step,0,(ignored, dispatched)->{
                        if(id==generation) postDelayed(poll,dispatched?300:450);
                    });
                },()->{ if(id==generation) finishApply(false); });
            }
        });
    }

    private void finishApply(boolean confirmed) {
        String error = applying.error();
        applying = null;
        Slot slot = (Slot)slots.getChildAt(selected);
        if (confirmed) slot.clear.run();
        else slot.message(error);
        postDelayed(poll, 1200);
    }

    @Override protected void onDetachedFromWindow() {
        applying = null;
        lifetime++;
        generation++;
        removeCallbacks(poll);
        if (bound) getContext().unbindService(service);
        bound = false;
        super.onDetachedFromWindow();
    }

    private final class Slot extends View {
        final int index;
        final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        final Rect glyphs = new Rect();
        final RectF box = new RectF(2, 2, 210, 250);
        final Path outline = new Path(), progress = new Path(), blade = new Path();
        final PathMeasure measure = new PathMeasure();
        float x0, y0;
        long start;
        String note;
        boolean holding;
        final Runnable clear = () -> { note = null; invalidate(); };
        final Runnable animateHold = this::invalidate;
        final Runnable save = this::saveCurrent;
        void saveCurrent() {
            if (!holding) return;
            finishHold();
            if (applying != null) { message("Дождитесь"); return; }
            message("Записываю…");
            readForSave(++lifetime,null,0);
        }

        void readForSave(int id, ClimatePreset previous, int attempt) {
            if (!isAttachedToWindow() || id != lifetime) return;
            ClimateBridge.request(getContext(), null, null, mask, (current, off) -> {
                if (!isAttachedToWindow() || id != lifetime) return;
                boolean complete=current!=null && current.mask==mask;
                if (!complete || (mask!=0 && !current.comfortMatches(previous,mask))) {
                    if (attempt>=2) { message(complete?"Повторите":"Нет данных"); return; }
                    postDelayed(()->readForSave(id,complete?current:null,attempt+1),250);
                    return;
                }
                ClimatePreset result=current.overwrite(saved[index],mask);
                checkLoop(mask,()->{
                    prefs.edit().putString("slot" + index, result.encode()).apply();
                    saved[index] = result;
                    selected = index;
                    update(current);
                    performHapticFeedback(HapticFeedbackConstants.LONG_PRESS);
                    message("Сохранено");
                },()->message("Рецирк. занята"));
            });
        }

        Slot(int i) {
            super(ClimateCard.this.getContext());
            index = i;
            setClickable(!preview);
            setContentDescription("Климат " + (i + 1));
            outline.addRoundRect(box, 24, 24, Path.Direction.CW);
            measure.setPath(outline, true);
            blade.moveTo(-1,-4);
            blade.cubicTo(-6,-9,-3,-17,5,-16);
            blade.cubicTo(12,-14,8,-8,2,-4);
            blade.close();
        }

        void message(String text) {
            note = text;
            removeCallbacks(clear);
            postDelayed(clear, 1600);
            invalidate();
        }

        void finishHold() {
            holding = false;
            setTag(null);
            removeCallbacks(animateHold);
            removeCallbacks(save);
            invalidate();
        }

        @Override protected void onDetachedFromWindow() {
            finishHold();
            removeCallbacks(clear);
            note = null;
            super.onDetachedFromWindow();
        }

        @Override public boolean onTouchEvent(MotionEvent event) {
            if (preview) return false;
            switch (event.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    if (saved[index] == null && index != next()) return false;
                    x0 = event.getX(); y0 = event.getY();
                    start = SystemClock.uptimeMillis();
                    setTag(HOLD);
                    holding = true;
                    clear.run();
                    postDelayed(animateHold, HOLD_DELAY);
                    postDelayed(save, SAVE_DELAY);
                    return true;
                case MotionEvent.ACTION_MOVE:
                    if (Math.hypot(event.getX() - x0, event.getY() - y0)
                            > ViewConfiguration.get(getContext()).getScaledTouchSlop() * 2) finishHold();
                    break;
                case MotionEvent.ACTION_UP:
                    boolean tap = holding && SystemClock.uptimeMillis() - start < HOLD_DELAY;
                    finishHold();
                    if (tap) performClick();
                    break;
                case MotionEvent.ACTION_CANCEL:
                case MotionEvent.ACTION_POINTER_DOWN:
                    finishHold();
                    break;
            }
            return true;
        }

        @Override public boolean performClick() {
            super.performClick();
            if (preview) return false;
            if (saved[index] == null) { message("Держите 2 с"); return true; }
            lifetime++;
            if (applying != null) ((Slot)slots.getChildAt(selected)).clear.run();
            selected = index;
            removeCallbacks(clear);
            note = "Применяю…";
            applying = new ClimateApply(saved[index].filter(mask), SystemClock.elapsedRealtime());
            invalidate();
            refresh();
            return true;
        }

        void text(Canvas c, String s, float x, float y, float size, int color) {
            paint.setColor(color);
            paint.setStyle(Paint.Style.FILL);
            paint.setTextAlign(Paint.Align.CENTER);
            paint.setTypeface(Typeface.DEFAULT_BOLD);
            paint.setTextSize(size);
            if (paint.measureText(s) > 194) paint.setTextSize(size * 194 / paint.measureText(s));
            c.drawText(s, x, y - (paint.ascent() + paint.descent()) / 2, paint);
        }

        boolean matches(int i) {
            return i >= 0 && live != null && saved[i] != null && saved[i].matches(live)
                    && saved[i].comfortMatches(live,mask);
        }

        private final Path heat=new Path();
        private void waves(Canvas c,float x,float y,int gap,int level,int color) {
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(2.2f);
            paint.setStrokeCap(Paint.Cap.ROUND);
            for(int i=-1;i<=1;i++) {
                heat.reset();
                paint.setColor(i+1<level?color:inactive());
                float a=x+i*gap;
                heat.moveTo(a,y+6);
                heat.cubicTo(a+3,y+1,a-3,y-1,a,y-6);
                c.drawPath(heat,paint);
            }
            paint.setStrokeCap(Paint.Cap.BUTT);
        }

        private int inactive() { return light?0xff95a9bc:0xff71869b; }

        private final Path seatShape=new Path();
        private void seat(Canvas c,float x,int value,int warm,int cool,boolean driver) {
            int color=value==ClimatePreset.NONE ? (light?0xffcad6e2:0xff395574)
                    : value==0 ? inactive() : value>0 ? warm : cool;
            String name="ic_cockpit_seat_"+(value<0 && value!=ClimatePreset.NONE?"wind_":"heat_")
                    +(driver?"left_":"right_")+(value==ClimatePreset.NONE?0:Math.abs(value));
            if(stockIcon(c,name,x-8,36,40,color)) return;
            c.save();
            c.translate(x,36);
            paint.setColor(color);
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(2);
            paint.setStrokeJoin(Paint.Join.ROUND);
            seatShape.reset();
            seatShape.moveTo(-16,-6);
            seatShape.lineTo(-13,5);
            seatShape.quadTo(-12,9,-8,9);
            seatShape.lineTo(8,9);
            seatShape.quadTo(13,9,13,13);
            seatShape.lineTo(-9,13);
            seatShape.quadTo(-16,13,-18,6);
            seatShape.lineTo(-21,-5);
            seatShape.quadTo(-22,-9,-19,-9);
            seatShape.quadTo(-17,-9,-16,-6);
            c.drawPath(seatShape,paint);
            c.drawRoundRect(-22,-16,-17,-12,1.5f,1.5f,paint);
            paint.setStrokeJoin(Paint.Join.MITER);
            c.translate(1,-3);
            if(value==ClimatePreset.NONE) {
                c.restore();
                return;
            }
            if(value<0) {
                paint.setStyle(Paint.Style.FILL);
                c.scale(.59f,.59f);
                c.drawCircle(0,0,3,paint);
                for(int i=0;i<3;i++){
                    paint.setColor(i < -value ? cool : inactive());
                    c.drawPath(blade,paint);
                    c.rotate(120);
                }
            } else if(value>0) waves(c,0,0,6,value,warm);
            c.restore();
        }

        private void circulation(Canvas c,float x,int mode,int color) {
            if(mode!=2 && stockIcon(c,mode==0?"ic_cockpit_cycle_out":"ic_cockpit_cycle_in",x,36,34,color)) return;
            paint.setColor(color);
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(2.6f);
            paint.setStrokeCap(Paint.Cap.ROUND);
            if(mode==2) {
                for(int i=0;i<6;i++) c.drawArc(x-10,26,x+10,46,-35+i*50,26,false,paint);
            } else c.drawArc(x-10,26,x+10,46,-35,276,false,paint);
            c.drawLine(x-5,27,x-11,26,paint);
            c.drawLine(x-5,27,x-6,33,paint);
            paint.setStrokeCap(Paint.Cap.BUTT);
        }

        private void drawExtras(Canvas c,ClimatePreset p,int warm,int cool) {
            boolean seats=(p.mask&3)!=0;
            int cabin=Integer.bitCount(p.mask&12);
            float x=106-(seats?46:0)-cabin*21;
            if(seats) {
                // Keep both positions fixed even when only one seat is remembered.
                seat(c,x+26,p.driver,warm,cool,true);
                seat(c,x+70,p.passenger,warm,cool,false);
                x+=92;
                if(cabin>0) {
                    paint.setColor(inactive());
                    paint.setStrokeWidth(1);
                    c.drawLine(x,22,x,50,paint);
                }
            }
            if(p.loop!=ClimatePreset.NONE) {
                circulation(c,x+21,p.loop,p.loop==0?inactive():warm);
                x+=42;
            }
            if(p.rear!=ClimatePreset.NONE) {
                int color=p.rear==0?inactive():warm;
                if(stockIcon(c,"icon_rear_defrost_normal",x+21,36,38,color)) return;
                paint.setColor(color);
                paint.setStyle(Paint.Style.STROKE);
                paint.setStrokeWidth(2);
                c.drawRoundRect(x+6,27,x+36,46,4,4,paint);
                waves(c,x+21,36,7,3,color);
            }
        }

        private int style = -1;
        private Shader fill, rim;

        private void drawPanel(Canvas canvas, boolean now, boolean active) {
            int state = active ? 2 : now ? 1 : 0;
            if (style != state) {
                style = state;
                int[] colors;
                if (light) {
                    colors = active ? new int[]{0xffffdfb3, 0xfffff4e6, 0xffffebcf}
                            : now ? new int[]{0xffccefff, 0xfff5fcff, 0xffd8f4ff}
                            : new int[]{0xfff8fcff, 0xffffffff, 0xffe5effb};
                } else {
                    colors = active ? new int[]{0xff754a23, 0xff32251b, 0xff51351d}
                            : now ? new int[]{0xff003653, 0xff001526, 0xff003652}
                            : new int[]{0xff123153, 0xff0a1d32, 0xff0f2946};
                }
                fill = new LinearGradient(0,0,0,252,colors,null,Shader.TileMode.CLAMP);
                int edge = light ? 0xffaac6e2 : 0xff31689e;
                rim = new LinearGradient(0,0,0,252,new int[]{
                        light ? 0xffc6e0fa : 0xff609ddd, edge, light ? 0xffd5e3ef : 0xff1b3e61, edge},
                        new float[]{0,.08f,.55f,1},Shader.TileMode.CLAMP);
            }
            paint.setStyle(Paint.Style.FILL);
            paint.setAlpha(255);
            paint.setShader(fill);
            canvas.drawPath(outline, paint);
            paint.setShader(null);
            paint.setStyle(Paint.Style.STROKE);
            if (!light) {
                // Layer translucent strokes inside the curved edge for a soft inset glow.
                canvas.save();
                canvas.clipPath(outline);
                for (int width = 36; width >= 6; width -= 6) {
                    paint.setStrokeWidth(width);
                    paint.setColor(active ? 0x0cffa532 : now ? 0x0c00cfff : 0x084988cf);
                    canvas.drawPath(outline, paint);
                }
                canvas.restore();
            }
            paint.setStrokeWidth(active || now ? 3.4f : 1.4f);
            if (active || now) paint.setColor(active ? (light ? 0xffff8c18 : 0xffffa800)
                    : (light ? 0xff0097c7 : 0xff00e4ff));
            else { paint.setAlpha(255); paint.setShader(rim); }
            canvas.drawPath(outline,paint);
            paint.setShader(null);
        }

        @Override protected void onDraw(Canvas c) {
            int current = next();
            boolean now = index == current;
            ClimatePreset p = now ? live : saved[index];
            boolean active = matches(index);
            if (active && matches(selected)) active = index == selected;
            else if (active) for (int i = 0; i < index; i++) if (matches(i)) active = false;
            int fg = light ? 0xff173350 : 0xfff4f9ff;
            int orange = light ? 0xffad4900 : 0xffffaa00;
            int blue = light ? 0xff00699e : 0xff00e4ff;
            c.scale(getWidth()/212f, getHeight()/252f);
            drawPanel(c, now, active);
            if (holding && SystemClock.uptimeMillis()-start >= HOLD_DELAY) {
                progress.reset();
                measure.getSegment(0, measure.getLength() * Math.min(1f,
                        (SystemClock.uptimeMillis()-start-HOLD_DELAY)/(float)(SAVE_DELAY-HOLD_DELAY)), progress, true);
                paint.setStyle(Paint.Style.STROKE);
                paint.setStrokeCap(Paint.Cap.ROUND);
                paint.setColor(0xffff9228);
                paint.setStrokeWidth(7);
                c.drawPath(progress, paint);
                paint.setStrokeCap(Paint.Cap.BUTT);
                postInvalidateOnAnimation();
            }
            if (note != null || now) text(c, note != null ? note : "Сейчас",106,32,26,note != null ? orange : blue);
            if (current >= 0 && index == current + 1 && live != null) {
                paint.setColor(blue);
                paint.setStrokeWidth(5);
                paint.setStrokeCap(Paint.Cap.ROUND);
                c.drawLine(81,70,131,70,paint);
                c.drawLine(81,70,97,54,paint);
                c.drawLine(81,70,97,86,paint);
                paint.setStrokeCap(Paint.Cap.BUTT);
                text(c,"Удерживайте",106,121,24,fg);
                text(c,"2 секунды,",106,153,24,fg);
                text(c,"чтобы сохранить",106,186,21,light ? 0xff466787 : 0xffafcae3);
                return;
            }
            if (p == null) {
                paint.setColor(light ? 0xff829cb7 : 0xff718da9);
                paint.setStrokeWidth(9);
                paint.setStrokeCap(Paint.Cap.ROUND);
                c.drawLine(87,126,125,126,paint);
                if (!now) c.drawLine(106,107,106,145,paint);
                paint.setStrokeCap(Paint.Cap.BUTT);
                if (now) text(c,"Нет данных",106,185,23,fg);
                return;
            }
            String temp = p.temperature == (int)p.temperature ? Integer.toString((int)p.temperature)
                    : Float.toString(p.temperature).replace('.', ',');
            // Keep the temperature baseline aligned across old and new presets.
            boolean iconRow=false;
            for (ClimatePreset preset:saved) {
                if (preset!=null && (preset.mask&mask)!=0) iconRow=true;
            }
            if (!now && note==null && (p.mask&mask)!=0) {
                c.save();
                c.translate(0,-10);
                drawExtras(c,p.filter(mask),orange,blue);
                c.restore();
            }
            int offset=iconRow ? 2 : now ? 0 : -10;
            c.translate(0,offset);
            String degrees = temp + "°";
            text(c,degrees,106,104,iconRow ? 76 : 86,active ? orange : fg);
            if (p.auto()) {
                // Use the fitted temperature size, including half-degree readings.
                paint.getTextBounds(degrees, 0, degrees.length(), glyphs);
                float bottom = 104 - (paint.ascent() + paint.descent()) / 2 + glyphs.bottom;
                float center = (bottom + box.bottom - offset) / 2;
                paint.setTextSize(29);
                paint.setColor(fg);
                paint.getTextBounds("AUTO", 0, 4, glyphs);
                c.drawText("AUTO", 106, center - glyphs.exactCenterY(), paint);
            } else {
                text(c,p.label(),106,161,23,fg);
                paint.setColor(fg);
                c.save();
                c.translate(33,207);
                c.drawCircle(0,0,3,paint);
                for (int i=0;i<4;i++) {
                    c.drawPath(blade,paint);
                    c.rotate(90);
                }
                c.restore();
                text(c,""+p.speed,66,207,31,fg);
                paint.setStrokeWidth(1.5f);
                c.drawLine(94,191,94,223,paint);
                text(c,p.ac?"A/C вкл":"A/C выкл",149,207,20,fg);
            }
        }
    }
}
