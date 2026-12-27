package com.dshmobile.probe;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.BroadcastReceiver;
import android.content.Intent;
import android.content.IntentFilter;
import android.graphics.Color;
import android.os.Build;
import android.os.Bundle;
import android.os.SystemClock;
import android.system.Os;
import android.util.Log;
import android.view.View;
import android.view.ViewGroup;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.io.BufferedReader;
import java.io.BufferedInputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.zip.GZIPInputStream;

import org.apache.commons.compress.archivers.tar.TarArchiveEntry;
import org.apache.commons.compress.archivers.tar.TarArchiveInputStream;
import android.app.DownloadManager;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.SharedPreferences;
import android.content.pm.PackageInfo;
import android.content.res.Configuration;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.net.Uri;
import android.os.Environment;
import android.os.Handler;
import android.os.Looper;
import android.os.StatFs;
import android.text.TextUtils;
import android.util.Base64;
import android.view.DisplayCutout;
import android.view.Window;
import android.view.WindowInsets;
import android.view.WindowInsetsController;
import android.view.WindowManager;
import android.webkit.ConsoleMessage;
import android.webkit.CookieManager;
import android.webkit.JavascriptInterface;
import android.webkit.PermissionRequest;
import android.webkit.RenderProcessGoneDetail;
import android.webkit.URLUtil;
import android.webkit.ValueCallback;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceError;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.widget.ImageView;
import android.widget.Toast;
import com.dshmobile.probe.AppControlActivity;
import com.dshmobile.probe.Attach;
import com.dshmobile.probe.BallWindow;
import com.dshmobile.probe.Changelog;
import com.dshmobile.probe.ChangelogActivity;
import com.dshmobile.probe.DshService;
import com.dshmobile.probe.Env;
import com.dshmobile.probe.HighFps;
import com.dshmobile.probe.HistoryArchive;
import com.dshmobile.probe.Hooks;
import com.dshmobile.probe.IconActivity;
import com.dshmobile.probe.IconSwitcher;
import com.dshmobile.probe.JsCompat;
import com.dshmobile.probe.KernelUpgrade;
import com.dshmobile.probe.OpenWith;
import com.dshmobile.probe.PhonePermActivity;
import com.dshmobile.probe.PluginMarketActivity;
import com.dshmobile.probe.PluginMsg;
import com.dshmobile.probe.Proc;
import com.dshmobile.probe.Region;
import com.dshmobile.probe.ServicesActivity;
import com.dshmobile.probe.SessionBackup;
import com.dshmobile.probe.Surface;
import com.dshmobile.probe.TdshSplashView;
import com.dshmobile.probe.TerminalActivity;
import com.dshmobile.probe.Tts;
import com.dshmobile.probe.TtsModels;
import com.dshmobile.probe.Ui;
import com.dshmobile.probe.UpgradeActivity;
import com.dshmobile.probe.WhitelistActivity;
import com.dshmobile.probe.Wipe;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.FileReader;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.net.URI;
import java.text.SimpleDateFormat;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Date;
import java.util.HashMap;
import java.util.Locale;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicBoolean;
import org.json.JSONArray;
import org.json.JSONObject;

/**
 * DSH Mobile — Phase 0 探针（第二阶段含 proot 验证）
 *
 * 逐项验证"App 内跑 proot + Debian + Node + DSH"这条路的每一块基石：
 *
 *   TEST 1  执行私有目录里的二进制        → W^X 豁免是否有效（targetSdk 28）
 *   TEST 2  执行私有目录里的 shell 脚本   → DSH 大量依赖 shell
 *   TEST 3  ptrace 可用性                → proot 完全建立在 ptrace 上
 *   TEST 4  proot 二进制本身能否运行     → 安卓 bionic 二进制能否在我们 App 里启动
 *   TEST 5  proot 完整机制：假 root + -0 → 路径翻译 / uid 伪装 / 绑定挂载
 *
 * 安全声明：本 App 只读写自己的沙箱目录
 *   /data/user/0/com.dshmobile.probe/
 * 不触碰系统文件、不触碰任何其他应用的数据。测试用的"假 root"只是我们
 * 自己目录下的一个文件夹，里面的 sh/id 是从 /system/bin 复制来的副本。
 *
 * 结果同时显示在屏幕上（便于截图）并写入 logcat，tag = DSH_PROBE。
 */
public class MainActivity extends Activity {

    /** 文件选择器请求码。 */
    private static final int REQ_FILE = 1002;

    /** 麦克风权限请求码。 */
    private static final int REQ_MIC = 1003;

    /** 等回调的文件选择器回调（WebChromeClient 里挂起）。 */
    private android.webkit.ValueCallback<android.net.Uri[]> pendingFileChooser;

    /** 拍照请求码 / 相机运行时权限请求码。 */
    private static final int REQ_CAMERA = 1004;
    private static final int REQ_CAMERA_PERM = 1005;
    /** Tdsh—su 专属：dsh-anywhere 远程遥控原生扫码请求码。 */
    private static final int REQ_QR_SCAN = 1006;
    private static final int REQ_NOTIF = 1007;
    private static final int REQ_SPLASH_HTML = 1008;
    /** 正在等待用户完成系统通知授权（用于返回前台或权限回调后唤醒 Web Notification.requestPermission Promise）。 */
    private volatile boolean pendingNotifPerm = false;

    /** 相机要写入的照片文件与其 FileProvider URI（onActivityResult 里回收）。 */
    private File pendingCameraFile;
    private Uri pendingCameraUri;

    /** 页面是不是在要「拍照」：input[capture] 且接受类型没有排除图片（capture + video/* 交回普通选择器）。 */
    private static boolean wantsCamera(android.webkit.WebChromeClient.FileChooserParams p) {
        if (p == null) return false;
        try {
            if (!p.isCaptureEnabled()) return false;
            String[] accepts = p.getAcceptTypes();
            if (accepts == null || accepts.length == 0) return true;
            boolean any = false;
            for (String a : accepts) {
                if (a == null) continue;
                String t = a.trim().toLowerCase(java.util.Locale.ROOT);
                if (t.isEmpty()) continue;
                any = true;
                if (t.startsWith("image")) return true;
            }
            return !any;
        } catch (Throwable ignore) {
            return false;
        }
    }

    /** 先确保相机权限，再拉起系统相机；返回 false 表示这条路走不通（调用方退回普通选择器）。 */
    private boolean startCameraCapture() {
        if (Build.VERSION.SDK_INT >= 23
                && checkSelfPermission(android.Manifest.permission.CAMERA)
                != android.content.pm.PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{android.Manifest.permission.CAMERA}, REQ_CAMERA_PERM);
            return true;   // 等 onRequestPermissionsResult 再继续
        }
        return launchCamera();
    }

    /** 照片写进 cache/attach/<ts>/IMG_*.jpg（file_paths.xml 的 cache-path 已覆盖），由我们自己的 FileProvider 授权给相机。 */
    private boolean launchCamera() {
        try {
            File dir = new File(getCacheDir(), "attach" + File.separator + System.currentTimeMillis());
            //noinspection ResultOfMethodCallIgnored
            dir.mkdirs();
            String stamp = new java.text.SimpleDateFormat("yyyyMMdd_HHmmss", java.util.Locale.US)
                    .format(new java.util.Date());
            File f = new File(dir, "IMG_" + stamp + ".jpg");
            Uri uri = androidx.core.content.FileProvider.getUriForFile(this, Attach.authority(this), f);
            Intent it = new Intent(android.provider.MediaStore.ACTION_IMAGE_CAPTURE);
            it.putExtra(android.provider.MediaStore.EXTRA_OUTPUT, uri);
            int fl = Intent.FLAG_GRANT_WRITE_URI_PERMISSION | Intent.FLAG_GRANT_READ_URI_PERMISSION;
            it.addFlags(fl);
            it.setClipData(android.content.ClipData.newRawUri("photo", uri));
            java.util.List<android.content.pm.ResolveInfo> cams = getPackageManager()
                    .queryIntentActivities(it, android.content.pm.PackageManager.MATCH_DEFAULT_ONLY);
            if (cams == null || cams.isEmpty()) {
                Log.w(TAG, "没有可用的相机应用");
                return false;
            }
            for (android.content.pm.ResolveInfo ri : cams) {
                try { grantUriPermission(ri.activityInfo.packageName, uri, fl); } catch (Throwable ignore) { }
            }
            pendingCameraFile = f;
            pendingCameraUri = uri;
            startActivityForResult(it, REQ_CAMERA);
            return true;
        } catch (Throwable t) {
            Log.w(TAG, "拉起相机失败", t);
            pendingCameraFile = null;
            pendingCameraUri = null;
            return false;
        }
    }

    /** 等回调的麦克风权限请求。 */
    private android.webkit.PermissionRequest pendingMicRequest;

    /** 手动「重试」时置 true：强制走完整自检，别用上次的标记糊弄过去。 */
    private volatile boolean sForceFullTest = false;

    /** 更新日志本轮是否已弹过（静态：Activity 重建也别再弹）。 */
    private static volatile boolean sChangelogShown;

    /** 上一次按返回键的时刻（双击退出）。 */
    private long lastBackAt = 0L;

    /** 本版 App 是否已经尝试过对齐内核（按 versionCode 记）。 */
    private static final String KEY_KERNEL_ALIGN = "kernel_align_vc";

    /** 对齐失败次数：连败 3 次就停手。 */
    private static final String KEY_KERNEL_ALIGN_FAIL = "kernel_align_fail";


    private static final String TAG = "DSH_PROBE";
    private TextView output;
    /** 日志区的滚动容器：失败时要能**滚回最上面**（原因在最前，见 onProvisionFailed）。 */
    private ScrollView outputScroll;
    /** 紧凑初始化加载卡片容器（把自检日志收在小圆角框内，不再满屏黑底）。 */
    private View initPanel;
    private boolean panelLight;
    private TextView manualRestartBtn;
    private android.app.Dialog settingsPanel;
    private EditText settingsKey;
    private ScrollView settingsScroll;
    private TextView statusBar;
    private TextView settingsButton;
    /** 初始化失败时才出现的「重试」；长按 = 清空容器重新初始化。 */
    private TextView retryButton;
    /**
     * 初始化失败时才出现的「修复」：容器内重装一遍 DSH 内核（不动会话）。
     *
     * <p>2026-10-28 加。用户反馈"只有清空缓存/卸载重装才进得去" ——
     * 那条路会把会话和容器一起清掉。先把中间这一步给出来：
     * 重装内核能修好"内核装坏了"这一类，代价只是几分钟。
     */
    private TextView repairButton;
    /** 顶部状态栏整行；DSH 就绪后会整条隐藏，避免常年遮挡视野。 */
    /**
     * 开屏 / 窗口日志开关。
     *
     * <p>正式包里每帧都在打 DSH_SPLASH 日志（开屏期 60fps），
     * 既费电又把内部路径写进 logcat。要调开屏时改成 true即可。
     */
    static final boolean LOG_SHELL = false;

    private LinearLayout topBar;
    /**
     * 内容容器（工具条 + WebView 那一坨）。
     *
     * <p>为什么要留着引用：安全区内边距**只能加在它身上**。
     * 第一版加在 decor 的子 View 上，而 splash 是孙节点，结果开屏也被推下去、
     * 顶部空出一条 —— 用户截图里那条深色带就是它。开屏必须始终铺满整屏。
     */
    private LinearLayout contentRoot;
    private WebView webView;
    /** 开屏动画视图（原生 {@link TdshSplashView} 或自定义 HTML {@link CustomSplashView}）。 */
    private View splash;

    private static void splashSetProgress(View v, float p) {
        if (v instanceof CustomSplashView) ((CustomSplashView) v).setProgress(p);
        else if (v instanceof TdshSplashView) ((TdshSplashView) v).setProgress(p);
    }

    private static void splashCollapse(View v, Runnable onDone) {
        if (v instanceof CustomSplashView) ((CustomSplashView) v).collapse(onDone);
        else if (v instanceof TdshSplashView) ((TdshSplashView) v).collapse(onDone);
        else if (onDone != null) onDone.run();
    }

    private static void splashStop(View v) {
        if (v instanceof CustomSplashView) ((CustomSplashView) v).stopAnimating();
        else if (v instanceof TdshSplashView) ((TdshSplashView) v).stopAnimating();
    }
    /**
     * 开屏快照（用户要求「开屏秒显」）。
     *
     * <p>冷启动实测 11.24 秒，其中 7.6 秒是容器 + Node 内核 + 插件加载，这段**没法缩短**
     * （见 START_TIMING 日志）。但用户不必盯着开屏动画看 —— 上次退出时的界面已经存成了
     * 一张 PNG，启动时立刻贴出来，等服务就绪、页面真正加载完再淡出。
     * 视觉上就是"App 已经在那儿了"，而不是"又在转圈等 11 秒"。
     *
     * <p>为什么是静态图而不是保留 WebView 进程：Android 在系统回收时不会让我们留住
     * WebView；而一张 PNG 不到 200KB，画出来是零成本的。
     */
    private android.widget.ImageView snapshotView;
    /** 快照的最大有效期 —— 太旧的界面反而是误导（会话可能早就变了）。 */
    private static final long SNAPSHOT_MAX_AGE_MS = 7L * 24 * 3600 * 1000;
    /**
     * "揭幕"动作 —— 由 {@link #onServerReady} 设好、由 {@code onPageFinished} 触发。
     *
     * <p>有了它，开屏就不必"收尾播完先露出一张空白页、再等 DSH 自己转圈"：
     * 页面真正画出来了才揭开，DSH 的加载转圈全程藏在开屏底下。
     */
    private volatile Runnable pageReveal;
    /**
     * 揭幕的兜底等待上限。
     *
     * <p>不能只靠 onPageFinished —— 页面白屏/加载失败时它可能永远不来，
     * 那开屏就成了永久封面，比转圈更糟（用户点都点不进去）。
     * 4 秒足够覆盖实测的 3.6 秒加载，超了就强制揭开、让用户看到真实页面。
     */
    private static final long PAGE_REVEAL_MAX_MS = 2200;
    /** 开屏是从什么时候开始显示的 —— 用来保证"至少露一下脸"，不做无谓闪烁。 */
    private long splashShownAt = 0L;

    /*
     * 启动计时（0.4.9.19，用户报"启动太长"）。
     *
     * 以前日志里只有各段自己的耗时（proot 就绪 9ms…），看不出"从点图标到能用"到底
     * 花在哪一段 —— 而真正的大头（容器里 node 重新加载）根本没有输出。
     * 这里在几个确定的关口各记一次，最后在页面真正画出来时打一行汇总：
     *   自检 / 起服务 / dsh 就绪 / 页面就绪，全部相对 onCreate。
     */
    private long bootT0 = 0L;
    private long bootSelfTestMs = -1L;
    private long bootServiceMs = -1L;
    private long bootUrlMs = -1L;
    private boolean bootReported = false;

    private long bootEl() {
        return bootT0 == 0L ? 0L : android.os.SystemClock.uptimeMillis() - bootT0;
    }

    /**
     * 本机回环端口是否真的有人在听（秒开路径用）。
     *
     * <p>为什么不能只信 {@code DshService.getUrl()}：那是个静态变量，
     * 容器进程被系统回收后它仍然是非 null —— 拿它直接交给 WebView 就是一张连接被拒的白页。
     * 连一下 400ms，代价可忽略，换来的是"秒开"不会变成"秒白"。
     */
    private static boolean portReachable(String url) {
        try {
            java.net.URI u = java.net.URI.create(url);
            int port = u.getPort() > 0 ? u.getPort() : 80;
            try (java.net.Socket s = new java.net.Socket()) {
                s.connect(new java.net.InetSocketAddress("127.0.0.1", port), 150);
                return true;
            }
        } catch (Throwable t) {
            return false;
        }
    }

    /** 页面真正画出来时打一行启动耗时汇总（只打一次）。 */
    private void reportBootTiming() {
        if (bootReported) return;
        /*
         * 只有真的走到"dsh 就绪"才算数。
         *
         * 踩过（第一次量就撞上）：WebView 会**恢复上一次的页面**，它在 onCreate 后
         * 100 多毫秒就触发 onPageFinished —— 那时 dsh 还没起，量出来的"页面就绪 174ms"
         * 是上一轮留下的页面，纯属假数。
         */
        if (bootUrlMs < 0) return;
        bootReported = true;
        try {
            String line = "启动耗时：页面就绪 " + bootEl() + "ms"
                    + "（自检 " + bootSelfTestMs + "ms"
                    + " · 起服务 " + bootServiceMs + "ms"
                    + " · dsh 就绪 " + bootUrlMs + "ms）";
            appendReport("⚱ " + line + "\n");
            // 同时进 logcat 与 Surface 投影：release 包读不了私有目录，
            // 这两条是唯一能从外面量到真实耗时的路子（也方便用户直接看到）
            Log.i(TAG, "⚱ " + line);
            Surface.emitAndFlush(this, "app", line);
        } catch (Throwable ignore) { }
    }
    /**
     * 开屏最短显示时长。
     *
     * <p>必须装得下**整套分镜**，否则动画会被拦腰切断 —— 用户就看不到"点→线→面"
     * 与收尾那一缩。节奏是：生长 0.55(点) + 0.45(线) + 0.65(面) = 1.65s，
     * 加收尾 0.76s ≈ 2.4s。原来只有 0.9s，**点还没看清就被切走了**
     * （用户反馈"开始的点没有显示，直接就到空心线条了"）。
     */
    /*
     * 开屏最短展示时长 = 生长 1.65s + 收尾倒放 1.70s ≈ 3.35s。
     *
     * 必须装得下**整套分镜**（含收尾那段倒放：直角→矩形→空心线→点），
     * 否则动画会被拦腰切断，用户就看不到"返回的过程"。
     */
    private static final long SPLASH_MIN_MS = 350L;
    /**
     * 开屏的**硬上限**：超过这个时间无论启动到哪一步都强制收起。
     *
     * <p>为什么要有：这块动画盖着启动日志与「重试」按钮。
     * 万一就绪回调因为任何原因没来（插件卡死、容器挂住、WebView 起不来），
     * 用户至少还能看到日志、点重试 —— 而不是盯着一个永远在转的开屏。
     */
    private static final long SPLASH_MAX_MS = 45000L;

    /** 开屏底色（深色主题）—— 与 {@link TdshSplashView} 里 THEME_DARK 的 bg 保持一致。 */
    private static final int SPLASH_BG_DARK = 0xFF05070B;
    /** 开屏底色（浅色主题）—— 与 THEME_LIGHT 的 bg 一致。 */
    private static final int SPLASH_BG_LIGHT = 0xFFF2F1EE;

    /** 当前系统是否是浅色模式（决定开屏用哪套配色）。 */
    private boolean systemIsLight() {
        return (getResources().getConfiguration().uiMode
                & android.content.res.Configuration.UI_MODE_NIGHT_MASK)
                == android.content.res.Configuration.UI_MODE_NIGHT_NO;
    }

    /**
     * 读"当前该用浅色吗"：**只跟随手机系统**。
     *
     * <h3>为什么不再读 DSH 内定主题（改回来的原因）</h3>
     * 之前做过一版"DSH 内定主题优先"：从页面读 {@code html[data-ds-theme-source]}
     * 缓存下来，再用它覆盖系统 uiMode。那样虽然能让 App 外壳跟着 DSH 走，代价是
     * **外壳与手机系统的深色开关脱钩** —— 用户在系统里切深色，外壳不动，
     * 观感上就是"没跟随系统"。
     *
     * <p>用户明确要求：**保证 DSH 内的配色跟随手机系统**。所以这里退回单一口径 ——
     * 只看系统的 {@code UI_MODE_NIGHT_YES/NO}（含"跟随日出日落"这类自动模式）。
     * DSH 网页自身的配色由它自己的设置决定，与本 App 外壳互不干涉。
     */
    private boolean shouldUseLight() {
        return systemIsLight();
    }

    /**
     * 开屏期间的窗口外观 —— 目标是消掉用户看到的"顶部色差"。
     *
     * <h3>为什么不再靠"给状态栏染色"</h3>
     * 上一版用的是 {@code setStatusBarColor(开屏底色)}。用户装上后**仍然报顶部有色差**，
     * 说明那条路不可靠：染色可能被 ROM 覆盖，或状态栏本身还带一层半透明遮罩。
     *
     * 现在改成**结构上消除**：
     * <ul>
     *   <li>状态栏 / 导航栏设为**全透明**；</li>
     *   <li>{@code FLAG_LAYOUT_NO_LIMITS} 让窗口内容延伸到系统栏区域。</li>
     * </ul>
     * 开屏 View 自己会铺满并画底色，于是系统栏那一条下面就是开屏的底色，
     * 不再存在"两个色块相接"的可能。
     *
     * <p>收起开屏时由 {@link #restoreWindowChrome()} 去掉这些标志并交还系统。
     */
    private void applyWindowChrome() {
        try {
            /*
         * 开屏配色：**跟随手机系统深色开关**（见 shouldUseLight 的说明）。
         * 系统切深色/浅色时，onConfigurationChanged 会让开屏立刻换配色。
         */
            boolean lightMode = shouldUseLight();

            int bg = lightMode ? SPLASH_BG_LIGHT : SPLASH_BG_DARK;
            android.view.Window win = getWindow();
            android.view.View decor = win.getDecorView();

            win.addFlags(android.view.WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS);
            win.setStatusBarColor(android.graphics.Color.TRANSPARENT);
            win.setNavigationBarColor(android.graphics.Color.TRANSPARENT);
            if (android.os.Build.VERSION.SDK_INT >= 28) {
                android.view.WindowManager.LayoutParams lp = win.getAttributes();
                lp.layoutInDisplayCutoutMode =
                        android.view.WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES;
                win.setAttributes(lp);
            }
            // 状态栏图标的明暗跟着开屏底色走（深底→浅色图标，浅底→深色图标）
            if (lightMode) {
                decor.setSystemUiVisibility(android.view.View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR);
            } else {
                decor.setSystemUiVisibility(0);
            }
            /*
             * ⚠️ **开屏期：占满整屏；进主页后：交回系统排版**（2026-10-17 定稿）。
             *
             * 之前两个"半边"做法都错：
             *   · 全程关掉 decorFitsSystemWindows → 主页内容要人工补内边距，
             *     补少了压状态栏、补多了空一大截，每轮重装试；
             *   · 全程不关 → 开屏够不到屏幕最底，底部露出导航栏那条深色（用户截图）。
             *
             * 正解是按阶段切：开屏这一段让窗口内容铺满（含导航栏区），
             * 进主页由 restoreWindowChrome() 把 true 放回去。全程零人工内边距。
             */
            win.setStatusBarColor(android.graphics.Color.TRANSPARENT);
            win.setNavigationBarColor(android.graphics.Color.TRANSPARENT);
            if (android.os.Build.VERSION.SDK_INT >= 30) {
                win.setDecorFitsSystemWindows(false);
            } else {
                decor.setSystemUiVisibility(
                        android.view.View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                      | android.view.View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                      | android.view.View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
                      | (lightMode ? android.view.View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR : 0));
            }
            /*
             * 开屏期：**隐藏状态栏**，让动画真正铺满整屏（用户要求）。
             * 主页阶段由 restoreWindowChrome() 恢复回去，两段互不干扰。
             */
            hideStatusBarForSplash();
            applyCutoutInsets(decor);
            if (LOG_SHELL) android.util.Log.i("DSH_SPLASH", "窗口外观: " + (lightMode ? "浅色" : "深色")
                    + " 开屏底色=" + Integer.toHexString(bg) + " 状态栏透明+内容延伸");
        } catch (Throwable e) {
            android.util.Log.w("DSH_SPLASH", "设置窗口外观失败", e);
        }
    }

    /**
     * 内容区的上下内边距 —— **只能由 {@link #applyContentPadding()} 一个地方写**。
     *
     * <h3>为什么要收成一个地方（2026-10-18）</h3>
     * 之前两处各写各的：
     * <ul>
     *   <li>输入法监听器写：{@code setPadding(0, getPaddingTop(), 0, ime)}</li>
     *   <li>安全区那边写：{@code setPadding(0, 0, 0, 0)} —— 把前者直接清零</li>
     * </ul>
     * 而弹键盘本身就是一次焦点变化，会调 {@code onWindowFocusChanged} → 安全区那边跑一遍，
     * 两者是竞争关系，顺序一变就出错。现在两边只存值，
     * 真正写 padding 的只有这一个方法。
     */
    private int insTop = 0;      // 安全区顶部（系统状态栏 / 挖孔真实高度，供边到边网页精确避让）
    private int insLeft, insRight;
    private int insBottom = 0;   // 输入法 / 导航栏占的底部
    /** 网页实时上报的精确底色（ARGB），用于填充 contentRoot 兜底背景与状态栏明暗判断。 */
    private volatile int pageBgColor = 0;
    /** 最近一次确认的状态栏图标明暗（true = 浅底深字，false = 深底白字），供 onResume/焦点恢复同步。 */
    private volatile boolean lastStatusBarLight = true;
    /** 原生侧实时记录的软键盘可见状态（比网页 visualViewport 更准确，因为 contentRoot 会随键盘缩放）。 */
    private volatile boolean imeVisible = false;
    /** 点加号 `+` / 附件菜单时的原生输入法静默窗口（uptimeMillis），窗口内拦截 WebView 弹键盘。 */
    private volatile long imeSuppressUntil = 0L;
    /** 静默窗口内是否曾拦过 WebView 的文本输入连接（用于用户下次主动点输入框时重置 IMM）。 */
    private volatile boolean imeBlockedDuringSuppress = false;

    // 沉浸模式仍避开物理挖孔。横屏平板也可能有顶部系统栏。
    private volatile int cutoutTop;
    private int effectiveTop() {
        if (hideMainStatus()) return cutoutTop;
        if (insTop > 0) return insTop;
        int id = getResources().getIdentifier("status_bar_height", "dimen", "android");
        return id > 0 ? getResources().getDimensionPixelSize(id) : 0;
    }

    /** 当前顶部安全区换算为 CSS px。 */
    private int currentSafeTopCssPx() {
        try {
            android.util.DisplayMetrics dm = getResources().getDisplayMetrics();
            int px = effectiveTop();
            float d = (dm != null && dm.density > 0f) ? dm.density : 1f;
            return Math.max(0, (int) Math.ceil(px / d));
        } catch (Throwable t) {
            return 0;
        }
    }

    /** 用户是否开启「顶部显示安全区」硬避让（true = 原生外侧垫出状态栏/挖孔，防任意第三方插件遮挡；false = 默认真全屏壁纸覆盖）。 */
    static final String PREF_TOP_SAFE_AREA = "top_safe_area_mode";

    static boolean isTopSafeAreaMode(Context c) {
        if (c == null) return false;
        try {
            return c.getSharedPreferences(DshService.PREFS, MODE_PRIVATE)
                    .getBoolean(PREF_TOP_SAFE_AREA, c.getResources().getConfiguration().smallestScreenWidthDp >= 600);
        } catch (Throwable t) {
            return false;
        }
    }

    static void setTopSafeAreaMode(Context c, boolean on) {
        if (c == null) return;
        try {
            c.getSharedPreferences(DshService.PREFS, MODE_PRIVATE)
                    .edit().putBoolean(PREF_TOP_SAFE_AREA, on).apply();
        } catch (Throwable ignore) { }
        MainActivity live = sLiveActivity;
        if (live != null) {
            live.runOnUiThread(() -> {
                try {
                    live.applyContentPadding();
                    if (on && live.contentRoot != null) {
                        int bg = live.pageBgColor != 0 ? live.pageBgColor
                                : (live.shouldUseLight() ? 0xFFFFFFFF : 0xFF17181B);
                        live.contentRoot.setBackgroundColor(bg);
                    }
                    live.syncSafeTopToWeb();
                } catch (Throwable ignore) { }
            });
        }
    }

    /** 把顶部安全区模式与高度（CSS px）实时同步给 WebView（无需重启容器或重载页面）。 */
    private void syncSafeTopToWeb() {
        final WebView wv = webView;
        if (wv == null) return;
        final boolean hardSafe = isTopSafeAreaMode(this);
        final int cssPx = currentSafeTopCssPx();
        runOnUiThread(() -> {
            try {
                if (webView != null) {
                    webView.evaluateJavascript(
                            "window.__dshSetTopMode?window.__dshSetTopMode(" + hardSafe + "," + cssPx + ")"
                            + ":(window.__dshSetSafeTop&&window.__dshSetSafeTop(" + cssPx + "))", null);
                }
            } catch (Throwable ignore) { }
        });
    }

    /**
     * 顶部布局双模式（2026-12-11）：
     * - 默认（关闭顶部安全区开关）：顶部 paddingTop=0，WebView 与自定义壁纸从 y=0 铺满，前端精准避让；
     * - 开启「顶部显示安全区」：原生 contentRoot 顶部让出 insTop，保证任何第三方全屏插件绝不与状态栏/挖孔重叠。
     * 底部始终保留导航栏与 IME 避让。
     */
    private void applyContentPadding() {
        if (contentRoot == null) return;
        int safeTop = effectiveTop();
        int topPad = isTopSafeAreaMode(this) ? safeTop : 0;
        contentRoot.setPadding(0, topPad, 0, insBottom);
        // 默认真全屏壁纸模式下 contentRoot.paddingTop=0，但启动页与顶部状态栏卡片仍需严格避让状态栏与挖孔
        int extraTop = (topPad == 0) ? safeTop : 0;
        if (topBar != null) {
            topBar.setPadding(insLeft, extraTop, insRight, 0);
        }
        if (initPanel != null) {
            boolean barVisible = topBar != null && topBar.getVisibility() == View.VISIBLE;
            initPanel.setPadding(insLeft, barVisible ? 0 : extraTop, insRight, 0);
        }
    }

    /** 根据页面底色明暗切换状态栏文字/图标颜色（浅底深字 / 深底白字），兼容 MIUI / Android 11+。 */
    private void applyStatusBarIconTint(boolean lightBg) {
        lastStatusBarLight = lightBg;
        try {
            android.view.Window win = getWindow();
            if (win == null) return;
            android.view.View dv = win.getDecorView();
            if (dv == null) return;
            if (android.os.Build.VERSION.SDK_INT >= 30) {
                android.view.WindowInsetsController ctrl = dv.getWindowInsetsController();
                if (ctrl != null) {
                    int mask = android.view.WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS
                            | android.view.WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS;
                    ctrl.setSystemBarsAppearance(lightBg ? mask : 0, mask);
                }
            }
            if (android.os.Build.VERSION.SDK_INT < 30) {
                int flags = dv.getSystemUiVisibility();
                if (android.os.Build.VERSION.SDK_INT >= 26) {
                    if (lightBg) flags |= View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR;
                    else flags &= ~View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR;
                }
                if (lightBg) flags |= android.view.View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR;
                else flags &= ~android.view.View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR;
                dv.setSystemUiVisibility(flags);
            }
        } catch (Throwable ignore) { }
    }

    /** 开屏收起后，把系统栏交还给系统默认表现。 */
    /**
     * 监听系统栏（状态栏 + 挖孔）与输入法高度，精确写入 contentRoot 的上下内边距。
     *
     * <p>API 30+ 用 {@code WindowInsets.Type.statusBars() | displayCutout()} 与
     * {@code ime() / navigationBars()}；老机型用 {@code getSystemWindowInsetTop/Bottom()} 回退。
     * WebView 从状态栏下沿开始布局，顶部标签、设置页返回键与任何 fixed 浮层都不会再被状态栏吃掉。
     */
    private void decorPostInsets() {
        try {
            final android.view.View decor = getWindow().getDecorView();
            final int imeThreshold = (int) (100f * getResources().getDisplayMetrics().density);
            decor.setOnApplyWindowInsetsListener((v, insets) -> {
                int statusTop = 0;
                int navBottom = 0;
                int imeBottom = 0;
                boolean imeNow;
                if (android.os.Build.VERSION.SDK_INT >= 30) {
                    statusTop = insets.getInsets(
                            android.view.WindowInsets.Type.statusBars()
                            | android.view.WindowInsets.Type.displayCutout()).top;
                    android.graphics.Insets safe = insets.getInsets(android.view.WindowInsets.Type.systemBars()
                            | android.view.WindowInsets.Type.displayCutout());
                    insLeft = safe.left;
                    insRight = safe.right;
                    navBottom = safe.bottom;
                    imeBottom = insets.getInsets(android.view.WindowInsets.Type.ime()).bottom;
                    imeNow = insets.isVisible(android.view.WindowInsets.Type.ime()) || imeBottom > imeThreshold;
                } else {
                    statusTop = insets.getSystemWindowInsetTop();
                    if (android.os.Build.VERSION.SDK_INT >= 28 && insets.getDisplayCutout() != null) {
                        statusTop = Math.max(statusTop, insets.getDisplayCutout().getSafeInsetTop());
                    }
                    insLeft = insets.getSystemWindowInsetLeft();
                    insRight = insets.getSystemWindowInsetRight();
                    int sysBot = insets.getSystemWindowInsetBottom();
                    imeNow = sysBot > imeThreshold;
                    if (imeNow) imeBottom = sysBot;
                    else navBottom = sysBot;
                }
                if (statusTop <= 0 && v.getHeight() > v.getWidth()) {
                    int resId = getResources().getIdentifier("status_bar_height", "dimen", "android");
                    if (resId > 0) statusTop = getResources().getDimensionPixelSize(resId);
                }
                int prevCutout = cutoutTop;
                cutoutTop = android.os.Build.VERSION.SDK_INT >= 28 && insets.getDisplayCutout() != null
                        ? insets.getDisplayCutout().getSafeInsetTop() : 0;
                int prevTop = insTop;
                insTop = Math.max(0, statusTop);
                if (insTop != prevTop || prevCutout != cutoutTop) syncSafeTopToWeb();
                if (imeNow && android.os.SystemClock.uptimeMillis() < imeSuppressUntil) {
                    // 处于点 `+` 菜单后的原生静默窗口：立刻压回软键盘且不把布局顶起
                    imeVisible = false;
                    insBottom = navBottom;
                    applyContentPadding();
                    hideSoftKeyboardOnUi();
                    return insets;
                }
                imeVisible = imeNow;
                insBottom = Math.max(imeBottom, navBottom);
                applyContentPadding();
                return insets;
            });
            decor.requestApplyInsets();
        } catch (Throwable ignore) { }
    }

    private void restoreWindowChrome() {
        try {
            android.view.Window win = getWindow();
            win.clearFlags(android.view.WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS);
            win.setStatusBarColor(android.graphics.Color.TRANSPARENT);
            win.setNavigationBarColor(android.graphics.Color.TRANSPARENT);
            // 始终保持边到边布局，状态栏可见性与安全区按用户设置处理。
            if (android.os.Build.VERSION.SDK_INT >= 30) {
                win.setDecorFitsSystemWindows(false);
            }
            showStatusBarAfterSplash();
            if (LOG_SHELL) android.util.Log.i("DSH_SPLASH", "窗口外观: edge-to-edge, hideStatus=" + hideMainStatus());
        } catch (Throwable ignore) { }
    }

    @Override
    public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        /*
         * 在这里再补一次安全区：`applyWindowChrome()` 执行时窗口还没 attached，
         * getRootWindowInsets() 常返回 null（实测就是这条导致第一版没生效）。
         * onWindowFocusChanged 时窗口一定已经挂上、insets 已下发。
         * 幂等：只是重设一次 padding，重复调用无副作用。
         */
        if (hasFocus) {
            try { applyCutoutInsets(getWindow().getDecorView()); } catch (Throwable ignore) { }
            // 恢复用户选择的状态栏模式与图标明暗。
            if (splash == null || splash.getVisibility() != View.VISIBLE) {
                showStatusBarAfterSplash();
                applyStatusBarIconTint(nativeOrWebLight());
            }
            syncSafeTopToWeb();
        }
    }

    /**
     * 处理刘海/挖孔：让内容延伸到全屏，但把关键内容的左右上边距推开。
     *
     * <p>不处理的话，全屏后刘海会盖住 DSH 页面顶部那一行（标题/返回按钮）。
     * 这里只在"有刘海"时给根容器补 padding，没刘海（padding 为 0）就不动，
     * 避免把所有机型的布局都往下压。
     */
    /**
     * 开屏期隐藏状态栏（只藏状态栏，不动导航栏）。
     *
     * <p>为什么不是 hide(statusBars|navigationBars)：底部手势条藏掉会让页面在
     * 开屏→主页切换时整体高度跳一次，肉眼可见。只藏顶部就够让动画满屏。
     */
    private void hideStatusBarForSplash() {
        try {
            if (android.os.Build.VERSION.SDK_INT >= 30) {
                android.view.WindowInsetsController c = getWindow().getInsetsController();
                if (c != null) {
                    c.hide(android.view.WindowInsets.Type.statusBars());
                    c.setSystemBarsBehavior(
                            android.view.WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);
                }
            } else {
                android.view.View d = getWindow().getDecorView();
                d.setSystemUiVisibility(d.getSystemUiVisibility()
                        | android.view.View.SYSTEM_UI_FLAG_FULLSCREEN);
            }
        } catch (Throwable ignore) { }
    }

    private boolean nativeOrWebLight() {
        if (initPanel != null && initPanel.getVisibility() == View.VISIBLE) return panelLight;
        return pageBgColor != 0 ? lastStatusBarLight : shouldUseLight();
    }

    /**
     * 开屏结束 → 把状态栏放回来。
     *
     * <p>放回后依旧是**透明 + 深色图标**（见 applyWindowChrome 的说明），
     * 所以主页那一条和页面同色，不会因为"藏过又出现"而闪一下白色横条。
     */
    private void showStatusBarAfterSplash() {
        if (hideMainStatus()) {
            hideStatusBarForSplash();
            return;
        }
        try {
            boolean lightBg = nativeOrWebLight();
            if (android.os.Build.VERSION.SDK_INT >= 30) {
                android.view.WindowInsetsController c = getWindow().getInsetsController();
                if (c != null) {
                    c.show(android.view.WindowInsets.Type.statusBars());
                }
            } else {
                android.view.View d = getWindow().getDecorView();
                d.setSystemUiVisibility(d.getSystemUiVisibility()
                        & ~android.view.View.SYSTEM_UI_FLAG_FULLSCREEN);
            }
            applyStatusBarIconTint(lightBg);
        } catch (Throwable ignore) { }
    }

    /**
     * 顶部/左右安全区：让内容伸到全屏，但**文字不被摄像头、挖孔、刘海压住**。
     *
     * <h3>为什么第一版没生效（2026-10-17 用户截图）</h3>
     * 第一版只读 `getDisplayCutout().getSafeInsetTop()`，但：
     * <ol>
     *   <li>本机是**居中挖孔**，很多 ROM 给的 cutout 安全区是 0，光靠它拿不到高度；</li>
     *   <li>调用时机在 `applyWindowChrome()` 里，那时 insets 往往还没下发，
     *       `getRootWindowInsets()` 直接返回 null，整段被 return 掉。</li>
     * </ol>
     * 于是全屏后 DSH 页面顶栏一路顶到屏幕最上沿，被摄像头压住。
     *
     * <h3>现在的取法</h3>
     * 取 **状态栏高度** 与 **挖孔安全区** 的**较大值**作为上内边距：
     * 居中挖孔的机器上状态栏高度就是那条摄像头带的高度，这样一定能让开。
     * 左右取挖孔安全区（横屏时才有意义）。
     *
     * <p>`setClipToPadding(false)` 是必须的：只补 padding 不开这个，
     * 滚动区域的子 View 会被裁在这块 padding 里面，DSH 的滚动列表顶部会被切掉一截。
     */
    private void applyCutoutInsets(android.view.View decor) {
        try {
            int top = 0, left = 0, right = 0;
            // ① 状态栏高度（任何机型都有）
            try {
                int id = decor.getResources().getIdentifier("status_bar_height", "dimen", "android");
                if (id > 0) top = decor.getResources().getDimensionPixelSize(id);
            } catch (Throwable ignore) { }
            /*
             * ①b 兜底：状态栏高度资源在部分 ROM 上取不到（实测返回 0）。
             *
             * 取不到时**必须**还有一条路，否则「工具条压在状态栏底下」那个 bug
             * 在这些机器上就修不好 —— 而这正是最容易出问题的场景（失败页要点按钮）。
             * 顺序：WindowInsets 的系统栏内缩 → 24dp 的保守值（多数手机状态栏都在这附近）。
             */
            if (top <= 0 && android.os.Build.VERSION.SDK_INT >= 23) {
                try {
                    android.view.WindowInsets ins = decor.getRootWindowInsets();
                    if (ins != null && ins.getSystemWindowInsetTop() > 0) {
                        top = ins.getSystemWindowInsetTop();
                    }
                } catch (Throwable ignore) { }
            }
            if (top <= 0) {
                top = Math.round(24 * decor.getResources().getDisplayMetrics().density);
            }
            // ② 挖孔/刘海安全区（有就取更大的那个）
            if (android.os.Build.VERSION.SDK_INT >= 28) {
                android.view.WindowInsets ins = decor.getRootWindowInsets();
                if (ins != null && ins.getDisplayCutout() != null) {
                    android.view.DisplayCutout dc = ins.getDisplayCutout();
                    top = Math.max(top, dc.getSafeInsetTop());
                    left = Math.max(left, dc.getSafeInsetLeft());
                    right = Math.max(right, dc.getSafeInsetRight());
                }
            }
            if (top <= 0 && left <= 0 && right <= 0) return;
            if (contentRoot != null) {
                boolean landscape = decor.getWidth() > decor.getHeight();
                android.view.WindowInsets current = decor.getRootWindowInsets();
                if (android.os.Build.VERSION.SDK_INT >= 30 && current != null) {
                    android.graphics.Insets safe = current.getInsetsIgnoringVisibility(
                            android.view.WindowInsets.Type.statusBars() | android.view.WindowInsets.Type.displayCutout());
                    insTop = safe.top;
                    insLeft = Math.max(insLeft,safe.left);
                    insRight = Math.max(insRight,safe.right);
                } else {
                    insTop = landscape ? insTop : Math.max(insTop,top);
                    insLeft = Math.max(insLeft,left);
                    insRight = Math.max(insRight,right);
                }
                applyContentPadding();
                contentRoot.setClipToPadding(false);
                contentRoot.setClipChildren(false);
                if (LOG_SHELL) android.util.Log.i("DSH_SPLASH",
                        "原生顶部安全区已生效: insTop=" + insTop + " (statusBar=" + top + ")");
            }
        } catch (Throwable ignore) { }
    }

    /** dsh web 打印出来的带 token 的 URL（解析到之后 WebView 直接加载它）。 */
    private volatile String dshUrl;
    /** proot 的库搜索目录与临时目录（prepareLibs 里设置）。 */
    private String libPath;
    private String tmpPath;
    /** 沙箱内的报告文件（logcat 在 OriginOS 上不可靠）。 */
    private File reportFile;
    /** proot 的 loader 路径（必须通过 PROOT_LOADER 指定，见 prepareLibs 注释）。 */
    private String loaderPath;
    private String loader32Path;

    // ── 初始化（首次运行）的健壮性相关 ─────────────────────────

    /**
     * 防重入：同一个进程里只允许跑一个初始化线程。
     *
     * 之前没有这个保护，用户在中途切后台再回来（或旋转屏幕导致 Activity 重建）
     * 会再起一个 runAllTests，两个线程同时解压 rootfs / 装 npm —— 互相踩踏。
     */
    private static final java.util.concurrent.atomic.AtomicBoolean sProvisioning =
            new java.util.concurrent.atomic.AtomicBoolean(false);

    /** 当前步骤名（给状态栏的耗时提示用）。 */
    private volatile String sCurrentStep = "准备中";
    /** 最近一次真正有输出的时刻，给"卡死判定"用。 */
    private volatile long sLastOutputAt = System.currentTimeMillis();
    /** 最近一次失败的人话原因（设置对话框里会展示）。 */
    private volatile String sLastFailure = null;
    /** 系统 WebView 的 Chrome 版本（用于诊断"老 WebView 跑不了"）。 */
    private volatile String webViewVersion = "?";

    /*
     * 对照实验用的"模拟老 WebView"删除器，**正式构建必须留空**。
     *
     * 留空时 onPageStarted 只注入 webview-shim.js（兼容垫片）；
     * 调试时把它填成删除 AbortSignal.any / structuredClone 之类的语句，
     * 就能在最新版 WebView 上复现老机器的问题（见 0.1.9 的平板排查）。
     */
    private static final String SIMULATE_OLD_WEBVIEW = "";

    /**
     * 开发用的"假装 WebView 太旧"开关，**正式构建必须为 false**。
     *
     * <p>为 true 时 {@link #webViewTooOld()} 恒为真 —— 这样在最新版 WebView 上
     * 也能把「WebView 太旧」面板走一遍（配合调试桥
     * {@code DshAndroid.pluginBootFailed("test")} 触发那条分支），
     * 不用真去找一台 Chrome 6x 的老手机。
     */
    private static final boolean FORCE_WEBVIEW_TOO_OLD = false;

    /** 短命令的默认超时。 */
    private static final long EXEC_TIMEOUT_MS = 120_000L;
    private static final long EXEC_IDLE_MS = 120_000L;
    /** 流式命令保留的最后若干行（失败时展示给用户）。 */
    private static final int EXEC_TAIL_MAX = 40;

    /*
     * 启动耗时打点。
     *
     * 为什么要在 App 里打点，而不是在外面掐表：这台机器上"进程到底是不是
     * 新起的"很难从外面判断（前台服务 + 厂商保活会让测量对象飘），
     * 从外面量出来的数字自相矛盾过。类加载时记 t0，每过一个阶段打一行，
     * 这样"慢在哪一段"是一手的、不依赖任何外部假设。
     *
     * 读法：adb logcat -d | grep START_TIMING
     */
    private static final long T0 = System.currentTimeMillis();

    /**
     * 报告文件的静态引用。
     *
     * mark() 是静态的（要在类加载后就可用），而 reportFile 是实例字段，
     * 所以另存一份静态引用。**打点必须落到文件里** ——
     * OriginOS 会把 logcat 缓冲清掉（实测整个 buffer 只剩 116 行、我们自己的
     * 一行都不剩），只写 logcat 的测量结果完全不可信。
     */
    private static volatile File sReportFile;

    private static void mark(String what) {
        String line = "TIMING +" + (System.currentTimeMillis() - T0) + "ms  " + what;
        Log.i(TAG, "START_TIMING " + line);
        File f = sReportFile;
        if (f != null) {
            try {
                java.io.FileOutputStream os = new java.io.FileOutputStream(f, true);
                try {
                    os.write(("  ⏱ " + line + "\n").getBytes("UTF-8"));
                } finally {
                    os.close();
                }
            } catch (Throwable ignore) { }
        }
    }
    /*
     * 留空即正常使用（曾临时指向不可达地址以验证失败诊断链路）。
     */
    private static final String TEMP_BROKEN_REGISTRY = null;

    private final java.util.ArrayDeque<String> sExecTail = new java.util.ArrayDeque<>();
    /** 供失败提示使用：把 tail 拼成文本。 */
    private String execTailText() {
        synchronized (sExecTail) {
            if (sExecTail.isEmpty()) return "    (没有任何输出)";
            StringBuilder sb = new StringBuilder();
            for (String l : sExecTail) sb.append("    | ").append(l).append('\n');
            return sb.toString();
        }
    }
    /** 命令输出里像报错的行（用于实时提示）。 */
    private static boolean looksLikeErrorLine(String line) {
        String s = line.toLowerCase();
        return s.contains("npm err") || s.contains("error") || s.contains("eacces")
            || s.contains("enoent") || s.contains("enospc") || s.contains("eaddrinuse")
            || s.contains("cannot") || s.contains("exception") || s.contains("failed")
            || s.contains("killed") || s.contains("out of memory") || s.contains("segmentation");
    }
    /** 容器内 npm install：官方自己都说可能 5-15 分钟，给足但必须有上限。 */
    private static final long NPM_TIMEOUT_MS = 25 * 60_000L;
    private static final long NPM_IDLE_MS = 5 * 60_000L;
    /** 下载：单次最长 15 分钟；连续 60 秒没有任何字节就判定停滞。 */
    private static final long DOWNLOAD_TIMEOUT_MS = 15 * 60_000L;
    private static final long DOWNLOAD_STALL_MS = 60_000L;
    /** 长时间命令的心跳间隔。 */
    private static final long HEARTBEAT_MS = 15_000L;

    /** 耗时秒数 → "3分12秒" / "42秒"。 */
    private static String fmtDuration(long ms) {
        long s = ms / 1000;
        return s < 60 ? (s + "秒") : (s / 60 + "分" + (s % 60) + "秒");
    }

    /**
     * 只往报告与界面追加一行，**不碰 StringBuilder**。
     *
     * 心跳是看门狗线程发的，而 StringBuilder 不是线程安全的，
     * 所以在别的线程里只能走这个（progress() 会写 sb，仅供初始化主线程用）。
     */
    private void liveProgress(String line) {
        appendReport(line);
        final String l = line;
        runOnUiThread(() -> output.append(l));
    }

    /**
     * 系统 WebView 的版本号（形如 {@code 130.0.6723.103}）。
     *
     * <p>用它换掉"凭印象猜"：不少样式事故的根因就是 WebView 太老
     * （例如 `:has()` 要 Chrome 105+、`dvh` 要 108+），
     * 屏幕上只会表现为"样式全乱"，不会报任何错。
     */
    private String webViewVersion() {
        try {
            String ua = android.webkit.WebSettings.getDefaultUserAgent(this);
            int i = ua.indexOf("Chrome/");
            if (i >= 0) {
                int end = ua.indexOf(' ', i);
                String full = end > 0 ? ua.substring(i + 7, end) : ua.substring(i + 7);
                String major = full.split("\\.")[0];
                Log.i("DSH_FPS", "webview " + full);
                return full + "（主版本 " + major + "）";
            }
            Log.i("DSH_FPS", "webview ua " + ua);
            return ua;
        } catch (Throwable t) {
            return "?";
        }
    }

    /** 当前窗口上有没有挂 {@code KEEP_SCREEN_ON}（只由 {@link #setKeepAwake} 改）。 */
    private boolean keepAwake;
    private boolean resumedForDisplay;
    private boolean bootAwake = true;
    private static final String HIDE_STATUS = "hide_main_status_bar";
    private static final String KEEP_SCREEN = "keep_main_screen_on";

    private boolean hideMainStatus() {
        return getSharedPreferences(DshService.PREFS, MODE_PRIVATE).getBoolean(HIDE_STATUS, false);
    }

    private void updateAwake() {
        android.os.PowerManager power = (android.os.PowerManager) getSystemService(POWER_SERVICE);
        setKeepAwake(resumedForDisplay && power != null && power.isInteractive()
                && (bootAwake || getSharedPreferences(DshService.PREFS, MODE_PRIVATE)
                        .getBoolean(KEEP_SCREEN, false)));
    }

    private void addPreferenceSwitch(LinearLayout group, String key, String label,
            String hint, Runnable changed) {
        android.content.SharedPreferences prefs = getSharedPreferences(DshService.PREFS, MODE_PRIVATE);
        android.widget.Switch toggle = new android.widget.Switch(this);
        toggle.setText(label);
        Ui.styleSwitch(toggle);
        toggle.setChecked(prefs.getBoolean(key, false));
        toggle.setOnCheckedChangeListener((view, next) -> {
            prefs.edit().putBoolean(key, next).apply();
            if (changed != null) changed.run();
        });
        if (InnerSettings.modern(this) && (HIDE_STATUS.equals(key) || KEEP_SCREEN.equals(key))) {
            toggle.setText(null);
            InnerSettings.row(group,HIDE_STATUS.equals(key)?"📱":"◐",InnerSettings.blue(),
                    label,null,toggle,v -> InnerSettings.explain(this,label,hint));
        } else {
            group.addView(toggle);
            group.addView(Ui.hint(this,hint));
        }
    }

    /**
     * 息屏广播 —— 用户一按电源键就放手。
     *
     * <p>为什么必须有这一条（2026-11-05 用户第 4 次反馈"息屏后再也亮不起来"）：
     * 只要窗口上还挂着 {@code FLAG_KEEP_SCREEN_ON}，WindowManager 就会替本 App
     * 一直持有 {@code displayId:0} 的 screen-bright 唤醒锁。用户按电源键时
     * "系统要睡"与"窗口要亮"互相对拉，真机上就出现"屏幕黑了、状态机没回来、
     * 只能长按重启"（此时音频和语音助手都正常，说明系统没死）。
     *
     * <p>所以：无论此刻是不是在跑长任务，**电源键永远优先**。
     */
    private final BroadcastReceiver screenOffReceiver = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            if (intent == null) return;
            String act = intent.getAction();
            if (Intent.ACTION_SCREEN_OFF.equals(act)) {
                if (webView != null) webView.setKeepScreenOn(false);
                Log.i(TAG, "收到屏灭广播 → 放开 KEEP_SCREEN_ON");
                setKeepAwake(false);
            } else if (android.os.PowerManager.ACTION_POWER_SAVE_MODE_CHANGED.equals(act)) {
                boolean ps = HighFps.isPowerSave(MainActivity.this);
                Log.i(TAG, "低电量模式切换 → " + ps);
                HighFps.request(MainActivity.this, HighFps.WANT_Hz);
                syncLowPowerToWeb();
            }
        }
    };

    /** 把系统低电量模式同步给 WebView（触发前端 CSS/定时/去抖降载）。 */
    private void syncLowPowerToWeb() {
        if (webView == null) return;
        final boolean ps = HighFps.isPowerSave(this);
        runOnUiThread(() -> {
            try {
                if (webView != null) {
                    webView.evaluateJavascript(
                            "window.__dshSetLowPower&&window.__dshSetLowPower(" + ps + ")", null);
                }
            } catch (Throwable ignore) { }
        });
    }

    /**
     * 唯一一处开关窗口常亮的地方。
     *
     * <p>幂等：状态没变就一个窗口标志都不碰。这一点很要紧 ——
     * 反复 {@code addFlags} 会让 WindowManager 反复重算
     * {@code screen-bright} 唤醒锁（用户日志里那些 ACQ→REL 只隔 6ms 的记录），
     * 那正是把显示电源状态机拖垮的诱因。
     *
     * <p>三个必关的时机：① 服务就绪（{@link #onServerReady}）；
     * ② 退到后台（{@link #onPause}）；③ 收到 {@code ACTION_SCREEN_OFF}。
     */
    private void setKeepAwake(boolean on) {
        if (on == keepAwake) return;
        keepAwake = on;
        try {
            if (on) {
                getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
            } else {
                getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
            }
            Log.i(TAG, "KEEP_SCREEN_ON → " + on);
        } catch (Throwable t) {
            Log.w(TAG, "切换常亮标志失败", t);
        }
    }

    /** 延迟异步加载的兜底手机端补丁（不阻塞 onCreate 主线程读取 250KB asset）。 */
    private volatile String mobilePatchCached;

    /**
     * 在 onCreate 最早期（WebView 尚未初始化前）异步抢跑前台服务，
     * 把 proot + node 冷启动与 Chromium WebView 初始化完全并行重叠，节省约 0.5–1.0 秒。
     * 严格前提：容器已就绪、未手动停止、已选过地区、且不需要升级/补齐内核。
     */
    private void prestartDshServiceIfReady() {
        Thread t = new Thread(() -> {
            try {
                Surface.emitAndFlush(MainActivity.this, "app", "App 启动");
                if (mobilePatchCached == null) {
                    mobilePatchCached = readAssetText("dsh-mobile.js");
                }
                if (!DshService.isCreated() && !DshService.isAlive()
                        && !DshService.isUserStopped(MainActivity.this)
                        && !RuntimeRegistry.shouldPromptSelectorOnForegroundLaunch(MainActivity.this)
                        && Region.get(MainActivity.this) != null
                        && isContainerReady() && stampValid()
                        && !KernelUpgrade.bundledNewer(MainActivity.this)
                        && KernelUpgrade.missingNestedPackages(MainActivity.this).isEmpty()) {
                    DshService.markStartNeeded();
                    Intent it = new Intent(MainActivity.this, DshService.class);
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                        startForegroundService(it);
                    } else {
                        startService(it);
                    }
                    Log.i(TAG, "⚡ 并行抢跑：已在 WebView 初始化前启动 DshService");
                }
                IconSwitcher.reconcile(MainActivity.this);
            } catch (Throwable ignore) { }
        }, "dsh-prestart");
        t.setPriority(Thread.MAX_PRIORITY - 1);
        t.setDaemon(true);
        t.start();
    }

    public static final String EXTRA_VOICE_CMD = "tdsh_voice_cmd";
    private static volatile String sPendingVoiceCmd = null;
    private static volatile MainActivity sLiveActivity = null;

    /**
     * 从悬浮球 / 原子岛底部气泡派发指令到 DSH WebView。
     * 全程静默在后台投递，绝不把用户从当前应用拽回 Tdsh 主界面。
     */
    public static void dispatchVoiceCommand(Context ctx, String text) {
        if (ctx == null || text == null) return;
        final String clean = text.trim();
        if (clean.isEmpty()) return;
        sPendingVoiceCmd = clean;

        final MainActivity act = sLiveActivity;
        if (act != null && !act.isFinishing()) {
            act.runOnUiThread(() -> {
                if (!act.tryFlushPendingVoiceCmd(0)) {
                    android.widget.Toast.makeText(ctx.getApplicationContext(),
                            "🎙 已暂存指令，稍后返回 " + BuildConfig.APP_BRAND + " 自动发送",
                            android.widget.Toast.LENGTH_SHORT).show();
                }
            });
            return;
        }
        android.widget.Toast.makeText(ctx.getApplicationContext(),
                "🎙 已暂存指令，打开 " + BuildConfig.APP_BRAND + " 后自动发送",
                android.widget.Toast.LENGTH_SHORT).show();
    }

    /** 尝试将暂存的语音指令投递到当前 DSH 页面；若编辑器尚未挂载则延迟重试。 */
    private boolean tryFlushPendingVoiceCmd(final int attempt) {
        final String cmd = sPendingVoiceCmd;
        if (cmd == null || cmd.isEmpty()) return false;
        if (webView == null || !isDshAppUrl(webView.getUrl())) return false;
        try {
            String jsText = org.json.JSONObject.quote(cmd);
            String js = "(function(){if(typeof window.__dshVoiceCommand==='function'){"
                    + "return window.__dshVoiceCommand(" + jsText + ", true);"
                    + "}return 'NO_HOOK';})()";
            webView.evaluateJavascript(js, val -> {
                if (val != null && val.contains("OK")) {
                    if (cmd.equals(sPendingVoiceCmd)) sPendingVoiceCmd = null;
                    android.widget.Toast.makeText(getApplicationContext(),
                            "🎙 已命令 DSH：" + (cmd.length() > 22 ? cmd.substring(0, 22) + "…" : cmd),
                            android.widget.Toast.LENGTH_SHORT).show();
                } else if (attempt < 8 && cmd.equals(sPendingVoiceCmd)) {
                    uiHandler.postDelayed(() -> tryFlushPendingVoiceCmd(attempt + 1), 650L);
                }
            });
            return true;
        } catch (Throwable t) {
            Log.w(TAG, "投递语音指令失败", t);
            return false;
        }
    }

    /**
     * Tdsh—su 专属：即使随包插件 dsh-mobile-ui@1.0.2 已经加载并跳过 dsh-mobile.js，
     * 仍确保 window.__dshVoiceCommand 始终就绪，使悬浮球/原子岛语音指令 100% 可投递到输入框。
     */
    private void injectSuVoiceAndThinkingHooks(WebView view) {
        if (view == null) return;
        final String js = "(function(){"
                + "if(window.__dshSuVoiceHookV2)return;"
                + "window.__dshSuVoiceHookV2=true;"
                + "window.__dshVoiceCommand=function(text,autoSend){"
                + "try{"
                + "var msg=String(text||'').trim();if(!msg)return 'EMPTY';"
                + "var editors=document.querySelectorAll('[contenteditable=\"true\"],textarea');"
                + "var target=null;"
                + "for(var i=editors.length-1;i>=0;i--){"
                + "var el=editors[i];var r=el.getBoundingClientRect();"
                + "if(r.width>40&&r.height>16){target=el;break;}"
                + "}"
                + "if(!target)return 'NO_EDITOR';"
                + "window.__dshAllowVoiceFocusUntil=Date.now()+2500;"
                + "try{target.dispatchEvent(new PointerEvent('pointerdown',{bubbles:true}));}catch(e){}"
                + "try{target.dispatchEvent(new MouseEvent('mousedown',{bubbles:true}));}catch(e){}"
                + "target.focus();"
                + "if(target.tagName==='TEXTAREA'||target.tagName==='INPUT'){"
                + "var d=Object.getOwnPropertyDescriptor(window.HTMLTextAreaElement.prototype,'value');"
                + "if(d&&d.set)d.set.call(target,msg);else target.value=msg;"
                + "target.dispatchEvent(new Event('input',{bubbles:true}));"
                + "}else{"
                + "try{var s=window.getSelection();var rg=document.createRange();rg.selectNodeContents(target);s.removeAllRanges();s.addRange(rg);}catch(e){}"
                + "var ok=false;try{ok=document.execCommand('insertText',false,msg);}catch(e){}"
                + "if(!ok){target.textContent=msg;target.dispatchEvent(new InputEvent('input',{bubbles:true,inputType:'insertText',data:msg}));}"
                + "}"
                + "if(autoSend!==false){setTimeout(function(){try{"
                + "var sc=target,btn=null;"
                + "var sel='button[type=\"submit\"],button[aria-label*=\"发送\"],button[aria-label*=\"Send\"],button[title*=\"发送\"],button[title*=\"Send\"]';"
                + "for(var k=0;k<8&&sc;k++){if(sc.querySelector){var cs=sc.querySelectorAll(sel);"
                + "for(var c=cs.length-1;c>=0;c--){var b=cs[c],br=b.getBoundingClientRect();"
                + "if(br.width>12&&br.height>12&&!b.disabled){btn=b;break;}}if(btn)break;}sc=sc.parentElement;}"
                + "if(btn){btn.click();}else{"
                + "target.dispatchEvent(new KeyboardEvent('keydown',{key:'Enter',code:'Enter',keyCode:13,which:13,bubbles:true,cancelable:true}));"
                + "}"
                + "}catch(e){}},180);}"
                + "return 'OK';"
                + "}catch(e){return 'ERR:'+e;}"
                + "};"
                + "if(!window.__dshSuImeFixV1){"
                + "window.__dshSuImeFixV1=true;"
                + "var __suImeWatch=0;"
                + "function __suSetEditorsNoIme(lock){"
                + "var eds=document.querySelectorAll('[contenteditable=\"true\"]');"
                + "for(var i=0;i<eds.length;i++){"
                + "if(lock){eds[i].setAttribute('inputmode','none');eds[i].setAttribute('data-su-imelock','1');}"
                + "else if(eds[i].getAttribute('data-su-imelock')==='1'){eds[i].removeAttribute('inputmode');eds[i].removeAttribute('data-su-imelock');}"
                + "}"
                + "}"
                + "function __suIsSendBtn(b){"
                + "if(!b)return false;"
                + "if(b.type==='submit')return true;"
                + "var l=((b.getAttribute('aria-label')||'')+' '+(b.getAttribute('title')||'')).toLowerCase();"
                + "return /发送|send|停止|stop|暂停|pause/.test(l);"
                + "}"
                + "function __suIsComposerAction(el){"
                + "if(!el||!el.closest)return false;"
                + "if(el.closest('[contenteditable=\"true\"],textarea,input'))return false;"
                + "if(el.closest('[role=\"menu\"],[role=\"listbox\"],[role=\"menuitem\"],[data-radix-popper-content-wrapper],[data-floating-ui-portal]'))return true;"
                + "var btn=el.closest('button,[role=\"button\"]');"
                + "if(!btn||__suIsSendBtn(btn))return false;"
                + "var lb=((btn.getAttribute('aria-label')||'')+' '+(btn.getAttribute('title')||'')+' '+(btn.textContent||'')).trim();"
                + "if(/添加|附件|文件|图片|拍照|权限|模型|切换|命令|\\+/.test(lb))return true;"
                + "var p=btn.parentElement;"
                + "for(var k=0;k<6&&p;k++){"
                + "if(p.querySelector&&p.querySelector('[contenteditable=\"true\"],textarea')){return true;}"
                + "p=p.parentElement;"
                + "}"
                + "return false;"
                + "}"
                + "function __suSuppressNow(ms){"
                + "__suSetEditorsNoIme(true);"
                + "try{var ae=document.activeElement;if(ae&&(ae.isContentEditable||ae.tagName==='TEXTAREA'))ae.blur();}catch(e){}"
                + "try{if(window.DshAndroid&&DshAndroid.suppressSoftKeyboard)DshAndroid.suppressSoftKeyboard(ms||2500);}catch(e){}"
                + "if(__suImeWatch){clearInterval(__suImeWatch);__suImeWatch=0;}"
                + "var ticks=0;"
                + "__suImeWatch=setInterval(function(){"
                + "ticks++;"
                + "var menu=document.querySelector('[role=\"menu\"],[role=\"listbox\"],[data-radix-popper-content-wrapper],[data-floating-ui-portal]');"
                + "if(menu&&ticks<40){"
                + "__suSetEditorsNoIme(true);"
                + "try{if(window.DshAndroid&&DshAndroid.suppressSoftKeyboard)DshAndroid.suppressSoftKeyboard(1000);}catch(e){}"
                + "}else if(ticks>=4){"
                + "clearInterval(__suImeWatch);__suImeWatch=0;__suSetEditorsNoIme(false);"
                + "}"
                + "},250);"
                + "}"
                + "function __suOnDown(ev){"
                + "var t=ev.target;"
                + "if(!t||!t.closest)return;"
                + "if(t.closest('[contenteditable=\"true\"],textarea,input')){"
                + "if(__suImeWatch){clearInterval(__suImeWatch);__suImeWatch=0;}"
                + "__suSetEditorsNoIme(false);"
                + "try{if(window.DshAndroid&&DshAndroid.allowSoftKeyboard)DshAndroid.allowSoftKeyboard();}catch(e){}"
                + "return;"
                + "}"
                + "if(__suIsComposerAction(t)){__suSuppressNow(2500);}"
                + "}"
                + "document.addEventListener('pointerdown',__suOnDown,true);"
                + "document.addEventListener('touchstart',__suOnDown,true);"
                + "document.addEventListener('mousedown',__suOnDown,true);"
                + "document.addEventListener('click',function(ev){if(__suIsComposerAction(ev.target))__suSuppressNow(2200);},true);"
                + "}"
                + "})();";
        try {
            view.evaluateJavascript(js, null);
        } catch (Throwable ignore) { }
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);        // 跟随 DSH 主题：必须在建任何 View 之前设定，
        // 否则会拿到上一个页面留下的颜色。
        sLiveActivity = this;
        try {
            String vc = getIntent() != null ? getIntent().getStringExtra(EXTRA_VOICE_CMD) : null;
            if (vc != null && !vc.trim().isEmpty()) sPendingVoiceCmd = vc.trim();
        } catch (Throwable ignore) { }
        bootT0 = android.os.SystemClock.uptimeMillis();
        Ui.applyTheme(this);
        Ui.applySystemBars(this);
        // 立刻并行抢跑 DshService + Surface + 异步读取 250KB 兜底脚本，与 Chromium WebView 初始化重叠
        prestartDshServiceIfReady();

        /*
         * 长任务（下载 rootfs / npm install）期间保持屏幕常亮。
         * 这是应用级窗口标志，不修改设备的任何系统设置。
         *
         * ⚠️ 2026-11-05 修「息屏后再也亮不起来」（用户第 4 次反馈，附完整 dumpsys）：
         * 原来这一行是**无条件加上去、全生命周期没人清**。整机唯一一个 KEEP_SCREEN_ON
         * 就挂在本窗口上，系统于是替这个 App 一直持有 displayId:0 的 screen-bright 唤醒锁；
         * 按电源键息屏时"系统要睡"和"窗口要求亮"两套状态互相拉扯，
         * `dumpsys power` 里能看到 ACQ→REL 只隔 6~7ms、全量 1173 条，
         * 最后屏幕黑着但状态机没回来 —— 只能长按电源重启（此时音频/语音助手都正常，
         * 所以不是死机，是显示电源状态机卡住）。
         *
         * 现在改成本类的 {@link #setKeepAwake} 统一管：**只在启动/修复这类长任务期间开**，
         * 就绪、退后台、以及**用户一按电源键（ACTION_SCREEN_OFF）立刻放掉**。
         * 宁可长任务期间屏幕自己睡，也绝不跟系统的息屏打架。
         */
        // onResume 时再申请常亮，避免后台创建窗口时持有标志。
        /*
         * 息屏广播：用户按下电源键的那一刻，把常亮标志立刻撤掉。
         *
         * 这是"永不跟系统抢屏"的硬保险 —— 即使某天有人又在别处加了常亮，
         * 只要按下电源键，这里一定先放手。注册在 onCreate、注销在 onDestroy。
         */
        try {
            IntentFilter sf = new IntentFilter(Intent.ACTION_SCREEN_OFF);
            sf.addAction(android.os.PowerManager.ACTION_POWER_SAVE_MODE_CHANGED);
            registerReceiver(screenOffReceiver, sf);
        } catch (Throwable t) {
            Log.w(TAG, "注册系统电源广播失败", t);
        }

        /*
         * 高刷（2026-10-27 用户要 120 帧）。
         *
         * 屏幕是 120Hz，但窗口不声明就要不到 —— WebView 的 rAF 会稳定在 60fps。
         * 这里只探一次屏幕能力，真正的"要 120"在 setContentView 之后（见下面），
         * 因为窗口属性在 setContentView 时会被重建一遍。
         */
        HighFps.init(this);

        /*
         * 开屏期间的窗口外观 —— 目的是**消掉用户看到的"顶部色差"**。
         *
         * 那一条色差来自**系统状态栏**：主题是 Theme.DeviceDefault.NoActionBar，
         * 状态栏默认是深灰，而开屏底色是 #0B0E10，两者贴着就看出明显一条。
         *
         * 处理办法（保守且安全）：
         *   · 状态栏与导航栏都染成开屏底色 → 与开屏无缝；
         *   · 顶部那条栏自身也改成开屏底色（它原本是 #1F2430，也是个色差源）；
         *   · 不隐藏系统栏、不改成边到边布局 —— 本项目其它页面的布局依赖
         *     "窗口不覆盖系统栏"，动那个会牵动一堆页面，收益不值这个风险。
         * 开屏收起后由 restoreWindowChrome() 把状态栏交还给系统默认表现。
         */
        applyWindowChrome();

        // ── UI：顶部状态条（含设置按钮）+（日志 / DSH WebView）叠层 ──
        LinearLayout root = new LinearLayout(this);
        contentRoot = root;
        /*
         * 输入法避让（2026-10-18）。
         *
         * <h3>为什么原来不行</h3>
         * manifest 里写的是 adjustResize，但本类又调了
         * {@code setDecorFitsSystemWindows(false)} —— 两者互相抵消：
         * 关掉之后系统不再自动缩窗口，而代码里没有任何人读
         * IME 的 insets。于是键盘弹起时输入框原地不动、被盖住。
         *
         * <h3>为什么补在 contentRoot 上</h3>
         * contentRoot 是「工具条 + WebView」那一层，补它的
         * bottom padding 就等于把整块内容压短，WebView 重排后
         * 输入框自然贴到键盘上沿。不碰 WebView 自身的布局。
         */
        decorPostInsets();
        root.setOrientation(LinearLayout.VERTICAL);

        final boolean initLight = Ui.isLight();
        panelLight = initLight;
        final int initBg = initLight ? SPLASH_BG_LIGHT : SPLASH_BG_DARK;
        root.setBackgroundColor(initBg);
        applyStatusBarIconTint(initLight);
        LinearLayout bar = InitUi.newCard(this, initBg, initLight);
        statusBar = new TextView(this);
        View initDot = InitUi.newDot(this, initLight);
        bar.addView(initDot, InitUi.dotLp(this));
        InitUi.styleStatus(statusBar, initDot, initLight);
        /*
         * 字色必须跟着主题走（2026-10-28 修）。
         *
         * 原来写死 `Color.WHITE`，而这一行的底色在浅色主题下是近白的开屏色
         * （bar.setBackgroundColor 会按主题取）—— 于是「Tdsh · 初始化中 4秒 · …」
         * 白字压白底，几乎看不见（真机截图确认）。深色主题下仍用白字。
         */
        statusBar.setTextColor(InitUi.ink(initLight));
        statusBar.setText(BuildConfig.APP_BRAND + " · 准备中…");
        statusBar.setSingleLine(true);
        statusBar.setEllipsize(android.text.TextUtils.TruncateAt.END);
        bar.addView(statusBar, new LinearLayout.LayoutParams(0,ViewGroup.LayoutParams.WRAP_CONTENT,1f));

        settingsButton = new TextView(this);
        settingsButton.setText("设置");
        InitUi.styleSettings(settingsButton, initBg, initLight);
        settingsButton.setOnClickListener(v -> showSettingsDialog());
        bar.addView(settingsButton, InitUi.pillLp(this));

        manualRestartBtn = new TextView(this);
        manualRestartBtn.setText("重启");
        InitUi.styleSettings(manualRestartBtn, initBg, initLight);
        manualRestartBtn.setOnClickListener(v -> manualRestartDsh());
        bar.addView(manualRestartBtn, InitUi.pillLp(this));

        /*
         * 「重试」：只在初始化失败时出现。
         *
         * 为什么必须有它：原来初始化一旦失败或卡死，界面就永久停在最后一句话上，
         * 用户唯一的出路是卸载重装（等于把 150MB 再下一遍）。
         * 短按 = 重跑（各步骤幂等，已完成的不重做）；长按 = 清空容器重来。
         */
        retryButton = new TextView(this);
        retryButton.setText("重试");
        InitUi.styleRetry(retryButton, initBg, initLight);
        retryButton.setVisibility(View.GONE);
        retryButton.setOnClickListener(v -> {
            // 用户是"出问题了才点重试"的，必须完整自检一次，不能拿上次的标记跳过
            sForceFullTest = true;
            startProvisioning("手动重试");
        });
        retryButton.setOnLongClickListener(v -> {
            /*
             * ⚠️ 这段文字 2026-10-28 才改对，别再写回"你的数据都不受影响"。
             *
             * 线上事故：有用户更新后历史全没了。会话住在
             * `<base>/rootfs/root/.dsh/sessions`，**就在被删的 rootfs 里面**，
             * 而这里原来写的是"你的文件、API Key、白名单都不受影响" ——
             * 真话但不完整，用户理解成"代价很小"，于是点了。
             */
            Panels.alert(this)
                    .setTitle("清空容器重新初始化？")
                    .setMessage("会删除已下载的 Linux 容器与 Node（约 150MB），然后重新下载。\n\n"
                            + "⚠️ 历史对话（含已归档）就存在容器里。\n"
                            + "清空之前会先自动备份一份到 " + Env.SHARED_DIR + "/backup/ ——\n"
                            + "备份成功：那份副本还在，可以拷回来；\n"
                            + "备份失败：删掉就没法恢复了（日志里会写明）。\n\n"
                            + "API Key、白名单、/sdcard 上的文件不受影响。")
                    .setPositiveButton("清空容器", (d, w) -> wipeContainerAndRetry())
                    .setNegativeButton("取消", null)
                    .show();
            return true;
        });
        bar.addView(retryButton, InitUi.pillLp(this));

        /*
         * 「修复」：初始化失败时的**第二条出路**（2026-10-28）。
         *
         * 起因：用户反馈"只有清空缓存 / 卸载重装才进得去" —— 而那条路会把
         * 会话、容器、插件全清掉。经验上最常见的坏法是**内核没装完/装坏了**
         * （npm 半路断网、升级中途被杀），这种只需要把内核重装一遍就好，
         * `/root` 里的会话一点不受影响。
         *
         * 所以失败页上给一条中间路线：
         *   · 「重试」 = 原地再跑一次（已完成步骤跳过）；
         *   · 「修复」 = 先重装内核，再自动重试；
         *   · 长按「重试」 = 清空容器（最后手段，仍然保留）。
         */
        /*
         * 「修复」按钮已删除（2026-11-10 用户要求："那个没什么用"）。
         *
         * 理由：内核缺模块现在由 onProvisionFailed → maybeAutoHealKernel 自动修
         * （旧内核 / 离线包 / 快照 / 只补缺的包），再让用户点一个"重装内核"按钮
         * 只会多一条十几分钟的 npm 路径；按钮点下去还常常因为慢网/后台被杀而失败，
         * 反而让人以为 App 坏了。失败页现在只剩「重试」（长按 = 清空容器）。
         */

        // 外层 barWrap = 与开屏同色的底 + 卡片外边距；topBar 指向它，原有的 alpha/GONE/padding 逻辑照旧作用于整条。
        LinearLayout barWrap = new LinearLayout(this);
        barWrap.setOrientation(LinearLayout.VERTICAL);
        barWrap.setBackgroundColor(initBg);
        barWrap.addView(bar, InitUi.cardLp(this));
        root.addView(barWrap, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        topBar = barWrap;
        barWrap.addOnLayoutChangeListener((v,l,t,r,b,ol,ot,or,ob) -> applyContentPadding());
        /*
         * ⚠️ 顶部那条「DSH 运行中 · 127.0.0.1:3080 … 设置」**默认必须隐藏**（2026-10-17）。
         *
         * 用户截图报「顶部多出一条运行中栏」。它是本类自己建的 bar（statusBar +
         * 设置按钮 + 重试按钮），原本只在启动期显示、就绪后由 hideTopBar() 收掉；
         * 但只要有任何一条路径没走到 hideTopBar（比如这次改的"页面加载完才揭幕"），
         * 它就永久留在屏幕最上方，把整个界面往下挤。
         *
         * 这里改成**建完就 GONE**：正常路径永远看不到它；
         * 只有启动失败时 dismissSplash() 内部会把它重新亮出来，
         * 保证「重试」按钮仍然点得到（这是原来那条失败恢复路径的硬要求）。
         */
        topBar.setVisibility(android.view.View.GONE);

        FrameLayout stack = new FrameLayout(this);
        root.addView(stack, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        ScrollView scroll = Ui.logViewport(this);
        outputScroll = scroll;
        output = new TextView(this);
        output.setTextIsSelectable(true);
        /*
         * 2026-11-27 重排初始化界面：
         * 1) 整页底色与 topBar/开屏统一使用 initBg（initLight = shouldUseLight()），
         *    修复此前"顶栏浅色、下面大黑底"的割裂观感；
         * 2) 把启动自检日志塞进居中圆角小框（190dp 可滚动），底部附「手动重启 / 终端 / 设置」。
         */
        InitLog.styleLog(output, initLight, InitUi.dim(initLight));
        initPanel = InitLog.buildCompactPanel(
                this, scroll, output, statusBar, retryButton,
                this::manualRestartDsh,
                () -> startActivity(new Intent(this, TerminalActivity.class)),
                this::showSettingsDialog,
                initBg, initLight);
        stack.addOnLayoutChangeListener((v,l,t,r,b,ol,ot,or,ob) -> applyContentPadding());
        stack.addView(initPanel, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        /*
         * 正式版开屏动画（见 {@link TdshSplashView}）。
         *
         * 放在 stack 的**最后一个孩子** = 盖在日志与 WebView 之上，
         * 但**不改动**原来那两个视图的可见性逻辑 —— 它只是一层"封皮"，
         * 就绪或失败时被收起（见 {@link #dismissSplash}）。
         *
         * ⚠️ 为什么必须保证"一定能被收起"：它盖住的正是启动日志与「重试」按钮。
         * 万一启动失败而它没被收起，用户会卡在一个永远转的动画上，
         * 比看到一屏报错还糟（这正是本 App 之前踩过的"插件把界面卡住"那类问题）。
         * 所以：失败路径、超时、以及用户点击，三条路都能收掉它。
         */
        if (CustomSplash.isHtmlActive(this)) {
            CustomSplashView csv = new CustomSplashView(this, true);
            csv.setSkipListener(() -> dismissSplash(true));
            csv.setLightTheme(shouldUseLight());
            splash = csv;
        } else {
            TdshSplashView tv = new TdshSplashView(this);
            tv.setOnClickListener(v -> dismissSplash(true));
            tv.setLightTheme(shouldUseLight());
            splash = tv;
        }
        splashShownAt = SystemClock.uptimeMillis();

        // DSH 的 Web UI 最终显示在这里。
        // proot 不隔离网络，所以容器里的 127.0.0.1:3080 就是手机的回环地址。
        // 仅调试构建开启 WebView 远程调试（供 PC 侧用 Chrome DevTools 协议检查/试验样式）
        /*
         * WebView 远程调试（2026-11-05 新增的**按需**开关）。
         *
         * 为什么要它：适配 DSH 0.2.2 这种前端大改的版本时，光看截图救不了 ——
         * 得能读页面里的真实 DOM、计算样式和 JS 报错（这次"鲸鱼按钮点不动"
         * 就是靠 CDP 查到 frame 上挂着 data-sidebar-collapsed、侧栏 visibility:hidden）。
         *
         * 为什么不做成"release 一律打开"：调试口只认 adb，但也算多开了一道门，
         * 对普通用户没有任何好处。所以改成**文件开关**：
         * 存在 /sdcard/.dsh-phone/debug-webview 才开，排查问题时 adb 一行就能打开。
         */
        try {
            if (isDebuggable() || new File("/sdcard/.dsh-phone/debug-webview").exists()) {
                WebView.setWebContentsDebuggingEnabled(true);
            }
        } catch (Throwable ignore) { }
        createMainWebView(stack);
        /*
         * ── 开屏秒显（快照）已撤掉 ──
         *
         * 2026-10-17 用户明确："别把动画删了"，并且给了更好的方案 ——
         * 把开屏动画做成**真全屏**、让它收尾时直接盖掉 DSH 自己的"Loading plugins…"转圈，
         * 这样既保留了动画，又不会有"等 11 秒"的空窗期。
         *
         * 快照那套和动画是抢同一块屏幕的两种方案，同时留着只会互相打架
         * （实测：快照要么被日志面板盖住，要么把动画藏掉），所以整段撤除。
         * captureSnapshot()/hideSnapshot() 仍保留为普通方法，但不再被调用。
         */

        /*
         * ── WebView 预热 ──
         *
         * 建好 WebView 只代表 Java 对象存在，**渲染进程还没起来**（要等第一次导航）。
         * 而 DSH 的 URL 要 7.6 秒后才拿得到，等于白白让渲染进程干等。
         *
         * 这里先灌一个空白页，把渲染进程提前拉起来；等服务就绪、真正 loadUrl 时，
         * 只差一次网络+解析，省掉渲染进程冷启动的那 0.5~1 秒。
         *
         * 必须用 loadDataWithBaseURL(null, ...) 而不是 loadUrl("about:blank")：
         * about:blank 会占住一次导航，个别 ROM 上还会让后面的真实 URL 排队。
         */
        try {
            android.app.ActivityManager memory = (android.app.ActivityManager) getSystemService(ACTIVITY_SERVICE);
            android.app.ActivityManager.MemoryInfo info = new android.app.ActivityManager.MemoryInfo();
            if (memory != null) memory.getMemoryInfo(info);
            if (memory != null && !memory.isLowRamDevice() && !info.lowMemory && sRendererRecreateCount == 0) {
                webView.loadDataWithBaseURL(null,
                    "<html><head><meta name=viewport content='width=device-width'>"
                  + "</head><body style='margin:0;background:transparent'></body></html>",
                    "text/html", "utf-8", null);
            }
        } catch (Throwable ignore) { }

        /*
         * ── 真·全屏开屏 ──
         *
         * 把整块界面（工具条 + stack）包进一个窗口级 FrameLayout，再在最上层盖开屏。
         * 这样开屏覆盖的是**整个窗口**，包括原来露在外面的顶部工具栏区域；
         * DSH 自己那层"Loading plugins…"也被它压在下面，收尾时直接露出画好的页面，
         * 中间不出现空白帧。
         */
        FrameLayout windowRoot = new FrameLayout(this);
        windowRoot.addView(root, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        if (splash != null) {
            windowRoot.addView(splash, new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        }
        setContentView(windowRoot);
        if (splash != null) uiHandler.postDelayed(splashTimeout,SPLASH_MAX_MS);
        else restoreWindowChrome();

        /*
         * ★ 现在才真正开口要 120Hz。
         *
         * 必须在 setContentView 之后：之前设的 preferredRefreshRate 会随着
         * 窗口属性重建被抹掉（真机踩过：写在 onCreate 开头，帧率纹丝不动）。
         * 之后每帧什么时候送显由窗口决定，CSS 动画再快也顶不过这个上限。
         */
        HighFps.request(this, HighFps.WANT_Hz);
        applyContentPadding();
        syncLowPowerToWeb();
        syncSafeTopToWeb();
        if (pendingNotifPerm) {
            pendingNotifPerm = false;
            dispatchNotifPermToWeb(isAppNotificationsEnabled() ? "granted" : "denied");
        }
        if (splash == null || splash.getVisibility() != View.VISIBLE) {
            showStatusBarAfterSplash();
        }

        /*
         * 【系统栏：为什么这里**不做**任何内边距处理（2026-10-05 实测后撤掉）】
         *
         * 一度以为"平板/横屏下内容会被系统栏压住"，于是加过两版代码：
         *   ① setOnApplyWindowInsetsListener + requestApplyInsets() —— 真机上监听器
         *      **一次都没被回调**（同一时刻 onConfigurationChanged 是正常触发的，
         *      所以不是日志/生命周期问题）；
         *   ② 改读系统尺寸资源 status_bar_height / navigation_bar_height ——
         *      getIdentifier 取不到（返回 0），而且没有明显收益。
         *
         * 撤回的真正理由是**实测事实**：`dumpsys window` 里我们的窗口是
         * `Frames: frame=[0,0][1080,2376]`（与屏幕同尺寸），而截图（_archive\release-033.png）
         * 显示状态栏与手势条都正常显示、界面内容完整。也就是说
         * **系统在 targetSdk 28 下已经把内容区排好了，不需要我们再加内边距**。
         *
         * 按项目规矩："没验证的推断不加进代码"——加一层算不准的 padding
         * 反而可能把本来正常的内容挤出去（那才是"修出新 bug"）。
         * 下面这条结论要留着，免得下次再走一遍：
         *   · 本项目**刻意不隐藏系统栏**（没有 SYSTEM_UI_FLAG_FULLSCREEN 一类调用）——
         *     用户要能随时用系统的返回/主页/任务键；
         *   · 真要处理刘海/挖孔，得用 displayCutout 且**必须先在目标机上验证**
         *     （本机 cutout 在顶部中间 Rect(510,0-570,90)），不要凭形状猜。
         */

        StringBuilder head = new StringBuilder();
        head.append("Tdsh — 容器自检\n");
        head.append("──────────────────────────\n");
        head.append("Android : ").append(Build.VERSION.RELEASE)
            .append(" (API ").append(Build.VERSION.SDK_INT).append(")\n");
        head.append("设备    : ").append(Build.MANUFACTURER).append(" ").append(Build.MODEL).append("\n");
        head.append("ABI     : ").append(Build.SUPPORTED_ABIS[0]).append("\n");
        /*
         * WebView 版本（2026-10-27 加）。
         *
         * 起因：iQOO Neo3 那台机器上设置页被挤成一条竖线 —— 根因是它的 WebView
         * 太老、不认 `:has()` 选择器。以后再遇到"某台机器样式全不对"，
         * 第一眼看这里就能判断是不是同一个原因，不用再猜。
         */
        head.append("WebView : ").append(webViewVersion()).append("\n");
        head.append("dataDir : ").append(getFilesDir().getAbsolutePath()).append("\n\n");
        head.append("检查中…\n");
        output.setText(head.toString());

        Log.i(TAG, "=== app start: API " + Build.VERSION.SDK_INT
                + " abi=" + Build.SUPPORTED_ABIS[0] + " ===");

        requestStoragePermissions();
        maybePromptApiKey();
        // IconSwitcher.reconcile 已移入 prestartDshServiceIfReady 异步执行，避免阻塞冷启动主线程
        askRegionIfNeeded("首次启动");
        mark("onCreate 结束（界面已可见）");
    }

    private boolean rendererBlocked;

    private void showRendererRecovery() {
        if (rendererBlocked || isFinishing() || isDestroyed()) return;
        rendererBlocked = true;
        stopHeartbeat();
        pageReveal = null;
        dismissSplash();
        bootAwake = false;
        updateAwake();
        Panels.alert(this).setTitle("页面暂时无法恢复")
                .setMessage("渲染进程已退出。可先释放一些内存，再重载页面。若服务也无响应，可重启 DSH，进行中的任务可能中断。")
                .setCancelable(false)
                .setPositiveButton("重载页面", (d, w) -> retryRenderer(false))
                .setNegativeButton("重启 DSH", (d, w) -> retryRenderer(true))
                .show();
    }

    private void retryRenderer(boolean restart) {
        sRendererRecreateCount = 0;
        sRendererRecreateFirstAt = 0L;
        if (restart) DshService.requestManualRestart(this);
        recreate();
    }

    private void createMainWebView(FrameLayout stack) {
        webView = new WebView(this) {
            @Override
            public boolean onCheckIsTextEditor() {
                if (android.os.SystemClock.uptimeMillis() < imeSuppressUntil) {
                    imeBlockedDuringSuppress = true;
                    return false;
                }
                return super.onCheckIsTextEditor();
            }

            @Override
            public android.view.inputmethod.InputConnection onCreateInputConnection(
                    android.view.inputmethod.EditorInfo outAttrs) {
                if (android.os.SystemClock.uptimeMillis() < imeSuppressUntil) {
                    imeBlockedDuringSuppress = true;
                    hideSoftKeyboardOnUi();
                    return null;
                }
                return super.onCreateInputConnection(outAttrs);
            }
        };
        // 窄屏适配补丁：由 prestart 线程异步加载，不阻塞 onCreate 主线程读取 250KB asset。
        final String webCompatShim = readAssetText("webview-shim.js");
        webView.setWebViewClient(new WebViewClient() {
            @Override
            public void onPageStarted(WebView view, String url, android.graphics.Bitmap favicon) {
                if (view != webView || !isDshAppUrl(url)) return;
                /*
                 * 兼容垫片必须在页面脚本之前执行。
                 *
                 * 原本想用 shouldInterceptRequest 改写主文档（最稳），实测不可行：
                 * DSH 的本地服务用 **HttpOnly Cookie** 鉴权
                 * （fetch('/', {credentials:'omit'}) → 401，带凭证 → 200），
                 * Java 侧复制一份请求拿不到那个 Cookie，主文档直接 401，
                 * 于是永远注入不进去。
                 *
                 * 退而用 onPageStarted：它在主框架导航提交时触发，
                 * 而 DSH 的 HTML 里内联脚本后面还有 /plugins 的**外链脚本**，
                 * 注入只要能赶在那些脚本之前就行。
                 * 是否真的够早由 SIMULATE_OLD_WEBVIEW 的对照实验来验证
                 * （先删掉 Iterator 再看插件是否报错）。
                 */
                /*
                 * ⚠️ 曾经这里的注入语句在改动中被写成只注入 SIMULATE_OLD_WEBVIEW，
                 * 把 webCompatShim 漏掉了 —— 垫片实际上从来没进过页面。
                 * 老 WebView 的 `Iterator is not defined` / `AbortSignal.any is not a function`
                 * 之所以还在报，就是因为它根本没被注入。
                 *
                 * 两个变量必须拼在一起注入：SIMULATE_OLD_WEBVIEW 只是对照实验用的删除器，
                 * 正式构建里它是空字符串，此时等价于"只注入垫片"。
                 */
                StringBuilder inject = new StringBuilder();
                if (SIMULATE_OLD_WEBVIEW != null) inject.append(SIMULATE_OLD_WEBVIEW);
                if (webCompatShim != null && !webCompatShim.isEmpty()) {
                    inject.append('\n').append(webCompatShim);
                }
                if (inject.length() > 0) {
                    view.evaluateJavascript(inject.toString(), null);
                }
            }

            @Override
            public void onPageFinished(WebView view, String url) {
                if (view != webView) return;
                mark("WebView 页面加载完成");
                /*
                 * ⚠️ 只有**真正的 DSH 页面**加载完才撤开屏快照。
                 *
                 * 踩过：为了预热渲染进程，onCreate 里先灌了一个空白 data: 页，
                 * 它加载完同样会触发 onPageFinished —— 于是快照在 0.2 秒就被撤掉，
                 * 用户 1.4 秒看到的还是"容器自检/检查中…"，秒显完全没起作用。
                 * 预热页的 url 是 null/data:，用 isDshAppUrl 一眼就能区分。
                 */
                if (isDshAppUrl(url)) hideSnapshot();
                // 真正的 DSH 页面画出来了 → 这次启动的"连续失败"清零（自愈阈值按连续算）
                if (isDshAppUrl(url)) {
                    webFailStreak = 0;
                    uiHandler.removeCallbacks(reloadRetry);
                }
                // 真正的 DSH 页面画出来了 → 打一行启动耗时汇总（0.4.9.19）
                if (isDshAppUrl(url)) reportBootTiming();
                /*
                 * 页面真的画出来了 → 立刻揭幕（比"等收尾动画自己走完"更早，
                 * 于是用户看到的是：动画收尾的同一瞬间，DSH 页面已经在后面了）。
                 * 见 pageReveal 与 onServerReady 里的交棒策略。
                 */
                if (isDshAppUrl(url)) {
                    final Runnable r = pageReveal;
                    pageReveal = null;
                    if (r != null) {
                        try { r.run(); } catch (Throwable ignore) { }
                    }
                }
                if (isDshAppUrl(url) && url != null && url.startsWith("http")) lastPageOkAt = System.currentTimeMillis();
                /*
                 * 只往**本机 DSH 页面**注入适配补丁。
                 * 万一有外部网页进了这个 WebView（历史上真发生过：页面里的链接
                 * 直接把整个界面顶掉了），补丁会去改它的排版，属于无谓的干扰。
                 *
                 * ★ 插件优先（2026-11-26）：同一份补丁现在也以 dsh-mobile-ui 插件的
                 * 形态随包安装，由 DSH 自己的客户端模块系统在启动图阶段加载。
                 * 插件已经跑过（__dshMobileUiActive）就**不再注入** —— 否则监听器会注册两遍、
                 * 点击被处理两次。插件没装/没加载时才走这条兜底注入。
                 */
                // 兜底重注一次幂等 webCompatShim：防止 0.3.0 认证 303 重定向（/?token=... -> ./）期间错过 onPageStarted 导致通知桥/剪贴板桥未挂载
                if (isDshAppUrl(url) && webCompatShim != null && !webCompatShim.isEmpty()) {
                    view.evaluateJavascript(webCompatShim, null);
                }
                String mp = mobilePatchCached;
                if (mp == null) {
                    mp = readAssetText("dsh-mobile.js");
                    mobilePatchCached = mp;
                }
                if (mp != null && isDshAppUrl(url)) {
                    view.evaluateJavascript(
                            "if(!window.__dshMobileUiActive){"
                                    + mp
                                    + "\n}", null);
                }
                if (Env.IS_SU && isDshAppUrl(url)) {
                    injectSuVoiceAndThinkingHooks(view);
                }
                if (isDshAppUrl(url)) {
                    syncLowPowerToWeb();
                    syncSafeTopToWeb();
                }
                if (isDshAppUrl(url) && sPendingVoiceCmd != null) {
                    uiHandler.postDelayed(() -> tryFlushPendingVoiceCmd(0), 500L);
                }
                reportWebViewVersion(view);
            }

            /**
             * 页面里的链接被点开时的拦路虎 —— 用户反馈"在 DSH 里点开网页就退不出去了"。
             *
             * <h3>原来为什么会困住</h3>
             * 没有实现这个方法时，DSH 聊天里的链接会在**同一个 WebView 里**把整个
             * 界面顶掉：DSH 的界面没了、注入的"分层返回"也没了（那是 DSH 页面里的
             * 函数），剩下的就是一个普通网页。用户没有地址栏、没有后退按钮，
             * 系统返回键也被当成"退出 App"，于是他只能从最近任务里划掉。
             *
             * <h3>现在的做法</h3>
             * 主框架只要想离开本机 DSH（127.0.0.1），就交给**系统浏览器**打开，
             * 本 WebView 原地不动 —— DSH 界面还在，返回键也就是正常返回。
             * 页面内部用的伪协议（blob: / data: / about:）不拦，否则会打断
             * DSH 自己的预览功能。
             */
            @Override
            public boolean shouldOverrideUrlLoading(WebView view,
                    android.webkit.WebResourceRequest request) {
                if (request == null) return false;
                return handleExternalNavigation(request.getUrl(), request.isForMainFrame());
            }

            /** API < 24 的老签名（本 App minSdk 24，留着是为了别在低版本上漏拦）。 */
            @SuppressWarnings("deprecation")
            @Override
            public boolean shouldOverrideUrlLoading(WebView view, String url) {
                return handleExternalNavigation(url == null ? null : android.net.Uri.parse(url), true);
            }

            /**
             * 老 WebView 的 JS **语法降级** —— 见 {@link JsCompat}。
             *
             * <p>背景：Chrome 88 的设备上，DSH 主 bundle 里的 class static block
             * （Chrome 94+）会让整个 bundle 解析失败，界面永远空白；垫片救不了语法。
             * 这里在**传输过程中**把那段语法换成等价的静态字段初始化 ——
             * 不修改容器里 DSH 的任何文件（和 patch.js 一样，只改"经过我们手里的字节"）。
             *
             * <p>只在需要时启用（{@link #jsCompatRewrite}），新机器上这个方法
             * 一行都不做，路径与以前完全一致。
             */
            @Override
            public android.webkit.WebResourceResponse shouldInterceptRequest(
                    WebView view, android.webkit.WebResourceRequest request) {
                return maybeServeRewrittenJs(request);
            }

            /**
             * 渲染进程被系统回收 —— 「用久了白屏」的第一大成因。
             *
             * <p>必须返回 {@code true}：返回 {@code false}（或不实现）时，
             * 系统的默认处理是**把整个 App 进程杀掉**。用户看到的就是"用着用着
             * App 自己没了"；而如果侥幸没被杀，这个 WebView 实例也已经废了 ——
             * 页面永远是白的，且重开 App 走的只是 onResume（Activity 没重建、
             * WebView 没换），于是"白屏、进不去"。
             *
             * <p>处理方式：把整个 Activity 重建一次（recreate），
             * 新 Activity 会 new 一个全新的 WebView，随后按正常启动流程加载页面。
             * 死的那个 WebView 不再碰（碰它没有任何意义）。
             */
            @Override
            public boolean onRenderProcessGone(WebView view,
                    android.webkit.RenderProcessGoneDetail detail) {
                if (view != webView) return true;
                boolean crashed = didCrashCompat(detail);
                Log.e(TAG, "WebView 渲染进程没了（didCrash=" + crashed + "）"
                        + " —— 该 WebView 实例已失效，重建界面");
                appendReport("  · 界面渲染进程被系统回收（"
                        + (crashed ? "崩溃" : "为回收内存") + "），正在重建界面…\n");

                long now = System.currentTimeMillis();
                /*
                 * 只有"上一次页面加载成功并稳定存活超过 1 分钟"才清零计数。
                 * 否则"加载完就崩、崩完重建"会被误判成"恢复了"，变成死循环。
                 */
                boolean wasHealthy = lastPageOkAt > 0 && now - lastPageOkAt > 60_000L;
                if (sRendererRecreateFirstAt == 0L
                        || now - sRendererRecreateFirstAt > 5 * 60 * 1000L
                        || wasHealthy) {
                    sRendererRecreateFirstAt = now;
                    sRendererRecreateCount = 0;
                }
                lastPageOkAt = 0;
                sRendererRecreateCount++;
                boolean visible = view.getVisibility() == View.VISIBLE;
                boolean loading = pageReveal != null;
                uiHandler.removeCallbacks(reloadRetry);
                webView = null;
                stack.removeView(view);
                view.destroy();
                if (isFinishing() || isDestroyed()) return true;
                if (sRendererRecreateCount > 3) {
                    showRendererRecovery();
                    return true;
                }
                try {
                    createMainWebView(stack);
                    if (visible) webView.setVisibility(View.VISIBLE);
                    // 预热页被回收时等 onServerReady 正常接手，不重复启动服务。
                    if (visible || loading) {
                        final WebView replacement = webView;
                        uiHandler.postDelayed(() -> {
                            if (replacement != webView || isFinishing() || isDestroyed()) return;
                            String url = DshService.getUrl();
                            if (url == null) url = dshUrl;
                            if (url == null) {
                                showRendererRecovery();
                                return;
                            }
                            dshUrl = url;
                            try {
                                replacement.loadUrl(url);
                            } catch (RuntimeException e) {
                                showRendererRecovery();
                            }
                        }, 350L * sRendererRecreateCount);
                    }
                } catch (RuntimeException e) {
                    Log.w(TAG, "WebView 重建失败", e);
                    showRendererRecovery();
                }
                return true;
            }

            /**
             * 主框架加载失败（容器还没起来 / 端口没通 / 断网）。
             *
             * <p>这里**不弹错**：容器重启期间失败是预期内的，弹窗只会吓人。
             * 只记日志，并让心跳（地址变了会自动重连）去接管恢复。
             * 唯一的例外是"地址没变却加载失败"——那多半是容器活着但一时没响应，
             * 给它一次自动重试（autoReload 自带 30 秒节流）。
             */
            @Override
            public void onReceivedError(WebView view,
                    android.webkit.WebResourceRequest request,
                    android.webkit.WebResourceError error) {
                if (request == null || !request.isForMainFrame()) return;
                Log.w(TAG, "主框架加载失败: " + request.getUrl()
                        + " · code=" + (error == null ? -1 : error.getErrorCode())
                        + " " + (error == null ? "" : error.getDescription()));
                // 2026-11-27 取消自动重载与自动重启，交由用户点击「重启」或终端手动操作
                showBusyPage(0);
                noteWebFailure(false);
            }

            @Override
            public void onReceivedHttpError(WebView view,
                    android.webkit.WebResourceRequest request,
                    android.webkit.WebResourceResponse errorResponse) {
                try {
                    if (request == null || !request.isForMainFrame()) return;
                    String u = request.getUrl() == null ? "" : request.getUrl().toString();
                    if (!isDshAppUrl(u)) return;
                    int code = errorResponse == null ? -1 : errorResponse.getStatusCode();
                    Log.w(TAG, "主框架 HTTP 错误: " + u + " · " + code);
                    appendReport("  [页面] DSH 返回 HTTP " + code + "（" + u + "）\n");
                    showBusyPage(code);
                    noteWebFailure(true);
                } catch (Throwable t) {
                    Log.w(TAG, "处理 HTTP 错误失败", t);
                }
            }
        });
        /*
         * 附件选择：必须实现 onShowFileChooser，否则页面里的 <input type="file">
         * 点了**完全没反应** —— DSH 的「+ 添加附件」正是用它，这就是"无法添加附件"的原因。
         * WebView 默认不给文件选择器任何实现，必须由宿主 Activity 自己拉起系统选择器。
         *
         * 做法：用 SAF（Intent.ACTION_GET_CONTENT）拉起系统文件管理器让用户挑，
         * 选完把 content:// URI 交回 WebView（Chromium 会通过 ContentResolver 读内容，
         * SAF 授权本身就带读权限）。params.createIntent() 已经带上了 accept 类型
         * 与 multiple 标志，直接用它最稳妥。
         */
        webView.setWebChromeClient(new android.webkit.WebChromeClient() {
            /*
             * 页面里的 console 输出 —— 尤其是**脚本解析错误**。
             *
             * 为什么要收：0.2.8 那次"另一台老手机白屏"的排查，全靠我把 served 的
             * bundle 抓下来手工分析才定位到（class static block）。而 Chrome 在
             * 脚本解析失败时**本来就会往 console 打一行 SyntaxError** ——
             * 只要把它收进报告，用户点一下「复制运行日志」就能直接看到原因，
             * 不用再来回猜。
             *
             * 只留前 40 条、每条截 300 字：既能拿到现场，也不会让报告爆炸。
             */
            private int consoleCount = 0;

            @Override
            public boolean onConsoleMessage(android.webkit.ConsoleMessage msg) {
                try {
                    if (msg == null || consoleCount >= 40) return false;
                    String text = msg.message();
                    if (text == null || text.isEmpty()) return false;
                    // 页面自己打的普通 log 太多，只收告警/错误（解析错误会以 error 级别出现）
                    android.webkit.ConsoleMessage.MessageLevel level = msg.messageLevel();
                    if (level != android.webkit.ConsoleMessage.MessageLevel.ERROR
                            && level != android.webkit.ConsoleMessage.MessageLevel.WARNING) {
                        return false;
                    }
                    if (text.length() > 300) text = text.substring(0, 300) + "…";
                    consoleCount++;
                    appendReport("  [页面console] " + text
                            + "  @" + msg.sourceId() + ":" + msg.lineNumber() + "\n");
                } catch (Throwable ignore) { }
                return false;   // 返回 false：不拦截，页面该看到的照样看到
            }

            @Override
            public boolean onShowFileChooser(WebView view,
                    android.webkit.ValueCallback<android.net.Uri[]> callback,
                    FileChooserParams params) {
                // 选文件前先收起软键盘，避免返回时输入框跟着弹跳
                hideSoftKeyboardOnUi();
                // 上一次还没回结果就又点了一次：先把旧的置空，避免回调泄漏
                if (pendingFileChooser != null) {
                    pendingFileChooser.onReceiveValue(null);
                    pendingFileChooser = null;
                }
                pendingFileChooser = callback;
                // 页面要拍照（input[capture]）：先走系统相机，走不通再退回普通选择器
                if (wantsCamera(params)) {
                    if (startCameraCapture()) {
                        return true;
                    }
                    Log.w(TAG, "相机不可用，退回普通文件选择器");
                }
                try {
                    Intent intent = Attach.buildIntent(params);
                    startActivityForResult(intent, REQ_FILE);
                    return true;
                } catch (Throwable t) {
                    Log.w(TAG, "拉起文件选择器失败，退化为任意文件选择", t);
                }
                try {
                    Intent fallback = new Intent(Intent.ACTION_GET_CONTENT);
                    fallback.addCategory(Intent.CATEGORY_OPENABLE);
                    fallback.setType("*/*");
                    fallback.putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true);
                    startActivityForResult(
                            Intent.createChooser(fallback, "选择要添加的文件"), REQ_FILE);
                    return true;
                } catch (Throwable t2) {
                    Log.e(TAG, "没有可用的文件选择器", t2);
                    pendingFileChooser = null;
                    android.widget.Toast.makeText(MainActivity.this,
                            "这台设备上没有可用的文件选择器", android.widget.Toast.LENGTH_LONG).show();
                    return false;
                }
            }

            /**
             * 网页要麦克风（本地语音识别）。
             *
             * <p>WebView 里 {@code getUserMedia({audio:true})} 的授权**不走系统权限框**，
             * 而是先问宿主：这个回调不实现，请求会被**静默拒绝** ——
             * 网页那边只看到一个 NotFoundError，用户什么都看不到，
             * 看起来就是"这 App 不支持语音"。
             *
             * <p>完整的链路要两步，缺一不可：
             * <ol>
             *   <li>清单里声明 RECORD_AUDIO（否则下面第二步连框都弹不出来）；</li>
             *   <li>这里先要系统权限，拿到之后再 grant 给网页。</li>
             * </ol>
             *
             * <p>只对<b>本机回环</b>上的页面放行：这个 WebView 平时只加载
             * 127.0.0.1 上的 DSH，但万一里面打开了外部链接，
             * 也不该把麦克风交给一个陌生站点。
             */
            @Override
            public void onPermissionRequest(final android.webkit.PermissionRequest request) {
                if (request == null) return;
                Log.i(TAG, "onPermissionRequest origin=" + request.getOrigin()
                        + " resources=" + java.util.Arrays.toString(request.getResources())
                        + " RECORD_AUDIO=" + (checkSelfPermission(android.Manifest.permission.RECORD_AUDIO)
                            == android.content.pm.PackageManager.PERMISSION_GRANTED));
                if (!isLocalOrigin(request.getOrigin())) {
                    Log.w(TAG, "拒绝非本机来源的权限请求: " + request.getOrigin());
                    try { request.deny(); } catch (Throwable ignore) { }
                    return;
                }
                // 网页可能要 audio+video，我们只给 audio（相机没声明，也不打算给）
                String audio = null;
                for (String r : request.getResources()) {
                    if (android.webkit.PermissionRequest.RESOURCE_AUDIO_CAPTURE.equals(r)) audio = r;
                }
                if (audio == null) {
                    try { request.deny(); } catch (Throwable ignore) { }
                    return;
                }
                if (checkSelfPermission(android.Manifest.permission.RECORD_AUDIO)
                        == android.content.pm.PackageManager.PERMISSION_GRANTED) {
                    try {
                        request.grant(new String[]{audio});
                    } catch (Throwable t) {
                        Log.w(TAG, "grant 麦克风失败", t);
                        try { request.deny(); } catch (Throwable ignore) { }
                    }
                    return;
                }
                /*
                 * 还没授权：把这次网页请求**挂起**，先弹系统权限框，
                 * 等 onRequestPermissionsResult 回来再答复网页。
                 * 不能在这里直接 deny —— 那样用户即使马上同意，这一次也已经失败了。
                 */
                if (pendingMicRequest != null) {
                    try { pendingMicRequest.deny(); } catch (Throwable ignore) { }
                }
                pendingMicRequest = request;
                requestPermissions(new String[]{android.Manifest.permission.RECORD_AUDIO}, REQ_MIC);
            }
        });
        // JS 桥：让注入到 DSH 设置页里的「API Key（本机）」入口能打开本 App 的原生设置。
        // 只暴露这一个方法，且页面只可能是本机回环上的 DSH。
        webView.addJavascriptInterface(new AppBridge(), "DshAndroid");
        /*
         * 朗读的状态要能"推"回网页（播完 / 出错 / 被停止）。
         * 回调里必须切主线程再 evaluateJavascript —— WebView 的调用不是线程安全的，
         * 而云端音频的播完回调来自 MediaPlayer 所在的线程。
         */
        Tts.attach(json -> runOnUiThread(() -> {
            try {
                webView.evaluateJavascript(
                        "window.__dshTtsEvent&&window.__dshTtsEvent(" + json + ")", null);
            } catch (Throwable ignore) { }
        }));
        WebSettings ws = webView.getSettings();
        ws.setJavaScriptEnabled(true);
        ws.setDomStorageEnabled(true);
        ws.setDatabaseEnabled(true);
        ws.setUseWideViewPort(true);
        ws.setLoadWithOverviewMode(true);
        // DSH 0.3.0 官方语音朗读（Web Audio PCM 流）与语音输入会在异步 RPC 后创建 AudioContext，
        // 关闭手势限制避免音频上下文停在 suspended 状态无声。
        ws.setMediaPlaybackRequiresUserGesture(false);
        // DSH 0.3.0 认证改由 dsh-host-authentication-token 签发 HttpOnly Cookie，显式开启 Cookie 接受。
        try {
            CookieManager cm = CookieManager.getInstance();
            cm.setAcceptCookie(true);
            cm.setAcceptThirdPartyCookies(webView, true);
        } catch (Throwable ignore) { }

        /*
         * 老 WebView 的**语法**降级开关（见 JsCompat 的类注释）。
         *
         * 必须在页面加载之前定好 —— shouldInterceptRequest 要靠它决定改不改写；
         * 这里用 WebView.getDefaultUserAgent() 读版本，比等页面里的 UA 早得多。
         */
        int uaMajor = detectWebViewMajor();
        webViewMajorFromUa = uaMajor;
        jsCompatRewrite = FORCE_ASSET_REWRITE
                || (uaMajor > 0 && uaMajor < MIN_WEBVIEW_SYNTAX_MAJOR);
        Log.i(TAG, "WebView UA Chrome/" + uaMajor + " 语法降级=" + jsCompatRewrite);
        if (jsCompatRewrite) {
            mark("启用 JS 语法降级（WebView Chrome/" + uaMajor + " < " + MIN_WEBVIEW_SYNTAX_MAJOR + "）");
        }
        // （setWebViewClient 已在上面设置，用于注入窄屏适配补丁）

        /*
         * 下载宿主。
         *
         * 为什么必须有：本工程从来没有 setDownloadListener / DownloadManager，
         * 页面里任何 <a download> 或 blob 下载**都没有人接** ——
         * 表现就是"点了提示正在下载，但其实什么也没发生"（Session 日志导出就是这条）。
         *
         * 分两类：
         *   · blob: / data: —— 字节只活在页面内存里，宿主拿不到，
         *     由 dsh-mobile.js 在点击阶段接管（读成 base64 → DshAndroid.saveFile）；
         *     万一没接管成功，这里给一句明确提示，不静默失败。
         *   · http(s): / content: —— 宿主能直接交给系统 DownloadManager。
         */
        webView.setDownloadListener((url, ua, disposition, mime, length) -> {
            if (url == null) return;
            if (url.startsWith("blob:") || url.startsWith("data:")) {
                Log.w(TAG, "页面侧未接管的 blob/data 下载: " + url.substring(0, Math.min(48, url.length())));
                android.widget.Toast.makeText(this,
                        "这个下载需要页面侧配合，已尝试交给页面处理",
                        android.widget.Toast.LENGTH_LONG).show();
                return;
            }
            downloadByManager(url, ua, disposition, mime);
        });
        webView.setVisibility(View.GONE);
        stack.addView(webView, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
    }


    /**
     * 首次启动时问一次"你在哪个地区"，用来**选对安装源**。
     *
     * <h3>为什么必须有这一步</h3>
     * 镜像的快慢是有地区性的：大陆走阿里云/中科大是 1 MB/s 级，海外走它们
     * 常常几十 KB/s 甚至超时；反过来 nodejs.org 在国内也很慢。
     * 以前顺序是**写死的**国内源优先，于是海外用户装环境屡屡失败 ——
     * 也就是用户反馈的"非大陆地区难以安装环境"。
     *
     * <p>刻意不用"自动测速"来自动判断：测速本身要联网，而用户装环境时
     * 网络恰恰可能不通，那就变成卡在一个永远完不成的探测上。
     * 让用户点一下，成本最低也最可控。
     *
     * <p>已经装好容器的老用户也会被问一次 —— 这是**故意**的：开关是这版新加的，
     * 我们无从知道他到底在哪（写死"大陆"正是海外用户装不上的原因）。
     * 问一次只花一秒，选过之后就不再打扰。
     */
    private void askRegionIfNeeded(String trigger) {
        if (Region.get(this) != null) {
            startProvisioning(trigger);
            return;
        }
        Panels.alert(this)
                .setTitle("你在哪个地区？")
                .setMessage("只用来挑更快的安装源（Linux 容器 / Node / npm 的下载地址）。\n\n"
                        + "· 中国大陆 → 阿里云 / 中科大镜像\n"
                        + "· 非中国大陆 → Ubuntu 官方源 / nodejs.org\n\n"
                        + "选错了不要紧：之后可以在「手机权限 → 环境安装源」里改。")
                .setCancelable(false)
                .setPositiveButton("中国大陆", (d, w) -> {
                    Region.set(this, Region.CN);
                    appendReport("  [地区] 中国大陆 → 国内镜像\n");
                    startProvisioning(trigger);
                })
                .setNegativeButton("非中国大陆", (d, w) -> {
                    Region.set(this, Region.GLOBAL);
                    appendReport("  [地区] 非中国大陆 → 官方源\n");
                    startProvisioning(trigger);
                })
                .show();
    }

    /**
     * 首次启动的引导。
     *
     * <p><b>2026-11-25 用户报「设置界面老是强制弹出来」</b>：原来不管用户在不在用，
     * 只要 App 自己这份 API Key 为空，启动时就会把这整页设置用模态对话框弹出来，
     * 压在开屏和初始化日志上面。而很多人是把 Key 填在 DSH 自己的设置里、
     * 或者走「中转站」配的第三方提供商 —— App 这一项永远是空的，
     * 于是**每次启动都被弹一次**，非常打断。
     *
     * <p>现在：**启动时一律不弹模态框**。没配 Key 只在日志区写一行提示，
     * 想要改 Key 就点右上角「设置」（入口一直存在）。
     */
    private void maybePromptApiKey() {
        String k = DshService.getApiKey(this);
        if (k != null && !k.trim().isEmpty()) return;
        /*
         * 不弹窗，只留一行提示。
         *
         * 为什么不弹：这份 Key 是 App 自己的覆盖项，DSH 里配好的 Key、
         * 或「中转站」里的提供商，都不会写进这里 —— 用它来判定"用户没配"本身就是错的，
         * 更不该拿它去打断启动。
         */
        output.postDelayed(() -> {
            appendReport("  [提示] 还没填 App 自己的 API Key（可选）。"
                    + "想填就点右上角「设置」；已经在 DSH 里配好 Key 的话可以忽略这一行。\n");
        }, 800);
    }

    /** 容器是否已经装好（有 rootfs + Node + dsh）。 */
    private boolean isContainerReady() {
        try {
            return Env.isInstalled(Env.base(this));
        } catch (Throwable t) {
            return false;
        }
    }

    // ── 初始化耗时显示 ────────────────────────────────────────

    private final android.os.Handler uiHandler =
            new android.os.Handler(android.os.Looper.getMainLooper());
    private volatile long provisionStartedAt = 0L;
    private final Runnable elapsedTicker = new Runnable() {
        @Override public void run() {
            if (provisionStartedAt == 0L) return;
            long ms = System.currentTimeMillis() - provisionStartedAt;
            String step = sCurrentStep == null ? "" : sCurrentStep;
            if (step.length() > 18) step = step.substring(0, 18) + "…";
            InitUi.status(statusBar, BuildConfig.APP_BRAND + " · 初始化中 " + fmtDuration(ms), step, panelLight);
            uiHandler.postDelayed(this, 1000);
        }
    };

    private void startElapsedTicker() {
        provisionStartedAt = System.currentTimeMillis();
        uiHandler.post(elapsedTicker);
    }

    private void stopElapsedTicker() {
        provisionStartedAt = 0L;
        uiHandler.removeCallbacks(elapsedTicker);
    }

    // ── 「用久了白屏进不去」的自愈 ────────────────────────────────
    //
    // 用户反馈：用久了界面白屏、而且**进不去**（重开 App 也不行）。
    // 拆开来是三种成因，各自都要兜住 —— 它们的共同点是"没人管就永远是白屏"：
    //
    //   ① WebView 的渲染进程被系统回收。用久了必然发生（整机内存紧张时
    //      系统优先杀渲染进程）。默认结果是**整个 App 被系统杀掉**；
    //      就算不杀，这个 WebView 实例也已经废了：页面永远是白的，
    //      而重开 App 走的是 onResume（Activity 没重建、WebView 没换），
    //      所以用户看到的就是"白屏、进不去"。
    //      → onRenderProcessGone() 里销毁失效实例并重新配置 WebView。
    //
    //   ② 容器里的 dsh 进程掉了（被系统清理 / 自己崩）。
    //      前台服务会把它重新拉起来，但**新地址（token 变了）只写进了
    //      DshService**，页面还指着旧地址。以前只有 onResume 会去比对地址，
    //      用户一直停在 App 里就永远等不到那一刻 → 白屏。
    //      → 心跳：每 5 秒比对一次地址，变了立刻重载（不需要切后台再回来）。
    //
    //   ③ 页面自己白屏（前端 SPA 卡死 / 网络断了之后没恢复）。
    //      → 心跳里顺手用 JS 量一下正文长度，连着几次都空就主动重载一次。

    /** 心跳间隔。5 秒：足够快，又不至于让低频设备费电。 */
    private static final long RECONNECT_TICK_MS = 5000;
    /** 两次自动重载之间的最小间隔，防止"重载→还是白→再重载"打转。 */
    private static final long AUTO_RELOAD_MIN_GAP_MS = 30000;
    /** 连续几次探测到空白才判定白屏（约 20 秒）。 */
    private static final int BLANK_TICKS_TO_RELOAD = 4;

    private volatile boolean heartbeatRunning = false;
    private int blankTicks = 0;
    /** 连续多少次探测到"页面正常"（用来把白屏探测退避到 30 秒一次）。 */
    private int probeOkTicks = 0;
    /** 上一次白屏探测的时刻。 */
    private long lastProbeAt = 0L;
    /** 页面正常时，白屏探测的间隔（毫秒）。 */
    private static final long PROBE_IDLE_MS = 30_000L;
    private long lastAutoReloadAt = 0L;
    private boolean containerDownNotified = false;
    /** 最近一次页面加载完成的时刻（用来判断"刚加载就崩"还是"稳定跑了一阵"）。 */
    private volatile long lastPageOkAt = 0L;

    /** 渲染进程被回收后重建界面的次数（静态：要跨 Activity 重建累计，否则会打转）。 */
    private static volatile int sRendererRecreateCount = 0;
    private static volatile long sRendererRecreateFirstAt = 0L;

    private final Runnable heartbeat = new Runnable() {
        @Override public void run() {
            if (!heartbeatRunning) return;
            try {
                heartbeatCheck();
            } catch (Throwable t) {
                Log.w(TAG, "心跳检查异常", t);
            }
            if (heartbeatRunning) {
                long delay = HighFps.isPowerSave(MainActivity.this) ? 15_000L : RECONNECT_TICK_MS;
                uiHandler.postDelayed(this, delay);
            }
        }
    };

    private void startHeartbeat() {
        if (rendererBlocked || heartbeatRunning) return;
        heartbeatRunning = true;
        uiHandler.postDelayed(heartbeat, RECONNECT_TICK_MS);
    }

    private void stopHeartbeat() {
        heartbeatRunning = false;
        uiHandler.removeCallbacks(heartbeat);
    }

    /** 一次心跳：先看容器地址，再看页面内容。 */
    private void heartbeatCheck() {
        if (sProvisioning.get()) return;                 // 初始化/重启流程正在跑，别插手
        String cur = DshService.getUrl();
        if (cur == null) {
            /*
             * 容器不在（dsh 进程已退出，前台服务正在把它拉起来）。
             * 这时页面上什么都连不上 —— 至少要告诉用户"在自动重启"，
             * 否则他只会看到白屏，然后去杀 App / 卸载重装。
             */
            if (!containerDownNotified) {
                containerDownNotified = true;
                Log.i(TAG, "心跳：容器地址为空（dsh 已停止，等待用户手动重启）");
                appendReport("  · 容器已停止，可在初始化/终端界面点「手动重启」\n");
            }
            return;
        }
        containerDownNotified = false;

        if (!cur.equals(dshUrl)) {
            // 地址变了 = 容器被手动重启过（token 也换了）
            Log.i(TAG, "心跳：容器地址变化，同步加载\n  旧=" + dshUrl + "\n  新=" + cur);
            appendReport("  · 容器地址变化，同步加载新页面\n");
            dshUrl = cur;
            blankTicks = 0;
            onServerReady(cur);
            return;
        }
        // 2026-11-27 取消白屏自动重载，避免无故刷新页面
    }

    /**
     * 屏幕方向 / 尺寸变化时**不重建 Activity**（配合清单里的 {@code configChanges}）。
     *
     * <h3>为什么必须接管</h3>
     * 原来清单里 MainActivity **没有声明 configChanges**，于是屏幕方向一变，
     * 系统就销毁并重建这个 Activity —— WebView 跟着重载，用户看到的就是
     * **"界面自己重启了"**（调研报告里有 logcat 硬证据：`changed=0x80 CONFIG_ORIENTATION`、
     * 1.2 秒内 land→port 翻了两次 = 重建两次）。这条对**平板**和横竖屏切换尤其重要。
     *
     * <h3>为什么不能只声明 configChanges 就完事</h3>
     * 声明之后系统不再帮忙重建，**布局得自己跟上**：WebView 的宽度虽然会跟着
     * Activity 的窗口变化，但 DSH 前端是靠 {@code window.innerWidth} 决定
     * "手机窄屏 / 平板宽屏"那两套布局的，它需要一次 resize 事件才会重算。
     * 所以我们在这里补一次 resize 通知，并重跑一遍窄屏补丁
     * （补丁的 {@code apply()} 内部就是按宽度分流的，重跑是幂等的）。
     */
    @Override
    public void onConfigurationChanged(android.content.res.Configuration newConfig) {
        super.onConfigurationChanged(newConfig);
        appendReport("  · 屏幕配置变化（orientation=" + newConfig.orientation
                + "，宽度 " + newConfig.screenWidthDp + "dp）—— 不重建界面，只通知页面重排\n");
        /*
         * 系统切深色/浅色时重刷开屏配色（2026-10-17）。
         *
         * 之前 applyWindowChrome() 只在 onCreate 里调一次，
         * 所以开屏颜色一直卡在启动那一刻的系统主题上，
         * 用户说“开屏动画不跟随系统”就是这个原因。
         */
        if (splash != null) applyWindowChrome();
        else restoreWindowChrome();
        refreshPanelTheme();
        // 等一帧让 WebView 拿到新宽度，再通知页面；重试一次兜住"这一帧还没量好"
        if (webView == null) return;
        webView.postDelayed(() -> reflowPage(), 120);
        webView.postDelayed(() -> reflowPage(), 500);
    }

    /**
     * <b>singleTask 复用时的入口</b>（GitHub issue #3 的修复配套）。
     *
     * <p>manifest 已把本 Activity 改成 `singleTask`，所以点通知栏「正在运行」、
     * 点桌面图标、或从最近任务回来时**不会再新建实例**，而是走这里把已有实例提前。
     *
     * <p>这里**刻意什么都不重建** —— 修这个 bug 的核心就是"人回来了，WebView 和当前会话
     * 原样保留"。原来每次启动都新开一个实例，新实例的 WebView 从头加载，界面上就是一个
     * 没有会话的空白页，用户以为记录被清空了。
     *
     * <p>唯一做的事：万一 WebView 其实还没成功加载过（停在遮罩/白屏上），趁这次回来重试一下。
     */
    @Override
    protected void onNewIntent(android.content.Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        try {
            if (intent != null && intent.hasExtra(EXTRA_VOICE_CMD)) {
                String vc = intent.getStringExtra(EXTRA_VOICE_CMD);
                if (vc != null && !vc.trim().isEmpty()) {
                    sPendingVoiceCmd = vc.trim();
                    uiHandler.postDelayed(() -> tryFlushPendingVoiceCmd(0), 250L);
                }
            }
            String url = DshService.getUrl();
            if (webView != null && url != null && !url.isEmpty() && webView.getUrl() == null) {
                webView.loadUrl(url);
            }
        } catch (Throwable ignore) { }
    }

    // ─────────────────── 开屏快照（秒显） ───────────────────

    /** 快照文件：App 私有缓存，随卸载清掉，不会污染用户存储。 */
    private java.io.File snapshotFile() {
        return new java.io.File(getCacheDir(), "last-screen.png");
    }

    /**
     * 把当前 WebView 的画面存成 PNG（在 onPause 里调）。
     *
     * <p>几个必须注意的点：
     * <ul>
     *   <li>**必须在 WebView 有内容时截**（getWidth()>0 且已加载过页面），否则存出来是空白；</li>
     *   <li>先按 0.5 倍缩小再存 —— 原尺寸 1080×2376 存 PNG 有两三 MB，
     *       缩一半只剩几百 KB，反正它只是"让人觉得秒开的底图"，糊一点无所谓；</li>
     *   <li>整个方法吞异常：截快照失败绝不能影响退出流程。</li>
     * </ul>
     */
    private void captureSnapshot() {
        try {
            if (webView == null) return;
            if (webView.getWidth() <= 0 || webView.getHeight() <= 0) return;
            if (webView.getVisibility() != View.VISIBLE) return;
            String u = webView.getUrl();
            if (u == null || !isDshAppUrl(u)) return;

            android.graphics.Bitmap full = android.graphics.Bitmap.createBitmap(
                    webView.getWidth(), webView.getHeight(),
                    android.graphics.Bitmap.Config.ARGB_8888);
            android.graphics.Canvas c = new android.graphics.Canvas(full);
            webView.draw(c);

            int w = Math.max(1, full.getWidth() / 2);
            int h = Math.max(1, full.getHeight() / 2);
            android.graphics.Bitmap small = android.graphics.Bitmap.createScaledBitmap(
                    full, w, h, true);
            java.io.File f = snapshotFile();
            java.io.FileOutputStream fo = new java.io.FileOutputStream(f);
            small.compress(android.graphics.Bitmap.CompressFormat.PNG, 90, fo);
            fo.close();
            if (small != full) full.recycle();
            Log.i(TAG, "开屏快照已保存: " + w + "x" + h + " · " + (f.length() / 1024) + "KB");
        } catch (Throwable t) {
            Log.w(TAG, "开屏快照保存失败（忽略）", t);
        }
    }

    /** 页面真的画出来了 → 让快照淡出。 */
    private void hideSnapshot() {
        final android.widget.ImageView v = snapshotView;
        if (v == null) return;
        snapshotView = null;
        try {
            v.animate().alpha(0f).setDuration(180).withEndAction(() -> {
                try {
                    ViewGroup p = (ViewGroup) v.getParent();
                    if (p != null) p.removeView(v);
                } catch (Throwable ignore) { }
            }).start();
        } catch (Throwable t) {
            try {
                ViewGroup p = (ViewGroup) v.getParent();
                if (p != null) p.removeView(v);
            } catch (Throwable ignore) { }
        }
    }

    /**
     * 让 DSH 页面按当前宽度重排一遍（幂等，不会改任何数据）。
     */
    private void reflowPage() {
        if (webView == null) return;
        try {
            webView.evaluateJavascript(
                    "(function(){try{"
                  + "window.dispatchEvent(new Event('resize'));"
                  + "if(typeof window.__dshMobilePatch==='function')window.__dshMobilePatch();"
                  + "return 1;}catch(e){return 0;}})()", null);
        } catch (Throwable ignore) { }
    }

    /** 量一下页面正文有多长；连续几次都是空的就认为白屏了。 */
    /**
     * 量一下页面正文有多长（判"白屏"）。
     *
     * <h3>⚠️ 必须用 textContent，不能用 innerText（2026-10-21 发热的元凶之一）</h3>
     * {@code innerText} 会**强制样式重算 + 整页布局**才能算出"看得见的文字"，
     * 而这个函数以前是**每 5 秒**跑一次 —— 长会话（几百条消息 + 图片 + 工具卡片）
     * 每次都要重排一遍整页。屏幕亮着、聊着天的时候，这一项就足够让机器持续发热。
     *
     * <p>{@code textContent} 只读文本节点的长度，**不触发任何布局**。
     * 判白屏只需要"是不是几乎没字"，两者在这一点上完全等价。
     */
    private void probeBlank() {
        if (webView == null || webView.getVisibility() != View.VISIBLE) return;
        webView.evaluateJavascript(
                "(function(){try{var b=document.body;"
              + "if(!b)return 0;"
              + "return (b.textContent||'').length;}catch(e){return -1;}})()",
                value -> {
                    int len;
                    try {
                        len = (int) Double.parseDouble(String.valueOf(value)
                                .replace("\"", "").trim());
                    } catch (Throwable t) {
                        return;                     // 解析不出来就当没测到，别乱重载
                    }
                    if (len < 0) return;            // JS 里抛异常了（页面正在换），忽略
                    if (len > 20) {
                        blankTicks = 0;
                        probeOkTicks++;
                        return;
                    }
                    probeOkTicks = 0;
                    blankTicks++;
                    Log.i(TAG, "心跳：页面正文长度 " + len + "（连续第 " + blankTicks + " 次）");
                    if (blankTicks >= BLANK_TICKS_TO_RELOAD) {
                        blankTicks = 0;
                        autoReload("页面连续 " + (BLANK_TICKS_TO_RELOAD * RECONNECT_TICK_MS / 1000)
                                + " 秒没有任何内容");
                    }
                });
    }

    /**
     * 自动重载页面（有节流：30 秒内只做一次）。
     *
     * <p>宁可偶尔多刷一次，也不要让用户对着白屏干等 —— 但也不能毫无节制，
     * 否则真出了持续性的问题会变成"每 5 秒闪一下"，反而更糟。
     */
    private void autoReload(String reason) {
        long now = System.currentTimeMillis();
        if (now - lastAutoReloadAt < AUTO_RELOAD_MIN_GAP_MS) {
            Log.i(TAG, "自动重载被节流（距上次不足 "
                    + (AUTO_RELOAD_MIN_GAP_MS / 1000) + " 秒）：" + reason);
            return;
        }
        lastAutoReloadAt = now;
        String u = DshService.getUrl();
        Log.w(TAG, "自动重载 WebView：" + reason + " · url=" + u);
        appendReport("  · 界面异常（" + reason + "），已自动重载\n");
        if (webView == null) return;
        if (u != null) {
            dshUrl = u;
            webView.loadUrl(u);
        } else {
            webView.reload();
        }
    }

    /**
     * 这次启动里"内核缺模块 → 自动修复"是不是已经试过（只试一次，失败就老实报错）。
     *
     * <p>为什么必须是**一次**：修复本身要几十秒到几分钟，如果每次失败都再修一遍，
     * 用户看到的就是无限转圈；而且失败后要立刻把选择权（重试 / 修复 / 清空）交回去。
     */
    private boolean sKernelAutoHealTried = false;

    // ── 页面连续失败 → 自愈（2026-11-25 用户报「网页无法打开」）────────

    /** 连续多少次主框架失败算"这台机器的内核起不来"。 */
    private static final int WEB_FAIL_LIMIT = 4;
    private int webFailStreak = 0;
    private boolean kernelRollbackTried = false;

    /** 等待页之后的重试（2 秒一次，不节流，因为等待页本身没内容）。 */
    private final Runnable reloadRetry = new Runnable() {
        @Override public void run() {
            try {
                String u = DshService.getUrl();
                if (u != null && webView != null) {
                    dshUrl = u;
                    webView.loadUrl(u);
                } else if (webView != null) {
                    webView.reload();
                }
            } catch (Throwable ignore) { }
        }
    };

    /**
     * 把"我们自己的等待页"顶上去，替掉 Chrome 那屏 "网页无法打开 / net::ERR_…"。
     *
     * <p>为什么不直接用 loadUrl 重试：重试期间 WebView 会继续显示错误页，
     * 用户看到的就是"一直打不开"。这里先放一屏说明 + 自动重试，观感上就是"正在启动"。
     */
    private void showBusyPage(int code) {
        showBusyPage(code, "DSH 未就绪",
                code > 0
                        ? "容器里的服务返回了 HTTP " + code + "。<br>已关闭自动重启，请点击右上角「重启」手动重启 DSH。"
                        : "容器里的服务暂时没有响应。<br>已关闭自动重启，请点击右上角「重启」手动重启 DSH。");
    }

    /** 等待页（可自定义文案）：内核升级/回退期间也用它，免得用户对着一屏 404 干等。 */
    private void showBusyPage(int code, String title, String detail) {
        if (webView == null) return;
        final boolean light = shouldUseLight();
        String bg = light ? "#F5F6F8" : "#151517";
        String fg = light ? "#1B1B1B" : "#F2F3F5";
        String sub = light ? "#5A625F" : "#9AA3A8";
        String html = "<!doctype html><meta name=viewport content='width=device-width,initial-scale=1'>"
                + "<body style='margin:0;background:" + bg + ";color:" + fg + ";"
                + "font-family:system-ui,-apple-system,sans-serif;display:flex;min-height:100vh;"
                + "align-items:center;justify-content:center;text-align:center'>"
                + "<div style='padding:32px'>"
                + "<div style='font-size:17px;font-weight:600'>" + title + "</div>"
                + "<div style='margin-top:10px;font-size:13px;color:" + sub + ";line-height:1.7'>"
                + detail
                + "</div>"
                + "<div style='margin-top:18px;font-size:12px;color:" + sub + "'>"
                + "一直停在这里：点右上角「设置」→「容器终端 → 一键修复容器」"
                + "</div></div></body>";
        try {
            webView.loadDataWithBaseURL(null, html, "text/html", "utf-8", null);
        } catch (Throwable ignore) { }
        /*
         * ★ 把顶部那条栏（含「设置」）亮出来（2026-11-25 用户报"右上角没有设置"）。
         *
         * 启动期间 topBar 被淡出（alpha 0），因为正常路径下它应该是隐形的；
         * 可一旦页面停在错误页，用户就**没有任何入口**去修复 —— 连「设置」都点不到。
         * 所以只要进入等待页，就把这条栏恢复成不透明，并把状态行改成"需要人工处理"。
         */
        try {
            if (topBar != null) {
                topBar.animate().cancel();
                topBar.setVisibility(View.VISIBLE);
                topBar.animate().alpha(1f).setDuration(160).start();
            }
            if (statusBar != null) {
                statusBar.setText(code > 0
                        ? "Tdsh · DSH 未就绪（HTTP " + code + "）· 点「设置」修复"
                        : "Tdsh · DSH 未就绪（页面加载失败）· 点「设置」修复");
            }
            if (settingsButton != null) settingsButton.setVisibility(View.VISIBLE);
            if (retryButton != null) retryButton.setVisibility(View.VISIBLE);
        } catch (Throwable ignore) { }
    }

    /**
     * 容器里的内核树是不是"搬乱了"（2026-11-25 真机现场）。
     *
     * <p>判据（都很便宜，纯 Java 查目录）：
     * <ul>
     *   <li>{@code @deepseek-ai/dsh/node_modules} 存在 —— 依赖被塞进包自己目录里，hoisting 全乱；</li>
     *   <li>{@code @deepseek-ai/dsh-web-frontend} 不存在 —— 前端包缺失，3080 只能回 404。</li>
     * </ul>
     * 命中任一条都说明"版本号对、树是坏的"，只能整棵重装。
     */
    private boolean kernelTreeLooksBroken() {
        try {
            File nm = new File(Env.base(this),
                    "rootfs/opt/" + Env.NODE_DIR + "/lib/node_modules/@deepseek-ai");
            if (!nm.isDirectory()) return false;
            if (new File(new File(nm, "dsh"), "node_modules").isDirectory()) return true;
            return !new File(nm, "dsh-web-frontend").isDirectory();
        } catch (Throwable t) {
            return false;
        }
    }

    /** 记一次主框架失败（2026-11-27 取消自动回退重启内核，仅记日志，改由用户手动重启/升级）。 */
    private void noteWebFailure(boolean http) {
        webFailStreak++;
        if (webFailStreak == WEB_FAIL_LIMIT) {
            appendReport("  [页面] 连续 " + webFailStreak + " 次"
                    + (http ? "返回错误码" : "加载失败") + "，请点击「重启」或进入终端手动排查\n");
        }
    }

    /**
     * 容器里的内核比随包基线**新**（典型：被 0.4.10 升到了 0.2.3-alpha.2），
     * 但它起不来 —— 按基线重装回去。
     *
     * <p>为什么需要"倒着装"：{@code bundledNewer()} 只判断"装得比基线旧"，
     * 装得更新就一概不动。可 alpha 与随包插件（dsh-phone / vscreen / tts…）
     * 的兼容性没验证过，真机上就是 3080 直接 4xx/5xx。这条路径是唯一的退路，
     * 每个 App 版本只试一次。
     */
    private void maybeRollbackKernel(final String why) {
        try {
            final String cur = KernelUpgrade.installedVersion(this);
            if (cur == null) return;
            final boolean newer = KernelUpgrade.compare(cur, KernelUpgrade.BUNDLED_VERSION) > 0;
            final boolean broken = kernelTreeLooksBroken();
            if (!newer && !broken) return;
            appendReport("  [内核] " + cur + (newer ? " 起不来" : " 的树是坏的")
                    + "（" + why + "）→ 按 " + KernelUpgrade.BUNDLED_VERSION
                    + (newer ? " 重装（回退）" : " 整棵重装") + "，每版只试一次\n");
            toast(newer ? "内核 " + cur + " 起不来，正在回退到 " + KernelUpgrade.BUNDLED_VERSION + "…"
                        : "内核文件不完整，正在整棵重装 " + KernelUpgrade.BUNDLED_VERSION + "…");
            runOnUiThread(() -> showBusyPage(0, "正在修复内核…",
                    "正在按 " + KernelUpgrade.BUNDLED_VERSION + " 重装内核（约 1~5 分钟），"
                            + "装完自动重启。<br>期间可以点右上角「设置」。"));
            new Thread(() -> {
                String err;
                try {
                    err = KernelUpgrade.repairKernel(getApplicationContext(),
                            KernelUpgrade.BUNDLED_VERSION,
                            line -> appendReport("   " + line + "\n"));
                } catch (Throwable t) {
                    err = String.valueOf(t);
                }
                final String e = err;
                runOnUiThread(() -> {
                    if (e == null) {
                        KernelUpgrade.repairExecBits(getApplicationContext());
                        appendReport("  [内核] ✅ 已回退到 " + KernelUpgrade.BUNDLED_VERSION + "，重启 dsh\n");
                        Surface.emit(getApplicationContext(), "kernel",
                                "内核已回退到 " + KernelUpgrade.BUNDLED_VERSION);
                        applyApiKeyAndMaybeRestart();
                    } else {
                        appendReport("  [内核] ❌ 回退失败：" + e + "（可在「手机权限 → 内核升级」里手动指定版本）\n");
                    }
                });
            }, "kernel-rollback").start();
        } catch (Throwable t) {
            Log.w(TAG, "内核回退跳过", t);
        }
    }

    /** 这条失败是不是"内核缺模块"这一类（能靠离线路或只补一个包修好）。 */
    private static boolean looksLikeKernelBreak(String msg, String recent) {
        String s = (msg == null ? "" : msg) + "\n" + (recent == null ? "" : recent);
        return s.contains("ERR_MODULE_NOT_FOUND")
                || s.contains("ERR_INVALID_PACKAGE_CONFIG")
                || s.contains("Cannot find package")
                || s.contains("Cannot find module")
                || s.contains("ERR_PACKAGE_PATH_NOT_EXPORTED")
                || s.contains("ERR_UNSUPPORTED_DIR_IMPORT")
                // 2026-11-25 真机：依赖被搬进 dsh/node_modules、前端包缺失时的原话
                || s.contains("is not resolvable from this composition")
                || s.contains("node_modules/yaml/index.js");
    }

    /**
     * 内核缺模块时**自己修**，不让用户去点「修复」。
     *
     * <h3>为什么（2026-11-07 用户反馈，docx「初始化失败」）</h3>
     * 现场：vivo V2502A，dsh 一启动就 {@code ERR_MODULE_NOT_FOUND}，
     * 报错里只有 node 的栈帧（{@code at Object.getPackageJSONURL …}），
     * 用户看不懂、也没有离线内核包 —— 于是只能干等 4 分钟超时、再点「修复」，
     * 而「修复」是整棵重装 90 个依赖，慢网这一趟又要赌一次。
     *
     * <p>这里改成：先走离线路（上次被打断的旧内核 / 离线包 / 干净快照），
     * 全不通再**只补缺的那一个子包**；修好就自动重跑一遍启动，用户什么都不用点。
     *
     * @return true = 已经开始修（调用方不要再弹失败界面）；false = 不归它管
     */
    private boolean maybeAutoHealKernel(String msg, String recent) {
        if (sKernelAutoHealTried) return false;
        if (!looksLikeKernelBreak(msg, recent)) return false;
        sKernelAutoHealTried = true;
        appendReport("\n🔧 内核缺模块（ERR_MODULE_NOT_FOUND）→ 自动修复（先离线，再补包）\n");
        runOnUiThread(() -> {
            try {
                statusBar.setText(BuildConfig.APP_BRAND + " · 内核缺模块，正在自动修复…");
                if (topBar != null) {
                    topBar.animate().cancel();
                    topBar.setAlpha(1f);
                    topBar.setVisibility(View.VISIBLE);
                }
                if (initPanel != null) initPanel.setVisibility(View.VISIBLE);
                if (output != null) output.setVisibility(View.VISIBLE);
                if (webView != null) webView.setVisibility(View.GONE);
                appendBanner("🔧 内核缺模块 → 正在自动修复（不用你操作，最多几分钟）\n");
            } catch (Throwable ignore) { }
        });
        new Thread(() -> {
            String err;
            try {
                err = KernelUpgrade.selfHealKernel(getApplicationContext(),
                        line -> appendReport("    " + line + "\n"));
            } catch (Throwable t) {
                err = "自动修复异常：" + t;
            }
            if (err == null) {
                appendReport("  ✅ 内核已修好，自动重试启动…\n");
                Surface.emitAndFlush(this, "kernel", "内核缺模块，已自动修复并重试");
                runOnUiThread(() -> {
                    appendBanner("✅ 内核已修好，正在重新启动…\n");
                    sForceFullTest = true;
                    startProvisioning("内核自愈后重试");
                });
            } else {
                appendReport("  ❌ 自动修复没成功：" + err + "\n");
                final String e2 = err;
                runOnUiThread(() -> onProvisionFailed(
                        new RuntimeException("内核缺模块，自动修复没成功（" + e2 + "）")));
            }
        }, "kernel-auto-heal").start();
        return true;
    }

    /** 往日志区**顶部**插一句状态（不打断正在看的滚动位置在底部的习惯）。 */
    private void appendBanner(String text) {
        try {
            if (output == null) return;
            output.setText(text + output.getText().toString());
            if (outputScroll != null) {
                outputScroll.post(() -> outputScroll.fullScroll(View.FOCUS_UP));
            }
        } catch (Throwable ignore) { }
    }

    /**
     * 初始化失败时的统一出口：把"静默卡死"变成"看得见 + 能重试"。
     *
     * <h3>2026-10-28 改了什么（用户反馈："只有清空缓存/卸载重装才进得去"）</h3>
     *
     * 1. **原因摊到最前面**。原来那段 `detail`（含 dsh 最后输出）是 `append` 到
     *    几万行的自检日志**末尾**的 —— 用户截图永远截不到，于是谁也不知道为什么失败
     *    （那张流传的截图就停在 "启动前台服务…" 那一行）。现在改成拼在**最上面**，
     *    并自动滚回顶部；状态栏也直接写一句短原因。
     * 2. **落盘一份完整报告**到 `/sdcard/.dsh-phone/last-failure.txt`。
     *    这样求助时只需要发这一个文件，不用在屏幕上一点点截。
     * 3. 顶部多一个「修复」按钮：容器内重装 DSH 内核后再重试（不动会话）。
     */
    private void onProvisionFailed(Throwable t) {
        runOnUiThread(() -> { bootAwake = false; updateAwake(); });
        String msg = t == null ? "未知原因"
                : (t.getClass().getSimpleName()
                   + (t.getMessage() == null ? "" : ": " + t.getMessage()));
        sLastFailure = msg;
        // 二分排查：这次没起来 → 把刚才放回来的那半数插件收回去（别让它继续挡路）
        bisectOnBootFail();
        appendReport("  ❌ 初始化失败: " + msg + "\n");
        // Surface 投影：失败原因对 AI 是有效上下文（用户常常只会说"打不开"）
        Surface.emitAndFlush(this, "error", "初始化失败：" + msg);
        Log.e(TAG, "provision failed", t);
        final boolean dshWasRunning = (dshUrl != null);
        /*
         * 这两样是"为什么失败"的实质内容，**必须在切到 UI 线程之前取**：
         * getRecentOutput() 读的是服务里那份滚动缓冲，晚一点可能被下一轮启动刷掉。
         */
        String recentTmp = null;
        String stateTmp = null;
        try { recentTmp = DshService.getRecentOutput(); } catch (Throwable e) { }
        try { stateTmp = DshService.getState(); } catch (Throwable e) { }
        int p = 0;
        try { p = Env.port(); } catch (Throwable e) { p = 0; }
        final String recent = recentTmp;
        final String state = stateTmp;
        final int port = p;

        /*
         * 内核缺模块 → 先自己修一次（2026-11-07 用户反馈的"初始化失败"就是这一类）。
         * 修的时候不弹失败界面：用户看到的是"正在自动修复"，修好自动重跑启动。
         */
        if (maybeAutoHealKernel(msg, recent)) return;

        /*
         * 还起不来 + 容器里的内核比随包基线**新**（典型：误装的 alpha）→ 回退到基线。
         *
         * 为什么放在这里：WebView 那条路靠"页面请求失败"触发回退，可如果 dsh
         * 根本没监听 3080，页面连请求都发不出去 —— 那种情况下用户看到的是
         * 初始化失败，不是网页错误。两条路都要能自愈。
         */
        try {
            if (!kernelRollbackTried) {
                String cur = KernelUpgrade.installedVersion(this);
                if ((cur != null && KernelUpgrade.compare(cur, KernelUpgrade.BUNDLED_VERSION) > 0)
                        || kernelTreeLooksBroken()) {
                    kernelRollbackTried = true;
                    maybeRollbackKernel("初始化失败：" + firstLine(msg));
                    return;
                }
            }
        } catch (Throwable ignore) { }

        final String banner = buildFailureBanner(msg, state, port, recent);
        final String savedPath = saveFailureReport(msg, state, port, recent, t);

        runOnUiThread(() -> {
            statusBar.setText(BuildConfig.APP_BRAND + " · 初始化失败：" + firstLine(msg));
            InitUi.failed(statusBar, firstLine(msg), !dshWasRunning, panelLight);
            // 顶部栏可能已经被 onServerReady 收起来了，这里必须重新亮出来，
            // 否则「重试」按钮根本点不到。
            if (topBar != null) {
                topBar.animate().cancel();
                topBar.setAlpha(1f);
                topBar.setVisibility(View.VISIBLE);
            }
            if (retryButton != null) retryButton.setVisibility(View.VISIBLE);
            if (!dshWasRunning) dismissSplash();

            String detail = "\n❌ 初始化失败：" + msg + "\n"
                    + "   · 常见原因：网络不通 / 容器内 DNS 解析失败 / 存储空间不足 / 内核没装完\n"
                    + "   · 内核缺模块时 App 已经自动修过一轮（旧内核/离线包/快照/补缺包）\n"
                    + "   · 点「重试」：原地再跑一次（已完成的步骤会自动跳过）\n"
                    + "   · 长按「重试」：清空容器重新初始化（历史对话会先自动备份，备份失败则删掉就没了）\n"
                    + (savedPath == null ? ""
                       : "   · 完整报告：" + savedPath + "（求助时发这一个文件就够）\n");
            if (dshWasRunning) {
                // DSH 本来在跑，别把正在看的界面抢走，给个提示就行
                android.widget.Toast.makeText(this, "初始化失败：" + firstLine(msg),
                        android.widget.Toast.LENGTH_LONG).show();
            } else {
                // 还没进过 DSH：把日志区顶上来，并且**把原因放在第一屏**
                if (output != null) {
                    output.setText(banner + output.getText() + detail);
                    if (outputScroll != null) {
                        outputScroll.post(() -> outputScroll.fullScroll(View.FOCUS_UP));
                    }
                }
                webView.setVisibility(View.GONE);
                if (initPanel != null) initPanel.setVisibility(View.VISIBLE);
                if (output != null) output.setVisibility(View.VISIBLE);
            }
            appendReport(detail);
        });
    }

    /** 取第一行（状态栏只放得下一句）。 */
    private static String firstLine(String s) {
        if (s == null) return "未知原因";
        int i = s.indexOf('\n');
        String one = i > 0 ? s.substring(0, i) : s;
        return one.length() > 60 ? one.substring(0, 60) + "…" : one;
    }

    /**
     * 失败时铺在日志区**最上面**的那块摘要。
     *
     * <p>为什么是"最上面"而不是"追加"：这块自检日志动辄几万行，
     * 追加在末尾等于没人看得见。用户能截到的只有第一屏。
     */
    private String buildFailureBanner(String msg, String state, int port, String recent) {
        StringBuilder sb = new StringBuilder();
        sb.append("════════ 初始化失败 ════════\n");
        sb.append("原因: ").append(msg == null ? "未知" : msg).append('\n');
        sb.append("服务: ").append(state == null ? "?" : state)
          .append("   端口: 127.0.0.1:").append(port).append('\n');
        if (recent != null && !recent.trim().isEmpty()) {
            /*
             * 先把**有价值的那一行**挑出来（2026-11-07）：
             * node 崩溃时末尾 12 行全是 `at Object.getPackageJSONURL (node:internal/…)`、
             * `^`、`Node.js v22.23.2`，用户把这一段贴过来，谁也看不出缺的是哪个包。
             * 真正有用的是 `Error [ERR_MODULE_NOT_FOUND]: Cannot find package 'X'`。
             */
            try {
                String key = KernelUpgrade.keyError(recent);
                if (key != null && !key.trim().isEmpty()) {
                    sb.append("关键错误: ").append(key.trim()).append('\n');
                    java.util.List<String> miss = KernelUpgrade.missingNestedPackages(this);
                    if (!miss.isEmpty()) {
                        sb.append("缺的子包: ").append(miss.subList(0, Math.min(6, miss.size())))
                          .append(miss.size() > 6 ? " 等 " + miss.size() + " 个" : "").append('\n');
                    }
                }
            } catch (Throwable ignore) { }
            /*
             * 服务在线程里读到的**第一条错误行**（2026-11-09 用户报告问题 1）。
             * node 的 message 在最上面、栈在后面，而我们只留最后 12 行 ——
             * `Cannot find module 'xxx'` 永远被切掉。服务里已经单独存了，这里直接给出来。
             */
            try {
                String first = DshService.getKeyError();
                if (first != null && !first.trim().isEmpty()
                        && (recent == null || !recent.contains(first.trim()))) {
                    sb.append("首条错误: ").append(first.trim()).append('\n');
                }
            } catch (Throwable ignore) { }
            sb.append("dsh 最后输出:\n");
            String[] lines = recent.split("\n");
            int from = Math.max(0, lines.length - 12);
            for (int i = from; i < lines.length; i++) {
                if (!lines[i].trim().isEmpty()) sb.append("  ").append(lines[i].trim()).append('\n');
            }
        } else {
            sb.append("dsh 最后输出: （空 —— 说明 dsh 压根没跑起来）\n");
        }
        /*
         * ★ 把"这句人话结论"直接给出来（2026-10-28）。
         *
         * 用户看不懂 ERR_MODULE_NOT_FOUND，但看得懂"内核不完整，点修复"。
         * 判据只认 dsh 输出里那几个特征串，宁可少说也不乱说。
         */
        if (recent != null && (recent.contains("ERR_MODULE_NOT_FOUND")
                || recent.contains("Cannot find module") || recent.contains("Cannot find package"))) {
            sb.append("★ 结论: 内核文件不完整（缺模块）→ 已自动开始修复\n"
                    + "   （先试旧内核/离线包/快照，再只补缺的包；都失败才整棵重装，会话不动）\n");
        } else if (recent != null && recent.contains("EADDRINUSE")) {
            sb.append("★ 结论: 端口被占用（上次的容器没退干净）→ 点「重试」\n");
        }
        /*
         * ★ 关键的一句实话（2026-10-28）。
         *
         * 用户看到的"历史记录被清空"往往只是**界面读不出来**：
         * 会话服务没起来（内核残缺时常见），列表自然是空的。
         * 这时磁盘上的会话还在 —— 直接在宿主机数一下目录就能确证，
         * 而且比任何安慰话都管用：数据没丢，点「修复」。
         */
        try {
            int n = countSessions();
            if (n > 0) {
                sb.append("★ 磁盘上还有 ").append(n).append(" 个会话目录 —— **数据没丢**，")
                  .append("是内核读不出来。先点「重试」，别清空容器\n");
            } else if (n == 0) {
                sb.append("★ 磁盘上一个会话目录都没有（容器可能被清空过）\n");
            }
        } catch (Throwable ignore) { }
        sb.append("════════ 以下为完整自检日志 ════════\n\n");
        return sb.toString();
    }

    /**
     * 把失败报告写成文件，返回路径（失败返回 null）。
     *
     * <p>写 `/sdcard/.dsh-phone/`（外部存储，用户能直接拿到）。
     * 里面带版本、机型、WebView 版本 —— 这三样加上 dsh 的末尾输出，
     * 基本能定位绝大多数"起不来"。
     */
    private String saveFailureReport(String msg, String state, int port,
                                     String recent, Throwable t) {
        try {
            java.io.File dir = new java.io.File(Env.SDCARD_HOST + "/.dsh-phone");
            if (!dir.exists()) dir.mkdirs();
            java.io.File f = new java.io.File(dir, "last-failure.txt");
            StringBuilder sb = new StringBuilder();
            sb.append("Tdsh 初始化失败报告\n");
            sb.append("时间     : ").append(new java.text.SimpleDateFormat(
                    "yyyy-MM-dd HH:mm:ss", java.util.Locale.US)
                    .format(new java.util.Date())).append('\n');
            sb.append("版本     : ").append(appVersionName()).append('\n');
            sb.append("设备     : ").append(Build.MANUFACTURER).append(' ').append(Build.MODEL)
              .append(" / Android ").append(Build.VERSION.RELEASE)
              .append(" (API ").append(Build.VERSION.SDK_INT).append(")\n");
            sb.append("WebView  : ").append(webViewVersion()).append('\n');
            sb.append("已装内核 : ").append(String.valueOf(KernelUpgrade.installedVersion(this))).append('\n');
            sb.append("服务状态 : ").append(state == null ? "?" : state).append('\n');
            sb.append("端口     : 127.0.0.1:").append(port).append('\n');
            sb.append("\n──── 原因 ────\n").append(msg == null ? "未知" : msg).append('\n');
            try {
                String first = DshService.getKeyError();
                if (first != null && !first.trim().isEmpty()) {
                    sb.append("\n──── 首条错误 ────\n").append(first.trim()).append('\n');
                }
            } catch (Throwable ignore) { }
            try {
                java.util.List<String> miss = KernelUpgrade.missingNestedPackages(this);
                if (!miss.isEmpty()) {
                    sb.append("\n──── 缺的子包 ────\n").append(miss).append('\n');
                }
            } catch (Throwable ignore) { }
            sb.append("\n──── dsh 最后输出 ────\n")
              .append(recent == null ? "(空)" : recent).append('\n');
            if (t != null) {
                java.io.StringWriter sw = new java.io.StringWriter();
                t.printStackTrace(new java.io.PrintWriter(sw));
                sb.append("\n──── 异常栈 ────\n").append(sw).append('\n');
            }
            if (output != null) {
                sb.append("\n──── 自检日志 ────\n").append(output.getText()).append('\n');
            }
            java.io.FileOutputStream fos = new java.io.FileOutputStream(f, false);
            try {
                fos.write(Env.redactSecrets(sb.toString()).getBytes("UTF-8"));
                fos.flush();
            } finally {
                fos.close();
            }
            Log.i(TAG, "失败报告已写入 " + f.getAbsolutePath()
                    + "（" + f.length() + " 字节）");
            return f.getAbsolutePath();
        } catch (Throwable e) {
            Log.w(TAG, "写失败报告失败", e);
            return null;
        }
    }

    /** 本 App 的 versionName（拿不到就 "?"）。 */
    private String appVersionName() {
        try {
            android.content.pm.PackageInfo pi = getPackageManager()
                    .getPackageInfo(getPackageName(), 0);
            return pi.versionName == null ? "?" : pi.versionName;
        } catch (Throwable e) {
            return "?";
        }
    }

    /** 「修复」按钮：先问一句再动手（会跑几分钟 npm）。 */
    private void confirmBootRepair() {
        final String ver = KernelUpgrade.installedVersion(this);
        Panels.alert(this)
                .setTitle("修复启动（不动会话）")
                .setMessage("会在容器里重新安装一遍 DSH 内核"
                        + (ver == null ? "（读不到已装版本，将装最新版）" : "（" + ver + "）")
                        + "。\n\n"
                        + "· 会话、API Key、白名单、你的文件都不动\n"
                        + "· 需要联网，一般 2~8 分钟，别锁屏\n"
                        + "· 装完自动重试启动\n\n"
                        + "如果还是不行：长按「重试」会清空容器 —— 历史对话会先自动备份到 /sdcard/.dsh-phone/backup/，"
                        + "备份失败则删掉就没了")
                .setPositiveButton("开始修复", (d, w) -> runBootRepair(ver))
                .setNegativeButton("取消", null)
                .show();
    }

    /** 真正动手：容器内重装内核 → 重跑自检。 */
    private void runBootRepair(final String ver) {
        if (output != null) output.setVisibility(View.VISIBLE);
        appendReport("\n🔧 修复启动：容器内重装 DSH 内核\n");
        new Thread(() -> {
            String target = ver;
            try {
                /*
                 * ① 先走快速修复（2026-11-07 用户反馈）：
                 *    这批用户缺的往往只是**一个子包**，而「修复」原来是整棵重装
                 *    90 个直接依赖 —— 慢网（用户报告里单次元数据 8.6 秒）根本走不完，
                 *    于是"点修复 → 又断在半路"。现在先离线换回旧树、再补缺的那个包，
                 *    几十秒就能好；只有快速修复也救不回来才整棵重装。
                 */
                appendReport("  ① 快速修复：旧内核 / 离线包 / 干净快照 / 只补缺的包\n");
                String quick = KernelUpgrade.selfHealKernel(getApplicationContext(),
                        line -> appendReport("    " + line + "\n"));
                if (quick == null) {
                    runOnUiThread(() -> {
                        appendReport("  ✅ 快速修复完成（没跑 npm），重新启动…\n");
                        Surface.emitAndFlush(this, "kernel", "「修复启动」用快速修复完成");
                        sForceFullTest = true;
                        startProvisioning("修复后重试");
                    });
                    return;
                }
                appendReport("  ① 快速修复没成：" + quick + "\n  ② 改为整棵重装（会跑 npm）\n");

                if (target == null || target.isEmpty()) {
                    KernelUpgrade.Tags tags = KernelUpgrade.fetchTags(this, true);
                    target = tags == null ? null : tags.newest();
                }
                if (target == null || target.isEmpty()) {
                    final String why = "查不到可安装的内核版本（网络不通？）";
                    runOnUiThread(() -> {
                        appendReport("  ❌ " + why + "\n");
                        android.widget.Toast.makeText(this, why,
                                android.widget.Toast.LENGTH_LONG).show();
                    });
                    return;
                }
                final String v = target;
                runOnUiThread(() -> appendReport("  目标版本: " + v + "\n"));
                KernelUpgrade.Progress prog =
                        line -> runOnUiThread(() -> appendReport("    " + line + "\n"));
                String err = KernelUpgrade.upgrade(getApplicationContext(), v, prog);
                if (err != null) {
                    final String e2 = err;
                    runOnUiThread(() -> {
                        appendReport("  ❌ 修复失败: " + e2 + "\n");
                        android.widget.Toast.makeText(this, "修复失败，可以再点一次或长按重试清空容器",
                                android.widget.Toast.LENGTH_LONG).show();
                    });
                    return;
                }
                /*
                 * ★ 第二档（2026-10-28，真机事故）：**版本号对、树是坏的**。
                 *
                 * npm 换版本时被打断会留下半截文件（真机日志里是
                 * `Invalid package config .../dsh-app-boot/package.json`）：
                 * package.json 里版本号已经是新的，但 dsh 一启动就崩。
                 * 只比版本号看不出来，必须真跑一次 `dsh --version`。
                 * 跑不通就整棵删掉重装 —— 只动 <global>/@deepseek-ai，会话不动。
                 */
                String probe = KernelUpgrade.probeKernel(getApplicationContext(), prog);
                if (probe != null) {
                    String p2 = probe;
                    this.runOnUiThread(() -> this.appendReport("  ?? 内核自检没过：" + p2 + "\n   → 改为整棵重装（几分钟，不动会话）…\n"));
                    String err2 = KernelUpgrade.repairKernel(this.getApplicationContext(), v, prog);
                    if (err2 != null) {
                        String e3 = err2;
                        this.runOnUiThread(() -> {
                            this.appendReport("  ? 整棵重装也失败: " + e3 + "\n");
                            Toast.makeText(this, "重装也失败，建议长按「重试」清空容器", Toast.LENGTH_LONG).show();
                        });
                        return;
                    }
                }
                this.runOnUiThread(() -> {
                    this.appendReport("  ? 内核已修复，重新启动…\n");
                    Surface.emitAndFlush(this, "kernel", "「修复启动」完成，内核已重装并跑通");
                    this.sForceFullTest = true;
                    this.startProvisioning("修复后重试");
                });
            }
            catch (Throwable e) {
                Log.e((String)TAG, (String)"boot repair failed", (Throwable)e);
                this.runOnUiThread(() -> this.appendReport("  ? 修复异常: " + e + "\n"));
            }
        }, "boot-repair").start();
    }

    private boolean disclaimerAccepted() {
        try {
            return this.getSharedPreferences("dsh_settings", 0).getBoolean("disclaimer_accepted_v1", false);
        }
        catch (Throwable t) {
            return true;
        }
    }

    private void showDisclaimerOnce(Runnable after) {
        this.runOnUiThread(() -> {
            block2: {
                try {
                    new AlertDialog.Builder(this).setTitle("使用前请先读这一段").setMessage("Tdsh 是第三方做的非官方封装：把 AI 跑在手机本地容器里，与任何官方产品、公司都没有关系，也不代表它们。\n\n只能用于合法用途。以下这些一律不要用它做：\n· 代刷课、代签到、代考、抢课 —— 学术不端，学校会处分；\n· 开盒、买卖个人信息、爬取个人数据 —— 刑事犯罪；\n· 跑分洗钱、诈骗话术、钓鱼、外挂、赌博引流 —— 刑事犯罪；\n· 任何未经授权操作他人设备、账号的行为。\n\n用它做违法的事，后果由使用者自己承担，与作者无关。\n\n你的 API Key、对话与数据都只在这台手机上；本 App 不收集、不上传任何内容（用途判断这类检查也都在本机完成）。\n\n继续使用即表示你已阅读并同意以上内容。").setCancelable(false).setPositiveButton("我已阅读并同意", (d, w) -> {
                        try {
                            this.getSharedPreferences("dsh_settings", 0).edit().putBoolean("disclaimer_accepted_v1", true).apply();
                            this.appendReport("  · 用户已确认首次免责声明\n");
                        }
                        catch (Throwable throwable) {
                            // empty catch block
                        }
                        if (after != null) {
                            after.run();
                        }
                    }).show();
                }
                catch (Throwable t) {
                    Log.w((String)TAG, (String)"免责声明弹窗失败", (Throwable)t);
                    if (after == null) break block2;
                    after.run();
                }
            }
        });
    }

    private void maybeShowChangelog() {
        if (sChangelogShown) {
            return;
        }
        if (!this.disclaimerAccepted()) {
            this.showDisclaimerOnce(this::maybeShowChangelog);
            return;
        }
        try {
            int now = this.appVersionCode();
            if (now <= 0) {
                return;
            }
            SharedPreferences p = this.getSharedPreferences("dsh_settings", 0);
            int seen = p.getInt("seen_version_code", 0);
            if (seen >= now) {
                sChangelogShown = true;
                return;
            }
            List<Changelog.Entry> notes = Changelog.since(seen);
            Changelog.Entry cur = Changelog.current();
            if (notes.isEmpty() || cur == null) {
                sChangelogShown = true;
                return;
            }
            if (this.isFinishing()) {
                return;
            }
            if (Build.VERSION.SDK_INT >= 17 && this.isDestroyed()) {
                return;
            }
            sChangelogShown = true;
            p.edit().putInt("seen_version_code", now).apply();
            StringBuilder sb = new StringBuilder();
            for (Changelog.Entry e : notes) {
                if (notes.size() > 1) {
                    sb.append("v").append(e.version).append('\n');
                }
                for (String item : e.items) {
                    sb.append("· ").append(item.replace("**", SIMULATE_OLD_WEBVIEW)).append('\n');
                }
                sb.append('\n');
            }
            sb.append(seen <= 0 ? "（这条提示只出现一次，以后可在「设置 → 手机权限 → 更新日志」里翻）" : "（从第 " + seen + " 版升上来的，这条提示只出现一次）");
            this.appendReport("  · 首次进入 v" + cur.version + "（第 " + now + " 版，上次 " + (seen <= 0 ? "未记录" : String.valueOf(seen)) + "），已展示更新内容\n");
            Log.i((String)TAG, (String)("展示更新日志 v" + cur.version + " seen=" + seen));
            new AlertDialog.Builder(this).setTitle((seen <= 0 ? "欢迎使用 " + BuildConfig.APP_BRAND + " · v" + cur.version : BuildConfig.APP_BRAND + " 已更新到 v" + cur.version)).setMessage(sb.toString()).setPositiveButton("知道了", null).setNeutralButton("全部更新日志", (d, w) -> {
                try {
                    this.startActivity(new Intent(this, ChangelogActivity.class));
                }
                catch (Throwable t) {
                    Log.w((String)TAG, (String)"打开更新日志页失败", (Throwable)t);
                }
            }).show();
        }
        catch (Throwable t) {
            Log.w((String)TAG, (String)"maybeShowChangelog failed", (Throwable)t);
        }
    }

    private static boolean didCrashCompat(RenderProcessGoneDetail d) {
        if (d == null || Build.VERSION.SDK_INT < 26) {
            return false;
        }
        return d.didCrash();
    }

    private void onProvisionStarted() {
        this.sLastFailure = null;
        this.runOnUiThread(() -> {
            if (this.retryButton != null) {
                this.retryButton.setVisibility(View.GONE);
            }
            this.output.setVisibility(View.VISIBLE);
        });
    }

    public void onBackPressed() {
        if (this.webView == null) {
            super.onBackPressed();
            return;
        }
        String cur = null;
        try {
            cur = this.webView.getUrl();
        }
        catch (Throwable throwable) {
            // empty catch block
        }
        if (!this.isDshAppUrl(cur)) {
            String home;
            this.appendReport("  · 返回键：界面停在非 DSH 的文档上（" + cur + "），已拉回 DSH\n");
            Log.w((String)TAG, (String)("返回键发现界面停在非 DSH 文档，拉回 DSH: " + cur));
            String string = home = DshService.getUrl() != null ? DshService.getUrl() : this.dshUrl;
            if (home != null) {
                this.webView.loadUrl(home);
                Toast.makeText(this, "已回到 DSH", Toast.LENGTH_SHORT).show();
                return;
            }
        }
        this.webView.evaluateJavascript("(function(){try{return window.__dshHandleBack?window.__dshHandleBack():'false';}catch(e){return 'false';}})()", value -> {
            if (value != null && value.contains("true")) {
                return;
            }
            this.confirmExit();
        });
    }

    private void confirmExit() {
        long now = System.currentTimeMillis();
        if (now - this.lastBackAt < 2000L) {
            super.onBackPressed();
            return;
        }
        this.lastBackAt = now;
        Toast.makeText(this, "再按一次返回退出", Toast.LENGTH_SHORT).show();
    }

    private boolean isLocalOrigin(Uri origin) {
        if (origin == null) {
            return false;
        }
        String host = origin.getHost();
        if (host == null) {
            return false;
        }
        return "127.0.0.1".equals(host) || "localhost".equals(host) || "::1".equals(host);
    }

    private boolean isDshDocument(String url) {
        if (url == null || url.isEmpty() || url.startsWith("about:")) {
            return true;
        }
        if (url.startsWith("blob:") || url.startsWith("data:") || url.startsWith("file:")) {
            return false;
        }
        try {
            return this.isLocalOrigin(Uri.parse((String)url));
        }
        catch (Throwable t) {
            return false;
        }
    }

    private boolean isDshAppUrl(String url) {
        if (!this.isDshDocument(url)) {
            return false;
        }
        int want = this.dshPort();
        if (want <= 0) {
            return true;
        }
        try {
            int got = Uri.parse((String)url).getPort();
            return got <= 0 || got == want;
        }
        catch (Throwable t) {
            return true;
        }
    }

    private int dshPort() {
        String u;
        String string = u = DshService.getUrl() != null ? DshService.getUrl() : this.dshUrl;
        if (u == null) {
            return -1;
        }
        try {
            return Uri.parse((String)u).getPort();
        }
        catch (Throwable t) {
            return -1;
        }
    }

    /*
     * WARNING - Removed try catching itself - possible behaviour change.
     * Loose catch block
     */
    /**
     * 老 WebView 的兜底：把从 DSH 拿到的 JS 过一遍 {@link JsCompat}，提前改写它不认识的语法。
     *
     * <p>【2026-11-01 重写】上一版这段是从反编译回来的（源码被脚本误删后恢复），
     * CFR 把 try/finally 拆成了 block 标签 + 松散 catch，编译不过。这里按原逻辑重写成
     * 干净的 try/catch/finally —— 行为与 0.4.9.19 一致：
     * 取不到 / 非 200 / 超大 / 有歧义 → 一律返回 null 交回 WebView 自己加载。
     */
    private WebResourceResponse maybeServeRewrittenJs(WebResourceRequest request) {
        if (!jsCompatRewrite || request == null) return null;
        Uri uri = request.getUrl();
        if (uri == null || !isLocalOrigin(uri)) return null;
        String path = uri.getPath();
        if (path == null || !path.endsWith(".js")) return null;
        String method = request.getMethod();
        if (method != null && !"GET".equalsIgnoreCase(method)) return null;

        HttpURLConnection conn = null;
        try {
            conn = (HttpURLConnection) new URL(uri.toString()).openConnection();
            conn.setConnectTimeout(15000);
            conn.setReadTimeout(30000);
            conn.setRequestProperty("Accept-Encoding", "identity");
            String cookie = CookieManager.getInstance().getCookie(uri.toString());
            if (cookie != null && !cookie.isEmpty()) {
                conn.setRequestProperty("Cookie", cookie);
            }
            int code = conn.getResponseCode();
            if (code != 200) {
                appendReport("  [旧WebView兼容] " + path + " 取回 HTTP " + code + "，本次不改写\n");
                return null;
            }
            byte[] raw = readCapped(conn.getInputStream(), 0x300000);
            if (raw == null) {
                appendReport("  [旧WebView兼容] " + path + " 超过 3MB，跳过改写\n");
                return null;
            }
            String js = new String(raw, StandardCharsets.UTF_8);
            JsCompat.Result r = JsCompat.rewrite(js);
            if (r.ambiguous) {
                appendReport("  [旧WebView兼容] " + path
                        + " 扫描遇到歧义，为安全起见原样加载（界面可能仍然空白）\n");
                return null;
            }
            byte[] body;
            if (r.count > 0) {
                body = r.code.getBytes(StandardCharsets.UTF_8);
                appendReport("  [旧WebView兼容] " + path + " 已改写 static block " + r.count
                        + " 处（本机 WebView Chrome/" + currentWebViewMajorText() + " 不认识这个语法）\n");
                Log.i(TAG, "JsCompat: " + path + " 改写 " + r.count + " 处");
            } else {
                body = raw;
            }
            WebResourceResponse resp = new WebResourceResponse(
                    "application/javascript", "utf-8", new ByteArrayInputStream(body));
            if (Build.VERSION.SDK_INT >= 21) {
                HashMap<String, String> h = new HashMap<>();
                h.put("Cache-Control", "max-age=86400");
                resp.setResponseHeaders(h);
            }
            return resp;
        } catch (Throwable t) {
            Log.w(TAG, "改写 JS 资源失败，交回 WebView 自己加载: " + uri, t);
            appendReport("  [旧WebView兼容] " + path + " 改写失败（"
                    + t.getClass().getSimpleName() + "），交回系统加载\n");
            return null;
        } finally {
            if (conn != null) {
                try { conn.disconnect(); } catch (Throwable ignore) { }
            }
        }
    }

    /*
     * WARNING - Removed try catching itself - possible behaviour change.
     */
    private byte[] readCapped(InputStream in, int cap) throws IOException {
        try {
            int n;
            ByteArrayOutputStream bos = new ByteArrayOutputStream(65536);
            byte[] buf = new byte[32768];
            while ((n = in.read(buf)) > 0) {
                if (bos.size() + n > cap) {
                    byte[] byArray = null;
                    return byArray;
                }
                bos.write(buf, 0, n);
            }
            byte[] byArray = bos.toByteArray();
            return byArray;
        }
        finally {
            try {
                in.close();
            }
            catch (Throwable throwable) {}
        }
    }

    private int detectWebViewMajor() {
        try {
            Matcher m;
            String ua = null;
            if (this.webView != null) {
                ua = this.webView.getSettings().getUserAgentString();
            }
            if (ua == null || ua.isEmpty()) {
                ua = WebSettings.getDefaultUserAgent(this);
            }
            if ((m = Pattern.compile("Chrome/([0-9]+)").matcher(ua == null ? SIMULATE_OLD_WEBVIEW : ua)).find()) {
                return Integer.parseInt(m.group(1));
            }
        }
        catch (Throwable t) {
            Log.w((String)TAG, (String)"读 WebView UA 失败", (Throwable)t);
        }
        return -1;
    }

    private String currentWebViewMajorText() {
        int v = this.webViewMajor > 0 ? this.webViewMajor : this.webViewMajorFromUa;
        return v > 0 ? String.valueOf(v) : "?";
    }

    private boolean handleExternalNavigation(Uri uri, boolean isMainFrame) {
        if (uri == null) {
            return false;
        }
        String scheme = uri.getScheme();
        if (scheme == null) {
            return false;
        }
        if (!"http".equals(scheme = scheme.toLowerCase()) && !"https".equals(scheme)) {
            return false;
        }
        if (this.isLocalOrigin(uri) && this.isDshAppUrl(uri.toString())) {
            return false;
        }
        if (!isMainFrame) {
            return false;
        }
        boolean foreignLocal = this.isLocalOrigin(uri);
        Log.i((String)TAG, (String)((foreignLocal ? "本机其它服务（非 DSH）" : "外部链接") + "交给系统浏览器: " + uri));
        this.appendReport("  · " + (foreignLocal ? "本机其它服务（不是 DSH）" : "外部链接") + "交给系统浏览器打开：" + uri + "\n");
        try {
            Intent view = new Intent("android.intent.action.VIEW", uri);
            view.addCategory("android.intent.category.BROWSABLE");
            this.startActivity(view);
        }
        catch (Throwable t) {
            Log.w((String)TAG, (String)"没有浏览器能打开这个链接", (Throwable)t);
            Toast.makeText(this, "这台设备上没有能打开该链接的浏览器", Toast.LENGTH_LONG).show();
        }
        return true;
    }

    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode == REQ_CAMERA_PERM) {
            boolean camOk = grantResults != null && grantResults.length > 0 && grantResults[0] == 0;
            ValueCallback<Uri[]> camCb = this.pendingFileChooser;
            if (camOk) {
                // 授权后拉起相机；拉不起来就退回普通选择器，回调仍由选择器的结果去答复
                if (camCb != null && !launchCamera()) {
                    try {
                        startActivityForResult(Attach.buildIntent(null), REQ_FILE);
                    } catch (Throwable t) {
                        Log.w(TAG, "相机与文件选择器都拉不起来", t);
                        this.pendingFileChooser = null;
                        camCb.onReceiveValue(null);
                    }
                }
            } else {
                this.pendingFileChooser = null;
                if (camCb != null) {
                    camCb.onReceiveValue(null);
                }
                Toast.makeText(this, "没有相机权限，请在系统设置里授权后再拍照", Toast.LENGTH_LONG).show();
            }
            return;
        }
        if (requestCode == REQ_NOTIF) {
            boolean enabled = isAppNotificationsEnabled();
            if (!enabled) {
                // targetSdk 28 在部分 Android 13+ 系统上 requestPermissions 会静默返回拒绝，改跳系统通知设置页让用户一键打开
                openAppNotificationSettings();
            } else {
                pendingNotifPerm = false;
                dispatchNotifPermToWeb("granted");
            }
            return;
        }
        if (requestCode != 1003) {
            return;
        }
        boolean ok = grantResults != null && grantResults.length > 0 && grantResults[0] == 0;
        PermissionRequest req = this.pendingMicRequest;
        this.pendingMicRequest = null;
        if (req == null) {
            return;
        }
        try {
            if (ok) {
                req.grant(new String[]{"android.webkit.resource.AUDIO_CAPTURE"});
            } else {
                req.deny();
            }
        }
        catch (Throwable t) {
            Log.w((String)TAG, (String)"答复麦克风请求失败", (Throwable)t);
        }
    }

    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        if (requestCode == REQ_SPLASH_HTML) {
            if (resultCode == RESULT_OK && data != null && data.getData() != null) {
                String err = CustomSplash.importFromUri(this, data.getData(), true);
                toast(err == null
                        ? "已上传并启用自定义 HTML 开屏（下次启动生效，可在手机权限页预览）"
                        : "上传失败：" + err);
            }
            return;
        }
        if (Env.IS_SU && requestCode == REQ_QR_SCAN) {
            String qr = (resultCode == RESULT_OK && data != null) ? data.getStringExtra("qr") : null;
            deliverQrScanResult(qr);
            return;
        }
        if (requestCode == REQ_CAMERA) {
            // 先把 pending 状态取出并清空，再答复：保证 pendingFileChooser 的回调只会被调用一次
            ValueCallback<Uri[]> camCb = this.pendingFileChooser;
            this.pendingFileChooser = null;
            File camFile = this.pendingCameraFile;
            Uri camUri = this.pendingCameraUri;
            this.pendingCameraFile = null;
            this.pendingCameraUri = null;
            if (camCb == null) {
                return;
            }
            Uri[] camResult = null;
            try {
                if (resultCode == RESULT_OK && camFile != null && camUri != null
                        && camFile.exists() && camFile.length() > 0) {
                    camResult = new Uri[]{camUri};
                }
            } catch (Throwable t) {
                Log.w(TAG, "读取拍照结果失败", t);
            }
            camCb.onReceiveValue(camResult);
            return;
        }
        if (requestCode == 1002) {
            ValueCallback<Uri[]> cb = this.pendingFileChooser;
            this.pendingFileChooser = null;
            if (cb == null) {
                return;
            }
            new Thread(() -> {
                Uri[] results = null;
                try {
                    results = Attach.stageForWebView(this, Attach.collect(this, resultCode, data));
                }
                catch (Throwable t) {
                    Log.w((String)TAG, (String)"处理文件选择结果失败", (Throwable)t);
                }
                Uri[] done = results;
                this.runOnUiThread(() -> cb.onReceiveValue(done));
            }, "attach-stage").start();
            return;
        }
        super.onActivityResult(requestCode, resultCode, data);
    }

    private void requestStoragePermissions() {
        if (Build.VERSION.SDK_INT < 23) {
            return;
        }
        if (this.checkSelfPermission("android.permission.READ_EXTERNAL_STORAGE") != android.content.pm.PackageManager.PERMISSION_GRANTED) {
            this.requestPermissions(new String[]{"android.permission.READ_EXTERNAL_STORAGE", "android.permission.WRITE_EXTERNAL_STORAGE"}, 1001);
        }
    }

    private boolean sSelectorHandledThisLaunch = false;

    private void startProvisioning(String trigger) {
        if (!sSelectorHandledThisLaunch && RuntimeRegistry.shouldPromptSelectorOnForegroundLaunch(this)) {
            sSelectorHandledThisLaunch = true;
            runOnUiThread(() -> {
                if (isFinishing() || isDestroyed()) {
                    startProvisioning(trigger);
                    return;
                }
                ContainerSelectorDialog.show(MainActivity.this, (mode, ask) -> startProvisioning(trigger));
            });
            return;
        }
        if (!sProvisioning.compareAndSet(false, true)) {
            this.appendReport("  [跳过] 已有初始化流程在跑（触发源: " + trigger + "）\n");
            return;
        }
        Surface.emit(this, "app", "开始初始化（触发源：" + trigger + "）");
        try {
            File base = new File(this.getFilesDir(), "probe");
            base.mkdirs();
            if (this.reportFile == null) {
                this.reportFile = new File(base, "report.txt");
            }
            sReportFile = this.reportFile;
        }
        catch (Throwable base) {
            // empty catch block
        }
        mark("开始初始化（" + trigger + "）");
        this.appendReport("\n--- 开始初始化（触发源: " + trigger + "）---\n");
        if (!this.sForceFullTest && DshService.isAlive() && DshService.getUrl() != null
                && this.isContainerReady() && this.stampValid()
                && !KernelUpgrade.bundledNewer(this)
                && KernelUpgrade.missingNestedPackages(this).isEmpty()
                && portReachable(DshService.getUrl())) {
            String u = DshService.getUrl();
            this.appendReport("  ? 秒开：dsh 已在运行（" + u + "），跳过自检与起服务\n");
            this.bootSelfTestMs = this.bootEl();
            this.bootUrlMs = this.bootEl();
            Surface.emit(this, "app", "秒开启动（dsh 已在运行，跳过初始化）");
            this.splashProgress(0.85f);
            this.runOnUiThread(() -> this.onServerReady(u));
            sProvisioning.set(false);
            return;
        }
        this.onProvisionStarted();
        this.startElapsedTicker();
        new Thread(() -> {
            try {
                this.runAllTests();
            }
            catch (Throwable t) {
                this.onProvisionFailed(t);
            }
            finally {
                this.stopElapsedTicker();
                sProvisioning.set(false);
            }
        }, "dsh-provision").start();
    }

    private void wipeContainerAndRetry() {
        if (sProvisioning.get()) {
            Toast.makeText(this, "初始化正在进行中，请稍候", Toast.LENGTH_SHORT).show();
            return;
        }
        new Thread(() -> {
            try {
                String bak;
                try {
                    SessionBackup.Result r = SessionBackup.run(this, "pre-wipe");
                    bak = "已先备份 " + r.sessions + " 个会话 / " + r.archived + " 个归档 → " + r.dir.getAbsolutePath();
                }
                catch (Throwable t) {
                    bak = "?? 备份失败（" + t + "），本次历史将无法恢复";
                }
                this.appendReport("  [重置] " + bak + "\n");
                Surface.emitAndFlush(this, "app", "清空容器重新初始化（" + bak + "）");
                File base = Env.base(this);
                Env.deleteRecursively(new File(base, "rootfs"));
                Env.deleteRecursively(new File(base, "staticroot"));
                Env.deleteRecursively(new File(base, "ubuntu-base-arm64.tar.gz"));
                Env.deleteRecursively(new File(base, "ubuntu-base-arm64.tar.gz.part"));
                for (File f : new File(base, "opt").listFiles()) {
                    if (!f.getName().startsWith("node-")) continue;
                    Env.deleteRecursively(f);
                }
                this.appendReport("  [重置] 已清空容器，准备重新下载\n");
            }
            catch (Throwable t) {
                Log.w((String)TAG, (String)"wipe failed", (Throwable)t);
            }
            this.runOnUiThread(() -> {
                this.output.setText("已清空容器，正在重新初始化…\n");
                this.startProvisioning("清空后重来");
            });
        }, "wipe-container").start();
    }

    private String startWebAndWait() {
        StringBuilder t10 = new StringBuilder();
        mark("开始启动 dsh web");
        this.bootSelfTestMs = this.bootEl();
        this.progress(t10, "  启动前台服务（App 退到后台也能存活）…\n");
        this.startDshService();
        this.runOnUiThread(() -> this.statusBar.setText(BuildConfig.APP_BRAND + " · 正在启动 dsh web…"));
        this.awaitUrl();
        this.bootUrlMs = this.bootEl();
        mark("dsh web 就绪（awaitUrl 返回）");
        this.appendReport("Phase 2 · 前台服务启动\n" + t10 + "\n");
        return t10.append('\n').toString();
    }


    /**
     * 启动 dsh **之前**的内核体检（0.4.9.20 起：只体检 + 离线修复，**绝不自动联网重装**）。
     *
     * <h3>为什么不再自动跑 npm</h3>
     * 2026-10-31 真机事故：启动时自动调 {@link KernelUpgrade#repairKernel}，
     * 它在容器里先 {@code rm -rf} 旧内核树，而 proot 对部分文件报 ENOSYS、半途失败
     * —— 内核被删成半截，"修一次"反而把 App 修成了起不来。
     *
     * <p>现在这条路只做两件**安全**的事：① 有离线内核包就解压重建；
     * ② 有健康快照就回滚。两条都不通就如实报告，把"要不要联网重装"
     * 交给用户（容器终端 → 深度修复）。
     *
     * @param log 启动日志（会显示在初始化页）
     */
    private void alignKernelBeforeStart(StringBuilder log) {
        try {
            /*
             * 正在装内核 → 一律不插手（2026-11-10 用户报告：npm 还在跑，
             * 这边的"启动前对齐"就判内核坏了，去删树 / 换快照，把 npm 的成果毁掉）。
             */
            if (KernelUpgrade.installInProgress(this)) {
                progress(log, "  内核正在安装中，跳过启动前对齐（不打断 npm）\n");
                return;
            }
            /*
             * 先收尾「上一次升级被系统杀掉」（2026-11-06 用户反馈"升级后内核异常"）。
             * 有 @deepseek-ai.prev 就说明上次 npm 没装完，这时新树是半截的
             * （package.json 已写成新版本号、文件却缺），一启动就崩在
             * node:internal/modules/esm/resolve；没有 .prev 时这里只是一次目录检查，
             * 不占启动时间。
             */
            String rec = KernelUpgrade.recoverInterrupted(this,
                    line -> progress(log, "    " + line + "\n"));
            if (rec != null) progress(log, "  ⚠️ 上次中断的升级没收尾：" + rec + "\n");
            String cur = KernelUpgrade.installedVersion(this);
            if (cur == null) return;                  // 还没装内核 → 交给首次安装路径
            android.content.SharedPreferences sp =
                    getSharedPreferences(DshService.PREFS, MODE_PRIVATE);
            if (sp.getInt(KEY_KERNEL_ALIGN, -1) == appVersionCode()) return;   // 本版试过
            if (sp.getInt(KEY_KERNEL_ALIGN_FAIL, 0) >= 3) return;              // 连败 3 次就住手
            sp.edit().putInt(KEY_KERNEL_ALIGN, appVersionCode()).apply();

            /*
             * 快速纯 Java 完整性检查（优化初始化时间）：
             * 若 node / dsh 可执行入口与核心 package.json 完好且没有刚刚触发过中断恢复，
             * 直接放行，省去一次额外的 proot + Node 冷启动（约 2–4 秒）；
             * 即使万一运行时报错，awaitUrl 里仍有 fatalKernelError + 离线修复兜底。
             */
            File rootfsDir = new File(Env.base(this), "rootfs");
            File nodeBin = new File(rootfsDir, "opt/" + Env.NODE_DIR + "/bin/node");
            File dshBin = new File(rootfsDir, "opt/" + Env.NODE_DIR + "/bin/dsh");
            File dshPkg = new File(rootfsDir, "opt/" + Env.NODE_DIR
                    + "/lib/node_modules/@deepseek-ai/dsh/package.json");
            if (rec == null && nodeBin.exists() && dshBin.exists()
                    && dshPkg.isFile() && dshPkg.length() > 32) {
                progress(log, "  内核快速校验通过（" + cur + "）\n");
                return;
            }

            progress(log, "  内核自检…（" + (cur == null ? "版本读不到" : cur) + "）\n");
            String probe = KernelUpgrade.probeKernel(this, line -> progress(log, "    " + line + "\n"));
            /*
             * 2026-11-05：版本锁删干净后，这里**只认"能不能跑"**，不再比版本号。
             * 原来 probe 通过但版本 ≠ 常量时，还会打一大段"版本不等于目标"的报告，
             * 纯属噪音，而且会让用户以为内核有问题。
             */
            if (probe == null) return;                // 能跑 → 好的，不用动

            progress(log, "  ⚠️ 内核跑不起来（" + firstLine(probe) + "）→ 先试离线修复…\n");
            appendReport("\n🔧 内核树损坏（" + firstLine(probe) + "）→ 离线修复\n");
            // 只认**与随包基线同版本**的离线包（2026-11-25：真机上有 304 MB 的 rc.1 老包，
            // 拿它修内核等于把用户降回坏版本，还会盖掉刚装好的 rc.5）
            if (KernelUpgrade.hasOfflinePkg() && KernelUpgrade.offlinePkgFresh()) {
                progress(log, "  用离线内核包重建（不联网、不跑 npm）…\n");
                String err = KernelUpgrade.installFromTgz(getApplicationContext(),
                        KernelUpgrade.offlinePkg(), line -> progress(log, "    " + line + "\n"));
                if (err == null && KernelUpgrade.probeKernel(this,
                        line -> progress(log, "    " + line + "\n")) == null) {
                    KernelUpgrade.dropBrokenTree(getApplicationContext());
                    sp.edit().putInt(KEY_KERNEL_ALIGN_FAIL, 0).apply();
                    progress(log, "  ✅ 内核已用离线包修好\n");
                    appendReport("  ✅ 内核已用离线包修好（"
                            + KernelUpgrade.installedVersion(this) + "）\n");
                    return;
                }
                progress(log, "  离线包没修好：" + firstLine(err == null ? "自检仍失败" : err) + "\n");
            } else {
                progress(log, "  没有离线内核包（/sdcard/.dsh-phone/kernel.tgz）\n");
            }
            if (Healthy.hasKernelBackup(this)) {
                progress(log, "  试健康快照回滚（不联网）…\n");
                String err = Healthy.restoreKernel(this, line -> progress(log, "    " + line + "\n"));
                if (err == null && KernelUpgrade.probeKernel(this,
                        line -> progress(log, "    " + line + "\n")) == null) {
                    sp.edit().putInt(KEY_KERNEL_ALIGN_FAIL, 0).apply();
                    progress(log, "  ✅ 内核已从快照回滚\n");
                    appendReport("  ✅ 内核已从快照回滚\n");
                    return;
                }
                progress(log, "  快照回滚没修好：" + firstLine(err == null ? "自检仍失败" : err) + "\n");
            }
            sp.edit().putInt(KEY_KERNEL_ALIGN_FAIL,
                    sp.getInt(KEY_KERNEL_ALIGN_FAIL, 0) + 1).apply();
            progress(log, "  ⚠️ 内核仍不可用：到「容器终端 → 深度修复」处理（那里才会联网重装）\n");
            appendReport("  ❌ 内核仍不可用：离线包/快照都没修好\n");
        } catch (Throwable t) {
            Log.w(TAG, "内核对齐跳过", t);
        }
    }

    /** 自检通过的标记文件，内容是本 App 的 versionCode。 */
    private File verifiedStamp() {
        return new File(new File(getFilesDir(), "probe"), "verified.stamp");
    }

    private int appVersionCode() {
        try {
            return getPackageManager().getPackageInfo(getPackageName(), 0).versionCode;
        } catch (Throwable t) {
            return -1;
        }
    }

    /**
     * 自检标记有效判定（优化初始化时间）：
     * 只要本机已经完整通过过一次环境自检（stamp 非空）且容器文件完好，
     * 覆盖升级后不必再重跑 11 项 proot 探针（随包插件和钩子在 DshService 启动时自动幂等更新）；
     * 若用户点手动「重试」则通过 sForceFullTest 强制完整复检。
     */
    private boolean stampValid() {
        try {
            File f = verifiedStamp();
            if (!f.exists()) return false;
            java.io.BufferedReader br = new java.io.BufferedReader(
                    new java.io.InputStreamReader(new java.io.FileInputStream(f), "UTF-8"));
            try {
                String s = br.readLine();
                if (s == null || s.trim().isEmpty()) return false;
                String cur = String.valueOf(appVersionCode());
                if (!s.trim().equals(cur)) {
                    markVerified();
                }
                return true;
            } finally {
                br.close();
            }
        } catch (Throwable t) {
            return false;
        }
    }

    private void markVerified() {
        try {
            File f = verifiedStamp();
            //noinspection ResultOfMethodCallIgnored
            f.getParentFile().mkdirs();
            java.io.FileOutputStream os = new java.io.FileOutputStream(f);
            try {
                os.write(String.valueOf(appVersionCode()).getBytes("UTF-8"));
            } finally {
                os.close();
            }
        } catch (Throwable t) {
            // 写不进去只是"下次还得自检一遍"，不该影响功能
            Log.w(TAG, "写自检标记失败", t);
        }
    }

    private void runAllTests() {
        StringBuilder r = new StringBuilder();
        File base = new File(getFilesDir(), "probe");
        //noinspection ResultOfMethodCallIgnored
        base.mkdirs();

        // 实测发现：OriginOS 上 logcat 缓冲会被系统清掉，不再可靠。
        // 所以把报告同时写进本 App 自己的沙箱文件，用
        //   adb exec-out run-as com.dshmobile.probe cat files/probe/report.txt
        // 读取（只读，不触碰任何其它数据）。
        reportFile = new File(base, "report.txt");
        appendReport("=== DSH Mobile Phase 0 probe ===\n"
                + "Android " + Build.VERSION.RELEASE + " (API " + Build.VERSION.SDK_INT + ")\n"
                + "device " + Build.MANUFACTURER + " " + Build.MODEL
                + "  abi=" + Build.SUPPORTED_ABIS[0] + "\n\n");

        /*
         * ★ 内核体检/对齐放在**所有探针之前**。
         *
         * 为什么不能等 Phase 2：内核树坏掉时（真机上是
         * `Invalid package config .../dsh-app-boot/package.json`），
         * 下面 TEST 9 里的 `dsh --version` 就会失败 → 自检直接判"初始化失败"，
         * 根本走不到 Phase 2 —— 而修复时机原本在 Phase 2，等于永远轮不到它。
         * 所以：容器在的话先验一次内核，坏了就整棵重装（只动 <global>/@deepseek-ai）。
         */
        if (isContainerReady()) {
            StringBuilder fixLog = new StringBuilder();
            /*
             * 先补可执行位（秒级）—— 离线包/快照解出来的内核树默认 0644，
             * 表现为 `/opt/.../bin/dsh: Permission denied`（2026-11-05 大量用户卡初始化）。
             * 放在所有判断之前：即使下面一步都不做，dsh 也能跑起来。
             */
            try {
                int fx = KernelUpgrade.repairExecBits(this);
                if (fx > 0) fixLog.append("  已补回 ").append(fx).append(" 个入口的可执行位\n");
            } catch (Throwable ignore) { }
            /*
             * 随包内核优先（2026-11-05）：容器里的内核比随包的旧，就直接离线覆盖。
             *
             * 起因：去掉版本锁之后修内核走 `npm install -g`（不指定版本），
             * registry 的 latest 是 0.2.1-rc.5 —— 比随包的 0.2.2-rc.1 还旧，
             * 结果界面退回老外壳（侧栏常驻列、设置页挤成一团），还白等十几分钟。
             * 现在只在"比随包的旧"时动手，用户自己装得更新就一概不碰。
             */
            try {
                boolean needUpgrade = KernelUpgrade.bundledNewer(this);
                java.util.List<String> missingPkgs = KernelUpgrade.missingNestedPackages(this);
                if (needUpgrade || !missingPkgs.isEmpty()) {
                    android.content.SharedPreferences spk = getSharedPreferences(DshService.PREFS, MODE_PRIVATE);
                    String target = KernelUpgrade.BUNDLED_VERSION;
                    int tries = spk.getInt("pure_kernel_tries_" + target, 0);
                    // 缺失原生扩展（如 node-addon-system-linux-arm64）必补；旧内核升级最多尝试 2 次防死循环
                    if (!missingPkgs.isEmpty() || tries < 2) {
                        // ⚠️ 新内核装完前绝不进入 DSH 界面：收起遮挡动画，停留在初始化界面实时展示进度
                        runOnUiThread(() -> {
                            dismissSplash();
                            statusBar.setText(BuildConfig.APP_BRAND + " · 正在更新内核至 " + target + "（完成后再进入界面）");
                        });
                        DshService.stopForKernelUpgrade(this);
                        splashProgress(0.26f);

                        // 升级前先备份会话，确保用户数据零丢失
                        try {
                            SessionBackup.Result bak = SessionBackup.run(getApplicationContext(), "pre-kernel-" + target);
                            liveProgress("  📦 升级前已自动备份 " + bak.sessions + " 个会话 / "
                                    + bak.archived + " 个归档（数据安全保留）\n");
                        } catch (Throwable bt) {
                            liveProgress("  · 跳过会话备份（原有会话目录不动）\n");
                        }

                        if (!needUpgrade && !missingPkgs.isEmpty()) {
                            liveProgress("  🔧 检测到内核缺失组件（" + missingPkgs.size() + " 项："
                                    + missingPkgs.subList(0, Math.min(3, missingPkgs.size()))
                                    + "）→ 正在精准补齐…\n");
                            splashProgress(0.45f);
                            String fillErr = KernelUpgrade.fillMissingPackages(getApplicationContext(),
                                    line -> liveProgress("    " + line + "\n"));
                            if (fillErr != null || !KernelUpgrade.missingNestedPackages(this).isEmpty()) {
                                liveProgress("  · 精准补齐未完全成功，改为完整重装 " + target + "…\n");
                                String repErr = KernelUpgrade.repairKernel(getApplicationContext(), target,
                                        line -> liveProgress("    " + line + "\n"));
                                liveProgress(repErr == null
                                        ? "  ✅ 内核 " + target + " 已修复完成，正在启动 DSH…\n"
                                        : "  ⚠ 内核修复未完成：" + firstLine(repErr) + "\n");
                            } else {
                                KernelUpgrade.repairExecBits(getApplicationContext());
                                liveProgress("  ✅ 缺失组件已补齐，正在启动 DSH…\n");
                            }
                            splashProgress(0.75f);
                        } else if (KernelUpgrade.offlinePkg().isFile() && KernelUpgrade.offlinePkgFresh()) {
                            liveProgress("  🚀 发现离线新内核包 " + target + "，正在快速解压安装…\n");
                            splashProgress(0.45f);
                            String err = KernelUpgrade.installFromTgz(this, KernelUpgrade.offlinePkg(),
                                    line -> liveProgress("    " + line + "\n"));
                            if (err == null) {
                                KernelUpgrade.repairExecBits(getApplicationContext());
                                spk.edit().putInt("pure_kernel_tries_" + target, 0).apply();
                                liveProgress("  ✅ 随包内核 " + target + " 已就位\n");
                            } else {
                                liveProgress("  ❌ 离线内核安装失败：" + firstLine(err) + "\n");
                            }
                            splashProgress(0.75f);
                        } else {
                            spk.edit().putInt("pure_kernel_tries_" + target, tries + 1).apply();
                            liveProgress("  🚀 检测到旧内核 " + KernelUpgrade.installedVersion(this)
                                    + " → 正在自动升级至 " + target + "（升级完成前不会进入 DSH，请稍候）…\n");
                            splashProgress(0.30f);
                            String err;
                            if (PureKernelInstall.supportsVersion(this, target)) {
                                err = PureKernelInstall.install(getApplicationContext(),
                                        new PureKernelInstall.ProgressListener() {
                                            @Override public void onLine(String line) { liveProgress("    " + line + "\n"); }
                                            @Override public void onFraction(float f) { splashProgress(0.30f + 0.50f * f); }
                                        });
                            } else {
                                err = KernelUpgrade.repairKernel(getApplicationContext(), target,
                                        line -> liveProgress("    " + line + "\n"));
                            }
                            if (err == null) {
                                KernelUpgrade.repairExecBits(getApplicationContext());
                                spk.edit().putInt("pure_kernel_tries_" + target, 0).apply();
                                Healthy.snapshotKernelAsync(getApplicationContext());
                                Surface.emit(getApplicationContext(), "kernel", "内核已无损升级至 " + target);
                                liveProgress("  ✅ 内核已无损升级至 " + target + "，正在启动 DSH…\n");
                            } else {
                                liveProgress("  ⚠ 自动升级未完成（已保留原内核与全部数据）：" + firstLine(err) + "\n");
                            }
                            splashProgress(0.82f);
                        }
                    }
                }
                KernelUpgrade.ensureDshLauncher(this);
            } catch (Throwable t) {
                fixLog.append("  随包内核处理异常（不影响启动）：").append(t).append('\n');
            }
            alignKernelBeforeStart(fixLog);
            r.append(fixLog);
        }

        /*
         * ── 快速路径 ────────────────────────────────────────────
         *
         * 容器已经装好、而且**上一版 App 的自检已经全过** —— 就别再把下面
         * 11 项探针从头跑一遍。
         *
         * 为什么要有它：这 11 项每一项都要起一次 proot（有的还要起 node），
         * 而它们全部跑完才会走到 Phase 2 启动 dsh web。
         * 于是"从点图标到能用"被拉长了十几秒 —— 用户反馈的"初始化时间太长"就是它。
         * 而这些探针绝大多数是幂等的"确保装好"，已经装好了再验一遍没有意义。
         *
         * 两个条件同时成立才跳：容器就绪（rootfs/bash/node/dsh 都在）+
         * 标记文件里的 versionCode 与当前一致。后者保证**升级 App 后会自动
         * 完整自检一次**（新版本可能带新的容器侧改动，比如随包插件换版本）。
         */
        mark("自检入口");
        if (!sForceFullTest && isContainerReady() && stampValid()) {
            mark("走快速路径：跳过 11 项探针");
            appendReport("  容器已就绪，且自检标记有效 → 跳过 11 项探针，直接启动 dsh web\n");
            Log.i(TAG, "fast start: 跳过自检");
            /*
             * ★ 快速路径也必须上报进度（踩过的坑）。
             *
             * 进度点原来只加在"完整自检链"里，而这台机器早就通过自检、每次都走快速路径，
             * 于是进度永远是 0 —— 开屏动画（帧号由进度算出）**一直停在第一帧**，
             * 用户看到的就是"画面卡住不动"。
             *
             * 这里按快速路径的真实节奏补几个点：容器已就绪 → 起服务 → 等 web → 就绪。
             */
            splashProgress(0.35f);
            StringBuilder fast = new StringBuilder();
            fast.append("快速启动（容器已就绪，跳过自检）\n");
            fast.append(startWebAndWait());
            final String msg = fast.toString();
            runOnUiThread(() -> {
                String cur = output.getText().toString();
                output.setText(cur.replace("检查中…\n", "") + msg);
            });
            return;
        }
        sForceFullTest = false;

        RuntimeMode selMode = RuntimeRegistry.selectedMode(this);
        if (selMode != RuntimeMode.COMPAT_PROOT) {
            runDirectRuntimeProvision(base, r, selMode);
            return;
        }

        r.append("TEST 1 · 执行私有目录里的二进制\n");
        String t1 = testExecCopiedBinary(base); r.append(t1).append('\n');
        appendReport("TEST 1 · 执行私有目录里的二进制\n" + t1 + "\n");

        r.append("TEST 2 · 执行私有目录里的 shell 脚本\n");
        String t2 = testExecScript(base); r.append(t2).append('\n');
        appendReport("TEST 2 · 执行私有目录里的 shell 脚本\n" + t2 + "\n");

        r.append("TEST 3 · ptrace 可用性（proot 依赖）\n");
        String t3 = testPtrace(); r.append(t3).append('\n');
        appendReport("TEST 3 · ptrace 可用性\n" + t3 + "\n");

        // proot 依赖 Termux 的 libtalloc / libandroid-shmem，先把它们解到私有目录
        String libDir = prepareLibs(base);

        r.append("TEST 4 · proot 二进制能否运行\n");
        String t4 = testProotRuns(base, libDir); r.append(t4).append('\n');
        appendReport("TEST 4 · proot 二进制能否运行\n" + t4 + "\n");

        r.append("TEST 5 · proot 完整机制（假 root + uid 伪装）\n");
        String t5 = testProotFakeRoot(base, libDir); r.append(t5).append('\n');
        appendReport("TEST 5 · proot 完整机制\n" + t5 + "\n");

        r.append("TEST 6 · proot 隔离测试（静态 busybox，无解释器依赖）\n");
        String t6 = testProotStaticBusybox(base, libDir); r.append(t6).append('\n');
        appendReport("TEST 6 · proot 隔离测试（静态 busybox）\n" + t6 + "\n");

        r.append("TEST 7 · Phase 1a：真实 glibc 容器（Ubuntu base 24.04 arm64）\n");
        String t7 = testContainer(base, libDir); r.append(t7).append('\n');
        appendReport("TEST 7 · Phase 1a 真实 glibc 容器\n" + t7 + "\n");

        File rootfs = new File(base, "rootfs");
        /*
         * 容器没装好就**到此为止** —— 不再往下跑 TEST 8~11 和 Phase 2。
         *
         * 以前不管 TEST 7 的结果继续往下跑，后果是：真正的错误（rootfs 没解压全）
         * 被后面一连串必然失败淹没 —— 用户截图里只剩下"npm 退出码 1""node 自检失败"，
         * 方向完全是错的，还要白等好几分钟才看到最后的"初始化失败"。
         */
        String rfProblem = rootfsProblem(rootfs);
        if (rfProblem != null) {
            final String snapshot = r.toString();
            appendReport("TEST 8~11 与 Phase 2 已跳过：" + rfProblem + "\n");
            runOnUiThread(() -> output.setText(output.getText().toString() + snapshot));
            onProvisionFailed(new IllegalStateException(
                    "容器没装好（" + rfProblem + "），后续步骤已跳过。"
                    + "点右上角「重试」会重新下载/解压容器（坏包会自动丢弃）"));
            return;
        }
        r.append("TEST 8 · Phase 1b：容器内安装 Node.js\n");
        splashProgress(0.45f);          // 容器已解包完成，进入装 Node
        String t8 = testNode(base, rootfs, libDir, new StringBuilder()); r.append(t8).append('\n');
        appendReport("TEST 8 · 容器内安装 Node.js\n" + t8 + "\n");
        splashProgress(0.58f);

        r.append("TEST 9 · Phase 1b：容器内安装并运行 DSH\n");
        splashProgress(0.62f);          // 装 DSH 是最慢的一段（npm install 可能十几分钟）
        String t9 = testDsh(base, rootfs, libDir, new StringBuilder()); r.append(t9).append('\n');
        appendReport("TEST 9 · 容器内安装 DSH\n" + t9 + "\n");
        splashProgress(0.86f);          // DSH 装完

        // ── 手机存储访问（容器能否看到手机文件）──
        r.append("TEST 10 · 手机存储访问\n");
        String t11 = testStorage(base, libDir); r.append(t11).append('\n');
        appendReport("TEST 10 · 手机存储访问\n" + t11 + "\n");
        splashProgress(0.90f);

        // ── 硬链接支持（DSH 会话日志依赖）──
        r.append("TEST 11 · 硬链接支持\n");
        String t12 = testHardLink(base, libDir); r.append(t12).append('\n');
        appendReport("TEST 11 · 硬链接支持\n" + t12 + "\n");
        splashProgress(0.93f);

        // ── Phase 2：交给前台服务常驻运行，并等待 Web UI 就绪 ──
        r.append("Phase 2 · 启动前台服务并等待 dsh web\n");
        splashProgress(0.96f);          // 开始起服务，最后 4% 留给"等待 web 就绪"
        r.append(startWebAndWait());
        // 自检全过 → 记下标记，下次启动直接走快速路径
        markVerified();

        r.append("── 判定 ──\n");
        String verdict = judge(r.toString());
        r.append(verdict);
        appendReport("── 判定 ──\n" + verdict);

        Log.i(TAG, "=== RESULT ===\n" + r);
        runOnUiThread(() -> {
            String cur = output.getText().toString();
            if (sLastFailure != null) {
                output.setText(cur + r);
            } else {
                output.setText(cur.replace("检查中…\n", "") + r);
            }
        });
    }

    /**
     * Tdsh—su 专属零 Ubuntu / 零 proot 极速初始化链：
     *   1. 解压内置 4 MB 精简 arm64 glibc + busybox + bash + CA 证书（~0.4s）
     *   2. 下载/验证官方 arm64 Node 24（直接走 ld-linux-aarch64.so.1，零 proot）
     *   3. 纯 Java 并发拉取并解压 DSH 0.2.2-rc.5（零 npm / 零 proot）
     *   4. 直接启动前台服务并打开 WebView（之后每次冷启动 1.5–3s 秒开）
     */
    /** 极速模式 / 自研加载器模式共享的零 PRoot 隔离初始化链（绝不改写旧 Ubuntu rootfs）。 */
    private void runDirectRuntimeProvision(File base, StringBuilder r, RuntimeMode mode) {
        if (mode == RuntimeMode.EXPRESS_SU && Env.IS_SU) {
            runSuProvision(base, r);
            return;
        }
        File rootfs = new File(base, "rootfs");
        ContainerRuntime rt = RuntimeRegistry.get(mode);
        try {
            r.append("RT 1 · 准备隔离运行环境（").append(mode.displayName).append(" · ").append(mode.shortBadge).append("）\n");
            splashProgress(0.18f);
            long t0 = System.currentTimeMillis();
            rt.prepare(this, base);
            String step1 = "  ✅ 隔离运行库已就绪（" + (System.currentTimeMillis() - t0) + "ms · 目录 "
                    + rt.runtimeRoot(base).getName() + "/）\n";
            r.append(step1);
            appendReport("RT 1 · " + mode.displayName + "\n" + step1);
            splashProgress(0.28f);

            r.append("RT 2 · 准备官方未改写 arm64 Node ").append(NODE_VERSION).append('\n');
            StringBuilder nodeLog = new StringBuilder();
            File nodeBin = SuRuntime.nodeBin(base);
            if (!(nodeBin.isFile() && nodeBin.length() > 0)) {
                String space = spaceProblem(base, 260L * 1024 * 1024);
                if (space != null) {
                    onProvisionFailed(new IllegalStateException(space));
                    return;
                }
                File archive = new File(base, NODE_DIR + ".tar.gz");
                if (archive.exists() && archive.length() < NODE_MIN_BYTES) {
                    Env.deleteRecursively(archive);
                }
                if (!(archive.exists() && archive.length() >= NODE_MIN_BYTES)) {
                    String[] urls = Region.nodeUrls(this);
                    boolean ok = false;
                    for (int i = 0; i < urls.length && !ok; i++) {
                        try {
                            progress(nodeLog, "  下载 Node（源 " + (i + 1) + "/" + urls.length + "）: " + urls[i] + "\n");
                            download(urls[i], archive, NODE_MIN_BYTES);
                            ok = true;
                        } catch (Throwable t) {
                            progress(nodeLog, "  该源失败: " + t.getMessage() + "\n");
                            Env.deleteRecursively(new File(archive.getAbsolutePath() + ".part"));
                            Env.deleteRecursively(archive);
                        }
                    }
                    if (!ok) {
                        onProvisionFailed(new IllegalStateException("Node 下载失败（所有源均不可用）"));
                        return;
                    }
                }
                progress(nodeLog, "  解压 Node 到 rootfs/opt …\n");
                Env.deleteRecursively(new File(rootfs, "opt/" + NODE_DIR));
                extractTarGz(archive, new File(rootfs, "opt"));
            } else {
                nodeLog.append("  Node 已就位，跳过下载\n");
            }

            ContainerRuntime.HealthResult hr = rt.checkHealth(this, base);
            nodeLog.append("  运行时自检 : ").append(hr.summary).append('\n');
            if (!hr.healthy) {
                r.append(nodeLog);
                appendReport("RT 2 自检失败\n" + nodeLog);
                onProvisionFailed(new IllegalStateException(mode.displayName + " 自检未通过：" + hr.summary));
                return;
            }

            String nodeVerOut = "";
            int nodeExit = -1;
            try {
                Process np = rt.buildNodeProcess(this, base,
                        java.util.Collections.singletonList("--version"), PhoneBridge.tokenDir(this)).start();
                StringBuilder outSb = new StringBuilder();
                try (java.io.BufferedReader br = new java.io.BufferedReader(
                        new java.io.InputStreamReader(np.getInputStream(), java.nio.charset.StandardCharsets.UTF_8))) {
                    String ln;
                    while ((ln = br.readLine()) != null) outSb.append(ln).append('\n');
                }
                Proc.waitFor(np, 15000L);
                try { nodeExit = np.exitValue(); } catch (Throwable ignore) { }
                nodeVerOut = outSb.toString().trim();
            } catch (Throwable t) {
                nodeVerOut = "ERR: " + t.getMessage();
            }
            nodeLog.append("  直跑验证 : [exit=").append(nodeExit).append("] ").append(oneLine(nodeVerOut)).append('\n');
            if (!nodeVerOut.contains(NODE_VERSION)) {
                r.append(nodeLog);
                appendReport("RT 2 失败\n" + nodeLog);
                onProvisionFailed(new IllegalStateException(mode.displayName + " 启动 Node 失败（exit=" + nodeExit + "）：" + oneLine(nodeVerOut)));
                return;
            }
            r.append(nodeLog);
            appendReport("RT 2 · Node\n" + nodeLog);
            splashProgress(0.55f);

            r.append("RT 3 · 校验 DSH ").append(KernelUpgrade.BUNDLED_VERSION).append("（纯 Java 并发）\n");
            StringBuilder dshLog = new StringBuilder();
            File dshJs = SuRuntime.dshBinJs(base);
            if (!dshJs.isFile()) {
                KernelUpgrade.beginInstall(this);
                try {
                    String err = PureKernelInstall.install(getApplicationContext(),
                            new PureKernelInstall.ProgressListener() {
                                @Override public void onLine(String line) {
                                    progress(dshLog, "    " + line + "\n");
                                }
                                @Override public void onFraction(float f) {
                                    splashProgress(0.55f + 0.33f * f);
                                }
                            });
                    if (err != null) {
                        r.append(dshLog);
                        appendReport("RT 3 失败: " + err + "\n");
                        onProvisionFailed(new IllegalStateException("DSH 安装失败：" + firstLine(err)));
                        return;
                    }
                } finally {
                    KernelUpgrade.endInstall(this);
                }
            } else {
                dshLog.append("  DSH 内核已就位，跳过安装\n");
            }
            KernelUpgrade.repairExecBits(this);
            KernelUpgrade.ensureDshLauncher(this);
            rt.prepare(this, base);
            r.append(dshLog);
            appendReport("RT 3 · DSH\n" + dshLog);
            splashProgress(0.90f);

            Env.ensureStorageMounts(base);
            r.append("Phase 2 · 启动服务（").append(mode.displayName).append(" · 端口 ").append(Env.DSH_PORT).append("）\n");
            splashProgress(0.95f);
            r.append(startWebAndWait());
            markVerified();

            final String finalText = r.toString();
            runOnUiThread(() -> {
                String cur = output.getText().toString();
                if (sLastFailure != null) output.setText(cur + finalText);
                else output.setText(cur.replace("检查中…\n", "") + finalText);
            });
        } catch (Throwable t) {
            Log.e(TAG, "runDirectRuntimeProvision failed", t);
            onProvisionFailed(t);
        }
    }

    private void runSuProvision(File base, StringBuilder r) {
        File rootfs = new File(base, "rootfs");
        try {
            // 1. 精简 glibc 运行时
            r.append("SU 1 · 准备精简 arm64 glibc 运行时（零 Ubuntu / 零 proot）\n");
            splashProgress(0.18f);
            long t0 = System.currentTimeMillis();
            SuRuntime.ensureRuntime(this, base);
            String step1 = "  ✅ 精简 glibc + busybox + CA 就绪（" + (System.currentTimeMillis() - t0) + "ms）\n";
            r.append(step1);
            appendReport("SU 1 · 精简 glibc\n" + step1);
            splashProgress(0.28f);

            // 2. 官方 arm64 Node 24（直接通过 ld-linux-aarch64.so.1 验证）
            r.append("SU 2 · 准备官方 arm64 Node " + NODE_VERSION + "\n");
            StringBuilder nodeLog = new StringBuilder();
            File nodeBin = SuRuntime.nodeBin(base);
            if (!(nodeBin.isFile() && nodeBin.length() > 0)) {
                String space = spaceProblem(base, 260L * 1024 * 1024);
                if (space != null) {
                    onProvisionFailed(new IllegalStateException(space));
                    return;
                }
                File archive = new File(base, NODE_DIR + ".tar.gz");
                if (archive.exists() && archive.length() < NODE_MIN_BYTES) {
                    Env.deleteRecursively(archive);
                }
                if (!(archive.exists() && archive.length() >= NODE_MIN_BYTES)) {
                    String[] urls = Region.nodeUrls(this);
                    boolean ok = false;
                    for (int i = 0; i < urls.length && !ok; i++) {
                        try {
                            progress(nodeLog, "  下载 Node（源 " + (i + 1) + "/" + urls.length + "）: " + urls[i] + "\n");
                            download(urls[i], archive, NODE_MIN_BYTES);
                            ok = true;
                        } catch (Throwable t) {
                            progress(nodeLog, "  该源失败: " + t.getMessage() + "\n");
                            Env.deleteRecursively(new File(archive.getAbsolutePath() + ".part"));
                            Env.deleteRecursively(archive);
                        }
                    }
                    if (!ok) {
                        onProvisionFailed(new IllegalStateException("Node 下载失败（所有源均不可用）"));
                        return;
                    }
                }
                progress(nodeLog, "  解压 Node 到 rootfs/opt …\n");
                Env.deleteRecursively(new File(rootfs, "opt/" + NODE_DIR));
                extractTarGz(archive, new File(rootfs, "opt"));
            } else {
                nodeLog.append("  Node 已就位，跳过下载\n");
            }
            // 直跑 node --version（零 proot！）
            String nodeVerOut = "";
            int nodeExit = -1;
            try {
                java.util.List<String> args = java.util.Collections.singletonList("--version");
                Process np = SuRuntime.buildDirectNodeProcess(this, base, args, PhoneBridge.tokenDir(this)).start();
                StringBuilder outSb = new StringBuilder();
                try (java.io.BufferedReader br = new java.io.BufferedReader(
                        new java.io.InputStreamReader(np.getInputStream(), java.nio.charset.StandardCharsets.UTF_8))) {
                    String ln;
                    while ((ln = br.readLine()) != null) outSb.append(ln).append('\n');
                }
                Proc.waitFor(np, 15000L);
                try { nodeExit = np.exitValue(); } catch (Throwable ignore) { }
                nodeVerOut = outSb.toString().trim();
            } catch (Throwable t) {
                nodeVerOut = "ERR: " + t.getMessage();
            }
            nodeLog.append("  直跑验证 : [exit=").append(nodeExit).append("] ").append(oneLine(nodeVerOut)).append('\n');
            if (!nodeVerOut.contains(NODE_VERSION)) {
                r.append(nodeLog);
                appendReport("SU 2 失败\n" + nodeLog);
                onProvisionFailed(new IllegalStateException("直跑 Node 校验失败（exit=" + nodeExit + "）：" + oneLine(nodeVerOut)));
                return;
            }
            nodeLog.append("  ✅ PASS — Node 直跑通过（零 proot）\n");
            r.append(nodeLog);
            appendReport("SU 2 · Node\n" + nodeLog);
            splashProgress(0.55f);

            // 3. 纯 Java 安装 DSH 0.2.2-rc.5（零 npm / 零 proot）
            r.append("SU 3 · 安装 DSH " + KernelUpgrade.BUNDLED_VERSION + "（纯 Java 并发）\n");
            StringBuilder dshLog = new StringBuilder();
            File dshJs = SuRuntime.dshBinJs(base);
            if (!dshJs.isFile() && KernelUpgrade.hasOfflinePkg() && KernelUpgrade.offlinePkgFresh()) {
                progress(dshLog, "  发现离线内核包 → 直接解压…\n");
                String oe = KernelUpgrade.installFromTgz(this, KernelUpgrade.offlinePkg(),
                        line -> progress(dshLog, "    " + line + "\n"));
                if (oe != null) progress(dshLog, "  离线包跳过: " + oe + "\n");
            }
            if (!dshJs.isFile()) {
                KernelUpgrade.beginInstall(this);
                try {
                    String err = PureKernelInstall.install(getApplicationContext(),
                            new PureKernelInstall.ProgressListener() {
                                @Override public void onLine(String line) {
                                    progress(dshLog, "    " + line + "\n");
                                }
                                @Override public void onFraction(float f) {
                                    splashProgress(0.55f + 0.33f * f);
                                }
                            });
                    if (err != null) {
                        r.append(dshLog);
                        appendReport("SU 3 失败: " + err + "\n");
                        onProvisionFailed(new IllegalStateException("DSH 安装失败：" + firstLine(err)));
                        return;
                    }
                } finally {
                    KernelUpgrade.endInstall(this);
                }
            } else {
                dshLog.append("  DSH 内核已就位，跳过安装\n");
            }
            KernelUpgrade.repairExecBits(this);
            KernelUpgrade.ensureDshLauncher(this);
            SuRuntime.ensureRuntime(this, base); // 刷新 bin/dsh 包装脚本
            dshLog.append("  ✅ PASS — DSH 内核就绪\n");
            r.append(dshLog);
            appendReport("SU 3 · DSH\n" + dshLog);
            splashProgress(0.90f);

            // 4. 启动前台服务并秒开 WebView
            Env.ensureStorageMounts(base);
            r.append("Phase 2 · 启动 Tdsh—su 极速服务（端口 " + Env.DSH_PORT + "）\n");
            splashProgress(0.95f);
            r.append(startWebAndWait());
            markVerified();

            final String finalText = r.toString();
            runOnUiThread(() -> {
                String cur = output.getText().toString();
                if (sLastFailure != null) output.setText(cur + finalText);
                else output.setText(cur.replace("检查中…\n", "") + finalText);
            });
        } catch (Throwable t) {
            Log.e(TAG, "runSuProvision failed", t);
            onProvisionFailed(t);
        }
    }

    // ── TEST 10 · 手机存储访问 ────────────────────────────────

    /**
     * 验证两件事：
     *   1. App 自身有没有拿到共享存储读写权限（宿主侧）；
     *   2. 容器里能不能看到并读写手机文件（guest 侧，靠 proot 绑定）。
     *
     * 这是"DSH 读不了手机文件"这个问题的直接验收点。
     */
    private String testStorage(File base, String libDir) {
        StringBuilder sb = new StringBuilder();
        try {
            File sd = new File(Env.SDCARD_HOST);
            String[] names = sd.list();
            sb.append("  宿主 ").append(Env.SDCARD_HOST)
              .append("  可读=").append(sd.canRead())
              .append("  可写=").append(sd.canWrite()).append('\n');
            sb.append("  顶层条目: ").append(names == null ? "null（无权限）" : names.length + " 个").append('\n');
            if (names != null && names.length > 0) {
                StringBuilder sample = new StringBuilder();
                for (int i = 0; i < Math.min(10, names.length); i++) sample.append(names[i]).append(' ');
                sb.append("  抽样: ").append(sample).append('\n');
            }

            String ws = Env.ensureStorageMounts(base);
            sb.append("  测试文件夹: ").append(ws == null ? "❌ 创建失败" : ws + " ✅").append('\n');

            if (names == null) {
                sb.append("  结果: ❌ 宿主没有存储权限 —— 请在手机上允许「文件和媒体」权限\n");
                return sb.toString();
            }

            // guest 侧实测：进容器看 /sdcard，并往 /sdcard/dsh 里写一个文件
            String res = exec(new String[]{
                    new File(base, "proot").getAbsolutePath(),
                    "-r", new File(base, "rootfs").getAbsolutePath(),
                    "-0", "-w", Env.WORKSPACE,
                    "-b", "/dev", "-b", "/proc", "-b", "/sys",
                    "-b", Env.SDCARD_HOST + ":" + Env.SDCARD_GUEST,
                    "-b", Env.SDCARD_HOST + ":" + Env.SDCARD_HOST,
                    "/usr/bin/env", "-i", "HOME=/root",
                    "PATH=/usr/local/sbin:/usr/local/bin:/usr/sbin:/usr/bin:/sbin:/bin",
                    "/bin/bash", "-c",
                    "echo cwd=$(pwd); echo '--- /sdcard 顶层 ---'; ls /sdcard 2>&1 | head -12; "
                  + "echo '--- 写入测试 ---'; "
                  + "echo dsh-mobile-write-test > /sdcard/" + Env.TEST_DIR_NAME + "/hello.txt "
                  + "&& cat /sdcard/" + Env.TEST_DIR_NAME + "/hello.txt || echo WRITE_FAILED"},
                    libDir);
            sb.append("  容器内输出:\n");
            for (String line : res.split("\n")) {
                if (!line.trim().isEmpty()) sb.append("    ").append(line.trim()).append('\n');
            }
            boolean sawFiles = res.contains("--- /sdcard 顶层 ---")
                    && res.contains("dsh-mobile-write-test");
            sb.append("  结果: ").append(sawFiles
                    ? "✅ PASS — 容器可读写手机文件，工作区 = " + Env.WORKSPACE
                    : "❌ FAIL — 容器看不到手机存储").append('\n');
        } catch (Throwable t) {
            Log.e(TAG, "testStorage failed", t);
            sb.append("  结果: ❌ FAIL — ").append(t.getClass().getSimpleName())
              .append(": ").append(t.getMessage()).append('\n');
        }
        return sb.toString();
    }

    // ── TEST 11 · 硬链接支持（DSH 写会话日志依赖它）──────────

    /**
     * DSH 保存会话用的是"临时文件 + 硬链接"的原子替换
     * （@deepseek-ai/dsh-atomic-write）。容器里 link() 失败会让每一轮对话直接报
     *   EACCES: permission denied, link ...
     * 从而整个 agent 不可用。
     *
     * 这里做二分定位：
     *   (a) App 进程直接在沙箱里 Os.link() → 排查文件系统 / SELinux
     *   (b) 容器内 ln                        → 排查 proot 的路径翻译
     *   (c) proot 是否支持 --link2symlink    → 备选修复手段
     */
    private String testHardLink(File base, String libDir) {
        StringBuilder sb = new StringBuilder();
        try {
            // (a) 宿主侧
            File a = new File(base, "linktest-a");
            File b = new File(base, "linktest-b");
            //noinspection ResultOfMethodCallIgnored
            b.delete();
            try (OutputStream os = new FileOutputStream(a)) {
                os.write("x".getBytes(StandardCharsets.UTF_8));
            }
            boolean hostOk;
            String hostErr = "";
            try {
                Os.link(a.getAbsolutePath(), b.getAbsolutePath());
                hostOk = b.exists();
            } catch (Throwable t) {
                hostOk = false;
                hostErr = t.getClass().getSimpleName() + ": " + t.getMessage();
            }
            sb.append("  (a) 宿主 Os.link(): ").append(hostOk ? "✅ 支持" : "❌ 失败 " + hostErr).append('\n');

            // (b) 容器内（带 --link2symlink，验证修复是否生效）
            String res = exec(new String[]{
                    new File(base, "proot").getAbsolutePath(),
                    "-r", new File(base, "rootfs").getAbsolutePath(),
                    "-0", "-w", "/root",
                    "--link2symlink",
                    "-b", "/dev", "-b", "/proc", "-b", "/sys",
                    "/usr/bin/env", "-i", "HOME=/root",
                    "PATH=/usr/local/sbin:/usr/local/bin:/usr/sbin:/usr/bin:/sbin:/bin",
                    "/bin/bash", "-c",
                    "cd /root && rm -f lt1 lt2 && echo hi > lt1 && "
                  + "(ln lt1 lt2 && echo CONTAINER_LINK_OK && cat lt2 || echo CONTAINER_LINK_FAIL)"},
                    libDir);
            for (String line : res.split("\n")) {
                if (!line.trim().isEmpty()) sb.append("  ").append(line.trim()).append('\n');
            }
            boolean containerOk = res.contains("CONTAINER_LINK_OK");
            sb.append("  结论: 宿主硬链接=").append(hostOk ? "支持" : "被 SELinux 禁止（正常）")
              .append(" 容器内 link（带 --link2symlink）=").append(containerOk ? "✅ 可用" : "❌ 仍失败").append('\n');
        } catch (Throwable t) {
            Log.e(TAG, "testHardLink failed", t);
            sb.append("  结果: ❌ ").append(t).append('\n');
        }
        return sb.toString();
    }

    /** 把 assets 里的文本资源读成字符串（用于注入 JS 补丁）。 */
    private String readAssetText(String name) {
        try (InputStream in = getAssets().open(name)) {
            java.io.ByteArrayOutputStream bos = new java.io.ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) > 0) bos.write(buf, 0, n);
            return new String(bos.toByteArray(), StandardCharsets.UTF_8);
        } catch (Throwable t) {
            Log.e(TAG, "readAssetText failed: " + name, t);
            return null;
        }
    }

    /** 把 InputStream 整个读成字符串（用于改写主文档）。 */
    private String readStream(InputStream in) throws Exception {
        java.io.ByteArrayOutputStream bos = new java.io.ByteArrayOutputStream();
        try {
            byte[] buf = new byte[16384];
            int n;
            while ((n = in.read(buf)) > 0) bos.write(buf, 0, n);
        } finally {
            try { in.close(); } catch (Throwable ignore) { }
        }
        return new String(bos.toByteArray(), StandardCharsets.UTF_8);
    }

    /**
     * 把系统 WebView 的版本记进报告，并统计垫片补了哪些特性。
     *
     * 分享出去以后，"老 WebView 装不上"这种问题只能靠用户描述；
     * 有了这一行，对方只要点「复制日志」就能把确切版本发过来。
     */
    private void reportWebViewVersion(WebView view) {
        try {
            view.evaluateJavascript(
                    "(function(){try{var c=window.__dshWebCompat;"
                  + "return JSON.stringify({ua:navigator.userAgent,"
                  + "applied:(c&&c.applied)||null});}catch(e){return 'null';}})()",
                    value -> {
                        if (value == null || value.equals("null")) return;
                        // evaluateJavascript 返回的是 JSON 字符串字面量，去引号并反转义
                        String s = value;
                        if (s.length() > 1 && s.charAt(0) == '"') {
                            s = s.substring(1, s.length() - 1).replace("\\\"", "\"").replace("\\\\", "\\");
                        }
                        String ver = "?";
                        java.util.regex.Matcher m = java.util.regex.Pattern
                                .compile("Chrome/([0-9.]+)").matcher(s);
                        if (m.find()) ver = m.group(1);
                        String applied = "";
                        int i = s.indexOf("applied\":");
                        if (i >= 0) applied = s.substring(i + 9, Math.min(i + 200, s.length()));
                        webViewVersion = ver;
                        // 主版本单独存一份：它是"跑不跑得动前端"的判据
                        try {
                            String head = ver.contains(".") ? ver.substring(0, ver.indexOf('.')) : ver;
                            webViewMajor = Integer.parseInt(head);
                        } catch (Throwable ignore) { }
                        appendReport("  [WebView] Chrome/" + ver + " · 垫片补充: " + applied
                                + (webViewTooOld() ? "  ⚠️ 低于 " + MIN_WEBVIEW_MAJOR
                                        + "，DSH 前端可能解析不了（见更新的说明）" : "") + "\n");
                        Log.i(TAG, "WebView Chrome/" + ver + " shim=" + applied);
                    });
        } catch (Throwable t) {
            Log.w(TAG, "reportWebViewVersion failed", t);
        }
    }

    /** 把报告追加到沙箱文件；用 run-as 可在 PC 侧只读取出。 */
    private void appendReport(String text) {
        try (OutputStream os = new FileOutputStream(reportFile, true)) {
            os.write(text.getBytes(StandardCharsets.UTF_8));
            os.flush();
        } catch (Throwable t) {
            Log.e(TAG, "appendReport failed", t);
        }
    }

    // ── TEST 1 ────────────────────────────────────────────────
    private String testExecCopiedBinary(File base) {
        File target = new File(base, "sh");
        try {
            copy(new File("/system/bin/sh"), target);
            Os.chmod(target.getAbsolutePath(), 0700);
            String res = exec(new String[]{target.getAbsolutePath(), "-c", "echo WX_EXEC_OK; id"});
            return "  路径 : " + target.getAbsolutePath() + "\n"
                 + "  输出 : " + oneLine(res) + "\n"
                 + "  结果 : " + (res.contains("WX_EXEC_OK") ? "✅ PASS" : "❌ FAIL") + "\n";
        } catch (Throwable t) {
            Log.e(TAG, "test1 failed", t);
            return "  结果 : ❌ FAIL — " + t.getClass().getSimpleName() + ": " + t.getMessage() + "\n";
        }
    }

    // ── TEST 2 ────────────────────────────────────────────────
    private String testExecScript(File base) {
        File script = new File(base, "hello.sh");
        try {
            try (OutputStream os = new FileOutputStream(script)) {
                os.write("#!/system/bin/sh\necho SCRIPT_EXEC_OK\necho arch=$(uname -m)\n"
                        .getBytes(StandardCharsets.UTF_8));
            }
            Os.chmod(script.getAbsolutePath(), 0700);
            String res = exec(new String[]{script.getAbsolutePath()});
            return "  输出 : " + oneLine(res) + "\n"
                 + "  结果 : " + (res.contains("SCRIPT_EXEC_OK") ? "✅ PASS" : "❌ FAIL") + "\n";
        } catch (Throwable t) {
            Log.e(TAG, "test2 failed", t);
            return "  结果 : ❌ FAIL — " + t.getClass().getSimpleName() + ": " + t.getMessage() + "\n";
        }
    }

    // ── TEST 3 ────────────────────────────────────────────────
    private String testPtrace() {
        try {
            String res = exec(new String[]{"/system/bin/sh", "-c",
                    "cat /proc/sys/kernel/yama/ptrace_scope 2>/dev/null || echo no_yama; echo TRACER_OK"});
            return "  /proc: " + oneLine(res) + "\n"
                 + "  结果 : " + (res.contains("TRACER_OK") ? "✅ 可用" : "⚠️ 无法判定") + "\n";
        } catch (Throwable t) {
            return "  结果 : ⚠️ " + t.getClass().getSimpleName() + ": " + t.getMessage() + "\n";
        }
    }

    // ── TEST 4 ────────────────────────────────────────────────
    /**
     * proot 是从 assets 里解出来的 Termux 官方 aarch64 版（PT_INTERP=/system/bin/linker64）。
     *
     * 第一次跑失败得很明确：
     *   CANNOT LINK EXECUTABLE ".../proot": library "libtalloc.so.2" not found
     * 因为 proot 依赖 Termux 自己的 libtalloc 与 libandroid-shmem（.deb 的
     * Depends 写明，且二者都没有更深依赖）。所以现在把这两个 .so 一起打包，
     * 并用 LD_LIBRARY_PATH 指给动态链接器。
     */
    private String testProotRuns(File base, String libDir) {
        try {
            File proot = extractAsset("proot", new File(base, "proot"));
            String res = exec(new String[]{proot.getAbsolutePath(), "--version"}, libDir);
            boolean ran = res.contains("[exitCode=0]");   // 只看退出码，不看输出里有没有 "proot" 字样
            return "  路径 : " + proot.getAbsolutePath() + " (" + proot.length() + " bytes)\n"
                 + "  库   : " + libDir + "\n"
                 + "  输出 : " + oneLine(res) + "\n"
                 + "  结果 : " + (ran ? "✅ PASS — 安卓 bionic 二进制可在本 App 内启动" : "❌ FAIL") + "\n";
        } catch (Throwable t) {
            Log.e(TAG, "test4 failed", t);
            return "  结果 : ❌ FAIL — " + t.getClass().getSimpleName() + ": " + t.getMessage() + "\n";
        }
    }

    // ── TEST 5 ────────────────────────────────────────────────
    /**
     * 用最小的"假 root"验证 proot 的三项核心机制：
     *   · 路径翻译（-r 指定的 root）
     *   · uid 伪装（-0 → 进程看到自己是 root）
     *   · 绑定挂载（把真实 /system /dev /proc 挂进假 root）
     *
     * 注意：假 root 里的 sh / id 是从 /system/bin 复制来的副本，
     * 我们不改动、不删除任何系统文件。
     */
    private String testProotFakeRoot(File base, String libDir) {
        try {
            File proot = new File(base, "proot");
            if (!proot.exists()) return "  跳过：proot 未就绪\n";

            File root = new File(base, "fakeroot");
            File bin = new File(root, "bin");
            //noinspection ResultOfMethodCallIgnored
            bin.mkdirs();

            // 关键：先把 guest 侧的挂载点目录建好。
            // 否则 proot 会尝试自己创建，然后报 "can't sanitize binding: Permission denied"，
            // 导致所有 -b 绑定都挂不上，execve("/bin/sh") 就会因为找不到解释器而 ENOENT。
            // 真实 rootfs 镜像里这些目录本来就有，这正是之前那版测试失败的原因。
            for (String d : new String[]{"system", "apex", "linkerconfig", "dev", "proc", "tmp", "usr", "lib"}) {
                //noinspection ResultOfMethodCallIgnored
                new File(root, d).mkdirs();
            }

            File sh = new File(bin, "sh");
            File id = new File(bin, "id");
            copy(new File("/system/bin/sh"), sh);
            copy(new File("/system/bin/id"), id);
            Os.chmod(sh.getAbsolutePath(), 0700);
            Os.chmod(id.getAbsolutePath(), 0700);

            String res = exec(new String[]{
                    proot.getAbsolutePath(),
                    "-r", root.getAbsolutePath(),
                    "-0",                       // 伪装成 root
                    "-w", "/",
                    // Android 10+ 的 /system/bin/linker64 是指向 /apex/com.android.runtime/
                    // 的符号链接，所以 /apex 必须一起绑进来，否则解释器解析不到（execve ENOENT）
                    "-b", "/system",
                    "-b", "/apex",
                    "-b", "/linkerconfig",
                    "-b", "/dev",
                    "-b", "/proc",
                    "/bin/sh", "-c", "echo PROOT_START; id; echo PROOT_OK"}, libDir);

            boolean started = res.contains("PROOT_START");
            boolean ok = res.contains("PROOT_OK");
            boolean fakeRoot = res.contains("uid=0");
            return "  假 root : " + root.getAbsolutePath() + "\n"
                 + "  输出    : " + oneLine(res) + "\n"
                 + "  结果    : " + (ok && fakeRoot ? "✅ PASS — 路径翻译 + uid 伪装均生效"
                        : started ? "⚠️ 部分生效（proot 起来了，但 uid 伪装未确认）"
                        : "❌ FAIL — proot 未能启动容器") + "\n";
        } catch (Throwable t) {
            Log.e(TAG, "test5 failed", t);
            return "  结果 : ❌ FAIL — " + t.getClass().getSimpleName() + ": " + t.getMessage() + "\n";
        }
    }

    // ── TEST 6 ────────────────────────────────────────────────
    /**
     * 隔离测试 proot 的容器机制。
     *
     * TEST 5 用的是安卓 bionic 二进制，它有 "/system/bin/linker64" 解释器依赖，
     * 而 Android 10+ 上这个路径还牵扯 /apex 符号链接 —— 那是人造的难题，
     * 真实 Debian rootfs 里解释器就在 rootfs 内部，是自包含的。
     *
     * 所以这里换成 Alpine 的 busybox-static：完全静态（无 PT_INTERP、无 PT_DYNAMIC），
     * 不需要任何解释器。它能把变量隔离干净：
     *   6a 直接执行          → busybox 本身在这台设备上能不能跑（对照组）
     *   6b 在 proot 里执行   → proot 的路径翻译 / uid 伪装到底行不行（实验组）
     */
    /**
     * 【已停用】当年用来把 proot 机制单独隔离验证（静态 busybox 无解释器依赖）。
     *
     * 现在 TEST 7 已经用真实 glibc 容器覆盖了完全相同的机制，而 busybox 资产
     * （1.1 MB、GPLv2）**运行时根本不需要**。为了给 APK 减半、同时少一个 GPL 组件，
     * 已把它从 assets 里删除。这里保留函数但直接跳过，避免自检报错。
     */
    private String testProotStaticBusybox(File base, String libDir) {
        return "  已跳过：busybox 资产已移除（运行时不需要，机制由 TEST 7 覆盖）\n";
    }

    // ── TEST 7 · Phase 1a：真实 glibc 容器 ──────────────────────
    //
    // 前面 TEST 5 / TEST 6 用的都是"非典型载荷"（bionic 依赖 /apex 符号链接；
    // musl 静态被 seccomp 杀），不能代表真实场景。真实目标是 glibc rootfs，
    // 它的解释器在 rootfs 内部，自包含。
    //
    // 这里下载 Ubuntu base 24.04 arm64（官方最小 glibc rootfs，28.6 MB），
    // 解压到本 App 沙箱，然后用 proot 在里面跑 bash。这一步能彻底定论 proot 机制。
    //
    // ⚠️ 下载源**不在这里写死**了 —— 见 {@link Region}：
    // 海外用户走国内源会慢到失败（用户反馈"非大陆地区难以安装环境"），
    // 现在按用户在首次启动时选的地区排优先顺序。
    private String testContainer(File base, String libDir) {
        StringBuilder sb = new StringBuilder();
        try {
            File proot = new File(base, "proot");
            File rootfs = new File(base, "rootfs");
            File archive = new File(base, "ubuntu-base-arm64.tar.gz");

            progress(sb, "  可用空间: " + mb(freeBytes(base)) + " MB\n");
            String space = spaceProblem(base, ROOTFS_STAGE_BYTES);
            if (space != null) return fail(sb, space);

            /*
             * 【自愈】已经存在的 rootfs 先验完整性，坏的直接连归档一起丢掉重来。
             *
             * 这是"环境装不上、点重试也没用"的根治点。原来的判断只有
             * `/usr/bin/bash 存在吗` —— 而用户机器上正是 bash 在、`/usr/bin/env` 不在
             * （归档按字母序解压，bash 排在 env 前面：下载被截断或存储不足时
             * 就恰好停在这一段）。于是每次重试都认定"rootfs 已存在、跳过下载解压"，
             * 然后 Node/npm 必然全崩，用户看到的就是那屏指向错误方向的日志。
             */
            String problem = rootfsProblem(rootfs);
            if (problem != null && new File(rootfs, "usr/bin/bash").exists()) {
                progress(sb, "  ⚠️ 已存在的 rootfs 不完整（" + problem + "）→ 丢掉重下\n");
            }
            if (problem != null) {
                Env.deleteRecursively(rootfs);
                Env.deleteRecursively(archive);
                Env.deleteRecursively(new File(archive.getAbsolutePath() + ".part"));
            }

            boolean ready = rootfsProblem(rootfs) == null;
            if (ready) {
                sb.append("  rootfs 已存在，且完整性校验通过 → 跳过下载解压\n");
            } else {
                /*
                 * 先试本地已下载的归档：如果上次失败在"解压"这一步（比如空间不够），
                 * 归档还是好的，能省一次 30MB 下载。校验不过就删掉，别留着反复解。
                 */
                if (archive.exists() && archive.length() >= ROOTFS_MIN_BYTES) {
                    progress(sb, "  先试本地已下载的归档（"
                            + (archive.length() / 1048576) + " MB）…\n");
                    ready = tryExtractRootfs(archive, rootfs, sb);
                    if (!ready) Env.deleteRecursively(archive);
                }
                String[] urls = Region.rootfsUrls(this);
                for (int i = 0; i < urls.length && !ready; i++) {
                    String url = urls[i];
                    try {
                        progress(sb, "  下载 rootfs（源 " + (i + 1) + "/" + urls.length + "）: "
                                + url + "\n");
                        download(url, archive, ROOTFS_MIN_BYTES);
                        progress(sb, "  下载完成 (" + (archive.length() / 1048576)
                                + " MB)，开始解压（约 120MB，1-3 分钟）…\n");
                        ready = tryExtractRootfs(archive, rootfs, sb);
                        if (!ready) {
                            // 归档与解压结果都不可信，删干净再换下一个源
                            Env.deleteRecursively(archive);
                        }
                    } catch (Throwable t) {
                        progress(sb, "  该源失败: " + t.getClass().getSimpleName()
                                + ": " + t.getMessage() + "\n");
                        Env.deleteRecursively(new File(archive.getAbsolutePath() + ".part"));
                        Env.deleteRecursively(archive);
                    }
                }
                if (!ready) {
                    return fail(sb, "rootfs 下载/解压失败（" + urls.length
                            + " 个源都不行，或解压后文件不全）");
                }
            }

            // 顺手把容器里的 apt 源改成所选地区的镜像（大陆用户之后 apt 才不至于龟速）
            Region.applyAptSources(this, rootfs);
            // 容器内的 npm/pnpm 默认源同理：装插件、升级内核都会用到它
            Region.applyNpmrc(this, rootfs);
            progress(sb, "  容器安装源已按地区设置：" + Region.label(this) + "\n");

            // proot 需要的 guest 挂载点
            for (String d : new String[]{"dev", "proc", "sys", "tmp"}) {
                //noinspection ResultOfMethodCallIgnored
                new File(rootfs, d).mkdirs();
            }

            progress(sb, "  在 proot 里执行 bash…\n");
            String res = exec(new String[]{
                    proot.getAbsolutePath(),
                    "-r", rootfs.getAbsolutePath(),
                    "-0",                       // 伪装成 root
                    "-w", "/",
                    "-b", "/dev", "-b", "/proc", "-b", "/sys",
                    "/usr/bin/env", "-i",
                    "HOME=/root",
                    "PATH=/usr/local/sbin:/usr/local/bin:/usr/sbin:/usr/bin:/sbin:/bin",
                    "LANG=C.UTF-8",
                    "/bin/bash", "-c",
                    "echo CONTAINER_OK; id; uname -m; "
                  + ". /etc/os-release; echo os=$PRETTY_NAME; "
                  + "echo bash=$(command -v bash); echo pwd=$(pwd)"}, libDir);

            boolean ok = res.contains("CONTAINER_OK");
            boolean fakeRoot = res.contains("uid=0");
            sb.append("  输出 : ").append(oneLine(res)).append('\n');
            sb.append("  结果 : ").append(
                    ok && fakeRoot ? "✅ PASS — 真实 glibc 容器跑通（proot 机制完全可用）"
                  : ok ? "⚠️ 容器能跑命令，但 uid 伪装未确认"
                  : "❌ FAIL — 容器未能启动 bash").append('\n');
            return sb.toString();
        } catch (Throwable t) {
            Log.e(TAG, "test7 failed", t);
            return sb + "  结果 : ❌ FAIL — " + t.getClass().getSimpleName() + ": " + t.getMessage() + "\n";
        }
    }

    // ── rootfs 完整性校验 / 存储空间预检 ────────────────────────

    /**
     * rootfs 解压完整性的**哨兵文件**。
     *
     * <p>为什么不能只看 /usr/bin/bash：用户反馈的"环境装不上"里，proot 报的是
     * `'/usr/bin/env' not found`，而 bash 在。原因是归档按**字母序**解压，
     * `usr/bin/bash` 排在 `usr/bin/env` 前面 —— 下载被截断、或者存储空间不足
     * 中途失败，都会恰好停在这一段。只看 bash 就判定"装好了"，于是后面
     * Node/npm/自检必然全崩，用户看到的那屏日志（npm 退出码 1、node 自检失败）
     * 指向的方向完全是错的，白等好几分钟。
     *
     * <p>所以多验几个关键点：解释器入口 env、merged-/usr 的 /bin/sh 符号链接
     * （它同时验证了符号链接有没有被正确还原）、glibc、apt、以及 os-release。
     */
    private static final String[] ROOTFS_SENTINELS = {
            "usr/bin/env", "usr/bin/bash", "bin/sh", "etc/os-release",
            "usr/lib/aarch64-linux-gnu/libc.so.6", "usr/bin/apt-get"
    };

    /*
     * 空间门槛刻意取**下限**而不是"宽裕值"：这两个数是用来拦住
     * "装到一半没空间"的，不是用来劝退空间刚好够用的手机。
     * 拿不准的时候宁可放过（让它去试）也不要误拦 —— 拦住一个本来能装成功的用户，
     * 比让一个空间不足的用户失败一次更糟。
     */
    /** rootfs 这一步要的空间（归档 30MB + 解压约 150MB + 余量）。 */
    private static final long ROOTFS_STAGE_BYTES = 300L * 1024 * 1024;
    /** 装完整个环境的下限（rootfs + Node 约 120MB + npm 依赖；装完实测在 600MB 上下）。 */
    private static final long TOTAL_STAGE_BYTES = 700L * 1024 * 1024;
    /** 归档最小可信体积：归档是 29,936,675 字节，明显小于它就是下载被截断了。 */
    private static final long ROOTFS_MIN_BYTES = 25L * 1024 * 1024;
    /** Node 包最小可信体积（v24.22.3 官方包 58,051,304 字节；真源在 NodeInfo，半截包必然小于它）。 */
    private static final long NODE_MIN_BYTES = NodeInfo.NODE_MIN_BYTES;

    /** 返回 null 表示完整；否则返回"缺了什么"（直接给用户看）。 */
    private static String rootfsProblem(File rootfs) {
        for (String s : ROOTFS_SENTINELS) {
            if (!new File(rootfs, s).exists()) return "缺少 /" + s;
        }
        return null;
    }

    /**
     * 解压 + 校验，二合一。
     *
     * <p>校验不通过就把半成品删掉再返回 false —— 留着它只会让下一次重试
     * 继续误判"已经装好了"。返回 true 表示解压且校验都通过。
     */
    private boolean tryExtractRootfs(File archive, File rootfs, StringBuilder sb) {
        try {
            // 先清空：半个包叠在旧目录上会混出"看起来有、其实不全"的 rootfs
            Env.deleteRecursively(rootfs);
            //noinspection ResultOfMethodCallIgnored
            rootfs.mkdirs();
            extractTarGz(archive, rootfs);
            String p = rootfsProblem(rootfs);
            if (p == null) {
                progress(sb, "  解压完成，完整性校验通过\n");
                return true;
            }
            progress(sb, "  ❌ 解压后完整性校验不过（" + p + "）\n");
        } catch (Throwable t) {
            progress(sb, "  ❌ 解压失败: " + t.getClass().getSimpleName()
                    + ": " + t.getMessage() + "\n");
        }
        Env.deleteRecursively(rootfs);
        return false;
    }

    /** 失败时的统一出口：记下原因（失败界面会把它显示出来）并返回日志行。 */
    private String fail(StringBuilder sb, String why) {
        sLastFailure = why;
        return sb + "  结果 : ❌ FAIL — " + why + "\n";
    }

    /** 可用空间（字节）；问不出来返回 -1。 */
    private static long freeBytes(File dir) {
        try {
            return new android.os.StatFs(dir.getAbsolutePath()).getAvailableBytes();
        } catch (Throwable t) {
            return -1;
        }
    }

    private static long mb(long bytes) {
        return bytes < 0 ? -1 : bytes / 1048576;
    }

    /**
     * 返回 null = 空间够；否则是一句**带具体数字**的话。
     *
     * <p>原来完全没有空间检查，于是"存储不足"这类失败会伪装成
     * 下载失败 / npm 失败，用户永远猜不到该去清空间。
     */
    private static String spaceProblem(File dir, long need) {
        long free = freeBytes(dir);
        if (free < 0) return null;                       // 问不出来就别拦
        if (free >= need) return null;
        return "存储空间不足：可用 " + mb(free) + " MB，至少需要 " + mb(need)
                + " MB。请先清理手机空间，再点右上角「重试」";
    }

    /** 下载（不校验体积，只有确实不知道大小时才用）。 */
    private void download(String urlStr, File dst) throws Exception {
        download(urlStr, dst, 0L);
    }

    /**
     * 下载文件，带**总时长上限 + 停滞检测 + 界面进度 + 完整性校验**。
     *
     * <p>原来的版本只有 per-read 的 60 秒超时，没有任何总时长限制，
     * 而且进度只写进报告文件（普通用户看不到）—— 于是"下载中"和"卡死"
     * 在界面上长得一模一样。现在：
     *   · 连续 {@link #DOWNLOAD_STALL_MS} 没有任何字节 → 判定停滞，中止并换源；
     *   · 总时长超过 {@link #DOWNLOAD_TIMEOUT_MS} → 中止；
     *   · 每 2MB 往界面上打一行进度，让用户看到数字在动。
     *
     * <p>【为什么还要校验字节数】原来读完流就重命名成正式文件，
     * 连拿到的 Content-Length 都**从不比对**。于是"服务器/代理中途把连接关了"
     * 这种最常见的截断会被当成下载成功：一个 25MB 的半截 tar.gz
     * 能满足原来的 `> 20MB` 检查，解压到一半停住 ——
     * 这就是用户反馈的"环境装不上、点重试也没用"的其中一条根因。现在：
     *   · 服务器给了 Content-Length → 必须一个字节不差；
     *   · 没给 → 至少不能小于 minBytes（调用方按已知体积给）；
     *   · 任何中途异常都删掉 .part，绝不留半截文件给下一次误判。
     */
    private void download(String urlStr, File dst, long minBytes) throws Exception {
        HttpURLConnection c = (HttpURLConnection) new URL(urlStr).openConnection();
        c.setConnectTimeout(20000);
        c.setReadTimeout(60000);
        c.setInstanceFollowRedirects(true);
        c.setRequestProperty("User-Agent", "DSH-Mobile-Probe");
        c.connect();
        int code = c.getResponseCode();
        if (code != HttpURLConnection.HTTP_OK && code != HttpURLConnection.HTTP_PARTIAL) {
            throw new IOException("HTTP " + code);
        }
        long total = c.getContentLengthLong();
        File tmp = new File(dst.getAbsolutePath() + ".part");
        long got = 0, lastReported = 0;
        final long startedAt = System.currentTimeMillis();
        long lastByteAt = startedAt;
        try (InputStream in = new BufferedInputStream(c.getInputStream(), 1 << 16);
             OutputStream os = new FileOutputStream(tmp)) {
            byte[] buf = new byte[1 << 16];
            int n;
            while ((n = in.read(buf)) > 0) {
                os.write(buf, 0, n);
                got += n;
                long now = System.currentTimeMillis();

                // 先用**上一次收到数据的时间**判断停滞，再更新它
                if (now - lastByteAt > DOWNLOAD_STALL_MS) {
                    throw new IOException("下载停滞（" + (DOWNLOAD_STALL_MS / 1000) + " 秒无数据）");
                }
                lastByteAt = now;
                sLastOutputAt = now;

                if (now - startedAt > DOWNLOAD_TIMEOUT_MS) {
                    throw new IOException("下载超时（总时长超过 "
                            + (DOWNLOAD_TIMEOUT_MS / 60000) + " 分钟）");
                }
                if (got - lastReported >= (2L << 20)) {
                    lastReported = got;
                    String line = "    下载中 " + (got >> 20) + " / "
                            + (total > 0 ? (total >> 20) + " MB" : "? MB")
                            + "（已 " + fmtDuration(now - startedAt) + "）\n";
                    appendReport("  " + line);
                    final String l = "  " + line;
                    runOnUiThread(() -> output.append(l));
                }
            }
        } catch (Throwable t) {
            /*
             * 半截文件绝不能留下。
             *
             * 下载失败时如果把 .part 留着（原来就是），下一次运行会把它
             * 当成"已经下载好的归档"直接拿去解压 —— 坏包被反复使用，
             * 用户看到的就是"点重试也没用"。
             */
            //noinspection ResultOfMethodCallIgnored
            tmp.delete();
            throw t;
        } finally {
            c.disconnect();
        }
        if (total > 0 && got != total) {
            //noinspection ResultOfMethodCallIgnored
            tmp.delete();
            throw new IOException("下载不完整（收到 " + got + " / 应为 " + total
                    + " 字节）—— 已丢弃，换源重试");
        }
        if (minBytes > 0 && got < minBytes) {
            //noinspection ResultOfMethodCallIgnored
            tmp.delete();
            throw new IOException("下载的文件偏小（" + got + " 字节 < " + minBytes
                    + "）—— 已丢弃，换源重试");
        }
        if (!tmp.renameTo(dst)) {
            copy(tmp, dst);
            //noinspection ResultOfMethodCallIgnored
            tmp.delete();
        }
    }

    /**
     * 解包 rootfs 的 .tar.gz。
     * Ubuntu base 使用了 merged-/usr（/bin、/lib、/sbin 都是指向 usr/ 的符号链接），
     * 所以符号链接必须正确还原，否则容器里的 /bin/bash 找不到。
     */
    private void extractTarGz(File archive, File dest) throws Exception {
        String destPath = dest.getCanonicalPath();
        int files = 0, links = 0;
        try (InputStream fin = new FileInputStream(archive);
             GZIPInputStream gz = new GZIPInputStream(fin, 1 << 16);
             TarArchiveInputStream tin = new TarArchiveInputStream(gz)) {
            TarArchiveEntry e;
            byte[] buf = new byte[1 << 16];
            while ((e = tin.getNextEntry()) != null) {
                File out = new File(dest, e.getName());
                if (!out.getCanonicalPath().startsWith(destPath)) continue;   // 防目录穿越
                if (e.isDirectory()) {
                    //noinspection ResultOfMethodCallIgnored
                    out.mkdirs();
                } else if (e.isSymbolicLink()) {
                    File parent = out.getParentFile();
                    if (parent != null) //noinspection ResultOfMethodCallIgnored
                        parent.mkdirs();
                    try { Os.symlink(e.getLinkName(), out.getAbsolutePath()); links++; }
                    catch (Throwable ignore) { /* 已存在则跳过 */ }
                } else if (e.isLink()) {
                    File parent = out.getParentFile();
                    if (parent != null) //noinspection ResultOfMethodCallIgnored
                        parent.mkdirs();
                    File target = new File(dest, e.getLinkName());
                    try { Os.link(target.getAbsolutePath(), out.getAbsolutePath()); links++; }
                    catch (Throwable t) { copy(target, out); files++; }
                } else if (e.isFile()) {
                    File parent = out.getParentFile();
                    if (parent != null) //noinspection ResultOfMethodCallIgnored
                        parent.mkdirs();
                    try (OutputStream os = new FileOutputStream(out)) {
                        int n;
                        while ((n = tin.read(buf)) > 0) os.write(buf, 0, n);
                    }
                    try { Os.chmod(out.getAbsolutePath(), e.getMode() & 0777); } catch (Throwable ignore) { }
                    files++;
                }
            }
        }
        appendReport("  解包统计: 文件 " + files + " 个, 链接 " + links + " 个\n");
    }

    /** 同时写入报告文件与界面（界面更新需回主线程）。**只在初始化主线程调用**。 */
    private void progress(StringBuilder sb, String line) {
        sb.append(line);
        String t = line.trim();
        if (!t.isEmpty()) sCurrentStep = t;     // 供状态栏的"耗时 + 当前步骤"显示
        liveProgress(line);
    }

    /*
     * ── 把真实初始化进度喂给开屏动画 ───────────────────────────────
     *
     * 为什么需要：开屏动画现在是成片帧序列（216 帧），如果按时间自走，
     * 就会出现"加载早就完了动画还在转"或"加载卡住动画已经播完"——两边对不上。
     * 用户明确要求动画与加载进度适配，所以这里把每个阶段完成时把进度报过去，
     * 帧号直接由进度算出（见 TdshSplashView.currentFrameIndex）。
     *
     * 取值按各阶段大致耗时占比给（容器解包最慢、起服务最快），
     * 只求单调递增、跟得上真实节奏，不追求精确到秒。
     */
    private void splashProgress(float p) {
        runOnUiThread(() -> {
            final View vv = splash;
            if (vv != null) splashSetProgress(vv, p);
            try {
                InitUi.progress(statusBar, p, panelLight);
            } catch (Throwable ignore) { }
        });
    }

    // ── TEST 8 / TEST 9 · Phase 1b：Node + DSH ─────────────────
    //
    // 包级可见（去掉 private）是给 {@link Region} 用的：Node 的下载源要按地区排序。
    static final String NODE_VERSION = NodeInfo.NODE_VERSION;
    static final String NODE_DIR = NodeInfo.NODE_DIR;

    /** TEST 8：在容器里装上 Node.js（官方 arm64 glibc 构建）。 */
    private String testNode(File base, File rootfs, String libDir, StringBuilder sb) {
        try {
            File nodeBin = new File(rootfs, "opt/" + NODE_DIR + "/bin/node");
            if (!(nodeBin.exists() && nodeBin.length() > 0)) {
                String space = spaceProblem(base, TOTAL_STAGE_BYTES);
                if (space != null) return fail(sb, space);

                File archive = new File(base, NODE_DIR + ".tar.gz");
                // 体积不对的归档直接丢掉：半截包解出来的 Node 是坏的
                if (archive.exists() && archive.length() < NODE_MIN_BYTES) {
                    progress(sb, "  ⚠️ 本地 Node 归档偏小（" + archive.length()
                            + " 字节）→ 丢掉重下\n");
                    Env.deleteRecursively(archive);
                }
                if (!(archive.exists() && archive.length() >= NODE_MIN_BYTES)) {
                    String[] urls = Region.nodeUrls(this);
                    boolean ok = false;
                    for (int i = 0; i < urls.length && !ok; i++) {
                        try {
                            progress(sb, "  下载 Node（源 " + (i + 1) + "/" + urls.length + "）: "
                                    + urls[i] + "\n");
                            download(urls[i], archive, NODE_MIN_BYTES);
                            ok = true;
                        } catch (Throwable t) {
                            progress(sb, "  该源失败: " + t.getMessage() + "\n");
                            Env.deleteRecursively(new File(archive.getAbsolutePath() + ".part"));
                            Env.deleteRecursively(archive);
                        }
                    }
                    if (!ok) return fail(sb, "Node 下载失败（" + urls.length + " 个源都不行）");
                }
                progress(sb, "  解压 Node 到容器 /opt …\n");
                // 先清掉可能存在的半个 Node，再解压（否则会混出"有 bin/node 但缺库"的目录）
                Env.deleteRecursively(new File(rootfs, "opt/" + NODE_DIR));
                extractTarGz(archive, new File(rootfs, "opt"));
            } else {
                sb.append("  Node 已存在，跳过\n");
            }

            String res = exec(new String[]{
                    new File(base, "proot").getAbsolutePath(),
                    "-r", rootfs.getAbsolutePath(), "-0", "-w", "/",
                    "-b", "/dev", "-b", "/proc", "-b", "/sys",
                    "/usr/bin/env", "-i", "HOME=/root",
                    "PATH=/opt/" + NODE_DIR + "/bin:/usr/local/bin:/usr/bin:/bin",
                    "/opt/" + NODE_DIR + "/bin/node", "--version"}, libDir);
            boolean ok = res.contains(NODE_VERSION);
            sb.append("  输出 : ").append(oneLine(res)).append('\n');
            sb.append("  结果 : ").append(ok ? "✅ PASS — Node 在容器内可运行" : "❌ FAIL").append('\n');
            if (!ok) {
                /*
                 * 解压出来的 Node 跑不起来 → 把它和归档一起丢掉。
                 * 不丢的话下一次重试看到 bin/node 存在就"跳过"，永远好不了。
                 */
                Env.deleteRecursively(new File(rootfs, "opt/" + NODE_DIR));
                Env.deleteRecursively(new File(base, NODE_DIR + ".tar.gz"));
                return fail(sb, "Node 解压后在容器里跑不起来（已丢弃，下次重试会重新下载）");
            }
            return sb.toString();
        } catch (Throwable t) {
            Log.e(TAG, "test8 failed", t);
            return sb + "  结果 : ❌ FAIL — " + t.getClass().getSimpleName() + ": " + t.getMessage() + "\n";
        }
    }

    /** TEST 9：在容器里 npm 安装 DSH，并验证 CLI 能加载。 */
    private String testDsh(File base, File rootfs, String libDir, StringBuilder sb) {
        try {
            File dshBin = new File(rootfs, "opt/" + NODE_DIR + "/bin/dsh");
            /*
             * 启动器（npm 生成的 bin/dsh）不在离线包里 —— 缺它别急着 npm install，
             * 先就地补一个（见 KernelUpgrade.ensureDshLauncher）。
             * 这是"初始化一直结束不了"最省事的那一刀：本来要重装十几分钟，
             * 现在一两行文件就跳过。
             */
            if (!dshBin.exists() && KernelUpgrade.ensureDshLauncher(this)) {
                sb.append("  dsh 启动器缺失 → 已就地补上（跳过 npm install）\n");
            }
            /*
             * ★ 有离线内核包就先用它（2026-11-10 用户报告：npm 装到一半被系统杀掉）。
             *
             * 用户那份日志里 npm 跑了 6 分钟还在下载，单包 15~30 秒，荣耀的后台管控
             * 中途把它掐了 —— 结果是 bin/dsh 没了、4 个随包插件目录也不见了。
             * 离线包走的是纯 Java 解压（7 秒/6 万个文件），根本不给系统掐它的机会。
             */
            // 同一条判据：离线包必须与随包基线同版本（老包会把用户降回坏版本）
            if (!dshBin.exists() && KernelUpgrade.hasOfflinePkg() && KernelUpgrade.offlinePkgFresh()) {
                progress(sb, "  发现离线内核包 → 直接解压（不跑 npm）…\n");
                String oe = KernelUpgrade.installFromTgz(this, KernelUpgrade.offlinePkg(),
                        line -> progress(sb, "    " + line + "\n"));
                if (oe == null) {
                    KernelUpgrade.repairExecBits(this);
                    KernelUpgrade.ensureDshLauncher(this);
                    KernelUpgrade.dropBrokenTree(this);
                    if (dshBin.exists()) progress(sb, "  ✅ 内核已用离线包装好（完全没跑 npm）\n");
                } else {
                    progress(sb, "  离线包不可用：" + oe + "（退回 npm）\n");
                }
            }
            if (!(dshBin.exists())) {
                // 容器内 DNS：Ubuntu base 的 /etc/resolv.conf 是空的，glibc 无法解析域名。
                // 第一顺位按**地区**选（大陆走阿里 DNS，海外走 Google/Cloudflare），后面几个兜底。
                File resolv = new File(rootfs, "etc/resolv.conf");
                try (OutputStream os = new FileOutputStream(resolv)) {
                    os.write(Region.resolvConf(this).getBytes(StandardCharsets.UTF_8));
                }
                progress(sb, "  已写入容器 resolv.conf（按地区: " + Region.label(this) + "）\n");

                String space = spaceProblem(base, TOTAL_STAGE_BYTES);
                if (space != null) return fail(sb, space);

                String nodePath = "/opt/" + NODE_DIR + "/bin";
                progress(sb, "  npm install -g @deepseek-ai/dsh（包较多，可能 5-15 分钟，请勿锁屏）…\n");

                /*
                 * npm 失败时**必须能看到它自己说了什么**。
                 *
                 * 实测有用户的手机上 npm 直接以退出码 217 失败（一个不常见的码），
                 * 而没有 npm 的输出就无从判断是网络、缓存损坏、还是 Node 本身有问题。
                 * 这里：最多试 3 次（每次之间清掉 npm 缓存与半成品），
                 * 换一次官方源；都失败就把 npm 最后几十行原样显示出来。
                 */
                int code = -1;
                boolean ok = false;
                /*
                 * 装内核期间挂标记：巡检 / 启动对齐 / 崩溃自愈看到它就一律不动手。
                 * 以前没有这个标记，npm 还在写树，别的逻辑就判"bin/dsh 不在了"去修 ——
                 * 一边删一边装，越修越坏（2026-11-10 用户报告里的现场）。
                 */
                KernelUpgrade.beginInstall(this);
                for (int attempt = 1; attempt <= 3 && !ok; attempt++) {
                    if (attempt > 1) {
                        progress(sb, "  ⚠️ 第 " + (attempt - 1) + " 次失败（退出码 " + code
                                + "），保留已装好的部分重试…\n");
                        /*
                         * ⚠️ 不再整个删掉 @deepseek-ai 从零开始（2026-11-10 用户报告）。
                         * 这台机器上 npm 单包要 15~30 秒，被系统掐一次就删一次树重来，
                         * 等于永远装不完。现在保留已装好的包，npm 会跳过它们只补缺的。
                         * 只有包目录本身坏了（连 package.json 都读不出来）才清。
                         */
                        File coreDir = new File(rootfs,
                                "opt/" + NODE_DIR + "/lib/node_modules/@deepseek-ai");
                        if (coreDir.isDirectory() && !new File(coreDir, "dsh/package.json").isFile()) {
                            progress(sb, "  （内核树不完整 → 清掉重来）\n");
                            Env.deleteRecursively(coreDir);
                        }
                        Env.deleteRecursively(new File(rootfs, "root/.npm/_locks"));
                    }
                    /*
                     * 主源按地区选（大陆 = npmmirror，海外 = npmjs.org），
                     * 第 3 次强制换成另一个 —— 镜像偶发缺包/损坏时这是唯一的出路。
                     */
                    String[] regs = Region.npmRegistries(this);
                    String registry = TEMP_BROKEN_REGISTRY != null ? TEMP_BROKEN_REGISTRY
                            : (attempt >= 3 ? regs[1] : regs[0]);
                    try {
                        code = execStreaming(new String[]{
                                new File(base, "proot").getAbsolutePath(),
                                "-r", rootfs.getAbsolutePath(), "-0", "-w", "/root",
                                "-b", "/dev", "-b", "/proc", "-b", "/sys",
                                "/usr/bin/env", "-i",
                                "HOME=/root",
                                "PATH=" + nodePath + ":/usr/local/bin:/usr/bin:/bin",
                                "npm_config_registry=" + registry,
                                "npm_config_cache=/root/.npm",
                                /*
                                 * 2026-11-10 用户报告：单包元数据要 15~30 秒，60 秒超时经常
                                 * 刚好卡在边界上重试。手机网络本来就抖，把超时/重试拉宽。
                                 */
                                "npm_config_fetch_timeout=180000",
                                "npm_config_fetch_retries=5",
                                "npm_config_fetch_retry_maxtimeout=60000",
                                "npm_config_maxsockets=6",
                                "npm_config_update_notifier=false",
                                nodePath + "/npm", "install", "-g",
                                /*
                                 * 首次装机直接装**随包那一档**（0.2.2-rc.1）。
                                 *
                                 * 2026-11-05：之前是"不指定版本"，装的是 registry 的 latest，
                                 * 而 latest 当时是 0.2.1-rc.5 —— 比随包的还旧，装完就是老外壳
                                 * （侧栏常驻列、设置页挤成两栏），用户还以为是我们改坏了。
                                 * 现在：前两次按随包版本装；第 3 次（最后一次兜底）才退回"最新"，
                                 * 免得 registry 上那一档忽然消失时用户彻底装不上。
                                 */
                                attempt >= 3 ? KernelUpgrade.PKG : (KernelUpgrade.PKG + "@" + KernelUpgrade.BUNDLED_VERSION),
                                "--no-audit", "--no-fund", "--loglevel=http", "--prefer-offline"},
                                libDir, sb, NPM_TIMEOUT_MS, NPM_IDLE_MS);
                    } catch (java.util.concurrent.TimeoutException te) {
                        progress(sb, "  ❌ npm 卡死，已中止：" + te.getMessage() + "\n");
                        progress(sb, "     常见原因：容器内 DNS 不通 / 网络被限制。可以点右上角「重试」重来。\n");
                        return sb + "  结果 : ❌ FAIL — npm install 卡死（" + te.getMessage() + "）\n";
                    }
                    progress(sb, "  npm 退出码: " + code + "（源: " + registry + "）\n");
                    ok = dshBin.exists();
                    if (!ok) {
                        /*
                         * npm 有时**包装完了、只在"建 bin 链接"这一步失败** ——
                         * 用户看到的就是"bin/dsh 不在了"，可整棵树其实是好的
                         * （2026-11-10 用户报告）。这里就地补一个启动器再判一次，
                         * 能省掉一整轮十几分钟的重装。
                         */
                        if (KernelUpgrade.ensureDshLauncher(this) && dshBin.exists()) {
                            progress(sb, "  bin/dsh 缺失但内核包在 → 已就地补上启动器，继续\n");
                            ok = true;
                        }
                    }
                }
                KernelUpgrade.endInstall(this);

                if (!ok) {
                    /*
                     * 把 npm 的真实输出摊开 —— 这是唯一能定位 217 这种东西的办法。
                     * 同时跑一个最小的 node 自检：如果连 `node -e` 都起不来，
                     * 那就是这台手机的 Node 有问题，而不是 npm / 网络。
                     */
                    progress(sb, "  ── npm 最后输出 ──\n" + execTailText() + "\n");
                    String nodeCheck;
                    try {
                        nodeCheck = oneLine(exec(new String[]{
                                new File(base, "proot").getAbsolutePath(),
                                "-r", rootfs.getAbsolutePath(), "-0", "-w", "/root",
                                "-b", "/dev", "-b", "/proc", "-b", "/sys",
                                "/usr/bin/env", "-i", "HOME=/root",
                                "PATH=" + nodePath + ":/usr/local/bin:/usr/bin:/bin",
                                nodePath + "/node", "-e",
                                "console.log('NODE_OK', process.version, process.arch)"},
                                libDir));
                    } catch (Throwable t) {
                        nodeCheck = "自检失败: " + t;
                    }
                    progress(sb, "  ── node 自检 ──\n    " + nodeCheck + "\n");
                    StringBuilder hint = new StringBuilder();
                    if (!nodeCheck.contains("NODE_OK")) {
                        hint.append("     · 连 `node -e` 都跑不起来 → 这台手机的容器里 Node 无法运行\n");
                    } else {
                        hint.append("     · Node 本身正常 → 问题在 npm 下载/解包（网络或镜像）\n");
                    }
                    hint.append("     · 可以点右上角「重试」；长按「重试」可清空容器完全重来\n");
                    progress(sb, hint.toString());
                }
            } else {
                sb.append("  dsh 已安装，跳过 npm install\n");
            }

            if (!dshBin.exists()) {
                return sb + "  结果 : ❌ FAIL — npm 安装后仍找不到 dsh\n";
            }

            String nodePath = "/opt/" + NODE_DIR + "/bin";
            String[] common = {
                    new File(base, "proot").getAbsolutePath(),
                    "-r", rootfs.getAbsolutePath(), "-0", "-w", "/root",
                    "-b", "/dev", "-b", "/proc", "-b", "/sys",
                    "/usr/bin/env", "-i", "HOME=/root",
                    "PATH=" + nodePath + ":/usr/local/bin:/usr/bin:/bin"};

            String ver = exec(concat(common, new String[]{nodePath + "/dsh", "--version"}), libDir);
            sb.append("  dsh --version : ").append(oneLine(ver)).append('\n');

            // --dump-default-config 会完整组合 profile 树，但不监听端口、不联网、不需要 API Key，
            // 是验证"DSH 真能在本机跑起来"的最佳无副作用探针
            String dump = exec(concat(common, new String[]{
                    nodePath + "/dsh", "--profile", "web", "--dump-default-config"}), libDir);
            boolean composed = dump.contains("dsh-base") || dump.contains("dsh-web-app") || dump.contains("id:");
            sb.append("  profile 组合 : ").append(composed
                    ? "✅ 成功（输出 " + dump.length() + " 字符）"
                    : "⚠️ 输出异常: " + oneLine(dump)).append('\n');

            boolean ok = dshBin.exists();
            sb.append("  结果 : ").append(ok ? "✅ PASS — DSH 已装入手机并可在容器内运行" : "❌ FAIL").append('\n');
            return sb.toString();
        } catch (Throwable t) {
            Log.e(TAG, "test9 failed", t);
            return sb + "  结果 : ❌ FAIL — " + t.getClass().getSimpleName() + ": " + t.getMessage() + "\n";
        }
    }

    private String[] concat(String[] a, String[] b) {
        String[] r = new String[a.length + b.length];
        System.arraycopy(a, 0, r, 0, a.length);
        System.arraycopy(b, 0, r, a.length, b.length);
        return r;
    }

    /** 边跑边把输出写进报告（长时间命令用，便于 PC 侧轮询进度）。 */
    private int execStreaming(String[] cmd, String ldLibraryPath, StringBuilder sb) throws Exception {
        return execStreaming(cmd, ldLibraryPath, sb, EXEC_TIMEOUT_MS, EXEC_IDLE_MS);
    }

    /**
     * 边跑边把输出写进报告与界面，并带**超时保护 + 心跳**。
     *
     * 为什么必须有超时（这是"首次使用卡在『正在重启容器内的 DSH…』"的元凶）：
     * 首次初始化最重的一步是容器内的 `npm install -g @deepseek-ai/dsh`，
     * 它依赖容器里的 DNS 与外网。这条命令原来**完全没有超时** ——
     * DNS / registry 一旦不通，`readLine()` 永远等不到 EOF，
     * 整个初始化线程永久挂住，界面就停在最后一句话上再也不动。
     *
     * 现在：总时长超过 timeoutMs，或连续 idleMs 没有任何输出 →
     * 杀掉进程 + 清理容器残留，并抛 TimeoutException 让上层报错、允许重试。
     * 同时每 15 秒打一行心跳，让用户看得出"还在动"。
     */
    private int execStreaming(String[] cmd, String ldLibraryPath, StringBuilder sb,
                              long timeoutMs, long idleMs) throws Exception {
        ProcessBuilder pb = buildProcess(cmd, ldLibraryPath);
        final Process p = pb.start();
        final long startedAt = System.currentTimeMillis();
        sLastOutputAt = startedAt;
        final boolean[] timedOut = {false};
        final String[] why = {""};

        Thread watchdog = new Thread(() -> {
            long lastBeat = System.currentTimeMillis();
            try {
                // 走 Proc：API 24/25 上没有 Process#isAlive —— 以前这里会抛
                // NoSuchMethodError，被下面的 catch(Throwable) 吞掉，
                // 于是"卡死判定"在老机器上**永久失效**（见 Proc 的类注释）
                while (Proc.isAlive(p)) {
                    Thread.sleep(2000);
                    long now = System.currentTimeMillis();
                    long total = now - startedAt;
                    long idle = now - sLastOutputAt;
                    if (total > timeoutMs || idle > idleMs) {
                        timedOut[0] = true;
                        why[0] = total > timeoutMs
                                ? "总时长超过 " + (timeoutMs / 60000) + " 分钟"
                                : "已有 " + (idle / 1000) + " 秒没有任何输出";
                        liveProgress("  ⏱ 判定卡死（" + why[0] + "），正在强制终止…\n");
                        p.destroy();
                        Env.killStaleDsh(Env.base(MainActivity.this));
                        return;
                    }
                    if (now - lastBeat >= HEARTBEAT_MS) {
                        lastBeat = now;
                        liveProgress("  … 仍在进行（已 " + fmtDuration(total) + "）\n");
                    }
                }
            } catch (InterruptedException ignore) {
                // 正常结束（主线程会 interrupt 看门狗）
            } catch (Throwable t) {
                Log.w(TAG, "watchdog error", t);
            }
        }, "exec-watchdog");
        watchdog.setDaemon(true);
        watchdog.start();

        try (BufferedReader br = new BufferedReader(
                new InputStreamReader(p.getInputStream(), StandardCharsets.UTF_8))) {
            String line;
            int n = 0;
            while ((line = br.readLine()) != null) {
                sLastOutputAt = System.currentTimeMillis();
                n++;
                if (n <= 400 || n % 20 == 0) {        // 限制写入量，避免报告爆炸
                    appendReport("    | " + line + "\n");
                }
                // 保留最后若干行 —— 失败时要把它原样摊给用户看
                synchronized (sExecTail) {
                    sExecTail.addLast(line);
                    while (sExecTail.size() > EXEC_TAIL_MAX) sExecTail.removeFirst();
                }
                // 像报错的行实时显示到界面上，否则用户只能干等
                if (looksLikeErrorLine(line)) {
                    liveProgress("    ↳ " + line + "\n");
                }
            }
        } catch (Throwable readErr) {
            /*
             * 看门狗 destroy() 之后，这里的 readLine() 会抛
             * "InterruptedIOException: read interrupted by close() on another thread"。
             * 那是**我们主动杀进程**造成的，不是真的错误 —— 必须换成
             * 人话的 TimeoutException，否则用户（和日志）看到的是一串 Java 异常，
             * 完全不知道是"卡死超时"。
             */
            if (timedOut[0]) {
                throw new java.util.concurrent.TimeoutException("命令卡死：" + why[0]);
            }
            throw readErr;
        }
        int code = p.waitFor();
        watchdog.interrupt();
        if (timedOut[0]) {
            throw new java.util.concurrent.TimeoutException("命令卡死：" + why[0]);
        }
        return code;
    }

    // ── Phase 1c/2：dsh web 的启动与 URL 解析已移到 DshService ──
    // （原因：进程必须属于前台服务才能在 App 退到后台后存活。
    //   Activity 只负责启动服务并轮询 DshService.getUrl()。）
    //
    // 原来这里还有一个 extractLoopbackUrl()：只要看到 127.0.0.1 就抓。
    // 它已经没有任何调用者，而且那个"看到回环就抓"的思路正是
    // "插件面板把界面顶掉"事故的根源 —— 现在统一由 UrlPick 负责（只认带 token 的
    // DSH 地址），所以把这个死方法删掉，免得以后有人又把它捡回去用。

    /**
     * 显示「已就绪」之后、开始收尾之前的停顿。
     *
     * <p>为什么要专门停这一下（用户要求）：原来是在 {@link #onServerReady} 里
     * 直接让 WebView 变可见 + 载入页面，然后才想起播收尾 —— 页面一瞬间就盖在
     * 开屏上面，**收尾那段倒放（直角→矩形→空心线→点）根本来不及被看见**。
     * 现在：先让读数停在「已就绪 100%」半秒，再播收尾，收尾播完才把页面交出来。
     */
    private static final long READY_HOLD_MS = 0L;

    /**
     * 后台把旧内核换成随包那一档，换完自动重启 dsh（2026-11-05 用户要求）。
     *
     * <h3>为什么是"后台 + 自动重启"而不是"启动时同步装"</h3>
     * 上一版就是在启动路径里跑 npm：官方都说 5~15 分钟，网一慢用户就永远停在
     * "初始化中"（当天线上事故）。现在改成：先让用户**进得去**，再在后台换，
     * 换完自己重启一次 —— 用户体感是"打开→用着用着闪一下→好了"，
     * 而不是"卡在转圈等十几分钟"。
     *
     * <h3>哪些情况不做</h3>
     * <ul>
     *   <li>本机有离线内核包（那在启动路径里几秒就换完了，走不到这里）；</li>
     *   <li>内核已经不比随包的旧（装得更新的一概不动）；</li>
     *   <li>这一版已经试过（失败不无限重试 —— 用户的电池和流量都不该被我们耗）。</li>
     * </ul>
     *
     * <p>离线包**只有在比基线新/同版**时才算"启动路径会处理"（2026-11-22）；
     * 旧包（例如 rc.1 时期打的）不再挡住这里的 npm 升级，否则 rc.1 用户的
     * 设置保存永远坏着。
     */
    private void maybeAutoUpgradeKernel() {
        try {
            if (!KernelUpgrade.bundledNewer(this)) return;
            if (KernelUpgrade.offlinePkgFresh()) return;
            android.content.SharedPreferences sp = getSharedPreferences(DshService.PREFS, MODE_PRIVATE);
            String target = KernelUpgrade.BUNDLED_VERSION;
            String doneVer = sp.getString("auto_kernel_done_target", "");
            int tries = sp.getInt("auto_kernel_tries_" + target, 0);
            if (target.equals(doneVer) || tries >= 2) return;
            if (!sAutoKernelBusy.compareAndSet(false, true)) return;
            sp.edit().putInt("auto_kernel_tries_" + target, tries + 1).apply();

            final String cur = KernelUpgrade.installedVersion(this);
            appendReport("\n[内核] 容器里是 " + cur + "，比随包目标 " + target
                    + " 旧 → 先自动备份会话再静默替换内核（不触碰会话与配置，数据不丢失）\n");
            toast("正在自动更新内核至 " + target + "（已保护会话数据，无需手动操作）");
            new Thread(() -> {
                try {
                    // ① 升级前先备份会话与归档，确保任何情况下用户数据零丢失
                    try {
                        SessionBackup.Result bak = SessionBackup.run(getApplicationContext(), "pre-kernel-" + target);
                        appendReport("[内核] 升级前会话备份完成：" + bak.sessions + " 个会话 / "
                                + bak.archived + " 个归档\n");
                    } catch (Throwable bt) {
                        appendReport("[内核] 升级前备份跳过（不影响原有会话目录）：" + bt + "\n");
                    }
                    // ② 仅替换 @deepseek-ai 内核树（不碰 /root/.dsh/sessions 与配置），保留 @deepseek-ai.prev 回滚点
                    String err = KernelUpgrade.repairKernel(getApplicationContext(),
                            target,
                            line -> appendReport("   " + line + "\n"));
                    if (err == null) {
                        KernelUpgrade.repairExecBits(getApplicationContext());
                        sp.edit().putString("auto_kernel_done_target", target).apply();
                        appendReport("[内核] ✅ 已无损升级至 " + target + "，正在加载新内核\n");
                        Surface.emit(getApplicationContext(), "kernel", "内核已自动更新到 " + target);
                        Healthy.snapshotKernelAsync(getApplicationContext());
                        runOnUiThread(() -> {
                            toast("内核已更新到 " + target + "，正在切换到新内核…");
                            applyApiKeyAndMaybeRestart();
                        });
                    } else {
                        appendReport("[内核] ❌ 自动升级未完成（旧内核与会话数据完好）：" + err + "\n");
                    }
                } catch (Throwable t) {
                    appendReport("[内核] ❌ 自动升级异常（旧内核与会话数据完好）：" + t + "\n");
                } finally {
                    sAutoKernelBusy.set(false);
                }
            }, "auto-kernel").start();
        } catch (Throwable t) {
            Log.w(TAG, "自动内核升级跳过", t);
        }
    }

    /** Node 迁移同一时刻只跑一个。 */
    private static final java.util.concurrent.atomic.AtomicBoolean sNodeMigBusy =
            new java.util.concurrent.atomic.AtomicBoolean(false);

    /**
     * 老用户容器里还是旧 Node（v22）时，在后台迁到新 Node（v24）。
     * 不在启动路径上跑；每个 App 版本最多尝试 2 次，失败就继续用旧 Node。
     * 迁完重启 dsh，服务就绪后 onServerReady 会再走 maybeAutoUpgradeKernel 继续升内核。
     */
    private void maybeMigrateNode() {
        try {
            final android.content.SharedPreferences sp = getSharedPreferences(DshService.PREFS, MODE_PRIVATE);
            final String key = "node_mig_tries_" + appVersionCode();
            final int tries = sp.getInt(key, 0);
            if (tries >= 2) return;
            if (!sNodeMigBusy.compareAndSet(false, true)) return;
            sp.edit().putInt(key, tries + 1).apply();
            appendReport("\n[Node] 容器里是旧版 Node → 后台迁移到 " + NodeInfo.NODE_VERSION + "（界面照常用，迁完自动重启一次）\n");
            toast("正在后台升级容器 Node，期间可以正常用，完成后会自动重启");
            NodeMigrate.startAsync(this, line -> appendReport("   " + line + "\n"), err -> {
                sNodeMigBusy.set(false);
                if (err == null) {
                    appendReport("[Node] ✅ 已迁移到 " + NodeInfo.NODE_VERSION + "，重启 dsh\n");
                    runOnUiThread(() -> {
                        toast("Node 已升级，正在重启 DSH…");
                        applyApiKeyAndMaybeRestart();
                    });
                } else {
                    appendReport("[Node] ❌ 迁移失败，继续使用旧 Node：" + err + "\n");
                }
            });
        } catch (Throwable t) {
            sNodeMigBusy.set(false);
            Log.w(TAG, "Node 迁移跳过", t);
        }
    }

    /** 自动内核替换同一时刻只跑一个。 */
    private static final java.util.concurrent.atomic.AtomicBoolean sAutoKernelBusy =
            new java.util.concurrent.atomic.AtomicBoolean(false);
    /** 本版是否已经尝试过自动替换（失败不无限重试）。 */
    private static final String KEY_AUTO_KERNEL_VER = "auto_kernel_ver";

    private void onServerReady(String url) {
        runOnUiThread(() -> {
            if (rendererBlocked || isFinishing() || isDestroyed()) return;
            /*
             * 界面已经起来了 —— 在这里才考虑"自动替换内核"。
             *
             * 用户要求（2026-11-05）："让用户自己点升级内核很危险，让它们安装自动替换"。
             * 关键是**时机**：绝不能挡在启动路径上（上一版就是因为这个把一堆人卡在
             * "初始化中"）。现在放在服务就绪之后、后台线程里做，做完自动重启一次 dsh。
             */
            /*
             * ⚠️ 2026-11-25：这里**不再自动搬 Node**。
             *
             * 搬 Node 只在"要上 0.2.3-alpha"时才需要（alpha 要求 Node ≥24.22.3）；
             * 基线退回 rc.5 之后，旧 Node v22 跑 rc.5 一直是好的 ——
             * 而搬一次是 58 MB 下载 + 几万个文件的复制，放在启动后台会明显拖慢机器，
             * 还容易和内核重装抢磁盘。迁移代码保留（{@link NodeMigrate}），
             * 只在用户明确要装 alpha 时才调用。
             */
            NodeMigrate.cleanupOld(this);   // 只是删残留目录，低优先级、无网络
            /*
             * 老用户容器真正迁移到 Node v24.22.3（覆盖 v22 / v23 等任意旧目录）：
             * 延后 12 秒再在低优先级后台线程启动，不与首屏渲染和启动 IO 争抢；
             * 迁完验证新 Node + dsh 均可运行才原子替换并重启一次，失败则原地保留旧 Node。
             */
            if (!Env.IS_SU && NodeMigrate.pending(this)) {
                uiHandler.postDelayed(() -> {
                    try {
                        if (!isFinishing() && NodeMigrate.pending(MainActivity.this)) {
                            maybeMigrateNode();
                        }
                    } catch (Throwable ignore) { }
                }, 12_000L);
            }
            // ⚠️ 内核升级已前移到启动 dsh 之前（runAllTests），绝不在 DSH 运行期间热替换 @deepseek-ai
            // 二分排查：这次起来了 → 刚才放回来的那半数插件是干净的
            bisectOnBootOk();
            /*
             * 内核留底（2026-11-09 用户报告问题 3）：
             * 内核坏掉时唯一的离线路是 /sdcard/.dsh-phone/kernel.tgz，可它一直是
             * 维护者手动放的 —— 用户那边从来就没有。现在 App 趁内核还能跑自己打一份。
             * 延后 3 分钟、只在第一次做：不能跟启动抢 IO，也不能天天占着刷盘。
             */
            new Thread(() -> {
                try {
                    Thread.sleep(180_000L);
                    String msg = KernelUpgrade.makeOfflinePkg(getApplicationContext(),
                            line -> appendReport("  [内核留底] " + line + "\n"));
                    appendReport("  [内核留底] " + msg + "\n");
                } catch (Throwable t) {
                    Log.w(TAG, "内核留底失败", t);
                }
            }, "offline-pkg").start();
            bootAwake = false;
            updateAwake();
            statusBar.setText("DSH 运行中 · 127.0.0.1:" + Env.DSH_PORT);
            if (initPanel != null) initPanel.setVisibility(View.GONE);
            output.setVisibility(View.GONE);
            /*
             * ★ 这里**先不显示 WebView、也先不 loadUrl**。
             *
             * 踩过的坑：原来一上来就 `webView.setVisibility(VISIBLE) + loadUrl(url)`，
             * 页面立刻盖住开屏 —— 收尾倒放虽然代码在跑（日志里 t 确实从 1.65 退回 0），
             * 但**肉眼完全看不到**，用户反馈"根本就没有发生这个过程"。
             * 现在把"交棒"推迟到收尾播完之后，收尾才是真的看得见。
             */
            final View v = splash;
            /*
             * ── 交棒策略（2026-10-17 改，用户要求"动画结尾盖住 DSH 自己转圈那段"）──
             *
             * 原顺序：收尾播完 → 才 loadUrl → 页面可见。于是收尾一结束就露出一张空白页，
             * DSH 自己还要再转约 3.6 秒（实测 7.6s 服务就绪 → 11.2s 页面才画出来），
             * 那 3.6 秒正是用户感觉"拖慢"的地方。
             *
             * 现在拆成两半：**立刻在后台加载（开屏仍盖着）**，等 onPageFinished 再揭幕。
             * DSH 的转圈全程在开屏底下跑完，用户看到的是一个连续动画 → 无缝。
             */
            final Runnable loadNow = () -> {
                try {
                    webView.loadUrl(url);
                    appendReport("  WebView 开始加载（开屏仍遮着）: " + url + "\n");
                } catch (Throwable t) {
                    Log.w(TAG, "loadUrl 失败", t);
                }
            };
            final Runnable handOver = () -> {
                if (rendererBlocked || isFinishing() || isDestroyed()) return;
                if (initPanel != null) initPanel.setVisibility(View.GONE);
                output.setVisibility(View.GONE);
                try {
                    webView.setVisibility(View.VISIBLE);
                } catch (Throwable ignore) { }
                dismissSplash();
            };

            if (v == null) {
                loadNow.run();
                restoreWindowChrome();
                hideTopBar();
                handOver.run();
                return;
            }

            splashSetProgress(v, 1f);                    // 读数补满：已就绪 / 100.0%
            /*
             * ⚠️ 必须**两边都满足**才揭幕（2026-10-17 第二次修）。
             *
             * 上一次我让 onPageFinished 一到就揭幕 —— 结果页面约 11.2 秒就加载完，
             * 而收尾动画要 1.7 秒，于是收尾播到一半就被切掉
             * （用户原话："动画结尾没播完，要不就加快结尾播放速度试试"）。
             *
             * 现在拆成两个条件：
             *   pageOk     —— 页面真的画好了（onPageFinished）
             *   endingDone —— 收尾动画播完了（collapse 回调）
             * 任一条件变化都调一次 tryReveal，**两个都满足**才真的揭开。
             * 于是"转圈藏在开屏底下"和"收尾完整播完"两个目标同时成立。
             */
            final boolean[] pageOk = {false}, endingDone = {false}, done = {false};
            final Runnable[] tryReveal = new Runnable[1];
            tryReveal[0] = () -> {
                if (done[0]) return;
                if (!pageOk[0] || !endingDone[0]) return;
                done[0] = true;
                pageReveal = null;
                handOver.run();
            };
            // onPageFinished 只负责把 pageOk 置真，揭不揭由 tryReveal 决定
            pageReveal = () -> {
                pageOk[0] = true;
                tryReveal[0].run();
            };

            // ① 立刻开始后台加载（开屏还盖着，用户看不到 DSH 的转圈）
            loadNow.run();

            // ② 让"已就绪"先停一下，再开始倒放
            final long shown = SystemClock.uptimeMillis() - splashShownAt;
            final long wait = Math.max(READY_HOLD_MS, SPLASH_MIN_MS - shown);
            final Runnable endFinish = () -> {
                endingDone[0] = true;
                tryReveal[0].run();
            };
            v.postDelayed(() -> splashCollapse(v, endFinish), wait);
            // 兜底 1：收尾回调万一没来，也当它播完了
            v.postDelayed(endFinish, wait + 1800);
            // 兜底 2：页面迟迟不加载完（白屏/失败），绝不把开屏卡成永久封面
            v.postDelayed(() -> {
                pageOk[0] = true;
                endingDone[0] = true;
                tryReveal[0].run();
            }, wait + PAGE_REVEAL_MAX_MS);

            restoreWindowChrome();   // 开屏收起，系统栏交还系统
            hideTopBar();
        });
    }

    /** 就绪后把整条状态栏收起 —— 它常年挡在最上方影响视野。 */
    private void hideTopBar() {
        if (topBar != null) {
            topBar.animate().alpha(0f).setDuration(300).withEndAction(() -> {
                if (topBar != null) topBar.setVisibility(View.GONE);
            }).start();
        }
    }

    /**
     * 收起开屏动画（淡出）。**幂等**，可以从任何路径调用。
     *
     * <h3>为什么"一定能被收起"是硬要求</h3>
     * 这块动画盖住的正是启动日志与「重试」按钮。如果启动失败而它没收起，
     * 用户就卡在一个永远在转的开屏上 —— 比看到一屏报错还糟。
     * 所以它至少有四条退路：
     * <ol>
     *   <li>服务就绪（{@link #onServerReady}）；</li>
     *   <li>启动失败 / 亮出日志面板时（见 onPluginBootFailed 等处）；</li>
     *   <li>用户**点一下**屏幕（本类构造函数里注册的点击）；</li>
     *   <li>兜底超时：即便上面都没发生，{@link #SPLASH_MAX_MS} 之后自动收起。</li>
     * </ol>
     */
    private final Runnable splashTimeout = () -> dismissSplash(true);

    private void dismissSplash() { dismissSplash(false); }

    private void dismissSplash(boolean tapped) {
        final View cover = splash;
        if (cover == null) return;
        splash = null;
        uiHandler.removeCallbacks(splashTimeout);
        cover.setOnClickListener(null);
        boolean terminal = webView == null || webView.getVisibility() != View.VISIBLE;
        if (terminal) {
            restoreWindowChrome();
            applyStatusBarIconTint(panelLight);
            if (tapped && initPanel != null) {
                // Server may already be up while the first page is still rendering.
                initPanel.setVisibility(View.VISIBLE);
                output.setVisibility(View.VISIBLE);
                if (pageReveal != null) {
                    InitUi.progress(statusBar,1f,panelLight);
                    InitUi.status(statusBar,BuildConfig.APP_BRAND + " · 加载界面","服务已就绪",panelLight);
                }
            }
            applyContentPadding();
        }
        final boolean animate = tapped && terminal && !HighFps.isPowerSave(this);
        final Runnable remove = () -> {
            if (cover.getParent() instanceof ViewGroup) {
                splashStop(cover);
                ((ViewGroup)cover.getParent()).removeView(cover);
            }
        };
        Runnable hide = () -> {
            // Keep the live frame until it fades out. stopAnimating() clears all artwork.
            if (animate && initPanel != null && initPanel.isShown()) {
                initPanel.setTranslationY(Ui.dp(this,14));
                initPanel.animate().translationY(0).setDuration(320)
                        .setInterpolator(new android.view.animation.DecelerateInterpolator()).start();
            }
            cover.animate().alpha(0f).scaleX(animate ? 1.025f : 1f).scaleY(animate ? 1.025f : 1f)
                    .setDuration(animate ? 290 : 140)
                    .setInterpolator(new android.view.animation.AccelerateDecelerateInterpolator())
                    .withEndAction(remove).start();
            uiHandler.postDelayed(remove,650);
        };
        long wait = tapped ? 0 : Math.max(0L,SPLASH_MIN_MS-(SystemClock.uptimeMillis()-splashShownAt));
        if (wait > 0) uiHandler.postDelayed(hide,wait); else hide.run();
    }

    // ── 插件把前端卡死时的自救（配合 patch.js 的 bootWatchdog）──────────

    private static final String KEY_BOOT_FAIL = "boot_fail_count";

    /** 自动自救（停用第三方插件）已经做过几次 —— 用来防止"停用→重启"无限打转。 */
    private static final String KEY_AUTO_FIX = "auto_fix_count";

    /**
     * 自动自救次数上限。
     *
     * <p>为什么必须有上限：如果界面起不来**不是因为插件**（容器坏了、网络断了、
     * 版本不匹配……），那"停用插件 + 重启"永远不会成功 —— 没有上限就是无限重启，
     * 用户会看到界面一直闪、插件一个个消失。超过上限就停止自动动手，
     * 改成亮面板把决定权交回用户，并提示发日志。
     */
    private static final int AUTO_FIX_MAX = 3;

    /**
     * 用户点过「显示界面」之后，本次运行不再对前端自检做任何自动动作。
     *
     * <p>为什么必须是"用户说了算"：自检靠的是文案特征，判定权本就不该高于用户 ——
     * 一旦判错（会话里引用了启动报错、DSH 改了启动卡结构…），
     * 用户唯一的出路就只剩卸载重装。给他一个"我不认这个判定"的按钮，
     * 代价只是"这次不自动停插件"，比把插件摘光、界面还进不去要轻得多。
     */
    private volatile boolean suppressBootWatchdog = false;

    private int autoFixCount() {
        try {
            return getSharedPreferences(PhoneBridge.PREFS, MODE_PRIVATE).getInt(KEY_AUTO_FIX, 0);
        } catch (Throwable t) { return 0; }
    }

    private void setAutoFixCount(int n) {
        try {
            getSharedPreferences(PhoneBridge.PREFS, MODE_PRIVATE).edit()
                    .putInt(KEY_AUTO_FIX, n).apply();
        } catch (Throwable ignore) { }
    }

    private int bootFailCount() {
        try {
            return getSharedPreferences(PhoneBridge.PREFS, MODE_PRIVATE).getInt(KEY_BOOT_FAIL, 0);
        } catch (Throwable t) { return 0; }
    }

    private void setBootFailCount(int n) {
        try {
            getSharedPreferences(PhoneBridge.PREFS, MODE_PRIVATE).edit()
                    .putInt(KEY_BOOT_FAIL, n).apply();
        } catch (Throwable ignore) { }
    }

    /** 逗号连起来，给对话框用。 */
    private static String join(List<String> list) {
        StringBuilder sb = new StringBuilder();
        for (String s : list) { if (sb.length() > 0) sb.append("、"); sb.append(s); }
        return sb.length() == 0 ? "（无）" : sb.toString();
    }

    /** 官方三件套 + 自带插件 —— 这些不该被"自救"停掉（名单在 Env，只有一份）。 */
    private static boolean isProtectedBundle(String name) {
        return Env.safeBundles().contains(name);
    }

    /** profile 里**不是**官方/自带的那些（也就是用户自己装的第三方插件）。 */
    /**
     * 该被停用的第三方插件 —— **从磁盘上发现，而不是只看 profile.bundles**。
     *
     * <p>为什么改（真机事故）：肇事插件 `dsh-agnes-multimodal-fixed` 不在 bundles 里，
     * 于是"候选为空 → 停用 0 个 → 撞上自动自救上限 → 放弃"，
     * 用户就一直卡在"Failed to load plugins"那屏出不来。
     * 现在交给 {@link Env#discoverThirdParty} 把 bundles / cordis.patch.yml /
     * node_modules 三处一起扫，并排除官方包与自带插件。
     */
    private List<String> thirdPartyBundles() {
        List<String> out = new java.util.ArrayList<>();
        try {
            for (String b : Env.discoverThirdParty(this)) {
                if (!isProtectedBundle(b)) out.add(b);
            }
        } catch (Throwable ignore) { }
        return out;
    }

    /*
     * ── "这段失败原文里点名了哪个插件"以前是两个私有方法写在这里 ──
     *
     * 现在搬到了 {@link PluginMsg}（纯逻辑，可以用 tools/PluginMsgSelfTest.java
     * 拿真机日志跑回归）。原因是一个真实的漏判：
     * DSH 0.2 的启动卡打出来的是 `dsh-pet: import failed (see console …)`，
     * 而旧正则要求冒号后面**直接**是 pending/failed/error —— 认不出 "import failed"，
     * 于是 App 当成"没点名"，退化成"停掉全部第三方插件"：
     * 用户真机上 8 个插件被一次性摘掉，界面反而再也进不去。
     */

    /**
     * 前端自检报告"插件把界面卡住了"时的自救入口。
     *
     * <h3>为什么这件事必须由 App 做</h3>
     * 前端卡死时用户**什么都点不到** —— 状态栏在"服务就绪"后已经被收起，
     * WebView 里是一屏白或一屏报错，唯一出路是卸载重装（容器 150MB 白下）。
     * 所以这里要：亮回顶栏 → 说清原因 → 给一键"停用坏插件 / 安全模式"的出口。
     *
     * <p>连续两次失败就**自动**进安全模式：坏插件不会自己好，
     * 让用户在同一个坑里反复点「重试」是最糟的体验。
     */
    /**
     * 把插件传来的路径限制在**共享存储**里（容器里的 /sdcard 就是它）。
     *
     * <p>为什么要这么小心：面板可以列目录，而 App 自己的私有目录（含容器、API Key、
     * 白名单）就在同一个进程能摸到的地方。规范化之后做前缀校验，
     * 目录穿越（`../`）与绝对路径越界都会被挡掉。
     *
     * @return 可用的目录/文件；越界或非法返回 null
     */
    private static File resolveSharedDir(String path) {
        try {
            File ext = android.os.Environment.getExternalStorageDirectory();
            String rootPath = ext.getCanonicalPath();
            if (path == null || path.trim().isEmpty()) return ext;
            String p = path.trim();
            // 容器视角的几种写法都归一到共享存储根
            if (p.equals("/sdcard") || p.equals("/") || p.equals(rootPath)) return ext;
            if (p.startsWith("/sdcard/")) p = p.substring("/sdcard".length());
            else if (p.startsWith("/storage/emulated/0/")) p = p.substring("/storage/emulated/0".length());
            else if (p.startsWith(rootPath)) p = p.substring(rootPath.length());
            File f = new File(ext, p);
            String canon = f.getCanonicalPath();
            if (!canon.equals(rootPath) && !canon.startsWith(rootPath + File.separator)) return null;
            return f;
        } catch (Throwable t) {
            return null;
        }
    }

    /**
     * 前端自检报告"插件把界面卡住了"时的自救入口。
     *
     * <h3>为什么这件事必须由 App 做</h3>
     * 前端卡死时用户**什么都点不到** —— 状态栏在"服务就绪"后已经被收起，
     * WebView 里是一屏白或一屏报错，唯一出路是卸载重装（容器 150MB 白下）。
     *
     * <h3>现在的行为：进不去就**自动**把第三方插件停掉</h3>
     * 第一次上报就动手，不等用户点（用户要的就是这个）：
     *   · 上报里点名了某个插件 → 只停它；
     *   · 没点名（例如"空白 25 秒"）→ 停掉全部第三方插件；
     *   然后自动重启 dsh。停用的清单记在 App 的 prefs 里，
     *   可以从「手机权限 → 插件安全模式」一键恢复。
     *
     * <p>自动动手有上限（{@link #AUTO_FIX_MAX}）：如果根本不是插件的问题，
     * "停用+重启"永远救不回来，没有上限就会无限重启、插件还会一个个消失。
     * 超过上限就停止自动动手，改为亮面板把决定权交回用户。
     */
    private void onPluginBootFailed(String detail) {
        /*
         * 用户点过「显示界面」= 他已经明确表示"这次判定我不认"。
         * 那就别再自动停用插件、也别再弹面板打断他 —— 只记日志。
         * （进程级开关：重启 App 后自检重新生效。）
         */
        if (suppressBootWatchdog) {
            appendReport("  · 前端自检上报（已按用户选择忽略）\n"
                    + (detail == null || detail.isEmpty() ? "" : detail + "\n"));
            return;
        }
        appendReport("  ⚠️ 前端自检：插件可能把界面卡住了\n"
                + (detail == null || detail.isEmpty() ? "" : detail + "\n"));

        /*
         * ── 先排掉"根本不是插件的问题"：系统 WebView 太旧 ──
         *
         * 老手机（用户反馈的那台 iQOO 1 这类）出厂自带的系统 WebView 可能是
         * Chrome 6x/7x，而 DSH 的前端是按现代浏览器打包的：**语法层面**就不认识
         * （可选链 ?. 、空值合并 ?? 这些在 Chrome 80 之前直接是 SyntaxError）。
         * 这种页面永远白屏，而且我们的兼容垫片救不了 —— 垫片补的是运行时缺的
         * 全局对象，救不了解析阶段就报错的脚本。
         *
         * 所以这条分支必须在"停用插件"之前：否则用户会看到插件一个个被停掉、
         * 界面照样起不来，最后只拿到一句"问题不在插件上"，什么也做不了。
         */
        if (webViewTooOld()) {
            setBootFailCount(bootFailCount() + 1);
            appendReport("  ⚠️ 系统 WebView 太旧（Chrome/" + webViewVersion
                    + "，需要 " + MIN_WEBVIEW_MAJOR + "+），这不是插件的问题，跳过自动停用\n");
            runOnUiThread(this::showWebViewTooOldPanel);
            return;
        }

        // 同时写到界面上：用户截图/复制日志时能看到这一行
        output.append("  ⚠️ 前端自检：插件可能把界面卡住了"
                + "（profile 里登记了 " + Env.profileBundles(this).size() + " 个插件："
                + join(Env.profileBundles(this)) + "）\n");

        int fails = bootFailCount() + 1;
        setBootFailCount(fails);

        /*
         * 先解析"原文里到底点名了谁"（纯逻辑在 PluginMsg 里，有回归测试）。
         *
         * 注意"点名"分三种，动作完全不同：
         *   · suspects      —— 登记在 profile 的第三方插件，可以停；
         *   · protectedOnes —— 官方/自带插件，停它们没用、停第三方更是白折腾；
         *   · unregistered  —— 名字不在 profile 里（写在 cordis.patch.yml 里，
         *                      或已经被上一次自动停用摘掉了），只能如实告诉用户。
         */
        List<String> registered = Env.profileBundles(this);
        PluginMsg.Parsed msg = PluginMsg.parse(detail, registered, Env.safeBundles());
        List<String> suspects = msg.suspects;
        boolean namedProtected = !msg.protectedOnes.isEmpty();

        /*
         * ── 自动自救：进不去就自己把第三方插件停掉 ──
         *
         * 用户的要求是"进不去就自动禁用第三方插件"，所以**第一次失败就动手**，
         * 不再先弹面板等他点一下 —— 他此刻面对的是一屏白/一屏报错，
         * 让他先看懂面板再点按钮，本身就是负担。
         *
         * 停谁，分两档：
         *   · 报错文本里点名了的（suspects）→ 只停它们，最精准；
         *   · 没点名（例如"空白 25 秒"这种没有任何文字的上报）→ 退化为安全模式，
         *     停掉**全部**第三方插件。
         *
         * 什么时候不自作主张：
         *   · 点名的是**官方/自带**插件 → 停第三方插件对这种情况毫无帮助，
         *     只会把用户自己的插件摘掉（真机上就是这么把 8 个一起摘没的）；
         *   · profile 里压根没有第三方插件可停 → 问题不在插件上，
         *     亮面板让用户看日志、给「重试」；
         *   · 已经自动救过 AUTO_FIX_MAX 次 → 说明停了也没用，
         *     不能无限"停用→重启"，此时改成亮面板 + 让用户发日志。
         */
        List<String> autoTargets = suspects.isEmpty() ? thirdPartyBundles() : suspects;
        boolean canAuto = !namedProtected && fails <= AUTO_FIX_MAX && !autoTargets.isEmpty();

        if (canAuto) {
            int n = Env.disableBundles(this, autoTargets);
            setAutoFixCount(autoFixCount() + 1);
            logSafeModeResult("自动停用并重启", n);
            appendReport("     判定依据：" + (suspects.isEmpty()
                    ? "上报里没有点名（按安全模式处理：停掉全部第三方插件）"
                    : "上报里点名了 " + PluginMsg.join(suspects, 6))
                    + (msg.pluginRelated ? " · 文本特征：插件相关" : "") + "\n");
            final int stopped = n;
            runOnUiThread(() -> {
                android.widget.Toast.makeText(this,
                        "界面起不来，已自动停用 " + stopped + " 个第三方插件并重启"
                      + "（可在「手机权限 → 插件安全模式」恢复）",
                        android.widget.Toast.LENGTH_LONG).show();
                output.append("  🛠 自动自救：已停用 " + stopped + " 个插件 → "
                        + join(Env.disabledBundles(this))
                        + "\n     恢复入口：设置 → 手机权限 → 插件安全模式（可一键恢复被停的插件）\n");
            });
            restartDshAndWait();
            return;
        }

        runOnUiThread(() -> {
            // 顶栏在就绪后被收起来了，必须亮回来，否则这里一个可点的东西都没有
            if (topBar != null) {
                topBar.animate().cancel();
                topBar.setAlpha(1f);
                topBar.setVisibility(View.VISIBLE);
            }
            if (retryButton != null) retryButton.setVisibility(View.VISIBLE);
            // 必须收起开屏动画：它盖住的正是这块日志与「重试」
            dismissSplash();
            if (initPanel != null) initPanel.setVisibility(View.VISIBLE);
            output.setVisibility(View.VISIBLE);
            webView.setVisibility(View.GONE);

            /*
             * 走到这里说明"自动自救"没用上或没管用，必须把**到底是哪种情况**说清楚。
             *
             * 0.2.8.4 修的地方：以前只要"没有第三方插件可停"就一口咬定
             * "问题不在插件上" —— 可是用户明明刚被我们摘光了插件，
             * 那句结论既不真、也让他无处可去（用户反馈原话：
             * "安全模式又出现问题了"）。现在四种情况分开说：
             *   · 自动救过但没用；
             *   · 点名的是官方/自带插件（这次没动你的插件）；
             *   · 第三方插件**已经全停了**（这次没再动）；
             *   · profile 里本来就没有第三方插件。
             */
            StringBuilder sb = new StringBuilder();
            List<String> alreadyDisabled = Env.disabledBundles(this);
            if (namedProtected) {
                sb.append("这次点名的是**自带/官方插件**（")
                  .append(PluginMsg.join(msg.protectedOnes, 4))
                  .append("）—— 停用第三方插件帮不上忙，所以这次没有动你的插件。\n\n");
            } else if (autoFixCount() > 0) {
                sb.append("已经自动停用第三方插件并重启过 ")
                  .append(autoFixCount()).append(" 次，界面仍然起不来 —— ")
                  .append("所以问题很可能不在插件上（容器/网络/版本不匹配都可能导致）。\n\n");
            } else if (!alreadyDisabled.isEmpty()) {
                sb.append("第三方插件**已经全部处于停用状态**（见下），界面还是没起来 —— ")
                  .append("这次没有再动任何插件。\n\n");
            } else {
                sb.append("界面没能加载出来，但 profile 里没有第三方插件可停 —— ")
                  .append("问题不在插件上。\n\n");
            }
            sb.append("DSH 0.2 改过一些内部服务名（例如 settingsScope 变成了 settings），")
              .append("为 0.1.x 写的插件会一直等一个不存在的服务，")
              .append("前端就永远停在 pending —— 那类问题会自动被停用处理掉。\n\n");
            // 把"profile 里到底登记了哪些插件"摊出来 —— 排查和自救都要靠它
            sb.append("profile 里登记了 ").append(registered.size()).append(" 个插件：")
              .append(join(registered)).append("\n\n");
            // 顺手把系统 WebView 版本也报出来：老机器上"永远白屏"很多时候就是它
            sb.append("系统 WebView：Chrome/").append(webViewVersion)
              .append(webViewMajor > 0 ? "（需要 " + MIN_WEBVIEW_MAJOR + "+）" : "").append("\n\n");
            if (jsCompatRewrite) {
                sb.append("这台机器的 WebView 偏旧，App 已经**在传输中改写**过 JS 语法"
                        + "（class static block）。如果界面还是空白，报告里会有 "
                        + "[页面console] 那几行 —— 那是页面自己报的错，"
                        + "把它「复制运行日志」发我就能定位。\n\n");
            }
            if (!msg.named.isEmpty()) {
                sb.append("上报里点名了：").append(PluginMsg.join(msg.named, 6)).append('\n');
                if (!msg.unregistered.isEmpty()) {
                    sb.append("  · ").append(PluginMsg.join(msg.unregistered, 4))
                      .append(" 不在 profile 的插件列表里 —— 可能写在 cordis.patch.yml 的 ")
                      .append("insert 里（App 停不了它），也可能是上一次自动停用已经摘掉的。\n");
                }
                sb.append('\n');
            }
            if (!alreadyDisabled.isEmpty()) {
                sb.append("已停用待恢复：").append(join(alreadyDisabled)).append("\n\n");
            }
            // patch 层里的插件：App 停不了它们，但排查时必须知道有这几行
            String patchPlugins = Env.patchLayerPlugins(this);
            if (!patchPlugins.isEmpty()) {
                sb.append("cordis.patch.yml 里还写着这些插件（App 不能自动停用，")
                  .append("要停得自己改那个文件）：").append(patchPlugins).append("\n\n");
            }
            sb.append("界面完全进不去时，点「强制停用全部第三方插件并重启」：")
              .append("它会像安全模式那样把所有第三方插件摘掉后重启（官方与自带插件不受影响，")
              .append("清单可在「手机权限 → 插件安全模式」里一键恢复）。\n\n");
            sb.append("如果你觉得是 App 判错了（界面其实能看见），点「显示界面」就能进去。")
              .append("要把日志发给开发者，点「复制日志」。");

            /*
             * 面板改成自定义布局：要放 **4 个**动作。
             *
             * 为什么把「安全模式并重启」加回来（0.2.8.4 曾经拿掉过）：
             *   当时的理由是"能走到这个面板就说明停插件没用" —— 这句话对**自动**自救成立，
             *   对**用户手动**点一下并不成立：真出现"界面完全进不去、又没被自动救回来"
             *   的情况（自检没上报 / 上报里没点名 / 已经救满 2 次），用户需要有一步
             *   "我不管了，把第三方插件全停掉"的动作。没有它，用户只能卸载重装。
             *   所以：自动路径保留全部护栏（只在确认启动卡失败时动手、点名自带插件时不动手），
             *   手动路径把决定权完全交回用户 —— 这是两件事，不该一起拿掉。
             */
            LinearLayout box = new LinearLayout(this);
            box.setOrientation(LinearLayout.VERTICAL);
            int px = Ui.dp(this, 20);
            box.setPadding(px, Ui.dp(this, 8), px, Ui.dp(this, 12));

            ScrollView sc = new ScrollView(this);
            sc.setLayoutParams(new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, Ui.dp(this, 280)));
            TextView tv = new TextView(this);
            tv.setText(sb.toString());
            tv.setTextSize(14);
            tv.setTextColor(Ui.TEXT);
            tv.setLineSpacing(Ui.dp(this, 3), 1f);
            sc.addView(tv);
            box.addView(sc);

            box.addView(Ui.button(this, "重试", true, v -> restartDshAndWait()));
            box.addView(Ui.button(this, "强制停用全部第三方插件并重启", false, v -> {
                int n = Env.enterSafeMode(this);
                logSafeModeResult("手动停用全部第三方插件", n);
                android.widget.Toast.makeText(this,
                        n > 0 ? "已停用 " + n + " 个第三方插件，正在重启"
                              : "没有可停用的第三方插件，正在重启界面",
                        android.widget.Toast.LENGTH_LONG).show();
                restartDshAndWait();
            }));
            box.addView(Ui.button(this, "显示界面", false, v -> showWebViewAnyway()));
            box.addView(Ui.button(this, "复制日志", false, v -> copyLogToClipboard()));

            Panels.alert(this)
                    .setTitle("界面没能加载出来")
                    .setView(box)
                    .show();
        });
    }

    /**
     * 「显示界面」：把我们藏起来的 WebView 放回去，并且**本次运行不再自动判卡死**。
     *
     * <h3>为什么必须有这个出口</h3>
     * App 的自检只可能比 DSH 本身"更不懂" —— 它靠的是文案特征。真要判错了
     * （比如用户把启动报错粘进了对话、DSH 以后改了启动卡的结构），
     * 用户面对的是一屏日志 + 一个点不动的界面，唯一出路是卸载重装（容器 150MB 白下）。
     * 所以必须留一个"我判错了，让我进去"的按钮。
     *
     * <p>按下之后：本次进程内不再对任何上报做自动停用/弹面板（见
     * {@link #suppressBootWatchdog}），插件保持原样 —— 用户可以在 DSH 里
     * 自己看、自己修，真有问题再走「手机权限 → 插件安全模式」。
     */
    private void showWebViewAnyway() {
        suppressBootWatchdog = true;
        appendReport("  · 用户选择「显示界面」（忽略这次自检判定），本次运行不再自动停用插件\n");
        try {
            if (retryButton != null) retryButton.setVisibility(View.GONE);
            if (initPanel != null) initPanel.setVisibility(View.GONE);
            output.setVisibility(View.GONE);
            webView.setVisibility(View.VISIBLE);
            webView.requestFocus();
            if (topBar != null) {
                topBar.animate().alpha(0f).setDuration(300)
                        .withEndAction(() -> { if (topBar != null) topBar.setVisibility(View.GONE); })
                        .start();
            }
        } catch (Throwable t) {
            Log.w(TAG, "显示界面失败", t);
        }
    }

    /**
     * 把"停用插件"的结果直接写到界面上。
     *
     * <p>为什么值得专门打一行：这一步一旦没生效，用户看到的就只是
     * "重启了但界面还是坏的"，完全无从判断。这一行把三件事说清楚：
     * 停用了几个、现在 profile 里还剩谁、以后能在哪里恢复。
     */
    private void logSafeModeResult(String how, int n) {
        String line = "  [自救·" + how + "] 停用 " + n + " 个插件；"
                + "现在加载：" + join(Env.profileBundles(this))
                + "；待恢复：" + join(Env.disabledBundles(this)) + "\n";
        appendReport(line);
        output.append(line);
    }

    // ────────────────────────────────────────────────────────────────
    // 系统 WebView 版本门槛
    //
    // 用户反馈过"安卓低版本进不去，例如 iQOO 1 首次加载进不去"。这类机器上
    // 出厂自带的系统 WebView 可能是 Chrome 6x/7x，而 DSH 前端用了现代语法
    // （可选链 / 空值合并是 Chrome 80+，DSH 自己的打包目标更高），
    // 解析阶段就失败 —— 表现是**永远白屏**，我们的兼容垫片补不了这种情况
    //（垫片补运行时缺的全局对象，管不了解析错误）。
    //
    // 以前这种机器的结局是：界面白 → 前端自检上报空白 → App 判定"插件卡住"
    // → 停用插件 → 重启 → 还是白 …… 用户拿到的唯一提示是"问题不在插件上"。
    // 现在改成：先看 WebView 版本，太旧就直接说清楚 + 给一条能走的路。
    // ────────────────────────────────────────────────────────────────

    /**
     * 跑得动 DSH 前端的最低系统 WebView（Chrome 主版本）。
     *
     * <p>这个数字是"**实测**能跑起来的下限"，不是猜的：
     * 0.2.8 时定 87（垫片能补的运行时 API 大致到这一档），
     * 0.2.8.1 收到 **88** —— 因为 HONOR KOZ-AL00 / Chrome 88 的真机日志证明
     * 88 配合垫片 + 语法降级（见 {@link JsCompat}）能跑，而更低就没验证过了。
     */
    private static final int MIN_WEBVIEW_MAJOR = 88;

    /**
     * 需要**语法降级**的系统 WebView 上限：Chrome 94 起原生支持 class static block
     * （{@code static{…}}），低于它的机器要把这个语法在传输中改写掉。
     * 详见 {@link JsCompat} 的类注释（那是一次真实用户事故的根因）。
     */
    private static final int MIN_WEBVIEW_SYNTAX_MAJOR = 94;

    /**
     * 开发用的"强制开启语法降级"开关，**正式构建必须为 false**。
     *
     * <p>本机 WebView 是新的，永远不会走降级分支；要验证改写本身有没有把页面改坏，
     * 就得能强开它（配合 CDP 抓一次 served 的 bundle 看是否还含 {@code static{}）。
     */
    private static final boolean FORCE_ASSET_REWRITE = false;

    /** 是否对 JS 资源做语法降级改写（页面加载前定好，见 onCreate）。 */
    private volatile boolean jsCompatRewrite = false;

    /**
     * 从 UA 直接读到的 Chrome 主版本（onCreate 就有值）。
     *
     * <p>为什么单独存一份：{@link #webViewMajor} 要等页面加载完由页面里的 UA 回填，
     * 而**第一次**拦 JS 资源时它还是 -1 —— 报告里就会出现"Chrome/-1 不认识这个语法"
     * 这种自相矛盾的句子（真实日志里出现过）。这里存一份给报告用。
     */
    private volatile int webViewMajorFromUa = -1;

    /** 从 UA 里解析出来的 Chrome 主版本；-1 = 还没测到。 */
    private volatile int webViewMajor = -1;

    /** 系统 WebView 是不是旧到跑不动前端（版本没测到时不判定，避免误报）。 */
    private boolean webViewTooOld() {
        if (FORCE_WEBVIEW_TOO_OLD) return true;      // 仅开发期，见该常量的说明
        int v = webViewMajor;
        return v > 0 && v < MIN_WEBVIEW_MAJOR;
    }

    /**
     * 「WebView 太旧」面板：说清楚原因，并给一个能点的「去更新」。
     *
     * <p>为什么值得专做一个面板，而不是复用"界面没能加载出来"那个：
     * 那个面板的下一步动作是"停用插件 / 重试"—— 对这种情况**全是错的**。
     * 用户需要知道的是"去更新系统 WebView"，别的按钮只会让他白折腾。
     */
    private void showWebViewTooOldPanel() {
        try {
            if (topBar != null) {
                topBar.animate().cancel();
                topBar.setAlpha(1f);
                topBar.setVisibility(View.VISIBLE);
            }
            if (retryButton != null) retryButton.setVisibility(View.VISIBLE);
            // 必须收起开屏动画：它盖住的正是这块日志与「重试」
            dismissSplash();
            if (initPanel != null) initPanel.setVisibility(View.VISIBLE);
            output.setVisibility(View.VISIBLE);
            webView.setVisibility(View.GONE);

            String pkg = webViewPackageName();
            String msg = "这台手机的系统 WebView 是 Chrome/" + webViewVersion
                    + "，DSH 的界面需要 Chrome " + MIN_WEBVIEW_MAJOR + " 以上才能解析。\n\n"
                    + "症状就是：容器装好了、日志里一切正常，界面却一直是白的"
                    + "（页面脚本在**解析阶段**就报错，我们的兼容补丁救不了这种情况）。\n\n"
                    + "怎么修：更新系统 WebView ——\n"
                    + "  · 应用商店里搜「Android System WebView」或「Chrome」更新\n"
                    + "  · 系统设置 → 应用 → 显示系统应用 → 找 " + pkg + " → 看能不能更新\n"
                    + "  · 也可以自己下一个新版 WebView / Chrome 的安装包装上，"
                    + "再到「开发者选项 → WebView 实现」里选中它\n"
                    + "  · 都不行的话，这台机器装不了这个 App 的界面，"
                    + "可以把「手机权限 → 复制运行日志」发给我确认\n\n"
                    + "（报告里已记下 WebView 版本：" + webViewVersion + "）";

            appendReport("  ❌ 系统 WebView 太旧：Chrome/" + webViewVersion
                    + "（需要 " + MIN_WEBVIEW_MAJOR + "+，包名 " + pkg + "）\n");

            Panels.alert(this)
                    .setTitle("这台手机的系统 WebView 太旧")
                    .setMessage(msg)
                    .setPositiveButton("去更新", (d, w) -> openWebViewStorePage(pkg))
                    .setNeutralButton("仍然重试", (d, w) -> {
                        sForceFullTest = true;
                        startProvisioning("WebView 太旧但用户要求重试");
                    })
                    .setNegativeButton("复制日志", (d, w) -> copyLogToClipboard())
                    .show();
        } catch (Throwable t) {
            Log.w(TAG, "showWebViewTooOldPanel failed", t);
        }
    }

    /** 当前 WebView 提供者的包名（取不到就按 Google 的默认值）。 */
    private String webViewPackageName() {
        try {
            if (Build.VERSION.SDK_INT >= 26) {
                android.content.pm.PackageInfo pi = android.webkit.WebView.getCurrentWebViewPackage();
                if (pi != null && pi.packageName != null) return pi.packageName;
            }
        } catch (Throwable ignore) { }
        return "com.google.android.webview";
    }

    /**
     * 把用户送到"能更新 WebView"的地方。
     *
     * <p>顺序是试出来的：国内 ROM（vivo/小米/华为）大多**没有 Play**，
     * 但都有自己的应用商店并响应 {@code market://}；实在不行退到"应用详情页"，
     * 那里至少能看到版本号并手动更新/卸载更新。
     */
    private void openWebViewStorePage(String pkg) {
        Intent[] tries = new Intent[]{
                new Intent(Intent.ACTION_VIEW, android.net.Uri.parse("market://details?id=" + pkg)),
                new Intent(Intent.ACTION_VIEW,
                        android.net.Uri.parse("https://play.google.com/store/apps/details?id=" + pkg)),
                new Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                        android.net.Uri.parse("package:" + pkg)),
        };
        for (Intent it : tries) {
            try {
                startActivity(it);
                appendReport("  · 已跳转更新 WebView：" + it.getData() + "\n");
                return;
            } catch (Throwable t) {
                Log.w(TAG, "跳转失败，换下一个: " + it.getData(), t);
            }
        }
        android.widget.Toast.makeText(this,
                "这台设备上没有能打开应用商店的入口，请手动去应用商店搜 "
                        + "Android System WebView 更新",
                android.widget.Toast.LENGTH_LONG).show();
    }

    /** 改完 plugins/bundles 之后重启容器里的 dsh，并等它给出新 URL。 */
    private void restartDshAndWait() {
        try {
            final String oldUrl = dshUrl;
            sLastFailure = null;
            output.append("正在重启容器里的 DSH（按新的插件列表加载）…\n");
            DshService.requestRestart();
            new Thread(() -> awaitUrl(oldUrl), "await-restart").start();
        } catch (Throwable t) {
            onProvisionFailed(t);
        }
    }

    /** 暴露给注入脚本的极小桥：只提供"打开本 App 页面"的能力。 */
    /**
     * 当前是不是**调试构建**。
     *
     * <p>用途：所有"只在开发期有效"的钩子都靠它把关（WebView 远程调试、
     * 悬浮窗调试入口……）。正式包里这些路径一律不可达 ——
     * 用户装的是 release，不该多出任何可被第三方网页调用的能力。
     */
    private boolean isDebuggable() {
        return (getApplicationInfo().flags
                & android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE) != 0;
    }

    /**
     * 用系统 DownloadManager 下载 http(s) / content: 链接，落到公共下载目录的 Tdsh/ 子目录。
     *
     * <p>只处理宿主能自己拿到字节的那类链接；blob/data 交给页面侧（见 setDownloadListener）。
     */
    private void downloadByManager(String url, String ua, String disposition, String mime) {
        try {
            android.app.DownloadManager.Request req =
                    new android.app.DownloadManager.Request(android.net.Uri.parse(url));
            if (ua != null) req.addRequestHeader("User-Agent", ua);
            if (mime != null) req.setMimeType(mime);
            String name = android.webkit.URLUtil.guessFileName(url, disposition, mime);
            if (name == null || name.trim().isEmpty()) name = "dsh-download";
            req.setDestinationInExternalPublicDir(
                    android.os.Environment.DIRECTORY_DOWNLOADS, "Tdsh/" + name);
            req.setNotificationVisibility(
                    android.app.DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED);
            android.app.DownloadManager dm =
                    (android.app.DownloadManager) getSystemService(DOWNLOAD_SERVICE);
            if (dm == null) {
                android.widget.Toast.makeText(this, "系统下载服务不可用",
                        android.widget.Toast.LENGTH_LONG).show();
                return;
            }
            dm.enqueue(req);
            android.widget.Toast.makeText(this, "已开始下载，完成后通知栏提示",
                    android.widget.Toast.LENGTH_SHORT).show();
        } catch (Throwable t) {
            Log.e(TAG, "下载失败: " + url, t);
            android.widget.Toast.makeText(this, "下载失败：" + t,
                    android.widget.Toast.LENGTH_LONG).show();
        }
    }

    private void deliverQrScanResult(final String qr) {
        runOnUiThread(() -> {
            if (webView == null) return;
            String arg = (qr != null && !qr.trim().isEmpty())
                    ? org.json.JSONObject.quote(qr.trim()) : "null";
            try {
                webView.evaluateJavascript(
                        "try{window.__dshQrResult&&window.__dshQrResult(" + arg + ");}catch(e){}", null);
            } catch (Throwable ignore) { }
        });
    }

    private void hideSoftKeyboardOnUi() {
        try {
            if (android.os.Build.VERSION.SDK_INT >= 30) {
                android.view.View decor = getWindow() != null ? getWindow().getDecorView() : null;
                android.view.WindowInsetsController ctrl = decor != null ? decor.getWindowInsetsController() : null;
                if (ctrl != null) {
                    ctrl.hide(android.view.WindowInsets.Type.ime());
                }
            }
        } catch (Throwable ignore) { }
        try {
            android.view.inputmethod.InputMethodManager imm =
                    (android.view.inputmethod.InputMethodManager) getSystemService(INPUT_METHOD_SERVICE);
            if (imm == null) return;
            android.view.View target = webView != null ? webView : getCurrentFocus();
            if (target != null && target.getWindowToken() != null) {
                imm.hideSoftInputFromWindow(target.getWindowToken(), 0);
            }
        } catch (Throwable ignore) { }
    }

    private class AppBridge {

        /**
         * 手机上的工作区文件夹名 —— 给网页把「root」改回真名用。
         *
         * <p>为什么需要这个：容器里那个工作区路径是 `/root`，而它其实是把手机的
         * {@link Env#WORKSPACE}（=`/sdcard/dsh`）挂进去的。DSH 只是照实显示**容器路径的
         * 末段**，所以界面上写的是 "root"。用户看到的是"我的工作区明明叫 dsh，
         * 为什么显示 root"。DOM 里拿不到真实路径（只有工作区 UUID），所以由原生把
         * 手机侧的真名直接告诉网页，见 patch.js 的 patchWorkspaceNames()。
         */
        /**
         * 状态栏高度（px）—— 给网页里的浮动鲸鱼按钮定位用。
         *
         * <p>为什么要给：edge-to-edge 之后网页内容画到状态栏底下，而
         * #dsh-rail-btn 的 CSS 写死 	op:8px，结果鲸鱼被顶进状态栏、
         * 压在时钟上（2026-10-17 用户截图）。CSS 里拿不到系统栏高度，只能由原生给。
         */
        /** 当前是不是浅色主题（给网页里的浮动鲸鱼按钮选底色用）。 */
        @android.webkit.JavascriptInterface
        public boolean isLightTheme() {
            return Ui.dshIsLight(MainActivity.this);
        }

        /** 系统当前是否处于低电量（省电）模式（给前端补丁决定是否启用省电降载）。 */
        @android.webkit.JavascriptInterface
        public boolean isPowerSaveMode() {
            return HighFps.isPowerSave(MainActivity.this);
        }

        /** 当前系统软键盘是否真的处于弹出状态（基于原生 WindowInsets，精准无误）。 */
        @android.webkit.JavascriptInterface
        public boolean isKeyboardVisible() {
            return imeVisible;
        }

        /** 点加号 / 附件菜单项时主动压住原生软键盘，防止输入框被顶起跳动。 */
        @android.webkit.JavascriptInterface
        public void hideSoftKeyboard() {
            runOnUiThread(MainActivity.this::hideSoftKeyboardOnUi);
        }

        /** 开启一段原生输入法静默窗口（拦截 Chromium 异步弹键盘，防止点 `+` 后把菜单顶飞）。 */
        @android.webkit.JavascriptInterface
        public void suppressSoftKeyboard(int ms) {
            int clamped = Math.max(200, Math.min(ms, 4500));
            imeSuppressUntil = android.os.SystemClock.uptimeMillis() + clamped;
            imeBlockedDuringSuppress = true;
            runOnUiThread(() -> {
                hideSoftKeyboardOnUi();
                try {
                    android.view.inputmethod.InputMethodManager imm =
                            (android.view.inputmethod.InputMethodManager) getSystemService(INPUT_METHOD_SERVICE);
                    if (imm != null && webView != null) {
                        imm.restartInput(webView);
                    }
                } catch (Throwable ignore) { }
                uiHandler.postDelayed(() -> {
                    if (android.os.SystemClock.uptimeMillis() < imeSuppressUntil) hideSoftKeyboardOnUi();
                }, 60L);
                uiHandler.postDelayed(() -> {
                    if (android.os.SystemClock.uptimeMillis() < imeSuppressUntil) hideSoftKeyboardOnUi();
                }, 160L);
                uiHandler.postDelayed(() -> {
                    if (android.os.SystemClock.uptimeMillis() < imeSuppressUntil) hideSoftKeyboardOnUi();
                }, 320L);
            });
        }

        /** 用户主动点击输入框文本区时立即解除静默窗口，确保一次点开键盘。 */
        @android.webkit.JavascriptInterface
        public void allowSoftKeyboard() {
            boolean needRestart = imeBlockedDuringSuppress || imeSuppressUntil > 0L;
            imeSuppressUntil = 0L;
            imeBlockedDuringSuppress = false;
            if (needRestart) {
                runOnUiThread(() -> {
                    try {
                        android.view.inputmethod.InputMethodManager imm =
                                (android.view.inputmethod.InputMethodManager) getSystemService(INPUT_METHOD_SERVICE);
                        if (imm != null && webView != null) {
                            imm.restartInput(webView);
                        }
                    } catch (Throwable ignore) { }
                });
            }
        }

        /** Tdsh—su 专属：唤起原生二维码扫描器（支持实时扫码与相册选图），结果回调 window.__dshQrResult。 */
        @android.webkit.JavascriptInterface
        public void scanQrCode() {
            if (!Env.IS_SU) {
                deliverQrScanResult(null);
                return;
            }
            runOnUiThread(() -> {
                try {
                    Class<?> cls = Class.forName("com.dshmobile.probe.QrScanActivity");
                    Intent it = new Intent(MainActivity.this, cls);
                    startActivityForResult(it, REQ_QR_SCAN);
                } catch (Throwable t) {
                    Log.w(TAG, "启动扫码页失败", t);
                    android.widget.Toast.makeText(MainActivity.this,
                            "扫码页启动失败：" + t.getMessage(), android.widget.Toast.LENGTH_SHORT).show();
                    deliverQrScanResult(null);
                }
            });
        }

        @android.webkit.JavascriptInterface
        public int statusBarHeight() {
            return effectiveTop();
        }

        /** 原生层是否把状态栏安全区垫在 WebView 外侧（随「顶部显示安全区」开关实时变化）。 */
        @android.webkit.JavascriptInterface
        public boolean hasNativeTopInset() {
            return isTopSafeAreaMode(MainActivity.this);
        }

        /** 是否处于边到边全屏模式（默认 true；用户开启「顶部显示安全区」后为 false）。 */
        @android.webkit.JavascriptInterface
        public boolean hasEdgeToEdgeTop() {
            return !isTopSafeAreaMode(MainActivity.this);
        }

        /** 当前顶部安全区（状态栏 + 挖孔）换算为 CSS px，供前端精确设置 --dsh-top-pad。 */
        @android.webkit.JavascriptInterface
        public int safeTopCssPx() {
            return currentSafeTopCssPx();
        }

        /** 一键打开 Shizuku App（重启后引导恢复特权服务）。 */
        @android.webkit.JavascriptInterface
        public boolean openShizuku() {
            return ShizukuBridge.openShizukuApp(MainActivity.this);
        }

        /** 网页实时上报页面真实底色（ARGB），同步涂到顶部安全区并自动切换状态栏图标明暗，做到零接缝。 */
        @android.webkit.JavascriptInterface
        public void setPageBgColor(int argb) {
            if ((argb >>> 24) < 0xF0) return;
            pageBgColor = argb;
            runOnUiThread(() -> {
                try {
                    if (contentRoot != null) contentRoot.setBackgroundColor(argb);
                    int r = (argb >> 16) & 0xFF;
                    int g = (argb >> 8) & 0xFF;
                    int b = argb & 0xFF;
                    boolean isLightBg = (r * 299 + g * 587 + b * 114) / 1000 >= 150;
                    applyStatusBarIconTint(isLightBg);
                } catch (Throwable ignore) { }
            });
        }

        /**
         * 网页上报「现在有没有在生成 / 有没有工具在跑」（1 = 在跑，0 = 闲）。
         *
         * <h3>为什么要有这一路（2026-10-21 用户报的 bug）</h3>
         * 悬浮球原来的阶段只吃两样东西：dsh 进程的 stdout（其实只有启动日志）和
         * 容器 CPU 采样（等模型吐字时可能测不出增量）。于是球**永远显示「空闲」**，
         * 表情也永远不换。
         *
         * <p>而网页是**第一现场**：它在渲染"深度求索中"、在往消息里追加字、
         * 在弹工具执行卡片。所以由 patch.js 的 pageStageWatch 用 MutationObserver
         * 盯着 DOM 的动静，每秒推一次过来 —— 这条信号最准，也最不受机型影响。
         *
         * <p>安全上没风险：只写两个静态字段，不回传任何页面内容。
         */
        @android.webkit.JavascriptInterface
        public void pageBusy(int busy) {
            try {
                DshService.setPageBusy(busy == 1);
            } catch (Throwable ignore) { }
        }

        /** 网页上报阶段（0=空闲 1=准备 2=思考 3=编译 4=干活 5=完成 6=出错，见 BallStage）。 */
        @android.webkit.JavascriptInterface
        public void pageStage(int stage) {
            try {
                DshService.setPageStage(stage);
            } catch (Throwable ignore) { }
        }

        /** 网页上报实时思考过程 / 工具动态摘要（供原子岛展开卡片实时显示）。 */
        @android.webkit.JavascriptInterface
        public void pageThinking(String text) {
            try {
                DshService.setLiveThinking(text);
            } catch (Throwable ignore) { }
        }

        /** 原生硬件麦克风实时收音（兼容旧版 WebView 语音/插件接口）。 */
        @android.webkit.JavascriptInterface
        public String micStart(int maxSeconds) {
            try {
                return CamMic.startInteractiveMic(getApplicationContext(), maxSeconds);
            } catch (Throwable t) {
                return "{\"ok\":false,\"error\":\"" + String.valueOf(t.getMessage()).replace("\"", "'") + "\"}";
            }
        }

        @android.webkit.JavascriptInterface
        public String micStop() {
            try {
                return CamMic.stopInteractiveMic();
            } catch (Throwable t) {
                return "{\"ok\":false,\"error\":\"" + String.valueOf(t.getMessage()).replace("\"", "'") + "\"}";
            }
        }

        @android.webkit.JavascriptInterface
        public String micStatus() {
            try {
                return CamMic.interactiveMicStatus();
            } catch (Throwable t) {
                return "{\"ok\":false,\"error\":\"" + String.valueOf(t.getMessage()).replace("\"", "'") + "\"}";
            }
        }

        @android.webkit.JavascriptInterface
        public String micTest() {
            try {
                return MicProbe.run(getApplicationContext());
            } catch (Throwable t) {
                return "ERROR " + t.getMessage();
            }
        }

        @android.webkit.JavascriptInterface
        public void openVoiceCommand(String source) {
            try {
                VoiceCommandOverlay.startFromTrigger(getApplicationContext(),
                        (source == null || source.trim().isEmpty()) ? "页面入口" : source.trim());
            } catch (Throwable ignore) { }
        }

        @android.webkit.JavascriptInterface
        public String workspaceName() {
            try {
                java.io.File f = new java.io.File(Env.WORKSPACE);
                String n = f.getName();
                return (n == null || n.isEmpty()) ? "工作区" : n;
            } catch (Throwable t) {
                return "工作区";
            }
        }

        /**
         * WebUI 上报 DSH 当前主题（用户要求"跟随 DSH"而不是跟随系统）。
         *
         * <p>见 patch.js 的 reportTheme()：它读 DSH 页面**实际渲染出来的底色亮度**判断，
         * 主题一变就调一次这里。原生页在 onCreate 里读 {@link Ui#dshIsLight}，
         * 于是 DSH 一切浅色，手机权限 / 插件市场 / 悬浮球设置这些页也跟着变浅。
         *
         * @param v "light"/"dark"/"true"/"false" 都认
         */
        @android.webkit.JavascriptInterface
        public void setTheme(String v) {
            try {
                String s = v == null ? "" : v.trim().toLowerCase();
                final boolean light = s.equals("light") || s.equals("true") || s.equals("1");
                Ui.setDshLight(MainActivity.this, light);
                runOnUiThread(() -> {
                    refreshPanelTheme();
                    applyStatusBarIconTint(light);
                    if (pageBgColor == 0 && contentRoot != null && (initPanel == null || !initPanel.isShown())) {
                        contentRoot.setBackgroundColor(light ? 0xFFFFFFFF : 0xFF17181B);
                    }
                });
                /*
                 * ⚠️ 这里**只存不重建**。
                 *
                 * 第一版写成"主题变了就 finish + startActivity 重建自己"，结果启动图
                 * （深色）和主页（浅色）被 reportTheme 交替探测到 → 主题反复判定为"变了"
                 * → Activity 无限重建，界面直接**白屏**（实测踩到）。
                 *
                 * 而且重建本来就多余：原生页（手机权限 / 插件市场 / 悬浮球设置…）
                 * 都在 onCreate 里读 Ui.dshIsLight，下次打开自然就是新主题。
                 * 已打开着的页面保持旧配色无妨 —— 比整页闪一下、甚至卡死好得多。
                 */
            } catch (Throwable ignore) { }
        }

        @android.webkit.JavascriptInterface
        public void openAppSettings() {
            runOnUiThread(MainActivity.this::showSettingsDialog);
        }

        /** 打开「手机控制」白名单页。 */
        @android.webkit.JavascriptInterface
        public void openAppControl() {
            runOnUiThread(() -> {
                try {
                    startActivity(new Intent(MainActivity.this, AppControlActivity.class));
                } catch (Throwable t) {
                    Log.e(TAG, "打开手机控制页失败", t);
                }
            });
        }

        /** 打开「应用白名单」页（勾选允许 DSH 操作的 App）。 */
        @android.webkit.JavascriptInterface
        public void openWhitelist() {
            runOnUiThread(() -> {
                try {
                    startActivity(new Intent(MainActivity.this, WhitelistActivity.class));
                } catch (Throwable t) {
                    Log.e(TAG, "打开白名单页失败", t);
                }
            });
        }

        /** 打开「插件市场」页。 */
        @android.webkit.JavascriptInterface
        public void openPluginMarket() {
            runOnUiThread(() -> {
                try {
                    startActivity(new Intent(MainActivity.this, PluginMarketActivity.class));
                } catch (Throwable t) {
                    Log.e(TAG, "打开插件市场失败", t);
                }
            });
        }

        /** 打开「手机权限」大类页（手机控制/白名单/插件市场/常驻服务/内核升级/桌面图标）。 */
        @android.webkit.JavascriptInterface
        public void openPhonePerm() {
            runOnUiThread(() -> {
                try {
                    startActivity(new Intent(MainActivity.this, PhonePermActivity.class));
                } catch (Throwable t) {
                    Log.e(TAG, "打开手机权限页失败", t);
                }
            });
        }

        /**
         * 【仅调试构建有效】直接开关悬浮窗，返回一句人话给页面。
         *
         * <p>为什么需要它：悬浮球那套入口是 {@code exported=false} 的（安全），
         * 所以 adb 那句 {@code am start-foreground-service} 会被系统拒绝
         * （实测 "Requires permission not exported from uid"）—— 开发期想验证浮层，
         * 只能从 App 内部触发。这个钩子就是那条内部路径：正式包里它什么都不做。
         *
         * <p>用法（真机 CDP）：
         * <pre>node tools\cdp.mjs "DshAndroid.debugOverlay('')"</pre>
         * 参数传 {@code 'hide'} 表示收起；其它值一律当"打开"。
         *
         * <p>这条**不碰任何数据**，只调 BallWindow 的静态入口，
         * 所以风险等价于点界面上的那个按钮。
         */
        @android.webkit.JavascriptInterface
        public String debugOverlay(String op) {
            if (!isDebuggable()) return "（正式包不提供这个接口）";
            final boolean hide = op != null && op.trim().equals("hide");
            try {
                if (hide) BallWindow.hide(MainActivity.this);
                else BallWindow.show(MainActivity.this);
                return hide ? "已请求收起悬浮窗" : "已请求打开悬浮窗"
                        + (BallWindow.canDraw(MainActivity.this) ? "" : "（但没有悬浮窗权限！）");
            } catch (Throwable t) {
                return "调用失败：" + t;
            }
        }

        /** 悬浮窗当前状态（调试用）。 */
        @android.webkit.JavascriptInterface
        public String debugOverlayState() {
            if (!isDebuggable()) return "（正式包不提供这个接口）";
            return "shown=" + BallWindow.isShown()
                    + " canDraw=" + BallWindow.canDraw(MainActivity.this)
                    + " dshUrl=" + (DshService.getUrl() == null ? "(还没就绪)" : "ok");
        }

        /**
         * 「手机文件」插件用：列出某个目录。
         *
         * <p>返回 JSON 数组：`[{name,dir,size,path}]`，目录在前、名字不区分大小写排序。
         * 路径**只允许在共享存储内**（见 resolveSharedDir）—— 这个面板是给用户挑文件用的，
         * 不该变成"浏览 App 私有目录"的后门。
         */
        @android.webkit.JavascriptInterface
        public String listFiles(String path) {
            try {
                File dir = resolveSharedDir(path);
                if (dir == null || !dir.isDirectory()) return "[]";
                File[] kids = dir.listFiles();
                if (kids == null) return "[]";
                java.util.Arrays.sort(kids, (a, b) -> {
                    if (a.isDirectory() != b.isDirectory()) return a.isDirectory() ? -1 : 1;
                    return a.getName().compareToIgnoreCase(b.getName());
                });
                org.json.JSONArray arr = new org.json.JSONArray();
                int n = 0;
                for (File f : kids) {
                    if (n >= 2000) break;                        // 超大目录先截断，别把面板卡死
                    if (f.getName().startsWith(".")) continue;   // 隐藏文件不列，面板保持干净
                    org.json.JSONObject o = new org.json.JSONObject();
                    o.put("name", f.getName());
                    o.put("dir", f.isDirectory());
                    o.put("size", f.isDirectory() ? 0 : f.length());
                    o.put("path", f.getAbsolutePath());
                    arr.put(o);
                    n++;
                }
                return arr.toString();
            } catch (Throwable t) {
                return "[]";
            }
        }

        /**
         * 前端自检发现"插件把界面卡住了"时回调（见 tools/patch.js 的 bootWatchdog）。
         *
         * <p>带原文进来，App 从里面抠出可疑的插件包名。
         */
        @android.webkit.JavascriptInterface
        public void pluginBootFailed(final String detail) {
            runOnUiThread(() -> onPluginBootFailed(detail == null ? "" : detail));
        }

        /** 前端确认界面正常渲染了 → 把"连续启动失败"与"自动自救"计数都清零。 */
        @android.webkit.JavascriptInterface
        public void pageReady() {
            runOnUiThread(() -> {
                if (bootFailCount() != 0 || autoFixCount() != 0) {
                    setBootFailCount(0);
                    setAutoFixCount(0);
                    appendReport("  ✅ 界面正常，启动失败/自动自救计数已清零\n");
                }
                // 界面确实出来了，才是"这一版改了什么"该现身的时候
                maybeShowChangelog();
            });
        }

        /** 打开「桌面图标」配色选择页。 */
        @android.webkit.JavascriptInterface
        public void openIcons() {
            runOnUiThread(() -> {
                try {
                    startActivity(new Intent(MainActivity.this, IconActivity.class));
                } catch (Throwable t) {
                    Log.e(TAG, "打开图标页失败", t);
                }
            });
        }

        /** 打开「DSH 内核升级」页。 */
        @android.webkit.JavascriptInterface
        public void openUpgrade() {
            runOnUiThread(() -> {
                try {
                    startActivity(new Intent(MainActivity.this, UpgradeActivity.class));
                } catch (Throwable t) {
                    Log.e(TAG, "打开内核升级页失败", t);
                }
            });
        }

        /** 打开「容器常驻服务」页（CLIProxyAPI 这类本地代理配在这里）。 */
        @android.webkit.JavascriptInterface
        public void openServices() {
            runOnUiThread(() -> {
                try {
                    startActivity(new Intent(MainActivity.this, ServicesActivity.class));
                } catch (Throwable t) {
                    Log.e(TAG, "打开常驻服务页失败", t);
                }
            });
        }

        /**
         * 用手机上的其它应用打开一个文件 —— 弹出系统的「选择打开方式」。
         *
         * <p>为什么要由 App 来做：DSH 的「在默认程序中打开 / 打开方式」是
         * **服务端**行为（POST /open-in-app/open，让运行 dsh 的主机去拉桌面程序）。
         * 手机上主机就是容器，容器里没有桌面，所以那个按钮永远失败
         * （报"此主机没有可用的桌面"）。注入脚本会把那次请求截下来改调这里。
         *
         * @param path DSH 给的路径（手机存储的 /sdcard/... 或容器内的 /root/...）
         */
        @android.webkit.JavascriptInterface
        public void openPath(final String path) {
            runOnUiThread(() -> {
                String err = OpenWith.open(MainActivity.this, path);
                if (err != null) {
                    android.widget.Toast.makeText(MainActivity.this, err,
                            android.widget.Toast.LENGTH_LONG).show();
                }
            });
        }

        /**
         * 列出某个目录下的子目录，供注入的"工作区选择菜单"逐层浏览。
         *
         * 为什么需要它：WebView 里的 JS 无法枚举设备文件系统，
         * 而 DSH 自带的目录选择器在手机上很难用（只给一个手输路径的输入框）。
         * 通过这个桥把 App 的存储能力暴露给页面，页面就能渲染出可点击的目录菜单。
         *
         * @param path 绝对路径
         * @return JSON 数组 [{"n":"名称","p":"绝对路径"}, ...]；失败返回 []
         */
        @android.webkit.JavascriptInterface
        public String listDirs(String path) {
            try {
                File dir = new File(path);
                File[] kids = dir.listFiles();
                if (kids == null) return "[]";
                java.util.Arrays.sort(kids, (a, b) ->
                        a.getName().compareToIgnoreCase(b.getName()));
                StringBuilder sb = new StringBuilder("[");
                for (File f : kids) {
                    if (!f.isDirectory() || f.getName().startsWith(".")) continue;
                    if (sb.length() > 1) sb.append(',');
                    sb.append("{\"n\":").append(jsonStr(f.getName()))
                      .append(",\"p\":").append(jsonStr(f.getAbsolutePath())).append('}');
                }
                return sb.append(']').toString();
            } catch (Throwable t) {
                Log.w(TAG, "listDirs 失败: " + path, t);
                return "[]";
            }
        }

        private String jsonStr(String s) {
            StringBuilder sb = new StringBuilder("\"");
            for (int i = 0; i < s.length(); i++) {
                char c = s.charAt(i);
                switch (c) {
                    case '"': sb.append("\\\""); break;
                    case '\\': sb.append("\\\\"); break;
                    case '\n': sb.append("\\n"); break;
                    case '\r': sb.append("\\r"); break;
                    case '\t': sb.append("\\t"); break;
                    default:
                        if (c < 0x20) sb.append(String.format("\\u%04x", (int) c));
                        else sb.append(c);
                }
            }
            return sb.append('"').toString();
        }

        /**
         * 把页面生成的字节落盘。
         *
         * <p>为什么需要它：WebView 里的 {@code <a download>} 与 {@code blob:} 下载
         * **没有宿主** —— 本工程从来没有 {@code setDownloadListener} / {@code DownloadManager}，
         * 所以点「下载 Session 日志」只会提示"正在下载"，然后什么都不会发生。
         * blob 的字节只活在页面内存里、宿主拿不到，只能由页面读成 base64 交过来。
         *
         * @param name   建议文件名（会做安全化）
         * @param base64 文件内容的 base64
         * @return 成功返回落盘的绝对路径；失败返回以 {@code ERROR} 开头的说明
         */
        @android.webkit.JavascriptInterface
        public String saveFile(String name, String base64) {
            try {
                if (base64 == null || base64.isEmpty()) return "ERROR 内容为空";
                // 32MB 上限：base64 要整段进内存，再大就该走「用别的应用打开」而不是下载
                long approx = (long) base64.length() * 3L / 4L;
                if (approx > 32L * 1024 * 1024) {
                    return "ERROR 文件过大（约 " + (approx / 1048576) + " MB），请改用「用别的应用打开」";
                }
                byte[] data = android.util.Base64.decode(base64, android.util.Base64.DEFAULT);

                java.io.File dir = new java.io.File(
                        android.os.Environment.getExternalStorageDirectory(), "Download/Tdsh");
                if (!dir.exists() && !dir.mkdirs()) return "ERROR 建目录失败: " + dir;
                java.io.File f = uniqueFile(dir, safeFileName(name));
                try (java.io.FileOutputStream out = new java.io.FileOutputStream(f)) {
                    out.write(data);
                }
                final String abs = f.getAbsolutePath();
                runOnUiThread(() -> android.widget.Toast.makeText(MainActivity.this,
                        "已保存到 " + abs, android.widget.Toast.LENGTH_LONG).show());
                return abs;
            } catch (Throwable t) {
                Log.e(TAG, "saveFile 失败", t);
                return "ERROR " + t;
            }
        }

        /**
         * 写系统剪贴板。
         *
         * <p>为什么需要它：WebView 里 {@code navigator.clipboard.writeText} 经常不可用
         * （非安全上下文 / 权限被拒），而 DSH 的**文件复制**那条路径没有 {@code execCommand}
         * 退路，于是"文档里的字复制不出来"。页面侧在 clipboard API 失败时落到这里。
         *
         * @return "OK" 或 "ERROR …"
         */
        @android.webkit.JavascriptInterface
        public String copyText(String text) {
            try {
                android.content.ClipboardManager cm = (android.content.ClipboardManager)
                        getSystemService(CLIPBOARD_SERVICE);
                if (cm == null) return "ERROR 剪贴板不可用";
                cm.setPrimaryClip(android.content.ClipData.newPlainText(
                        "dsh", text == null ? "" : text));
                return "OK";
            } catch (Throwable t) {
                Log.w(TAG, "copyText 失败", t);
                return "ERROR " + t;
            }
        }

        /**
         * DSH 0.3.0 Web Notification API 原生桥接：查询通知权限状态。
         * 以系统真实的 {@code NotificationManager.areNotificationsEnabled()} 为准
         * （修复 targetSdk 28 在 Android 13+ 上误判 POST_NOTIFICATIONS 为未授权的问题）。
         * 返回 "granted" / "default"。
         */
        @android.webkit.JavascriptInterface
        public String notificationPermission() {
            return isAppNotificationsEnabled() ? "granted" : "default";
        }

        /**
         * DSH 0.3.0 Web Notification API 原生桥接：在通知被关闭时请求授权或跳转系统通知设置页。
         */
        @android.webkit.JavascriptInterface
        public String requestNotificationPermission() {
            if (isAppNotificationsEnabled()) return "granted";
            pendingNotifPerm = true;
            runOnUiThread(() -> {
                try {
                    if (Build.VERSION.SDK_INT >= 33
                            && checkSelfPermission("android.permission.POST_NOTIFICATIONS")
                            != android.content.pm.PackageManager.PERMISSION_GRANTED) {
                        requestPermissions(new String[]{"android.permission.POST_NOTIFICATIONS"}, REQ_NOTIF);
                    } else {
                        openAppNotificationSettings();
                    }
                } catch (Throwable ignore) {
                    openAppNotificationSettings();
                }
            });
            return "default";
        }

        /**
         * DSH 0.3.0 Web Notification API 原生桥接：发出真实可点击的安卓系统通知（点按拉回 Tdsh）。
         */
        @android.webkit.JavascriptInterface
        public String showNotification(String title, String body, String tag) {
            return PhoneBridge.postAppNotification(MainActivity.this, title, body, tag);
        }

        @android.webkit.JavascriptInterface
        public String showWorkerNotification(String title, String body, String key, boolean silent) {
            if (key == null) return "ERROR INVALID_KEY";
            return PhoneBridge.postNotification(MainActivity.this, title, body, null, key, silent);
        }

        @android.webkit.JavascriptInterface
        public String activeWorkerKeys(String candidates) {
            return PhoneBridge.activeWorkerKeys(MainActivity.this, candidates);
        }

        @android.webkit.JavascriptInterface
        public void closeWorkerNotification(String key) {
            PhoneBridge.cancelWorkerNotification(MainActivity.this, key);
        }

        /**
         * DSH 0.3.0 Web Notification API 原生桥接：取消已发出的安卓系统通知（供 Notification.prototype.close 调用）。
         */
        @android.webkit.JavascriptInterface
        public String cancelNotification(String tagOrId) {
            return PhoneBridge.cancelAppNotification(MainActivity.this, tagOrId);
        }

        /**
         * DSH 0.3.0 Web Share API 原生桥接：调用系统分享面板（适用于远程登录链接、会话内容等）。
         */
        @android.webkit.JavascriptInterface
        public String shareText(final String title, final String text, final String url) {
            try {
                final StringBuilder sb = new StringBuilder();
                if (text != null && !text.trim().isEmpty()) sb.append(text.trim());
                if (url != null && !url.trim().isEmpty()) {
                    if (sb.length() > 0) sb.append('\n');
                    sb.append(url.trim());
                }
                if (sb.length() == 0 && title != null) sb.append(title.trim());
                if (sb.length() == 0) return "ERROR EMPTY";
                final String content = sb.toString();
                runOnUiThread(() -> {
                    try {
                        Intent send = new Intent(Intent.ACTION_SEND);
                        send.setType("text/plain");
                        if (title != null && !title.trim().isEmpty()) {
                            send.putExtra(Intent.EXTRA_SUBJECT, title.trim());
                        }
                        send.putExtra(Intent.EXTRA_TEXT, content);
                        startActivity(Intent.createChooser(send, "分享内容"));
                    } catch (Throwable t) {
                        Log.w(TAG, "shareText 失败", t);
                    }
                });
                return "OK";
            } catch (Throwable t) {
                Log.w(TAG, "shareText 失败", t);
                return "ERROR " + t;
            }
        }

        /**
         * 返回本机壳与内核适配能力快照，供前端补丁与插件做特性探测。
         */
        @android.webkit.JavascriptInterface
        public String getKernelCapabilities() {
            try {
                org.json.JSONObject o = new org.json.JSONObject();
                o.put("bundledKernel", KernelUpgrade.BUNDLED_VERSION);
                o.put("installedKernel", KernelUpgrade.installedVersion(MainActivity.this));
                o.put("isSu", BuildConfig.IS_SU_EDITION);
                o.put("notification", true);
                o.put("share", true);
                o.put("clipboard", true);
                o.put("mic", true);
                o.put("audioAutoplay", true);
                o.put("tts", true);
                return o.toString();
            } catch (Throwable t) {
                return "{}";
            }
        }

        /**
         * 用系统浏览器打开一个外部地址。
         *
         * <p>为什么需要它：DSH 的**账号登录**要开一个网页完成授权
         * （{@code window.open('about:blank')} 预开标签页、再把它导航到授权地址）。
         * WebView 不支持多窗口，那次 window.open 会把 about:blank
         * 直接开在**本窗口**里 —— 整个界面变成白纸（真机复现，2026-10-27）。
         *
         * <p>页面侧（tools/patch.js 的 patchWindowOpen）给 window.open 换成了
         * 一个假窗口对象，导航时调到这里。登录在浏览器里完成，DSH 侧轮询到
         * 状态变化后自己收尾，界面全程不动。
         */
        @android.webkit.JavascriptInterface
        public void openUrl(final String url) {
            if (url == null || url.isEmpty()) return;
            final android.net.Uri uri;
            try {
                uri = android.net.Uri.parse(url);
            } catch (Throwable t) {
                return;
            }
            String scheme = uri.getScheme();
            if (scheme == null) return;
            scheme = scheme.toLowerCase();
            // 只放行网页：别让页面里的任意字符串（intent:// / file://）借这个口子跳出沙箱
            if (!"http".equals(scheme) && !"https".equals(scheme)) return;
            runOnUiThread(() -> {
                try {
                    Intent view = new Intent(Intent.ACTION_VIEW, uri);
                    view.addCategory(Intent.CATEGORY_BROWSABLE);
                    startActivity(view);
                } catch (Throwable t) {
                    Log.w(TAG, "openUrl 没有浏览器能打开 " + uri, t);
                    android.widget.Toast.makeText(MainActivity.this,
                            "这台设备上没有能打开该链接的浏览器",
                            android.widget.Toast.LENGTH_LONG).show();
                }
            });
        }

        /**
         * 朗读：能力清单（有没有系统语音引擎、有哪些离线音色）。
         *
         * <p>网页侧（插件 dsh-tts）的设置页拿它填"音色"下拉，
         * 顺便在没引擎时给出人话提示。第一次调用会顺带把引擎建起来，
         * 所以刚打开设置页时 ready 可能是 false —— 网页那边会再问一次。
         */
        @android.webkit.JavascriptInterface
        public String ttsInfo() {
            try {
                return Tts.info(MainActivity.this);
            } catch (Throwable t) {
                return "{\"ready\":false,\"error\":\"" + Tts.esc(String.valueOf(t)) + "\"}";
            }
        }

        /**
         * 用系统语音朗读（本地合成，不联网、不花钱）。
         *
         * @param optsJson {@code {"rate":1.0,"pitch":1.0,"voice":"…"}}
         */
        @android.webkit.JavascriptInterface
        public void ttsSpeak(final String text, final String optsJson) {
            try {
                Tts.speak(MainActivity.this, text, optsJson);
            } catch (Throwable t) {
                Log.w(TAG, "ttsSpeak 失败", t);
            }
        }

        /** 停止一切朗读（系统语音与云端音频）。 */
        @android.webkit.JavascriptInterface
        public void ttsStop() {
            try {
                Tts.stopAll();
            } catch (Throwable ignore) { }
        }

        /**
         * 云端 / 自定义 TTS：由原生发请求、拿音频、播放。
         *
         * <p>为什么不放在网页里 fetch：CORS 会把大部分第三方接口挡掉，
         * 而且 API Key 会躺在页面里。放原生以后，任何"返回音频"的接口
         * （OpenAI 兼容的 /audio/speech、GPT-SoVITS、RVC 那类变声服务）都能直接接。
         *
         * @param reqJson {@code {"url":"…","method":"POST","headers":{…},"body":"…"}}
         */
        @android.webkit.JavascriptInterface
        public void ttsPlay(final String reqJson) {
            try {
                Tts.playHttp(MainActivity.this, reqJson);
            } catch (Throwable t) {
                Log.w(TAG, "ttsPlay 失败", t);
            }
        }

        // ── 本地模型（离线 TTS 模型）─────────────────────────────────

        /**
         * 已安装的本地模型清单 + 内置模型的安装状态。
         *
         * @return {@code {"count":1,"models":[…],"builtin":{"id":"nahida",...}}}
         */
        @android.webkit.JavascriptInterface
        public String ttsModels() {
            try {
                java.util.List<TtsModels.Model> all = TtsModels.list(MainActivity.this);
                StringBuilder sb = new StringBuilder();
                sb.append("{\"count\":").append(all.size()).append(",\"models\":[");
                for (int i = 0; i < all.size(); i++) {
                    if (i > 0) sb.append(',');
                    sb.append(all.get(i).toJson());
                }
                sb.append("],\"builtin\":");
                TtsModels.Model nahida = TtsModels.get(MainActivity.this, "nahida");
                if (nahida != null) {
                    sb.append(nahida.toJson());
                } else {
                    sb.append("{\"id\":\"nahida\",\"name\":\"纳西妲（克隆音色）\",\"kind\":\"zipvoice\",")
                      .append("\"mb\":158,\"installed\":false,\"ref\":true}");
                }
                sb.append('}');
                return sb.toString();
            } catch (Throwable t) {
                return "{\"count\":0,\"models\":[],\"error\":\"" + Tts.esc(String.valueOf(t)) + "\"}";
            }
        }

        /**
         * 用一个链接安装本地模型（下载 + 解包 + 登记，全在后台线程）。
         *
         * <p>进度通过 {@code __dshTtsEvent} 回给网页：{@code {"type":"modelProgress","pct":42,"step":"下载 12.3MB / 109MB"}}。
         * 完成后发 {@code {"type":"modelDone","id":"…","name":"…"}}。
         *
         * @param builtin 传 "nahida" 表示安装内置的纳西妲音色（固定模型 + 内置参考人声）
         */
        @android.webkit.JavascriptInterface
        public void ttsModelAdd(final String url, final String builtin) {
            new Thread(() -> {
                final String tag = builtin == null || builtin.isEmpty() ? "add" : builtin;
                try {
                    String u = url == null ? "" : url.trim();
                    String ref = null;
                    String refText = null;
                    String id = null;
                    String name = null;
                    if (!"add".equals(tag)) {
                        // 内置纳西妲：模型是 sherpa 发布的 ZipVoice int8（104MB + 54MB 声码器），
                        // 参考人声用 assets 里那段（从纳西妲语音素材里截的 8 秒）
                        if (u.isEmpty()) {
                            u = "https://github.com/k2-fsa/sherpa-onnx/releases/download/tts-models/"
                                    + "sherpa-onnx-zipvoice-distill-int8-zh-en-emilia.tar.bz2";
                        }
                        java.io.File r = TtsModels.bundledReference(MainActivity.this);
                        ref = r == null ? null : r.getAbsolutePath();
                        /*
                         * 参考人声的**逐字稿**。ZipVoice 是"零样本克隆"，它靠这段文字和音频对齐
                         * 来判断该模仿什么；官方文档明确写了"两者不一致时音色会明显退化"。
                         * 这段字是用本机 whisper-small 对这段 8 秒音频转出来的
                         * （两遍解码结果一致），不是手写的。
                         */
                        refText = "也看我像个孩子，我比任何一位大人都了解这个世界。所以，我可以用我的知识。";
                        id = "nahida";
                        name = "纳西妲（克隆音色）";
                    }
                    TtsModels.Model m = TtsModels.install(MainActivity.this, u, id, name, ref, refText,
                            (pct, step) -> pushTtsEvent("{\"type\":\"modelProgress\",\"pct\":" + pct
                                    + ",\"step\":\"" + Tts.esc(step) + "\"}"));
                    if (m == null) throw new IllegalStateException("装好了但读不出模型清单");
                    pushTtsEvent("{\"type\":\"modelDone\",\"id\":\"" + Tts.esc(m.id)
                            + "\",\"name\":\"" + Tts.esc(m.name) + "\"}");
                } catch (Throwable t) {
                    Log.w(TAG, "安装本地模型失败", t);
                    pushTtsEvent("{\"type\":\"modelError\",\"message\":\"" + Tts.esc(String.valueOf(t.getMessage() == null ? t : t.getMessage())) + "\"}");
                }
            }, "dsh-tts-model-add").start();
        }

        /** 删除一个本地模型（腾出空间）。 */
        @android.webkit.JavascriptInterface
        public String ttsModelDel(final String id) {
            try {
                boolean ok = TtsModels.remove(MainActivity.this, id);
                return ok ? "OK" : "没有这个模型";
            } catch (Throwable t) {
                return String.valueOf(t);
            }
        }

        /** 把一行朗读事件推给网页（复用 ttsSpeak 的那条回调）。 */
        private void pushTtsEvent(final String json) {
            runOnUiThread(() -> {
                try {
                    if (webView != null) {
                        webView.evaluateJavascript(
                                "window.__dshTtsEvent&&window.__dshTtsEvent(" + json + ")", null);
                    }
                } catch (Throwable ignore) { }
            });
        }

        /** 文件名安全化：挡掉路径分隔符与控制字符，超长则保留扩展名截断。 */
        private String safeFileName(String name) {
            if (name == null || name.trim().isEmpty()) return "dsh-export";
            name = name.replaceAll("[\\\\/:*?\"<>|\\r\\n\\t]", "_").trim();
            if (name.length() > 120) {
                int dot = name.lastIndexOf('.');
                String ext = (dot > 0 && name.length() - dot <= 12) ? name.substring(dot) : "";
                name = name.substring(0, Math.max(1, 120 - ext.length())) + ext;
            }
            return name.isEmpty() ? "dsh-export" : name;
        }

        /** 同名不覆盖：自动追加 (1)(2)… */
        private java.io.File uniqueFile(java.io.File dir, String safe) {
            java.io.File f = new java.io.File(dir, safe);
            if (!f.exists()) return f;
            String base = safe, ext = "";
            int dot = safe.lastIndexOf('.');
            if (dot > 0) { base = safe.substring(0, dot); ext = safe.substring(dot); }
            int n = 1;
            while (f.exists() && n < 10000) f = new java.io.File(dir, base + "(" + (n++) + ")" + ext);
            return f;
        }
    }

    // ── Phase 2：设置页与前台服务 ──────────────────────────────

    /** Rebind just the native panel, preserving the web session, retry callbacks and live log. */
    private void refreshPanelTheme() {
        if (initPanel == null || !(initPanel.getParent() instanceof FrameLayout)) return;
        Ui.applyTheme(this);
        if (panelLight == Ui.isLight()) return;
        panelLight = Ui.isLight();
        FrameLayout stack = (FrameLayout)initPanel.getParent();
        int pos = stack.indexOfChild(initPanel), visibility = initPanel.getVisibility();
        int y = outputScroll.getScrollY(), pageY = initPanel.getScrollY();
        InitUi.Refs refs = (InitUi.Refs)statusBar.getTag();
        float progress = refs.lastProgress;
        String reason = refs.errCard.getVisibility() == View.VISIBLE ? refs.errReason.getText().toString() : null;
        String sub = refs.heroSub.getText().toString(), tag = refs.logTag.getText().toString();
        stack.removeView(initPanel);
        ((ViewGroup)outputScroll.getParent()).removeView(outputScroll);
        outputScroll.removeView(output);
        InitLog.styleLog(output,panelLight,Ui.SUB);
        output.setText(output.getText().toString());
        initPanel = InitLog.buildCompactPanel(this,outputScroll,output,statusBar,retryButton,
                this::manualRestartDsh,() -> startActivity(new Intent(this,TerminalActivity.class)),
                this::showSettingsDialog,Ui.BG,panelLight);
        initPanel.setVisibility(visibility);
        stack.addView(initPanel,pos,new FrameLayout.LayoutParams(-1,-1));
        topBar.setBackgroundColor(Ui.BG);
        topBar.getChildAt(0).setBackground(Ui.round(Ui.CARD,0,26,this));
        statusBar.setTextColor(Ui.TEXT);
        InitUi.styleSettings(settingsButton,Ui.BG,panelLight);
        InitUi.styleSettings(manualRestartBtn,Ui.BG,panelLight);
        InitUi.styleRetry(retryButton,Ui.BG,panelLight);
        refs.heroSub.setText(sub);
        refs.logTag.setText(tag);
        InitUi.progress(statusBar,progress,panelLight);
        if (reason != null) InitUi.failed(statusBar,reason,true,panelLight);
        if (visibility == View.VISIBLE) {
            contentRoot.setBackgroundColor(Ui.BG);
            applyStatusBarIconTint(panelLight);
        }
        if (settingsPanel != null && settingsPanel.isShowing() && settingsKey != null) {
            String draft = settingsKey.getText().toString();
            int anchor = settingsScroll.getScrollY();
            settingsPanel.dismiss();
            showSettingsDialog();
            if (settingsKey != null && settingsScroll != null) {
                settingsKey.setText(draft);
                ScrollView scroll = settingsScroll;
                scroll.post(() -> scroll.scrollTo(0,anchor));
            }
        }
        applyContentPadding();
        initPanel.post(() -> { initPanel.scrollTo(0,pageY); outputScroll.scrollTo(0,y); });
    }

    private void showSettingsDialog() {
        if (isFinishing() || isDestroyed() || (settingsPanel != null && settingsPanel.isShowing())) return;
        Ui.applyTheme(this);
        int pad = Ui.dp(this,16);
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(0,0,0,0);

        boolean ready = isContainerReady() && DshService.getUrl() != null;
        final android.app.Dialog[] holder = new android.app.Dialog[1];

        // ── 1. 容器与启动（顶部核心入口：状态 / 运行模式 / 终端修复 / 安全启动 / 启停）──
        LinearLayout cBoot = Ui.card(this, "容器与启动", null);
        cBoot.addView(Ui.item(this, "🩺", ready ? Ui.ok() : Ui.WARN,
                ready ? "容器已就绪" : "容器未就绪",
                ready ? RuntimeRegistry.activeBadge(this) : "启动后应用下方配置与运行模式",
                Ui.pill(this, ready ? "运行中" : "待启动", ready ? Ui.ok() : Ui.WARN),
                null));
        if (sLastFailure != null) {
            cBoot.addView(Ui.item(this, "⚠️", Ui.WARN, "最近一次初始化失败",
                    firstLine(sLastFailure), null, null));
        }
        View modeEntry = Ui.item(this, "⚡", Ui.ACCENT,
                "容器运行模式",
                RuntimeRegistry.activeBadge(this),
                Ui.chevron(this),
                v -> {
                    if (holder[0] != null) { try { holder[0].dismiss(); } catch (Throwable ignore) { } }
                    startActivity(new Intent(MainActivity.this, RuntimeSettingsActivity.class));
                });
        cBoot.addView(modeEntry);
        View terminalEntry = Ui.item(this, ">_", Ui.TEXT, "容器终端与修复",
                "命令行排查、体检与一键修复", Ui.chevron(this),
                v -> {
                    if (holder[0] != null) { try { holder[0].dismiss(); } catch (Throwable ignore) { } }
                    try {
                        startActivity(new Intent(MainActivity.this, TerminalActivity.class));
                    } catch (Throwable t) {
                        uiHandler.post(() -> toast("打不开容器终端：" + t));
                    }
                });
        cBoot.addView(terminalEntry);
        final boolean safeNow = Env.safeModeActive(this);
        final int offNow = Env.disabledBundles(this).size();
        cBoot.addView(Ui.row(this, (safeNow ? "安全启动：已开启" : "安全启动（禁用第三方插件）"),
                safeNow
                        ? "第三方插件已停用 " + offNow + " 个 · 点这里恢复全部并重启"
                        : "仅加载官方与自带插件，插件卡住界面时用它",
                v -> {
                    if (holder[0] != null) { try { holder[0].dismiss(); } catch (Throwable ignore) { } }
                    toggleSafeBoot();
                }));
        try {
            final boolean stoppedNow = DshService.isUserStopped(this);
            cBoot.addView(Ui.row(this,
                    stoppedNow ? "启动 DSH" : "停止 DSH（不再自动重启）",
                    stoppedNow ? "已手动停止：不会自己起来。点这里重新启动"
                               : "停掉容器里的 dsh 并关掉自动重启；想用时再点这里",
                    v -> {
                        if (holder[0] != null) { try { holder[0].dismiss(); } catch (Throwable ignore) { } }
                        if (DshService.isUserStopped(this)) {
                            DshService.setUserStopped(this, false);
                            appendReport("  [设置] 用户手动启动 DSH\n");
                            toast("正在启动 DSH…");
                            startProvisioning("手动启动");
                        } else {
                            Panels.alert(this)
                                    .setTitle("停止 DSH？")
                                    .setMessage("会停掉容器里的 dsh（对话数据不会丢），"
                                            + "并且**不再自动重启**。\n\n"
                                            + "想用时回到这里点「启动 DSH」即可。")
                                    .setPositiveButton("停止", (d, w) -> {
                                        DshService.stopByUser(this);
                                        appendReport("  [设置] 用户手动停止 DSH\n");
                                        toast("已停止（不会自动重启）");
                                        statusBar.setText(BuildConfig.APP_BRAND + " · 已停止（手动）");
                                        webView.setVisibility(View.GONE);
                                        if (initPanel != null) initPanel.setVisibility(View.VISIBLE);
                                        output.setVisibility(View.VISIBLE);
                                        appendBanner("DSH 已停止。要重新启动：容器启动项 →「启动 DSH」。\n");
                                    })
                                    .setNegativeButton("取消", null)
                                    .show();
                        }
                    }));
        } catch (Throwable ignore) { }
        box.addView(cBoot);

        // ── 2. 历史会话与备份（原本分散的两处已合并到同一分组）──
        LinearLayout cHist = Ui.card(this, "历史会话与备份", null);
        int nSes = countSessions();
        cHist.addView(Ui.item(this, "🗂", Ui.ACCENT, "会话数量",
                "覆盖升级不会删历史；卸载前可先备份到 /sdcard",
                Ui.pill(this, nSes < 0 ? "读不到" : nSes + " 个", nSes < 0 ? Ui.WARN : Ui.ok()),
                null));
        cHist.addView(Ui.item(this, "📂", Ui.TEXT, "备份历史对话到 /sdcard",
                "卸载后仍保留在 " + Env.SHARED_DIR.replace("/sdcard/", "") + "/backup/", Ui.chevron(this),
                v -> {
                    if (holder[0] != null) { try { holder[0].dismiss(); } catch (Throwable ignore) { } }
                    backupSessionsToShared();
                }));
        cHist.addView(Ui.item(this, "📦", Ui.TEXT, "历史备份与还原",
                "查看已有备份或一键恢复", Ui.chevron(this),
                v -> startActivity(new Intent(this, HistoryBackupActivity.class))));
        cHist.addView(Ui.row(this, "删除历史对话（含已归档）",
                "彻底清除、不可恢复；API Key、插件、白名单不受影响",
                v -> confirmWipeSessions()));
        box.addView(cHist);

        // ── 3. 网络与模型配置（API Key / 中转站 / DNS / 本地启动扩展）──
        LinearLayout cKey = Ui.card(this, "网络与模型配置",
                "API Key 只存本机不上传；已经在 DSH 里配好的话可留空。");

        final EditText input = new EditText(this);
        Ui.styleInput(input);   // 底色/文字/提示色随主题
        input.setHint("sk-...");
        input.setTextSize(14f);
        input.setText(DshService.getApiKey(this));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = pad / 2;
        input.setSingleLine();
        input.setInputType(android.text.InputType.TYPE_CLASS_TEXT
                | android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD);
        input.setTypeface(android.graphics.Typeface.DEFAULT);
        input.setSaveEnabled(false);
        LinearLayout entry = new LinearLayout(this);
        entry.setGravity(android.view.Gravity.CENTER_VERTICAL);
        entry.addView(input,new LinearLayout.LayoutParams(0,ViewGroup.LayoutParams.WRAP_CONTENT,1));
        android.widget.ImageView eye = new android.widget.ImageView(this);
        eye.setImageDrawable(new LineIcon(this,"eye",Ui.TEXT,22));
        eye.setScaleType(android.widget.ImageView.ScaleType.CENTER);
        eye.setContentDescription("显示密钥");
        eye.setOnClickListener(v -> {
            boolean reveal = input.getTransformationMethod() != null;
            int cursor = input.getSelectionEnd();
            input.setTransformationMethod(reveal ? null : android.text.method.PasswordTransformationMethod.getInstance());
            if (cursor >= 0) input.setSelection(cursor);
            eye.setContentDescription(reveal ? "隐藏密钥" : "显示密钥");
            eye.setAlpha(reveal ? .6f : 1f);
        });
        Ui.press(eye,24);
        entry.addView(eye,Ui.dp(this,48),Ui.dp(this,48));
        cKey.addView(entry,lp);

        final TextView credHint = new TextView(this);
        credHint.setTextSize(12f);
        credHint.setPadding(0, pad / 2, 0, 0);
        cKey.addView(credHint);
        cKey.addView(Ui.row(this,"模型与中转站","ChatGPT 登录、Google、官方 API 与自定义接口",
                v -> startActivity(new Intent(this,RelayActivity.class))));
        {
            TextView dns = Ui.pill(this,NetworkEpochMonitor.dnsMode(this),Ui.ACCENT);
            cKey.addView(Ui.item(this,"🌐",Ui.ACCENT,"双栈 DNS","切换后重启生效",dns,v -> {
                PhonePermActivity.cycleDnsMode(this);
                dns.setText(NetworkEpochMonitor.dnsMode(this));
            }));
            addPreferenceSwitch(cKey, NetworkEpochMonitor.PUBLIC_FIRST, "公共 DNS 优先",
                    "重启 DSH 后优先使用地区公共 DNS。内网、VPN 或私人 DNS 建议保持关闭。"
                    + (Env.IS_SU ? " 极速版仍优先尝试 Android 系统解析。" : ""), null);
            android.widget.Switch network = new android.widget.Switch(this);
            network.setText("切网自动回收连接 · 重启生效");
            Ui.styleSwitch(network);
            network.setChecked(NetworkEpochMonitor.isNetEpochEnabled(this));
            network.setOnClickListener(v -> {
                PhonePermActivity.toggleNetEpoch(this);
                network.setChecked(NetworkEpochMonitor.isNetEpochEnabled(this));
            });
            cKey.addView(network);
            addPreferenceSwitch(cKey, DshService.USER_EXTENSIONS, "加载本地启动扩展",
                    "仅加载你信任的文件。重启 DSH 后读取 ~/.dsh/.env.user 和 ~/.dsh/preload.user.cjs，脚本可访问会话和密钥。", null);
        }
        box.addView(cKey);
        final Runnable paintCredHint = () -> {
            String stored = Credentials.storedKey(this);
            if (stored == null) stored = "";
            String typed = ApiKey.sanitize(input.getText().toString());
            if (typed == null) typed = "";
            if (stored.isEmpty()) {
                credHint.setTextColor(Ui.SUB);
                credHint.setText("容器里没有单独存 Key —— dsh 用的就是这里填的这一份。");
                return;
            }
            if (stored.equals(typed)) {
                credHint.setTextColor(Ui.ok());
                credHint.setText("容器里那份与这里一致（" + ApiKey.mask(stored) + "）。");
                return;
            }
            credHint.setTextColor(Ui.WARN);
            credHint.setText("⚠ 容器里还存着一份「不同的」Key（" + ApiKey.mask(stored) + "）。\n"
                    + "dsh 优先用它，所以只改上面这里不生效（/models 会 401）。\n"
                    + "保存时会自动把容器里那份也换成同一份（原文件备份为 .credentials.yaml.bak）。");
        };
        paintCredHint.run();
        input.addTextChangedListener(new android.text.TextWatcher() {
            public void beforeTextChanged(CharSequence s, int a, int b, int c) { }
            public void onTextChanged(CharSequence s, int a, int b, int c) { }
            public void afterTextChanged(android.text.Editable s) { paintCredHint.run(); }
        });

        LinearLayout appearance = InnerSettings.column(this);
        box.addView(appearance);
        Runnable refreshAppearance = () -> {
            boolean modern = InnerSettings.modern(this);
            if (Boolean.valueOf(modern).equals(appearance.getTag())) return;
            appearance.removeAllViews();
            appearance.addView(buildAppearance(holder,modern));
            appearance.setTag(modern);
        };

        // ── 5. 内存与维护 ──
        LinearLayout cMaint = Ui.card(this, "内存与维护", null);
        box.addView(cMaint);

        try {
            long rss = DshService.lastRssMb();
            if (rss <= 0) rss = DshService.currentRssMb();
            cMaint.addView(Ui.row(this,
                    "dsh 内存：" + (rss <= 0 ? "服务未运行" : rss + " MB"),
                    MemGuard.summary(this) + " · 点这里滑动调整（400~8192 MB，也可关闭）",
                    v -> {
                        if (holder[0] != null) { try { holder[0].dismiss(); } catch (Throwable ignore) { } }
                        MemGuard.show(this, null);
                    }));
        } catch (Throwable ignore) { }

        try {
            final boolean ignored = batteryOptIgnored();
            cMaint.addView(Ui.row(this, "电池优化白名单",
                    ignored ? "已豁免 —— 锁屏后 dsh 不容易被系统掐掉"
                            : "未豁免 —— 锁屏后可能被杀，定时任务不触发。点这里去申请",
                    v -> askIgnoreBattery()));
        } catch (Throwable ignore) { }

        /*
         * ── 清锁（GitHub #18）──
         * 上次 dsh 被强杀留下的 .credentials.yaml.lock 不会过期，
         * 会让 connection 插件永远激活失败、3080 永远不监听。
         */
        try {
            cMaint.addView(Ui.row(this, "清理内核锁（卡在「正在启动」时点它）",
                    "上次被强杀会留下 .credentials.yaml.lock；启动时其实已自动清，这个按钮随时可用",
                    v -> {
                        String r = cleanKernelLocksNow();
                        toast(r);
                    }));
        } catch (Throwable ignore) { }

        /* ── 清理离线内核恢复包（266 MB 可选释放，不默认删除以保灾难恢复能力）── */
        try {
            final File kBak = new File(Env.SHARED_DIR, "kernel.tgz");
            if (kBak.isFile() && kBak.length() > 0) {
                final long mb = Math.max(1L, kBak.length() / (1024L * 1024L));
                cMaint.addView(Ui.row(this, "清理离线内核备份（约 " + mb + " MB）",
                        kBak.getAbsolutePath() + "（离线救核用，日常正常可按需释放空间）",
                        v -> {
                            Panels.alert(this)
                                    .setTitle("删除离线内核备份？")
                                    .setMessage("将删除 " + kBak.getAbsolutePath() + "（约 " + mb + " MB），"
                                            + "不会影响当前正在运行的内核与任何对话数据。\n\n"
                                            + "删除后若未来内核损坏，需联网重装。")
                                    .setPositiveButton("删除释放空间", (d, w) -> {
                                        boolean del = kBak.delete();
                                        toast(del ? "已释放约 " + mb + " MB" : "删除失败，请检查存储权限");
                                        if (del && holder[0] != null) {
                                            try { holder[0].dismiss(); } catch (Throwable ignore) { }
                                        }
                                    })
                                    .setNegativeButton("保留", null)
                                    .show();
                        }));
            }
        } catch (Throwable ignore) { }

        /* ── Shizuku 重启后未运行引导（一键拉起 Shizuku 激活页）── */
        try {
            if (ShizukuBridge.isInstalled(this) && !ShizukuBridge.isRunning()) {
                cMaint.addView(Ui.row(this, "启动 Shizuku（当前未运行）",
                        "手机重启后需重新激活 Shizuku，否则虚拟屏与特权命令不可用。点此直接打开 Shizuku",
                        v -> {
                            if (!ShizukuBridge.openShizukuApp(this)) {
                                toast("无法打开 Shizuku，请手动从桌面启动");
                            }
                        }));
            }
        } catch (Throwable ignore) { }

        Panels.LaunchHeader header = Panels.launchDirectory(this,box,ready,refreshAppearance,modeEntry::performClick,terminalEntry::performClick,
                () -> Panels.alert(this).setTitle("重启 DSH？")
                        .setMessage("进行中的任务会中断，未保存的设置不会应用。")
                        .setNegativeButton("取消",null)
                        .setPositiveButton("重启",(d,which)->{
                            if (holder[0] != null) holder[0].dismiss();
                            manualRestartDsh();
                        }).show(),
                cBoot,cHist,cKey,appearance,cMaint);
        holder[0] = Panels.settings(this,box,header,ready ? "保存并重启 DSH" : "保存",() -> {
            // 洗一遍再存：手机上的 Key 几乎都是复制来的，夹着零宽空格是常态
            String k = ApiKey.sanitize(input.getText().toString());
            DshService.setApiKey(this, k);
            appendReport("  [设置] API Key " + (k.isEmpty() ? "已清空" : "已更新（" + ApiKey.mask(k) + "）") + "\n");
            /*
             * 只写 App 这一份是不够的 —— 容器里那份（网页「设置 → 模型」写的）
             * 优先级更高，留着旧 Key 就永远 401。这里顺手统一成同一份。
             */
            if (!k.isEmpty()) {
                final String syncMsg = Credentials.syncFromAppKey(this, k);
                appendReport("  [设置] 容器凭据：" + syncMsg + "\n");
                toast(syncMsg);
            }
            applyApiKeyAndMaybeRestart();
        },this::copyLogToClipboard);
        settingsKey = input;
        settingsScroll = (ScrollView)box.getParent();
        settingsPanel = holder[0];
        settingsPanel.setOnDismissListener(d -> {
            if (settingsPanel == d) {
                settingsPanel = null;
                settingsScroll = null;
                settingsKey = null;
            }
        });
    }

    private LinearLayout buildAppearance(android.app.Dialog[] holder, boolean modern) {
        LinearLayout appearance = modern ? InnerSettings.column(this) : Ui.card(this,"外观与交互",null);
        LinearLayout display = modern ? InnerSettings.group(appearance,"屏幕显示") : appearance;
        addPreferenceSwitch(display, HIDE_STATUS, modern ? "隐藏状态栏" : "隐藏状态栏（沉浸模式）",
                "仅隐藏顶部系统栏，向下滑动可临时查看。", () -> {
                    showStatusBarAfterSplash();
                    applyContentPadding();
                    syncSafeTopToWeb();
                    getWindow().getDecorView().requestApplyInsets();
                });
        addPreferenceSwitch(display, KEEP_SCREEN, "保持屏幕常亮",
                "仅在主界面前台生效，切到后台或按电源键时释放。", this::updateAwake);
        String safeHelp = "开启后为顶部系统栏留出空间，避免按钮被遮挡。关闭后壁纸延伸到顶部。";
        android.widget.Switch safeToggle = modern
                ? InnerSettings.toggle(display,"🛡","顶部安全区",null,safeHelp,isTopSafeAreaMode(this))
                : new android.widget.Switch(this);
        if (!modern) {
            safeToggle.setText("顶部显示安全区");
            Ui.styleSwitch(safeToggle);
            safeToggle.setChecked(isTopSafeAreaMode(this));
            appearance.addView(safeToggle);
            appearance.addView(Ui.hint(this,safeHelp));
        }
        safeToggle.setOnCheckedChangeListener((view,next) -> {
            setTopSafeAreaMode(MainActivity.this,next);
            toast(next ? "已开启顶部显示安全区（即时生效）" : "已切回全屏壁纸覆盖（即时生效）");
            if (holder[0] != null) holder[0].dismiss();
        });
        LinearLayout splash = modern ? InnerSettings.group(appearance,"开屏动画") : appearance;
        View.OnClickListener styleClick = v -> {
                    if (holder[0] != null) holder[0].dismiss();
                    String[] opts = {
                            "宇宙色彩（默认）",
                            "黑白简约",
                            CustomSplash.hasCustomHtml(this) ? "自定义 HTML 动画（已上传）" : "自定义 HTML 动画（上传文件）"
                    };
                    String curStyle = CustomSplash.activeStyle(this);
                    int checked = CustomSplash.STYLE_MONO.equals(curStyle) ? 1
                            : (CustomSplash.STYLE_HTML.equals(curStyle) ? 2 : 0);
                    Panels.alert(this)
                            .setTitle(modern ? "动画风格 · 下次启动生效" : "选择开屏动画风格")
                            .setSingleChoiceItems(opts, checked, (d, which) -> {
                                d.dismiss();
                                if (which == 0) {
                                    CustomSplash.setStyle(this, CustomSplash.STYLE_COSMIC);
                                    toast("已切换为宇宙色彩（默认）");
                                } else if (which == 1) {
                                    CustomSplash.setStyle(this, CustomSplash.STYLE_MONO);
                                    toast("已切换为黑白简约");
                                } else if (CustomSplash.hasCustomHtml(this)) {
                                    CustomSplash.setStyle(this, CustomSplash.STYLE_HTML);
                                    toast("已切换为自定义 HTML 开屏");
                                } else {
                                    try {
                                        startActivityForResult(CustomSplash.buildPickerIntent(), REQ_SPLASH_HTML);
                                    } catch (Throwable t) {
                                        toast("打不开文件选择器：" + t.getMessage());
                                    }
                                }
                            })
                            .setNegativeButton("取消", null)
                            .show();
                };
        View.OnClickListener htmlClick = v -> {
                    if (holder[0] != null) holder[0].dismiss();
                    String[] acts = {
                            "上传本地 HTML 文件",
                            "生成示例 HTML 模板并启用",
                            "复制智能体编辑路径（" + CustomSplash.sharedHtmlFile().getAbsolutePath() + "）",
                            "清除自定义并恢复默认"
                    };
                    Panels.alert(this)
                            .setTitle(modern ? "自定义 HTML · "+CustomSplash.summary(this) : "自定义 HTML 开屏动画")
                            .setItems(acts, (d, which) -> {
                                if (which == 0) {
                                    try {
                                        startActivityForResult(CustomSplash.buildPickerIntent(), REQ_SPLASH_HTML);
                                    } catch (Throwable t) {
                                        toast("打不开文件选择器：" + t.getMessage());
                                    }
                                } else if (which == 1) {
                                    String err = CustomSplash.installStarterTemplate(this, true);
                                    toast(err == null ? "已生成示例模板并启用自定义开屏" : "生成失败：" + err);
                                } else if (which == 2) {
                                    android.content.ClipboardManager cm =
                                            (android.content.ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
                                    if (cm != null) {
                                        cm.setPrimaryClip(android.content.ClipData.newPlainText(
                                                "custom-splash-path", CustomSplash.sharedHtmlFile().getAbsolutePath()));
                                    }
                                    toast("已复制路径，可直接让智能体修改此 HTML 动画");
                                } else if (which == 3) {
                                    CustomSplash.clear(this);
                                    toast("已清除自定义开屏并恢复宇宙色彩");
                                }
                            })
                            .setNegativeButton("关闭", null)
                            .show();
                };
        if (modern) {
            InnerSettings.row(splash,"◐",InnerSettings.blue(),"动画风格",CustomSplash.activeStyleLabel(this),styleClick);
            InnerSettings.row(splash,"terminal",InnerSettings.blue(),"自定义 HTML",
                    CustomSplash.hasCustomHtml(this) ? "已导入" : "选择本地文件",htmlClick);
        } else {
            appearance.addView(Ui.row(this,"开屏动画风格 · "+CustomSplash.activeStyleLabel(this),
                    "可选宇宙色彩 / 黑白简约 / 自定义 HTML，下次启动生效",styleClick));
            appearance.addView(Ui.row(this,"自定义 HTML 开屏动画",CustomSplash.summary(this),htmlClick));
        }
        android.widget.Switch surfaceToggle = new android.widget.Switch(this);
        Ui.styleSwitch(surfaceToggle);
        surfaceToggle.setChecked(Surface.enabled(this));
        TextView surfBtn = Ui.hint(this,"");
        paintSurfaceRow(surfBtn);
        if (modern) {
            LinearLayout context = InnerSettings.group(appearance,"应用交互");
            InnerSettings.row(context,"🔌",InnerSettings.mint(),"Surface 注入","允许 AI 读取应用状态与最近操作",
                    surfaceToggle,v -> InnerSettings.explain(this,"Surface 注入",
                            "开启后，AI 可读取应用状态和最近操作。关闭后仅能看到容器内的信息。"
                            +"\n\n记录位置\n/sdcard/.dsh-phone/surface.md\n/sdcard/.dsh-phone/surface.json"));
        } else {
            surfaceToggle.setText(R.string.panel_surface);
            appearance.addView(surfaceToggle);
            surfBtn.setOnClickListener(v -> surfaceToggle.toggle());
            Ui.press(surfBtn,14);
            appearance.addView(surfBtn);
        }
        surfaceToggle.setOnCheckedChangeListener((view, now) -> {
            Surface.setEnabled(MainActivity.this, now);
            paintSurfaceRow(surfBtn);
            appendReport("  [设置] Surface 注入 " + (now ? "已开启" : "已关闭") + "\n");
            toast(now ? "Surface 注入已开启：AI 下一轮就能看到 App 的状态"
                      : "Surface 注入已关闭：AI 下一轮起看不到 App 的状态");
        });
        if (modern) {
            TextView help = InnerSettings.label(this,"轻点名称查看说明，右侧开关直接生效。",12,Ui.SUB);
            help.setPadding(Ui.dp(this,5),Ui.dp(this,12),0,Ui.dp(this,12));
            appearance.addView(help);
        }
        return appearance;
    }

    private void paintSurfaceRow(TextView tv) {
        boolean on = Surface.enabled(this);
        tv.setTextColor(Ui.SUB);
        tv.setText(on ? "AI 可读取 App 状态和最近动作。记录位于 /sdcard/.dsh-phone/ 下的 surface.md 和 surface.json。"
                : "已关闭。AI 仅能看到容器内的信息。");
    }

    /**
     * 手动把历史对话备份到共享存储（设置里那个「备份」入口）。
     *
     * <p>为什么要暴露给用户手动点：自动备份只在"动手之前"发生，
     * 而"我想先存一份再折腾"是完全正常的诉求。
     */
    private void backupSessionsToShared() {
        toast("正在备份历史对话…");
        new Thread(() -> {
            String msg;
            try {
                SessionBackup.Result r = SessionBackup.run(this, "manual");
                msg = "已备份 " + r.sessions + " 个会话 / " + r.archived + " 个归档（"
                        + (r.bytes / 1024) + " KB）\n→ " + r.dir.getAbsolutePath();
            } catch (Throwable t) {
                msg = "备份失败：" + t;
            }
            final String m = msg;
            runOnUiThread(() -> {
                appendReport("  [备份] " + m.replace('\n', ' ') + "\n");
                Panels.alert(MainActivity.this)
                        .setTitle(m.startsWith("备份失败") ? "备份失败" : "已备份")
                        .setMessage(m)
                        .setPositiveButton("知道了", null)
                        .show();
            });
        }, "backup-sessions").start();
    }

    /** 轻量 Toast（壳里到处都在用，抽一行免得每次都写全名）。 */
    private void toast(String s) {
        try {
            android.widget.Toast.makeText(this, s, android.widget.Toast.LENGTH_LONG).show();
        } catch (Throwable ignore) { }
    }

    /** 把 report.txt 末尾若干行复制到剪贴板，方便用户直接发给开发者。 */
    private void copyLogToClipboard() {
        try {
            String text = readTail(reportFile, 200);
            android.content.ClipboardManager cm = (android.content.ClipboardManager)
                    getSystemService(android.content.Context.CLIPBOARD_SERVICE);
            if (cm != null) {
                cm.setPrimaryClip(android.content.ClipData.newPlainText("DSH 日志", text));
                android.widget.Toast.makeText(this, "日志已复制，可直接粘贴发给开发者",
                        android.widget.Toast.LENGTH_LONG).show();
            }
        } catch (Throwable t) {
            android.widget.Toast.makeText(this, "复制失败: " + t.getMessage(),
                    android.widget.Toast.LENGTH_LONG).show();
        }
    }

    // ── 删除历史对话（含已归档）─────────────────────────────────

    /** 活跃会话目录。 */
    private File sessionsDir() {
        return new File(Env.base(this), "rootfs/root/.dsh/sessions");
    }

    /** 已归档会话目录 —— 删除范围必须包含它（用户明确要求"含归档"）。 */
    private File sessionArchiveDir() {
        return new File(Env.base(this), "rootfs/root/.dsh/dsh-session-archive");
    }

    /**
     * 第二次确认。用户要求"操作前需二次确认"——因为这是**彻底清除、不可恢复**，
     * 不是归档，误点代价很大（会话记录只有这一份）。
     */
    private void confirmWipeSessions() {
        int n = countSessions();
        Panels.alert(this)
                .setTitle("删除全部历史对话？")
                .setMessage("将**彻底删除**容器内的会话记录，包含已归档的会话。\n\n"
                        + "当前检测到 " + n + " 个会话目录。\n\n"
                        + "· 此操作不可撤销、无法恢复；\n"
                        + "· API Key、插件、白名单等设置不受影响；\n"
                        + "· 正在进行的对话会被清掉，请先结束对话。\n\n确认要删除吗？")
                .setPositiveButton("确认删除", (d, w) -> wipeSessions())
                .setNegativeButton("取消", null)
                .show();
    }

    /** 统计会话目录数（只用于提示，失败时返回 -1 表示读不到）。 */
    /**
     * 会话数（真机验证口径修正，0.4.9.18）。
     *
     * <p>原来数的是 sessions 目录下的一级项，而真机结构是
     * {@code sessions/<工作区分组>/<会话ID>/…} —— 数出来是"工作区个数"，
     * 设置里显示 6 个、历史备份页显示 43 个，同一台手机两个数字对不上。
     * 现在两处都用 {@link HistoryArchive#leafSessions}（按真实会话目录数）。
     */
    private int countSessions() {
        try {
            int n = HistoryArchive.leafSessions(sessionsDir());
            n += HistoryArchive.leafSessions(sessionArchiveDir());
            return n;
        } catch (Throwable t) {
            return -1;
        }
    }

    /**
     * 执行删除。放在后台线程：目录里可能有很多会话文件，主线程删会卡动画。
     * 完成后回主线程刷新列表并把结果反馈给用户（Toast + 顶部状态栏 + 报告）。
     *
     * 真正的文件操作走 {@link Wipe}（纯逻辑类），这样能离线跑真目录回归 ——
     * release 包在真机上没法用 run-as 验证（package not debuggable）。
     */
    private void wipeSessions() {
        final String[] res = new String[1];
        appendReport("  [删除] 开始删除历史对话（含归档）\n");
        new Thread(() -> {
            try {
                Wipe.Result r = Wipe.wipe(sessionsDir(), sessionArchiveDir());
                res[0] = "已删除 " + r.toString();
            } catch (Throwable t) {
                res[0] = "删除失败：" + t;
                android.util.Log.w("DSH_UI", "删除历史对话失败", t);
            }
            runOnUiThread(() -> {
                appendReport("  [删除] " + res[0] + "\n");
                if (statusBar != null) statusBar.setText(BuildConfig.APP_BRAND + " · " + res[0]);
                android.widget.Toast.makeText(this, res[0], android.widget.Toast.LENGTH_LONG).show();
                // 刷新列表：重载页面，让 DSH 重新读取（此时会话目录已空）
                refreshConversationList();
            });
        }, "dsh-wipe-sessions").start();
    }

    /**
     * 刷新会话列表。
     *
     * 直接 reload 最稳：会话列表是 DSH 前端在加载时读的，
     * 不重载的话界面还显示已经删掉的条目（用户会以为没生效）。
     */
    private void refreshConversationList() {
        try {
            if (webView != null) {
                webView.reload();
                appendReport("  [删除] 已重载页面以刷新会话列表\n");
            }
        } catch (Throwable t) {
            android.util.Log.w("DSH_UI", "刷新会话列表失败", t);
        }
    }

    /** 读文件末尾 maxLines 行（文件可能很大，从尾部倒着读）。 */
    private String readTail(File f, int maxLines) throws Exception {
        if (f == null || !f.exists()) return "(没有日志)";
        java.util.ArrayDeque<String> lines = new java.util.ArrayDeque<>();
        try (BufferedReader br = new BufferedReader(new java.io.FileReader(f))) {
            String line;
            while ((line = br.readLine()) != null) {
                lines.addLast(line);
                if (lines.size() > maxLines) lines.removeFirst();
            }
        }
        StringBuilder sb = new StringBuilder();
        for (String l : lines) sb.append(l).append('\n');
        return sb.toString();
    }

    /**
     * 让新的 API Key 生效 —— **只在容器真的在跑的时候才重启**。
     *
     * 原来的实现无条件 `requestRestart()` + 把界面切成"重启中"，
     * 于是首次运行时（容器还没装好）用户一保存 Key，界面就进入
     * "已保存设置，正在重启容器内的 DSH…" 且再也回不来 —— 这就是
     * 新人手机上"卡住"的直接原因。
     *
     * 现在：容器没跑就只保存（DshService.startDsh() 每次启动都会重新读 Key），
     * 并如实告诉用户；容器在跑才走原来的重启流程。
     *
     * 另外：这里**不**用 stopService/startService。实测那样做有两个问题：
     *  · stop 与 start 之间只隔 1.2s，系统会把两次请求合并成同一个实例，重启落空；
     *  · 即使停掉，旧 proot 的 tracee（node/dsh）会变成占着 3080 端口的孤儿进程。
     * 改为给前台服务置一个"重启标记"，由它自己的监督循环完成清理与重启。
     */
    /**
     * 初始化设置里的「安全启动」开关（2026-11-05 用户要求）。
     *
     * <p>它做的事就是「插件安全模式」那一套：
     * 开 = {@link Env#enterSafeMode}（只留官方包 + 自带插件，其余从 profile 的 bundles
     * 摘掉、包目录挪进 {@code node_modules/.dsh-disabled/}）；
     * 关 = {@link Env#restoreDisabledBundles}（原样挪回、依赖声明写回）。
     *
     * <p>为什么放在**启动设置**里：插件把界面卡死时，用户能看到的往往只有这个对话框
     * （主界面白屏），从这里一键进安全启动再重启，是最短的一条自救路径。
     */
    private void toggleSafeBoot() {
        final boolean safe = Env.safeModeActive(this);
        if (safe) {
            /*
             * 恢复也分两种（2026-11-09 用户报告问题 2）：
             *   全部恢复 = 原来的做法；先恢复一半 = 二分排查，崩了会自动收回这半。
             * 用户被"一次停 13 个、只能全恢复、全恢复又崩"坑过，所以把两步都摆在明面上。
             */
            int total = Env.disabledBundles(this).size();
            Panels.alert(this)
                    .setTitle("关闭安全启动")
                    .setMessage("现在有 " + total + " 个第三方插件处于停用状态。\n\n"
                            + "· **全部恢复**：一次放回全部，快；但如果里面有问题插件，界面会再崩一次。\n"
                            + "· **先恢复一半**：二分排查。这次启动成功就说明这半数干净；"
                            + "如果又崩，下次进来自动把这半收回去，再试另一半。")
                    .setPositiveButton("全部恢复", (d, w) -> {
                        int n = Env.restoreDisabledBundles(this);
                        appendReport("  [安全启动] 已恢复 " + n + " 个插件\n");
                        toast("已关闭安全启动，恢复 " + n + " 个插件 —— 正在重启 DSH");
                        applyApiKeyAndMaybeRestart();
                    })
                    .setNeutralButton("先恢复一半", (d, w) -> restoreHalfBundles())
                    .setNegativeButton("取消", null)
                    .show();
            return;
        }
        Panels.alert(this)
                .setTitle("开启安全启动？")
                .setMessage("会把**所有第三方插件**停掉，只保留官方插件与 App 自带插件，然后重启 DSH。\n\n"
                        + "· 插件文件只是被挪到 node_modules/.dsh-disabled/，**没有删除**；\n"
                        + "· 想恢复：设置 → 安全启动（或「手机权限 → 插件安全模式」）一键恢复全部；\n"
                        + "· 适合「装完插件就白屏 / 一直转圈」的时候。")
                .setPositiveButton("开启并重启", (d, w) -> {
                    int n = Env.enterSafeMode(this);
                    appendReport("  [安全启动] 已停用 " + n + " 个第三方插件\n");
                    toast(n == 0 ? "没有需要停用的第三方插件，直接重启"
                                 : "已停用 " + n + " 个第三方插件 —— 正在重启 DSH");
                    applyApiKeyAndMaybeRestart();
                })
                .setNegativeButton("取消", null)
                .show();
    }

    /** 手动清一次内核锁 + 轮转日志（设置页的按钮调它）。 */
    private String cleanKernelLocksNow() {
        try {
            if (DshService.isAlive()) {
                return "dsh 正在运行，先停止再清（正在用的锁不能删）";
            }
            File base = new File(getFilesDir(), "probe");
            int locks = Env.cleanStaleLocks(base);
            int logs = Env.rotateDshLogs(base);
            appendReport("  [设置] 清理内核锁 " + locks + " 个、日志 " + logs + " 个\n");
            if (locks == 0 && logs == 0) return "没有需要清理的锁或旧日志";
            return "已清理 " + locks + " 个过期锁" + (logs > 0 ? "、" + logs + " 个旧日志" : "");
        } catch (Throwable t) {
            return "清理失败：" + t;
        }
    }

    /**
     * 内存自动重启的档位循环：关 → 800 → 1200 → 关。
     *
     * <p>为什么给档位而不是滑动条：手机上没人愿意调数值，三个选项足够，
     * 而且"关掉"必须是可达状态 —— 用户报告里说得很明白：看不见、关不掉的自动重启
     * 会让人以为 App 在偷偷搞事。
     */
    private void cycleMemLimit() {
        int now = DshService.memLimitMb(this);
        int next = now <= 0 ? 800 : (now < 1000 ? 1200 : 0);
        DshService.setMemLimitMb(this, next);
        appendReport("  [设置] 内存自动重启阈值 = " + (next <= 0 ? "关闭" : next + " MB") + "\n");
        toast(next <= 0 ? "已关闭「内存超限自动重启」"
                        : "dsh 占用超过 " + next + " MB 时自动重启一次（十几秒）");
    }

    /** 本应用是否已被系统豁免电池优化（免 Doze 掐后台）。 */
    private boolean batteryOptIgnored() {
        try {
            android.os.PowerManager pm =
                    (android.os.PowerManager) getSystemService(android.content.Context.POWER_SERVICE);
            return pm != null && pm.isIgnoringBatteryOptimizations(getPackageName());
        } catch (Throwable t) {
            return false;
        }
    }

    /** 把用户送到系统的「忽略电池优化」申请页；没有这个页面的 ROM 退回电池优化列表。 */
    private void askIgnoreBattery() {
        try {
            android.content.Intent i = new android.content.Intent(
                    android.provider.Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS);
            i.setData(android.net.Uri.parse("package:" + getPackageName()));
            startActivity(i);
            appendReport("  [设置] 已打开电池优化申请页\n");
        } catch (Throwable t) {
            try {
                startActivity(new android.content.Intent(
                        android.provider.Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS));
            } catch (Throwable t2) {
                toast("这台手机没有这个设置页：去「设置 → 应用 → Tdsh → 电池」选「不受限制」");
            }
        }
    }

    /*
     * ── 插件二分排查（2026-11-09 用户报告问题 2）──────────────────
     *
     * 报告现场的代价：一次停用 13 个插件，只能"一键全恢复"；
     * 全恢复又崩 → 用户只能一个个手动加回来，每加一个重启一次。
     * 这里的做法：先放回**一半**，下一次启动如果成功就算这一半干净；
     * 如果又失败，进来自动把这一半收回去，并提示"换另一半再试"。
     * 每次只动一半、失败自动回退 —— 最坏结果仍然是现在这个"全停用"的安全状态。
     */
    private static final String KEY_BISECT_NAMES = "bisect_names";

    /** 取一批"先试着恢复"的插件（最多一半），并记下标记以便下次判断成败。 */
    private void restoreHalfBundles() {
        java.util.List<String> dis = Env.disabledBundles(this);
        if (dis.isEmpty()) {
            toast("没有处于停用状态的插件");
            return;
        }
        int half = Math.max(1, (dis.size() + 1) / 2);
        java.util.List<String> pick = new java.util.ArrayList<>(dis.subList(0, half));
        int n = Env.restoreBundles(this, pick);
        try {
            org.json.JSONArray a = new org.json.JSONArray();
            for (String s : pick) a.put(s);
            getSharedPreferences(DshService.PREFS, MODE_PRIVATE).edit()
                    .putString(KEY_BISECT_NAMES, a.toString()).apply();
        } catch (Throwable ignore) { }
        appendReport("  [二分排查] 先恢复 " + n + " 个：" + pick + "\n");
        toast("已恢复 " + n + " 个插件，正在重启验证…");
        applyApiKeyAndMaybeRestart();
    }

    /** 启动成功：这一半是干净的，清掉标记。 */
    private void bisectOnBootOk() {
        try {
            android.content.SharedPreferences sp = getSharedPreferences(DshService.PREFS, MODE_PRIVATE);
            String s = sp.getString(KEY_BISECT_NAMES, null);
            if (s == null || s.isEmpty()) return;
            sp.edit().remove(KEY_BISECT_NAMES).apply();
            int left = Env.disabledBundles(this).size();
            appendReport("  [二分排查] ✅ 这一半没问题，还剩 " + left + " 个停用中\n");
            toast(left > 0 ? "这一半插件没问题（还剩 " + left + " 个停用中，可再点一次继续）"
                           : "插件已全部恢复");
        } catch (Throwable ignore) { }
    }

    /** 启动失败：把刚才放回来的那一半收回去，别让它继续挡路。 */
    private void bisectOnBootFail() {
        try {
            android.content.SharedPreferences sp = getSharedPreferences(DshService.PREFS, MODE_PRIVATE);
            String s = sp.getString(KEY_BISECT_NAMES, null);
            if (s == null || s.isEmpty()) return;
            sp.edit().remove(KEY_BISECT_NAMES).apply();
            java.util.List<String> names = new java.util.ArrayList<>();
            org.json.JSONArray a = new org.json.JSONArray(s);
            for (int i = 0; i < a.length(); i++) names.add(a.optString(i));
            int n = Env.disableBundles(this, names);
            appendReport("  [二分排查] ❌ 这一半有问题 → 已自动停回 " + n + " 个：" + names + "\n");
        } catch (Throwable ignore) { }
    }

    private void applyApiKeyAndMaybeRestart() {
        boolean running = DshService.isAlive() || DshService.getUrl() != null;
        if (!running) {
            // 容器还没跑起来：不重启、也不切界面，避免把自己锁在"重启中"上
            liveProgress("  · 已保存，容器首次启动时会自动使用该 Key\n");
            android.widget.Toast.makeText(this, "已保存，容器启动后自动生效",
                    android.widget.Toast.LENGTH_SHORT).show();
            return;
        }

        final String oldUrl = dshUrl;
        dshUrl = null;
        runOnUiThread(() -> {
            webView.setVisibility(View.GONE);
            if (initPanel != null) initPanel.setVisibility(View.VISIBLE);
            if (initPanel != null) initPanel.setVisibility(View.VISIBLE);
            output.setVisibility(View.VISIBLE);
            // 用 append 而不是 setText —— 否则会把已有的进度/日志全擦掉
            output.append("\n已保存设置，正在重启容器内的 DSH…\n");
            statusBar.setText(BuildConfig.APP_BRAND + " · 重启中…");
        });
        DshService.requestRestart();
        new Thread(() -> awaitUrl(oldUrl), "await-restart").start();
    }

    /** 手动重启 DSH（由初始化界面「手动重启」/ 顶栏「重启」按钮触发）。 */
    private void manualRestartDsh() {
        final String oldUrl = dshUrl;
        dshUrl = null;
        webFailStreak = 0;
        uiHandler.removeCallbacks(reloadRetry);
        runOnUiThread(() -> {
            if (webView != null) webView.setVisibility(View.GONE);
            if (initPanel != null) initPanel.setVisibility(View.VISIBLE);
            if (output != null) {
                if (initPanel != null) initPanel.setVisibility(View.VISIBLE);
            output.setVisibility(View.VISIBLE);
                output.append("\n🔄 正在手动重启 DSH…\n");
                if (outputScroll != null) outputScroll.post(() -> outputScroll.fullScroll(View.FOCUS_DOWN));
            }
            if (topBar != null) {
                topBar.animate().cancel();
                topBar.setVisibility(View.VISIBLE);
                topBar.setAlpha(1f);
            }
            if (statusBar != null) statusBar.setText(BuildConfig.APP_BRAND + " · 手动重启中…");
        });
        DshService.requestManualRestart(this);
        new Thread(() -> awaitUrl(oldUrl), "await-manual-restart").start();
    }

    /** 轮询前台服务解析出的 URL，就绪后交给 WebView。 */
    /** 本进程内是否已经为"dsh 起不来"做过一次离线内核自救（防止无限重装）。 */
    private static volatile boolean sKernelRecoveryTried;

    /**
     * dsh 起不来时，用 {@code /sdcard/.dsh-phone/kernel.tgz} 整棵重装内核自救一次。
     *
     * <h3>为什么需要它（2026-11-05 真机事故）</h3>
     * 换内核版本后，{@code dsh --version} **照样能跑**（探针全绿），
     * 但真正启动 web 时在 host preparation 阶段就崩了：
     * <pre>
     *   dsh: fatal uncaught exception: ... No usable native binding found for
     *   node-addon-require-builtin-linux-arm64-gnu (auto)
     * </pre>
     * 这种"探针通过、服务起不来"的状态，{@link #alignKernelBeforeStart} 是看不见的，
     * 于是界面只能干等 4 分钟然后叫用户重装 —— 实际上离线包里就有能跑的整棵内核。
     *
     * <p>全程不联网、不跑 npm（纯 Java 解压），装完让前台服务重启 dsh。
     */
    private boolean tryOfflineKernelRecovery(String why) {
        if (sKernelRecoveryTried) return false;
        if (!KernelUpgrade.hasOfflinePkg() || !KernelUpgrade.offlinePkgFresh()) {
            liveProgress("  ⚠️ " + why + "，且没有与随包同版本的离线内核包"
                    + "（/sdcard/.dsh-phone/kernel.tgz）\n");
            return false;
        }
        sKernelRecoveryTried = true;
        liveProgress("\n🔧 " + why + " → 用离线内核包整棵重装内核再试一次（不联网、不跑 npm）…\n");
        String err = KernelUpgrade.installFromTgz(getApplicationContext(),
                KernelUpgrade.offlinePkg(),
                line -> liveProgress("    " + line + "\n"));
        if (err != null) {
            liveProgress("  ❌ 离线包重装失败：" + err + "\n");
            return false;
        }
        liveProgress("  ✅ 内核已重装（" + KernelUpgrade.installedVersion(this) + "），正在重启 dsh…\n");
        try { DshService.requestRestart(); } catch (Throwable ignore) { }
        return true;
    }

    private void awaitUrl() {
        awaitUrl(null);
    }

    /**
     * @param previousUrl 上一次已加载的 URL。重启后 token 会变，
     *                    所以必须等一个**不同的** URL，否则会立刻把旧页面当成新的。
     */
    private void awaitUrl(String previousUrl) {
        long t0 = System.currentTimeMillis();
        final String[] fatalWhy = {null};
        // 200ms 轮询（总超时仍为 240 秒），dsh 一吐出 URL 立即响应，减少无谓空等
        for (int i = 0; i < 1200; i++) {
            String u = DshService.getUrl();
            if (u != null && !u.equals(previousUrl)) {
                dshUrl = u;
                onServerReady(u);
                appendReport("  ✅ 服务就绪（前台服务）: " + u + "\n");
                return;
            }
            if (i == 100 && !DshService.isCreated()) {
                onProvisionFailed(new IllegalStateException(
                        "前台服务没有启动起来（系统可能拦截了后台服务）。\n"
                      + "   · 请到系统设置里允许本应用「自启动 / 后台运行」后点「重试」"));
                return;
            }
            if (i % 5 == 0) {
                splashProgress(0.35f + 0.64f * Math.min(1f, (i + 5) / 1200f));
            }
            if (i % 25 == 24) {
                final String st = DshService.getState();
                final long el = System.currentTimeMillis() - t0;
                runOnUiThread(() -> statusBar.setText(
                        "Tdsh · " + st + "（已 " + fmtDuration(el) + "）"));
                String f = fatalKernelError(DshService.getRecentOutput());
                if (f != null) { fatalWhy[0] = f; break; }
            }
            try {
                String woke = DshService.awaitUrlChange(previousUrl, 200L);
                if (woke != null && !woke.equals(previousUrl)) {
                    dshUrl = woke;
                    onServerReady(woke);
                    appendReport("  ✅ 服务就绪（前台服务）: " + woke + "\n");
                    return;
                }
            } catch (InterruptedException e) { return; }
        }
        /*
         * 超时不能是死胡同。
         *
         * 原来这里只是往日志追加一行，界面既不恢复也没有任何可点的东西 ——
         * 用户看到的就是"卡住了"，唯一出路是卸载重装。
         * 现在走 onProvisionFailed：日志区恢复可见、给出原因、亮出「重试」。
         *
         * 并且把 dsh 自己最后的输出一起带出来 —— 这才是真正能定位问题的信息
         * （端口占用 / 依赖缺失 / 启动异常都会体现在那里）。
         */
        if (fatalWhy[0] != null) {
            appendReport("\n  ❌ dsh 启动即报错：" + fatalWhy[0] + "\n");
        }
        /*
         * 自救（2026-11-05）：先试离线内核包整棵重装，再等一轮。
         * 这一步**不占用户操作** —— 换内核版本之后"探针通过但服务起不来"是常见坑，
         * 以前只能让用户卸载重装，现在几秒钟自己就回来了。
         */
        if (tryOfflineKernelRecovery(fatalWhy[0] != null ? "dsh 启动即报错" : "等待 dsh web 超时")) {
            appendReport("  · 内核已重装，重新等待 dsh…\n");
            awaitUrl(previousUrl);
            return;
        }
        onProvisionFailed(new java.util.concurrent.TimeoutException(
                (fatalWhy[0] != null ? "dsh 启动即报错：" + fatalWhy[0] + "\n" : "")
              + "等待 dsh web 超时（4 分钟）\n"
              + "   · 服务状态: " + DshService.getState() + "\n"
              + "   · 端口: 127.0.0.1:" + Env.port() + "\n"
              + "   · dsh 最后输出:\n" + DshService.getRecentOutput()));
    }

    /**
     * 从 dsh 输出里认"内核级致命错误"（null = 没认出来）。
     *
     * <p>只认这几句，刻意不从宽 —— 认错一次就会白白重装一遍内核：
     * 它们都是"内核树和当前 Node/运行环境不匹配"才会出现的话。
     */
    private static String fatalKernelError(String out) {
        if (out == null || out.isEmpty()) return null;
        String[] keys = {
                "host preparation failed",
                "No usable native binding found",
                "Cannot find package '@deepseek-ai/dsh",
                "ERR_MODULE_NOT_FOUND",
        };
        for (String k : keys) {
            int i = out.indexOf(k);
            if (i < 0) continue;
            int a = out.lastIndexOf('\n', Math.max(0, i - 1));
            int b = out.indexOf('\n', i);
            String line = out.substring(a < 0 ? 0 : a + 1, b < 0 ? out.length() : b).trim();
            return line.isEmpty() ? k : line;
        }
        return null;
    }

    private void startDshService() {
        // 用户手动停过 → 打开 App 也不要偷偷拉起来（2026-11-10 用户要求）
        if (DshService.isUserStopped(this)) {
            appendReport("  [启动] 用户已手动停止 DSH，跳过起服务\n");
            runOnUiThread(() -> {
                statusBar.setText(BuildConfig.APP_BRAND + " · 已停止（手动）");
                if (webView != null) webView.setVisibility(View.GONE);
                if (initPanel != null) initPanel.setVisibility(View.VISIBLE);
                if (output != null) output.setVisibility(View.VISIBLE);
                appendBanner("⏸ DSH 已按你的要求停止。要重新启动：设置 →「启动 DSH」。\n");
            });
            return;
        }
        bootServiceMs = bootEl();
        DshService.markStartNeeded();
        Intent it = new Intent(this, DshService.class);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) startForegroundService(it);
        else startService(it);
    }

    private boolean isAppNotificationsEnabled() {
        try {
            android.app.NotificationManager nm = (android.app.NotificationManager)
                    getSystemService(NOTIFICATION_SERVICE);
            return nm == null || nm.areNotificationsEnabled();
        } catch (Throwable t) {
            return true;
        }
    }

    private void openAppNotificationSettings() {
        try {
            Intent it;
            if (Build.VERSION.SDK_INT >= 26) {
                it = new Intent(android.provider.Settings.ACTION_APP_NOTIFICATION_SETTINGS);
                it.putExtra(android.provider.Settings.EXTRA_APP_PACKAGE, getPackageName());
            } else {
                it = new Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                        Uri.fromParts("package", getPackageName(), null));
            }
            startActivity(it);
        } catch (Throwable t) {
            Log.w(TAG, "打开系统通知设置失败", t);
        }
    }

    private void dispatchNotifPermToWeb(final String status) {
        final String safe = "granted".equals(status) ? "granted" : "denied";
        runOnUiThread(() -> {
            try {
                if (webView != null) {
                    webView.evaluateJavascript(
                            "if(typeof window.__tdshOnNotifPermission==='function')window.__tdshOnNotifPermission('" + safe + "');",
                            null);
                }
            } catch (Throwable ignore) { }
        });
    }

    @Override
    protected void onResume() {
        super.onResume();
        resumedForDisplay = true;
        updateAwake();
        refreshPanelTheme();
        /*
         * 回到前台再要一次高刷：息屏/切后台时我们在 onPause 里降回了 60Hz
         * （省电、控热），回来必须重新要，否则用户会发现"用一会儿变回 60 帧"。
         */
        HighFps.request(this, HighFps.WANT_Hz);
        applyContentPadding();
        syncLowPowerToWeb();
        syncSafeTopToWeb();
        if (pendingNotifPerm) {
            pendingNotifPerm = false;
            dispatchNotifPermToWeb(isAppNotificationsEnabled() ? "granted" : "denied");
        }
        if (splash == null || splash.getVisibility() != View.VISIBLE) {
            showStatusBarAfterSplash();
        }
        /*
         * 钩子巡检（0.4.9.20）：回到前台顺手看一眼"容器 ↔ 工作区 ↔ App"那几根线。
         *
         * 用户报"用着用着手机功能就没了，一键修复也救不回"——根因是 DSH 里的 agent
         * 改坏了 profile / 插件 / AGENTS.md，而 App 只在启动那一刻检查，之后就再也不看。
         * 这里补上"回到前台就看一眼"，Hooks 自己按 3 分钟节流，不会变成负担；
         * 断了就地接回去，用户甚至不会察觉到发生过。
         */
        Hooks.ensureAsync(this, "回到前台巡检");
        /*
         * 前台服务发现"容器未安装完成"时会置位 sNeedsProvision。
         *
         * 原来这种情况只会往通知栏写一句"请打开 App 完成初始化"，
         * 用户回到 App 却什么都不发生 —— 看着就是卡死。
         * 现在回到前台自动补跑初始化（有互斥，不会重复起线程）。
         */
        if (DshService.getNeedsProvision() && !sProvisioning.get()) {
            startProvisioning("回到前台补跑");
            return;
        }
        /*
         * 容器在后台被重启过时（token 变了 / 端口换了），WebView 还指着旧地址，
         * 表现就是"界面连不上/一直转圈"。回到前台发现地址变了就重新加载。
         */
        String cur = DshService.getUrl();
        if (cur != null && !cur.equals(dshUrl) && !sProvisioning.get()) {
            appendReport("  · 容器地址已变化，重新加载 WebView: " + cur + "\n");
            dshUrl = cur;
            onServerReady(cur);
        }
        /*
         * 心跳：在**前台时**每 5 秒看一眼容器地址和页面内容。
         *
         * 这里是「用久了白屏」的关键补丁：以前只有 onResume 会比对地址，
         * 而用户白屏时人一直停在 App 里 —— 不切后台就永远等不到那一比对，
         * 于是界面永远连不上，只能"杀 App / 卸载重装"。
         *
         * 放在前台才跑：退回后台时前台服务在跑容器，不需要 Activity 操心。
         */
        startHeartbeat();
        if (Env.IS_SU && sPendingVoiceCmd != null) {
            uiHandler.postDelayed(() -> tryFlushPendingVoiceCmd(0), 250L);
        }
    }

    @Override
    protected void onPause() {
        resumedForDisplay = false;
        super.onPause();
        /*
         * 退到后台 = 用户看不见这个窗口了，常亮没有任何意义，必须立刻放掉
         * （2026-11-05「息屏后亮不起来」修复的第二道闸）。
         *
         * 顺带把 WebView 自身的 keepScreenOn 也清一遍：视频/音频播放时
         * WebView 会自己 setKeepScreenOn(true)，那是**视图级**标志，
         * 不受窗口标志影响，遇到息屏同样会跟系统对着拉。
         */
        setKeepAwake(false);
        try {
            if (webView != null) webView.setKeepScreenOn(false);
        } catch (Throwable ignore) { }
        // 退回后台（以及弹出文件选择器/相册）时降回 60Hz：后台没必要为高刷耗电，
        // 这也是 0.4.9「发热控制」的延续 —— 看不见的时候一帧都不该白画。
        HighFps.request(this, 60f);
        // 退回后台（以及弹出文件选择器/相册）时停掉心跳：既省电，
        // 也避免"用户正在选文件时页面被自动重载"。
        stopHeartbeat();
        /*
         * 注意：这里**不再**存开屏快照（2026-10-17）。
         * 用户改主意了 —— 保留开屏动画、把它做成真全屏去盖住 DSH 的加载转圈，
         * 比"贴一张上次的静态图"更好。快照那套已整段撤除。
         */
    }

    @Override
    protected void onDestroy() {
        uiHandler.removeCallbacks(splashTimeout);
        if (settingsPanel != null) settingsPanel.dismiss();
        // 注意：这里**不能**杀 dsh 进程 —— 它属于前台服务。
        // 早先的版本在 onDestroy 里 destroy() 它，会导致一退出 App 容器就死。
        // 需要真正停止时用 stopService()。
        if (sLiveActivity == this) {
            sLiveActivity = null;
            Tts.attach(null);
        }
        WebView old = webView;
        webView = null;
        if (old != null) {
            if (old.getParent() instanceof ViewGroup) ((ViewGroup) old.getParent()).removeView(old);
            old.destroy();
        }
        setKeepAwake(false);
        try { unregisterReceiver(screenOffReceiver); } catch (Throwable ignore) { }
        stopHeartbeat();
        super.onDestroy();
    }

    // ── 判定 ──────────────────────────────────────────────────
    private String judge(String all) {
        boolean wx = all.contains("WX_EXEC_OK");
        boolean script = all.contains("SCRIPT_EXEC_OK");
        boolean prootRuns = all.contains("安卓 bionic 二进制可在本 App 内启动");
        // TEST 7 是 Phase 1a 的权威判据：真实 glibc 容器
        boolean container = all.contains("真实 glibc 容器跑通");

        StringBuilder v = new StringBuilder();
        if (wx && script && prootRuns && container) {
            v.append("✅ Phase 1a 通过：真实 glibc 容器在 App 内跑通。\n")
             .append("   · W^X 豁免有效（targetSdk 28 生效）\n")
             .append("   · proot 二进制可运行\n")
             .append("   · Ubuntu base（glibc）rootfs 解压正确\n")
             .append("   · bash 在 proot 容器里执行成功，uid 伪装生效\n")
             .append("   → \"App 内跑 proot + Linux + Node + DSH\" 已无技术障碍，\n")
             .append("     可以进入 Phase 1b（装 Node + 装 DSH + WebView 显示界面）。\n");
        } else if (wx && script && prootRuns) {
            v.append("⚠️ 关键结论：W^X 豁免有效、proot 能启动，但真实 glibc 容器仍失败。\n")
             .append("   请看 TEST 7 的具体输出（下载/解压/运行 哪一步出的问题）。\n");
        } else if (wx && script) {
            v.append("⚠️ W^X 豁免有效（最关键的一项已通过），但 proot 环节有问题。\n");
        } else {
            v.append("❌ 无法执行私有目录里的文件（厂商 SELinux 拦截），\n")
             .append("   这条路在当前 ROM 上不可行，应改走\"手机连 PC 上的 DSH\"。\n");
        }
        return v.toString();
    }

    // ── 工具方法 ──────────────────────────────────────────────

    /**
     * 把 assets/libs 下的共享库解到私有目录，返回给链接器用的目录。
     * proot 的 .deb 写明 Depends: libandroid-shmem, libtalloc，且二者都无更深依赖，
     * 所以依赖闭环就是这两个 .so。
     */
    /**
     * 准备 proot 运行环境。
     *
     * 直接委托给 {@link Env#prepareProot}：这里曾经有一份自己的实现，
     * 但它用"原地重写"的方式安装 proot/loader，而现在前台服务随时可能在跑 proot，
     * 于是触发 **ETXTBSY (Text file busy)** → 本方法抛异常 → loaderPath 为 null
     * → 后续所有容器测试因为没有 PROOT_LOADER 而报 execve ENOENT。
     * 统一走 Env（内部用 rename 原子替换）后，两条路径行为一致。
     */
    private String prepareLibs(File base) {
        try {
            return Env.prepareProot(this, base);
        } catch (Throwable t) {
            Log.e(TAG, "prepareLibs failed", t);
            return new File(base, "lib").getAbsolutePath();
        }
    }

    private File extractAsset(String name, File dst) throws Exception {
        try (InputStream in = getAssets().open(name);
             OutputStream os = new FileOutputStream(dst)) {
            byte[] buf = new byte[65536];
            int n;
            while ((n = in.read(buf)) > 0) os.write(buf, 0, n);
        }
        Os.chmod(dst.getAbsolutePath(), 0700);
        return dst;
    }

    /** 统一委托给 {@link Env}，保证自检与前台服务注入完全相同的 proot 环境变量。 */
    private ProcessBuilder buildProcess(String[] cmd, String ldLibraryPath) {
        return Env.buildProcess(Env.base(this), cmd, ldLibraryPath);
    }

    private String exec(String[] cmd) throws Exception {
        return exec(cmd, null);
    }

    /**
     * @param ldLibraryPath 传给动态链接器的库搜索路径；proot 需要它找到
     *                      libtalloc.so.2 / libandroid-shmem.so。
     *                      同时给 proot 设两个 Android 上的保险变量：
     *                      PROOT_TMP_DIR（私有可写临时目录）与 PROOT_NO_SECCOMP
     *                      （Android 对应用的 seccomp 有限制，关掉更稳）。
     */
    private String exec(String[] cmd, String ldLibraryPath) throws Exception {
        Process p = buildProcess(cmd, ldLibraryPath).start();
        StringBuilder sb = new StringBuilder();
        try (BufferedReader br = new BufferedReader(
                new InputStreamReader(p.getInputStream(), StandardCharsets.UTF_8))) {
            String line;
            while ((line = br.readLine()) != null) sb.append(line).append('\n');
        }
        // 这些是短命令，但同样不能无限等 —— proot 起不来时 readLine 会一直挂着。
        // Proc.waitFor：API 24/25 上没有带超时的 waitFor（见 Proc）
        boolean finished = Proc.waitFor(p, EXEC_TIMEOUT_MS);
        if (!finished) {
            p.destroy();
            Env.killStaleDsh(Env.base(this));
            return sb + "[timeout] 命令超过 " + (EXEC_TIMEOUT_MS / 1000) + " 秒未结束，已强制终止\n";
        }
        int code = p.waitFor();
        sb.append("[exitCode=").append(code).append(']');
        return sb.toString();
    }

    private void copy(File src, File dst) throws Exception {
        try (InputStream in = new FileInputStream(src);
             OutputStream os = new FileOutputStream(dst)) {
            byte[] buf = new byte[65536];
            int n;
            while ((n = in.read(buf)) > 0) os.write(buf, 0, n);
        }
    }

    private String oneLine(String s) {
        return s.replace('\n', ' ').trim();
    }
}


