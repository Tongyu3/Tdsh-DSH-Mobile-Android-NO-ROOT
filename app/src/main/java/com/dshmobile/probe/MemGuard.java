package com.dshmobile.probe;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.view.Gravity;
import android.view.ViewGroup;
import android.widget.CheckBox;
import android.widget.LinearLayout;
import android.widget.SeekBar;
import android.widget.TextView;

/**
 * 内存看护的阈值设置面板（滑动条）。
 *
 * <h3>为什么要有它（2026-11-11 用户要求）</h3>
 * 上一版把阈值写死成 800 / 1200 三档循环，但不同机器上 dsh 的正常占用差得很远：
 * 插件多、会话长的机器 1.5 GB 都是常态，一刀切只会让人反复撞线重启。
 * 用户原话：「内存守护可以在手机权限中自定义额度，否则 1.5G 太少了，要滑动调整的形式」。
 *
 * <p>所以这里给一个 400~4000 MB、步进 100 的滑杆，外加一个「启用」开关
 * （关掉 = 存 0，永不自动重启）。设置存在 DshService 的 prefs 里，服务线程每秒不读、
 * 每 60 秒读一次，改完**不用重启 dsh**，下一轮采样就生效。
 */
final class MemGuard {

    static final int MIN_MB = 400;
    /**
     * 上限 8192 MB（2026-11-11 用户追加要求："4G 也太少了，最少也要有 8G"）。
     *
     * <p>把上限抬到 8 GB 的理由：高端机上 dsh 带一堆插件、会话又长时，
     * 常驻 3~4 GB 很常见，阈值如果压得比它还低，就会变成"刚重启完又撞线"。
     * 抬到这里基本等于"只有真的失控才重启"。
     */
    static final int MAX_MB = 8192;
    static final int STEP = 100;
    /** 关闭状态在滑杆上的默认位置。 */
    private static final int DEFAULT_MB = 800;

    private MemGuard() { }

    static int limitMb(Context c) {
        return DshService.memLimitMb(c);
    }

    /** 一行说明：当前占用 + 当前阈值。 */
    static String summary(Context c) {
        int lim = limitMb(c);
        long now = DshService.lastRssMb();
        if (now <= 0) now = DshService.currentRssMb();
        String head = now > 0 ? "当前 dsh 占用 " + now + " MB" : "服务没在跑（占用未知）";
        if (lim <= 0) return head + " · 自动重启已关闭";
        String mode = DshService.isMemWarnOnly(c) ? "只提示不重启" : "连超 3 次才重启";
        return head + " · 超过 " + lim + " MB " + mode;
    }

    /**
     * 弹设置面板。
     *
     * @param after 改完要刷新界面时传非 null（手机上一般是 Activity::recreate）
     */
    static void show(final Activity a, final Runnable after) {
        int cur = limitMb(a);
        boolean on = cur > 0;

        LinearLayout box = new LinearLayout(a);
        box.setOrientation(LinearLayout.VERTICAL);
        int pad = Ui.dp(a, 20);
        box.setPadding(pad, Ui.dp(a, 8), pad, Ui.dp(a, 4));

        final TextView value = new TextView(a);
        value.setTextSize(20f);
        value.setTextColor(Ui.TEXT);
        value.setGravity(Gravity.CENTER_HORIZONTAL);
        box.addView(value);

        final SeekBar bar = new SeekBar(a);
        bar.setProgressTintList(android.content.res.ColorStateList.valueOf(Ui.TEXT));
        bar.setThumbTintList(android.content.res.ColorStateList.valueOf(Ui.TEXT));
        bar.setMax((MAX_MB - MIN_MB) / STEP);
        bar.setProgress(((on ? cur : DEFAULT_MB) - MIN_MB) / STEP);
        LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        blp.topMargin = Ui.dp(a, 6);
        box.addView(bar, blp);

        LinearLayout marks = new LinearLayout(a);
        marks.setOrientation(LinearLayout.HORIZONTAL);
        TextView lo = new TextView(a);
        lo.setText(MIN_MB + " MB");
        lo.setTextSize(12f);
        lo.setTextColor(Ui.SUB);
        TextView hi = new TextView(a);
        hi.setText(MAX_MB + " MB");
        hi.setTextSize(12f);
        hi.setTextColor(Ui.SUB);
        hi.setGravity(Gravity.END);
        marks.addView(lo, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        marks.addView(hi, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        box.addView(marks);

        final CheckBox enable = new CheckBox(a);
        enable.setText("占用超过阈值时自动重启 dsh（关掉就永不自动重启）");
        enable.setTextSize(13f);
        enable.setTextColor(Ui.TEXT);
        enable.setButtonTintList(Ui.checkedColors(Ui.TEXT,Ui.SUB));
        enable.setChecked(on);
        LinearLayout.LayoutParams elp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        elp.topMargin = Ui.dp(a, 10);
        box.addView(enable, elp);

        /*
         * 只提示不重启（2026-11-15 用户反馈请求 2）。
         * 长任务被腰斩比"内存高一点"更难受，所以必须给一个"我看着办"的档。
         */
        final CheckBox warnOnly = new CheckBox(a);
        warnOnly.setText("只提示，不自动重启（长任务不被打断）");
        warnOnly.setTextSize(13f);
        warnOnly.setTextColor(Ui.TEXT);
        warnOnly.setButtonTintList(Ui.checkedColors(Ui.TEXT,Ui.SUB));
        warnOnly.setChecked(DshService.isMemWarnOnly(a));
        LinearLayout.LayoutParams wlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        wlp.topMargin = Ui.dp(a, 2);
        box.addView(warnOnly, wlp);

        TextView tip = new TextView(a);
        tip.setTextSize(12f);
        tip.setTextColor(Ui.SUB);
        tip.setLineSpacing(Ui.dp(a, 2), 1f);
        tip.setText("重启一次大约十几秒，界面会自己重连；正在输入的内容可能丢。" +
                "\n改完立刻生效，不用重启 dsh。" +
                "\n16 GB 内存的机器可以放心调到 4000~8000 MB；机器内存小就往左拉。");
        LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        tlp.topMargin = Ui.dp(a, 10);
        box.addView(tip, tlp);

        final Runnable paint = () -> {
            int mb = MIN_MB + bar.getProgress() * STEP;
            value.setText(mb + " MB");
            value.setTextColor(enable.isChecked() ? Ui.TEXT : Ui.SUB);
            bar.setEnabled(true);
        };
        bar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            public void onProgressChanged(SeekBar sb, int p, boolean fromUser) { paint.run(); }
            public void onStartTrackingTouch(SeekBar sb) { }
            public void onStopTrackingTouch(SeekBar sb) { }
        });
        enable.setOnCheckedChangeListener((b, checked) -> paint.run());
        paint.run();

        Panels.alert(a)
                .setTitle("内存看护")
                .setView(box)
                .setPositiveButton("保存", (d, w) -> {
                    int mb = MIN_MB + bar.getProgress() * STEP;
                    int store = enable.isChecked() ? mb : 0;
                    DshService.setMemLimitMb(a, store);
                    DshService.setMemWarnOnly(a, warnOnly.isChecked());
                    try {
                        String msg = store <= 0 ? "已关闭「内存超限自动重启」"
                                : (warnOnly.isChecked()
                                        ? "超过 " + store + " MB 只提示，不重启"
                                        : "dsh 连续 3 次超过 " + store + " MB 时重启一次");
                        android.widget.Toast.makeText(a, msg, android.widget.Toast.LENGTH_SHORT).show();
                    } catch (Throwable ignore) { }
                    if (after != null) after.run();
                })
                .setNegativeButton("取消", null)
                .show();
    }
}
