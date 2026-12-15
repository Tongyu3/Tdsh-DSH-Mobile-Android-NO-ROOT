package com.dshmobile.probe;

import android.content.Context;
import android.graphics.Typeface;
import android.text.Editable;
import android.text.Spanned;
import android.text.TextUtils;
import android.text.TextWatcher;
import android.text.style.ForegroundColorSpan;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.TextView;

/** 初始化界面：视觉均衡的品牌头 + 三步进度条 + 迷你终端日志框 + 底部快捷操作。 */
final class InitLog {
    private InitLog() { }

    /** 日志 TextView 排版 + 按行着色（只加 span，不改文本）。sub = 次要文字色。 */
    static void styleLog(TextView out, boolean light, int sub) {
        final Context c = out.getContext();
        out.setTypeface(Typeface.MONOSPACE);
        out.setTextSize(12f);
        out.setPadding(InitUi.dp(c, 20), InitUi.dp(c, 12), InitUi.dp(c, 20), InitUi.dp(c, 16));
        out.setLineSpacing(InitUi.dp(c, 2), 1.05f);
        if (out.getTag() instanceof Colorizer) out.removeTextChangedListener((Colorizer)out.getTag());
        Colorizer watcher = new Colorizer(light,sub);
        out.setTag(watcher);
        out.addTextChangedListener(watcher);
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
        final InitUi.Refs refs = (statusBar != null && statusBar.getTag() instanceof InitUi.Refs)
                ? (InitUi.Refs) statusBar.getTag() : null;

        final LinearLayout backdrop = new LinearLayout(c);
        backdrop.setOrientation(LinearLayout.VERTICAL);
        backdrop.setGravity(Gravity.CENTER_HORIZONTAL);
        backdrop.setBackgroundColor(base);
        int padH = InitUi.dp(c, 16);
        backdrop.setPadding(padH,0,padH,InitUi.dp(c,16));
        int height = c.getResources().getConfiguration().screenHeightDp;
        OrbitView hero = new OrbitView(c,light,true);
        backdrop.addView(hero,new LinearLayout.LayoutParams(-1,InitUi.dp(c,Math.min(255,Math.max(158,height*.31f)))));
        TextView env = new TextView(c);
        String ver = KernelUpgrade.installedVersion(c);
        if (ver == null || ver.isEmpty()) ver = KernelUpgrade.BUNDLED_VERSION;
        env.setText(c.getString(R.string.panel_environment,Env.IS_SU ? "零 proot · glibc" : "Ubuntu proot",ver));
        env.setTextColor(sub);
        env.setTextSize(12);
        env.setGravity(Gravity.CENTER);
        backdrop.addView(env);
        TextView heroSub = new TextView(c);
        heroSub.setGravity(Gravity.CENTER);
        heroSub.setTextColor(ink);
        heroSub.setTextSize(14);
        heroSub.setText("正在准备本地运行环境…");
        heroSub.setPadding(0,InitUi.dp(c,6),0,InitUi.dp(c,12));
        backdrop.addView(heroSub);
        final LinearLayout card = new LinearLayout(c);
        card.setOrientation(LinearLayout.VERTICAL);
        InitUi.Progress track = new InitUi.Progress(c,light);
        card.addView(track,new LinearLayout.LayoutParams(-1,InitUi.dp(c,16)));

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
            sl.setTextSize(12f);
            sl.setTextColor(i == 0 ? ink : sub);
            sl.setTypeface(Typeface.DEFAULT, i == 0 ? Typeface.BOLD : Typeface.NORMAL);
            item.addView(sl);
            stepDots[i] = sd;
            stepLabels[i] = sl;
            item.setGravity(Gravity.CENTER);
            stepper.addView(item,new LinearLayout.LayoutParams(0,-2,1));

            if (i < 2) {
                View line = new View(c);
                line.setBackgroundColor(InitUi.blend(base, ink, 0.16f));
                LinearLayout.LayoutParams llp = new LinearLayout.LayoutParams(
                        InitUi.dp(c,12), Math.max(1,InitUi.dp(c,1)));
                llp.leftMargin = InitUi.dp(c, 2);
                llp.rightMargin = InitUi.dp(c, 2);
                stepper.addView(line, llp);
                stepLines[i] = line;
            }
        }
        card.addView(stepper, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        // 2c. 失败提示卡（默认 GONE，挂在 statusBar.tag 上）
        if (refs != null) {
            final int warn = InitUi.warn(light);
            final LinearLayout errCard = new LinearLayout(c);
            errCard.setOrientation(LinearLayout.VERTICAL);
            errCard.setPadding(InitUi.dp(c, 12), InitUi.dp(c, 10), InitUi.dp(c, 12), InitUi.dp(c, 10));
            errCard.setBackground(InitUi.round(InitUi.blend(base, warn, 0.10f),
                    0, InitUi.dp(c, 24), 0));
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

        LinearLayout termBox = new LinearLayout(c);
        termBox.setOrientation(LinearLayout.VERTICAL);
        termBox.setBackground(Ui.round(cardFill,0,Ui.RADIUS,c));
        termBox.setClipToOutline(true);
        LinearLayout termBar = new LinearLayout(c);
        termBar.setGravity(Gravity.CENTER_VERTICAL);
        int edge = InitUi.dp(c,16);
        termBar.setPadding(edge,edge,edge,0);
        TextView termTitle = new TextView(c);
        termTitle.setText("实时日志");
        termTitle.setTextSize(15f);
        termTitle.setTextColor(ink);
        termTitle.setPadding(InitUi.dp(c, 4), 0, 0, 0);
        termBar.addView(termTitle, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        TextView logTag = new TextView(c);
        logTag.setText("启动中");
        logTag.setTextSize(12f);
        logTag.setMaxWidth(InitUi.dp(c,128));
        logTag.setSingleLine();
        logTag.setEllipsize(TextUtils.TruncateAt.END);
        logTag.setTextColor(accent);
        termBar.addView(logTag);
        TextView percent = new TextView(c);
        percent.setPadding(InitUi.dp(c,8),0,0,0);
        percent.setTextColor(sub);
        percent.setTextSize(12);
        termBar.addView(percent);
        termBox.addView(termBar, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        outputScroll.setVerticalScrollBarEnabled(true);
        out.setTextColor(ink);
        outputScroll.addView(out, new ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        termBox.addView(outputScroll, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, InitUi.dp(c,Math.min(215,Math.max(126,height*.24f)))));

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

        actions.setBackground(Ui.round(cardFill,0,Ui.RADIUS,c));
        actions.addView(equalAction(c,"terminal","终端",ink,onTerminal));
        actions.addView(equalAction(c,"settings","设置",ink,onSettings));
        actions.addView(equalAction(c,"restart","手动重启",ink,onRestart));
        backdrop.addView(card, new LinearLayout.LayoutParams(-1,-2));
        backdrop.addView(new View(c),new LinearLayout.LayoutParams(-1,0,1));
        backdrop.addView(actions,alp);

        // 绑定动态驱动引用
        if (refs != null) {
            refs.heroSub = heroSub;

            refs.logTag = logTag;
            refs.progress = track;
            refs.percent = percent;
            refs.stepDots = stepDots;
            refs.stepLabels = stepLabels;
            refs.stepLines = stepLines;
            InitUi.progress(statusBar, 0.14f, light);
        }

        // 外层包一层 fillViewport ScrollView，防止内容偏高时顶部越出状态栏区域
        android.widget.ScrollView host = new android.widget.ScrollView(c);
        host.setBackgroundColor(base);
        host.setFillViewport(true);
        host.setClipToPadding(true);
        host.setOverScrollMode(View.OVER_SCROLL_NEVER);
        host.setVerticalScrollBarEnabled(false);
        host.addView(backdrop, new ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        return host;
    }

    private static TextView equalAction(Context c,String icon,String name,int ink,Runnable callback) {
        TextView b = new TextView(c);
        b.setLayoutParams(new LinearLayout.LayoutParams(0,ViewGroup.LayoutParams.WRAP_CONTENT,1));
        b.setText(name);
        b.setTextColor(ink);
        b.setTextSize(13f);
        b.setGravity(Gravity.CENTER);
        b.setCompoundDrawables(null,new LineIcon(c,icon,ink,22),null,null);
        b.setCompoundDrawablePadding(Ui.dp(c,6));
        b.setPadding(0,Ui.dp(c,13),0,Ui.dp(c,13));
        b.setOnClickListener(v -> callback.run());
        Ui.press(b,Ui.RADIUS);
        return b;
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
            if (at(ed,i,le,"ERROR") || at(ed,i,le,"失败") || ch == '\u274C') color = cFail;
            else if (ch == '\u2705' || ch == '\u2713') color = cOk;
            else if (at(ed,i,le,"WARN") || ch == '\u26A0') color = cWarn;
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
