package com.dshmobile.probe;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.ColorFilter;
import android.graphics.Matrix;
import android.graphics.Outline;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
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
import android.view.ViewOutlineProvider;
import android.view.WindowManager;
import android.widget.ImageView;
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
    private final IslandMotion motion=new IslandMotion();
    private String lastClock="", lastLabel="";

    // 极简现代样式常量与尾部提示类型
    static final int TRAILING_NONE = 0;
    static final int TRAILING_TIMER = 1;
    static final int TRAILING_CHECK = 2;
    static final int TRAILING_ERROR = 3;
    static final int TRAILING_APPROVAL = 4;

    static final int COLOR_TEXT_NORMAL = 0xFFFBFCFF;
    static final int COLOR_TEXT_ERROR = 0xFFFECACA;
    static final int COLOR_TEXT_APPROVAL = 0xFFFDE68A;
    static final int COLOR_TIMER_COMPACT = 0xFFBDC8D9;
    static final int COLOR_TIMER_EXPANDED = 0xFFC1CADA;
    static final int COLOR_CHECK = 0xFF92E8C3;
    static final int COLOR_ERROR_ICON = 0xFFF87171;
    static final int COLOR_APPROVAL_ICON = 0xFFFBBF24;

    // 紧凑态控件
    private LinearLayout compactRow;
    private View compactDot;
    private TextView compactIcon;
    private AvatarView compactPet, expandedPet;
    private TextView openButton, foldButton;
    private int shownPose = -1, shownRevision = -1, avatarRequest;
    private boolean classic;
    private TextView compactText;
    private TextView compactTimer;
    private ImageView compactBadge;
    private TextView compactChevron;

    // 展开态控件（思考过程大卡片）
    private LinearLayout expandedBox;
    private View expDot;
    private TextView expIcon;
    private TextView expTitle;
    private TextView expTimer;
    private ImageView expBadge;
    private TextView expSourceTag;
    private LinearLayout expFooter;
    private TextView expFooterSource;
    private TextView expFooterOpen;
    private ScrollView thinkScroll;
    private TextView thinkText;
    private View dragHandleWrap;
    private View gripBar;

    private boolean expanded = false;
    private int thinkHeightPx = 0;
    private String lastThinkingRendered = "";
    private IslandState lastRenderedState = null;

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
        thinkHeightPx = dp(PetSkin.classicIsland(this)?76:32);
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
        motion.cancel();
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
        int base = WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED
                | WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                | WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL
                | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN;
        if (!tapToOpen(this)) {
            base |= WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE;
        }
        return base;
    }

    private int expandedWidth() {
        int width = getResources().getDisplayMetrics().widthPixels;
        if (classic) return Math.min(dp(268), Math.round(width * 0.72f));
        return modernExpandedWidthPx(width, getResources().getDisplayMetrics().density);
    }

    private AvatarView portrait(LinearLayout row, int sizeDp, int rightMarginDp) {
        AvatarView image = new AvatarView(this);
        image.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(dp(sizeDp), dp(sizeDp));
        params.rightMargin = dp(rightMarginDp);
        row.addView(image, params);
        return image;
    }

    private GradientDrawable classicTimerBg() {
        GradientDrawable bg = new GradientDrawable();
        bg.setCornerRadius(dp(999));
        bg.setColor(0x2860A5FA);
        return bg;
    }

    private GradientDrawable classicThinkBg() {
        GradientDrawable bg = new GradientDrawable();
        bg.setCornerRadius(dp(11));
        bg.setColor(0x9907090F);
        bg.setStroke(Math.max(1, dp(1)), 0x1AFFFFFF);
        return bg;
    }

    private void paintStyle() {
        motion.cancel();
        if(classic!=PetSkin.classicIsland(this)){
            thinkHeightPx=dp(classic?32:76);
            thinkScroll.getLayoutParams().height=thinkHeightPx;
        }
        classic = PetSkin.classicIsland(this);
        shownPose = -1;
        shownRevision = -1;
        avatarRequest++;
        int classicVis = classic ? View.VISIBLE : View.GONE;
        int modernVis = classic ? View.GONE : View.VISIBLE;

        // 现代样式严禁显示左侧圆点、阶段 emoji 与右侧箭头
        compactDot.setVisibility(classicVis);
        expDot.setVisibility(classicVis);
        compactIcon.setVisibility(classicVis);
        expIcon.setVisibility(classicVis);
        compactPet.setVisibility(modernVis);
        expandedPet.setVisibility(modernVis);

        islandRoot.setBackground(islandBg(expanded));
        islandRoot.setElevation(expanded ? dp(10) : dp(classic ? 6 : 5));

        compactRow.setMinimumHeight(classic ? 0 : dp(36));
        compactRow.setPadding(
                dp(classic ? 11 : 5),
                dp(classic ? 6 : 0),
                dp(classic ? 11 : 14),
                dp(classic ? 6 : 0));

        int width = getResources().getDisplayMetrics().widthPixels;
        float density = getResources().getDisplayMetrics().density;
        compactText.setTextSize(classic ? 12.2f : 13f);
        compactText.setLetterSpacing(classic ? 0f : 0.03f);
        compactText.setMaxWidth(classic
                ? dp(190)
                : dp(modernCompactTextMaxWidthDp(width, density)));
        compactText.setTypeface(Typeface.create("sans-serif-medium", classic ? Typeface.BOLD : Typeface.NORMAL));

        compactTimer.setTextSize(classic ? 10.5f : 12.8f);
        compactTimer.setTypeface(classic ? Typeface.MONOSPACE : Typeface.create("sans-serif-medium",Typeface.NORMAL), classic ? Typeface.BOLD : Typeface.NORMAL);
        compactTimer.setFontFeatureSettings(classic ? null : "tnum");
        compactTimer.setTextColor(classic ? 0xFF93C5FD : COLOR_TIMER_COMPACT);
        compactTimer.setPadding(
                dp(classic ? 6 : 0),
                dp(classic ? 1 : 0),
                dp(classic ? 6 : 0),
                dp(classic ? 1 : 0));
        compactTimer.setBackground(classic ? classicTimerBg() : null);
        ViewGroup.LayoutParams ctRaw = compactTimer.getLayoutParams();
        if (ctRaw instanceof LinearLayout.LayoutParams) {
            ((LinearLayout.LayoutParams) ctRaw).leftMargin = dp(classic ? 7 : 11);
            compactTimer.setLayoutParams(ctRaw);
        }

        if (classic) {
            compactBadge.setVisibility(View.GONE);
            expBadge.setVisibility(View.GONE);
        }
        compactChevron.setText("▾");
        compactChevron.setContentDescription("展开");
        compactChevron.setVisibility(classic && tapToOpen(this) ? View.VISIBLE : View.GONE);

        expandedBox.setPadding(
                dp(classic ? 10 : 16),
                dp(classic ? 8 : 13),
                dp(classic ? 10 : 16),
                dp(classic ? 4 : 6));
        expTitle.setTextSize(classic ? 12f : 15f);
        expTitle.setTypeface(Typeface.create("sans-serif-medium", classic ? Typeface.BOLD : Typeface.NORMAL));

        expTimer.setTextSize(classic ? 10f : 14f);
        expTimer.setTypeface(classic ? Typeface.MONOSPACE : Typeface.create("sans-serif-medium",Typeface.NORMAL), classic ? Typeface.BOLD : Typeface.NORMAL);
        expTimer.setFontFeatureSettings(classic ? null : "tnum");
        expTimer.setTextColor(classic ? 0xFF93C5FD : COLOR_TIMER_EXPANDED);
        expTimer.setPadding(
                dp(classic ? 5 : 0),
                dp(classic ? 1 : 0),
                dp(classic ? 5 : 0),
                dp(classic ? 1 : 0));
        expTimer.setBackground(classic ? classicTimerBg() : null);
        ViewGroup.LayoutParams etRaw = expTimer.getLayoutParams();
        if (etRaw instanceof LinearLayout.LayoutParams) {
            LinearLayout.LayoutParams etLp = (LinearLayout.LayoutParams) etRaw;
            etLp.leftMargin = dp(classic ? 0 : 8);
            etLp.rightMargin = dp(classic ? 5 : 0);
            expTimer.setLayoutParams(etLp);
        }

        openButton.setVisibility(classicVis);
        openButton.setMinHeight(dp(24));
        openButton.setGravity(Gravity.CENTER);
        openButton.setTextColor(Color.WHITE);
        openButton.setBackground(Ui.round(0xFF3B82F6, 0, 16, this));

        foldButton.setVisibility(classicVis);
        foldButton.setMinHeight(dp(24));
        foldButton.setMinWidth(dp(20));
        foldButton.setGravity(Gravity.CENTER);
        foldButton.setContentDescription("收起");

        expSourceTag.setVisibility(View.GONE);
        expFooter.setVisibility(modernVis);

        thinkText.setTextSize(classic ? 11.2f : 13f);
        thinkText.setTextColor(classic ? 0xFFE5E7EB : 0xFFBDC5D3);
        thinkText.setLineSpacing(dp(classic ? 2 : 3), classic ? 1.04f : 1.08f);
        thinkScroll.setBackground(classic ? classicThinkBg() : null);
        thinkScroll.setPadding(
                dp(classic ? 9 : 2),
                dp(classic ? 6 : 2),
                dp(classic ? 9 : 2),
                dp(classic ? 6 : 2));
        ViewGroup.LayoutParams tsRaw = thinkScroll.getLayoutParams();
        if (tsRaw instanceof LinearLayout.LayoutParams) {
            ((LinearLayout.LayoutParams) tsRaw).topMargin = dp(classic ? 6 : 10);
            thinkScroll.setLayoutParams(tsRaw);
        }

        if (gripBar != null) {
            ViewGroup.LayoutParams gbRaw = gripBar.getLayoutParams();
            if (gbRaw != null) {
                gbRaw.width = dp(classic ? 32 : 30);
                gripBar.setLayoutParams(gbRaw);
            }
            GradientDrawable bbg = new GradientDrawable();
            bbg.setCornerRadius(dp(999));
            bbg.setColor(classic ? 0x66FFFFFF : 0x42FFFFFF);
            gripBar.setBackground(bbg);
        }

        if (expanded && pillLp != null) pillLp.width = expandedWidth();
    }

    private void bindPortrait(String kind) {
        if (classic) return;
        int pose = BallWindow.autoFace(this) ? PetSkin.islandPose(kind) : 0;
        int rev = PetSkin.revision();
        if (shownPose == pose && shownRevision == rev) return;
        shownPose = pose;
        shownRevision = rev;
        int request = ++avatarRequest;
        String skin = PetSkin.pet(this) ? PetSkin.style(this) : PetSkin.FISH;
        final boolean zoomFace = isBuiltInAvatarFace(skin,
                PetSkin.has(this, pose), PetSkin.has(this, 0));
        compactPet.setFaceZoom(zoomFace);
        expandedPet.setFaceZoom(zoomFace);
        PetSkin.load(this, skin, pose, bitmap -> {
            if (request != avatarRequest || islandRoot == null || classic) return;
            compactPet.setFaceZoom(zoomFace);
            expandedPet.setFaceZoom(zoomFace);
            compactPet.setImageBitmap(bitmap);
            expandedPet.setImageBitmap(bitmap);
        });
    }

    private GradientDrawable islandBg(boolean exp) {
        if (!classic) {
            GradientDrawable dark = new GradientDrawable(
                    GradientDrawable.Orientation.TL_BR,
                    exp ? new int[]{0xFF1B202A, 0xFF0C0E13}
                        : new int[]{0xFF17191F, 0xFF0B0C10});
            dark.setCornerRadius(dp(exp ? 25 : 999));
            return dark;
        }
        GradientDrawable bg = new GradientDrawable();
        bg.setCornerRadius(exp ? dp(24) : dp(999));
        bg.setColor(exp ? 0xF210131C : 0xEB101218);
        bg.setStroke(Math.max(1, dp(1)), exp ? 0x3DFFFFFF : 0x34FFFFFF);
        return bg;
    }

    private void applyBadge(ImageView view, int trailing) {
        if (view == null) return;
        if (trailing == TRAILING_CHECK) {
            view.setImageDrawable(new StatusGlyphDrawable(TRAILING_CHECK, COLOR_CHECK));
            view.setContentDescription("已完成");
            view.setVisibility(View.VISIBLE);
        } else if (trailing == TRAILING_ERROR) {
            view.setImageDrawable(new StatusGlyphDrawable(TRAILING_ERROR, COLOR_ERROR_ICON));
            view.setContentDescription("异常");
            view.setVisibility(View.VISIBLE);
        } else if (trailing == TRAILING_APPROVAL) {
            view.setImageDrawable(new StatusGlyphDrawable(TRAILING_APPROVAL, COLOR_APPROVAL_ICON));
            view.setContentDescription("待审批");
            view.setVisibility(View.VISIBLE);
        } else {
            view.setImageDrawable(null);
            view.setVisibility(View.GONE);
        }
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

            compactPet = portrait(compactRow, 27, 7);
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
            compactTimer.setBackground(classicTimerBg());
            compactTimer.setVisibility(View.GONE);
            LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            tlp.leftMargin = dp(7);
            compactRow.addView(compactTimer, tlp);

            compactBadge = new ImageView(this);
            compactBadge.setScaleType(ImageView.ScaleType.FIT_CENTER);
            compactBadge.setVisibility(View.GONE);
            LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(dp(15), dp(15));
            blp.leftMargin = dp(9);
            compactRow.addView(compactBadge, blp);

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

            // 头部行：圆点 + 图标 + 阶段标题 + 计时 + 尾部图标 + 打开按钮 + 收起
            LinearLayout expHead = new LinearLayout(this);
            expHead.setOrientation(LinearLayout.HORIZONTAL);
            expHead.setGravity(Gravity.CENTER_VERTICAL);

            expDot = new View(this);
            LinearLayout.LayoutParams edlp = new LinearLayout.LayoutParams(dp(7), dp(7));
            edlp.rightMargin = dp(6);
            expHead.addView(expDot, edlp);

            expandedPet = portrait(expHead, 33, 10);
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
            expTimer.setBackground(classicTimerBg());
            expTimer.setVisibility(View.GONE);
            LinearLayout.LayoutParams etlp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            etlp.rightMargin = dp(5);
            expHead.addView(expTimer, etlp);

            expBadge = new ImageView(this);
            expBadge.setScaleType(ImageView.ScaleType.FIT_CENTER);
            expBadge.setVisibility(View.GONE);
            LinearLayout.LayoutParams eblp = new LinearLayout.LayoutParams(dp(16), dp(16));
            eblp.leftMargin = dp(8);
            expHead.addView(expBadge, eblp);

            TextView btnOpen = new TextView(this);
            openButton = btnOpen;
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
            foldButton = btnMin;
            btnMin.setText("▴");
            btnMin.setTextSize(13f);
            btnMin.setTextColor(0xCCFFFFFF);
            btnMin.setPadding(dp(8), dp(1), dp(2), dp(1));
            btnMin.setOnClickListener(v -> setExpanded(false));
            expHead.addView(btnMin);

            expandedBox.addView(expHead, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

            // 兼容保留来源行（极简外观下由底部 footer 承载来源与打开应用）
            expSourceTag = new TextView(this);
            expSourceTag.setVisibility(View.GONE);
            expSourceTag.setTextColor(0xFF8C97A9);
            expSourceTag.setTextSize(11);
            expSourceTag.setSingleLine(true);
            expSourceTag.setEllipsize(TextUtils.TruncateAt.END);
            expSourceTag.setPadding(dp(3), dp(6), dp(3), dp(1));
            expandedBox.addView(expSourceTag);

            // 思考内容滚动框（紧凑默认高度 76dp，支持拖拉底部边缘缩放）
            thinkScroll = new ScrollView(this);
            thinkScroll.setVerticalScrollBarEnabled(true);
            thinkScroll.setBackground(classicThinkBg());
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

            // 极简展开态底栏：左侧来源，右侧「打开应用」柔光胶囊按钮
            expFooter = new LinearLayout(this);
            expFooter.setOrientation(LinearLayout.HORIZONTAL);
            expFooter.setGravity(Gravity.CENTER_VERTICAL);
            expFooterSource = new TextView(this);
            expFooterSource.setTextColor(0xFF8C97A9);
            expFooterSource.setTextSize(12f);
            expFooterSource.setSingleLine(true);
            expFooterSource.setEllipsize(TextUtils.TruncateAt.END);
            LinearLayout.LayoutParams fslp = new LinearLayout.LayoutParams(
                    0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            fslp.rightMargin = dp(10);
            expFooter.addView(expFooterSource, fslp);

            expFooterOpen = new TextView(this);
            expFooterOpen.setText("打开应用");
            expFooterOpen.setTextSize(12.5f);
            expFooterOpen.setTextColor(0xFFEFF4FF);
            expFooterOpen.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
            expFooterOpen.setGravity(Gravity.CENTER);
            expFooterOpen.setMinHeight(dp(30));
            expFooterOpen.setPadding(dp(13), dp(6), dp(13), dp(6));
            expFooterOpen.setBackground(Ui.round(0x1FFFFFFF, 0, 20, this));
            expFooterOpen.setOnClickListener(v -> openTdsh());
            expFooter.addView(expFooterOpen, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));

            LinearLayout.LayoutParams flp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            flp.topMargin = dp(10);
            flp.bottomMargin = dp(5);
            flp.leftMargin = dp(2);
            flp.rightMargin = dp(2);
            expandedBox.addView(expFooter, flp);

            // 底部极简拖拽手把（上拉收起，下拉微调高度）
            LinearLayout handleWrap = new LinearLayout(this);
            handleWrap.setOrientation(LinearLayout.VERTICAL);
            handleWrap.setGravity(Gravity.CENTER);
            handleWrap.setPadding(0, dp(5), 0, dp(3));

            View bar = new View(this);
            gripBar = bar;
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
            paintStyle();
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
            int collapseHeight(){return dp(classic?42:30);}
            final int maxH = dp(164);
            int defaultHeight(){return dp(classic?76:32);}

            @Override
            public boolean onTouch(View v, MotionEvent ev) {
                switch (ev.getActionMasked()) {
                    case MotionEvent.ACTION_DOWN:
                        downY = ev.getRawY();
                        startH = thinkScroll.getLayoutParams().height;
                        if (startH <= 0) startH = defaultHeight();
                        return true;
                    case MotionEvent.ACTION_MOVE: {
                        float dy = ev.getRawY() - downY;
                        int nh = Math.max(dp(classic?44:24), Math.min(maxH, Math.round(startH + dy)));
                        ViewGroup.LayoutParams lp = thinkScroll.getLayoutParams();
                        if (lp.height != nh) {
                            lp.height = nh;
                            thinkScroll.setLayoutParams(lp);
                        }
                        if (islandRoot != null) {
                            float ratio = nh < collapseHeight() ? Math.max(0.84f, nh / (float) collapseHeight()) : 1f;
                            islandRoot.setScaleX(ratio);
                        }
                        return true;
                    }
                    case MotionEvent.ACTION_UP:
                    case MotionEvent.ACTION_CANCEL: {
                        float dy = ev.getRawY() - downY;
                        int curH = thinkScroll.getLayoutParams().height;
                        if (islandRoot != null) islandRoot.setScaleX(1f);
                        if (curH <= collapseHeight() || dy < -dp(56)) {
                            // 拖拉缩小达到阈值 → 还原默认高度并收起为胶囊
                            ViewGroup.LayoutParams lp = thinkScroll.getLayoutParams();
                            lp.height = defaultHeight();
                            thinkScroll.setLayoutParams(lp);
                            thinkHeightPx = defaultHeight();
                            setExpanded(false);
                        } else {
                            thinkHeightPx = Math.max(dp(classic?52:32), Math.min(maxH, curH));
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
        if (expanded == exp || motion.closing()) return;
        if(classic) applyExpansion(exp);
        else motion.transition(islandRoot,expandedBox,exp,()->{
            applyExpansion(exp);
            if(!exp)IslandMotion.enter(compactRow);
        });
    }

    private void applyExpansion(boolean exp) {
        expanded = exp;
        int expW=expandedWidth();
        compactRow.setVisibility(exp ? View.GONE : View.VISIBLE);
        expandedBox.setVisibility(exp ? View.VISIBLE : View.GONE);
        islandRoot.setBackground(islandBg(exp));
        islandRoot.setElevation(exp ? dp(10) : dp(classic ? 6 : 5));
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
            paintStyle();
            if (!tapToOpen(this) && expanded) setExpanded(false);
            pillLp.y = Math.max(0, statusBarHeight() + dp(yOffsetDp(this)));
            pillLp.alpha = Math.max(0.4f, Math.min(1f, alphaPct(this) / 100f));
            pillLp.flags = computeFlags();
            if (compactChevron != null) {
                compactChevron.setVisibility(classic && tapToOpen(this) ? View.VISIBLE : View.GONE);
            }
            if (lastRenderedState != null) {
                bindStateOnUi(lastRenderedState);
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

    static final class IslandState {
        String kind;
        String icon;
        String title;
        String compactLine;
        String detail;
        String sourceTag;
        String timerText;
        int elapsedSec = -1;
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

    static String formatModernTimer(int sec) {
        if (sec < 0) return "";
        int m = sec / 60;
        int s = sec % 60;
        return (m < 10 ? "0" : "") + m + ":" + (s < 10 ? "0" : "") + s;
    }

    static boolean isApprovalState(String kind, String title) {
        if ("quiz".equals(kind) || "approval".equals(kind) || "confirm".equals(kind)) return true;
        if (title == null || title.isEmpty()) return false;
        return title.contains("审批") || title.contains("确认")
                || title.contains("授权") || title.contains("批准");
    }

    static boolean isErrorState(String kind) {
        return "error".equals(kind) || "blocked".equals(kind);
    }

    static boolean isDoneState(String kind) {
        return "done".equals(kind) || "ended".equals(kind);
    }

    static boolean isIdleState(String kind) {
        return kind == null || kind.isEmpty() || "idle".equals(kind) || "stopped".equals(kind);
    }

    static int modernTrailing(IslandState st) {
        if (st == null) return TRAILING_NONE;
        if (isApprovalState(st.kind, st.title)) return TRAILING_APPROVAL;
        if (isErrorState(st.kind)) return TRAILING_ERROR;
        if (isDoneState(st.kind)) return TRAILING_CHECK;
        if (isIdleState(st.kind)) return TRAILING_NONE;
        return st.elapsedSec >= 0 ? TRAILING_TIMER : TRAILING_NONE;
    }

    static String modernCompactLabel(IslandState st) {
        if (st == null) return "待命中";
        String k = st.kind == null ? "" : st.kind;
        String t = st.title == null ? "" : st.title;
        String src = st.sourceTag == null ? "" : st.sourceTag;
        if (isApprovalState(k, t)) return "待审批";
        if ("error".equals(k)) return "出错了";
        if ("blocked".equals(k)) return "需处理";
        if (isDoneState(k)) return "已完成";
        if ("stopped".equals(k)) return "未运行";
        if ("idle".equals(k) || k.isEmpty()) return "待命中";
        if ("boot".equals(k)) return "启动中";
        if ("compiling".equals(k)) return "编译中";
        if ("recovering".equals(k)) return "恢复中";
        if ("working".equals(k) || "watching".equals(k)) return "生成中";
        if ("thinking".equals(k)) {
            if ("模型回复".equals(src) || t.contains("回复") || t.contains("生成")) return "生成中";
            return "思考中";
        }
        return t.isEmpty() ? "运行中" : t;
    }

    static int modernTextColor(IslandState st) {
        if (st == null) return COLOR_TEXT_NORMAL;
        if (isApprovalState(st.kind, st.title)) return COLOR_TEXT_APPROVAL;
        if (isErrorState(st.kind)) return COLOR_TEXT_ERROR;
        return COLOR_TEXT_NORMAL;
    }

    static String modernFooterSource(String brand, String sourceTag) {
        String b = (brand == null || brand.isEmpty()) ? "Tdsh" : brand;
        if (sourceTag == null || sourceTag.isEmpty() || b.equals(sourceTag)) return b;
        return b + " · " + sourceTag;
    }

    static int modernCompactRightPaddingDp(int trailing) {
        if (trailing == TRAILING_TIMER) return 15;
        if (trailing == TRAILING_CHECK || trailing == TRAILING_ERROR || trailing == TRAILING_APPROVAL) return 12;
        return 14;
    }

    static int modernCompactTextMaxWidthDp(int screenWidthPx, float density) {
        int screenDp = Math.round(screenWidthPx / Math.max(0.5f, density));
        return Math.min(140, Math.max(52, screenDp - 156));
    }

    static int modernExpandedWidthPx(int screenWidthPx, float density) {
        int maxW = Math.round(342f * density);
        int avail = Math.max(1, screenWidthPx - Math.round(36f * density));
        return Math.min(maxW, avail);
    }

    static boolean isBuiltInAvatarFace(String skin, boolean hasPoseSlot, boolean hasGeneralSlot) {
        return !(PetSkin.USER.equals(skin) && (hasPoseSlot || hasGeneralSlot));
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

        // ② 审批等待提醒最高优先（全版本统一，精准来自 DSH 通知桥 / 审批信号）
        if (DshService.hasActiveApproval()) {
            IslandState st = new IslandState();
            st.kind = "approval";
            st.icon = "❓";
            st.dotColor = 0xFFFBBF24;
            st.textColor = COLOR_TEXT_APPROVAL;
            st.title = TextUtils.isEmpty(DshService.getApprovalTitle())
                    ? "等待审批" : DshService.getApprovalTitle();
            st.compactLine = st.title;
            st.detail = TextUtils.isEmpty(DshService.getApprovalBody())
                    ? st.title : DshService.getApprovalBody();
            st.sourceTag = "等待审批";
            st.elapsedSec = -1;
            st.timerText = "";
            return st;
        }

        // ③ DSH 后端真实思考/工具/生成流（全版本统一采信，切后台依旧实时准确）
        boolean freshStream = DshService.hasFreshThinkingStream();
        boolean streamActive = DshService.isThinkingStreamActive();
        if (freshStream) {
            String phase = DshService.getThinkingPhase();
            String tool = DshService.getThinkingTool();
            IslandState st = new IslandState();
            boolean timed = streamActive;
            st.elapsedSec = timed ? elapsed : -1;
            st.timerText = timed ? fmtTimer(elapsed) : "";
            st.textColor = 0xFFF3F4F6;
            st.title = DshService.labelForThinkPhase(phase, tool);
            switch (phase) {
                case "working":
                    st.kind = "working"; st.icon = "⚡"; st.dotColor = 0xFF4ADE80; st.sourceTag = "工具调用"; break;
                case "answering":
                    // 模型回复流在极简原子岛对应「生成中」+ 工作姿态（抱笔记本）
                    st.kind = "working"; st.icon = "💬"; st.dotColor = 0xFF38BDF8; st.sourceTag = "模型回复"; break;
                case "done":
                    st.kind = "done"; st.icon = "✨"; st.dotColor = 0xFF38BDF8; st.sourceTag = "任务完成"; break;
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
            return st;
        }

        // ④ 无新鲜后端流时的兜底逻辑
        if (Env.IS_SU) {
            if ((stage == BallStage.IDLE || stage == BallStage.BOOT) && thinking.isEmpty() && !expanded) {
                if (!always) return null;
            }
            IslandState st = new IslandState();
            boolean timed = (stage == BallStage.THINKING || stage == BallStage.WORKING);
            st.elapsedSec = timed ? elapsed : -1;
            st.timerText = timed ? fmtTimer(elapsed) : "";
            st.textColor = 0xFFF3F4F6;
            if (!thinking.isEmpty() && stage != BallStage.IDLE && stage != BallStage.BOOT) {
                st.kind = stage == BallStage.WORKING ? "working"
                        : (stage == BallStage.DONE ? "done"
                        : (stage == BallStage.ERROR ? "error" : "thinking"));
                st.icon = stage == BallStage.WORKING ? "⚡"
                        : (stage == BallStage.DONE ? "✨"
                        : (stage == BallStage.ERROR ? "⚠" : "🧠"));
                st.dotColor = stage == BallStage.WORKING ? 0xFF4ADE80
                        : (stage == BallStage.DONE ? 0xFF38BDF8
                        : (stage == BallStage.ERROR ? 0xFFF87171 : 0xFF60A5FA));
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
        st.elapsedSec = (stage == BallStage.IDLE || stage == BallStage.DONE || stage == BallStage.ERROR)
                ? -1 : elapsed;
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

        String oneLine = firstSnippet(thinking);
        if (stage == BallStage.IDLE) {
            st.compactLine = st.title;
        } else if (!oneLine.isEmpty()) {
            st.compactLine = st.title + " · " + oneLine;
        } else {
            st.compactLine = "Tdsh · " + st.title;
        }

        if (!thinking.isEmpty()) {
            st.detail = thinking;
            st.sourceTag = "思考流";
        } else if (!recentLogs.isEmpty() && stage != BallStage.IDLE) {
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
            int hudElapsed = DshService.getStageElapsedSec();
            st.elapsedSec = (isIdleState(st.kind) || isDoneState(st.kind)
                    || isErrorState(st.kind) || isApprovalState(st.kind, st.title))
                    ? -1 : hudElapsed;
            st.timerText = fmtTimer(hudElapsed);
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
                lastRenderedState = null;
                motion.cancel();
                lastClock=lastLabel="";
                if (expanded) applyExpansion(false);
                if (islandRoot.getVisibility() != View.GONE) {
                    islandRoot.setVisibility(View.GONE);
                }
                return;
            }
            lastRenderedState = st;
            if (islandRoot.getVisibility() != View.VISIBLE) {
                islandRoot.setVisibility(View.VISIBLE);
            }
            bindStateOnUi(st);
        });
    }

    private void bindStateOnUi(IslandState st) {
        // 严格区分经典与极简模式，防止轮询或设置刷新带回光点或箭头
        compactDot.setVisibility(classic ? View.VISIBLE : View.GONE);
        expDot.setVisibility(classic ? View.VISIBLE : View.GONE);
        compactChevron.setVisibility(classic && tapToOpen(this) ? View.VISIBLE : View.GONE);

        if (classic) {
            GradientDrawable cd = new GradientDrawable();
            cd.setShape(GradientDrawable.OVAL);
            cd.setColor(st.dotColor);
            compactDot.setBackground(cd);
            GradientDrawable ed = new GradientDrawable();
            ed.setShape(GradientDrawable.OVAL);
            ed.setColor(st.dotColor);
            expDot.setBackground(ed);

            compactIcon.setText(st.icon);
            compactText.setTextColor(st.textColor);
            compactText.setText(st.compactLine);
            if (st.timerText != null && !st.timerText.isEmpty()) {
                compactTimer.setText(st.timerText);
                compactTimer.setVisibility(View.VISIBLE);
            } else {
                compactTimer.setVisibility(View.GONE);
            }
            compactBadge.setVisibility(View.GONE);

            expIcon.setText(st.icon);
            expTitle.setTextColor(Color.WHITE);
            expTitle.setText(st.title);
            expSourceTag.setVisibility(View.GONE);
            if (st.timerText != null && !st.timerText.isEmpty()) {
                expTimer.setText(st.timerText);
                expTimer.setVisibility(View.VISIBLE);
            } else {
                expTimer.setVisibility(View.GONE);
            }
            expBadge.setVisibility(View.GONE);
        } else {
            bindPortrait(st.kind);
            int trailing = modernTrailing(st);
            compactRow.setPadding(dp(5), 0, dp(modernCompactRightPaddingDp(trailing)), 0);

            int textColor = modernTextColor(st);
            String shortLabel = modernCompactLabel(st);
            compactText.setTextColor(textColor);
            boolean changed=!shortLabel.equals(lastLabel);
            lastLabel=shortLabel;
            if(changed){
                IslandMotion.enter(expanded?expandedPet:compactPet);
                IslandMotion.enter(expanded?expTitle:compactText);
            }
            compactText.setText(shortLabel);

            expTitle.setTextColor(textColor);
            expTitle.setText(TextUtils.isEmpty(st.title) ? shortLabel : st.title);
            expSourceTag.setVisibility(View.GONE);
            String footerText = modernFooterSource(BuildConfig.APP_BRAND, st.sourceTag);
            expFooterSource.setText(footerText);

            if (trailing == TRAILING_TIMER) {
                String mmss = formatModernTimer(st.elapsedSec);
                if(!mmss.equals(lastClock))IslandMotion.tick(expanded?expTimer:compactTimer);
                lastClock=mmss;
                compactTimer.setText(mmss);
                compactTimer.setVisibility(View.VISIBLE);
                expTimer.setText(mmss);
                expTimer.setVisibility(View.VISIBLE);
                compactBadge.setVisibility(View.GONE);
                expBadge.setVisibility(View.GONE);
            } else {
                compactTimer.setVisibility(View.GONE);
                expTimer.setVisibility(View.GONE);
                applyBadge(compactBadge, trailing);
                applyBadge(expBadge, trailing);
                lastClock="";
                if(changed)IslandMotion.enter(expanded?expBadge:compactBadge);
            }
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
    }

    /** 圆形裁切头像视图：内置大肥鱼按 172% 放大裁脸，用户图片保持原比例。 */
    private static final class AvatarView extends ImageView {
        private boolean faceZoom = true;

        AvatarView(Context context) {
            super(context);
            setOutlineProvider(new ViewOutlineProvider() {
                @Override
                public void getOutline(View view, Outline outline) {
                    outline.setOval(0, 0, view.getWidth(), view.getHeight());
                }
            });
            setClipToOutline(true);
            setScaleType(ScaleType.MATRIX);
        }

        void setFaceZoom(boolean zoom) {
            if (faceZoom == zoom) {
                if (zoom) applyFaceMatrix();
                return;
            }
            faceZoom = zoom;
            setScaleType(zoom ? ScaleType.MATRIX : ScaleType.FIT_CENTER);
            if (zoom) applyFaceMatrix();
        }

        @Override
        public void setImageBitmap(Bitmap bm) {
            super.setImageBitmap(bm);
            if (faceZoom) applyFaceMatrix();
        }

        @Override
        protected void onSizeChanged(int w, int h, int oldw, int oldh) {
            super.onSizeChanged(w, h, oldw, oldh);
            invalidateOutline();
            if (faceZoom) applyFaceMatrix();
        }

        private long nextMotionCheck;
        private boolean still;
        @Override protected void onDraw(Canvas canvas) {
            long now=android.os.SystemClock.uptimeMillis();
            if(now>=nextMotionCheck){
                still=IslandMotion.reduced(this);
                nextMotionCheck=now+1800;
            }
            if(!still){
                float breath=(float)Math.sin(now*.0024);
                canvas.save();
                canvas.translate(0,getHeight()*.028f*breath);
                canvas.rotate(2.6f*breath,getWidth()*.5f,getHeight()*.75f);
            }
            super.onDraw(canvas);
            if(!still)canvas.restore();
            if(isShown() && isAttachedToWindow())postInvalidateDelayed(still?1800:48);
        }

        private void applyFaceMatrix() {
            Drawable d = getDrawable();
            int vw = getWidth();
            int vh = getHeight();
            if (d == null || vw <= 0 || vh <= 0) return;
            int dw = d.getIntrinsicWidth();
            int dh = d.getIntrinsicHeight();
            if (dw <= 0 || dh <= 0) return;
            Matrix m = new Matrix();
            float scale = (vw * 1.72f) / (float) dw;
            float dx = (vw - dw * scale) * 0.5f;
            float dy = -0.03f * vh;
            m.setScale(scale, scale);
            m.postTranslate(dx, dy);
            setImageMatrix(m);
        }
    }

    /** 极简矢量状态图标：完成薄荷绿小勾、异常感叹号、审批环形提示。 */
    private static final class StatusGlyphDrawable extends Drawable {
        private final int kind;
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Path path = new Path();

        StatusGlyphDrawable(int kind, int color) {
            this.kind = kind;
            paint.setColor(color);
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeCap(Paint.Cap.ROUND);
            paint.setStrokeJoin(Paint.Join.ROUND);
        }

        @Override
        public void draw(Canvas canvas) {
            Rect b = getBounds();
            float w = b.width();
            float h = b.height();
            if (w <= 0f || h <= 0f) return;
            float s = Math.min(w, h) / 20f;
            float ox = b.left + (w - 20f * s) * 0.5f;
            float oy = b.top + (h - 20f * s) * 0.5f;
            paint.setStrokeWidth(2.25f * s);
            if (kind == TRAILING_CHECK) {
                path.reset();
                path.moveTo(ox + 3.5f * s, oy + 10.0f * s);
                path.lineTo(ox + 8.0f * s, oy + 14.2f * s);
                path.lineTo(ox + 16.6f * s, oy + 5.6f * s);
                canvas.drawPath(path, paint);
            } else if (kind == TRAILING_ERROR) {
                canvas.drawLine(ox + 10f * s, oy + 4.8f * s, ox + 10f * s, oy + 11.4f * s, paint);
                paint.setStyle(Paint.Style.FILL);
                canvas.drawCircle(ox + 10f * s, oy + 15.2f * s, 1.35f * s, paint);
                paint.setStyle(Paint.Style.STROKE);
            } else if (kind == TRAILING_APPROVAL) {
                paint.setStrokeWidth(1.9f * s);
                canvas.drawCircle(ox + 10f * s, oy + 10f * s, 5.8f * s, paint);
                paint.setStyle(Paint.Style.FILL);
                canvas.drawCircle(ox + 10f * s, oy + 10f * s, 1.85f * s, paint);
                paint.setStyle(Paint.Style.STROKE);
            }
        }

        @Override public void setAlpha(int alpha) { paint.setAlpha(alpha); }
        @Override public void setColorFilter(ColorFilter cf) { paint.setColorFilter(cf); }
        @SuppressWarnings("deprecation")
        @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }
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
