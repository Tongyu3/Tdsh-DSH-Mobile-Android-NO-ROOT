package com.dshmobile.probe;

import android.content.Context;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

/**
 * 本机设置页共用的样式。
 *
 * <h3>为什么要统一</h3>
 * 之前每个页面各写各的：手机控制页塞了十几行解释性小字、白名单页整屏列表、
 * 插件市场又是另一套 —— 用户的原话是"过于杂乱"。这里把样式收在一处，
 * 照着 DSH 自己的插件页（DSH-IM / Agent 预设）学：
 *
 * <pre>
 *   深色底 + 圆角卡片 + 一行标题 + 一行说明（需要才写）
 *   解释性长文一律不放，要说明就一句
 * </pre>
 *
 * <p>刻意**不引入 appcompat/Material**：这个 App 现在只依赖 androidx.core，
 * 为了几个圆角卡片把 Material 整套拖进来不值（APK 会大一大截）。
 * 圆角直接用 {@link GradientDrawable} 画。
 */
public final class Ui {

    /*
     * ⚠️ 这七个颜色**故意不是 final**。
     *
     * 用户要求"跟随 DSH"的主题（不是跟随系统）—— DSH 切浅色，App 的原生页也要跟着变浅。
     * 这七个字段被 16 个页面、约 280 处引用，所以**一处改、全 App 跟着变**：
     * 每个 Activity 在 onCreate 里调一次 Ui.applyTheme(this)，之后所有 Ui.BG / Ui.CARD…
     * 读到的就是当前主题的颜色，各页面一行都不用动。
     *
     * （原始值是深色主题，下面按 DSH 的深色取值。）
     */
    /** 页面底色。 */
    public static int BG = 0xFF101014;
    /** 卡片底色。 */
    public static int CARD = 0xFF1B1B20;
    /** 卡片描边。 */
    public static int STROKE = 0xFF2A2A31;
    /** 主文字。 */
    public static int TEXT = 0xFFF2F3F5;
    /** 次要文字。 */
    public static int SUB = 0xFF9BA1A8;
    /** 强调色。 */
    public static int ACCENT = 0xFF4C8DFF;
    /** 危险/警告。 */
    public static int WARN = 0xFFFF8A65;
    /**
     * 输入框/代码块底色。
     *
     * <p>⚠️ 这个必须跟着主题走。第一版把输入框底色直接写死成 0xFF141416
     * （深色主题下的输入框底色），切到浅色主题后**输入框还是黑的**，
     * 而里面的文字跟着主题变成了深色 —— 结果就是"黑底黑字，一个字都看不见"。
     * 用户截图报的就是这个。此后输入框一律走 {@link #inputBg}/{@link #styleInput}。
     */
    public static int FIELD = 0xFF141416;
    /**
     * **页面底色** —— 和 DSH 网页自身的背景对齐，用来铺「状态栏/安全区那一条」。
     *
     * <p>为什么不能直接用 {@link #BG}：BG 是 #F5F6F8（亮度 246），而 DSH 页面是纯白
     * （亮度 254）。全屏后顶部那条 padding 正是用 BG 铺的，于是屏幕上沿出现一条
     * 肉眼可见的浅灰带，和下面的白页面接不上（2026-10-17 用户截图）。
     * 目标是把亮度差压到 5 以内，所以这里单独给一个"页面档"。
     */
    public static int PAGE = 0xFF17181B;

    /** DSH 当前是不是浅色主题（由 WebUI 通过 AppBridge.setTheme 上报）。 */
    static final String KEY_LIGHT = "dsh_theme_light";

    private static boolean light = false;

    public static boolean isLight() {
        return light;
    }

    /** 读 DSH 上次上报的主题（没上报过就按深色，和 DSH 默认一致）。 */
    public static boolean dshIsLight(Context c) {
        try {
            return c.getSharedPreferences(DshService.PREFS, Context.MODE_PRIVATE)
                    .getBoolean(KEY_LIGHT, false);
        } catch (Throwable t) {
            return false;
        }
    }

    /** WebUI 上报主题时调用（见 patch.js 的 reportTheme）。 */
    public static void setDshLight(Context c, boolean isLight) {
        try {
            c.getSharedPreferences(DshService.PREFS, Context.MODE_PRIVATE)
                    .edit().putBoolean(KEY_LIGHT, isLight).apply();
        } catch (Throwable ignore) { }
    }

    /**
     * 按给定主题改写配色。**每个 Activity 的 onCreate 里第一件事就调它**
     * （在 super.onCreate 之后、建任何 View 之前，否则会拿到上一页留下的颜色）。
     *
     * <p>浅色取值是照着 DSH 浅色主题挑的：底 #F5F6F8、卡片纯白、描边 #E3E6EC、
     * 主文字近黑、次要文字中性灰、强调色用比深色档更深的蓝（浅底上太亮的蓝会发飘）。
     */
    public static void applyTheme(Context c) {
        applyTheme(dshIsLight(c));
    }

    public static void applyTheme(boolean isLight) {
        light = isLight;
        if (isLight) {
            BG     = 0xFFF5F6F8;
            CARD   = 0xFFFFFFFF;
            STROKE = 0xFFE3E6EC;
            TEXT   = 0xFF17181B;
            SUB    = 0xFF6B7280;
            ACCENT = 0xFF2F6FEB;
            WARN   = 0xFFC2410C;
            FIELD  = 0xFFF1F3F6;
            PAGE   = 0xFFFFFFFF;
        } else {
            BG     = 0xFF101014;
            CARD   = 0xFF1B1B20;
            STROKE = 0xFF2A2A31;
            TEXT   = 0xFFF2F3F5;
            SUB    = 0xFF9BA1A8;
            ACCENT = 0xFF4C8DFF;
            WARN   = 0xFFFF8A65;
            FIELD  = 0xFF141416;
            PAGE   = 0xFF17181B;
        }
    }

    /**
     * 状态栏/导航栏跟着主题走（浅色底配深色图标）。
     *
     * <p>参数故意收 {@link Context} 而不是 Activity —— 注入脚本给**所有** onCreate
     * 都插了这一行（含 Service / Application），收 Activity 会编译不过；
     * 非 Activity 直接返回即可。
     */
    public static void applySystemBars(Context c) {
        if (!(c instanceof android.app.Activity)) return;
        try {
            android.app.Activity a = (android.app.Activity) c;
            android.view.Window w = a.getWindow();
            if (android.os.Build.VERSION.SDK_INT >= 23) {
                android.view.View dv = w.getDecorView();
                int flags = dv.getSystemUiVisibility();
                if (light) {
                    flags |= android.view.View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR;
                } else {
                    flags &= ~android.view.View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR;
                }
                dv.setSystemUiVisibility(flags);
            }
            /*
             * 状态栏涂成页面底色。
             *
             * 上一版试过“透明 + 内容画到状态栏底下 + 补内边距”，
             * 但没同时把窗口底色换掉，设置页顶部就露出一条**黑带**（用户截图）。
             * 改回最稳的做法：状态栏直接涂 BG，和页面同色，不做边界处理。
             */
            w.setStatusBarColor(BG);
            w.setNavigationBarColor(BG);
        } catch (Throwable ignore) { }
    }

    private Ui() { }

    /* ═════ 统一构件（UI 全面优化新增；已有方法签名一个没动）═════ */

    private static final int MATCH = ViewGroup.LayoutParams.MATCH_PARENT;
    private static final int WRAP = ViewGroup.LayoutParams.WRAP_CONTENT;

    /** “已授权 / 正常”的绿色，随主题（深色亮绿、浅色深绿）。 */
    public static int ok() {
        return light ? 0xFF15803D : 0xFF4ADE80;
    }

    /** 同一个颜色换成指定透明度（0~255），用作胶囊 / 图标圆底。 */
    public static int tint(int color, int alpha) {
        return (color & 0x00FFFFFF) | ((alpha & 0xFF) << 24);
    }

    /** 竖向空隙（dp）。 */
    public static View gap(Context c, float h) {
        View v = new View(c);
        v.setLayoutParams(new LinearLayout.LayoutParams(1, dp(c, h)));
        return v;
    }

    /** 页头：22sp 粗体大标题 + 一行副标题（可为 null）。 */
    public static LinearLayout pageHeader(Context c, String title, String subtitle) {
        LinearLayout h = new LinearLayout(c);
        h.setOrientation(LinearLayout.VERTICAL);
        h.setPadding(dp(c, 2), dp(c, 4), 0, dp(c, 14));
        h.setLayoutParams(new LinearLayout.LayoutParams(MATCH, WRAP));
        TextView t = new TextView(c);
        t.setText(title);
        t.setTextSize(22f);
        t.setTextColor(TEXT);
        t.setTypeface(t.getTypeface(), android.graphics.Typeface.BOLD);
        h.addView(t);
        if (subtitle != null && !subtitle.isEmpty()) {
            TextView s = new TextView(c);
            s.setText(subtitle);
            s.setTextSize(13f);
            s.setTextColor(SUB);
            s.setPadding(0, dp(c, 4), 0, 0);
            s.setLineSpacing(dp(c, 2), 1f);
            h.addView(s);
        }
        return h;
    }

    /** 分组标题（带可选一行说明）：强调色小标题 + 次要色说明。 */
    public static View section(Context c, String title, String subtitle) {
        LinearLayout box = new LinearLayout(c);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(c, 4), dp(c, 12), 0, dp(c, 8));
        box.setLayoutParams(new LinearLayout.LayoutParams(MATCH, WRAP));
        TextView t = new TextView(c);
        t.setText(title);
        t.setTextSize(13f);
        t.setTextColor(ACCENT);
        t.setTypeface(t.getTypeface(), android.graphics.Typeface.BOLD);
        t.setLetterSpacing(0.06f);
        box.addView(t);
        if (subtitle != null && !subtitle.isEmpty()) {
            TextView s = new TextView(c);
            s.setText(subtitle);
            s.setTextSize(12f);
            s.setTextColor(SUB);
            s.setPadding(0, dp(c, 2), 0, 0);
            box.addView(s);
        }
        return box;
    }

    /** 行容器卡：无内边距，里面放 item() + divider()；卡间距 12dp。 */
    public static LinearLayout group(Context c) {
        LinearLayout box = new LinearLayout(c);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setBackground(round(CARD, STROKE, 18, c));
        box.setPadding(0, dp(c, 4), 0, dp(c, 4));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(MATCH, WRAP);
        lp.bottomMargin = dp(c, 12);
        box.setLayoutParams(lp);
        return box;
    }

    /** 左侧图标位：36dp 圆角色块底 + emoji / 字符。 */
    public static TextView iconBadge(Context c, String glyph, int color) {
        TextView t = new TextView(c);
        t.setText(glyph);
        t.setTextSize(17f);
        t.setGravity(Gravity.CENTER);
        t.setTextColor(color);
        t.setBackground(round(tint(color, 0x26), 0, 11, c));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(dp(c, 36), dp(c, 36));
        lp.rightMargin = dp(c, 12);
        t.setLayoutParams(lp);
        return t;
    }

    /** 把一个 TextView 刷成状态胶囊（可反复调用以更新状态）。 */
    public static void stylePill(TextView t, String text, int color) {
        Context c = t.getContext();
        t.setText(text);
        t.setTextSize(11.5f);
        t.setTextColor(color);
        t.setGravity(Gravity.CENTER);
        t.setSingleLine(true);
        t.setTypeface(t.getTypeface(), android.graphics.Typeface.BOLD);
        t.setPadding(dp(c, 10), dp(c, 3), dp(c, 10), dp(c, 3));
        t.setBackground(round(tint(color, 0x2A), 0, 20, c));
    }

    /** 状态胶囊：已授权=ok()、未授权=WARN、中性=SUB。 */
    public static TextView pill(Context c, String text, int color) {
        TextView t = new TextView(c);
        stylePill(t, text, color);
        return t;
    }

    /** 选中态底色：强调色淡填充（浅/深色主题都不发闷）。 */
    public static int selectedFill() {
        return tint(ACCENT, light ? 0x1A : 0x2E);
    }

    /** 卡片内分隔线（左侧缩进到文字起点）。 */
    public static View divider(Context c) {
        View v = new View(c);
        v.setBackgroundColor(STROKE);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(MATCH, Math.max(1, dp(c, 0.5f)));
        lp.leftMargin = dp(c, 64);
        lp.rightMargin = dp(c, 16);
        v.setLayoutParams(lp);
        return v;
    }

    /** 右侧小箭头。 */
    public static TextView chevron(Context c) {
        TextView arrow = new TextView(c);
        arrow.setText("›");
        arrow.setTextSize(20f);
        arrow.setTextColor(SUB);
        arrow.setPadding(dp(c, 8), 0, 0, 0);
        return arrow;
    }

    /** 说明小字（12.5sp 次要色），可放进卡片。 */
    public static TextView hint(Context c, String text) {
        TextView t = new TextView(c);
        t.setText(text);
        t.setTextSize(12.5f);
        t.setTextColor(SUB);
        t.setLineSpacing(dp(c, 3), 1f);
        t.setPadding(0, dp(c, 4), 0, dp(c, 2));
        t.setLayoutParams(new LinearLayout.LayoutParams(MATCH, WRAP));
        return t;
    }

    /**
     * 一行设置项：[图标底] [标题 / 说明] [右侧控件]。
     * 子视图顺序固定：0=图标，1=文字列（0=标题，1=说明），2=右侧控件（可无）。
     * 需要刷新文案时用 {@link #setItemTitle} / {@link #setItemDesc}。
     *
     * @param icon      emoji 或单个字符
     * @param iconColor 图标底色（走主题字段，如 ACCENT / ok() / WARN）
     * @param right     右侧控件：pill / Switch / chevron；null 则不放
     * @param click     点击；null 则不可点
     */
    public static LinearLayout item(Context c, String icon, int iconColor,
                                    String title, String desc, View right,
                                    View.OnClickListener click) {
        LinearLayout r = new LinearLayout(c);
        r.setOrientation(LinearLayout.HORIZONTAL);
        r.setGravity(Gravity.CENTER_VERTICAL);
        r.setPadding(dp(c, 16), dp(c, 12), dp(c, 14), dp(c, 12));
        r.setMinimumHeight(dp(c, 56));
        r.setLayoutParams(new LinearLayout.LayoutParams(MATCH, WRAP));

        r.addView(iconBadge(c, icon, iconColor));

        LinearLayout col = new LinearLayout(c);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setLayoutParams(new LinearLayout.LayoutParams(0, WRAP, 1f));
        TextView t = new TextView(c);
        t.setText(title);
        t.setTextSize(15f);
        t.setTextColor(TEXT);
        col.addView(t);
        TextView d = new TextView(c);
        d.setText(desc == null ? "" : desc);
        d.setTextSize(12.5f);
        d.setTextColor(SUB);
        d.setLineSpacing(dp(c, 2), 1f);
        d.setPadding(0, dp(c, 2), 0, 0);
        d.setVisibility(desc == null || desc.isEmpty() ? View.GONE : View.VISIBLE);
        col.addView(d);
        r.addView(col);

        if (right != null) {
            LinearLayout.LayoutParams rlp = right.getLayoutParams() instanceof LinearLayout.LayoutParams
                    ? (LinearLayout.LayoutParams) right.getLayoutParams()
                    : new LinearLayout.LayoutParams(WRAP, WRAP);
            rlp.leftMargin = dp(c, 10);
            right.setLayoutParams(rlp);
            r.addView(right);
        }
        if (click != null) {
            r.setOnClickListener(click);
            r.setBackground(round(0x00000000, 0, 14, c));
            press(r, 14);
        }
        return r;
    }

    /** 改 item 的标题（item 的结构见 {@link #item}）。 */
    public static void setItemTitle(View item, String text) {
        try {
            LinearLayout col = (LinearLayout) ((LinearLayout) item).getChildAt(1);
            ((TextView) col.getChildAt(0)).setText(text);
        } catch (Throwable ignore) { }
    }

    /** 改 item 的说明；空串则整行说明隐藏。 */
    public static void setItemDesc(View item, String text) {
        try {
            LinearLayout col = (LinearLayout) ((LinearLayout) item).getChildAt(1);
            TextView d = (TextView) col.getChildAt(1);
            d.setText(text == null ? "" : text);
            d.setVisibility(text == null || text.isEmpty() ? View.GONE : View.VISIBLE);
        } catch (Throwable ignore) { }
    }

    /** 取 item 的右侧控件（没有则 null）。 */
    public static View itemRight(View item) {
        try {
            LinearLayout r = (LinearLayout) item;
            return r.getChildCount() > 2 ? r.getChildAt(2) : null;
        } catch (Throwable t) {
            return null;
        }
    }

    /** 主按钮：ACCENT 实底、白字、46dp 高、12dp 圆角。 */
    public static TextView primaryButton(Context c, String text, View.OnClickListener click) {
        TextView b = new TextView(c);
        b.setText(text);
        b.setTextSize(14.5f);
        b.setGravity(Gravity.CENTER);
        b.setTextColor(Color.WHITE);
        b.setTypeface(b.getTypeface(), android.graphics.Typeface.BOLD);
        b.setMinHeight(dp(c, 46));
        b.setPadding(dp(c, 16), dp(c, 10), dp(c, 16), dp(c, 10));
        b.setBackground(round(ACCENT, 0, 12, c));
        if (click != null) b.setOnClickListener(click);
        press(b, 12);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(MATCH, WRAP);
        lp.topMargin = dp(c, 10);
        b.setLayoutParams(lp);
        return b;
    }

    /** 次按钮：透明底 + 细描边，46dp 高。 */
    public static TextView secondaryButton(Context c, String text, View.OnClickListener click) {
        TextView b = new TextView(c);
        b.setText(text);
        b.setTextSize(14.5f);
        b.setGravity(Gravity.CENTER);
        b.setTextColor(TEXT);
        b.setMinHeight(dp(c, 46));
        b.setPadding(dp(c, 16), dp(c, 10), dp(c, 16), dp(c, 10));
        b.setBackground(round(0x00000000, STROKE, 12, c));
        if (click != null) b.setOnClickListener(click);
        press(b, 12);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(MATCH, WRAP);
        lp.topMargin = dp(c, 10);
        b.setLayoutParams(lp);
        return b;
    }

    /** 并排小按钮（权重 1，高 44dp）；放进横向 LinearLayout 用，两个之间留 8dp。 */
    public static TextView inlineButton(Context c, String text, boolean primary,
                                        View.OnClickListener click) {
        TextView b = new TextView(c);
        b.setText(text);
        b.setTextSize(14f);
        b.setGravity(Gravity.CENTER);
        b.setTextColor(primary ? Color.WHITE : TEXT);
        b.setMinHeight(dp(c, 44));
        b.setSingleLine(true);
        b.setPadding(dp(c, 8), dp(c, 8), dp(c, 8), dp(c, 8));
        b.setBackground(round(primary ? ACCENT : 0x00000000, primary ? 0 : STROKE, 12, c));
        if (click != null) b.setOnClickListener(click);
        press(b, 12);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, WRAP, 1f);
        lp.rightMargin = dp(c, 8);
        b.setLayoutParams(lp);
        return b;
    }

    /** 横向按钮行（承载 inlineButton，顶部留 10dp）。 */
    public static LinearLayout buttonRow(Context c) {
        LinearLayout r = new LinearLayout(c);
        r.setOrientation(LinearLayout.HORIZONTAL);
        r.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(MATCH, WRAP);
        lp.topMargin = dp(c, 10);
        r.setLayoutParams(lp);
        return r;
    }

    /** 选项胶囊（分类 / 档位）：选中=ACCENT 实底，未选=描边；权重 1，高 40dp。 */
    public static TextView chip(Context c, String text, boolean on, View.OnClickListener click) {
        TextView t = new TextView(c);
        t.setText(text);
        t.setTextSize(13f);
        t.setGravity(Gravity.CENTER);
        t.setSingleLine(true);
        t.setMinHeight(dp(c, 40));
        t.setTextColor(on ? Color.WHITE : TEXT);
        t.setBackground(round(on ? ACCENT : 0x00000000, on ? 0 : STROKE, 20, c));
        if (click != null) t.setOnClickListener(click);
        press(t, 20);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, WRAP, 1f);
        lp.rightMargin = dp(c, 6);
        t.setLayoutParams(lp);
        return t;
    }

    /** 开关统一样式：字号、文字色、整行高度。 */
    public static void styleSwitch(android.widget.Switch sw) {
        if (sw == null) return;
        Context c = sw.getContext();
        sw.setTextSize(14f);
        sw.setTextColor(TEXT);
        sw.setMinHeight(dp(c, 44));
        sw.setPadding(0, dp(c, 4), 0, dp(c, 4));
    }

    /** 状态色：开=ok()，关=SUB。 */
    public static int stateColor(boolean on) {
        return on ? ok() : SUB;
    }

    private static TextView backChip(Context c, View.OnClickListener back) {
        TextView b = new TextView(c);
        b.setText("‹ 返回");
        b.setTextSize(14f);
        b.setTextColor(TEXT);
        b.setGravity(Gravity.CENTER);
        b.setMinHeight(dp(c, 36));
        b.setPadding(dp(c, 14), dp(c, 6), dp(c, 14), dp(c, 6));
        b.setBackground(round(0x00000000, STROKE, 18, c));
        b.setOnClickListener(back);
        press(b, 18);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(WRAP, WRAP);
        lp.bottomMargin = dp(c, 10);
        b.setLayoutParams(lp);
        return b;
    }

    /**
     * 为独立原生页面（scaffold / fixedPage / page）启用边到边并按真实 WindowInsets 避让
     * 状态栏、刘海/挖孔、导航栏与软键盘。
     *
     * <p>API 30+ 显式设 {@code setDecorFitsSystemWindows(false)} + 透明系统栏 + Decor 底色 BG，
     * 再用 {@code Type.statusBars() | displayCutout() | navigationBars() | ime()} 精确补齐内边距，
     * 彻底杜绝 Android 15/16 及各 OEM ROM 顶部超状态栏被裁切，且绝不出现双倍留白或顶部黑带。
     */
    private static void applyEdgeToEdgePage(android.app.Activity a, View target,
                                            int baseL, int baseT, int baseR, int baseB) {
        if (a == null || target == null) return;
        target.setPadding(baseL, baseT, baseR, baseB);
        if (android.os.Build.VERSION.SDK_INT < 30) return;
        try {
            android.view.Window w = a.getWindow();
            if (w != null) {
                w.setDecorFitsSystemWindows(false);
                w.setStatusBarColor(android.graphics.Color.TRANSPARENT);
                w.setNavigationBarColor(android.graphics.Color.TRANSPARENT);
                android.view.View dv = w.getDecorView();
                if (dv != null) {
                    dv.setBackgroundColor(BG);
                    android.view.WindowInsetsController ctrl = dv.getWindowInsetsController();
                    if (ctrl != null) {
                        int mask = android.view.WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS
                                | android.view.WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS;
                        ctrl.setSystemBarsAppearance(light ? mask : 0, mask);
                    }
                }
            }
            if (target instanceof ViewGroup) {
                ((ViewGroup) target).setClipToPadding(false);
            }
            int fallbackTop = 0;
            try {
                int id = a.getResources().getIdentifier("status_bar_height", "dimen", "android");
                if (id > 0) fallbackTop = a.getResources().getDimensionPixelSize(id);
            } catch (Throwable ignore) { }
            if (fallbackTop > 0) {
                target.setPadding(baseL, baseT + fallbackTop, baseR, baseB);
            }
            target.setOnApplyWindowInsetsListener((v, insets) -> {
                android.graphics.Insets sys = insets.getInsets(
                        android.view.WindowInsets.Type.statusBars()
                                | android.view.WindowInsets.Type.displayCutout()
                                | android.view.WindowInsets.Type.navigationBars()
                                | android.view.WindowInsets.Type.ime());
                v.setPadding(baseL + sys.left, baseT + sys.top, baseR + sys.right, baseB + sys.bottom);
                return insets;
            });
            target.requestApplyInsets();
        } catch (Throwable ignore) { }
    }

    /**
     * 新版页面骨架：可滚动 + 返回胶囊 + 22sp 大标题 + 一行副标题，左右 16dp。
     * 和旧的 {@link #page} 并存；往返回的容器里 addView 即可。
     */
    public static LinearLayout scaffold(android.app.Activity a, String title, String subtitle,
                                        View.OnClickListener back) {
        ScrollView scroll = new ScrollView(a);
        scroll.setBackgroundColor(BG);
        scroll.setFillViewport(true);
        LinearLayout root = new LinearLayout(a);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(a, 16), dp(a, 12), dp(a, 16), dp(a, 28));
        scroll.addView(root);
        if (back != null) root.addView(backChip(a, back));
        if (title != null) root.addView(pageHeader(a, title, subtitle));
        a.setContentView(scroll);
        applyEdgeToEdgePage(a, scroll, 0, 0, 0, 0);
        return root;
    }

    /**
     * 不滚动的页面骨架（内部有 ListView / GridView 自己吃剩余空间的页用）：
     * 顶部是返回胶囊 + 大标题 + 副标题，其余由调用方 addView。
     */
    public static LinearLayout fixedPage(android.app.Activity a, String title, String subtitle,
                                         View.OnClickListener back) {
        LinearLayout root = new LinearLayout(a);
        root.setBackgroundColor(BG);
        root.setOrientation(LinearLayout.VERTICAL);
        int h = dp(a, 16), v = dp(a, 12);
        root.setPadding(h, v, h, v);
        if (back != null) root.addView(backChip(a, back));
        if (title != null) root.addView(pageHeader(a, title, subtitle));
        a.setContentView(root);
        applyEdgeToEdgePage(a, root, h, v, h, v);
        return root;
    }

    public static int dp(Context c, float v) {
        return (int) TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v,
                c.getResources().getDisplayMetrics());
    }

    /** 圆角背景。 */
    public static GradientDrawable round(int fill, int stroke, float radiusDp, Context c) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(fill);
        d.setCornerRadius(dp(c, radiusDp));
        if (stroke != 0) d.setStroke(dp(c, 1f), stroke);
        return d;
    }

    /**
     * 按下的水波纹颜色（浅色主题用淡蓝，深色主题用淡白）。
     *
     * <p>为什么不写死一个灰：深底色上的灰根本看不见，而白底上的白也看不见。
     */
    private static int pressColor() {
        return light ? 0x1F2F6FEB : 0x26FFFFFF;
    }

    /**
     * 给一个**已经画好背景**的 View 加"按下水波纹"。
     *
     * <h3>为什么原生设置页需要它（2026-10-21 用户报"点按钮动画卡顿"）</h3>
     * 这个工程为了不拖进 Material 整套库，所有按钮都是 {@code TextView + GradientDrawable}，
     * 结果是**按下去毫无反馈**：手指落下到页面切换之间什么也不发生，
     * 主观上就是"点了没反应 / 卡了一下"。而人的感受里，"有反馈"本身就等于"不卡"。
     *
     * <p>{@link android.graphics.drawable.RippleDrawable} 是系统自带的，
     * 零依赖、只在触摸点周围画一层半透明色，不触发重新布局，
     * 所以它加的是手感而不是开销。
     *
     * @param v       目标 View（背景为 null 时补一个透明底，否则水波纹没有载体）
     * @param radiusDp 圆角半径，**必须和背景的圆角一致**，否则波纹会溢出到方块四角
     */
    public static void press(View v, float radiusDp) {
        if (v == null) return;
        try {
            android.graphics.drawable.Drawable bg = v.getBackground();
            if (bg == null) bg = new android.graphics.drawable.ColorDrawable(0x00000000);
            GradientDrawable mask = new GradientDrawable();
            mask.setColor(0xFFFFFFFF);
            mask.setCornerRadius(dp(v.getContext(), radiusDp));
            v.setBackground(new android.graphics.drawable.RippleDrawable(
                    android.content.res.ColorStateList.valueOf(pressColor()), bg, mask));
        } catch (Throwable ignore) {
            // 水波纹加不上不影响功能：保留原背景，按钮照样能点
        }
    }

    /** 页面骨架：深色底 + 可滚动 + 左右留白。往返回的容器里 addView 就行。 */
    public static LinearLayout page(android.app.Activity a, String title, View.OnClickListener back) {
        ScrollView scroll = new ScrollView(a);
        scroll.setBackgroundColor(BG);
        scroll.setFillViewport(true);

        LinearLayout root = new LinearLayout(a);
        root.setOrientation(LinearLayout.VERTICAL);
        int p = dp(a, 16);
        root.setPadding(p, p, p, dp(a, 28));
        scroll.addView(root);

        if (title != null) {
            LinearLayout head = new LinearLayout(a);
            head.setOrientation(LinearLayout.HORIZONTAL);
            head.setGravity(Gravity.CENTER_VERTICAL);
            head.setPadding(0, dp(a, 4), 0, dp(a, 16));

            if (back != null) {
                TextView b = new TextView(a);
                b.setText("‹ 返回");
                b.setTextSize(14f);
                b.setTextColor(TEXT);
                b.setPadding(dp(a, 12), dp(a, 7), dp(a, 12), dp(a, 7));
                b.setBackground(round(0x00000000, STROKE, 10, a));
                b.setOnClickListener(back);
                press(b, 10);
                head.addView(b);
                TextView spacer = new TextView(a);
                spacer.setLayoutParams(new LinearLayout.LayoutParams(0, 1, 1f));
                head.addView(spacer);
            }

            TextView t = new TextView(a);
            t.setText(title);
            t.setTextSize(22f);
            t.setTypeface(t.getTypeface(), android.graphics.Typeface.BOLD);
            t.setTextColor(TEXT);
            if (back == null) head.addView(t);
            else head.addView(t);   // 标题靠右也能看；保持简单
            root.addView(head);
        }

        a.setContentView(scroll);
        applyEdgeToEdgePage(a, scroll, 0, 0, 0, 0);
        return root;
    }

    /** 一张卡片：可选标题 + 可选一行说明，返回卡片容器（line=vertical）。 */
    public static LinearLayout card(Context c, String title, String desc) {
        LinearLayout box = new LinearLayout(c);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setBackground(round(CARD, STROKE, 18, c));
        int p = dp(c, 16);
        box.setPadding(p, dp(c, 14), p, dp(c, 14));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.bottomMargin = dp(c, 12);
        box.setLayoutParams(lp);

        if (title != null) {
            TextView t = new TextView(c);
            t.setText(title);
            t.setTextSize(15f);
            t.setTextColor(TEXT);
            t.setTypeface(t.getTypeface(), android.graphics.Typeface.BOLD);
            box.addView(t);
        }
        if (desc != null) {
            TextView d = new TextView(c);
            d.setText(desc);
            d.setTextSize(12.5f);
            d.setTextColor(SUB);
            d.setPadding(0, dp(c, 6), 0, 0);
            d.setLineSpacing(dp(c, 3), 1f);
            box.addView(d);
        }
        return box;
    }

    /** 卡片里的一行：左标题（可带一行说明），右箭头；可点。 */
    public static View row(Context c, String title, String desc, View.OnClickListener click) {
        LinearLayout r = new LinearLayout(c);
        r.setOrientation(LinearLayout.HORIZONTAL);
        r.setGravity(Gravity.CENTER_VERTICAL);
        int p = dp(c, 14);
        r.setPadding(dp(c, 4), p, dp(c, 4), p);
        /*
         * ⚠️ 必须显式 MATCH_PARENT。
         * 默认是 WRAP_CONTENT，于是在卡片里这一行只有"标题+箭头"那么宽 ——
         * 点卡片空白处没反应，看起来就像"点了没用"（实测踩到过）。
         */
        r.setLayoutParams(new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        LinearLayout col = new LinearLayout(c);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setLayoutParams(new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        TextView t = new TextView(c);
        t.setText(title);
        t.setTextSize(15f);
        t.setTextColor(TEXT);
        col.addView(t);
        if (desc != null) {
            TextView d = new TextView(c);
            d.setText(desc);
            d.setTextSize(12.5f);
            d.setTextColor(SUB);
            d.setPadding(0, dp(c, 3), 0, 0);
            col.addView(d);
        }
        r.addView(col);

        TextView arrow = new TextView(c);
        arrow.setText("›");
        arrow.setTextSize(18f);
        arrow.setTextColor(SUB);
        arrow.setPadding(dp(c, 10), 0, dp(c, 2), 0);
        r.addView(arrow);

        if (click != null) {
            r.setOnClickListener(click);
            // 按压反馈：透明底 + 水波纹（原来只是一个全透明的空 drawable，点了没任何变化）
            r.setBackground(round(0x00000000, 0, 10, c));
            press(r, 10);
        }
        return r;
    }

    /** 主按钮（强调色描边，不填充，跟 DSH 的次级按钮一致）。 */
    public static TextView button(Context c, String text, boolean primary, View.OnClickListener click) {
        return primary ? primaryButton(c, text, click) : secondaryButton(c, text, click);
    }

    /** 一行小字状态（带颜色）。 */
    public static TextView status(Context c, String text, int color) {
        TextView t = new TextView(c);
        t.setText(text);
        t.setTextSize(13f);
        t.setTextColor(color);
        t.setLineSpacing(dp(c, 3), 1f);
        t.setPadding(0, dp(c, 6), 0, dp(c, 2));
        // 同上：不占满宽度的话长句会不换行/被截断
        t.setLayoutParams(new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        return t;
    }

    /** 是否打开状态用的小圆点 + 文案。 */
    public static String onOff(boolean on) {
        return on ? "● 已开启" : "○ 已关闭";
    }

    /**
     * 输入框 / 代码块底色（圆角 + 描边），随主题走。
     *
     * <p>已经建好的输入框用 {@link #styleInput}，新写的可以直接拿它当 background。
     */
    public static android.graphics.drawable.GradientDrawable inputBg(Context c) {
        return round(FIELD, STROKE, 8, c);
    }

    /**
     * 把一个输入框统一成当前主题：**底色 + 文字色 + 提示色 + 光标 + 选中高亮**。
     *
     * <p>为什么四项都要设：这个 App 刻意不引 appcompat/Material，EditText 的默认文字色
     * 来自系统主题（深色），只改底不改字就会变成"浅底白字"，同样看不见。
     * 用户在「中转站」页截图报的"黑底看不见字"就是漏了这一组。
     */
    public static void styleInput(android.widget.EditText et) {
        if (et == null) return;
        Context c = et.getContext();
        et.setBackground(inputBg(c));
        et.setTextColor(TEXT);
        et.setHintTextColor(SUB);
        try {
            et.setHighlightColor(0x552F6FEB);
        } catch (Throwable ignore) { }
    }

    /**
     * 分组标题 —— 给「手机权限」这类卡片很多（十几张）的页面分块用。
     *
     * <p>刻意做得**比卡片标题轻**（13sp、强调色、无底色）：它只负责说"下面换一类了"，
     * 做成大标题的话整页会变成一堆标题互相打架，反而更乱。
     */
    public static TextView section(Context c, String text) {
        TextView t = new TextView(c);
        t.setText(text);
        t.setTextSize(13f);
        t.setTextColor(ACCENT);
        t.setTypeface(t.getTypeface(), android.graphics.Typeface.BOLD);
        t.setLetterSpacing(0.06f);
        t.setPadding(dp(c, 4), dp(c, 12), 0, dp(c, 8));
        t.setLayoutParams(new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        return t;
    }
}
