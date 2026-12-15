package com.dshmobile.probe;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.res.Configuration;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.PorterDuff;
import android.graphics.PorterDuffColorFilter;
import android.graphics.RadialGradient;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.os.Handler;
import android.os.Looper;
import android.os.PowerManager;
import android.os.SystemClock;
import android.util.AttributeSet;
import android.view.Choreographer;
import android.view.View;

/** Tdsh 正式版开屏与设置预览共用同一条时间轴。 */
public class TdshSplashView extends View implements Choreographer.FrameCallback {
    public static final String STYLE_COSMIC = "cosmic";
    public static final String STYLE_MONO = "mono";
    private static final String PREFS = "dsh_splash";

    public static boolean isMonoStyle(Context c) {
        return STYLE_MONO.equals(c.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .getString("style", STYLE_COSMIC));
    }

    public static void setMonoStyle(Context c, boolean mono) {
        c.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
                .putString("style", mono ? STYLE_MONO : STYLE_COSMIC).apply();
    }

    static String styleLabel(boolean mono) {
        return mono ? "黑白简约" : "宇宙色彩（默认）";
    }

    private static final int ROWS = 18, SAMPLES = 56;
    private static final long COLLAPSE_MS = 420;
    private static final float FLOOR_MS = 6500f;
    private static final Shader.TileMode CLAMP = Shader.TileMode.CLAMP;
    private static final float[] WIDTHS = {8f, 3.2f, 1.15f};
    private static final float[] GLOW = {.09f, .23f, .85f};
    private static final String[] LABELS = new String[101];
    private static final String[] SUFFIX = new String[101];
    static {
        for (int i = 0; i <= 100; i++) {
            String stage = i < 16 ? "准备运行环境" : i < 34 ? "挂载容器" : i < 50 ? "连接运行时"
                    : i < 70 ? "启动服务" : i < 89 ? "编译页面" : i < 100 ? "即将完成" : "已就绪";
            SUFFIX[i] = "  ·  " + i + "%";
            LABELS[i] = stage + SUFFIX[i];
        }
    }

    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG | Paint.DITHER_FLAG);
    private final Paint text = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.SUBPIXEL_TEXT_FLAG);
    private final Paint statusMeasure = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.SUBPIXEL_TEXT_FLAG);
    private final Paint sky = new Paint(Paint.DITHER_FLAG);
    private final RectF planet = new RectF(-115, 240, 475, 830);
    private final RectF orbit = new RectF(-28, -10, 28, 10);
    private final RectF whale = new RectF(-9, -6.75f, 9, 6.75f);
    private final float[] stars = new float[45 * 4];
    private final float[] points = new float[SAMPLES * 2];
    private final float[] lines = new float[(SAMPLES - 1) * 4];
    private final Bitmap whaleBmpDark, whaleBmpLight;
    private Shader haze, blueMist, goldMist, paperShadow, rim, dust, bar, spark;
    private boolean mono, lightMode, paper;
    private int ink;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final Runnable finish = this::finishCollapse;
    private final Choreographer clock = Choreographer.getInstance();
    private long startAt, startNs, lastFrame, collapseNs;
    private boolean stopped, powerSave, listening;
    private final BroadcastReceiver powerChanges = new BroadcastReceiver() {
        @Override public void onReceive(Context context, Intent intent) {
            powerSave = HighFps.isPowerSave(context);
        }
    };
    private Runnable completion;
    private volatile float progress;
    private volatile String status;

    private final Typeface tfTitle, tfSub;

    private static Typeface loadFont(Context c, String path) {
        try {
            return Typeface.createFromAsset(c.getAssets(), path);
        } catch (RuntimeException e) {
            return Typeface.SANS_SERIF;
        }
    }

    public TdshSplashView(Context c) { this(c, null); }

    public TdshSplashView(Context c, AttributeSet attrs) {
        super(c, attrs);
        tfTitle = loadFont(c, "fonts/michroma_regular.ttf");
        tfSub = loadFont(c, "fonts/jost_light.ttf");
        statusMeasure.setTypeface(tfSub);
        text.setTypeface(tfSub);
        setClickable(true);
        paint.setStrokeCap(Paint.Cap.ROUND);
        paint.setStrokeJoin(Paint.Join.ROUND);
        statusMeasure.setTextSize(11);
        statusMeasure.setLetterSpacing(.04f);
        text.setTextAlign(Paint.Align.CENTER);
        // 预览与设备共用固定的 32 位伪随机序列。
        int seed = 73;
        for (int i = 0; i < stars.length; i++) {
            seed = seed * 1664525 + 1013904223;
            stars[i] = (seed >>> 8) / 16777216f;
        }
        BitmapFactory.Options opts = new BitmapFactory.Options();
        opts.inSampleSize = 2;
        whaleBmpDark = BitmapFactory.decodeResource(getResources(), R.drawable.ic_whale_mark, opts);
        whaleBmpLight = Bitmap.createBitmap(whaleBmpDark.getWidth(), whaleBmpDark.getHeight(),
                Bitmap.Config.ARGB_8888);
        paint.setColorFilter(new PorterDuffColorFilter(0xff000000, PorterDuff.Mode.SRC_IN));
        new Canvas(whaleBmpLight).drawBitmap(whaleBmpDark, 0, 0, paint);
        paint.setColorFilter(null);
        mono = isMonoStyle(c);
        lightMode = isLight(getResources().getConfiguration());
        rebuildPalette();
    }

    private static boolean isLight(Configuration cfg) {
        return (cfg.uiMode & Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_NO;
    }

    @Override protected void onConfigurationChanged(Configuration cfg) {
        super.onConfigurationChanged(cfg);
        setLightTheme(isLight(cfg));
    }

    public void setLightTheme(boolean light) {
        if (lightMode == light) return;
        lightMode = light;
        if (mono) rebuildPalette();
    }

    public void setMonoStyle(boolean value) {
        if (mono == value) return;
        mono = value;
        rebuildPalette();
    }

    private void rebuildPalette() {
        paper = mono && lightMode;
        ink = paper ? 0xff111214 : 0xffffffff;
        sky.setColor(paper ? 0xfff1f1ee : 0xff050608);
        sky.setShader(mono ? null : new LinearGradient(0, 0, 0, 780,
                new int[]{0xff03040a, 0xff070c1a, 0xff04060e}, null, CLAMP));
        haze = mono
                ? new RadialGradient(180, 240, 210, ink, ink & 0xffffff, CLAMP)
                : new RadialGradient(180, 236, 155, 0xfff6f8fc, 0x00f6f8fc, CLAMP);
        blueMist = mono ? null : new RadialGradient(126, 255, 225, 0xff5e88bd, 0x005e88bd, CLAMP);
        goldMist = mono ? null : new RadialGradient(236, 255, 210, 0xffc9a682, 0x00c9a682, CLAMP);
        paperShadow = paper ? new LinearGradient(0, 240, 0, 450, 0xffe5e5e0, 0xfff1f1ee, CLAMP) : null;
        rim = new LinearGradient(-34, 0, 394, 0, mono
                ? new int[]{0, 0x66000000 | (ink & 0xffffff), ink, ink, ink,
                    0x66000000 | (ink & 0xffffff), 0}
                : new int[]{0x005b85b8, 0x995b85b8, 0xff8bb3de, 0xfff6f8fc,
                    0xffc9a682, 0x999e7764, 0x009e7764},
                new float[]{0,.15f,.37f,.5f,.68f,.85f,1}, CLAMP);
        int silver = mono ? ink : 0xff98accf;
        dust = new LinearGradient(0, 0, 360, 0,
                new int[]{silver & 0xffffff, silver, silver, mono ? ink : 0xffdbc5af,
                        silver, silver & 0xffffff}, new float[]{0,.24f,.58f,.73f,.84f,1}, CLAMP);
        bar = mono ? null : new LinearGradient(52, 0, 308, 0, 0xfff6f8fc, 0xff8bb3de, CLAMP);
        spark = new RadialGradient(0, 0, 9, mono ? ink : 0xffbcdcff, 0, CLAMP);
        invalidate();
    }

    @Override protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        startAt = SystemClock.uptimeMillis();
        startNs = System.nanoTime();
        if (stopped) return;
        getContext().registerReceiver(powerChanges,
                new IntentFilter(PowerManager.ACTION_POWER_SAVE_MODE_CHANGED));
        listening = true;
        powerSave = HighFps.isPowerSave(getContext());
        clock.postFrameCallback(this);
    }

    @Override public void doFrame(long ns) {
        if (stopped) return;
        if (!powerSave || collapseNs != 0 || ns - lastFrame >= 32_000_000L) {
            lastFrame = ns;
            invalidate();
        }
        clock.postFrameCallback(this);
    }

    @Override protected void onVisibilityChanged(View changedView, int visibility) {
        super.onVisibilityChanged(changedView, visibility);
        if (changedView == this && visibility == GONE) stopAnimating();
    }

    @Override protected void onDetachedFromWindow() {
        stopAnimating();
        super.onDetachedFromWindow();
    }

    public void stopAnimating() {
        if (stopped) return;
        stopped = true;
        clock.removeFrameCallback(this);
        if (listening) {
            getContext().unregisterReceiver(powerChanges);
            listening = false;
        }
        invalidate();
    }

    // 独立于绘制回调，确保点按跳过、窗口被遮挡时仍能完成主页交接。
    public void collapse(Runnable onDone) {
        if (collapseNs != 0) return;
        collapseNs = System.nanoTime();
        completion = onDone;
        main.postDelayed(finish, stopped ? 0 : COLLAPSE_MS);
    }

    private void finishCollapse() {
        stopAnimating();
        Runnable done = completion;
        completion = null;
        if (done != null) done.run();
    }

    public void setProgress(float value) { progress = clamp(value); }

    public void setStatus(String value) {
        String s = value == null ? "" : value.trim();
        int count = statusMeasure.breakText(s, true, 194, null);
        if (count > 0 && Character.isHighSurrogate(s.charAt(count - 1))) count--;
        status = s.isEmpty() ? null : count == s.length() ? s : s.substring(0, count) + "…";
    }

    private float progressFraction() {
        return Math.max(progress, clamp((SystemClock.uptimeMillis() - startAt) / FLOOR_MS));
    }

    private static float clamp(float x) { return Math.max(0, Math.min(1, x)); }
    private static float ease(float x) {
        x = clamp(x);
        return x * x * (3 - 2 * x);
    }
    private static float sin(float x) { return (float) Math.sin(x); }
    private static int alpha(float a) { return Math.round(255 * clamp(a)); }

    private void brush(int color, Shader shader, float opacity, float width) {
        paint.setColor(color);
        paint.setShader(shader);
        paint.setAlpha(alpha(opacity));
        paint.setStyle(width > 0 ? Paint.Style.STROKE : Paint.Style.FILL);
        paint.setStrokeWidth(width);
    }

    @Override protected void onDraw(Canvas c) {
        int w = getWidth(), h = getHeight();
        if (w <= 0 || h <= 0) return;
        // 宽屏 contain、窄屏 cover，两种情况都由高度决定缩放。
        float scale = h / 780f;
        c.save();
        c.translate(w * .5f - 180 * scale, 0);
        c.scale(scale, scale);
        float half = w / (2 * scale);
        c.drawRect(180 - half, 0, 180 + half, 780, sky);
        if (!stopped) {
            long now = System.nanoTime();
            float t = (now - startNs) * 1e-9f;
            float k = collapseNs == 0 ? 0 : clamp((now - collapseNs) / (COLLAPSE_MS * 1_000_000f));
            float out = ease(k), a = 1 - out;
            float rise = ease(t / .65f);
            c.save();
            c.translate(0, -9 * out);
            c.scale(1 - .045f * out, 1 - .045f * out, 180, 320);
            drawSky(c, t, rise, a);
            drawMark(c, t, a);
            float title = ease((t - .85f) / .6f);
            float y = 6 * (1 - title);
            text.setTypeface(tfTitle);
            label(c, "TDSH", 396 + y, 24.5f, .18f, .96f * title * a);
            text.setTypeface(tfSub);
            label(c, "DEEPSEEK  ·  HARNESS", 420 + y, 9.6f, .24f, .56f * title * a);
            c.restore();
            drawSea(c, t, rise * (1 - ease(k / .8f)), out);
            drawProgress(c, title * (1 - ease(k / .3f)));
        }
        c.restore();
    }

    private void drawSky(Canvas c, float t, float rise, float a) {
        float light = rise * a;
        for (int i = 0; i < stars.length; i += 4) {
            float x = stars[i] * 360, size = stars[i + 2], phase = stars[i + 3] * 6.28f;
            float y = 290 * stars[i + 1] - (t * (.22f + size * .32f)) % 290;
            if (y < 0) y += 290;
            float fade = ease((290 - y) / 55) * ease(y / 24);
            brush(ink, null, light * fade * (.22f + .09f * sin(t * .84f + phase)), 0);
            c.drawCircle(x, y, .5f + .9f * size, paint);
        }
        float pulse = sin(t * .75f);
        float intensity = light * (.9f + .1f * pulse);
        float expansion = .94f + .06f * rise + .008f * pulse;
        c.save();
        c.scale(expansion, expansion, 180, 240);
        if (mono) {
            brush(ink, haze, intensity * (paper ? .085f : .15f), 0);
            c.drawCircle(180, 240, 210, paint);
        } else {
            brush(ink, blueMist, intensity * .16f, 0);
            c.drawCircle(126, 255, 225, paint);
            brush(ink, goldMist, intensity * .09f, 0);
            c.drawCircle(236, 255, 210, paint);
            brush(ink, haze, intensity * .105f, 0);
            c.drawCircle(180, 236, 155, paint);
        }
        c.restore();

        // 圆盘遮住下方雾光，弧顶左右各 62°，两端均落在渐变透明区。
        brush(mono ? 0xff000000 : 0xff010209, paperShadow, light, 0);
        c.drawCircle(180, 535, 295, paint);
        for (int i = 0; i < WIDTHS.length; i++) {
            brush(ink, rim, GLOW[i] * intensity * (paper ? .65f : 1), WIDTHS[i]);
            c.drawArc(planet, 208, 124, false, paint);
        }
    }

    private void drawMark(Canvas c, float t, float a) {
        if (t <= .38f) return;
        float cross = ease((t - .38f) / .19f), stem = ease((t - .51f) / .22f);
        float arc = ease((t - .68f) / .4f), swim = ease((t - .91f) / .29f);
        c.save();
        c.translate(175, 324);
        c.save();
        c.translate(0, 5);
        c.rotate(-22);
        brush(ink, null, .48f * a, 1.45f);
        c.drawArc(orbit, 313, -133 * Math.min(1, arc * 2), false, paint);
        c.restore();
        brush(ink, null, a, 2.1f);
        c.drawLine(-17, -17, -17 + 34 * cross, -17, paint);
        if (stem > 0) c.drawLine(0, -17, 0, -17 + 38 * stem, paint);
        c.translate(0, 5);
        c.rotate(-22);
        if (arc > .5f) {
            brush(ink, null, a, 1.65f);
            c.drawArc(orbit, 180, -134 * (arc * 2 - 1), false, paint);
        }
        if (swim > 0) {
            brush(ink, null, a * swim, 0);
            c.drawCircle(24, 5, 1.3f, paint);
            c.translate(36 - 8 * (1 - swim), 1 + 4 * (1 - swim));
            c.rotate(9);
            c.scale(-1, 1);
            c.drawBitmap(paper ? whaleBmpLight : whaleBmpDark, null, whale, paint);
        }
        c.restore();
    }

    private void drawSea(Canvas c, float t, float a, float out) {
        if (a <= 0) return;
        for (int r = 0; r < ROWS; r++) {
            float z = (ROWS - 1 - r) / (ROWS - 1f);
            float perspective = 1 / (1 + .95f * z);
            float depth = (perspective - .51282f) * 2.05263f;
            float fade = a * (.09f + .91f * depth) * (1 - .58f * ease((depth - .72f) / .28f));
            for (int j = 0; j < SAMPLES; j++) {
                float u = (j / 55f - .5f) * 704;
                float x = 180 + u * perspective;
                float wave = 16 * sin(.022f * u + 5 * z - .64f * t)
                        + 9 * sin(.037f * u - 4 * z + .44f * t) - 9 * sin(.014f * u + .35f * t);
                float y = 529 + 113 * depth + wave * perspective + 14 * out;
                points[2 * j] = x;
                points[2 * j + 1] = y;
                if (j == 0) continue;
                int index = (j - 1) * 4;
                lines[index] = points[2 * j - 2];
                lines[index + 1] = points[2 * j - 1];
                lines[index + 2] = x;
                lines[index + 3] = y;
            }
            brush(ink, dust, .342f * fade, .38f);
            c.drawLines(lines, paint);
            brush(ink, dust, .968f * fade, .85f + .86f * depth);
            c.drawPoints(points, paint);
        }
    }

    private void label(Canvas c, String s, float y, float size, float spacing, float opacity) {
        text.setColor(ink);
        text.setAlpha(alpha(opacity));
        text.setTextSize(size);
        text.setLetterSpacing(spacing);
        c.drawText(s, 180, y, text);
    }

    private void drawProgress(Canvas c, float a) {
        if (a <= 0) return;
        float f = progressFraction(), x = 52 + 256 * f;
        brush(ink, null, .15f * a, 1);
        c.drawLine(52, 690, 308, 690, paint);
        brush(ink, bar, a, 1.8f);
        c.drawLine(52, 690, x, 690, paint);
        c.save();
        c.translate(x, 690);
        brush(ink, spark, .34f * a, 0);
        c.drawCircle(0, 0, 9, paint);
        brush(ink, null, a, 0);
        c.drawCircle(0, 0, 2, paint);
        c.restore();
        int pct = (int) (100 * f);
        String s = status;
        if (s == null) {
            label(c, LABELS[pct], 712, 11, .04f, .68f * a);
        } else {
            text.setTextSize(11);
            text.setLetterSpacing(.04f);
            float left = text.measureText(s), right = text.measureText(SUFFIX[pct]);
            c.save();
            c.translate(-right / 2, 0);
            label(c, s, 712, 11, .04f, .68f * a);
            c.translate((left + right) / 2, 0);
            label(c, SUFFIX[pct], 712, 11, .04f, .68f * a);
            c.restore();
        }
        label(c, "TY  ·  彤鱼制作", 744, 9.5f, .12f, .33f * a);
    }
}
