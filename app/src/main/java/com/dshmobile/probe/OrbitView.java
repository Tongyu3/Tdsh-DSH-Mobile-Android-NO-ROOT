package com.dshmobile.probe;

import android.content.Context;
import android.graphics.*;
import android.graphics.drawable.Drawable;
import android.view.View;

import android.view.Choreographer;
import android.os.PowerManager;
final class OrbitView extends View implements Choreographer.FrameCallback {
    private final Choreographer clock = Choreographer.getInstance();
    private final PowerManager power;
    private boolean scheduled, visible, mono;
    private long last, powerCheck;
    private float time;
    private boolean saving;
    private final Rect clip = new Rect();
    private final android.view.ViewTreeObserver.OnScrollChangedListener observer = this::sync;

    void setReveal(int y) {
        float fraction = Math.min(1f,y / Math.max(1f,getHeight()*.42f));
        setAlpha(1-fraction*fraction*(3-2*fraction));
        sync();
    }

    @Override protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        getViewTreeObserver().addOnScrollChangedListener(observer);
        sync();
    }

    @Override protected void onDetachedFromWindow() {
        getViewTreeObserver().removeOnScrollChangedListener(observer);
        visible = false;
        sync();
        super.onDetachedFromWindow();
    }

    @Override public void onVisibilityAggregated(boolean shown) {
        super.onVisibilityAggregated(shown);
        visible = shown;
        sync();
    }

    @Override public void onWindowFocusChanged(boolean focused) {
        super.onWindowFocusChanged(focused);
        sync();
    }

    private void sync() {
        boolean run = visible && hasWindowFocus() && isAttachedToWindow() && getAlpha()>0 && getLocalVisibleRect(clip);
        if (run == scheduled) return;
        scheduled = run;
        last = 0;
        if (run) clock.postFrameCallback(this);
        else clock.removeFrameCallback(this);
    }

    @Override public void doFrame(long now) {
        if (!scheduled) return;
        if (now >= powerCheck) {
            saving = power != null && power.isPowerSaveMode();
            powerCheck = now + 1000000000L;
        }
        if (last != 0) time += Math.min(.15f,(now-last)*1e-9f);
        last = now;
        invalidate();
        if (saving) clock.postFrameCallbackDelayed(this,90);
        else clock.postFrameCallback(this);
    }

    void refreshPalette() {
        boolean next = TdshSplashView.isMonoStyle(getContext());
        if (mono != next) {
            mono = next;
            buildArt();
            invalidate();
        }
    }
    private static Typeface brand;
    private final Paint pen = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.DITHER_FLAG);
    private final Paint title;
    private final Drawable whale;
    private final boolean light, waves;
    private final int ink;
    private final Path sky = new Path();
    private final float[] stars = new float[72];
    private final float[] dots = new float[12 * 49 * 2];
    private Shader rim, mist, dust;
    private float width;

    private static Paint titlePaint(Context c) {
        if (brand == null) brand = Typeface.createFromAsset(c.getAssets(), "fonts/michroma_regular.ttf");
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.SUBPIXEL_TEXT_FLAG);
        p.setTypeface(brand);
        p.setTextAlign(Paint.Align.CENTER);
        p.setLetterSpacing(.18f);
        p.setTextSize(24.5f);
        return p;
    }

    public OrbitView(Context c) { this(c,Ui.isLight(),false); }

    OrbitView(Context c, boolean light, boolean waves) {
        super(c);
        this.light = light;
        this.waves = waves;
        power = c.getSystemService(PowerManager.class);
        mono = TdshSplashView.isMonoStyle(c);
        ink = light ? 0xff151619 : 0xfff3f4f8;
        title = titlePaint(c);
        title.setColor(ink);
        whale = c.getDrawable(R.drawable.ic_whale_mark).mutate();
        whale.setTint(ink);
        whale.setBounds(-7, -5, 7, 5);
        setContentDescription(BuildConfig.APP_BRAND);
    }

    @Override protected void onSizeChanged(int w, int h, int oldW, int oldH) {
        buildArt();
        sync();
    }

    private void buildArt() {
        width = 360;
        int blue = mono ? ink : light ? 0xff5d7087 : 0xff8bb3de;
        int gold = mono ? ink : light ? 0xff90765c : 0xffc9a682;
        rim = new LinearGradient(0,0,width,0,
                new int[]{Ui.tint(blue,0),blue,ink,gold,Ui.tint(gold,0)},null,Shader.TileMode.CLAMP);
        mist = new RadialGradient(180,60,150,Ui.tint(blue,light ? 28 : 48),
                Ui.tint(blue,0),Shader.TileMode.CLAMP);
        dust = new LinearGradient(0,0,width,0,
                new int[]{Ui.tint(ink,0),Ui.tint(blue,108),Ui.tint(ink,120),Ui.tint(gold,91),Ui.tint(ink,0)},
                null,Shader.TileMode.CLAMP);
        sky.reset();
        sky.moveTo(0,91);
        sky.quadTo(180,-11,360,91);
        sky.lineTo(360,0);
        sky.lineTo(0,0);
        sky.close();
        java.util.Random seed = new java.util.Random(73);
        for (int i=0; i<stars.length; i+=2) {
            stars[i] = seed.nextFloat()*width;
            stars[i+1] = seed.nextFloat()*70;
        }
        for (int i=0; i<dots.length; i+=2) {
            int row = i/98;
            float x = (i/2%49)*7.5f;
            dots[i] = x;
            dots[i+1] = (float)(12 + row*4.3 + 8*Math.sin(.037*x + row*.25)
                    + 4*Math.sin(.073*x - row*.18));
        }
    }

    @Override protected void onDraw(Canvas c) {
        float scale = Math.min(getWidth()/width, getHeight()/(waves ? 244f : 151f));
        c.save();
        c.translate((getWidth()-width*scale)*.5f,0);
        c.scale(scale,scale);
        float breath = (float)Math.sin(time*.92);
        pen.setShader(mist);
        pen.setStyle(Paint.Style.FILL);
        pen.setColor(Color.WHITE);
        pen.setAlpha(202+(int)(45*breath));
        c.drawPath(sky,pen);
        pen.setShader(null);
        pen.setColor(Ui.tint(ink,72));
        pen.setStrokeWidth(1);
        c.save();
        c.clipPath(sky);
        for (int i=0;i<stars.length;i+=2) {
            pen.setAlpha(79+(int)(39*Math.sin(i*7+time*1.25)));
            c.drawPoint(stars[i]+(float)Math.sin(time*.29+i)*3,stars[i+1]+(float)Math.cos(time*.37+i)*2,pen);
        }
        c.restore();
        pen.setStyle(Paint.Style.STROKE);
        pen.setShader(rim);
        pen.setAlpha(38+(int)(16*breath));
        pen.setStrokeWidth(4);
        c.drawArc(-160,40,520,720,235,70,false,pen);
        pen.setAlpha(210+(int)(28*breath));
        pen.setStrokeWidth(.9f);
        c.drawArc(-160,40,520,720,235,70,false,pen);
        pen.setShader(null);
        pen.setColor(ink);
        c.save();
        c.translate(180,82+breath*1.1f);
        c.scale(.89f,.89f);
        pen.setStrokeCap(Paint.Cap.ROUND);
        pen.setStrokeWidth(2.25f);
        c.drawLine(-17,-18,13,-18,pen);
        c.drawLine(-2,-18,-2,18,pen);
        pen.setStrokeWidth(1.55f);
        c.translate(-2,4);
        c.rotate(-14);
        c.drawArc(-25,-10,25,10,41,247,false,pen);
        pen.setStyle(Paint.Style.FILL);
        double angle = .47 + .13*Math.sin(time*1.2);
        c.drawCircle((float)Math.cos(angle)*25,(float)Math.sin(angle)*10,1.45f,pen);
        c.rotate(14);
        c.translate(22,-11+breath*.8f);
        c.scale(-1,1);
        whale.draw(c);
        c.restore();
        c.drawText(Env.IS_SU ? "TDSH—su" : "TDSH",180,135,title);
        if (waves) {
            c.translate(0,161);
            pen.setShader(dust);
            pen.setStrokeWidth(1.35f);
            for (int row=0;row<12;row++) {
                c.save();
                c.translate(0,(float)Math.sin(time*1.05+row*.32)*2.6f);
                c.drawPoints(dots,row*98,98,pen);
                c.restore();
            }
            pen.setShader(null);
        }
        c.restore();
    }

}
