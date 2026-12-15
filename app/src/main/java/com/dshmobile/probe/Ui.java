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

/** Shared native palette. Keep the WebView canvas color independent of the control surfaces. */
public final class Ui {
    public static int BG, CARD, STROKE, TEXT, SUB, ACCENT, WARN, FIELD, PAGE;
    static final int RADIUS = 28;
    static final float HEAD = 20f, BODY = 15f, CAPTION = 12.5f;
    static { applyTheme(false); }

    static final String KEY_LIGHT = "dsh_theme_light";

    private static boolean light = false;

    public static boolean isLight() {
        return light;
    }

    /** 首次启动先用系统主题，DSH 上报后以其选择为准。 */
    public static boolean dshIsLight(Context c) {
        try {
            return c.getSharedPreferences(DshService.PREFS, Context.MODE_PRIVATE)
                    .getBoolean(KEY_LIGHT, (c.getResources().getConfiguration().uiMode
                            & android.content.res.Configuration.UI_MODE_NIGHT_MASK)
                            == android.content.res.Configuration.UI_MODE_NIGHT_NO);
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

    public static void applyTheme(Context c) { applyTheme(dshIsLight(c)); }

    public static void applyTheme(boolean value) {
        light = value;
        BG = light ? 0xfff2f1ee : 0xff05070b;
        CARD = light ? 0xfffdfdfc : 0xff14171d;
        STROKE = light ? 0xffdcdce0 : 0xff303540;
        TEXT = light ? 0xff121318 : 0xfff1f2f5;
        SUB = light ? 0xff60636a : 0xffa8afba;
        ACCENT = light ? 0xff345477 : 0xffadc8e5;
        WARN = light ? 0xffad343a : 0xffff9496;
        FIELD = light ? 0xffeeedea : 0xff21252d;
        PAGE = light ? Color.WHITE : 0xff17181b;
    }

    public static void applySystemBars(Context c) {
        if (!(c instanceof android.app.Activity)) return;
        android.view.Window w = ((android.app.Activity)c).getWindow();
        View decor = w.getDecorView();
        decor.setBackgroundColor(BG);
        if (android.os.Build.VERSION.SDK_INT >= 30) {
            w.setDecorFitsSystemWindows(false);
            w.setStatusBarColor(Color.TRANSPARENT);
            w.setNavigationBarColor(Color.TRANSPARENT);
            w.setNavigationBarContrastEnforced(false);
            w.setStatusBarContrastEnforced(false);
            android.view.WindowInsetsController ctrl = w.getInsetsController();
            int mask = android.view.WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS
                    | android.view.WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS;
            if (ctrl != null) ctrl.setSystemBarsAppearance(light ? mask : 0, mask);
        } else {
            int mask = View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR;
            if (android.os.Build.VERSION.SDK_INT >= 26) mask |= View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR;
            int flags = decor.getSystemUiVisibility();
            decor.setSystemUiVisibility(light ? flags | mask : flags & ~mask);
            w.setStatusBarColor(BG);
            w.setNavigationBarColor(light && android.os.Build.VERSION.SDK_INT < 26 ? 0xff26282e : BG);
        }
    }

    private Ui() { }

    /* ═════ 统一构件（UI 全面优化新增；已有方法签名一个没动）═════ */

    private static final int MATCH = ViewGroup.LayoutParams.MATCH_PARENT;
    private static final int WRAP = ViewGroup.LayoutParams.WRAP_CONTENT;

    /** “已授权 / 正常”的绿色，随主题（深色亮绿、浅色深绿）。 */
    public static int ok() {
        return light ? 0xff206b4a : 0xff82cba5;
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

    /** Independent heading for custom panels. */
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
        box.setBackground(round(CARD, 0, RADIUS, c));
        box.setPadding(0, dp(c, 4), 0, dp(c, 4));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(MATCH, WRAP);
        lp.bottomMargin = dp(c, 12);
        box.setLayoutParams(lp);
        return box;
    }

    public static TextView iconBadge(Context c, String glyph, int color) {
        TextView t = new TextView(c);
        t.setBackground(new LineIcon(c, glyph, color == ACCENT ? TEXT : color, 22));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(dp(c,22),dp(c,22));
        lp.rightMargin = dp(c,14);
        t.setLayoutParams(lp);
        t.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        return t;
    }

    /** 把一个 TextView 刷成状态胶囊（可反复调用以更新状态）。 */
    public static void stylePill(TextView t, String text, int color) {
        Context c = t.getContext();
        t.setText(text);
        t.setTextSize(12f);
        t.setTextColor(color);
        t.setGravity(Gravity.CENTER);
        t.setSingleLine(true);
        t.setMaxWidth(dp(c, 116));
        t.setEllipsize(android.text.TextUtils.TruncateAt.END);
        t.setPadding(dp(c, 9), dp(c, 3), dp(c, 10), dp(c, 3));
        t.setBackground(round(tint(color, 0x16), 0, 20, c));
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
        v.setBackgroundColor(tint(SUB, 28));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(MATCH, Math.max(1, dp(c, 0.5f)));
        lp.leftMargin = dp(c, 64);
        lp.rightMargin = dp(c, 16);
        v.setLayoutParams(lp);
        return v;
    }

    /** 右侧小箭头。 */
    public static TextView chevron(Context c) {
        TextView t = iconBadge(c,"next",SUB);
        t.setLayoutParams(new LinearLayout.LayoutParams(dp(c,17),dp(c,17)));
        return t;
    }

    /** 说明小字（12.5sp 次要色），可放进卡片。 */
    public static TextView hint(Context c, String text) {
        TextView t = new TextView(c);
        t.setText(text);
        t.setTextSize(CAPTION);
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
        t.setTextSize(BODY);
        t.setTextColor(title != null && title.startsWith("删除") ? WARN : TEXT);
        col.addView(t);
        TextView d = new TextView(c);
        d.setText(desc == null ? "" : desc);
        d.setTextSize(CAPTION);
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
    static void settingsRow(View view, boolean nested) {
        LinearLayout row = (LinearLayout) view;
        Context c = row.getContext();
        LinearLayout labels = (LinearLayout) row.getChildAt(1);
        TextView title = (TextView) labels.getChildAt(0);
        title.setTextSize(nested ? 14 : 16);
        if (!nested) {
            title.setTypeface(android.graphics.Typeface.create("sans-serif-medium",android.graphics.Typeface.NORMAL));
            return;
        }
        View icon = row.getChildAt(0);
        icon.getLayoutParams().width = icon.getLayoutParams().height = dp(c,18);
        icon.setAlpha(.72f);
        ((TextView) labels.getChildAt(1)).setTextSize(12);
        row.setMinimumHeight(dp(c,48));
        row.setPadding(dp(c,13),dp(c,9),dp(c,12),dp(c,9));
    }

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

    private static TextView action(Context c, String title, boolean primary, boolean compact,
                                   View.OnClickListener click) {
        TextView b = new TextView(c);
        b.setText(title);
        b.setTextSize(compact ? 13.5f : 14.5f);
        b.setGravity(Gravity.CENTER);
        b.setMinHeight(dp(c,44));
        int x = dp(c,compact ? 5 : 14);
        b.setPadding(x,dp(c,8),x,dp(c,8));
        boolean danger = title.startsWith("删除") || title.startsWith("清空") || title.equals("中止") || title.startsWith("停止全部");
        int fg = danger ? WARN : primary ? ACCENT : TEXT;
        b.setTextColor(new android.content.res.ColorStateList(
                new int[][]{{-android.R.attr.state_enabled},{}},new int[]{tint(fg,128),fg}));
        b.setBackground(round(danger ? tint(WARN,25) : primary ? tint(ACCENT,32) : FIELD,primary ? tint(ACCENT,60) : 0,24,c));
        if (click != null) b.setOnClickListener(click);
        press(b,24);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(compact ? 0 : MATCH,WRAP,compact ? 1f : 0);
        if (compact) lp.rightMargin = dp(c,6); else lp.topMargin = dp(c,10);
        b.setLayoutParams(lp);
        return b;
    }

    public static TextView primaryButton(Context c, String t, View.OnClickListener click) {
        return action(c,t,true,false,click);
    }
    public static TextView secondaryButton(Context c, String t, View.OnClickListener click) {
        return action(c,t,false,false,click);
    }
    public static TextView inlineButton(Context c, String t, boolean on, View.OnClickListener click) {
        return action(c,t,on,true,click);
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

    public static TextView chip(Context c, String text, boolean on, View.OnClickListener click) {
        TextView t = action(c,text,on,true,click);
        t.setSelected(on);
        return t;
    }

    static android.content.res.ColorStateList checkedColors(int on, int off) {
        return new android.content.res.ColorStateList(new int[][]{{android.R.attr.state_checked},{}},
                new int[]{on,off});
    }

    public static void styleSwitch(android.widget.Switch sw) {
        sw.setTextSize(BODY);
        sw.setTextColor(TEXT);
        sw.setMinHeight(dp(sw.getContext(),48));
        sw.setSwitchPadding(dp(sw.getContext(),12));
        Context c = sw.getContext();
        sw.setTrackTintList(null);
        sw.setThumbTintList(null);
        sw.setShowText(false);
        sw.setSplitTrack(false);
        sw.setSwitchMinWidth(dp(c,44));
        sw.setBackground(null);
        press(sw,14);
        sw.setTrackDrawable(switchPart(c,false));
        sw.setThumbDrawable(switchPart(c,true));
    }

    private static android.graphics.drawable.Drawable switchPart(Context c, boolean thumb) {
        android.graphics.drawable.StateListDrawable states = new android.graphics.drawable.StateListDrawable();
        for (boolean on : new boolean[]{true,false}) {
            int fill = thumb ? (on || light ? Color.WHITE : SUB) : (on ? ACCENT : STROKE);
            GradientDrawable shape = new GradientDrawable() {
                @Override public boolean getPadding(android.graphics.Rect padding) {
                    if (thumb) return super.getPadding(padding);
                    int edge = dp(c,3);
                    padding.set(edge,0,edge,0);
                    return true;
                }
            };
            shape.setColor(fill);
            shape.setCornerRadius(dp(c,14));
            shape.setSize(dp(c,thumb ? 18 : 44),dp(c,thumb ? 18 : 24));
            states.addState(on ? new int[]{android.R.attr.state_checked} : new int[0],
                    thumb ? new android.graphics.drawable.InsetDrawable(shape,dp(c,3)) : shape);
        }
        return states;
    }

    static TextView badge(LinearLayout card, String value) {
        Context c = card.getContext();
        View title = card.getChildAt(0);
        card.removeViewAt(0);
        LinearLayout head = new LinearLayout(c);
        head.setGravity(Gravity.CENTER_VERTICAL);
        head.addView(title,new LinearLayout.LayoutParams(0,WRAP,1));
        TextView tag = pill(c,value,ACCENT);
        head.addView(tag);
        card.addView(head,0);
        return tag;
    }

    static TextView operation(Context c,String icon,String title,View.OnClickListener click) {
        TextView row = new TextView(c);
        row.setText(title);
        row.setTextColor(title.startsWith("停止") ? WARN : TEXT);
        row.setTextSize(14);
        row.setMinHeight(dp(c,50));
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(0,dp(c,8),0,dp(c,8));
        row.setCompoundDrawablePadding(dp(c,10));
        row.setCompoundDrawablesRelative(new LineIcon(c,icon,ACCENT,18),null,
                new LineIcon(c,"next",SUB,15),null);
        if (click != null) row.setOnClickListener(click);
        press(row,14);
        row.setLayoutParams(new LinearLayout.LayoutParams(MATCH,WRAP));
        return row;
    }

    static LinearLayout pair(Context c,View left,View right) {
        LinearLayout row = buttonRow(c);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0,WRAP,1);
        lp.rightMargin = dp(c,8);
        row.addView(left,lp);
        row.addView(right,new LinearLayout.LayoutParams(0,WRAP,1));
        return row;
    }

    static View toggle(Context c,boolean checked,String title,String desc,View.OnClickListener click) {
        android.widget.Switch sw = new android.widget.Switch(c);
        styleSwitch(sw);
        sw.setChecked(checked);
        sw.setClickable(false);
        sw.setFocusable(false);
        LinearLayout row = item(c,"settings",ACCENT,title,desc,sw,click);
        row.setPadding(0,dp(c,5),0,dp(c,5));
        return row;
    }

    static int columns(Context c) {
        android.content.res.Configuration config = c.getResources().getConfiguration();
        return Math.max(2,Math.min(7,(int)((config.screenWidthDp-32)/Math.max(78,68*config.fontScale))));
    }

    static void fold(TextView tip) {
        String full = tip.getText().toString();
        String shortText = full.split("\\n")[0] + "   ·   展开";
        tip.setText(shortText);
        tip.setMinHeight(dp(tip.getContext(),44));
        tip.setOnClickListener(v -> tip.setText(shortText.contentEquals(tip.getText())
                ? full + "   ·   收起" : shortText));
        press(tip,14);
    }

    static void console(TextView log) {
        Context c = log.getContext();
        log.setTextSize(12);
        log.setTypeface(android.graphics.Typeface.MONOSPACE);
        log.setBackground(round(0xff0b111c,0xff243244,16,c));
        log.setTextColor(0xffc1d7ec);
        int p = dp(c,12);
        log.setPadding(p,p,p,p);
    }

    /** 状态色：开=ok()，关=SUB。 */
    public static int stateColor(boolean on) {
        return on ? ok() : SUB;
    }

    static LinearLayout navigation(Context c, String title, String subtitle, View.OnClickListener back) {
        LinearLayout col = new LinearLayout(c);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setPadding(0,0,0,dp(c,10));
        LinearLayout bar = new LinearLayout(c);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        if (back != null) {
            android.widget.ImageView b = new android.widget.ImageView(c);
            b.setImageDrawable(new LineIcon(c,"back",TEXT,20));
            int inset = dp(c,14);
            b.setPadding(inset,inset,inset,inset);
            b.setScaleType(android.widget.ImageView.ScaleType.CENTER);
            b.setContentDescription("返回");
            b.setOnClickListener(back);
            press(b,24);
            bar.addView(b,dp(c,48),dp(c,48));
        }
        TextView t = new TextView(c);
        t.setText(title);
        t.setTextColor(TEXT);
        t.setTextSize(HEAD);
        t.setMinHeight(dp(c,48));
        t.setGravity(Gravity.CENTER_VERTICAL);
        bar.addView(t);
        col.addView(bar);
        if (subtitle != null && !subtitle.isEmpty()) {
            TextView d = hint(c,subtitle);
            d.setPadding(dp(c,12),0,dp(c,10),dp(c,4));
            col.addView(d);
        }
        return col;
    }

    /** A single non-scrolling inset owner. Padding never accumulates on IME or rotation events. */
    private static void applyEdgeToEdgePage(android.app.Activity a, View target,
                                             int l,int t,int r,int b) {
        target.setPadding(l,t,r,b);
        a.getWindow().setSoftInputMode(android.view.WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
        if (android.os.Build.VERSION.SDK_INT < 30) return;
        target.setOnApplyWindowInsetsListener((v,insets) -> {
            android.graphics.Insets sys = insets.getInsets(android.view.WindowInsets.Type.systemBars()
                    | android.view.WindowInsets.Type.displayCutout() | android.view.WindowInsets.Type.ime());
            v.setPadding(l+sys.left,t+sys.top,r+sys.right,b+sys.bottom);
            return insets;
        });
        target.requestApplyInsets();
    }

    public static LinearLayout scaffold(android.app.Activity a, String title, String subtitle,
                                        View.OnClickListener back) {
        LinearLayout frame = fixedPage(a,title,subtitle,back);
        ScrollView scroll = new ScrollView(a);
        scroll.setFillViewport(true);
        frame.addView(scroll,new LinearLayout.LayoutParams(MATCH,0,1f));
        LinearLayout root = new LinearLayout(a);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(0,0,0,dp(a,18));
        scroll.addView(root);
        return root;
    }

    public static LinearLayout fixedPage(android.app.Activity a, String title, String subtitle,
                                         View.OnClickListener back) {
        LinearLayout root = new LinearLayout(a);
        root.setBackgroundColor(BG);
        root.setOrientation(LinearLayout.VERTICAL);
        if (title != null || back != null) {
            LinearLayout nav = navigation(a,title,subtitle,back);
            root.addView(nav);
            if (nav.getChildCount() > 1) {
                View description = nav.getChildAt(1);
                root.addOnLayoutChangeListener((view,l,t,r,b,ol,ot,or,ob) -> {
                    int h = b-t-view.getPaddingTop()-view.getPaddingBottom();
                    description.setVisibility(h < dp(a,420) ? View.GONE : View.VISIBLE);
                });
            }
        }
        int h = dp(a,16);
        a.setContentView(root);
        applyEdgeToEdgePage(a,root,h,dp(a,4),h,dp(a,8));
        return root;
    }

    /** In landscape or with the keyboard open, keep filters scrollable above a usable list. */
    static LinearLayout listControls(LinearLayout root) {
        Context c = root.getContext();
        ScrollView viewport = new ScrollView(c) {
            @Override protected void onMeasure(int width,int height) {
                int available = root.getMeasuredHeight();
                if (MeasureSpec.getMode(height) != MeasureSpec.UNSPECIFIED)
                    available = MeasureSpec.getSize(height);
                int limit = Math.max(dp(c,52),available/2);
                super.onMeasure(width,MeasureSpec.makeMeasureSpec(limit,MeasureSpec.AT_MOST));
            }
        };
        LinearLayout controls = new LinearLayout(c);
        controls.setOrientation(LinearLayout.VERTICAL);
        viewport.addView(controls);
        root.addView(viewport,new LinearLayout.LayoutParams(MATCH,WRAP));
        return controls;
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
        return light ? 0x1f596572 : 0x25a6bcde;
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
        if (v == null || v.getBackground() instanceof android.graphics.drawable.RippleDrawable) return;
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

    public static LinearLayout page(android.app.Activity a, String title, View.OnClickListener back) {
        return scaffold(a,title,null,back);
    }

    /** 一张卡片：可选标题 + 可选一行说明，返回卡片容器（line=vertical）。 */
    public static LinearLayout card(Context c, String title, String desc) {
        LinearLayout box = new LinearLayout(c);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setBackground(round(CARD, 0, RADIUS, c));
        int p = dp(c, 19);
        box.setPadding(p, dp(c, 14), p, dp(c, 14));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.bottomMargin = dp(c, 12);
        box.setLayoutParams(lp);

        if (title != null) {
            TextView t = new TextView(c);
            t.setText(title);
            t.setTextSize(BODY);
            t.setTextColor(TEXT);
            t.setTypeface(t.getTypeface(), android.graphics.Typeface.BOLD);
            box.addView(t);
        }
        if (desc != null) {
            TextView d = new TextView(c);
            d.setText(desc);
            d.setTextSize(CAPTION);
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
        t.setTextSize(BODY);
        t.setTextColor(title != null && title.startsWith("删除") ? WARN : TEXT);
        col.addView(t);
        if (desc != null) {
            TextView d = new TextView(c);
            d.setText(desc);
            d.setTextSize(CAPTION);
            d.setTextColor(SUB);
            d.setPadding(0, dp(c, 3), 0, 0);
            col.addView(d);
        }
        r.addView(col);

        r.addView(chevron(c));
        r.setMinimumHeight(dp(c,52));

        if (click != null) {
            r.setOnClickListener(click);
            // 按压反馈：透明底 + 水波纹（原来只是一个全透明的空 drawable，点了没任何变化）
            r.setBackground(round(0x00000000, 0, 10, c));
            press(r, 10);
        }
        return r;
    }

    /** Full-width primary or secondary action. */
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
        return round(FIELD, 0, 17, c);
    }

    /**
     * 把一个输入框统一成当前主题：**底色 + 文字色 + 提示色 + 光标 + 选中高亮**。
     *
     * <p>为什么四项都要设：这个 App 刻意不引 appcompat/Material，EditText 的默认文字色
     * 来自系统主题（深色），只改底不改字就会变成"浅底白字"，同样看不见。
     * 用户在「中转站」页截图报的"黑底看不见字"就是漏了这一组。
     */
    static ScrollView logViewport(Context c) {
        return new ScrollView(c) {
            @Override public boolean dispatchTouchEvent(android.view.MotionEvent event) {
                if (event.getActionMasked() == android.view.MotionEvent.ACTION_DOWN
                        && (canScrollVertically(1) || canScrollVertically(-1)))
                    getParent().requestDisallowInterceptTouchEvent(true);
                return super.dispatchTouchEvent(event);
            }
        };
    }

    static void codeBlock(TextView t) {
        Context c = t.getContext();
        t.setBackground(inputBg(c));
        int p = dp(c,14);
        t.setPadding(p,p,p,p);
        t.setTextColor(TEXT);
    }

    public static void styleInput(android.widget.EditText et) {
        if (et == null) return;
        Context c = et.getContext();
        android.graphics.drawable.StateListDrawable field = new android.graphics.drawable.StateListDrawable();
        field.addState(new int[]{android.R.attr.state_focused},round(FIELD,ACCENT,17,c));
        field.addState(new int[]{},inputBg(c));
        et.setBackground(field);
        et.setMinHeight(dp(c,48));
        et.setPadding(dp(c,14),dp(c,10),dp(c,14),dp(c,10));
        if (android.os.Build.VERSION.SDK_INT >= 29) {
            android.graphics.drawable.Drawable cursor = et.getTextCursorDrawable();
            if (cursor != null) { cursor.mutate().setTint(ACCENT); et.setTextCursorDrawable(cursor); }
        }
        et.setTextColor(TEXT);
        et.setHintTextColor(SUB);
        try {
            et.setHighlightColor(tint(ACCENT,78));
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
