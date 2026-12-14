package com.dshmobile.probe;

import android.content.Context;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.text.Editable;
import android.text.Spanned;
import android.text.TextUtils;
import android.text.TextWatcher;
import android.text.style.ForegroundColorSpan;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

/** 初始化界面：视觉均衡的品牌头 + 三步进度条 + 迷你终端日志框 + 底部快捷操作。 */
final class InitLog {
    private InitLog() { }

    /** 日志 TextView 排版 + 按行着色（只加 span，不改文本）。sub = 次要文字色。 */
    static void styleLog(TextView out, boolean light, int sub) {
        final Context c = out.getContext();
        out.setTypeface(Typeface.MONOSPACE);
        out.setTextSize(11.2f);
        out.setPadding(InitUi.dp(c, 12), InitUi.dp(c, 10), InitUi.dp(c, 12), InitUi.dp(c, 12));
        out.setLineSpacing(InitUi.dp(c, 2), 1.05f);
        out.addTextChangedListener(new Colorizer(light, sub));
    }

    /**
     * 均衡现代感初始化主屏（顶部品牌徽章 + 三阶段步骤条与进度条 + 迷你终端日志窗 + 等宽操作栏 + 底部说明）。
     * 外层套可滚动容器，确保小屏或报错卡片展开时顶部绝不向上越过状态栏。
     */
    static View buildCompactPanel(
            Context c, android.widget.ScrollView outputScroll, TextView out,
            TextView statusBar, final View retry,
            Runnable onRestart, Runnable onTerminal, Runnable onSettings,
            int base, boolean light) {
        final int ink = InitUi.ink(light);
        final int sub = InitUi.dim(light);
        final int accent = InitUi.accent(light);
        final int cardFill = InitUi.cardFill(base, light);
        final int cardStroke = InitUi.blend(base, ink, light ? 0.11f : 0.15f);
        final int termBg = light ? 0xFFF3F5F8 : 0xFF0A0D13;
        final int termHeadBg = light ? 0xFFE9EDF3 : 0xFF131822;
        final int termStroke = InitUi.blend(base, ink, light ? 0.11f : 0.14f);

        final InitUi.Refs refs = (statusBar != null && statusBar.getTag() instanceof InitUi.Refs)
                ? (InitUi.Refs) statusBar.getTag() : null;

        final LinearLayout backdrop = new LinearLayout(c);
        backdrop.setOrientation(LinearLayout.VERTICAL);
        backdrop.setGravity(Gravity.CENTER);
        backdrop.setBackgroundColor(base);
        int padH = InitUi.dp(c, 20);
        int padV = InitUi.dp(c, 22);
        backdrop.setPadding(padH, padV, padH, padV);

        /* ═══════════ 1. 顶部品牌视觉区（居中均衡）═══════════ */
        LinearLayout hero = new LinearLayout(c);
        hero.setOrientation(LinearLayout.VERTICAL);
        hero.setGravity(Gravity.CENTER_HORIZONTAL);

        // 发光圆角图标徽章
        FrameLayout iconRing = new FrameLayout(c);
        iconRing.setBackground(InitUi.round(
                InitUi.blend(base, accent, light ? 0.10f : 0.16f),
                InitUi.blend(base, accent, light ? 0.28f : 0.36f),
                InitUi.dp(c, 18), InitUi.dp(c, 1)));
        iconRing.setPadding(InitUi.dp(c, 8), InitUi.dp(c, 8), InitUi.dp(c, 8), InitUi.dp(c, 8));
        iconRing.setElevation(InitUi.dp(c, 4));
        ImageView iconIv = new ImageView(c);
        try {
            int res = IconSwitcher.iconRes(c);
            iconIv.setImageResource(res != 0 ? res : R.mipmap.ic_launcher);
        } catch (Throwable t) {
            iconIv.setImageResource(R.mipmap.ic_launcher);
        }
        iconIv.setScaleType(ImageView.ScaleType.FIT_CENTER);
        iconRing.addView(iconIv, new FrameLayout.LayoutParams(
                InitUi.dp(c, 42), InitUi.dp(c, 42), Gravity.CENTER));
        hero.addView(iconRing, new LinearLayout.LayoutParams(
                InitUi.dp(c, 58), InitUi.dp(c, 58)));

        // 品牌名
        TextView brand = new TextView(c);
        brand.setText(BuildConfig.APP_BRAND);
        brand.setTextSize(22f);
        brand.setTypeface(Typeface.DEFAULT_BOLD);
        brand.setTextColor(ink);
        brand.setLetterSpacing(0.04f);
        LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        blp.topMargin = InitUi.dp(c, 10);
        hero.addView(brand, blp);

        // 实时状态胶囊副标题（带呼吸圆点）
        LinearLayout subRow = new LinearLayout(c);
        subRow.setOrientation(LinearLayout.HORIZONTAL);
        subRow.setGravity(Gravity.CENTER_VERTICAL);
        subRow.setPadding(InitUi.dp(c, 12), InitUi.dp(c, 5), InitUi.dp(c, 12), InitUi.dp(c, 5));
        subRow.setBackground(InitUi.round(cardFill, cardStroke, InitUi.dp(c, 999), InitUi.hair(c)));
        View heroDot = InitUi.newDot(c, light);
        LinearLayout.LayoutParams hdlp = new LinearLayout.LayoutParams(InitUi.dp(c, 7), InitUi.dp(c, 7));
        hdlp.rightMargin = InitUi.dp(c, 7);
        subRow.addView(heroDot, hdlp);
        TextView heroSub = new TextView(c);
        heroSub.setText("正在准备本地运行环境…");
        heroSub.setTextSize(12f);
        heroSub.setTextColor(sub);
        heroSub.setSingleLine(true);
        heroSub.setEllipsize(TextUtils.TruncateAt.END);
        subRow.addView(heroSub, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        LinearLayout.LayoutParams srlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        srlp.topMargin = InitUi.dp(c, 8);
        hero.addView(subRow, srlp);

        // 环境信息小标签行（ARM64 · 容器 · 内核版本）
        LinearLayout chipsRow = new LinearLayout(c);
        chipsRow.setOrientation(LinearLayout.HORIZONTAL);
        chipsRow.setGravity(Gravity.CENTER);
        String kVer = KernelUpgrade.installedVersion(c);
        if (kVer == null || kVer.isEmpty()) kVer = KernelUpgrade.BUNDLED_VERSION;
        chipsRow.addView(metaChip(c, "ARM64", base, sub, light, false));
        chipsRow.addView(metaChip(c, Env.IS_SU ? "零 proot · glibc 直跑" : "Ubuntu proot", base, sub, light, false));
        chipsRow.addView(metaChip(c, "DSH " + kVer, base, accent, light, true));
        LinearLayout.LayoutParams crlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        crlp.topMargin = InitUi.dp(c, 9);
        crlp.bottomMargin = InitUi.dp(c, 16);
        hero.addView(chipsRow, crlp);

        backdrop.addView(hero, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        /* ═══════════ 2. 居中主卡片 ═══════════ */
        final LinearLayout card = new LinearLayout(c);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackground(InitUi.round(cardFill, cardStroke, InitUi.dp(c, 22), InitUi.hair(c)));
        card.setElevation(InitUi.dp(c, 3));
        int cp = InitUi.dp(c, 16);
        card.setPadding(cp, InitUi.dp(c, 16), cp, InitUi.dp(c, 15));

        // 2a. 三阶段步骤条（容器检查 → 启动引擎 → 加载界面）
        String[] stepNames = {"容器自检", "启动引擎", "加载界面"};
        View[] stepDots = new View[3];
        TextView[] stepLabels = new TextView[3];
        View[] stepLines = new View[2];
        LinearLayout stepper = new LinearLayout(c);
        stepper.setOrientation(LinearLayout.HORIZONTAL);
        stepper.setGravity(Gravity.CENTER_VERTICAL);
        for (int i = 0; i < 3; i++) {
            LinearLayout item = new LinearLayout(c);
            item.setOrientation(LinearLayout.HORIZONTAL);
            item.setGravity(Gravity.CENTER_VERTICAL);
            View sd = InitUi.newDot(c, light);
            LinearLayout.LayoutParams sdl = new LinearLayout.LayoutParams(
                    InitUi.dp(c, 7), InitUi.dp(c, 7));
            sdl.rightMargin = InitUi.dp(c, 5);
            item.addView(sd, sdl);
            TextView sl = new TextView(c);
            sl.setText(stepNames[i]);
            sl.setTextSize(11.5f);
            sl.setTextColor(i == 0 ? ink : sub);
            sl.setTypeface(Typeface.DEFAULT, i == 0 ? Typeface.BOLD : Typeface.NORMAL);
            item.addView(sl);
            stepDots[i] = sd;
            stepLabels[i] = sl;
            stepper.addView(item);

            if (i < 2) {
                View line = new View(c);
                line.setBackgroundColor(InitUi.blend(base, ink, 0.16f));
                LinearLayout.LayoutParams llp = new LinearLayout.LayoutParams(
                        0, InitUi.dp(c, 1.5f), 1f);
                llp.leftMargin = InitUi.dp(c, 8);
                llp.rightMargin = InitUi.dp(c, 8);
                stepper.addView(line, llp);
                stepLines[i] = line;
            }
        }
        card.addView(stepper, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        // 2b. 细进度条轨道
        FrameLayout track = new FrameLayout(c);
        track.setBackground(InitUi.round(InitUi.blend(base, ink, light ? 0.08f : 0.12f),
                0, InitUi.dp(c, 999), 0));
        View fill = new View(c);
        fill.setBackground(InitUi.round(accent, 0, InitUi.dp(c, 999), 0));
        track.addView(fill, new FrameLayout.LayoutParams(InitUi.dp(c, 28), InitUi.dp(c, 4)));
        LinearLayout.LayoutParams trlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, InitUi.dp(c, 4));
        trlp.topMargin = InitUi.dp(c, 10);
        card.addView(track, trlp);

        // 2c. 失败提示卡（默认 GONE，挂在 statusBar.tag 上）
        if (refs != null) {
            final int warn = InitUi.warn(light);
            final LinearLayout errCard = new LinearLayout(c);
            errCard.setOrientation(LinearLayout.VERTICAL);
            errCard.setPadding(InitUi.dp(c, 12), InitUi.dp(c, 10), InitUi.dp(c, 12), InitUi.dp(c, 10));
            errCard.setBackground(InitUi.round(InitUi.blend(base, warn, 0.10f),
                    InitUi.blend(base, warn, 0.45f), InitUi.dp(c, 12), InitUi.hair(c)));
            errCard.setVisibility(View.GONE);

            final TextView errTitle = new TextView(c);
            errTitle.setText("初始化未就绪");
            errTitle.setTextSize(13f);
            errTitle.setTypeface(Typeface.DEFAULT_BOLD);
            errTitle.setTextColor(warn);
            errCard.addView(errTitle, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

            final TextView reason = new TextView(c);
            reason.setTextSize(12f);
            reason.setTextColor(ink);
            reason.setMaxLines(3);
            reason.setEllipsize(TextUtils.TruncateAt.END);
            final LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            rlp.topMargin = InitUi.dp(c, 4);
            errCard.addView(reason, rlp);

            final TextView btn = new TextView(c);
            btn.setText("重试");
            InitUi.stylePill(btn, base, warn, true, light);
            btn.setOnClickListener(v -> { if (retry != null) retry.performClick(); });
            btn.setOnLongClickListener(v -> retry != null && retry.performLongClick());
            final LinearLayout row = new LinearLayout(c);
            row.setGravity(Gravity.END);
            row.addView(btn, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
            final LinearLayout.LayoutParams wlp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            wlp.topMargin = InitUi.dp(c, 8);
            errCard.addView(row, wlp);

            refs.errCard = errCard;
            refs.errReason = reason;
            final LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            clp.topMargin = InitUi.dp(c, 12);
            card.addView(errCard, clp);
        }

        // 2d. 迷你终端日志窗（带红黄绿三色圆点顶栏 + 固定 196dp 可滚动内容）
        LinearLayout termBox = new LinearLayout(c);
        termBox.setOrientation(LinearLayout.VERTICAL);
        termBox.setBackground(InitUi.round(termBg, termStroke, InitUi.dp(c, 14), InitUi.hair(c)));
        termBox.setClipToOutline(true);

        LinearLayout termBar = new LinearLayout(c);
        termBar.setOrientation(LinearLayout.HORIZONTAL);
        termBar.setGravity(Gravity.CENTER_VERTICAL);
        termBar.setBackgroundColor(termHeadBg);
        termBar.setPadding(InitUi.dp(c, 12), InitUi.dp(c, 7), InitUi.dp(c, 12), InitUi.dp(c, 7));
        int[] lights = {0xFFFF5F56, 0xFFFFBD2E, 0xFF27C93F};
        for (int col : lights) {
            View ld = new View(c);
            GradientDrawable dg = new GradientDrawable();
            dg.setShape(GradientDrawable.OVAL);
            dg.setColor(col);
            ld.setBackground(dg);
            LinearLayout.LayoutParams ldl = new LinearLayout.LayoutParams(
                    InitUi.dp(c, 7), InitUi.dp(c, 7));
            ldl.rightMargin = InitUi.dp(c, 5);
            termBar.addView(ld, ldl);
        }
        TextView termTitle = new TextView(c);
        termTitle.setText("实时日志");
        termTitle.setTextSize(11f);
        termTitle.setTextColor(sub);
        termTitle.setPadding(InitUi.dp(c, 4), 0, 0, 0);
        termBar.addView(termTitle, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        TextView logTag = new TextView(c);
        logTag.setText("启动中");
        logTag.setTextSize(10.5f);
        logTag.setTextColor(accent);
        termBar.addView(logTag);
        termBox.addView(termBar, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        outputScroll.setVerticalScrollBarEnabled(true);
        out.setTextColor(ink);
        outputScroll.addView(out, new ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        termBox.addView(outputScroll, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, InitUi.dp(c, 196)));

        LinearLayout.LayoutParams tblp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        tblp.topMargin = InitUi.dp(c, 12);
        card.addView(termBox, tblp);

        // 2e. 底部三等分均衡操作按钮
        final LinearLayout actions = new LinearLayout(c);
        actions.setOrientation(LinearLayout.HORIZONTAL);
        actions.setGravity(Gravity.CENTER_VERTICAL);
        final LinearLayout.LayoutParams alp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        alp.topMargin = InitUi.dp(c, 14);

        actions.addView(equalAction(c, ">_ 终端", cardFill, sub, false, light, false,
                () -> { if (onTerminal != null) onTerminal.run(); }));
        actions.addView(equalAction(c, "⚙ 设置", cardFill, accent, false, light, false,
                () -> { if (onSettings != null) onSettings.run(); }));
        actions.addView(equalAction(c, "↻ 手动重启", cardFill, accent, true, light, true,
                () -> { if (onRestart != null) onRestart.run(); }));
        card.addView(actions, alp);

        backdrop.addView(card, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        /* ═══════════ 3. 底部平衡留白与说明 ═══════════ */
        TextView foot = new TextView(c);
        foot.setText("本地容器安全运行 · 会话与插件数据持久化保留");
        foot.setTextSize(11.5f);
        foot.setTextColor(InitUi.blend(base, sub, 0.72f));
        foot.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams flp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        flp.topMargin = InitUi.dp(c, 14);
        backdrop.addView(foot, flp);

        // 绑定动态驱动引用
        if (refs != null) {
            refs.heroSub = heroSub;
            refs.heroDot = heroDot;
            refs.logTag = logTag;
            refs.progressTrack = track;
            refs.progressFill = fill;
            refs.stepDots = stepDots;
            refs.stepLabels = stepLabels;
            refs.stepLines = stepLines;
            InitUi.progress(statusBar, 0.14f, light);
        }

        // 外层包一层 fillViewport ScrollView，防止内容偏高时顶部越出状态栏区域
        android.widget.ScrollView host = new android.widget.ScrollView(c);
        host.setBackgroundColor(base);
        host.setFillViewport(true);
        host.setClipToPadding(false);
        host.setOverScrollMode(View.OVER_SCROLL_NEVER);
        host.setVerticalScrollBarEnabled(false);
        host.addView(backdrop, new ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        return host;
    }

    private static TextView metaChip(Context c, String text, int base, int color,
                                     boolean light, boolean last) {
        TextView t = new TextView(c);
        t.setText(text);
        t.setTextSize(10.5f);
        t.setTextColor(color);
        t.setPadding(InitUi.dp(c, 9), InitUi.dp(c, 3), InitUi.dp(c, 9), InitUi.dp(c, 3));
        t.setBackground(InitUi.round(InitUi.blend(base, color, light ? 0.08f : 0.14f),
                InitUi.blend(base, color, light ? 0.22f : 0.28f),
                InitUi.dp(c, 999), InitUi.hair(c)));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.rightMargin = last ? 0 : InitUi.dp(c, 6);
        t.setLayoutParams(lp);
        return t;
    }

    private static TextView equalAction(Context c, String text, int cardFill, int tint,
                                        boolean solid, boolean light, boolean last, Runnable onClick) {
        TextView b = new TextView(c);
        b.setText(text);
        InitUi.stylePill(b, cardFill, tint, solid, light);
        b.setOnClickListener(v -> { if (onClick != null) onClick.run(); });
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        lp.rightMargin = last ? 0 : InitUi.dp(c, 8);
        b.setLayoutParams(lp);
        return b;
    }

    /** 保留旧签名兼容（如外部引用）。 */
    static LinearLayout container(Context c, TextView out, TextView statusBar, final View retry,
                                  int base, int ink, int sub, boolean light) {
        final LinearLayout col = new LinearLayout(c);
        col.setOrientation(LinearLayout.VERTICAL);
        col.addView(out, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        return col;
    }

    /** 按行首符号给日志分段着色；只加/删 ForegroundColorSpan，不改文本。 */
    private static final class Colorizer implements TextWatcher {
        private final int cFail, cOk, cWarn, cHead, cDim;
        private int from = -1, to = -1;
        private boolean busy;

        Colorizer(boolean light, int sub) {
            cFail = InitUi.warn(light);
            cOk = InitUi.ok(light);
            cWarn = light ? 0xFFB45309 : 0xFFFBBF24;
            cHead = InitUi.accent(light);
            cDim = sub;
        }

        @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) { }

        @Override public void onTextChanged(CharSequence s, int start, int before, int count) {
            final int e = start + count;
            if (from < 0 || start < from) from = start;
            if (e > to) to = e;
        }

        @Override public void afterTextChanged(Editable ed) {
            if (busy || from < 0) return;
            int a = from, b = to;
            from = -1;
            to = -1;
            busy = true;
            try {
                final int len = ed.length();
                if (a > len) a = len;
                if (b > len) b = len;
                while (a > 0 && ed.charAt(a - 1) != '\n') a--;
                while (b < len && ed.charAt(b) != '\n') b++;
                int ls = a;
                while (ls < len && ls <= b) {
                    int le = ls;
                    while (le < len && ed.charAt(le) != '\n') le++;
                    paint(ed, ls, le);
                    ls = le + 1;
                }
            } catch (Throwable ignore) {
            } finally {
                busy = false;
            }
        }

        private void paint(Editable ed, int ls, int le) {
            final ForegroundColorSpan[] old = ed.getSpans(ls, le, ForegroundColorSpan.class);
            for (ForegroundColorSpan o : old) ed.removeSpan(o);
            if (le <= ls) return;
            int i = ls;
            while (i < le && (ed.charAt(i) == ' ' || ed.charAt(i) == '\t')) i++;
            if (i >= le) return;
            final char ch = ed.charAt(i);
            int color = 0;
            if (ch == '\u274C') color = cFail;
            else if (ch == '\u2705' || ch == '\u2713') color = cOk;
            else if (ch == '\u26A0') color = cWarn;
            else if (ch == '\u00B7' || ch == '[') color = cDim;
            else if (ch == '\u2500' || ch == '=' || ch == '\uD83D'
                    || at(ed, i, le, "---") || at(ed, i, le, "TEST ") || at(ed, i, le, "Phase ")) {
                color = cHead;
            }
            if (color != 0) {
                ed.setSpan(new ForegroundColorSpan(color), ls, le, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            }
        }

        private static boolean at(Editable ed, int i, int le, String p) {
            final int n = p.length();
            if (i + n > le) return false;
            for (int k = 0; k < n; k++) {
                if (ed.charAt(i + k) != p.charAt(k)) return false;
            }
            return true;
        }
    }
}
