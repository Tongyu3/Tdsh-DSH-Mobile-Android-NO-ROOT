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
    private int skinRevision;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        Ui.applyTheme(this);
        Ui.applySystemBars(this);
        hadDrawPerm = BallWindow.canDraw(this);
        skinRevision = PetSkin.revision();

        boolean modern = InnerSettings.modern(this);
        LinearLayout root = modern ? InnerSettings.page(this,"悬浮球与原子岛") : Ui.scaffold(this, "悬浮球与原子岛",
                "两种后台浮窗模式互斥，开启一个会自动关闭另一个", v -> finish());

        final boolean canDraw = hadDrawPerm;
        final boolean ballOn = BallWindow.enabled(this);
        final boolean hudOn = !ballOn && HudOverlayService.isEnabled(this);

        // 若缺少悬浮窗权限，先在最上方给清晰入口
        if (!canDraw && modern) {
            InnerSettings.row(InnerSettings.group(root,null),"🛡",Ui.WARN,"允许显示浮窗",
                    "前往系统设置授权",v -> BallWindow.requestPermission(this));
            root.addView(Ui.gap(this,12));
        } else if (!canDraw) {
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
        LinearLayout cMode = modern ? InnerSettings.column(this) : Ui.card(this, "浮窗模式", null);
        LinearLayout modeBar = new LinearLayout(this);
        modeBar.setOrientation(LinearLayout.HORIZONTAL);
        if (!modern) Ui.badge(cMode,hudOn ? "原子岛" : ballOn ? "悬浮球" : "已关闭");
        modeBar.setBackground(Ui.round(modern ? (Ui.isLight()?0xffe8edf5:0xff1a2436) : Ui.FIELD,0,modern?16:24,this));
        int inset = Ui.dp(this,4);
        modeBar.setPadding(inset,inset,inset,inset);
        if (!modern) cMode.addView(Ui.gap(this,10));

        addModeChip(modeBar, "关闭", !ballOn && !hudOn, false, v -> {
            BallWindow.hide(this);
            HudOverlayService.stop(this);
            Toast.makeText(this, "已关闭悬浮球与原子岛", Toast.LENGTH_SHORT).show();
            recreate();
        });
        addModeChip(modeBar, PetSkin.pet(this) ? "桌宠" : "悬浮球", ballOn, false, v -> {
            if (!BallWindow.canDraw(this)) {
                BallWindow.requestPermission(this);
                Toast.makeText(this, "请先授予「显示在其他应用上层」权限", Toast.LENGTH_LONG).show();
                return;
            }
            HudOverlayService.stop(this);
            BallWindow.prepareFirstPet(this);
            BallWindow.show(this);
            BallWindow.reconcile(this, !Foreground.ours());
            Toast.makeText(this, PetSkin.pet(this) ? (BallWindow.autoMode(this)?"桌宠仅在后台有任务时显示":"桌宠已开启，返回桌面即可查看") : "已切换为悬浮球（原子岛已关闭）", Toast.LENGTH_SHORT).show();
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
        addPreview(root,hudOn);

        if (modern) {
            if (hudOn) {
                hudRows(root,true);
                ballRows(root,false);
            } else {
                ballRows(root,ballOn);
                hudRows(root,false);
            }
            LinearLayout voice=InnerSettings.group(root,"快捷操作");
            InnerSettings.row(voice,"🎙",InnerSettings.mint(),"长按语音指令","使用说明与试音",v ->
                Panels.alert(this).setTitle("长按语音指令")
                        .setMessage(Env.IS_SU
                            ? "长按浮窗即可用语音或文字向 DSH 发送指令。试音会打开输入气泡。"
                            : "长按浮窗即可收音并识别指令。试音时，倒计时结束或手动确认后会向 DSH 发送指令。")
                        .setNegativeButton("取消",null)
                        .setPositiveButton("立即试音",(d,w) -> VoiceCommandOverlay.startFromTrigger(this,"设置测试")).show());
            return;
        }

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
        if (now != hadDrawPerm || skinRevision != PetSkin.revision()) {
            hadDrawPerm = now;
            recreate();
        }
    }

    private void addPreview(LinearLayout root,boolean island) {
        LinearLayout card=new LinearLayout(this);
        card.setGravity(Gravity.CENTER_VERTICAL);
        card.setBackground(Ui.round(InnerSettings.card(),InnerSettings.edge(),18,this));
        int pad=Ui.dp(this,12);
        card.setPadding(pad,pad,pad,pad);
        android.widget.ImageView icon=new android.widget.ImageView(this);
        icon.setScaleType(android.widget.ImageView.ScaleType.FIT_CENTER);
        if(PetSkin.pet(this)) {
            PetSkin.load(this,PetSkin.style(this),0,image->{
                if(!isDestroyed()&&!isFinishing())icon.setImageBitmap(image);
            });
        } else icon.setImageBitmap(BallView.loadIcon(this,BallIcon.current(this)));
        card.addView(icon,Ui.dp(this,76),Ui.dp(this,84));
        LinearLayout copy=InnerSettings.column(this);
        copy.setPadding(pad,0,0,0);
        TextView title=InnerSettings.label(this,PetSkin.name(this),17,Ui.TEXT);
        title.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        copy.addView(title);
        copy.addView(Ui.gap(this,4));
        copy.addView(InnerSettings.label(this,island?"原子岛与桌宠可共用形象":"拖动定位，轻点切换气泡",12,Ui.SUB));
        copy.addView(Ui.gap(this,6));
        copy.addView(InnerSettings.label(this,"更换形象与自定义  ›",13,InnerSettings.blue()));
        card.addView(copy,new LinearLayout.LayoutParams(0,-2,1));
        card.setOnClickListener(v->startActivity(new Intent(this,BallIconActivity.class)));
        Ui.press(card,18);
        root.addView(Ui.gap(this,12));
        root.addView(card);
    }

    private void addModeChip(LinearLayout parent, String label, boolean active,
                             boolean last, View.OnClickListener click) {
        if (InnerSettings.modern(this)) {
            TextView chip=InnerSettings.label(this,label,14,active?InnerSettings.blue():Ui.SUB);
            chip.setGravity(Gravity.CENTER);
            chip.setMinHeight(Ui.dp(this,48));
            chip.setSelected(active);
            if (active) {
                chip.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
                chip.setBackground(Ui.round(InnerSettings.card(),InnerSettings.edge(),13,this));
            }
            chip.setOnClickListener(click);
            Ui.press(chip,13);
            parent.addView(chip,new LinearLayout.LayoutParams(0,ViewGroup.LayoutParams.WRAP_CONTENT,1f));
            return;
        }
        TextView t = Ui.chip(this, label, active, click);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        lp.rightMargin = last ? 0 : Ui.dp(this, 8);
        t.setLayoutParams(lp);
        t.setGravity(Gravity.CENTER);
        parent.addView(t);
    }

    private void picker(LinearLayout group,String icon,String title,String note,int[] values,
                        int current,String[] labels,OnPick pick) {
        int best=0;
        for(int i=1;i<values.length;i++)
            if(Math.abs(values[i]-current)<Math.abs(values[best]-current)) best=i;
        final int checked=best;
        InnerSettings.row(group,icon,InnerSettings.blue(),title,labels[checked],v -> {
            LinearLayout header=InnerSettings.column(this);
            int p=Ui.dp(this,20);
            header.setPadding(p,p,p,Ui.dp(this,8));
            header.addView(InnerSettings.label(this,title,18,Ui.TEXT));
            header.addView(Ui.hint(this,note));
            Panels.alert(this).setCustomTitle(header)
                    .setSingleChoiceItems(labels,checked,(d,which)->{
                        d.dismiss();
                        if(which!=checked) { pick.pick(which); recreate(); }
                    }).setNegativeButton("取消",null).show();
        });
    }

    private void hudRows(LinearLayout root,boolean active) {
        LinearLayout box=InnerSettings.group(root,active?"原子岛 · 使用中":"原子岛");
        boolean classic=PetSkin.classicIsland(this);
        InnerSettings.toggle(box,"◐","极简外观",classic?"经典胶囊":"桌宠头像与任务计时",
                "收起时显示头像和简短状态，任务结束后用小勾替代计时。点击胶囊查看详情。关闭可恢复经典原子岛。",!classic)
                .setOnCheckedChangeListener((v,on)->{
                    PetSkin.setClassicIsland(this,!on); recreate();
                });
        boolean always=HudOverlayService.alwaysShow(this);
        InnerSettings.toggle(box,"eye","常驻显示",always?"空闲时保留胶囊":"仅后台有任务时显示",
                "关闭后，回到应用或任务结束时自动收起。开启后，空闲时也能看到顶部胶囊。",always)
                .setOnCheckedChangeListener((v,on)->{
                    HudOverlayService.setAlwaysShow(this,on); recreate();
                });
        picker(box,"⬆","顶部位置","根据前置摄像头和状态栏位置调整高度。",
                HudOverlayService.Y_OFFSETS,HudOverlayService.yOffsetDp(this),
                new String[]{"偏高","贴顶","标准","偏低","更低"},
                i->HudOverlayService.setYOffsetDp(this,HudOverlayService.Y_OFFSETS[i]));
        picker(box,"◐","不透明度","数值越低，越容易看见胶囊下方的背景。",
                HudOverlayService.ALPHA_PCTS,HudOverlayService.alphaPct(this),
                new String[]{"65%","80%","90%","100%"},
                i->HudOverlayService.setAlphaPct(this,HudOverlayService.ALPHA_PCTS[i]));
        boolean tap=HudOverlayService.tapToOpen(this);
        InnerSettings.toggle(box,"📱","触摸交互",tap?"单击展开，双击返回":"触摸穿透",
                "开启后，单击展开进度，拖动边缘调整大小，双击回到 Tdsh。关闭后，所有触摸交给下层应用。",tap)
                .setOnCheckedChangeListener((v,on)->{
                    HudOverlayService.setTapToOpen(this,on); recreate();
                });
        InnerSettings.row(box,"📈",InnerSettings.mint(),"状态与手势",null,v ->
            InnerSettings.explain(this,"原子岛",HudOverlayService.statusText(this)
                    + "\n\n开启触摸交互后，轻点查看进度，拖动底边或侧边调整大小，上拉收起，双击返回 Tdsh。"));
    }

    private void ballRows(LinearLayout root,boolean active) {
        String label=PetSkin.pet(this)?"桌宠":"悬浮球";
        LinearLayout box=InnerSettings.group(root,label+(active?" · 使用中":""));
        boolean face=BallWindow.autoFace(this);
        InnerSettings.toggle(box,"restart","自动换表情",null,
                "随任务阶段切换表情。桌宠会轻轻浮动，内置大肥鱼还能眨眼、摆尾。",face)
                .setOnCheckedChangeListener((v,on)->{
                    BallWindow.setAutoFace(this,on); recreate();
                });
        String[] sizes={"最小","小","标准","大","最大"};
        picker(box,"settings",PetSkin.pet(this)?"桌宠大小":"图标大小","调整形象的显示和触摸范围。",
                PetSkin.pet(this)?PetSkin.SIZES:BallWindow.BALL_SIZES,BallWindow.ballSizeDp(this),sizes,
                i->BallWindow.setBallSizeDp(this,BallWindow.BALL_SIZES[i]));
        picker(box,"📋","气泡大小","同步调整字号、圆角、间距和最大宽度。",
                BallWindow.BUBBLE_SCALES,BallWindow.bubbleScalePct(this),sizes,
                i->BallWindow.setBubbleScalePct(this,BallWindow.BUBBLE_SCALES[i]));
        boolean auto=BallWindow.autoMode(this);
        InnerSettings.toggle(box,"eye","仅任务时显示",auto?"任务结束后收起":"后台常驻",
                "开启后，只有离开 Tdsh 且有任务时才会出现。关闭后，离开 Tdsh 就会显示悬浮球。",auto)
                .setOnCheckedChangeListener((v,on)->{
                    BallWindow.setAutoMode(this,on); recreate();
                });
        InnerSettings.row(box,"📈",InnerSettings.mint(),"状态与手势",null,v ->
            InnerSettings.explain(this,label,BallWindow.statusText(this)+"\n\n"+TUTORIAL));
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
                "当前：" + PetSkin.name(this),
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
        cSize.addView(chips(PetSkin.pet(this)?PetSkin.SIZES:BallWindow.BALL_SIZES, BallWindow.ballSizeDp(this),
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
          + "· 桌宠默认显示气泡，单击桌宠可隐藏，再点一次恢复；\n"
          + "· 点气泡也能隐藏。桌宠会记住选择，切换任务不会自动弹出；\n"
          + "· 连点两次：回到 Tdsh 主界面；\n"
          + "· 按住球拖动可以换位置（会自动避开屏幕顶部的系统手势区）；\n"
          + "· 经典悬浮球仍会在任务阶段变化时短暂显示气泡。\n\n"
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
