package com.dshmobile.probe;

import android.app.Activity;
import android.app.Dialog;
import android.view.Gravity;
import android.widget.LinearLayout;
import android.widget.Switch;
import android.widget.TextView;

import java.io.File;

/**
 * 首次进入实验功能或开启“每次启动询问”时的容器模式选择弹窗。
 *
 * <p>展示全部已注册后端的实时可用状态、开发能力、磁盘/下载需求和不可用原因；
 * 记住选择后下次启动零倒计时直接进入；后台自启绝不弹窗。
 */
public final class ContainerSelectorDialog {

    public interface OnSelected {
        void onModeChosen(RuntimeMode mode, boolean askEveryTime);
    }

    private ContainerSelectorDialog() { }

    public static Dialog show(final Activity act, final OnSelected cb) {
        Ui.applyTheme(act);
        final File base = Env.base(act);
        final RuntimeMode current = RuntimeRegistry.selectedMode(act);

        LinearLayout content = new LinearLayout(act);
        content.setOrientation(LinearLayout.VERTICAL);

        content.addView(Ui.hint(act,
                "选择本次启动的运行容器。各模式运行库隔离存放，老用户数据与历史对话保持不变。"));

        final RuntimeMode[] chosen = new RuntimeMode[]{current};
        final Dialog[] dlgHolder = new Dialog[1];

        final Switch askSwitch = new Switch(act);
        askSwitch.setText("每次启动询问（关闭则记住选择，秒进无倒计时）");
        Ui.styleSwitch(askSwitch);
        askSwitch.setChecked(RuntimeRegistry.isAskOnLaunch(act));

        for (final ContainerRuntime rt : RuntimeRegistry.all()) {
            final RuntimeMode m = rt.mode();
            final ContainerRuntime.ProbeResult pr = rt.probe(act, base);

            LinearLayout card = Ui.card(act, null, null);
            LinearLayout top = new LinearLayout(act);
            top.setGravity(Gravity.CENTER_VERTICAL);
            String modeHeading = m.displayName + "  ·  " + m.shortBadge;
            TextView title = new TextView(act);
            title.setText(modeHeading);
            title.setTextSize(15f);
            title.setTextColor(Ui.TEXT);
            title.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
            top.addView(title, new LinearLayout.LayoutParams(0, -2, 1f));
            int pillColor = pr.ready ? Ui.ok() : (pr.available ? Ui.ACCENT : Ui.WARN);
            top.addView(Ui.pill(act, pr.statusLabel, pillColor));
            card.addView(top);

            card.addView(Ui.hint(act, m.description));
            card.addView(Ui.hint(act, "开发能力：" + m.devCapability));
            card.addView(Ui.hint(act, "空间与下载：" + m.diskRequirement));
            if (pr.missingReason != null && !pr.missingReason.isEmpty()) {
                TextView reason = Ui.hint(act, "原因：" + pr.missingReason);
                reason.setTextColor(Ui.WARN);
                card.addView(reason);
            }

            boolean isSelected = (m == current);
            TextView pickBtn = Ui.button(act,
                    pr.available ? (isSelected ? "使用此模式（当前默认）" : "选择并启动 " + m.displayName)
                            : "当前不可用",
                    isSelected && pr.available,
                    v -> {
                        if (!pr.available) return;
                        chosen[0] = m;
                        boolean ask = askSwitch.isChecked();
                        RuntimeRegistry.setAskOnLaunch(act, ask);
                        RuntimeRegistry.commitSelectedMode(act, m);
                        if (dlgHolder[0] != null) {
                            try { dlgHolder[0].dismiss(); } catch (Throwable ignore) { }
                        }
                        if (cb != null) cb.onModeChosen(m, ask);
                    });
            pickBtn.setEnabled(pr.available);
            if (!pr.available) pickBtn.setAlpha(0.45f);
            card.addView(pickBtn);
            content.addView(card);
        }

        LinearLayout optCard = Ui.card(act, "启动行为", null);
        optCard.addView(askSwitch);
        content.addView(optCard);

        android.widget.ScrollView sc = new android.widget.ScrollView(act);
        sc.addView(content);
        int pad = Ui.dp(act, 14);
        content.setPadding(pad, pad, pad, pad);

        final boolean[] delivered = new boolean[]{false};
        android.app.AlertDialog dlg = Panels.alert(act)
                .setTitle("选择 Tdsh 容器运行模式")
                .setView(sc)
                .setNegativeButton("暂用当前默认", (d, w) -> {
                    if (!delivered[0]) {
                        delivered[0] = true;
                        if (cb != null) cb.onModeChosen(chosen[0], askSwitch.isChecked());
                    }
                })
                .create();
        dlg.setOnCancelListener(d -> {
            if (!delivered[0]) {
                delivered[0] = true;
                if (cb != null) cb.onModeChosen(chosen[0], askSwitch.isChecked());
            }
        });
        dlgHolder[0] = dlg;
        dlg.show();
        return dlg;
    }
}
