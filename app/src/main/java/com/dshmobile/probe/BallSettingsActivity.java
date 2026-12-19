package com.dshmobile.probe;

import android.app.Activity;
import android.content.Intent;
import android.os.Bundle;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

/**
 * 悬浮球与原子岛统一设置页。
 *
 * <p>两者严格互斥（打开其中一个会自动关闭另一个），因此合并在同一个类里集中管理：
 * 顶部三选一模式切换（关闭 / 悬浮球 / 原子岛），下方按当前模式展示对应设置。
 */
public class BallSettingsActivity extends Activity {

    private boolean hadDrawPerm;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        Ui.applyTheme(this);
        Ui.applySystemBars(this);
        hadDrawPerm = BallWindow.canDraw(this);

        LinearLayout root = Ui.scaffold(this, "悬浮球与原子岛",
                "两种后台浮窗模式互斥，开启一个会自动关闭另一个", v -> finish());

        final boolean canDraw = hadDrawPerm;
        final boolean ballOn = BallWindow.enabled(this);
        final boolean hudOn = !ballOn && HudOverlayService.isEnabled(this);

        // 若缺少悬浮窗权限，先在最上方给清晰入口
        if (!canDraw) {
            LinearLayout cPerm = Ui.card(this, "需要悬浮窗权限",
                    "悬浮球与原子岛都需要「显示在其他应用上层」权限才能在后台显示。");
            cPerm.addView(Ui.row(this, "前往系统设置授权",
                    "打开开关后返回本页即可直接启用",
                    v -> {
                        BallWindow.requestPermission(this);
                        Toast.makeText(this, "请打开「显示在其他应用上层」开关后返回",
                                Toast.LENGTH_LONG).show();
                    }));
            root.addView(cPerm);
        }

        // ── 顶部：三选一互斥模式切换 ──
        LinearLayout cMode = Ui.card(this, "浮窗模式", null);
        LinearLayout modeBar = new LinearLayout(this);
        modeBar.setOrientation(LinearLayout.HORIZONTAL);
        Ui.badge(cMode,hudOn ? "原子岛" : ballOn ? "悬浮球" : "已关闭");
        modeBar.setBackground(Ui.round(Ui.FIELD,0,24,this));
        int inset = Ui.dp(this,4);
        modeBar.setPadding(inset,inset,inset,inset);
        cMode.addView(Ui.gap(this,10));

        addModeChip(modeBar, "关闭", !ballOn && !hudOn, false, v -> {
            BallWindow.hide(this);
            HudOverlayService.stop(this);
            Toast.makeText(this, "已关闭悬浮球与原子岛", Toast.LENGTH_SHORT).show();
            recreate();
        });
        addModeChip(modeBar, "悬浮球", ballOn, false, v -> {
            if (!BallWindow.canDraw(this)) {
                BallWindow.requestPermission(this);
                Toast.makeText(this, "请先授予「显示在其他应用上层」权限", Toast.LENGTH_LONG).show();
                return;
            }
            HudOverlayService.stop(this);
            BallWindow.show(this);
            BallWindow.reconcile(this, !BallWindow.autoMode(this) || !Foreground.ours());
            Toast.makeText(this, "已切换为悬浮球（原子岛已关闭）", Toast.LENGTH_SHORT).show();
            recreate();
        });
        addModeChip(modeBar, "原子岛", hudOn, true, v -> {
            if (!BallWindow.canDraw(this)) {
                BallWindow.requestPermission(this);
                Toast.makeText(this, "请先授予「显示在其他应用上层」权限", Toast.LENGTH_LONG).show();
                return;
            }
            BallWindow.hide(this);
            String err = HudOverlayService.start(this);
            if (err != null) {
                Toast.makeText(this, err, Toast.LENGTH_LONG).show();
            } else {
                Toast.makeText(this, HudOverlayService.alwaysShow(this)
                        ? "原子岛已开启，当前为常驻显示"
                        : "原子岛仅在后台有任务时显示。想一直看见，请开启「常驻显示」。",
                        Toast.LENGTH_LONG).show();
            }
            recreate();
        });
        cMode.addView(modeBar);
        root.addView(cMode);

        // ── 长按语音指令卡片（悬浮球 & 原子岛通用）──
        LinearLayout cVoice = Ui.card(this, "长按语音指令",
                Env.IS_SU
                        ? "任意界面长按悬浮球或原子岛，在屏幕下方浮出极简语音/文字气泡：支持硬件真麦收音、离线转写或直接打字，后台静默发给 DSH 不跳回主界面。"
                        : "任意界面长按悬浮球或原子岛即可进入收音，实时显示识别文本与意图分析，倒计时自动或一键命令 DSH 执行。");
        cVoice.addView(Ui.row(this, "立即试音",
                Env.IS_SU ? "在底部呼出极简语音/文字气泡并向 DSH 发送指令"
                          : "测试悬浮收音浮窗并向 DSH 发送一条语音指令",
                v -> VoiceCommandOverlay.startFromTrigger(this, "设置测试")));
        root.addView(cVoice);

        // 当前激活的模式排在前面，视觉更聚焦
        if (hudOn) {
            addHudSection(root, true);
            addBallSection(root, false);
        } else {
            addBallSection(root, ballOn);
            addHudSection(root, false);
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        boolean now = BallWindow.canDraw(this);
        if (now != hadDrawPerm) {
            hadDrawPerm = now;
            recreate();
        }
    }

    private void addModeChip(LinearLayout parent, String label, boolean active,
                             boolean last, View.OnClickListener click) {
        TextView t = Ui.chip(this, label, active, click);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        lp.rightMargin = last ? 0 : Ui.dp(this, 8);
        t.setLayoutParams(lp);
        t.setGravity(Gravity.CENTER);
        parent.addView(t);
    }

    /* ═══════════ 原子岛设置区块 ═══════════ */

    private void addHudSection(LinearLayout root, boolean active) {
        root.addView(Ui.section(this,
                active ? "原子岛设置（使用中）" : "原子岛设置",
                "屏幕顶部紧凑胶囊，实时显示当前任务进度，不挡手势与正文"));

        // 显示时机
        final boolean always = HudOverlayService.alwaysShow(this);
        LinearLayout cShow = Ui.card(this, "显示时机", null);
        cShow.addView(Ui.toggle(this,always,
                "常驻显示",
                always ? "空闲时也在顶部显示待命胶囊，方便微调位置"
                       : "已关闭。仅在后台有任务或进度时显示，回到应用或空闲时自动收起",
                v -> {
                    HudOverlayService.setAlwaysShow(this, !always);
                    recreate();
                }));
        root.addView(cShow);

        // 顶部位置微调
        LinearLayout cPos = Ui.card(this, "顶部位置微调",
                "可按机型挖孔 / 状态栏高度上下微调胶囊落点（单位 dp）");
        cPos.addView(chips(HudOverlayService.Y_OFFSETS, HudOverlayService.yOffsetDp(this),
                new String[]{"偏高", "贴顶", "标准", "偏低", "更低"},
                idx -> {
                    HudOverlayService.setYOffsetDp(this, HudOverlayService.Y_OFFSETS[idx]);
                    recreate();
                }));
        root.addView(cPos);

        // 透明度
        LinearLayout cAlpha = Ui.card(this, "胶囊不透明度",
                "调低更通透，调高在浅色背景上更醒目");
        cAlpha.addView(chips(HudOverlayService.ALPHA_PCTS, HudOverlayService.alphaPct(this),
                new String[]{"65%", "80%", "90%", "100%"},
                idx -> {
                    HudOverlayService.setAlphaPct(this, HudOverlayService.ALPHA_PCTS[idx]);
                    recreate();
                }));
        root.addView(cAlpha);

        // 触摸交互
        final boolean tap = HudOverlayService.tapToOpen(this);
        LinearLayout cTap = Ui.card(this, "手势与触摸交互", null);
        cTap.addView(Ui.toggle(this,tap,
                tap ? "交互模式（默认开启）" : "只读穿透模式",
                tap ? "点一下展开思考过程 · 拖拉边缘缩小收起 · 连点两下返回 Tdsh"
                    : "完全不拦截触摸与下拉手势（无法点击展开）",
                v -> {
                    HudOverlayService.setTapToOpen(this, !tap);
                    recreate();
                }));
        root.addView(cTap);

        // 状态与说明
        LinearLayout cSt = Ui.card(this, "原子岛状态与手势",
                "· 点一下胶囊：展开大卡片，实时查看 AI 思考过程与执行动态\n"
                        + "· 拖拉底部横条 / 左右侧边：自由缩放或上拉缩小收起\n"
                        + "· 连点两下：随时直接返回 Tdsh 主界面");
        cSt.addView(Ui.status(this, HudOverlayService.statusText(this), Ui.TEXT));
        root.addView(cSt);
    }

    /* ═══════════ 悬浮球设置区块 ═══════════ */

    private void addBallSection(LinearLayout root, boolean active) {
        root.addView(Ui.section(this,
                active ? "悬浮球设置（使用中）" : "悬浮球设置",
                "可拖动贴边图标，单击展开气泡、双击回到 Tdsh"));

        // 图标
        LinearLayout cIcon = Ui.card(this, "图标", null);
        cIcon.addView(Ui.row(this, "换个图标",
                "当前：" + BallIcon.current(this).label
                        + "（" + BallIcon.current(this).group + "）",
                v -> startActivity(new Intent(this, BallIconActivity.class))));
        root.addView(cIcon);

        // 自动换表情
        final boolean face = BallWindow.autoFace(this);
        LinearLayout cFace = Ui.card(this, "随任务阶段换表情",
                "开着时，球会跟着 DSH 的真实任务阶段自动换表情；关掉就固定用上面手选的那张。");
        cFace.addView(Ui.toggle(this,face, face ? "已开启（默认）" : "已关闭",
                face ? "球会随阶段自动变脸" : "只用你手动选的那张",
                v -> {
                    BallWindow.setAutoFace(this, !face);
                    recreate();
                }));
        root.addView(cFace);

        // 图标大小
        LinearLayout cSize = Ui.card(this, "图标大小",
                "球本身多大。太大挡视线，太小不好点。");
        cSize.addView(chips(BallWindow.BALL_SIZES, BallWindow.ballSizeDp(this),
                new String[]{"最小", "小", "标准", "大", "最大"},
                idx -> {
                    BallWindow.setBallSizeDp(this, BallWindow.BALL_SIZES[idx]);
                    recreate();
                }));
        root.addView(cSize);

        // 气泡大小
        LinearLayout cBub = Ui.card(this, "气泡大小",
                "点球冒出来的那一条。字号、圆角、内边距、最大宽度一起跟着变。");
        cBub.addView(chips(BallWindow.BUBBLE_SCALES, BallWindow.bubbleScalePct(this),
                new String[]{"最小", "小", "标准", "大", "最大"},
                idx -> {
                    BallWindow.setBubbleScalePct(this, BallWindow.BUBBLE_SCALES[idx]);
                    recreate();
                }));
        root.addView(cBub);

        // 什么时候出现
        final boolean auto = BallWindow.autoMode(this);
        LinearLayout cAuto = Ui.card(this, "什么时候出现", null);
        cAuto.addView(Ui.toggle(this,auto, auto ? "自动（默认）" : "常驻",
                auto ? "退到后台、容器正在干活时才出现；回到 Tdsh 或任务结束就消失"
                     : "离开 Tdsh 后球会一直在屏幕上",
                v -> {
                    BallWindow.setAutoMode(this, !auto);
                    recreate();
                }));
        root.addView(cAuto);

        // 当前状态
        LinearLayout cSt = Ui.card(this, "悬浮球状态", null);
        cSt.addView(Ui.status(this, BallWindow.statusText(this), Ui.TEXT));
        root.addView(cSt);

        // 操作教程
        LinearLayout cHow = Ui.card(this, "悬浮球怎么用", TUTORIAL);
        root.addView(cHow);
    }

    private static final String TUTORIAL =
            "平时是一个小球（可以换成表情包或投稿图）浮在其他应用之上，不挡视线。\n\n"
          + "· 点一次球：在侧边平滑冒出气泡，告诉你现在进行到哪一步；\n"
          + "· 再点一次，或点气泡本身：气泡收起，球稳在原位不跳动；\n"
          + "· 连点两次：回到 Tdsh 主界面；\n"
          + "· 按住球拖动可以换位置（会自动避开屏幕顶部的系统手势区）；\n"
          + "· 任务阶段变化时气泡会自动弹出来几秒 —— 不用特意去点。\n\n"
          + "关闭浮窗不会关掉 DSH，容器继续在后台跑。";

    private interface OnPick { void pick(int index); }

    private LinearLayout chips(int[] values, int current, String[] labels, OnPick onPick) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setPadding(0, Ui.dp(this, 10), 0, 0);

        int best = 0;
        for (int i = 1; i < values.length; i++) {
            if (Math.abs(values[i] - current) < Math.abs(values[best] - current)) best = i;
        }

        for (int i = 0; i < values.length; i++) {
            final int idx = i;
            boolean on = i == best;
            TextView t = Ui.chip(this, labels[i], on, v -> onPick.pick(idx));
            LinearLayout.LayoutParams lp = (LinearLayout.LayoutParams) t.getLayoutParams();
            lp.rightMargin = i == values.length - 1 ? 0 : Ui.dp(this, 6);
            t.setLayoutParams(lp);
            row.addView(t);
        }
        return row;
    }
}
