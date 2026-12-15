package com.dshmobile.probe;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.os.Bundle;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.RadioButton;
import android.widget.RadioGroup;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

/**
 * 「内核升级」页：检测 DSH 内核版本 → 一键升级。
 *
 * <p>为什么要有它：App 装容器时是 {@code npm install -g @deepseek-ai/dsh}（不锁版本），
 * 于是装完那一版就永远停在那一版，上游发新版用户完全不知道。
 * 这里把"检测 + 升级"变成一个按钮。
 *
 * <p>界面上刻意把**两个通道**摆出来：{@code next}（最新，但通常是 pre-release）
 * 和 {@code latest}（稳定标签）。让用户自己看得见自己装的是什么，
 * 而不是我们替他决定"最新就是最好"。
 */
public class UpgradeActivity extends Activity {

    private TextView current;
    private TextView latest;
    private TextView log;
    private TextView upgradeBtn;
    private RadioGroup channel;
    private RadioButton rbNext;
    private RadioButton rbLatest;

    private String currentVer;
    private KernelUpgrade.Tags tags;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        // 跟随 DSH 主题：必须在建任何 View 之前设定，
        // 否则会拿到上一个页面留下的颜色。
        Ui.applyTheme(this);
        Ui.applySystemBars(this);

        LinearLayout root = Ui.scaffold(this, "DSH 内核升级", "检测内核版本，一键升级", v -> finish());

        LinearLayout kernel = Ui.card(this,null,null);
        root.addView(kernel);
        current = new TextView(this);
        current.setTextSize(17f);
        current.setTextColor(Ui.TEXT);
        current.setTypeface(current.getTypeface(), android.graphics.Typeface.BOLD);
        current.setPadding(Ui.dp(this, 2), 0, 0, Ui.dp(this, 4));
        kernel.addView(current);
        targetBadge = Ui.badge(kernel,"检查中");

        latest = new TextView(this);
        latest.setTextSize(12.5f);
        latest.setTextColor(Ui.SUB);
        latest.setLineSpacing(Ui.dp(this, 2), 1f);
        latest.setPadding(Ui.dp(this, 2), 0, 0, Ui.dp(this, 8));
        kernel.addView(latest);

        TextView tip = new TextView(this);
        tip.setTextSize(12f);
        tip.setTextColor(Ui.SUB);
        tip.setLineSpacing(Ui.dp(this, 2), 1f);
        tip.setPadding(Ui.dp(this, 2), 0, 0, Ui.dp(this, 8));
        tip.setText("联网升级约需 2–8 分钟，完成后自动核对版本。\n会话、API Key、插件和白名单均保留。");
        kernel.addView(tip);

        channel = new RadioGroup(this);
        channel.setOrientation(RadioGroup.VERTICAL);
        rbNext = new RadioButton(this);
        rbNext.setText("预览版 · next（可能不稳定）");
        rbLatest = new RadioButton(this);
        rbLatest.setText("稳定版 · latest（推荐）");
        channel.addView(rbLatest);
        channel.addView(rbNext);
        rbLatest.setTextColor(Ui.TEXT);
        rbNext.setTextColor(Ui.TEXT);
        rbLatest.setTextSize(14f);
        rbNext.setTextSize(14f);
        for (RadioButton option : new RadioButton[]{rbNext,rbLatest}) {
            option.setButtonTintList(Ui.checkedColors(Ui.TEXT,Ui.SUB));
            option.setMinHeight(Ui.dp(this,48));
        }
        rbLatest.setChecked(true);    // 默认稳定版（版本锁删掉之后不再钉死某个版本）
        kernel.addView(channel);

        LinearLayout row = Ui.buttonRow(this);

        TextView checkBtn = Ui.inlineButton(this, "检查更新", false, v -> check(false));
        row.addView(checkBtn);

        upgradeBtn = Ui.inlineButton(this, "一键升级", true, v -> confirmUpgrade());
        upgradeBtn.setEnabled(false);
        ((LinearLayout.LayoutParams) upgradeBtn.getLayoutParams()).rightMargin = 0;
        row.addView(upgradeBtn);
        kernel.addView(row);

        log = new TextView(this);
        progress = new android.widget.ProgressBar(this,null,android.R.attr.progressBarStyleHorizontal);
        progress.setIndeterminate(true);
        progress.setIndeterminateTintList(android.content.res.ColorStateList.valueOf(Ui.ACCENT));
        progress.setVisibility(android.view.View.GONE);
        kernel.addView(progress,-1,Ui.dp(this,12));
        Ui.console(log);
        output = Ui.logViewport(this);
        output.addView(log);
        output.setFillViewport(true);
        output.setVisibility(android.view.View.GONE);
        kernel.addView(output,-1,Ui.dp(this,156));

        root.addView(buildAppUpdateCard());

        check(true);
    }

    /**
     * 「App 自身更新」卡片（用户要求："热更新，新版本推送"）。
     *
     * <p>**先把边界讲清楚**（写在界面上）：安卓不允许普通应用静默替换自己，
     * 最后一按"安装"必须由系统安装器接管。所以这里能做到的是
     * 「自动发现新版本 + 通知栏推送 + 一键打开下载」，不是无声自更新。
     * 真正意义上的"热更新"是容器里那份 DSH 内核 —— 上面那张卡就是干那个的。
     */
    private LinearLayout buildAppUpdateCard() {
        final TextView state = new TextView(this);
        state.setTextSize(14f);
        state.setTextColor(Ui.TEXT);
        state.setPadding(0, 8, 0, 8);
        state.setText(AppUpdate.statusText(this));

        LinearLayout card = Ui.card(this, "App 自身更新",
                "当前 Tdsh 版本与最新 Release 的对比。\n"
                + "· 发现新版本会在通知栏提醒一次（同一个版本只提醒一次）；\n"
                + "· 点「下载新版」会打开浏览器下载 APK，装的时候由系统的安装器接管 ——\n"
                + "  **安卓不允许应用自己静默替换自己**，最后那一下必须你点；\n"
                + "· 真正的「热更新」是上面那张卡的 DSH 内核（容器里 npm 换版本，不用重装 App）。");
        card.addView(state);

        final TextView notes = new TextView(this);
        notes.setTextSize(12f);
        notes.setTextColor(Ui.SUB);
        notes.setPadding(0, 8, 0, 0);
        card.addView(notes);

        card.addView(Ui.operation(this,"⬆","检查 App 更新", v -> {
            state.setText("正在查 GitHub Releases…");
            notes.setText("");
            new Thread(() -> {
                final AppUpdate.Info info = AppUpdate.fetchLatest(this, true);
                final String cur = AppUpdate.currentVersion(this);
                runOnUiThread(() -> {
                    if (info == null) {
                        state.setText("查不到（没网 / GitHub 不通）—— 当前 v" + cur);
                        return;
                    }
                    boolean newer = AppUpdate.compare(info.version, cur) > 0;
                    state.setText(newer
                            ? ("有新版 " + info.tag + "（当前 v" + cur + "）")
                            : ("已经是最新（当前 v" + cur + "）"));
                    if (newer) {
                        notes.setText(info.notes == null || info.notes.isEmpty()
                                ? "" : stripMd(info.notes));
                    }
                });
            }, "app-update-check").start();
        }));

        card.addView(Ui.operation(this,"⬆","打开下载页（Releases）", v ->
                openUrl("https://github.com/Tongyu3/DSH-Mobile-Android-NO-ROOT/releases")));
        return card;
    }

    /** 发行说明是 Markdown，这里只做个粗剪，够看就行（别在界面上堆解释性长文）。 */
    private static String stripMd(String s) {
        String t = s.replaceAll("(?m)^#{1,6}\\s*", "· ")
                    .replaceAll("\\*\\*(.+?)\\*\\*", "$1")
                    .replaceAll("`([^`]+)`", "$1")
                    .replaceAll("\\[(.+?)\\]\\([^)]*\\)", "$1");
        return t.length() > 900 ? t.substring(0, 900) + "…" : t;
    }

    /** 交给系统浏览器打开（App 不自己下 APK，避免"下载了但装不上"的困惑）。 */
    private void openUrl(String url) {
        try {
            startActivity(new Intent(Intent.ACTION_VIEW, android.net.Uri.parse(url))
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        } catch (Throwable t) {
            Toast.makeText(this, "打不开浏览器：" + t, Toast.LENGTH_LONG).show();
        }
    }

    private String chosenTag() {
        return rbLatest.isChecked() ? "latest" : "next";
    }

    /**
     * 这一页当前要装的版本。
     *
     * <p>2026-11-05：**版本锁已删**。原来第一个选项是写死的
     * {@code TARGET_VERSION}（0.2.1-rc.3），升级页默认就往回拽，
     * 上游发新版也升不上去。现在两个选项就是 npm 上的两个标签：
     * <ul>
     *   <li>稳定版 {@code latest}（默认）—— 大多数时候该选这个；</li>
     *   <li>预览版 {@code next} —— 想先试新版时手动切。</li>
     * </ul>
     */
    private String chosenVersion() {
        if (tags == null) return null;
        return rbLatest.isChecked() ? tags.latest : tags.next;
    }

    /** 查版本（联网，必须离开 UI 线程）。 */
    private TextView targetBadge;
    private android.widget.ProgressBar progress;
    private android.widget.ScrollView output;

    private void check(final boolean initial) {
        current.setText("当前内核：" + (currentVer == null ? "读取中…" : currentVer));
        latest.setText(initial ? "正在检查最新版本…" : "正在检查…");
        new Thread(() -> {
            final String cur = KernelUpgrade.installedVersion(this);
            final KernelUpgrade.Tags t = KernelUpgrade.fetchTags(this, !initial);
            runOnUiThread(() -> {
                currentVer = cur;
                tags = t;
                targetBadge.setText(t == null || t.latest == null ? "未知" : "最新 " + t.latest);
                current.setText("当前内核：" + (cur == null ? "读取中…" : cur));
                if (t == null) {
                    latest.setText("查不到 npm 标签（没网或镜像不通）—— 联网后再点「检查更新」");
                    upgradeBtn.setEnabled(false);
                    return;
                }
                String target = chosenVersion();
                boolean differ = cur == null || target == null || !target.equals(cur);
                latest.setText("预览版  " + (t.next == null ? "暂不可用" : t.next));
                upgradeBtn.setEnabled(differ && target != null);
            });
        }, "dsh-upgrade-check").start();
    }

    private void confirmUpgrade() {
        final String v = chosenVersion();
        if (v == null) return;
        Panels.alert(this)
                .setTitle("升级内核")
                .setMessage("要升级到 " + v + " 吗？\n\n"
                        + "· 会替换容器里的 DSH 程序，你的会话/Key/插件都不受影响\n"
                        + "· 需要联网，可能要几分钟，中途别关 App\n"
                        + "· 你现在是 " + currentVer + "，万一新版有问题，"
                        + "重装旧版本可以退回")
                .setPositiveButton("开始升级", (d, w) -> runUpgrade(v))
                .setNegativeButton("取消", null)
                .show();
    }

    private void runUpgrade(final String v) {
        upgradeBtn.setEnabled(false);
        log.setText("");
        output.setVisibility(android.view.View.VISIBLE);
        progress.setVisibility(android.view.View.VISIBLE);
        Toast.makeText(this, "开始升级到 " + v + "…", Toast.LENGTH_SHORT).show();
        new Thread(() -> {
            String err = KernelUpgrade.upgrade(this, v, line ->
                    runOnUiThread(() -> {
                        log.append(line + "\n");
                        output.post(() -> output.fullScroll(android.view.View.FOCUS_DOWN));
                        // 只留最后几十行，免得 TextView 越滚越长
                        CharSequence t = log.getText();
                        if (t.length() > 6000) log.setText(t.subSequence(t.length() - 6000, t.length()));
                    }));
            runOnUiThread(() -> {
                progress.setVisibility(android.view.View.GONE);
                if (err == null) {
                    Toast.makeText(this, "升级完成，正在重启内核…", Toast.LENGTH_LONG).show();
                    // 重启 dsh web，让新版本真正生效
                    DshService.requestRestart();
                    Panels.alert(this)
                            .setTitle("升级成功")
                            .setMessage("已升级到 " + v + "。\n\n"
                                    + "内核正在重启，稍等十几秒回到 DSH 界面即可。\n"
                                    + "（如果界面没恢复，退出 App 再进一次。）")
                            .setPositiveButton("好", null)
                            .show();
                } else {
                    Toast.makeText(this, "升级失败", Toast.LENGTH_LONG).show();
                    log.append("\n❌ " + err + "\n");
                    Panels.alert(this)
                            .setTitle("升级失败")
                            .setMessage(err + "\n\n你现在仍然是 " + KernelUpgrade.installedVersion(this)
                                    + "，可以再试一次。")
                            .setPositiveButton("好", null)
                            .show();
                }
                check(true);
            });
        }, "dsh-upgrade").start();
    }
}
