package com.dshmobile.probe;

import android.app.Activity;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.Bundle;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.TextView;

/**
 * 「手机权限」—— 类文件夹分级折叠结构。
 *
 * <p>把所有本机设置按功能收进 5 个可展开/收起的文件夹卡片里，
 * 默认折叠收口、点一下向下分叉展开；各文件夹自带状态摘要胶囊，
 * 保证主列表一眼清爽、常用项直达。
 */
public class PhonePermActivity extends Activity {

    private static final String FOLDER_PREFS = "dsh_perm_folders";

    /** Shell 开关的程序化回弹保护（见 shellRows）。 */
    private boolean refreshingShell;

    /** 动态状态刷新引用（onResume 时更新）。 */
    private View audioRow;
    private TextView audioPill;
    private View camRow;
    private TextView camPill;
    private View floatRow;
    private TextView floatPill;
    private TextView floatFolderPill;
    private View bodyRow;
    private TextView bodyPill;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        Ui.applyTheme(this);
        Ui.applySystemBars(this);
        LinearLayout root = Ui.scaffold(this, "手机权限",
                "本机能力按文件夹分类管理，点击分类展开", v -> finish());

        // 置顶入口：插件市场（装扩展不属于本机折叠配置，保留最醒目位置）
        root.addView(grp(nav("🧩", Ui.ACCENT, "插件市场",
                "从 npm 搜索并安装 DSH 插件", PluginMarketActivity.class)));

        // Tdsh—su 专属测试能力控制台（#1 切网连接回收 / #2 双栈 DNS / #5 MT 私有目录直读 / 长按语音指令）
        if (Env.IS_SU) {
            java.util.List<View> suItems = new java.util.ArrayList<>();
            boolean asrReady = SherpaAsr.isModelReady(this);
            suItems.add(Ui.item(this, "🎙", Ui.ACCENT, "真实麦克风语音指令（长按悬浮球/原子岛）",
                    asrReady ? "底部极简语音/文字双用气泡 · 硬件真麦 + 离线 SenseVoice（后台静默发送不跳页）"
                             : "底部极简语音/文字双用气泡 · 硬件真麦直采 + 点气泡打字（后台静默发送不跳页）",
                    Ui.pill(this, "立即试音", Ui.ACCENT),
                    v -> VoiceCommandOverlay.startFromTrigger(this, "设置测试")));
            suItems.add(Ui.item(this, "🔊", Ui.ACCENT, "麦克风硬件自检（新架构适配检测）",
                    "实测原生 AudioRecord 采样率、峰值与分贝 · 同步适配 /mic、phone mic 与 WebView",
                    Ui.pill(this, "自检", Ui.ACCENT),
                    v -> new Thread(() -> {
                        String report = MicProbe.run(getApplicationContext());
                        runOnUiThread(() -> new android.app.AlertDialog.Builder(this)
                                .setTitle("麦克风硬件自检")
                                .setMessage(report)
                                .setPositiveButton("确定", null)
                                .show());
                    }, "su-mic-probe").start()));
            final String curDns = NetworkEpochMonitor.dnsMode(this);
            suItems.add(Ui.item(this, "🌐", Ui.ACCENT, "双栈 DNS 解析模式（#2）",
                    "当前：" + dnsModeLabel(curDns) + " · 点击切换（下次重启生效）",
                    Ui.pill(this, curDns, Ui.ACCENT),
                    v -> cycleDnsMode()));
            final boolean netOn = NetworkEpochMonitor.isNetEpochEnabled(this);
            suItems.add(Ui.item(this, "🔁", Ui.ACCENT, "切网自动回收僵尸连接（#1）",
                    "代次 " + NetworkEpochMonitor.currentEpoch() + " · 已感知切网 "
                            + NetworkEpochMonitor.switchCount() + " 次",
                    Ui.pill(this, netOn ? "已开启" : "已关闭", netOn ? Ui.ok() : Ui.SUB),
                    v -> toggleNetEpoch()));
            suItems.add(Ui.item(this, "📂", Ui.ACCENT, "私有目录直读（#5 DocumentsProvider）",
                    "在 MT 管理器 / 系统「文件」侧栏可直接浏览「Tdsh—su 数据与会话」与「运行环境」",
                    Ui.pill(this, "已就绪", Ui.ok()),
                    v -> android.widget.Toast.makeText(this,
                            "打开 MT 管理器侧栏 → 添加本地/外部存储 → 选「Tdsh—su 数据与会话」即可免 Root 直读",
                            android.widget.Toast.LENGTH_LONG).show()));
            root.addView(folderCard("su_lab", "⚡", Ui.ACCENT,
                    "Tdsh—su 极速版实验室",
                    "零 Ubuntu · 零 proot · 端口 " + Env.DSH_PORT + " · 完全隔离于主版 Tdsh",
                    Ui.pill(this, BuildConfig.VERSION_NAME, Ui.ok()),
                    true, suItems));
        }

        /* ═══════════ 📁 文件夹 1：权限与手机控制 ═══════════ */
        int allowN = PhoneBridge.allowed(this).size();
        boolean recNow = AudioCapture.isRecording();
        audioPill = Ui.pill(this, recNow ? "录制中" : "未录制", recNow ? Ui.WARN : Ui.SUB);
        audioRow = Ui.item(this, "🎙", Ui.ACCENT,
                recNow ? "停止录制屏幕内声音" : "录制屏幕内声音",
                audioHint(), audioPill, v -> toggleAudioCapture());

        boolean camOk = camGranted();
        camPill = Ui.pill(this, camOk ? "已授权" : "未授权", camOk ? Ui.ok() : Ui.WARN);
        camRow = Ui.item(this, "📷", Ui.ACCENT, "相机（视觉模块拍照）", camHint(),
                camPill, v -> askCamera());

        boolean bodyOn = PhoneBodySensor.isEnabled(this);
        bodyPill = Ui.pill(this, bodyOn ? "已开启" : "已关闭", bodyOn ? Ui.ok() : Ui.SUB);
        bodyRow = Ui.item(this, "🫀", Ui.ACCENT, "手机感知（身体读数）",
                PhoneBodySensor.statusText(this), bodyPill, v -> showBodySensorDialog());

        java.util.List<View> permItems = new java.util.ArrayList<>();
        permItems.add(Ui.item(this, "📱", Ui.ACCENT, "手机控制",
                "允许 DSH 操作哪些应用",
                Ui.pill(this, "白名单 " + allowN, Ui.ACCENT),
                v -> open(AppControlActivity.class)));
        addShellRows(permItems);
        permItems.add(bodyRow);
        permItems.add(camRow);
        permItems.add(audioRow);

        root.addView(folderCard("perm", "🔐", Ui.ACCENT,
                "权限与手机控制",
                "应用白名单 · Shell / Shizuku · 手机感知 · 相机 · 内录",
                Ui.pill(this, allowN + " 项白名单", Ui.ACCENT),
                false, permItems));

        /* ═══════════ 📁 文件夹 2：浮窗与后台运行 ═══════════ */
        floatPill = Ui.pill(this, floatModeLabel(), floatModeColor());
        floatRow = Ui.item(this, "🏝", Ui.ACCENT, "悬浮球与原子岛",
                floatModeDesc(), floatPill, v -> open(BallSettingsActivity.class));
        floatFolderPill = Ui.pill(this, floatModeLabel(), floatModeColor());

        java.util.List<View> bgItems = new java.util.ArrayList<>();
        bgItems.add(floatRow);
        bgItems.add(nav("🔁", Ui.ACCENT, "常驻服务",
                "本地代理常驻自启 · CPA（CLIProxyAPI）配置入口",
                ServicesActivity.class));
        bgItems.add(nav("🖼", Ui.ACCENT, "虚拟屏自动化",
                "后台跑应用 + 取画面 + 按坐标操作",
                VScreenActivity.class));
        bgItems.add(act("📈", Ui.ACCENT, "性能体检（CPU / 内存）",
                "排查容器内 CPU 与内存占用，结果同步存到共享存储",
                v -> runPerfCheck()));
        bgItems.add(act("🧠", Ui.ACCENT, "内存看护", MemGuard.summary(this),
                v -> MemGuard.show(this, this::recreate)));

        root.addView(folderCard("bg", "⚙️", Ui.ACCENT,
                "浮窗与后台运行",
                "悬浮球与原子岛 · 常驻服务 · 虚拟屏 · 性能与内存",
                floatFolderPill,
                true, bgItems));

        /* ═══════════ 📁 文件夹 3：模型与网络源 ═══════════ */
        int relayN = Providers.load(this).size();
        java.util.List<View> modelItems = new java.util.ArrayList<>();
        modelItems.add(nav("🔌", Ui.ACCENT, "中转站",
                relayN == 0 ? "接入第三方网关 / 自定义提供方"
                            : "已接入 " + relayN + " 个提供方 · 模型会出现在选择器里",
                RelayActivity.class));
        modelItems.add(act("🌐", Ui.ACCENT, "环境安装源",
                "当前：" + Region.label(this) + " · 下载慢或失败可切换镜像源",
                v -> pickRegion()));

        root.addView(folderCard("model", "🔌", Ui.ACCENT,
                "模型与安装源",
                "第三方中转站 · 容器 apt / npm 镜像源",
                Ui.pill(this, relayN == 0 ? Region.label(this) : (relayN + " 个中转站"), Ui.SUB),
                false, modelItems));

        /* ═══════════ 📁 文件夹 4：外观与版本 ═══════════ */
        Changelog.Entry curLog = Changelog.current();
        java.util.List<View> lookItems = new java.util.ArrayList<>();
        final boolean safeTopOn = MainActivity.isTopSafeAreaMode(this);
        lookItems.add(act("📱", Ui.ACCENT,
                safeTopOn ? "顶部显示安全区（已开启）" : "顶部显示安全区（全屏壁纸）",
                safeTopOn ? "画面严格避让状态栏与挖孔，防第三方插件按钮重叠；点此切回全屏壁纸"
                          : "壁纸通顶零黑条；若第三方插件顶部按钮被通知栏挡住，点此开启硬安全区（即时生效）",
                v -> {
                    boolean next = !MainActivity.isTopSafeAreaMode(this);
                    MainActivity.setTopSafeAreaMode(this, next);
                    android.widget.Toast.makeText(this,
                            next ? "已开启顶部显示安全区（即时生效）" : "已切回全屏壁纸覆盖（即时生效）",
                            android.widget.Toast.LENGTH_SHORT).show();
                    recreate();
                }));
        lookItems.add(nav("🎨", Ui.ACCENT, "桌面图标",
                "更换桌面快捷方式与通知栏图标配色", IconActivity.class));
        lookItems.add(nav("📝", Ui.ACCENT, "更新日志",
                curLog == null ? "这一版改了什么"
                               : "v" + curLog.version + " · 第 " + curLog.code + " 版更新记录",
                ChangelogActivity.class));

        root.addView(folderCard("look", "🎨", Ui.ACCENT,
                "外观与更新日志",
                "顶部安全区 · 桌面图标 · 版本更新说明",
                Ui.pill(this, "3 项", Ui.SUB),
                false, lookItems));

        /* ═══════════ 📁 文件夹 5：进阶与维护 ═══════════ */
        String cur = KernelUpgrade.installedVersion(this);
        int offN = Env.disabledBundles(this).size();
        View safeRow = Ui.item(this, "🛡", offN == 0 ? Ui.ACCENT : Ui.WARN, "插件安全模式",
                offN == 0 ? "正常（所有插件都会加载）"
                          : "已停用 " + offN + " 个插件 · 点这里恢复或彻底删除",
                offN == 0 ? (View) Ui.chevron(this) : Ui.pill(this, "已停用 " + offN, Ui.WARN),
                v -> pluginSafeMode());

        java.util.List<View> advItems = new java.util.ArrayList<>();
        advItems.add(nav("⬆", Ui.ACCENT, "内核升级",
                "当前 " + (cur == null ? "读不到" : cur) + " · 检测到新版本可一键升级",
                UpgradeActivity.class));
        advItems.add(safeRow);
        advItems.add(nav(">_", Ui.ACCENT, "容器终端",
                "直接执行容器命令、查看日志或手动重启 DSH",
                TerminalActivity.class));
        advItems.add(nav("📦", Ui.ACCENT, "历史备份",
                "一键打包导出全部会话 zip，或从备份还原",
                HistoryBackupActivity.class));
        advItems.add(act("📂", Ui.ACCENT, "工作区与占用",
                "共享目录路径 · " + procSummary(),
                v -> workspaceMenu()));
        advItems.add(act("📋", Ui.ACCENT, "复制运行日志",
                "遇到异常时点这里复制诊断日志发给开发者",
                v -> android.widget.Toast.makeText(this,
                        Env.copyReportToClipboard(this, 300),
                        android.widget.Toast.LENGTH_LONG).show()));

        root.addView(folderCard("adv", "🛠", offN > 0 ? Ui.WARN : Ui.ACCENT,
                "进阶与维护",
                "内核升级 · 插件安全模式 · 终端 · 备份 · 日志",
                offN > 0 ? Ui.pill(this, "停用 " + offN, Ui.WARN)
                         : Ui.pill(this, "6 项", Ui.SUB),
                offN > 0, advItems));
    }

    /* ═══════════ 文件夹折叠卡片构建器 ═══════════ */

    private boolean isFolderOpen(String key, boolean defaultOpen) {
        try {
            SharedPreferences sp = getSharedPreferences(FOLDER_PREFS, MODE_PRIVATE);
            return sp.getBoolean("open_" + key, defaultOpen);
        } catch (Throwable t) {
            return defaultOpen;
        }
    }

    private void setFolderOpen(String key, boolean open) {
        try {
            getSharedPreferences(FOLDER_PREFS, MODE_PRIVATE)
                    .edit().putBoolean("open_" + key, open).apply();
        } catch (Throwable ignore) { }
    }

    private LinearLayout folderCard(final String key, String icon, int color,
                                    String title, String summary, TextView badge,
                                    boolean defaultOpen, java.util.List<View> items) {
        final LinearLayout card = Ui.group(this);
        final boolean[] open = { isFolderOpen(key, defaultOpen) };

        // 文件夹头行
        LinearLayout header = new LinearLayout(this);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);
        header.setPadding(Ui.dp(this, 14), Ui.dp(this, 13), Ui.dp(this, 14), Ui.dp(this, 13));
        header.setLayoutParams(new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        header.addView(Ui.iconBadge(this, icon, color));

        LinearLayout mid = new LinearLayout(this);
        mid.setOrientation(LinearLayout.VERTICAL);
        mid.setLayoutParams(new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        TextView tvTitle = new TextView(this);
        tvTitle.setText(title);
        tvTitle.setTextSize(15.5f);
        tvTitle.setTextColor(Ui.TEXT);
        tvTitle.setTypeface(tvTitle.getTypeface(), android.graphics.Typeface.BOLD);
        mid.addView(tvTitle);
        TextView tvSub = new TextView(this);
        tvSub.setText(summary);
        tvSub.setTextSize(12f);
        tvSub.setTextColor(Ui.SUB);
        tvSub.setPadding(0, Ui.dp(this, 2), 0, 0);
        tvSub.setMaxLines(1);
        tvSub.setEllipsize(android.text.TextUtils.TruncateAt.END);
        mid.addView(tvSub);
        header.addView(mid);

        if (badge != null) {
            LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            blp.leftMargin = Ui.dp(this, 8);
            badge.setLayoutParams(blp);
            header.addView(badge);
        }

        final TextView arrow = new TextView(this);
        arrow.setText(open[0] ? "▾" : "▸");
        arrow.setTextSize(17f);
        arrow.setTextColor(Ui.SUB);
        arrow.setPadding(Ui.dp(this, 10), 0, Ui.dp(this, 2), 0);
        header.addView(arrow);

        card.addView(header);

        // 文件夹子项分叉容器（带左侧细竖线表示层级归属）
        final LinearLayout bodyWrap = new LinearLayout(this);
        bodyWrap.setOrientation(LinearLayout.VERTICAL);
        bodyWrap.setVisibility(open[0] ? View.VISIBLE : View.GONE);

        View topSep = new View(this);
        topSep.setBackgroundColor(Ui.STROKE);
        LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, Math.max(1, Ui.dp(this, 0.5f)));
        tlp.leftMargin = Ui.dp(this, 14);
        tlp.rightMargin = Ui.dp(this, 14);
        topSep.setLayoutParams(tlp);
        bodyWrap.addView(topSep);

        LinearLayout branchRow = new LinearLayout(this);
        branchRow.setOrientation(LinearLayout.HORIZONTAL);
        branchRow.setPadding(Ui.dp(this, 14), Ui.dp(this, 4), 0, Ui.dp(this, 4));

        // 左侧树状导引竖线
        View guide = new View(this);
        guide.setBackgroundColor(Ui.tint(color, 0x45));
        LinearLayout.LayoutParams glp = new LinearLayout.LayoutParams(
                Ui.dp(this, 2), ViewGroup.LayoutParams.MATCH_PARENT);
        glp.topMargin = Ui.dp(this, 8);
        glp.bottomMargin = Ui.dp(this, 8);
        glp.rightMargin = Ui.dp(this, 4);
        guide.setLayoutParams(glp);
        branchRow.addView(guide);

        LinearLayout list = new LinearLayout(this);
        list.setOrientation(LinearLayout.VERTICAL);
        list.setLayoutParams(new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        for (int i = 0; i < items.size(); i++) {
            if (i > 0) list.addView(Ui.divider(this));
            list.addView(items.get(i));
        }
        branchRow.addView(list);
        bodyWrap.addView(branchRow);
        card.addView(bodyWrap);

        header.setOnClickListener(v -> {
            open[0] = !open[0];
            setFolderOpen(key, open[0]);
            bodyWrap.setVisibility(open[0] ? View.VISIBLE : View.GONE);
            arrow.setText(open[0] ? "▾" : "▸");
        });

        return card;
    }

    private String floatModeLabel() {
        if (BallWindow.enabled(this)) return "悬浮球";
        if (HudOverlayService.isEnabled(this)) return "原子岛";
        return "已关闭";
    }

    private int floatModeColor() {
        if (BallWindow.enabled(this)) return Ui.ACCENT;
        if (HudOverlayService.isEnabled(this)) return Ui.ok();
        return Ui.SUB;
    }

    private String floatModeDesc() {
        if (BallWindow.enabled(this)) {
            return "当前：悬浮球（" + BallWindow.statusText(this)
                    + " · 图标：" + BallIcon.current(this).label + "）";
        }
        if (HudOverlayService.isEnabled(this)) {
            return "当前：原子岛（" + HudOverlayService.statusText(this) + "）";
        }
        return "悬浮球与原子岛互斥，点这里切换模式与调整样式";
    }

    private void refreshFloatRow() {
        try {
            String label = floatModeLabel();
            int color = floatModeColor();
            if (floatRow != null) Ui.setItemDesc(floatRow, floatModeDesc());
            if (floatPill != null) Ui.stylePill(floatPill, label, color);
            if (floatFolderPill != null) Ui.stylePill(floatFolderPill, label, color);
        } catch (Throwable ignore) { }
    }

    /** 一组行放进同一张圆角卡片，行间自动加分隔线。 */
    private LinearLayout grp(View... rows) {
        LinearLayout g = Ui.group(this);
        for (int i = 0; i < rows.length; i++) {
            if (i > 0) g.addView(Ui.divider(this));
            g.addView(rows[i]);
        }
        return g;
    }

    /** 跳转到某个页面的一行（右侧小箭头）。 */
    private View nav(String icon, int color, String title, String desc, final Class<?> cls) {
        return Ui.item(this, icon, color, title, desc, Ui.chevron(this), v -> open(cls));
    }

    /** 点一下执行动作的一行（右侧小箭头）。 */
    private View act(String icon, int color, String title, String desc,
                     View.OnClickListener click) {
        return Ui.item(this, icon, color, title, desc, Ui.chevron(this), click);
    }

    /** Shell 开关 + Shizuku 授权行（放入权限文件夹）。 */
    private void addShellRows(java.util.List<View> target) {
        boolean on = PhoneBridge.allowPrivSh(this);
        final android.widget.Switch sw = new android.widget.Switch(this);
        sw.setChecked(on);
        sw.setOnCheckedChangeListener((b, checked) -> {
            if (refreshingShell) return;
            if (checked == PhoneBridge.allowPrivSh(this)) return;
            if (!checked) {
                PhoneBridge.setAllowPrivSh(this, false);
                android.widget.Toast.makeText(this, "已关闭：DSH 不能再执行系统命令",
                        android.widget.Toast.LENGTH_SHORT).show();
                return;
            }
            new android.app.AlertDialog.Builder(this)
                    .setTitle("允许 DSH 执行系统命令？")
                    .setMessage("打开之后，DSH 里的 agent 可以：\n"
                            + "· 执行 shell 命令（需要 Shizuku 已授权）\n"
                            + "· 读写 /sdcard、/data/local/tmp、容器 root 目录\n\n"
                            + "这等于把手机的一部分控制权交出去。只在需要时打开。")
                    .setNegativeButton("取消", (d, w) -> {
                        refreshingShell = true;
                        b.setChecked(false);
                        refreshingShell = false;
                    })
                    .setPositiveButton("允许", (d, w) -> {
                        PhoneBridge.setAllowPrivSh(this, true);
                    })
                    .setOnCancelListener(d -> {
                        refreshingShell = true;
                        b.setChecked(false);
                        refreshingShell = false;
                    })
                    .show();
        });

        target.add(Ui.item(this, "🖥", Ui.WARN, "Shell 开关",
                "允许执行系统命令（phone_sh / phone_fs）· Shizuku："
                        + ShizukuBridge.statusText(this),
                sw, v -> sw.performClick()));
        if (!ShizukuBridge.hasPermission()) {
            target.add(Ui.item(this, "🔑", Ui.ACCENT, "用 Shizuku 授权（不用电脑）",
                    "没授权的话开关打开也不会生效 · 当前：" + ShizukuBridge.statusText(this),
                    Ui.chevron(this),
                    v -> ShizukuBridge.showGrantDialog(this, this::recreate)));
        }
    }

    private void pluginSafeMode() {
        final java.util.List<String> off = Env.disabledBundles(this);
        String msg;
        if (off.isEmpty()) {
            msg = "当前所有插件都启用着。\n\n"
                + "如果界面被某个插件卡住（白屏 / Failed to load plugins），"
                + "可以在这里手动进安全模式：只加载官方插件和自带插件，"
                + "其余第三方插件先停掉，等界面回来了再逐个试。";
        } else {
            StringBuilder sb = new StringBuilder("已停用的插件：\n");
            for (String s : off) {
                sb.append("  · ").append(s).append('\n')
                  .append("      ").append(Env.pluginFileState(this, s)).append('\n');
            }
            sb.append("\n「恢复全部」会把它们重新加回加载列表，文件挪回原位（推荐）。\n")
              .append("「彻底删除」则把文件也一并删掉 —— 连 pnpm 商店里那份副本一起，")
              .append("之后想再用只能重新装一次。\n\n")
              .append("说明：停用时文件是挪走而不是删除，所以还能一键恢复；")
              .append("用「彻底删除」才会真正清掉。");
            msg = sb.toString();
        }
        final boolean empty = off.isEmpty();
        android.app.AlertDialog.Builder b = new android.app.AlertDialog.Builder(this)
                .setTitle("插件安全模式")
                .setMessage(msg)
                .setPositiveButton(empty ? "进入安全模式" : "恢复全部", (d, w) -> {
                    int n = empty ? Env.enterSafeMode(this) : Env.restoreDisabledBundles(this);
                    android.widget.Toast.makeText(this,
                            empty ? ("已停用 " + n + " 个插件，重启 DSH 后生效")
                                  : ("已恢复 " + n + " 个插件，重启 DSH 后生效"),
                            android.widget.Toast.LENGTH_LONG).show();
                    recreate();
                })
                .setNegativeButton("取消", null);
        if (!empty) {
            b.setNeutralButton("彻底删除", (d, w) -> confirmPurge(off));
        }
        b.show();
    }

    private void confirmPurge(final java.util.List<String> off) {
        StringBuilder sb = new StringBuilder("会彻底删除这些插件的所有文件：\n");
        for (String s : off) sb.append("  · ").append(s).append('\n');
        sb.append("\n包括 node_modules 里的原位目录、.dsh-disabled 里的备份，")
          .append("以及 pnpm 商店里的副本。\n\n")
          .append("删掉之后想再用只能重新安装。确定吗？");
        new android.app.AlertDialog.Builder(this)
                .setTitle("彻底删除这些插件？")
                .setMessage(sb.toString())
                .setPositiveButton("删除", (d, w) -> {
                    int n = Env.purgeDisabledPlugins(this);
                    android.widget.Toast.makeText(this,
                            "已彻底删除 " + n + " 个插件（含文件）",
                            android.widget.Toast.LENGTH_LONG).show();
                    recreate();
                })
                .setNegativeButton("不删", null)
                .show();
    }

    private void pickRegion() {
        final String[] values = {Region.CN, Region.GLOBAL};
        final String[] labels = {"中国大陆（阿里云 / 中科大镜像）", "非中国大陆（Ubuntu 官方源 / nodejs.org）"};
        int cur = Region.isCn(this) ? 0 : 1;
        new android.app.AlertDialog.Builder(this)
                .setTitle("环境安装源")
                .setSingleChoiceItems(labels, cur, (d, which) -> {
                    Region.set(this, values[which]);
                    d.dismiss();
                    final boolean[] wrote = {false};
                    try {
                        java.io.File rootfs = new java.io.File(Env.base(this), "rootfs");
                        if (new java.io.File(rootfs, "usr/bin/bash").exists()) {
                            Region.applyAptSources(this, rootfs);
                            Region.applyNpmrc(this, rootfs);
                            wrote[0] = true;
                        }
                    } catch (Throwable ignore) { }
                    android.widget.Toast.makeText(this,
                            "已改为" + Region.label(this)
                            + (wrote[0] ? " —— 容器里的 apt 源与 npm 源已同步更新"
                                        : " —— 容器还没装好，装的时候会按新地区走"),
                            android.widget.Toast.LENGTH_LONG).show();
                    recreate();
                })
                .setNegativeButton("取消", null)
                .show();
    }

    private void workspaceMenu() {
        final String ws = "/sdcard/dsh";
        java.io.File base = Env.base(this);
        String procs = ProcCleanup.describe(base);
        String msg = "工作区路径（在电脑/文件管理器里就是手机的）\n"
                + "  内部路径：/storage/emulated/0/dsh\n"
                + "  手机上看：内部存储 → dsh 文件夹\n"
                + "  用 MT 管理器 / ES 之类的文件管理器直接进这个目录即可，"
                + "DSH 读写的文件都在里面。\n\n"
                + "容器相关进程\n" + procs;
        new android.app.AlertDialog.Builder(this)
                .setTitle("工作区与占用")
                .setMessage(msg)
                .setPositiveButton("复制工作区路径", (d, w) -> {
                    copyText("内部存储/dsh（完整路径 " + ws + "）");
                })
                .setNeutralButton("清理残留进程", (d, w) -> confirmCleanup())
                .setNegativeButton("关闭", null)
                .show();
    }

    private void confirmCleanup() {
        java.io.File base = Env.base(this);
        final java.util.List<ProcLogic.Item> list = ProcCleanup.scan(base);
        if (list.isEmpty()) {
            android.widget.Toast.makeText(this, "没有残留进程，不用清理", android.widget.Toast.LENGTH_SHORT).show();
            return;
        }
        StringBuilder sb = new StringBuilder("会强制结束下面这些进程（SIGKILL）：\n\n");
        for (ProcLogic.Item it : list) {
            sb.append("· [").append(it.pid).append("] ").append(it.kind).append('\n');
        }
        sb.append("\n它们都是本 App 自己的容器进程，不是别的应用。\n\n")
          .append("结束 DSH 会中断正在进行的对话（会话记录不会丢，下次打开还在）。")
          .append("容器里跑着的虚拟屏应用也会一起没。");
        new android.app.AlertDialog.Builder(this)
                .setTitle("清理 " + list.size() + " 个残留进程？")
                .setMessage(sb.toString())
                .setPositiveButton("清理", (d, w) -> {
                    int n = ProcCleanup.killAll(base);
                    Env.report(this, "  [清理] 用户手动清理残留容器进程 " + n + " 个\n");
                    android.widget.Toast.makeText(this,
                            "已清理 " + n + " 个进程；如需重新启动可在终端点「手动重启」",
                            android.widget.Toast.LENGTH_LONG).show();
                    DshService.requestManualRestart(this);
                    recreate();
                })
                .setNegativeButton("算了", null)
                .show();
    }

    private String procSummary() {
        try {
            int n = ProcCleanup.scan(Env.base(this)).size();
            return n == 0 ? "容器没在跑" : ("容器进程 " + n + " 个");
        } catch (Throwable t) {
            return "容器状态读不到";
        }
    }

    private void copyText(String s) {
        try {
            android.content.ClipboardManager cm = (android.content.ClipboardManager)
                    getSystemService(CLIPBOARD_SERVICE);
            cm.setPrimaryClip(android.content.ClipData.newPlainText("dsh", s));
            android.widget.Toast.makeText(this, "已复制：" + s, android.widget.Toast.LENGTH_LONG).show();
        } catch (Throwable t) {
            android.widget.Toast.makeText(this, "复制失败：" + t, android.widget.Toast.LENGTH_SHORT).show();
        }
    }

    private void open(Class<?> cls) {
        try {
            startActivity(new Intent(this, cls));
        } catch (Throwable t) {
            android.widget.Toast.makeText(this, "打不开: " + t, android.widget.Toast.LENGTH_LONG).show();
        }
    }

    // ─────────────────── 录制屏幕内声音 ───────────────────

    private String audioHint() {
        if (AudioCapture.isRecording()) {
            java.io.File f = AudioCapture.currentFile();
            return "正在录" + (f == null ? "" : "：" + f.getName())
                    + " · 点这里停止（录到声音需要对方应用允许被录音）";
        }
        return "让 AI 听到手机正在播放的声音（视频/音乐/游戏），录成 WAV 放进工作区";
    }

    private void toggleAudioCapture() {
        if (AudioCapture.isRecording()) {
            java.io.File f = AudioCapture.stop();
            long peak = AudioCapture.lastPeak();
            String msg = "已停止录制";
            if (peak == 0) {
                msg += "（这段是静音：正在播放的应用不允许被录音）";
            }
            if (f != null) msg += "\n" + f.getAbsolutePath();
            android.widget.Toast.makeText(this, msg, android.widget.Toast.LENGTH_LONG).show();
            refreshAudioRow();
            return;
        }
        open(AudioCaptureActivity.class);
    }

    private void refreshAudioRow() {
        if (audioRow == null) return;
        try {
            boolean rec = AudioCapture.isRecording();
            Ui.setItemTitle(audioRow, rec ? "停止录制屏幕内声音" : "录制屏幕内声音");
            Ui.setItemDesc(audioRow, audioHint());
            if (audioPill != null) {
                Ui.stylePill(audioPill, rec ? "录制中" : "未录制", rec ? Ui.WARN : Ui.SUB);
            }
        } catch (Throwable ignore) { }
    }

    @Override
    protected void onResume() {
        super.onResume();
        refreshFloatRow();
        refreshBodyRow();
        refreshAudioRow();
        refreshCamRow();
    }

    private void refreshBodyRow() {
        if (bodyRow == null) return;
        try {
            boolean on = PhoneBodySensor.isEnabled(this);
            Ui.setItemDesc(bodyRow, PhoneBodySensor.statusText(this));
            if (bodyPill != null) {
                Ui.stylePill(bodyPill, on ? "已开启" : "已关闭", on ? Ui.ok() : Ui.SUB);
            }
        } catch (Throwable ignore) { }
    }

    private void showBodySensorDialog() {
        final boolean on = PhoneBodySensor.isEnabled(this);
        boolean uOk = PhoneBodySensor.hasUsageAccess(this);
        boolean nOk = PhoneBodySensor.hasNotifAccess(this);
        String msg = "给容器内的感知/好奇类插件提供本机状态与实时事件（默认关闭，不开启零开销）：\n\n"
                + "· 状态文件：/sdcard/dsh/phone-body.jsonl\n"
                + "· 事件文件：/sdcard/dsh/phone-events.jsonl\n"
                + "· 即时接口：PhoneBridge GET /body/now\n"
                + "· 隐私红线：通知事件只记录应用包名与时刻，绝不读取标题与内容。\n\n"
                + "当前开关：" + (on ? "已开启" : "已关闭") + "\n"
                + "使用情况访问：" + (uOk ? "已授权" : "未授权（前台/应用排行用）") + "\n"
                + "通知使用权：" + (nOk ? "已授权" : "未授权（可选，通知事件用）");
        new android.app.AlertDialog.Builder(this)
                .setTitle("手机感知（身体读数）")
                .setMessage(msg)
                .setPositiveButton(on ? "关闭感知" : "开启感知", (d, w) -> {
                    PhoneBodySensor.setEnabled(this, !on);
                    android.widget.Toast.makeText(this,
                            on ? "已关闭手机感知" : "已开启手机感知（息屏自动降频省电）",
                            android.widget.Toast.LENGTH_SHORT).show();
                    refreshBodyRow();
                })
                .setNeutralButton(uOk ? "通知使用权设置" : "去开使用情况权限", (d, w) -> {
                    if (uOk) PhoneBodySensor.openNotifSettings(this);
                    else PhoneBodySensor.openUsageSettings(this);
                })
                .setNegativeButton("关闭", null)
                .show();
    }

    // ─────────────────── 相机（视觉模块用）───────────────────

    private boolean camGranted() {
        try {
            return checkSelfPermission(android.Manifest.permission.CAMERA)
                    == android.content.pm.PackageManager.PERMISSION_GRANTED;
        } catch (Throwable t) {
            return false;
        }
    }

    private String camHint() {
        return camGranted()
                ? "已授权 · 容器里 GET /cam?facing=back 可后台拍照"
                : "未授权 · 点这里授权一次，视觉模块才能在后台拍照";
    }

    private void askCamera() {
        if (camGranted()) {
            android.widget.Toast.makeText(this, "相机权限已授予",
                    android.widget.Toast.LENGTH_SHORT).show();
            return;
        }
        try {
            requestPermissions(new String[]{android.Manifest.permission.CAMERA}, 0xCA01);
        } catch (Throwable t) {
            android.widget.Toast.makeText(this, "申请失败：" + t,
                    android.widget.Toast.LENGTH_LONG).show();
        }
    }

    private void refreshCamRow() {
        if (camRow == null) return;
        try {
            Ui.setItemDesc(camRow, camHint());
            if (camPill != null) {
                boolean g = camGranted();
                Ui.stylePill(camPill, g ? "已授权" : "未授权", g ? Ui.ok() : Ui.WARN);
            }
        } catch (Throwable ignore) { }
    }

    // ─────────────────── 性能体检 ───────────────────

    private void runPerfCheck() {
        android.widget.Toast.makeText(this, "正在体检（约 1–10 秒）…",
                android.widget.Toast.LENGTH_SHORT).show();
        new Thread(() -> {
            String msg;
            try {
                msg = Perf.snapshot(PhonePermActivity.this);
            } catch (Throwable t) {
                msg = "体检失败：" + t;
            }
            final String out = msg;
            runOnUiThread(() -> {
                android.widget.Toast.makeText(PhonePermActivity.this, out,
                        android.widget.Toast.LENGTH_LONG).show();
                copyText(out);
            });
        }, "dsh-perf").start();
    }

    private static String dnsModeLabel(String mode) {
        if (NetworkEpochMonitor.DNS_IPV4.equals(mode)) return "纯 IPv4（兼容残缺 IPv6 运营商）";
        if (NetworkEpochMonitor.DNS_NATIVE.equals(mode)) return "原生解析";
        return "auto（双栈 IPv4 优先 + 宿主兜底）";
    }

    private void cycleDnsMode() {
        String cur = NetworkEpochMonitor.dnsMode(this);
        String next = NetworkEpochMonitor.DNS_AUTO.equals(cur)
                ? NetworkEpochMonitor.DNS_IPV4
                : (NetworkEpochMonitor.DNS_IPV4.equals(cur)
                        ? NetworkEpochMonitor.DNS_NATIVE
                        : NetworkEpochMonitor.DNS_AUTO);
        NetworkEpochMonitor.setDnsMode(this, next);
        android.widget.Toast.makeText(this, "DNS 模式已切为：" + dnsModeLabel(next) + "（重启后生效）",
                android.widget.Toast.LENGTH_SHORT).show();
        recreate();
    }

    private void toggleNetEpoch() {
        boolean next = !NetworkEpochMonitor.isNetEpochEnabled(this);
        NetworkEpochMonitor.setNetEpochEnabled(this, next);
        android.widget.Toast.makeText(this,
                next ? "已开启切网自动回收僵尸连接（重启后生效）" : "已关闭切网连接回收（重启后生效）",
                android.widget.Toast.LENGTH_SHORT).show();
        recreate();
    }
}
