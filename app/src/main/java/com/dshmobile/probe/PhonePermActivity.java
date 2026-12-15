package com.dshmobile.probe;

import android.app.Activity;
import android.app.Dialog;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.Bundle;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

/**
 * 「手机权限」—— 类文件夹分级折叠结构。
 *
 * <p>把所有本机设置按功能收进 5 个可展开/收起的文件夹卡片里，
 * 默认折叠收口、点一下向下分叉展开；各文件夹自带状态摘要胶囊，
 * 保证主列表一眼清爽、常用项直达。
 */
public class PhonePermActivity extends Activity {

    private static final String FOLDER_PREFS = "dsh_perm_folders";
    private static final int REQ_SPLASH_HTML = 2101;
    private Dialog splashPreview;
    private boolean renderedLight;
    private android.widget.ScrollView scroll;
    private OrbitView orbit;
    private View safeTopRow, styleRow, htmlRow, regionRow, memoryRow, workspaceRow;
    private View shellRow, grantRow, pluginRow;
    private TextView disabledBadge;

    @Override protected void onSaveInstanceState(Bundle state) {
        state.putInt("permScroll",scroll.getScrollY());
        super.onSaveInstanceState(state);
    }

    private void refreshAppearance() {
        boolean safe = MainActivity.isTopSafeAreaMode(this);
        Ui.setItemTitle(safeTopRow, safe ? "顶部显示安全区（已开启）" : "顶部显示安全区（全屏壁纸）");
        Ui.setItemDesc(safeTopRow, safe ? "避开状态栏与挖孔，点按切回全屏壁纸" : "壁纸通顶，按钮被遮挡时可开启安全区");
        Ui.setItemDesc(styleRow,CustomSplash.activeStyleLabel(this) + " · 点按切换（支持自定义 HTML）");
        Ui.setItemDesc(htmlRow,CustomSplash.summary(this));
        orbit.refreshPalette();
    }

    private void refreshGrant() {
        String status = ShizukuBridge.statusText(this);
        Ui.setItemDesc(shellRow,"允许执行系统命令（phone_sh / phone_fs）· Shizuku：" + status);
        Ui.setItemDesc(grantRow,"没授权的话开关打开也不会生效 · 当前：" + status);
        grantRow.setVisibility(ShizukuBridge.hasPermission() ? View.GONE : View.VISIBLE);
    }

    private void refreshPlugins() {
        int n = Env.disabledBundles(this).size();
        Ui.setItemDesc(pluginRow,n == 0 ? "正常（所有插件都会加载）" : "已停用 " + n + " 个插件 · 点这里恢复或彻底删除");
        Ui.stylePill((TextView)Ui.itemRight(pluginRow),n == 0 ? "正常" : "停用 " + n,n == 0 ? Ui.ok() : Ui.WARN);
        disabledBadge.setText("停用 " + n);
        disabledBadge.setVisibility(n == 0 ? View.GONE : View.VISIBLE);
    }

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
        renderedLight = Ui.isLight();
        Ui.applySystemBars(this);
        LinearLayout root = Ui.scaffold(this, "手机权限", null, v -> finish());
        scroll = (android.widget.ScrollView) root.getParent();
        orbit = new OrbitView(this,Ui.isLight(),false);
        scroll.setOnScrollChangeListener((v,x,y,ox,oy) -> orbit.setReveal(y));
        if (savedInstanceState != null) scroll.post(() -> scroll.scrollTo(0,savedInstanceState.getInt("permScroll")));
        root.addView(orbit,
                ViewGroup.LayoutParams.MATCH_PARENT,Ui.dp(this,137));
        runtime = Ui.status(this,"",Ui.SUB);
        runtime.setGravity(Gravity.CENTER);
        root.addView(runtime);
        LinearLayout stats = new LinearLayout(this);
        stats.setPadding(0,Ui.dp(this,10),0,Ui.dp(this,18));
        for (int i=0;i<summary.length;i++) {
            summary[i] = Ui.hint(this,"");
            summary[i].setGravity(Gravity.CENTER);
            stats.addView(summary[i],new LinearLayout.LayoutParams(0,ViewGroup.LayoutParams.WRAP_CONTENT,1));
        }
        root.addView(stats);
        LinearLayout tools = Ui.group(this);
        tools.addView(nav("🧩",Ui.ACCENT,"插件市场",null,PluginMarketActivity.class));

        // Tdsh—su 专属测试能力控制台（#1 切网连接回收 / #2 双栈 DNS / #5 MT 私有目录直读 / 长按语音指令）
        Ui.settingsRow(tools.getChildAt(0),false);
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
                        runOnUiThread(() -> Panels.alert(this)
                                .setTitle("麦克风硬件自检")
                                .setMessage(report)
                                .setPositiveButton("确定", null)
                                .show());
                    }, "su-mic-probe").start()));
            final String curDns = NetworkEpochMonitor.dnsMode(this);
            suItems.add(Ui.item(this, "🌐", Ui.ACCENT, "双栈 DNS 解析模式",
                    "当前：" + dnsModeLabel(curDns) + " · 点击切换（下次重启生效）",
                    Ui.pill(this, curDns, Ui.ACCENT),
                    v -> { cycleDnsMode(this);
                        String mode = NetworkEpochMonitor.dnsMode(this);
                        Ui.setItemDesc(v,"当前：" + dnsModeLabel(mode) + " · 点击切换（下次重启生效）");
                        Ui.stylePill((TextView)Ui.itemRight(v),mode,Ui.ACCENT); }));
            final boolean netOn = NetworkEpochMonitor.isNetEpochEnabled(this);
            suItems.add(Ui.item(this, "🔁", Ui.ACCENT, "切网自动回收僵尸连接",
                    "代次 " + NetworkEpochMonitor.currentEpoch() + " · 已感知切网 "
                            + NetworkEpochMonitor.switchCount() + " 次",
                    Ui.pill(this, netOn ? "已开启" : "已关闭", netOn ? Ui.ok() : Ui.SUB),
                    v -> { toggleNetEpoch(this);
                        boolean enabled = NetworkEpochMonitor.isNetEpochEnabled(this);
                        Ui.stylePill((TextView)Ui.itemRight(v),enabled ? "已开启" : "已关闭",enabled ? Ui.ok() : Ui.SUB); }));
            suItems.add(Ui.item(this, "📂", Ui.ACCENT, "私有目录直读",
                    "在 MT 管理器 / 系统「文件」侧栏可直接浏览「Tdsh—su 数据与会话」与「运行环境」",
                    Ui.pill(this, "已就绪", Ui.ok()),
                    v -> android.widget.Toast.makeText(this,
                            "打开 MT 管理器侧栏 → 添加本地/外部存储 → 选「Tdsh—su 数据与会话」即可免 Root 直读",
                            android.widget.Toast.LENGTH_LONG).show()));
            root.addView(folderCard("su_lab", "⚡", Ui.ACCENT,
                    "Tdsh—su 极速版实验室",
                    "零 Ubuntu · 零 proot · 端口 " + Env.DSH_PORT + " · 完全隔离于主版 Tdsh",
                    Ui.pill(this, BuildConfig.VERSION_NAME, Ui.ok()),
                    false, suItems));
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
        camRow = Ui.item(this, "📷", Ui.ACCENT, "相机", camHint(),
                camPill, v -> askCamera());

        boolean bodyOn = PhoneBodySensor.isEnabled(this);
        bodyPill = Ui.pill(this, bodyOn ? "已开启" : "已关闭", bodyOn ? Ui.ok() : Ui.SUB);
        bodyRow = Ui.item(this, "🫀", Ui.ACCENT, "手机感知",
                PhoneBodySensor.statusText(this), bodyPill, v -> showBodySensorDialog());

        java.util.List<View> permItems = new java.util.ArrayList<>();
        allowCount = Ui.pill(this,"白名单 " + allowN,Ui.ACCENT);
        permItems.add(Ui.item(this, "📱", Ui.ACCENT, "手机控制",
                "允许 DSH 操作哪些应用",
                allowCount,
                v -> open(AppControlActivity.class)));
        addShellRows(permItems);
        permItems.add(bodyRow);
        permItems.add(camRow);
        permItems.add(audioRow);

        root.addView(folderCard("perm", "🔐", Ui.ACCENT,
                "权限与手机控制",
                "应用白名单 · Shell / Shizuku · 手机感知 · 相机 · 内录",
                null,
                true, permItems));

        root.addView(tools);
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
        bgItems.add(memoryRow = act("🧠", Ui.ACCENT, "内存看护", MemGuard.summary(this),
                v -> MemGuard.show(this, () -> Ui.setItemDesc(memoryRow,MemGuard.summary(this)))));

        tools.addView(folderCard("bg", "⚙️", Ui.ACCENT,
                "浮窗与后台运行",
                "悬浮球与原子岛 · 常驻服务 · 虚拟屏 · 性能与内存",
                floatFolderPill,
                false, bgItems));

        /* ═══════════ 📁 文件夹 3：模型与网络源 ═══════════ */
        int relayN = Providers.load(this).size();
        java.util.List<View> modelItems = new java.util.ArrayList<>();
        modelItems.add(nav("🔌", Ui.ACCENT, "中转站",
                relayN == 0 ? "接入第三方网关 / 自定义提供方"
                            : "已接入 " + relayN + " 个提供方 · 模型会出现在选择器里",
                RelayActivity.class));
        modelItems.add(regionRow = act("🌐", Ui.ACCENT, "环境安装源",
                "当前：" + Region.label(this) + " · 下载慢或失败可切换镜像源",
                v -> pickRegion()));

        tools.addView(folderCard("model", "🔌", Ui.ACCENT,
                "模型与安装源",
                "第三方中转站 · 容器 apt / npm 镜像源",
                Ui.pill(this, relayN == 0 ? Region.label(this) : (relayN + " 个中转站"), Ui.SUB),
                false, modelItems));

        /* ═══════════ 📁 文件夹 4：外观与版本 ═══════════ */
        Changelog.Entry curLog = Changelog.current();
        java.util.List<View> lookItems = new java.util.ArrayList<>();
        final boolean safeTopOn = MainActivity.isTopSafeAreaMode(this);
        lookItems.add(safeTopRow = act("📱", Ui.ACCENT,
                safeTopOn ? "顶部显示安全区（已开启）" : "顶部显示安全区（全屏壁纸）",
                safeTopOn ? "画面严格避让状态栏与挖孔，防第三方插件按钮重叠；点此切回全屏壁纸"
                          : "壁纸通顶零黑条；若第三方插件顶部按钮被通知栏挡住，点此开启硬安全区（即时生效）",
                v -> {
                    boolean next = !MainActivity.isTopSafeAreaMode(this);
                    MainActivity.setTopSafeAreaMode(this, next);
                    android.widget.Toast.makeText(this,
                            next ? "已开启顶部显示安全区（即时生效）" : "已切回全屏壁纸覆盖（即时生效）",
                            android.widget.Toast.LENGTH_SHORT).show();
                    refreshAppearance();
                }));
        lookItems.add(styleRow = act("◐", Ui.ACCENT, "开屏动画风格",
                CustomSplash.activeStyleLabel(this) + " · 点按切换（支持自定义 HTML）",
                v -> showSplashStyleChooser()));
        lookItems.add(htmlRow = act("✨", Ui.ACCENT, "自定义 HTML 开屏",
                CustomSplash.summary(this), v -> showCustomSplashManager()));
        lookItems.add(act("▶", Ui.ACCENT, "预览开屏动画",
                "右上角切换宇宙/黑白/自定义 HTML，轻触收尾退出", v -> showSplashPreview()));
        lookItems.add(nav("🎨", Ui.ACCENT, "桌面图标",
                "更换桌面快捷方式与通知栏图标配色", IconActivity.class));
        lookItems.add(nav("📝", Ui.ACCENT, "更新日志",
                curLog == null ? "这一版改了什么"
                               : "v" + curLog.version + " · 第 " + curLog.code + " 版更新记录",
                ChangelogActivity.class));

        tools.addView(folderCard("look", "🎨", Ui.ACCENT,
                "外观与更新日志",
                "顶部安全区 · 桌面图标 · 版本更新说明",
                Ui.pill(this, lookItems.size() + " 项", Ui.SUB),
                false, lookItems));

        /* ═══════════ 📁 文件夹 5：进阶与维护 ═══════════ */
        String cur = KernelUpgrade.installedVersion(this);
        int offN = Env.disabledBundles(this).size();
        View safeRow = pluginRow = Ui.item(this, "🛡", offN == 0 ? Ui.ACCENT : Ui.WARN, "插件安全模式",
                offN == 0 ? "正常（所有插件都会加载）"
                          : "已停用 " + offN + " 个插件 · 点这里恢复或彻底删除",
                Ui.pill(this, "已停用 " + offN, Ui.WARN),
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
        advItems.add(workspaceRow = act("📂", Ui.ACCENT, "工作区与占用",
                "共享目录路径 · " + procSummary(),
                v -> workspaceMenu()));
        advItems.add(act("📋", Ui.ACCENT, "复制运行日志",
                "遇到异常时点这里复制诊断日志发给开发者",
                v -> android.widget.Toast.makeText(this,
                        Env.copyReportToClipboard(this, 300),
                        android.widget.Toast.LENGTH_LONG).show()));

        tools.addView(folderCard("adv", "🛠", offN > 0 ? Ui.WARN : Ui.ACCENT,
                "进阶与维护",
                "内核升级 · 插件安全模式 · 终端 · 备份 · 日志",
                disabledBadge = Ui.pill(this, "停用 " + offN, Ui.WARN),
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
        final LinearLayout card;
        if ("perm".equals(key) || "su_lab".equals(key)) card = Ui.group(this);
        else {
            card = new LinearLayout(this);
            card.setOrientation(LinearLayout.VERTICAL);
            card.setLayoutParams(new LinearLayout.LayoutParams(-1,-2));
        }
        final boolean[] open = { isFolderOpen(key, defaultOpen) };

        // 文件夹头行
        LinearLayout header = new LinearLayout(this);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);
        header.setMinimumHeight(Ui.dp(this,56));
        header.setPadding(Ui.dp(this,16),Ui.dp(this,10),Ui.dp(this,16),Ui.dp(this,10));
        Ui.press(header,24);
        header.setLayoutParams(new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        header.addView(Ui.iconBadge(this, icon, color));

        TextView tvTitle = new TextView(this);
        tvTitle.setText(title);
        tvTitle.setTextSize(16);
        tvTitle.setTypeface(android.graphics.Typeface.create("sans-serif-medium",android.graphics.Typeface.NORMAL));
        tvTitle.setTextColor(Ui.TEXT);
        tvTitle.setContentDescription(title + "，" + summary);
        header.addView(tvTitle,new LinearLayout.LayoutParams(0,ViewGroup.LayoutParams.WRAP_CONTENT,1));
        if (badge != null && ("adv".equals(key) || color == Ui.WARN || "su_lab".equals(key) || badge == floatFolderPill)) {
            LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            blp.leftMargin = Ui.dp(this, 8);
            badge.setLayoutParams(blp);
            header.addView(badge);
        }

        final TextView arrow = Ui.chevron(this);
        arrow.setRotation(open[0] ? 90 : 0);
        header.addView(arrow);
        card.addView(header);

        final LinearLayout bodyWrap = new LinearLayout(this);
        bodyWrap.setOrientation(LinearLayout.VERTICAL);
        bodyWrap.setVisibility(open[0] ? View.VISIBLE : View.GONE);
        bodyWrap.setBackground(Ui.round(Ui.FIELD,0,20,this));
        LinearLayout.LayoutParams inset = new LinearLayout.LayoutParams(-1,-2);
        int margin = Ui.dp(this,10);
        inset.setMargins(margin,0,margin,margin);
        bodyWrap.setLayoutParams(inset);
        for (View item : items) {
            Ui.settingsRow(item,true);
            bodyWrap.addView(item);
        }
        card.addView(bodyWrap);
        header.setContentDescription(title + (open[0] ? "，已展开" : "，已折叠") + "，" + summary);

        header.setOnClickListener(v -> {
            open[0] = !open[0];
            setFolderOpen(key, open[0]);
            bodyWrap.setVisibility(open[0] ? View.VISIBLE : View.GONE);
            header.setContentDescription(title + (open[0] ? "，已展开" : "，已折叠") + "，" + summary);
            arrow.animate().rotation(open[0] ? 90 : 0).setDuration(160).start();
        });

        return card;
    }

    private TextView runtime, allowCount;
    private final TextView[] summary = new TextView[3];

    private void refreshOverview() {
        if (runtime == null) return;
        boolean active = DshService.isAlive() && DshService.getUrl() != null && !DshService.isUserStopped(this);
        runtime.setText(active ? "●  运行中" : "○  未运行");
        runtime.setTextColor(active ? Ui.ok() : Ui.SUB);
        int count = PhoneBridge.allowed(this).size();
        allowCount.setText(getString(R.string.panel_allow_short,count));
        summary[0].setText(camGranted() ? "相机已授权" : "相机未授权");
        summary[1].setText(PhoneBodySensor.isEnabled(this) ? "感知已开启" : "感知已关闭");
        summary[2].setText(getString(R.string.panel_allow,count));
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

    private void pickCustomSplashHtml() {
        try {
            startActivityForResult(CustomSplash.buildPickerIntent(), REQ_SPLASH_HTML);
        } catch (Throwable t) {
            Toast.makeText(this, "打不开文件选择器：" + t.getMessage(), Toast.LENGTH_LONG).show();
        }
    }

    private void showSplashStyleChooser() {
        String[] opts = {
                "宇宙色彩（默认）",
                "黑白简约",
                CustomSplash.hasCustomHtml(this) ? "自定义 HTML 动画（已上传）" : "自定义 HTML 动画（去上传）"
        };
        String curStyle = CustomSplash.activeStyle(this);
        int checked = CustomSplash.STYLE_MONO.equals(curStyle) ? 1
                : (CustomSplash.STYLE_HTML.equals(curStyle) ? 2 : 0);
        Panels.alert(this)
                .setTitle("开屏动画风格")
                .setSingleChoiceItems(opts, checked, (d, which) -> {
                    d.dismiss();
                    if (which == 0) {
                        CustomSplash.setStyle(this, CustomSplash.STYLE_COSMIC);
                        Toast.makeText(this, "已切换为宇宙色彩（默认）", Toast.LENGTH_SHORT).show();
                        refreshAppearance();
                    } else if (which == 1) {
                        CustomSplash.setStyle(this, CustomSplash.STYLE_MONO);
                        Toast.makeText(this, "已切换为黑白简约", Toast.LENGTH_SHORT).show();
                        refreshAppearance();
                    } else if (CustomSplash.hasCustomHtml(this)) {
                        CustomSplash.setStyle(this, CustomSplash.STYLE_HTML);
                        Toast.makeText(this, "已切换为自定义 HTML 动画", Toast.LENGTH_SHORT).show();
                        refreshAppearance();
                    } else {
                        pickCustomSplashHtml();
                    }
                })
                .setNegativeButton("取消", null)
                .show();
    }

    private void showCustomSplashManager() {
        boolean has = CustomSplash.hasCustomHtml(this);
        String[] items = {
                "上传本地 HTML 文件（.html）",
                "立即预览当前开屏动画",
                "生成示例 HTML 模板并启用",
                "复制智能体编辑路径（供 AI 修改）",
                "清除自定义 HTML 并恢复默认"
        };
        Panels.alert(this)
                .setTitle("自定义 HTML 开屏")
                .setItems(items, (d, which) -> {
                    if (which == 0) {
                        pickCustomSplashHtml();
                    } else if (which == 1) {
                        if (!has) {
                            Toast.makeText(this, "尚未上传自定义 HTML，先预览当前默认开屏", Toast.LENGTH_SHORT).show();
                        }
                        showSplashPreview();
                    } else if (which == 2) {
                        String err = CustomSplash.installStarterTemplate(this, true);
                        Toast.makeText(this,
                                err == null ? "已生成 120 帧星云示例模板并启用，可立即预览或让智能体改写" : "失败：" + err,
                                Toast.LENGTH_LONG).show();
                        refreshAppearance();
                    } else if (which == 3) {
                        String p = CustomSplash.sharedHtmlFile().getAbsolutePath();
                        android.content.ClipboardManager cm =
                                (android.content.ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
                        if (cm != null) {
                            cm.setPrimaryClip(android.content.ClipData.newPlainText("custom-splash-path", p));
                        }
                        Panels.alert(this)
                                .setTitle("智能体自定义开屏说明")
                                .setMessage("已复制文件路径：\n" + p + "\n\n"
                                        + "你可以直接在对话中对智能体说：\n"
                                        + "「帮我把开屏动画改成赛博朋克风格」或「帮我改一下 custom-splash/index.html」。\n\n"
                                        + "智能体支持直接编辑该文件，或通过 `phone splash set <文件>` 一键生效。\n"
                                        + "HTML 内可监听 `onTdshSplashProgress(p, text)`、`onTdshSplashTheme(isLight)`、"
                                        + "`onTdshSplashCollapse()`，并调用 `TdshSplash.skip()` 跳过。")
                                .setPositiveButton("知道了", null)
                                .show();
                    } else if (which == 4) {
                        CustomSplash.clear(this);
                        Toast.makeText(this, "已清除自定义 HTML 并恢复默认开屏", Toast.LENGTH_SHORT).show();
                        refreshAppearance();
                    }
                })
                .setNegativeButton("关闭", null)
                .show();
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        if (requestCode == REQ_SPLASH_HTML) {
            if (resultCode == RESULT_OK && data != null && data.getData() != null) {
                String err = CustomSplash.importFromUri(this, data.getData(), true);
                Toast.makeText(this,
                        err == null ? "已上传并启用自定义 HTML 开屏，点「预览开屏动画」即可查看" : "上传失败：" + err,
                        Toast.LENGTH_LONG).show();
                refreshAppearance();
            }
            return;
        }
        super.onActivityResult(requestCode, resultCode, data);
    }

    private void showSplashPreview() {
        if (splashPreview != null) return;
        Dialog dialog = new Dialog(this, android.R.style.Theme_Material_NoActionBar_Fullscreen);
        splashPreview = dialog;
        final FrameLayout frame = new FrameLayout(this);
        final View[] activeView = new View[1];
        final String[] mode = { CustomSplash.activeStyle(this) };
        final android.os.Handler ticker = new android.os.Handler(android.os.Looper.getMainLooper());
        final boolean[] closed = { false };

        final Runnable closeNow = () -> {
            if (closed[0]) return;
            closed[0] = true;
            ticker.removeCallbacksAndMessages(null);
            View cur = activeView[0];
            if (cur instanceof CustomSplashView) {
                ((CustomSplashView) cur).collapse(dialog::dismiss);
            } else if (cur instanceof TdshSplashView) {
                ((TdshSplashView) cur).collapse(dialog::dismiss);
            } else {
                dialog.dismiss();
            }
        };

        final Runnable mountMode = () -> {
            View prev = activeView[0];
            if (prev instanceof CustomSplashView) ((CustomSplashView) prev).stopAnimating();
            else if (prev instanceof TdshSplashView) ((TdshSplashView) prev).stopAnimating();
            if (prev != null) frame.removeView(prev);

            if (CustomSplash.STYLE_HTML.equals(mode[0]) && CustomSplash.hasCustomHtml(this)) {
                CustomSplashView csv = new CustomSplashView(this, false);
                csv.setLightTheme(Ui.isLight());
                csv.setSkipListener(closeNow);
                activeView[0] = csv;
                frame.addView(csv, 0, new FrameLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
                // 预览时模拟真实启动进度，便于检查 onTdshSplashProgress 效果
                ticker.removeCallbacksAndMessages(null);
                final long t0 = android.os.SystemClock.uptimeMillis();
                final Runnable[] step = new Runnable[1];
                step[0] = () -> {
                    if (closed[0] || activeView[0] != csv) return;
                    float frac = Math.min(1f, (android.os.SystemClock.uptimeMillis() - t0) / 5500f);
                    csv.setProgress(frac);
                    csv.setStatus(frac >= 1f ? "预览已就绪" : "预览启动中");
                    if (frac < 1f) ticker.postDelayed(step[0], 120L);
                };
                ticker.postDelayed(step[0], 150L);
            } else {
                ticker.removeCallbacksAndMessages(null);
                TdshSplashView scene = new TdshSplashView(this);
                scene.setMonoStyle(CustomSplash.STYLE_MONO.equals(mode[0]));
                scene.setOnClickListener(v -> closeNow.run());
                activeView[0] = scene;
                frame.addView(scene, 0, new FrameLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
            }
        };
        mountMode.run();

        LinearLayout bar = new LinearLayout(this);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        int pad = Ui.dp(this, 12);

        TextView toggle = new TextView(this);
        toggle.setTextSize(11);
        toggle.setTextColor(Ui.TEXT);
        toggle.setBackground(Ui.round(Ui.CARD, 0, 24, this));
        toggle.setPadding(pad, pad / 2, pad, pad / 2);
        Ui.press(toggle, 24);
        toggle.setText(CustomSplash.styleLabel(mode[0]));
        toggle.setOnClickListener(v -> {
            if (CustomSplash.STYLE_COSMIC.equals(mode[0])) mode[0] = CustomSplash.STYLE_MONO;
            else if (CustomSplash.STYLE_MONO.equals(mode[0]) && CustomSplash.hasCustomHtml(this)) mode[0] = CustomSplash.STYLE_HTML;
            else mode[0] = CustomSplash.STYLE_COSMIC;
            toggle.setText(CustomSplash.styleLabel(mode[0]));
            mountMode.run();
        });
        bar.addView(toggle);

        TextView exit = new TextView(this);
        exit.setTextSize(11);
        exit.setTextColor(Ui.TEXT);
        exit.setBackground(Ui.round(Ui.CARD, 0, 24, this));
        exit.setPadding(pad, pad / 2, pad, pad / 2);
        Ui.press(exit, 24);
        exit.setText("退出");
        exit.setOnClickListener(v -> closeNow.run());
        LinearLayout.LayoutParams elp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        elp.leftMargin = Ui.dp(this, 8);
        bar.addView(exit, elp);

        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.TOP | Gravity.END);
        lp.topMargin = Ui.dp(this, 36);
        lp.setMarginEnd(pad);
        frame.addView(bar, lp);
        if (android.os.Build.VERSION.SDK_INT >= 30) {
            frame.setOnApplyWindowInsetsListener((v, i) -> {
                android.graphics.Insets safe = i.getInsetsIgnoringVisibility(
                        android.view.WindowInsets.Type.systemBars() | android.view.WindowInsets.Type.displayCutout());
                lp.topMargin = pad + safe.top;
                lp.setMarginEnd(pad + safe.right);
                bar.setLayoutParams(lp);
                return i;
            });
        }
        dialog.setContentView(frame);
        Window win = dialog.getWindow();
        android.view.WindowManager.LayoutParams attrs = win.getAttributes();
        attrs.preferredRefreshRate = HighFps.isPowerSave(this) ? 60f : 120f;
        win.setAttributes(attrs);
        win.getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
                | View.SYSTEM_UI_FLAG_FULLSCREEN | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
                | View.SYSTEM_UI_FLAG_LAYOUT_STABLE);
        dialog.setOnDismissListener(d -> {
            closed[0] = true;
            ticker.removeCallbacksAndMessages(null);
            View cur = activeView[0];
            if (cur instanceof CustomSplashView) ((CustomSplashView) cur).stopAnimating();
            else if (cur instanceof TdshSplashView) ((TdshSplashView) cur).stopAnimating();
            splashPreview = null;
        });
        dialog.show();
    }

    @Override protected void onDestroy() {
        if (splashPreview != null) splashPreview.dismiss();
        super.onDestroy();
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
        Ui.styleSwitch(sw);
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
            Panels.alert(this)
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

        target.add(shellRow = Ui.item(this, "🖥", Ui.WARN, "Shell 开关",
                "允许执行系统命令（phone_sh / phone_fs）· Shizuku："
                        + ShizukuBridge.statusText(this),
                sw, v -> sw.performClick()));
        {
            target.add(grantRow = Ui.item(this, "🔑", Ui.ACCENT, "用 Shizuku 授权（不用电脑）",
                    "没授权的话开关打开也不会生效 · 当前：" + ShizukuBridge.statusText(this),
                    Ui.chevron(this),
                    v -> ShizukuBridge.showGrantDialog(this, this::refreshGrant)));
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
        android.app.AlertDialog.Builder b = Panels.alert(this)
                .setTitle("插件安全模式")
                .setMessage(msg)
                .setPositiveButton(empty ? "进入安全模式" : "恢复全部", (d, w) -> {
                    int n = empty ? Env.enterSafeMode(this) : Env.restoreDisabledBundles(this);
                    android.widget.Toast.makeText(this,
                            empty ? ("已停用 " + n + " 个插件，重启 DSH 后生效")
                                  : ("已恢复 " + n + " 个插件，重启 DSH 后生效"),
                            android.widget.Toast.LENGTH_LONG).show();
                    refreshPlugins();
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
        Panels.alert(this)
                .setTitle("彻底删除这些插件？")
                .setMessage(sb.toString())
                .setPositiveButton("删除", (d, w) -> {
                    int n = Env.purgeDisabledPlugins(this);
                    android.widget.Toast.makeText(this,
                            "已彻底删除 " + n + " 个插件（含文件）",
                            android.widget.Toast.LENGTH_LONG).show();
                    refreshPlugins();
                })
                .setNegativeButton("不删", null)
                .show();
    }

    private void pickRegion() {
        final String[] values = {Region.CN, Region.GLOBAL};
        final String[] labels = {"中国大陆（阿里云 / 中科大镜像）", "非中国大陆（Ubuntu 官方源 / nodejs.org）"};
        int cur = Region.isCn(this) ? 0 : 1;
        Panels.alert(this)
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
                    Ui.setItemDesc(regionRow,"当前：" + Region.label(this) + " · 下载慢或失败可切换镜像源");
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
        Panels.alert(this)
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
        Panels.alert(this)
                .setTitle("清理 " + list.size() + " 个残留进程？")
                .setMessage(sb.toString())
                .setPositiveButton("清理", (d, w) -> {
                    int n = ProcCleanup.killAll(base);
                    Env.report(this, "  [清理] 用户手动清理残留容器进程 " + n + " 个\n");
                    android.widget.Toast.makeText(this,
                            "已清理 " + n + " 个进程；如需重新启动可在终端点「手动重启」",
                            android.widget.Toast.LENGTH_LONG).show();
                    DshService.requestManualRestart(this);
                    Ui.setItemDesc(workspaceRow,"共享目录路径 · " + procSummary());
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
        if (renderedLight != Ui.dshIsLight(this)) { recreate(); return; }
        HighFps.request(this,HighFps.isPowerSave(this) ? 60f : 120f);
        refreshAppearance();
        refreshGrant();
        refreshPlugins();
        refreshOverview();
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
        Panels.alert(this)
                .setTitle("手机感知")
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

    @Override public void onRequestPermissionsResult(int request,String[] permissions,int[] results) {
        super.onRequestPermissionsResult(request,permissions,results);
        refreshCamRow();
        refreshOverview();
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

    static void cycleDnsMode(Activity owner) {
        String cur = NetworkEpochMonitor.dnsMode(owner);
        String next = NetworkEpochMonitor.DNS_AUTO.equals(cur)
                ? NetworkEpochMonitor.DNS_IPV4
                : (NetworkEpochMonitor.DNS_IPV4.equals(cur)
                        ? NetworkEpochMonitor.DNS_NATIVE
                        : NetworkEpochMonitor.DNS_AUTO);
        NetworkEpochMonitor.setDnsMode(owner, next);
        android.widget.Toast.makeText(owner, "DNS 模式已切为：" + dnsModeLabel(next) + "（重启后生效）",
                android.widget.Toast.LENGTH_SHORT).show();
    }

    static void toggleNetEpoch(Activity owner) {
        boolean next = !NetworkEpochMonitor.isNetEpochEnabled(owner);
        NetworkEpochMonitor.setNetEpochEnabled(owner, next);
        android.widget.Toast.makeText(owner,
                next ? "已开启切网自动回收僵尸连接（重启后生效）" : "已关闭切网连接回收（重启后生效）",
                android.widget.Toast.LENGTH_SHORT).show();
    }
}
