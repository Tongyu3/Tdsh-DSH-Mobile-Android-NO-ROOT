package com.dshmobile.probe;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Color;
import android.graphics.PixelFormat;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.IBinder;
import android.os.PowerManager;
import android.provider.Settings;
import android.text.TextUtils;
import android.util.Log;
import android.view.GestureDetector;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import org.json.JSONObject;

import java.io.File;
import java.io.FileInputStream;

/**
 * DSH 原子岛（交互式顶部实时进度与思考过程胶囊）。
 *
 * <p>核心能力：
 * <ul>
 *   <li>与悬浮球（{@link BallWindow}）严格互斥：开启原子岛自动关闭悬浮球；</li>
 *   <li>紧凑胶囊态：状态点 + 阶段图标 + 实时状态与摘要 + 运行计时 + 展开箭头；</li>
 *   <li>单击展开：平滑扩展为大卡片，实时滚动显示 AI 思考过程 / 工具动态 / 容器日志；</li>
 *   <li>拖拉边缘缩放：上拉底部边缘条或向内拖拉侧边即可缩小并收起，下拉可拉高阅读区；</li>
 *   <li>连点两下：无论紧凑态还是展开态，双击直接切回 Tdsh 主界面。</li>
 * </ul>
 */
public class HudOverlayService extends Service {

    private static final String TAG = "DSH_HUD";
    private static final String PREFS = "dsh_hud";
    private static final String CH_ID = "dsh_hud";
    private static final int NOTIF_ID = 0x4855;   // "HU"
    private static final String HUD_FILE = Env.SHARED_DIR + "/hud.json";

    private static final String KEY_ENABLED = "enabled";
    private static final String KEY_ALWAYS_SHOW = "always_show";
    private static final String KEY_Y_OFFSET_DP = "y_offset_dp";
    private static final String KEY_ALPHA_PCT = "alpha_pct";
    /** true = 交互模式（默认开：单击展开/拖边缩小/双击回 Tdsh）；false = 只读穿透。 */
    private static final String KEY_INTERACTIVE = "interactive_v2";

    public static final int[] Y_OFFSETS = {-6, 0, 6, 16, 28};
    public static final int[] ALPHA_PCTS = {65, 80, 90, 100};

    private static volatile boolean sRunning = false;
    private static volatile HudOverlayService sInstance = null;

    private WindowManager wm;
    private WindowManager.LayoutParams pillLp;
    private LinearLayout islandRoot;

    // 紧凑态控件
    private LinearLayout compactRow;
    private View compactDot;
    private TextView compactIcon;
    private TextView compactText;
    private TextView compactTimer;
    private TextView compactChevron;

    // 展开态控件（思考过程大卡片）
    private LinearLayout expandedBox;
    private View expDot;
    private TextView expIcon;
    private TextView expTitle;
    private TextView expTimer;
    private TextView expSourceTag;
    private ScrollView thinkScroll;
    private TextView thinkText;
    private View dragHandleWrap;

    private boolean expanded = false;
    private int thinkHeightPx = 0;
    private String lastThinkingRendered = "";

    private HandlerThread thread;
    private Handler handler;

    public static boolean isRunning() { return sRunning; }

    /** 默认关闭，避免与悬浮球冲突。 */
    public static boolean isEnabled(Context c) {
        try {
            return c.getSharedPreferences(PREFS, MODE_PRIVATE).getBoolean(KEY_ENABLED, false);
        } catch (Throwable t) {
            return false;
        }
    }

    public static boolean alwaysShow(Context c) {
        try {
            return c.getSharedPreferences(PREFS, MODE_PRIVATE).getBoolean(KEY_ALWAYS_SHOW, false);
        } catch (Throwable t) {
            return false;
        }
    }

    public static void setAlwaysShow(Context c, boolean v) {
        c.getSharedPreferences(PREFS, MODE_PRIVATE).edit().putBoolean(KEY_ALWAYS_SHOW, v).apply();
        refresh(c);
    }

    public static int yOffsetDp(Context c) {
        try {
            return c.getSharedPreferences(PREFS, MODE_PRIVATE).getInt(KEY_Y_OFFSET_DP, 6);
        } catch (Throwable t) {
            return 6;
        }
    }

    public static void setYOffsetDp(Context c, int dpVal) {
        c.getSharedPreferences(PREFS, MODE_PRIVATE).edit().putInt(KEY_Y_OFFSET_DP, dpVal).apply();
        refresh(c);
    }

    public static int alphaPct(Context c) {
        try {
            return c.getSharedPreferences(PREFS, MODE_PRIVATE).getInt(KEY_ALPHA_PCT, 92);
        } catch (Throwable t) {
            return 92;
        }
    }

    public static void setAlphaPct(Context c, int pct) {
        c.getSharedPreferences(PREFS, MODE_PRIVATE).edit().putInt(KEY_ALPHA_PCT, pct).apply();
        refresh(c);
    }

    /** 是否启用交互（默认开启：单击展开思考、拖边缩小、双击回 Tdsh）。 */
    public static boolean tapToOpen(Context c) {
        try {
            return c.getSharedPreferences(PREFS, MODE_PRIVATE).getBoolean(KEY_INTERACTIVE, true);
        } catch (Throwable t) {
            return true;
        }
    }

    public static void setTapToOpen(Context c, boolean v) {
        c.getSharedPreferences(PREFS, MODE_PRIVATE).edit().putBoolean(KEY_INTERACTIVE, v).apply();
        refresh(c);
    }

    public static String statusText(Context c) {
        if (!BallWindow.canDraw(c)) return "未授予悬浮窗权限";
        if (sRunning) {
            return alwaysShow(c) ? "运行中（常驻胶囊 · 支持展开思考）" : "运行中（有任务时自动浮现）";
        }
        return isEnabled(c) ? "已开启（等待服务启动）" : "已关闭";
    }

    public static void refresh(Context c) {
        HudOverlayService inst = sInstance;
        if (inst == null) return;
        inst.runOnUi(inst::applySettingsOnUi);
        if (inst.handler != null) {
            inst.handler.post(() -> inst.render(inst.resolveState()));
        }
    }

    /** DSH 后端思考流推送时立即刷新原子岛（无需等待 1 秒轮询）。 */
    public static void notifyThinkingUpdated() {
        HudOverlayService inst = sInstance;
        if (inst == null || !sRunning || inst.handler == null) return;
        inst.handler.post(() -> inst.render(inst.resolveState()));
    }

    public static void restore(Context c) {
        if (BallWindow.enabled(c)) {
            if (isEnabled(c)) stop(c);
            return;
        }
        if (isEnabled(c) && Settings.canDrawOverlays(c)) {
            String error = start(c);
            if (error != null) Log.w(TAG, error);
        }
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        if (!isEnabled(this)) {
            stopSelf();
            return START_NOT_STICKY;
        }
        return START_STICKY;
    }

    @Override
    public IBinder onBind(Intent intent) { return null; }

    @Override
    public void onCreate() {
        super.onCreate();
        Ui.applyTheme(this);
        Ui.applySystemBars(this);
        sInstance = this;
        sRunning = true;
        thinkHeightPx = dp(76);
        createChannel();
        startForeground(NOTIF_ID, buildNotification("原子岛运行中"));
        wm = (WindowManager) getSystemService(WINDOW_SERVICE);
        addIsland();
        if (islandRoot == null) {
            sRunning = false;
            sInstance = null;
            stopSelf();
            return;
        }
        thread = new HandlerThread("hud-poll");
        thread.start();
        handler = new Handler(thread.getLooper());
        handler.post(this::pollTick);
        Log.i(TAG, "原子岛已启动");
    }

    @Override
    public void onDestroy() {
        sRunning = false;
        if (sInstance == this) sInstance = null;
        try { if (islandRoot != null && wm != null) wm.removeView(islandRoot); } catch (Throwable ignore) { }
        islandRoot = null;
        pillLp = null;
        if (handler != null) handler.removeCallbacksAndMessages(null);
        if (thread != null) { try { thread.quitSafely(); } catch (Throwable ignore) { } }
        super.onDestroy();
        Log.i(TAG, "原子岛已停止");
    }

    /* ---------- 外部开关（与悬浮球严格互斥） ---------- */

    public static String start(Context c) {
        if (Build.VERSION.SDK_INT >= 23 && !Settings.canDrawOverlays(c)) {
            return "没有「显示在其他应用上层」权限：设置 → 应用 → " + BuildConfig.APP_BRAND + " → 悬浮窗";
        }
        try { BallWindow.hide(c); } catch (Throwable ignore) { }
        SharedPreferences sp = c.getSharedPreferences(PREFS, MODE_PRIVATE);
        boolean previous = sp.getBoolean(KEY_ENABLED, false);
        sp.edit().putBoolean(KEY_ENABLED, true).apply();
        if (sRunning) {
            refresh(c);
            return null;
        }
        Intent i = new Intent(c, HudOverlayService.class);
        try {
            if (Build.VERSION.SDK_INT >= 26) c.startForegroundService(i);
            else c.startService(i);
        } catch (Exception e) {
            sp.edit().putBoolean(KEY_ENABLED, previous).apply();
            Log.e(TAG, "启动原子岛失败", e);
            return "无法启动原子岛，请打开 " + BuildConfig.APP_BRAND + " 后重试";
        }
        return null;
    }

    public static void stop(Context c) {
        try {
            c.getSharedPreferences(PREFS, MODE_PRIVATE).edit().putBoolean(KEY_ENABLED, false).apply();
        } catch (Throwable ignore) { }
        suspend(c);
    }

    public static void suspend(Context c) {
        try { c.stopService(new Intent(c, HudOverlayService.class)); } catch (Throwable ignore) { }
    }

    /* ---------- 原子岛视图构建（紧凑态 + 展开态） ---------- */

    private int dp(int v) { return Math.round(getResources().getDisplayMetrics().density * v); }

    private int statusBarHeight() {
        try {
            int id = getResources().getIdentifier("status_bar_height", "dimen", "android");
            if (id > 0) return getResources().getDimensionPixelSize(id);
        } catch (Throwable ignore) { }
        return dp(24);
    }

    private int computeFlags() {
        int base = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                | WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL
                | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN;
        if (!tapToOpen(this)) {
            base |= WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE;
        }
        return base;
    }

    private GradientDrawable islandBg(boolean exp) {
        GradientDrawable bg = new GradientDrawable();
        bg.setCornerRadius(exp ? dp(24) : dp(999));
        bg.setColor(exp ? 0xF210131C : 0xEB101218);
        bg.setStroke(Math.max(1, dp(1)), exp ? 0x3DFFFFFF : 0x34FFFFFF);
        return bg;
    }

    private void addIsland() {
        try {
            LinearLayout root = new LinearLayout(this);
            root.setOrientation(LinearLayout.VERTICAL);
            root.setBackground(islandBg(false));
            root.setElevation(dp(6));

            /* ── 1) 紧凑胶囊行 ── */
            compactRow = new LinearLayout(this);
            compactRow.setOrientation(LinearLayout.HORIZONTAL);
            compactRow.setGravity(Gravity.CENTER_VERTICAL);
            compactRow.setPadding(dp(11), dp(6), dp(11), dp(6));

            compactDot = new View(this);
            LinearLayout.LayoutParams dlp = new LinearLayout.LayoutParams(dp(7), dp(7));
            dlp.rightMargin = dp(6);
            compactRow.addView(compactDot, dlp);

            compactIcon = new TextView(this);
            compactIcon.setTextSize(12f);
            compactIcon.setText("🐳");
            LinearLayout.LayoutParams ilp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            ilp.rightMargin = dp(5);
            compactRow.addView(compactIcon, ilp);

            compactText = new TextView(this);
            compactText.setTextColor(0xFFF3F4F6);
            compactText.setTextSize(12.2f);
            compactText.setTypeface(Typeface.DEFAULT_BOLD);
            compactText.setSingleLine(true);
            compactText.setEllipsize(TextUtils.TruncateAt.END);
            compactText.setMaxWidth(dp(190));
            compactRow.addView(compactText, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));

            compactTimer = new TextView(this);
            compactTimer.setTextColor(0xFF93C5FD);
            compactTimer.setTextSize(10.5f);
            compactTimer.setTypeface(Typeface.MONOSPACE, Typeface.BOLD);
            compactTimer.setPadding(dp(6), dp(1), dp(6), dp(1));
            GradientDrawable tbg = new GradientDrawable();
            tbg.setCornerRadius(dp(999));
            tbg.setColor(0x2860A5FA);
            compactTimer.setBackground(tbg);
            compactTimer.setVisibility(View.GONE);
            LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            tlp.leftMargin = dp(7);
            compactRow.addView(compactTimer, tlp);

            compactChevron = new TextView(this);
            compactChevron.setText("▾");
            compactChevron.setTextSize(11f);
            compactChevron.setTextColor(0x99FFFFFF);
            LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            clp.leftMargin = dp(6);
            compactRow.addView(compactChevron, clp);

            root.addView(compactRow, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));

            /* ── 2) 展开卡片（紧凑灵动岛比例：实时思考过程 + 边缘拖拽缩小） ── */
            expandedBox = new LinearLayout(this);
            expandedBox.setOrientation(LinearLayout.VERTICAL);
            expandedBox.setPadding(dp(10), dp(8), dp(10), dp(4));
            expandedBox.setVisibility(View.GONE);

            // 头部行：圆点 + 图标 + 阶段标题 + 计时 + 打开按钮 + 收起
            LinearLayout expHead = new LinearLayout(this);
            expHead.setOrientation(LinearLayout.HORIZONTAL);
            expHead.setGravity(Gravity.CENTER_VERTICAL);

            expDot = new View(this);
            LinearLayout.LayoutParams edlp = new LinearLayout.LayoutParams(dp(7), dp(7));
            edlp.rightMargin = dp(6);
            expHead.addView(expDot, edlp);

            expIcon = new TextView(this);
            expIcon.setTextSize(12.5f);
            expIcon.setText("🧠");
            LinearLayout.LayoutParams eilp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            eilp.rightMargin = dp(5);
            expHead.addView(expIcon, eilp);

            expTitle = new TextView(this);
            expTitle.setTextColor(Color.WHITE);
            expTitle.setTextSize(12f);
            expTitle.setTypeface(Typeface.DEFAULT_BOLD);
            expTitle.setSingleLine(true);
            expTitle.setEllipsize(TextUtils.TruncateAt.END);
            expHead.addView(expTitle, new LinearLayout.LayoutParams(
                    0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

            expTimer = new TextView(this);
            expTimer.setTextColor(0xFF93C5FD);
            expTimer.setTextSize(10f);
            expTimer.setTypeface(Typeface.MONOSPACE, Typeface.BOLD);
            expTimer.setPadding(dp(5), dp(1), dp(5), dp(1));
            GradientDrawable etbg = new GradientDrawable();
            etbg.setCornerRadius(dp(999));
            etbg.setColor(0x2860A5FA);
            expTimer.setBackground(etbg);
            expTimer.setVisibility(View.GONE);
            LinearLayout.LayoutParams etlp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            etlp.rightMargin = dp(5);
            expHead.addView(expTimer, etlp);

            TextView btnOpen = new TextView(this);
            btnOpen.setText("打开");
            btnOpen.setTextSize(10.5f);
            btnOpen.setTextColor(0xFFFFFFFF);
            btnOpen.setTypeface(Typeface.DEFAULT_BOLD);
            btnOpen.setPadding(dp(8), dp(3), dp(8), dp(3));
            GradientDrawable obg = new GradientDrawable();
            obg.setCornerRadius(dp(999));
            obg.setColor(0xFF3B82F6);
            btnOpen.setBackground(obg);
            btnOpen.setOnClickListener(v -> openTdsh());
            expHead.addView(btnOpen);

            TextView btnMin = new TextView(this);
            btnMin.setText("▴");
            btnMin.setTextSize(13f);
            btnMin.setTextColor(0xCCFFFFFF);
            btnMin.setPadding(dp(8), dp(1), dp(2), dp(1));
            btnMin.setOnClickListener(v -> setExpanded(false));
            expHead.addView(btnMin);

            expandedBox.addView(expHead, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

            // 隐藏保留 expSourceTag 引用（紧凑展开不再单独占一行）
            expSourceTag = new TextView(this);
            expSourceTag.setVisibility(View.GONE);

            // 思考内容滚动框（紧凑默认高度 76dp，支持拖拉底部边缘缩放）
            thinkScroll = new ScrollView(this);
            thinkScroll.setVerticalScrollBarEnabled(true);
            GradientDrawable tsbg = new GradientDrawable();
            tsbg.setCornerRadius(dp(11));
            tsbg.setColor(0x9907090F);
            tsbg.setStroke(Math.max(1, dp(1)), 0x1AFFFFFF);
            thinkScroll.setBackground(tsbg);
            thinkScroll.setPadding(dp(9), dp(6), dp(9), dp(6));

            thinkText = new TextView(this);
            thinkText.setTextColor(0xFFE5E7EB);
            thinkText.setTextSize(11.2f);
            thinkText.setLineSpacing(dp(2), 1.04f);
            thinkText.setText("等待任务动态…");
            thinkScroll.addView(thinkText, new ViewGroup.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
            LinearLayout.LayoutParams tslp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, thinkHeightPx);
            tslp.topMargin = dp(6);
            expandedBox.addView(thinkScroll, tslp);

            // 底部极简拖拽手把（上拉收起，下拉微调高度）
            LinearLayout handleWrap = new LinearLayout(this);
            handleWrap.setOrientation(LinearLayout.VERTICAL);
            handleWrap.setGravity(Gravity.CENTER);
            handleWrap.setPadding(0, dp(5), 0, dp(3));

            View bar = new View(this);
            GradientDrawable bbg = new GradientDrawable();
            bbg.setCornerRadius(dp(999));
            bbg.setColor(0x66FFFFFF);
            bar.setBackground(bbg);
            handleWrap.addView(bar, new LinearLayout.LayoutParams(dp(32), dp(3)));

            dragHandleWrap = handleWrap;
            expandedBox.addView(handleWrap, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

            root.addView(expandedBox, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

            // 绑定手势：紧凑态单击展开 / 双击返回 Tdsh
            attachCompactGestures(compactRow);
            // 绑定展开态手势：头部双击返回 Tdsh，边缘拖拽缩放/缩小收起
            attachExpandedGestures(expHead, expandedBox, dragHandleWrap);

            int type = Build.VERSION.SDK_INT >= 26
                    ? WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
                    : WindowManager.LayoutParams.TYPE_PHONE;
            WindowManager.LayoutParams lp = new WindowManager.LayoutParams(
                    WindowManager.LayoutParams.WRAP_CONTENT,
                    WindowManager.LayoutParams.WRAP_CONTENT,
                    type,
                    computeFlags(),
                    PixelFormat.TRANSLUCENT);
            lp.gravity = Gravity.TOP | Gravity.CENTER_HORIZONTAL;
            lp.y = Math.max(0, statusBarHeight() + dp(yOffsetDp(this)));
            lp.alpha = Math.max(0.4f, Math.min(1f, alphaPct(this) / 100f));

            root.setVisibility(View.GONE);
            wm.addView(root, lp);
            islandRoot = root;
            pillLp = lp;
        } catch (Throwable t) {
            Log.e(TAG, "addIsland failed", t);
            islandRoot = null;
        }
    }

    private void attachCompactGestures(View target) {
        final GestureDetector gd = new GestureDetector(this,
                new GestureDetector.SimpleOnGestureListener() {
                    @Override
                    public boolean onSingleTapConfirmed(MotionEvent e) {
                        if (!tapToOpen(HudOverlayService.this)) return false;
                        setExpanded(true);
                        return true;
                    }

                    @Override
                    public boolean onDoubleTap(MotionEvent e) {
                        if (!tapToOpen(HudOverlayService.this)) return false;
                        openTdsh();
                        return true;
                    }

                    @Override
                    public void onLongPress(MotionEvent e) {
                        // 长按原子岛胶囊 → 直接进入语音收音、文本分析并命令 DSH
                        VoiceCommandOverlay.startFromTrigger(HudOverlayService.this, "原子岛");
                    }
                });
        target.setOnTouchListener((v, ev) -> {
            gd.onTouchEvent(ev);
            return true;
        });
    }

    private void attachExpandedGestures(View header, View box, View handle) {
        // 头部支持双击回 Tdsh / 单击收起 / 长按语音收音
        final GestureDetector headGd = new GestureDetector(this,
                new GestureDetector.SimpleOnGestureListener() {
                    @Override
                    public boolean onSingleTapConfirmed(MotionEvent e) {
                        setExpanded(false);
                        return true;
                    }

                    @Override
                    public boolean onDoubleTap(MotionEvent e) {
                        openTdsh();
                        return true;
                    }

                    @Override
                    public void onLongPress(MotionEvent e) {
                        VoiceCommandOverlay.startFromTrigger(HudOverlayService.this, "原子岛");
                    }
                });
        header.setOnTouchListener((v, ev) -> {
            headGd.onTouchEvent(ev);
            return true;
        });

        // 思考文本区支持双击回 Tdsh（不影响上下滑动阅读）
        final GestureDetector bodyGd = new GestureDetector(this,
                new GestureDetector.SimpleOnGestureListener() {
                    @Override
                    public boolean onDoubleTap(MotionEvent e) {
                        openTdsh();
                        return true;
                    }
                });
        thinkText.setOnTouchListener((v, ev) -> {
            bodyGd.onTouchEvent(ev);
            return false;
        });

        // 底部手把拖拽：上拉实时缩小高度，超过阈值即收起为紧凑胶囊；下拉可拉高
        handle.setOnTouchListener(new View.OnTouchListener() {
            float downY;
            int startH;
            final int minCollapseH = dp(42);
            final int maxH = dp(164);
            final int defaultH = dp(76);

            @Override
            public boolean onTouch(View v, MotionEvent ev) {
                switch (ev.getActionMasked()) {
                    case MotionEvent.ACTION_DOWN:
                        downY = ev.getRawY();
                        startH = thinkScroll.getLayoutParams().height;
                        if (startH <= 0) startH = defaultH;
                        return true;
                    case MotionEvent.ACTION_MOVE: {
                        float dy = ev.getRawY() - downY;
                        int nh = Math.max(dp(44), Math.min(maxH, Math.round(startH + dy)));
                        ViewGroup.LayoutParams lp = thinkScroll.getLayoutParams();
                        if (lp.height != nh) {
                            lp.height = nh;
                            thinkScroll.setLayoutParams(lp);
                        }
                        if (islandRoot != null) {
                            float ratio = nh < minCollapseH ? Math.max(0.84f, nh / (float) minCollapseH) : 1f;
                            islandRoot.setScaleX(ratio);
                        }
                        return true;
                    }
                    case MotionEvent.ACTION_UP:
                    case MotionEvent.ACTION_CANCEL: {
                        float dy = ev.getRawY() - downY;
                        int curH = thinkScroll.getLayoutParams().height;
                        if (islandRoot != null) islandRoot.setScaleX(1f);
                        if (curH <= minCollapseH || dy < -dp(56)) {
                            // 拖拉缩小达到阈值 → 还原默认高度并收起为胶囊
                            ViewGroup.LayoutParams lp = thinkScroll.getLayoutParams();
                            lp.height = defaultH;
                            thinkScroll.setLayoutParams(lp);
                            thinkHeightPx = defaultH;
                            setExpanded(false);
                        } else {
                            thinkHeightPx = Math.max(dp(52), Math.min(maxH, curH));
                            ViewGroup.LayoutParams lp = thinkScroll.getLayoutParams();
                            lp.height = thinkHeightPx;
                            thinkScroll.setLayoutParams(lp);
                        }
                        return true;
                    }
                    default:
                        return false;
                }
            }
        });

        // 侧边边缘向内拖拉缩小：触摸卡片左右 26dp 边缘向内拖动 > 56dp 即可缩小收起
        box.setOnTouchListener(new View.OnTouchListener() {
            float downX;
            int edgeSide; // -1 左边, 1 右边, 0 非边缘
            @Override
            public boolean onTouch(View v, MotionEvent ev) {
                int w = v.getWidth();
                switch (ev.getActionMasked()) {
                    case MotionEvent.ACTION_DOWN:
                        downX = ev.getRawX();
                        float lx = ev.getX();
                        if (lx <= dp(26)) edgeSide = -1;
                        else if (w > 0 && lx >= w - dp(26)) edgeSide = 1;
                        else edgeSide = 0;
                        return edgeSide != 0;
                    case MotionEvent.ACTION_MOVE:
                        if (edgeSide == 0) return false;
                        float dx = ev.getRawX() - downX;
                        float inward = edgeSide == -1 ? dx : -dx;
                        if (inward > 0 && islandRoot != null) {
                            float s = Math.max(0.76f, 1f - inward / (float) Math.max(1, dp(220)));
                            islandRoot.setScaleX(s);
                            islandRoot.setScaleY(Math.max(0.88f, s));
                        }
                        return true;
                    case MotionEvent.ACTION_UP:
                    case MotionEvent.ACTION_CANCEL:
                        if (edgeSide == 0) return false;
                        float dxEnd = ev.getRawX() - downX;
                        float inwardEnd = edgeSide == -1 ? dxEnd : -dxEnd;
                        edgeSide = 0;
                        if (islandRoot != null) {
                            islandRoot.setScaleX(1f);
                            islandRoot.setScaleY(1f);
                        }
                        if (inwardEnd >= dp(54)) {
                            setExpanded(false);
                        }
                        return true;
                    default:
                        return false;
                }
            }
        });
    }

    private void setExpanded(boolean exp) {
        if (islandRoot == null || pillLp == null || wm == null || !sRunning) return;
        if (expanded == exp) return;
        expanded = exp;
        int screenW = getResources().getDisplayMetrics().widthPixels;
        int expW = Math.min(dp(268), Math.round(screenW * 0.72f));
        compactRow.setVisibility(exp ? View.GONE : View.VISIBLE);
        expandedBox.setVisibility(exp ? View.VISIBLE : View.GONE);
        islandRoot.setBackground(islandBg(exp));
        islandRoot.setElevation(exp ? dp(10) : dp(6));
        islandRoot.setScaleX(1f);
        islandRoot.setScaleY(1f);
        pillLp.width = exp ? expW : WindowManager.LayoutParams.WRAP_CONTENT;
        try {
            wm.updateViewLayout(islandRoot, pillLp);
        } catch (Throwable ignore) { }
        if (exp && handler != null) {
            handler.post(() -> render(resolveState()));
        }
    }

    private void openTdsh() {
        setExpanded(false);
        try {
            Intent open = new Intent(HudOverlayService.this, MainActivity.class);
            open.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_REORDER_TO_FRONT);
            startActivity(open);
        } catch (Throwable ignore) { }
    }

    private void applySettingsOnUi() {
        if (islandRoot == null || pillLp == null || wm == null || !sRunning) return;
        try {
            if (!tapToOpen(this) && expanded) setExpanded(false);
            pillLp.y = Math.max(0, statusBarHeight() + dp(yOffsetDp(this)));
            pillLp.alpha = Math.max(0.4f, Math.min(1f, alphaPct(this) / 100f));
            pillLp.flags = computeFlags();
            if (compactChevron != null) {
                compactChevron.setVisibility(tapToOpen(this) ? View.VISIBLE : View.GONE);
            }
            wm.updateViewLayout(islandRoot, pillLp);
        } catch (Throwable ignore) { }
    }

    /* ---------- 轮询与渲染 ---------- */

    private long pollIntervalMs() {
        try {
            PowerManager pm = (PowerManager) getSystemService(POWER_SERVICE);
            if (pm != null && !pm.isInteractive()) return 8_000L;
        } catch (Throwable ignore) { }
        if (expanded) return HighFps.isPowerSave(this) ? 1_600L : 800L;
        return HighFps.isPowerSave(this) ? 2_500L : 1_000L;
    }

    private void pollTick() {
        if (!sRunning) return;
        render(resolveState());
        if (handler != null) handler.postDelayed(this::pollTick, pollIntervalMs());
    }

    private static final class IslandState {
        String kind;
        String icon;
        String title;
        String compactLine;
        String detail;
        String sourceTag;
        String timerText;
        int dotColor;
        int textColor;
    }

    private static String fmtTimer(int sec) {
        if (sec <= 0) return "";
        if (sec < 60) return sec + "s";
        int m = sec / 60;
        int s = sec % 60;
        return m + "m" + (s < 10 ? "0" : "") + s + "s";
    }

    private IslandState resolveState() {
        // ① 外部 hud.json 优先（30 秒内有效）
        IslandState ext = readHudFile();
        if (ext != null) return ext;

        boolean always = alwaysShow(this);
        int stage = DshService.getLiveStage();
        String stageText = DshService.getLiveStageText();
        String thinking = DshService.getLiveThinking();
        String recentLogs = DshService.getRecentLinesForHud();
        int elapsed = DshService.getStageElapsedSec();

        // 在主界面内且未常驻且未手动展开时，自动让开顶栏
        if (!always && !expanded && Foreground.ours()) return null;

        if (Env.IS_SU) {
            boolean freshStream = DshService.hasFreshThinkingStream();
            boolean streamActive = DshService.isThinkingStreamActive();
            String phase = DshService.getThinkingPhase();
            String tool = DshService.getThinkingTool();

            // Tdsh—su 仅以 DSH 思考/执行状态决定胶囊显示，绝不展示容器启动状态或容器日志
            if (!freshStream && thinking.isEmpty() && stage == BallStage.IDLE && !expanded) {
                if (!always) return null;
            }
            if (!freshStream && thinking.isEmpty() && stage == BallStage.BOOT && !expanded) {
                if (!always) return null;
            }

            IslandState st = new IslandState();
            st.timerText = (streamActive || stage == BallStage.THINKING || stage == BallStage.WORKING)
                    ? fmtTimer(elapsed) : "";
            st.textColor = 0xFFF3F4F6;

            if (freshStream) {
                st.title = DshService.labelForThinkPhase(phase, tool);
                switch (phase) {
                    case "working":
                        st.kind = "working"; st.icon = "⚡"; st.dotColor = 0xFF4ADE80; st.sourceTag = "工具调用"; break;
                    case "answering":
                        st.kind = "thinking"; st.icon = "💬"; st.dotColor = 0xFF38BDF8; st.sourceTag = "模型回复"; break;
                    case "done":
                        st.kind = "done"; st.icon = "✨"; st.dotColor = 0xFF38BDF8; st.sourceTag = "思考完成"; break;
                    case "error":
                        st.kind = "error"; st.icon = "⚠"; st.dotColor = 0xFFF87171; st.textColor = 0xFFFECACA; st.sourceTag = "模型异常"; break;
                    default:
                        st.kind = "thinking"; st.icon = "🧠"; st.dotColor = 0xFF60A5FA; st.sourceTag = "DSH 思考流"; break;
                }
                String rawFocus = "answering".equals(phase) ? DshService.getThinkingReply() : DshService.getThinkingText();
                if (rawFocus == null || rawFocus.isEmpty()) rawFocus = thinking;
                String oneLine = firstSnippet(rawFocus);
                st.compactLine = oneLine.isEmpty() ? st.title : (st.title + " · " + oneLine);
                st.detail = !thinking.isEmpty() ? thinking : ("💭 " + st.title);
            } else if (!thinking.isEmpty() && stage != BallStage.IDLE) {
                st.kind = stage == BallStage.WORKING ? "working" : (stage == BallStage.DONE ? "done" : "thinking");
                st.icon = stage == BallStage.WORKING ? "⚡" : (stage == BallStage.DONE ? "✨" : "🧠");
                st.dotColor = stage == BallStage.WORKING ? 0xFF4ADE80 : (stage == BallStage.DONE ? 0xFF38BDF8 : 0xFF60A5FA);
                st.title = (stageText == null || stageText.isEmpty() || stageText.contains("运行环境"))
                        ? "深度思考中…" : stageText;
                String oneLine = firstSnippet(thinking);
                st.compactLine = oneLine.isEmpty() ? st.title : (st.title + " · " + oneLine);
                st.detail = thinking;
                st.sourceTag = "DSH 思考流";
            } else {
                boolean alive = DshService.isAlive() || (DshService.getUrl() != null && !DshService.getUrl().isEmpty());
                st.kind = alive ? "idle" : "stopped";
                st.icon = alive ? "💭" : "⏸";
                st.dotColor = alive ? 0xFF94A3B8 : 0xFF6B7280;
                st.title = alive ? (BuildConfig.APP_BRAND + " · 等待思考") : "DSH 未运行";
                st.compactLine = st.title;
                st.detail = (alive ? "等待 DSH 开始思考…" : "DSH 服务尚未启动。")
                        + "\n发送消息后将实时同步思考过程与工具调用。"
                        + "\n长按语音/输入 · 上拉收起 · 双击打开";
                st.sourceTag = "待命中";
            }
            return st;
        }

        if (stage == BallStage.IDLE && !expanded) {
            if (!always) return null;
        }

        IslandState st = new IslandState();
        st.timerText = fmtTimer(elapsed);
        st.textColor = 0xFFF3F4F6;
        switch (stage) {
            case BallStage.BOOT:
                st.kind = "boot"; st.icon = "🚀"; st.dotColor = 0xFFFBBF24; break;
            case BallStage.THINKING:
                st.kind = "thinking"; st.icon = "🧠"; st.dotColor = 0xFF60A5FA; break;
            case BallStage.COMPILING:
                st.kind = "compiling"; st.icon = "⚙"; st.dotColor = 0xFFFBBF24; break;
            case BallStage.WORKING:
                st.kind = "working"; st.icon = "⚡"; st.dotColor = 0xFF4ADE80; break;
            case BallStage.DONE:
                st.kind = "done"; st.icon = "✨"; st.dotColor = 0xFF38BDF8; break;
            case BallStage.ERROR:
                st.kind = "error"; st.icon = "⚠"; st.dotColor = 0xFFF87171; st.textColor = 0xFFFECACA; break;
            default:
                boolean alive = DshService.isAlive();
                st.kind = alive ? "idle" : "stopped";
                st.icon = alive ? "🐳" : "⏸";
                st.dotColor = alive ? 0xFF94A3B8 : 0xFF6B7280;
                stageText = alive ? "Tdsh 待命" : "DSH 未运行";
                break;
        }
        st.title = (stageText == null || stageText.isEmpty()) ? BallStage.text(stage, null) : stageText;

        // 紧凑态副摘要：优先带出一句实时思考/工具片段，让胶囊不止显示干巴巴的"思考中"
        String oneLine = firstSnippet(thinking);
        if (stage == BallStage.IDLE) {
            st.compactLine = st.title;
        } else if (!oneLine.isEmpty()) {
            st.compactLine = st.title + " · " + oneLine;
        } else {
            st.compactLine = "Tdsh · " + st.title;
        }

        // 展开态思考过程内容
        if (!thinking.isEmpty()) {
            st.detail = thinking;
            st.sourceTag = "思考流";
        } else if (!recentLogs.isEmpty()) {
            st.detail = recentLogs;
            st.sourceTag = "容器动态";
        } else {
            st.detail = "当前状态：" + st.title
                    + "\n\n有任务执行时，这里会实时同步 AI 的思考过程与工具调用动态。"
                    + "\n· 上拉底部横条或向内拖拉侧边可缩小收起"
                    + "\n· 连点两下原子岛可直接返回 Tdsh";
            st.sourceTag = "待命中";
        }
        return st;
    }

    private static String firstSnippet(String s) {
        if (s == null || s.isEmpty()) return "";
        String t = s.replace("💭 思考过程", "").replace("💬 回复流", "")
                .replace("💭", "").replace("⚡", "").replace("💬", "")
                .replace('\n', ' ').replaceAll("\\s+", " ").trim();
        if (t.length() <= 16) return t;
        return t.substring(t.length() - 16);
    }

    private IslandState readHudFile() {
        try {
            File f = new File(HUD_FILE);
            if (!f.exists() || f.length() == 0 || f.length() > 8192) return null;
            if (System.currentTimeMillis() - f.lastModified() > 30_000L) return null;
            byte[] b = new byte[(int) f.length()];
            try (FileInputStream in = new FileInputStream(f)) {
                int offset = 0;
                while (offset < b.length) {
                    int n = in.read(b, offset, b.length - offset);
                    if (n < 0) return null;
                    offset += n;
                }
            }
            JSONObject o = new JSONObject(new String(b, "UTF-8"));
            String stKey = o.optString("state", "").trim();
            String tx = o.optString("text", "").trim();
            String detail = o.optString("thinking", o.optString("detail", "")).trim();
            if (stKey.isEmpty() && tx.isEmpty()) return null;

            IslandState st = new IslandState();
            st.kind = stKey.isEmpty() ? "working" : stKey;
            st.textColor = 0xFFF3F4F6;
            switch (st.kind) {
                case "watching":
                case "working":     st.dotColor = 0xFF4ADE80; st.icon = "⚡"; break;
                case "recovering":  st.dotColor = 0xFFFB923C; st.icon = "🔧"; break;
                case "quiz":        st.dotColor = 0xFFFBBF24; st.icon = "❓"; break;
                case "ended":       st.dotColor = 0xFF38BDF8; st.icon = "✨"; break;
                case "blocked":     st.dotColor = 0xFFF87171; st.icon = "✋"; st.textColor = 0xFFFECACA; break;
                default:            st.dotColor = 0xFF60A5FA; st.icon = "🧠"; break;
            }
            st.title = tx.isEmpty() ? st.kind : tx;
            st.compactLine = st.title;
            st.detail = detail.isEmpty() ? st.title : detail;
            st.sourceTag = "HUD";
            st.timerText = fmtTimer(DshService.getStageElapsedSec());
            return st;
        } catch (Throwable t) {
            return null;
        }
    }

    private void render(final IslandState st) {
        if (islandRoot == null) return;
        runOnUi(() -> {
            if (islandRoot == null || !sRunning) return;
            if (st == null) {
                if (expanded) setExpanded(false);
                if (islandRoot.getVisibility() != View.GONE) {
                    islandRoot.setVisibility(View.GONE);
                }
                return;
            }
            if (islandRoot.getVisibility() != View.VISIBLE) {
                islandRoot.setVisibility(View.VISIBLE);
            }

            // 更新圆点颜色
            GradientDrawable cd = new GradientDrawable();
            cd.setShape(GradientDrawable.OVAL);
            cd.setColor(st.dotColor);
            compactDot.setBackground(cd);
            GradientDrawable ed = new GradientDrawable();
            ed.setShape(GradientDrawable.OVAL);
            ed.setColor(st.dotColor);
            expDot.setBackground(ed);

            // 紧凑态
            compactIcon.setText(st.icon);
            compactText.setTextColor(st.textColor);
            compactText.setText(st.compactLine);
            if (st.timerText != null && !st.timerText.isEmpty()) {
                compactTimer.setText(st.timerText);
                compactTimer.setVisibility(View.VISIBLE);
            } else {
                compactTimer.setVisibility(View.GONE);
            }
            compactChevron.setVisibility(tapToOpen(this) ? View.VISIBLE : View.GONE);

            // 展开态
            expIcon.setText(st.icon);
            expTitle.setText(st.title);
            expSourceTag.setText(st.sourceTag);
            if (st.timerText != null && !st.timerText.isEmpty()) {
                expTimer.setText(st.timerText);
                expTimer.setVisibility(View.VISIBLE);
            } else {
                expTimer.setVisibility(View.GONE);
            }
            if (st.detail != null && !st.detail.equals(lastThinkingRendered)) {
                lastThinkingRendered = st.detail;
                thinkText.setText(st.detail);
                if (expanded && thinkScroll != null) {
                    thinkScroll.post(() -> {
                        try { thinkScroll.fullScroll(View.FOCUS_DOWN); } catch (Throwable ignore) { }
                    });
                }
            }
        });
    }

    private void runOnUi(Runnable r) {
        try {
            new Handler(getMainLooper()).post(r);
        } catch (Throwable t) {
            r.run();
        }
    }

    /* ---------- 通知（前台服务必须有） ---------- */

    private void createChannel() {
        if (Build.VERSION.SDK_INT >= 26) {
            NotificationManager nm = getSystemService(NotificationManager.class);
            if (nm != null && nm.getNotificationChannel(CH_ID) == null) {
                NotificationChannel ch = new NotificationChannel(
                        CH_ID, BuildConfig.APP_BRAND + " 原子岛", NotificationManager.IMPORTANCE_MIN);
                ch.setShowBadge(false);
                nm.createNotificationChannel(ch);
            }
        }
    }

    private Notification buildNotification(String text) {
        PendingIntent pi = PendingIntent.getActivity(
                this, 0, new Intent(this, MainActivity.class),
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        Notification.Builder b = (Build.VERSION.SDK_INT >= 26)
                ? new Notification.Builder(this, CH_ID)
                : new Notification.Builder(this);
        return b.setContentTitle(BuildConfig.APP_BRAND + " 原子岛")
                .setContentText(text)
                .setSmallIcon(android.R.drawable.stat_notify_sync)
                .setOngoing(true)
                .setContentIntent(pi)
                .build();
    }
}
