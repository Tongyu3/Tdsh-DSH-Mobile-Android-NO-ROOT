package com.dshmobile.probe;

import android.app.Activity;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.widget.LinearLayout;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toast;

import java.io.File;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * 「容器运行模式与自研加载器」设置页。
 *
 * <p>集中管理三种运行模式探测、安全事务切换、自动回退、自研加载器实测校验、
 * 按需开发端状态与“每次启动询问”偏好。
 */
public class RuntimeSettingsActivity extends Activity {

    private final ExecutorService io = Executors.newSingleThreadExecutor();
    private final Handler ui = new Handler(Looper.getMainLooper());
    private LinearLayout root;
    private TextView diagOut;
    private boolean switching = false;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        Ui.applyTheme(this);
        Ui.applySystemBars(this);
        root = Ui.scaffold(this, "容器运行模式", "自研加载器 · 极速直跑 · 兼容基线", v -> finish());
        renderContent();
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (root != null) {
            renderContent();
        }
    }

    private void renderContent() {
        // Ui.scaffold() 返回 ScrollView 内部的 LinearLayout（标题栏在 ScrollView 外），直接清空重绘
        root.removeAllViews();
        File base = Env.base(this);
        RuntimeMode selected = RuntimeRegistry.selectedMode(this);
        RuntimeMode active = RuntimeRegistry.activeMode();

        // 1. 当前真实运行状态
        LinearLayout statusCard = Ui.card(this, "当前运行状态（绝不静默降级）", null);
        statusCard.addView(Ui.hint(this, "实际生效后端：" + RuntimeRegistry.activeBadge(this)));
        statusCard.addView(Ui.hint(this, "期望配置模式：" + selected.displayName + "（" + selected.id + "）"));
        if (active == RuntimeMode.NATIVE_LOADER_EXP) {
            statusCard.addView(Ui.hint(this, "自研加载器实证："
                    + (RuntimeRegistry.activePassedSelfLoader() ? "✅ 真实经由 tdsh-loader 装载" : "⚠ 未检测到加载器实证")
                    + (RuntimeRegistry.activeProofSummary().isEmpty() ? "" : " · " + RuntimeRegistry.activeProofSummary())));
        }
        statusCard.addView(Ui.hint(this, "按需 Linux 开发端：" + DevExecHostManager.statusSummary(base)));
        root.addView(statusCard);

        // 2. 启动询问偏好
        LinearLayout prefCard = Ui.card(this, "启动选择行为",
                "记住选择后启动无额外倒计时；后台/开机自启永远不弹窗。");
        Switch askSw = new Switch(this);
        askSw.setText("每次前台启动询问容器模式");
        Ui.styleSwitch(askSw);
        askSw.setChecked(RuntimeRegistry.isAskOnLaunch(this));
        askSw.setOnCheckedChangeListener((btn, isChecked) -> {
            RuntimeRegistry.setAskOnLaunch(RuntimeSettingsActivity.this, isChecked);
            Toast.makeText(RuntimeSettingsActivity.this,
                    isChecked ? "下次前台启动将弹出容器选择器" : "已改为记住当前选择并直接启动",
                    Toast.LENGTH_SHORT).show();
        });
        prefCard.addView(askSw);
        root.addView(prefCard);

        // 3. 三大模式卡片（遍历 RuntimeRegistry，零硬编码）
        for (final ContainerRuntime rt : RuntimeRegistry.all()) {
            final RuntimeMode m = rt.mode();
            final ContainerRuntime.ProbeResult pr = rt.probe(this, base);
            LinearLayout card = Ui.card(this, null, null);

            LinearLayout header = new LinearLayout(this);
            header.setGravity(Gravity.CENTER_VERTICAL);
            String modeHeading = m.displayName + " · " + m.shortBadge;
            TextView tv = new TextView(this);
            tv.setText(modeHeading);
            tv.setTextSize(15f);
            tv.setTextColor(Ui.TEXT);
            tv.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
            header.addView(tv, new LinearLayout.LayoutParams(0, -2, 1f));
            int badgeCol = (m == selected) ? Ui.ok() : (pr.ready ? Ui.ACCENT : Ui.WARN);
            header.addView(Ui.pill(this, (m == selected) ? "当前选中 · " + pr.statusLabel : pr.statusLabel, badgeCol));
            card.addView(header);

            card.addView(Ui.hint(this, m.description));
            card.addView(Ui.hint(this, "开发能力：" + m.devCapability));
            card.addView(Ui.hint(this, "磁盘与下载：" + m.diskRequirement));
            card.addView(Ui.hint(this, "隔离运行库目录：" + rt.runtimeRoot(base).getName() + "/"));
            if (pr.missingReason != null && !pr.missingReason.isEmpty()) {
                TextView why = Ui.hint(this, "状态说明：" + pr.missingReason);
                why.setTextColor(Ui.WARN);
                card.addView(why);
            }

            if (m != selected) {
                TextView btn = Ui.button(this,
                        pr.available ? ("安全切换到 " + m.displayName) : "不可用",
                        pr.available,
                        v -> confirmAndSwitch(m));
                btn.setEnabled(pr.available && !switching);
                if (!pr.available) btn.setAlpha(0.45f);
                card.addView(btn);
            }
            root.addView(card);
        }

        // 4. 自研加载器独立自检 & 释放按需开发端
        LinearLayout toolsCard = Ui.card(this, "诊断与验证",
                "独立运行 tdsh-loader --tdsh-version 与 --tdsh-inspect 验证 ELF 装载路径。");
        LinearLayout row = Ui.buttonRow(this);
        row.addView(Ui.inlineButton(this, "校验自研加载器", true, v -> runLoaderSelfCheck()));
        row.addView(Ui.inlineButton(this, "释放开发端进程", false, v -> {
            int n = DevExecHostManager.stopAllDevDaemons(base);
            Toast.makeText(this, "已释放按需开发端进程 " + n + " 个", Toast.LENGTH_SHORT).show();
            renderContent();
        }));
        toolsCard.addView(row);
        diagOut = Ui.hint(this, "点击「校验自研加载器」运行离线 ELF64 校验。");
        diagOut.setTypeface(android.graphics.Typeface.MONOSPACE);
        toolsCard.addView(diagOut);
        root.addView(toolsCard);
    }

    private void confirmAndSwitch(final RuntimeMode target) {
        if (switching) return;
        Panels.alert(this)
                .setTitle("切换至 " + target.displayName + "？")
                .setMessage("切换流程：\n"
                        + "1. 检查未完成任务并安全停止当前 DSH（防止双写会话）；\n"
                        + "2. 在隔离目录校验目标运行库（绝不改写旧 Ubuntu 根目录）；\n"
                        + "3. 校验通过后提交选择并重启；若失败将自动回退原模式。")
                .setPositiveButton("确认切换", (d, w) -> doSwitch(target, false))
                .setNegativeButton("取消", null)
                .show();
    }

    private void doSwitch(final RuntimeMode target, final boolean forceTasks) {
        switching = true;
        Toast.makeText(this, "正在校验并切换至 " + target.displayName + "…", Toast.LENGTH_SHORT).show();
        io.execute(() -> {
            RuntimeSwitchManager.SwitchResult res =
                    RuntimeSwitchManager.switchTo(RuntimeSettingsActivity.this, target, forceTasks);
            ui.post(() -> {
                switching = false;
                if (!res.success && res.message != null && res.message.contains("检测到未完成任务") && !forceTasks) {
                    Panels.alert(RuntimeSettingsActivity.this)
                            .setTitle("存在未完成任务")
                            .setMessage(res.message + "\n\n是否强制中止这些任务并继续切换？")
                            .setPositiveButton("中止任务并切换", (d, w) -> doSwitch(target, true))
                            .setNegativeButton("取消", null)
                            .show();
                    return;
                }
                Toast.makeText(RuntimeSettingsActivity.this, res.message, Toast.LENGTH_LONG).show();
                renderContent();
                // DSH 重启完成约 1.5~4s 后再次刷新，及时展示自研加载器 handoff 实证与实际生效后端
                if (res.success) {
                    ui.postDelayed(() -> {
                        if (!isFinishing() && !isDestroyed()) renderContent();
                    }, 2200L);
                    ui.postDelayed(() -> {
                        if (!isFinishing() && !isDestroyed()) renderContent();
                    }, 5000L);
                }
            });
        });
    }

    private void runLoaderSelfCheck() {
        String pendingText = "正在校验 tdsh-loader…";
        if (diagOut != null) diagOut.setText(pendingText);
        io.execute(() -> {
            ContainerRuntime rt = RuntimeRegistry.get(RuntimeMode.NATIVE_LOADER_EXP);
            ContainerRuntime.HealthResult hr = rt.checkHealth(RuntimeSettingsActivity.this, Env.base(RuntimeSettingsActivity.this));
            final String resultText = (hr.healthy ? "✅ PASS: " : "❌ FAIL: ") + hr.summary;
            ui.post(() -> {
                if (diagOut != null) {
                    diagOut.setText(resultText);
                }
            });
        });
    }

    @Override
    protected void onDestroy() {
        io.shutdownNow();
        super.onDestroy();
    }
}
