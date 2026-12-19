package ru.q05local.stockcard;

import android.content.*;
import android.graphics.*;
import android.os.*;
import android.view.View;
import android.widget.Toast;
import java.util.Locale;

final class EnergyCard extends View {
    private static final int DATA=0, MISSING=1, OPEN=2, WAIT=3, STALE=4, UNSUPPORTED=5;
    private static final String DASH="—";
    private final Paint p=new Paint(Paint.ANTI_ALIAS_FLAG);
    private final int ink,muted,edge,green,base;
    private final boolean dark, preview;
    private final Rect visible = new Rect();
    private final Handler main = new Handler(Looper.getMainLooper());
    private final Runnable tick = this::refresh;
    private int state=WAIT, generation;
    private long waitUntil;
    private Bundle data;
    private double cabin=Double.NaN, kw=Double.NaN;
    private boolean busy;
    private final VehicleReading vehicle = new VehicleReading();

    EnergyCard(Context context, boolean preview) {
        super(context);
        this.preview=preview;
        dark=!WidgetTheme.isLight(context);
        ink=dark?0xfff6fbff:0xff102944;
        muted=dark?0xffb3c9df:0xff405e78;
        edge=dark?0xff39546d:0xffbdd1e3;
        green=dark?0xff50ebbf:0xff007963;
        base=dark?0xff112338:0xfff3f9ff;
        setContentDescription("Энергия");
        if (!preview) setOnClickListener(v -> open());
    }

    private void open() {
        try {
            Intent intent = state==MISSING
                    ? new Intent(Intent.ACTION_VIEW, android.net.Uri.parse("https://q05.kapitanapp.ru/#download"))
                    : getContext().getPackageManager().getLaunchIntentForPackage(EnergySource.PACKAGE);
            if (intent == null) throw new ActivityNotFoundException();
            getContext().startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        } catch (ActivityNotFoundException | SecurityException e) {
            Toast.makeText(getContext(),state==MISSING?"Откройте q05.kapitanapp.ru в браузере":
                    "Не удалось открыть Энергию",Toast.LENGTH_LONG).show();
        }
    }

    @Override protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        waitUntil=SystemClock.elapsedRealtime()+30000;
        post(tick);
    }

    @Override protected void onDetachedFromWindow() {
        generation++;
        vehicle.reset();
        busy=false;
        removeCallbacks(tick);
        super.onDetachedFromWindow();
    }

    private void refresh() {
        if (!isAttachedToWindow()) return;
        if (!preview) postDelayed(tick,1000);
        if (!preview && (!isShown() || !getGlobalVisibleRect(visible))) return;
        if (data!=null && SystemClock.elapsedRealtime()-data.getLong("sample")>15000) show(STALE,null);
        if (busy) return;
        Context c=getContext();
        try {
            c.getPackageManager().getApplicationInfo(EnergySource.PACKAGE,0);
        } catch (android.content.pm.PackageManager.NameNotFoundException e) {
            show(MISSING,null);
            return;
        }
        int token=++generation;
        busy=true;
        try {
            c.sendOrderedBroadcast(new Intent(EnergySource.ACTION).setPackage(EnergySource.PACKAGE),
                    null,android.app.BroadcastOptions.makeBasic().setShareIdentityEnabled(true).toBundle(),
                    new BroadcastReceiver() {
                @Override public void onReceive(Context context,Intent intent) {
                    if (token!=generation) return;
                    busy=false;
                    Bundle b=getResultExtras(false);
                    if (getResultCode()==1 && b!=null && b.containsKey("soc")) {
                        show(DATA,b);
                        long reading = vehicle.begin(SystemClock.elapsedRealtime());
                        if (reading == 0) return;
                        CabinTemperature.requestEnergy(c, main, (inside,power,temp,health) -> {
                            if (!vehicle.finish(reading, SystemClock.elapsedRealtime(), temp, health)) return;
                            cabin=inside;
                            kw=power;
                            invalidate();
                        });
                    } else if (getResultCode()==2) show(UNSUPPORTED,null);
                    else if (data==null && (!preview && SystemClock.elapsedRealtime()<waitUntil)) show(WAIT,null);
                    else if (data==null) show(getResultCode()==3?STALE:OPEN,null);
                }
            },main,0,null,null);
        } catch (RuntimeException e) { busy=false; show(OPEN,null); }
    }

    private void show(int next,Bundle b) {
        state=next;
        data=b;
        if (b==null) { vehicle.reset(); cabin=kw=Double.NaN; }
        invalidate();
    }

    private String number(String key,double lo,double hi) {
        double v=data.getDouble(key,Double.NaN);
        return v>=lo && v<=hi?Long.toString(Math.round(v)):DASH;
    }

    private static String temperature(double v) {
        return v>=-60 && v<=100 ? decimal(v)+"°C" : DASH;
    }

    private static String decimal(double v) {
        return String.format(Locale.ROOT,"%.1f",v).replace('.',',').replace('-', '−');
    }

    private String degrees(String key, double fallback) {
        String text = data.getString(key);
        return text == null || text.isBlank() || DASH.equals(text) ? temperature(fallback) : text+"°C";
    }

    static String duration(long ms) {
        long minutes=ms/60000;
        if (minutes>=1440) return minutes/1440+" дн.";
        if (minutes>=60) return minutes/60+" ч";
        return minutes+" мин";
    }

    void pen(int color,float width){
        p.setStyle(width==0?Paint.Style.FILL:Paint.Style.STROKE);
        p.setStrokeWidth(width);p.setColor(color);
        p.setStrokeCap(Paint.Cap.ROUND);p.setStrokeJoin(Paint.Join.ROUND);
    }
    void label(Canvas c,String s,float x,float y,float size,int color,int weight,Paint.Align a,float limit){
        pen(color,0);p.setTextAlign(a);
        p.setTypeface(Typeface.create(Typeface.DEFAULT,weight,false));
        p.setTextSize(size);
        if(p.measureText(s)>limit)p.setTextSize(size*limit/p.measureText(s));
        c.drawText(s,x,y-(p.descent()+p.ascent())/2,p);
    }
    void left(Canvas c,String s,int x,int y,int size,int color,int weight,int limit){
        label(c,s,x,y,size,color,weight,Paint.Align.LEFT,limit);
    }
    void mid(Canvas c,String s,int y,int size,int color,int weight){
        label(c,s,341,y,size,color,weight,Paint.Align.CENTER,630);
    }
    void right(Canvas c,String s,int y,int size,int color,int weight,int limit){
        label(c,s,654,y,size,color,weight,Paint.Align.RIGHT,limit);
    }
    static int chargeColor(double pct) {
        return pct>40 ? 0xff65d586 : pct>20 ? 0xffffd166 : 0xffff6b6b;
    }

    void battery(Canvas c,int x,int y,double pct,int color){
        boolean heating=data!=null && data.getBoolean("heating");
        boolean charging=data!=null && data.getBoolean("plugged",data.containsKey("charging"));
        c.save();c.translate(x,y);c.scale(2.35f,2.35f);c.translate(-1,-9);
        pen(color,3);c.drawRoundRect(3,10,33,30,3,3,p);
        c.drawLine(37,16,37,24,p);
        if (pct>0) {
            c.save();c.clipRect(6,13,6+24*(float)pct/100,27);
            pen(color,0);c.drawRoundRect(6,13,30,27,1,1,p);c.restore();
        }
        if (heating) {
            Path waves=new Path();
            for(int i=0;i<3;i++){
                int dx=charging?8+4*i:12+6*i;
                waves.moveTo(dx,26);waves.cubicTo(dx+4,21,dx-4,19,dx,14);
            }
            pen(0xff512409,charging?3:4);c.drawPath(waves,p);
            pen(0xffffb454,charging?1.8f:2.6f);c.drawPath(waves,p);
        }
        if(charging) {
            if(heating)c.translate(6,0);
            Path bolt=new Path();
            bolt.moveTo(20,12);bolt.lineTo(13.5f,21);bolt.lineTo(18,21);
            bolt.lineTo(16.5f,28);bolt.lineTo(23,18);bolt.lineTo(18.5f,18);bolt.close();
            pen(base,2.5f);c.drawPath(bolt,p);pen(ink,0);c.drawPath(bolt,p);
        }
        c.restore();
    }

    void metricIcons(Canvas c){
        pen(muted,2.6f);
        Path bolt=new Path();
        bolt.moveTo(41,143);bolt.lineTo(28,156);bolt.lineTo(36,156);
        bolt.lineTo(33,166);bolt.lineTo(47,152);bolt.lineTo(39,152);bolt.close();
        c.drawPath(bolt,p);
        c.drawLine(227,164,233,144,p);c.drawLine(249,164,243,144,p);
        c.drawLine(238,144,238,150,p);c.drawLine(238,157,238,164,p);
    }
    void plug(Canvas c,int color){
        pen(color,3);
        c.drawLine(36,274,36,283,p);c.drawLine(48,274,48,283,p);
        Path q=new Path();q.moveTo(30,283);q.lineTo(54,283);q.lineTo(54,289);
        q.cubicTo(54,305,30,305,30,289);q.close();c.drawPath(q,p);
        c.drawLine(42,301,42,307,p);
    }
    void route(Canvas c) {
        pen(ink,3);
        Path path=new Path();
        path.moveTo(291,87); path.lineTo(315,87);path.cubicTo(327,87,327,72,315,72);
        path.lineTo(306,72);path.cubicTo(295,72,295,57,306,57);path.lineTo(309,57);
        c.drawPath(path,p);
        for(int i=0;i<2;i++){
            c.save();c.translate(i==0?283:319,i==0?74:42);
            pen(ink,0);c.drawCircle(0,0,8,p);
            path.reset();path.moveTo(-7,4);path.lineTo(0,15);path.lineTo(7,4);path.close();c.drawPath(path,p);
            pen(base,0);c.drawCircle(0,0,3.3f,p);c.restore();
        }
    }
    void value(Canvas c,String n,String unit,int x,int w,int color){
        pen(color,0);p.setTypeface(Typeface.create(Typeface.DEFAULT,700,false));p.setTextSize(43);
        float num=p.measureText(n);p.setTextSize(25);
        float scale=Math.min(1f,w/(num+7+p.measureText(unit)));
        label(c,n,x,198,43*scale,color,700,Paint.Align.LEFT,w);
        if(!n.equals("—"))label(c,unit,x+(num+7)*scale,202,25*scale,color,600,Paint.Align.LEFT,w);
    }
    protected void onDraw(Canvas c){
        c.scale(getWidth()/682f,getHeight()/330f);
        pen(base,0);
        p.setShader(new LinearGradient(0,0,520,380,dark?0xff1a344f:0xffffffff,base,Shader.TileMode.CLAMP));
        c.drawRoundRect(1,1,681,329,24,24,p);p.setShader(null);
        pen(edge,1.5f);c.drawRoundRect(1,1,681,329,24,24,p);
        if(state!=DATA){empty(c);return;}
        double soc=data.getDouble("soc");
        int pct=(int)Math.round(soc);
        long epoch=data.getLong("epoch"), last=data.getLong("last");
        boolean charging=data.containsKey("charging");
        boolean finished=!charging && last>0 && epoch-last<60000;
        String since=charging?"Идёт зарядка":finished?"Зарядка завершена":
                last>0?duration(epoch-last)+" без подзарядки":"Нет истории зарядок";
        String distance=charging?duration(epoch-data.getLong("charging")):
                finished?"Только что":data.getString("distance",DASH);
        String range=number("range",0,5000);
        boolean fresh = vehicle.fresh(SystemClock.elapsedRealtime());
        double batteryTemp = fresh && Double.isFinite(vehicle.battery)
                ? vehicle.battery : data.getDouble("temp",Double.NaN);
        if (data.containsKey("liveTemp")) batteryTemp = data.getDouble("liveTemp");
        double soh=fresh && Double.isFinite(vehicle.health)?vehicle.health:data.getDouble("soh",Double.NaN);
        String health=soh>=0 && soh<=100 ? decimal(soh)+" % SOH" : DASH;
        String power=data.getString("power",DASH);
        if (data.containsKey("livePower")) power=decimal(data.getDouble("livePower"));
        else if (DASH.equals(power) || power.isBlank()) power=fresh && Double.isFinite(kw) && kw!=0 ? decimal(kw) : DASH;
        String rate=data.getString("consumption", DASH);
        battery(c,21,37,soc,chargeColor(soc));
        left(c,pct+"%",120,65,49,ink,740,141);
        route(c);
        label(c,"Запас хода",408,40,21,muted,500,Paint.Align.CENTER,147);
        label(c,range.equals("—")?"—":range+" км",408,81,40,ink,700,Paint.Align.CENTER,147);
        pen(edge,1.5f);c.drawLine(493,30,493,100,p);
        label(c,"Здоровье АКБ",577,40,21,muted,500,Paint.Align.CENTER,151);
        label(c,health,577,81,31,ink,700,Paint.Align.CENTER,151);
        pen(edge,1.5f);
        c.drawLine(28,124,654,124,p);c.drawLine(28,250,654,250,p);
        c.drawLine(214,148,214,226,p);c.drawLine(438,148,438,226,p);
        metricIcons(c);
        left(c,"Мощность",55,154,23,muted,500,144);
        value(c,power,"кВт",27,172,power.startsWith("−")?green:ink);
        left(c,data.getBoolean("dailyRate")?"За день":"За поездку",258,154,23,muted,500,165);
        value(c,rate,"кВт·ч/100 км",225,201,ink);
        left(c,"Батарея",452,162,22,muted,500,89);right(c,degrees("battery",batteryTemp),162,28,ink,650,108);
        left(c,"Салон",452,211,22,muted,500,89);right(c,degrees("inside",cabin),211,28,ink,650,108);
        plug(c,green);
        left(c,since,72,289,27,ink,600,326);
        if (charging || finished) right(c,distance,289,25,green,600,186);
        else {
            pen(green,2.5f);
            c.drawLine(413,279,413,301,p);
            c.drawRect(413,279,431,291,p);
            pen(green,0);
            for (int i=0;i<3;i++) {
                int y=279+6*(i%2);
                c.drawRect(413+6*i,y,419+6*i,y+6,p);
            }
            left(c,data.getBoolean("dailyKm")?"За день":"Пробег",441,289,23,green,550,79);
            right(c,distance.equals("—")?"—":distance+" км",289,30,ink,700,129);
        }
    }
    void empty(Canvas c){
        int k=state-1;
        String[] titles={"Энергия","Нет связи с Энергией","Получаем данные…","Нет свежих данных","Нет доступа к показаниям"};
        String[] desc={"Выберите версию для своей комплектации","Откройте приложение или проверьте его галочку в LSPosed","Ждём показаний от автомобиля","Проверьте сбор данных в Энергии","Не найдены поля заряда в Энергии"};
        String[] actions={"Установить Энергию","Открыть Энергию","","Открыть Энергию","Открыть Энергию"};
        if(k==2){
            pen(edge,5);c.drawCircle(341,99,27,p);pen(green,5);c.drawArc(314,72,368,126,-90,238,false,p);
        } else battery(c,300,42,0,muted);
        mid(c,titles[k],k==2?179:129,32,ink,700);
        mid(c,desc[k],k==2?224:177,22,muted,450);
        if(k!=2){
            pen(dark?0xff235789:0xffd6eaff,0);c.drawRoundRect(177,218,505,288,35,35,p);
            mid(c,actions[k],253,24,dark?ink:0xff064d8d,600);
        }
    }
}
