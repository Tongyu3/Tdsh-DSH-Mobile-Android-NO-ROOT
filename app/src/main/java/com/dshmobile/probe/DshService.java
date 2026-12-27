package com.dshmobile.probe;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.Build;
import android.os.IBinder;
import android.util.Log;
import android.widget.Toast;

import java.io.BufferedReader;
import java.io.File;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;

/**
 * 常驻前台服务：在容器里维持 `dsh --profile web` 进程。
 *
 * 为什么需要它：
 *   原先 dsh 进程属于 Activity，一旦 App 退到后台，系统随时可能回收，
 *   在 OriginOS 这类后台管理激进的 ROM 上尤其明显。放进前台服务后，
 *   进程有常驻通知与前台优先级，切后台也能继续跑。
 *
 * 注意：本项目 targetSdk = 28（为了 W^X 豁免），所以
 *   · 不需要声明 foregroundServiceType
 *   · 不需要 POST_NOTIFICATIONS 运行时权限
 * 这两个要求都是 targetSdk 34/33 才生效的。
 *
 * 状态通过静态字段暴露给 Activity 轮询（不引入 AndroidX / 广播框架）。
 */
public class DshService extends Service {

    private static final String TAG = "DSH_SERVICE";    private static final String CH_ID = "dsh_runtime";
    private static final int NOTIF_ID = 0x4453;   // "DS"
    public static final String PREFS = "dsh_settings";
    public static final String KEY_API = "deepseek_api_key";

    /**
     * 通知栏那个「悬浮球」按钮的动作。
     *
     * <p>悬浮球不是 Service 了（见 {@link BallWindow} 类注释），所以这里用广播，
     * 由本服务自己收、自己加窗 —— 不引入第二个组件。
     */
    public static final String ACTION_BALL_TOGGLE = BuildConfig.APPLICATION_ID + ".BALL_TOGGLE";

    /** 通知栏按钮的接收器（运行时注册，跟着服务生死）。 */
    private android.content.BroadcastReceiver ballReceiver;
    /** 唤醒 ballLoop 的锁（切到后台瞬间立刻判定悬浮球/原子岛，不再干等轮询间隔）。 */
    private static final Object BALL_WAKE_LOCK = new Object();
    private static volatile boolean sBallNudged = false;

    /** 立即唤醒悬浮球/原子岛巡检线程（例如 App 刚切后台时）。 */
    public static void nudgeBallLoop() {
        sBallNudged = true;
        synchronized (BALL_WAKE_LOCK) {
            BALL_WAKE_LOCK.notifyAll();
        }
    }

    /** 供 Activity 轮询/即时唤醒的状态。 */
    private static volatile String sUrl;
    private static final Object URL_LOCK = new Object();
    private static volatile String sState = "未启动";
    private static volatile Process sProcess;

    /** 供 RuntimeSwitchManager 事务性切换时安全停止旧写入者（不置用户手动停止标记）。 */
    public static void stopForRuntimeSwitch(Context ctx) {
        sUrl = null;
        RuntimeRegistry.clearActiveRuntime();
        Process p = sProcess;
        sProcess = null;
        if (p != null) {
            try { p.destroy(); } catch (Throwable ignore) { }
        }
        if (ctx != null) {
            try { Env.killStaleDsh(Env.base(ctx)); } catch (Throwable ignore) { }
        }
    }

    /** 等待 dsh 输出不同于 previousUrl 的地址（最多等 timeoutMs，dsh 就绪时毫秒级唤醒）。 */
    public static String awaitUrlChange(String previousUrl, long timeoutMs) throws InterruptedException {
        String u = sUrl;
        if (u != null && !u.equals(previousUrl)) return u;
        synchronized (URL_LOCK) {
            u = sUrl;
            if (u != null && !u.equals(previousUrl)) return u;
            if (timeoutMs > 0) URL_LOCK.wait(timeoutMs);
            return sUrl;
        }
    }

    private volatile boolean keepRunning = true;
    /** Tdsh—su 兜底标记：若首次启动后发现 DSH 重写了 package.json 导致随包插件未挂上，最多自动补装重启一次。 */
    private static volatile boolean sSuPostBootPluginFixDone = false;
    /** 实时任务阶段与思考过程（供悬浮球与原子岛共享）。 */
    private static volatile int sLiveStage = BallStage.IDLE;
    private static volatile String sLiveStageText = "空闲";
    private static volatile long sStageStartedAt = 0L;
    private static volatile String sLiveThinking = "";
    private static volatile long sLiveThinkingAt = 0L;

    public static int getLiveStage() { return sLiveStage; }
    public static String getLiveStageText() { return sLiveStageText; }

    private static boolean isActiveStage(int stage) {
        return stage == BallStage.BOOT || stage == BallStage.THINKING
                || stage == BallStage.COMPILING || stage == BallStage.WORKING;
    }

    public static void setLiveStage(int stage, String text) {
        int prev = sLiveStage;
        sLiveStage = stage;
        if (text != null && !text.isEmpty()) sLiveStageText = text;
        if (stage == BallStage.IDLE) {
            sStageStartedAt = 0L;
        } else if (isActiveStage(stage) && (!isActiveStage(prev) || sStageStartedAt == 0L)) {
            sStageStartedAt = System.currentTimeMillis();
        }
    }

    /** DSH 后端直采的真实思考流状态（全模式生效，切后台依旧实时准确）。 */
    private static volatile String sThinkPhase = "";       // thinking | working | answering | done | error
    private static volatile String sThinkTool = "";
    private static volatile String sThinkText = "";
    private static volatile String sThinkReply = "";
    private static volatile String sThinkTurnId = "";
    private static volatile long sThinkUpdatedAt = 0L;
    private static volatile boolean sThinkTapSeen = false;

    /** DSH 审批通知状态（来自 dsh-notify-me / PhoneBridge 通知桥，精准反映等待用户审批）。 */
    private static volatile boolean sApprovalActive = false;
    private static volatile String sApprovalTitle = "";
    private static volatile String sApprovalBody = "";
    private static volatile String sApprovalKey = "";
    private static volatile long sApprovalAt = 0L;
    private static final long APPROVAL_TTL_MS = 10 * 60_000L;

    public static void setLiveThinking(String text) {
        if (text == null) return;
        String clean = text.trim();
        if (clean.isEmpty()) return;
        if (clean.length() > 900) clean = clean.substring(clean.length() - 900);
        sLiveThinking = clean;
        sLiveThinkingAt = System.currentTimeMillis();
    }

    /** 通知桥（dsh-notify-me / /notify）回调：精准捕获审批请求与任务完成提醒。 */
    public static void onNotificationSignal(String title, String body, String key) {
        String t = title == null ? "" : title.trim();
        String b = body == null ? "" : body.trim();
        String combined = (t + " " + b).toLowerCase(java.util.Locale.US);
        boolean isApproval = combined.contains("审批") || combined.contains("批准")
                || combined.contains("授权") || combined.contains("确认执行")
                || combined.contains("approve") || combined.contains("approval")
                || combined.contains("permission");
        if (isApproval) {
            sApprovalActive = true;
            sApprovalTitle = t.isEmpty() ? "等待审批" : t;
            sApprovalBody = b.isEmpty() ? sApprovalTitle : b;
            sApprovalKey = key == null ? "" : key.trim();
            sApprovalAt = System.currentTimeMillis();
            setLiveStage(BallStage.THINKING, sApprovalTitle);
            BallWindow.onThinkingStreamPush(BallStage.THINKING, sApprovalTitle);
            HudOverlayService.notifyThinkingUpdated();
            nudgeBallLoop();
        }
    }

    public static void onNotificationCleared(String key) {
        if (!sApprovalActive) return;
        String k = key == null ? "" : key.trim();
        if (sApprovalKey.isEmpty() || k.isEmpty() || sApprovalKey.equals(k)) {
            sApprovalActive = false;
            sApprovalKey = "";
            HudOverlayService.notifyThinkingUpdated();
            nudgeBallLoop();
        }
    }

    public static boolean hasActiveApproval() {
        if (!sApprovalActive) return false;
        if (sApprovalAt <= 0L || (System.currentTimeMillis() - sApprovalAt) > APPROVAL_TTL_MS) {
            sApprovalActive = false;
            return false;
        }
        return true;
    }

    public static String getApprovalTitle() { return sApprovalTitle; }
    public static String getApprovalBody() { return sApprovalBody; }
    public static boolean isThinkingTapOnline() { return sThinkTapSeen; }

    /** 由 PhoneBridge /thinking 接收 su-preload.cjs 实时推送的 DSH 思考流。 */
    public static void updateThinkingStream(String phase, String tool,
                                            String thinking, String reply, String turnId) {
        long now = System.currentTimeMillis();
        String p = phase == null ? "" : phase.trim().toLowerCase(java.util.Locale.US);
        String t = tool == null ? "" : tool.trim();
        String th = thinking == null ? "" : thinking.trim();
        String rp = reply == null ? "" : reply.trim();
        String tid = turnId == null ? "" : turnId.trim();

        sThinkTapSeen = true;
        if ("ready".equals(p)) {
            return;
        }
        if ("idle".equals(p) || "cancelled".equals(p) || "aborted".equals(p)) {
            sApprovalActive = false;
            sThinkPhase = "";
            sThinkTool = "";
            sThinkText = "";
            sThinkReply = "";
            sThinkUpdatedAt = 0L;
            setLiveStage(BallStage.IDLE, "空闲");
            BallWindow.onThinkingStreamPush(BallStage.IDLE, "空闲");
            HudOverlayService.notifyThinkingUpdated();
            nudgeBallLoop();
            return;
        }
        if ("approval".equals(p)) {
            onNotificationSignal(t.isEmpty() ? "等待审批" : t, th.isEmpty() ? rp : th, tid);
            return;
        }

        sApprovalActive = false;
        boolean newTurn = !tid.isEmpty() && !tid.equals(sThinkTurnId);
        if (newTurn) {
            sThinkTurnId = tid;
            sThinkTool = "";
            sThinkText = "";
            sThinkReply = "";
        }
        if (!p.isEmpty()) sThinkPhase = p;
        if (!t.isEmpty()) sThinkTool = t;
        if (!th.isEmpty()) {
            sThinkText = th.length() > 900 ? th.substring(th.length() - 900) : th;
        }
        if (!rp.isEmpty()) {
            sThinkReply = rp.length() > 400 ? rp.substring(rp.length() - 400) : rp;
        }
        sThinkUpdatedAt = now;

        String formatted = formatThinkingStreamBody();
        if (!formatted.isEmpty()) {
            sLiveThinking = formatted;
            sLiveThinkingAt = now;
        }
        int mappedStage = mapThinkPhaseToStage(sThinkPhase);
        if (mappedStage >= BallStage.IDLE) {
            String stageLabel = labelForThinkPhase(sThinkPhase, sThinkTool);
            setLiveStage(mappedStage, stageLabel);
            BallWindow.onThinkingStreamPush(mappedStage, stageLabel);
            HudOverlayService.notifyThinkingUpdated();
            nudgeBallLoop();
        }
    }

    public static String getThinkingPhase() { return sThinkPhase; }
    public static String getThinkingTool() { return sThinkTool; }
    public static String getThinkingText() { return sThinkText; }
    public static String getThinkingReply() { return sThinkReply; }

    public static long getThinkingStreamAgeMs() {
        long at = sThinkUpdatedAt;
        return at == 0L ? Long.MAX_VALUE : Math.max(0L, System.currentTimeMillis() - at);
    }

    /** DSH 真实思考流是否新鲜（思考/工具执行中保留 90 秒，完成后保留 20 秒）。 */
    public static boolean hasFreshThinkingStream() {
        long age = getThinkingStreamAgeMs();
        if (age == Long.MAX_VALUE) return false;
        String p = sThinkPhase;
        if (p == null || p.isEmpty()) return false;
        if ("done".equals(p)) return age <= 20_000L;
        if ("error".equals(p)) return age <= 30_000L;
        return age <= 90_000L;
    }

    /** 当前是否正在思考/执行工具/回复（用于悬浮球自动出现与原子岛自动浮现）。 */
    public static boolean isThinkingStreamActive() {
        if (!hasFreshThinkingStream()) return false;
        String p = sThinkPhase;
        return "thinking".equals(p) || "working".equals(p) || "answering".equals(p);
    }

    public static int mapThinkPhaseToStage(String phase) {
        if (phase == null) return -1;
        switch (phase) {
            case "idle":      return BallStage.IDLE;
            case "thinking":  return BallStage.THINKING;
            case "working":   return BallStage.WORKING;
            case "answering": return BallStage.WORKING;
            case "done":      return BallStage.DONE;
            case "error":     return BallStage.ERROR;
            default:          return -1;
        }
    }

    public static String labelForThinkPhase(String phase, String tool) {
        if ("working".equals(phase)) {
            return (tool != null && !tool.isEmpty()) ? ("执行 " + tool) : "调用工具中…";
        }
        if ("answering".equals(phase)) return "正在生成回复…";
        if ("done".equals(phase)) return "已完成";
        if ("error".equals(phase)) return "模型异常";
        if ("thinking".equals(phase)) return "深度思考中…";
        return "DSH 待命";
    }

    /** 格式化供原子岛展开卡片展示的完整 DSH 思考流内容。 */
    public static String formatThinkingStreamBody() {
        StringBuilder sb = new StringBuilder();
        String th = sThinkText;
        String tl = sThinkTool;
        String rp = sThinkReply;
        if (th != null && !th.isEmpty()) {
            sb.append("💭 思考过程\n").append(th);
        }
        if (tl != null && !tl.isEmpty()) {
            if (sb.length() > 0) sb.append("\n\n");
            sb.append("⚡ 当前工具：").append(tl);
        }
        if (rp != null && !rp.isEmpty()) {
            if (sb.length() > 0) sb.append("\n\n");
            sb.append("💬 回复流\n").append(rp);
        }
        return sb.toString().trim();
    }

    /** 格式化供悬浮球气泡展示的紧凑 DSH 思考/审批内容（全模式通用，绝不展示容器日志/端口状态）。 */
    public static String formatThinkingForBubble() {
        if (hasActiveApproval()) {
            String t = (sApprovalTitle != null && !sApprovalTitle.isEmpty()) ? sApprovalTitle : "等待审批";
            String b = tailSingleLine(sApprovalBody, 42);
            if (!b.isEmpty() && !b.equals(t)) {
                return "🔔 " + t + "\n" + b;
            }
            return "🔔 " + t;
        }
        if (hasFreshThinkingStream()) {
            String title = labelForThinkPhase(sThinkPhase, sThinkTool);
            String snippet = "";
            if ("thinking".equals(sThinkPhase) && sThinkText != null && !sThinkText.isEmpty()) {
                snippet = tailSingleLine(sThinkText, 44);
            } else if ("answering".equals(sThinkPhase) && sThinkReply != null && !sThinkReply.isEmpty()) {
                snippet = tailSingleLine(sThinkReply, 44);
            } else if ("working".equals(sThinkPhase) && sThinkText != null && !sThinkText.isEmpty()) {
                snippet = tailSingleLine(sThinkText, 38);
            } else if ("done".equals(sThinkPhase)) {
                String src = (sThinkReply != null && !sThinkReply.isEmpty()) ? sThinkReply : sThinkText;
                if (src != null && !src.isEmpty()) snippet = tailSingleLine(src, 40);
            } else if ("error".equals(sThinkPhase) && sThinkText != null && !sThinkText.isEmpty()) {
                snippet = tailSingleLine(sThinkText, 42);
            }
            String icon = "working".equals(sThinkPhase) ? "⚡ "
                    : ("answering".equals(sThinkPhase) ? "💬 "
                    : ("done".equals(sThinkPhase) ? "✨ "
                    : ("error".equals(sThinkPhase) ? "⚠ " : "💭 ")));
            if (!snippet.isEmpty()) {
                return icon + title + "\n" + snippet;
            }
            return icon + title;
        }
        return "";
    }

    private static String tailSingleLine(String s, int maxChars) {
        if (s == null) return "";
        String clean = s.replace("💭 思考过程", "").replace("💬 回复流", "")
                .replace('\r', ' ').replace('\n', ' ').replaceAll("\\s+", " ").trim();
        if (clean.length() <= maxChars) return clean;
        return "…" + clean.substring(clean.length() - maxChars);
    }

    /** 最近 90 秒内收集到的 DSH 实时思考/输出片段（优先后端思考流，其次网页上报；无新鲜内容返回空串）。 */
    public static String getLiveThinking() {
        if (hasFreshThinkingStream()) {
            String body = formatThinkingStreamBody();
            if (!body.isEmpty()) return body;
        }
        long at = sLiveThinkingAt;
        if (at == 0L || (System.currentTimeMillis() - at) > 90_000L) return "";
        return sLiveThinking;
    }

    /** 当前任务已持续秒数（空闲返回 0）。 */
    public static int getStageElapsedSec() {
        if (sLiveStage == BallStage.IDLE || sStageStartedAt <= 0L) return 0;
        long sec = (System.currentTimeMillis() - sStageStartedAt) / 1000L;
        return sec < 0 ? 0 : (int) Math.min(sec, 9999);
    }

    /** 最近 4 行有意义的容器输出（原子岛展开时作为补充动态）。 */
    public static String getRecentLinesForHud() {
        synchronized (sRecent) {
            if (sRecent.isEmpty()) return "";
            StringBuilder sb = new StringBuilder();
            java.util.ArrayList<String> lines = new java.util.ArrayList<>();
            java.util.Iterator<String> it = sRecent.descendingIterator();
            while (it.hasNext() && lines.size() < 4) {
                String l = it.next();
                if (l == null) continue;
                String t = l.trim();
                if (t.isEmpty() || t.matches("[-=_*·—\\s]{3,}")) continue;
                lines.add(t.length() > 96 ? t.substring(0, 96) + "…" : t);
            }
            for (int i = lines.size() - 1; i >= 0; i--) {
                if (sb.length() > 0) sb.append('\n');
                sb.append("▸ ").append(lines.get(i));
            }
            return sb.toString();
        }
    }
    private static volatile boolean sRestartRequested = false;
    /** 是否有一次待执行的手动启动/重启请求（供 supervise 消费，避免自动无限重启）。 */
    private static volatile boolean sManualStartPending = false;

    /** 当前实例。用来让别处（比如换了图标配色）催它刷新一下通知。 */
    private static volatile DshService sInstance;

    /**
     * 让服务重建一次它的常驻通知。
     *
     * <p>为什么要这个：通知的强调色和图标是**构建那一刻**定下来的，
     * 用户在「桌面图标」里换了配色之后，如果服务不重建通知，
     * 通知栏里那条会一直挂着旧颜色 —— 看起来就像"没生效"。
     */
    public static void refreshNotification() {
        DshService s = sInstance;
        if (s == null) return;
        try {
            s.updateNotification(sState);
        } catch (Throwable ignore) { }
    }

    /**
     * 容器还没装好（首次初始化没完成）。
     *
     * 原来的 startDsh() 遇到这种情况只每 10 秒静默重试一次，界面上完全看不出来，
     * 用户只能看到"一直没反应"。现在把它暴露出去，Activity 回到前台时
     * 可以据此自动补跑初始化。
     */
    private static volatile boolean sNeedsProvision = false;

    public static boolean getNeedsProvision() { return sNeedsProvision; }

    /** onCreate 是否跑过 —— 用来区分"服务根本没起来"和"起来了但 dsh 没就绪"。 */
    private static volatile boolean sCreated = false;
    public static boolean isCreated() { return sCreated; }

    /**
     * dsh 进程最近输出的若干行。
     *
     * 为什么必须留：原来这段输出**只看 URL、其余全部丢弃**，
     * 于是 dsh 起不来的时候，用户和我们都拿不到任何原因 ——
     * 只能看到"等待超时"。现在失败信息里会带上这几行。
     */
    private static final java.util.ArrayDeque<String> sRecent =
            new java.util.ArrayDeque<>();
    private static final int RECENT_MAX = 60;

    /**
     * 本轮启动里**第一条像错误的行**（2026-11-09 用户报告：失败日志把最关键那行截掉了）。
     *
     * <p>node 崩的时候是「message 在最上面、栈在后面」，而我们只留最后 N 行 ——
     * 于是 {@code Cannot find module 'xxx'} 永远被切掉，只剩一串
     * {@code at ModuleLoader…}，报上来也没法定位。
     * 现在边读边记：第一条 Error/Cannot find 行单独存住，报告里直接给出来。
     */
    private static volatile String sKeyError = null;

    public static String getKeyError() { return sKeyError; }

    private static boolean looksLikeKeyError(String line) {
        if (line == null) return false;
        String t = line.trim();
        if (t.isEmpty()) return false;
        return t.startsWith("Error") || t.startsWith("TypeError") || t.startsWith("SyntaxError")
                || t.startsWith("RangeError") || t.startsWith("ReferenceError")
                || t.contains("ERR_MODULE_NOT_FOUND") || t.contains("ERR_INVALID_PACKAGE_CONFIG")
                || t.contains("ERR_PACKAGE_PATH_NOT_EXPORTED") || t.contains("ERR_UNSUPPORTED_DIR_IMPORT")
                || t.contains("Cannot find module") || t.contains("Cannot find package");
    }

    /**
     * 最后一条 stdout 的到达时刻。
     *
     * <p>光有"最近一行"不够：那一行会**一直待在那里**，DSH 启动完就不再打东西，
     * 于是半小时后 {@link #getCurrentLine()} 返回的还是启动日志里的那句
     * {@code listening on …}，悬浮球的阶段就被它钉死（见 {@link BallStage#LINE_TTL_MS}）。
     */
    private static volatile long sLastLineAt = 0L;

    /*
     * ── 网页上报的「正在干活」与阶段（见 MainActivity.AppBridge.pageBusy/pageStage）──
     *
     * 为什么还要网页这一路：我们的 stdout 只有启动日志，CPU 采样在"等模型吐字"
     * 时也可能测不到增量。而网页**就长在对话界面上** —— 有没有在生成、有没有工具在跑，
     * 它比谁都清楚。这是把"悬浮球阶段"接对的关键一手（2026-10-21 用户报的 bug）。
     */
    private static volatile boolean sPageBusy = false;
    private static volatile long sPageBusyAt = 0L;
    private static volatile int sPageStage = -1;
    private static volatile long sPageStageAt = 0L;

    /** 网页上报"在生成/在跑工具"。由 patch.js 每秒左右推一次。 */
    public static void setPageBusy(boolean b) {
        sPageBusy = b;
        sPageBusyAt = System.currentTimeMillis();
    }

    /** 网页上报阶段（{@link BallStage} 的常量）。 */
    public static void setPageStage(int stage) {
        if (stage < BallStage.IDLE || stage > BallStage.ERROR) return;
        sPageStage = stage;
        sPageStageAt = System.currentTimeMillis();
    }

    /** 网页这一路是否还有效（3 秒内有心跳就算在干活）。 */
    public static boolean pageBusy() {
        return sPageBusy && (System.currentTimeMillis() - sPageBusyAt) < 3_000L;
    }

    public static int pageStage() { return sPageStage; }

    public static long pageStageAge() {
        return sPageStageAt == 0L ? Long.MAX_VALUE
                : System.currentTimeMillis() - sPageStageAt;
    }

    /**
     * 已经写进报告的"非 DSH 的本机服务"地址。
     *
     * <p>为什么要有：插件会在自己的端口上起面板服务、并把地址打进 dsh 的输出。
     * 我们要把它忽略掉（见 {@link UrlPick}），但**得在报告里留一行** ——
     * 否则下次用户说"界面又变成插件的网页了"，日志里什么都看不出来。
     * 用 set 去重，免得同一行刷满报告。
     */
    private final java.util.Set<String> foreignReported =
            java.util.Collections.synchronizedSet(new java.util.HashSet<String>());

    public static String getRecentOutput() {
        synchronized (sRecent) {
            if (sRecent.isEmpty()) return "(dsh 没有任何输出)";
            StringBuilder sb = new StringBuilder();
            int skip = Math.max(0, sRecent.size() - 12);   // 只给最后 12 行
            int i = 0;
            for (String l : sRecent) {
                if (i++ < skip) continue;
                sb.append("      ").append(l).append('\n');
            }
            return sb.toString();
        }
    }

    /**
     * 最近一行**有意义**的输出 —— 悬浮球气泡用它当"正在干什么"。
     *
     * <p>为什么要有它：用户希望气泡能反映 agent 的进度（"气泡最好能显示思考过程"）。
     * 我们拿不到模型内部的推理，但 DSH 会把进度打到 stdout（起工具、跑命令、写文件），
     * 那一行就是**当前正在做的事** —— 比干巴巴的"正在运行"有用得多。
     *
     * <p>过滤掉纯装饰行（空行、纯分隔线、只有空格），否则气泡会显示成一片空白。
     */
    public static String getCurrentLine() {
        synchronized (sRecent) {
            java.util.Iterator<String> it = sRecent.descendingIterator();
            while (it.hasNext()) {
                String l = it.next();
                if (l == null) continue;
                String t = l.trim();
                if (t.isEmpty()) continue;
                if (t.matches("[-=_*·—\\s]{3,}")) continue;      // 分隔线
                return t.length() > 120 ? t.substring(0, 120) + "…" : t;
            }
            return null;
        }
    }

    /**
     * 最近一行输出**有多旧**（毫秒）。没输出过返回 {@link Long#MAX_VALUE}。
     *
     * <p>给 {@link BallStage#detect} 用：太旧的行不该参与阶段判定（见那边的说明）。
     */
    public static long getCurrentLineAgeMs() {
        long at = sLastLineAt;
        return at == 0L ? Long.MAX_VALUE : System.currentTimeMillis() - at;
    }

    /**
     * 记一条"非 dsh 进程"的事件到最近输出里（例如无障碍守护的自愈动作）。
     *
     * <p>放进同一个环形缓冲是为了让「复制日志」一次带走全部线索 ——
     * 之前排查权限问题时，最需要的信息恰恰在 dsh 的输出之外。
     */
    public static void note(String line) {
        if (line == null) return;
        synchronized (sRecent) {
            sRecent.addLast("[守护] " + line);
            while (sRecent.size() > RECENT_MAX) sRecent.removeFirst();
        }
    }

    /** 像报错的行（用于把关键输出写进报告）。 */
    private static boolean looksLikeError(String line) {
        String s = line.toLowerCase();
        return s.contains("error") || s.contains("eacces") || s.contains("enoent")
            || s.contains("eaddrinuse") || s.contains("cannot") || s.contains("cannot find")
            || s.contains("throw") || s.contains("exception") || s.contains("failed")
            || s.contains("listen") || s.contains("port");
    }

    /** 往报告文件追加（和 MainActivity 用同一个文件，方便「复制日志」一次带走）。 */
    private void appendReport(String text) {
        try (java.io.OutputStream os = new java.io.FileOutputStream(
                new java.io.File(Env.base(this), "report.txt"), true)) {
            os.write(text.getBytes(StandardCharsets.UTF_8));
        } catch (Throwable ignore) { }
        /*
         * 同时镜像一份到共享存储（2026-10-21）。
         *
         * 为什么：report.txt 在 App 私有目录里，**非 root 拿不到** —— 用户说"发烫 / 启动慢"
         * 时，我这边什么都看不到，只能让他截图。镜像到 /sdcard/.dsh-phone/ 之后，
         * 用数据线或文件管理器就能把日志发出来（启动耗时分解、插件安装结果都在里面）。
         * 超过 256KB 重来，避免长期使用把存储写满。
         */
        try {
            java.io.File dir = new java.io.File(Env.SHARED_DIR);
            if (!dir.exists()) dir.mkdirs();
            java.io.File f = new java.io.File(dir, "report-mirror.log");
            // 首次脱敏迁移：若旧共享日志含未遮蔽 token= 明文，立刻重写脱敏
            if (f.isFile() && f.length() > 0 && f.length() <= 512 * 1024) {
                String existing = Env.readFileText(f);
                if (existing != null && existing.contains("token=")) {
                    String cleaned = Env.redactSecrets(existing);
                    if (!cleaned.equals(existing)) {
                        try (java.io.OutputStream cleanOs = new java.io.FileOutputStream(f, false)) {
                            cleanOs.write(cleaned.getBytes(StandardCharsets.UTF_8));
                        }
                    }
                }
            }
            if (f.length() > 256 * 1024) f.delete();
            String safeText = Env.redactSecrets(text);
            try (java.io.OutputStream os = new java.io.FileOutputStream(f, true)) {
                os.write(safeText.getBytes(StandardCharsets.UTF_8));
            }
        } catch (Throwable ignore) { }
    }

    /** 请求重启 dsh 进程（不重启 Service 本身，避免 stop/start 的时序问题）。 */
    public static void requestRestart() {
        sManualStartPending = true;
        sRestartRequested = true;
    }

    /**
     * 手动重启 DSH（由初始化界面 / 容器终端的「手动重启」按钮调用）。
     * 若前台服务已在运行则触发进程重启，否则直接拉起服务。
     */
    public static void requestManualRestart(Context c) {
        if (c == null) return;
        setUserStopped(c, false);
        sManualStartPending = true;
        sRestartRequested = true;
        if (!sCreated || sInstance == null) {
            Intent it = new Intent(c.getApplicationContext(), DshService.class);
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                c.getApplicationContext().startForegroundService(it);
            } else {
                c.getApplicationContext().startService(it);
            }
        }
    }

    public static String getUrl() { return sUrl; }

    public static String getState() { return sState; }

    /** 从 URL 里取 host:port（状态栏显示用）。 */
    private static String hostPortOf(String url) {
        try {
            java.net.URI u = java.net.URI.create(url);
            return u.getHost() + ":" + u.getPort();
        } catch (Throwable t) {
            return url;
        }
    }

    public static boolean isAlive() {
        Process p = sProcess;
        // 走 Proc：API 24/25 上没有 Process#isAlive（见 Proc 的类注释）
        return Proc.isAlive(p);
    }

    /**
     * 读 API Key —— **读出来先洗一遍**（见 {@link ApiKey}）。
     *
     * <p>为什么在"读"的时候就洗：用户早先存进去的值可能是脏的（带零宽字符之类），
     * 而我们没法让他重填。这里顺手改写回干净值（自愈），于是
     * 「明明填了却说 Key 不对」这一类历史遗留数据在**下一次启动时就自己好了**，
     * 不需要重装 App。
     */
    public static String getApiKey(Context c) {
        SharedPreferences sp = c.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        String raw = sp.getString(KEY_API, "");
        if (raw == null) raw = "";
        String clean = ApiKey.sanitize(raw);
        if (!clean.equals(raw)) {
            try {
                sp.edit().putString(KEY_API, clean).apply();
                note("API Key 里有 " + (raw.length() - clean.length())
                        + " 个多余字符（空白/零宽/全角），已自动清理："
                        + ApiKey.describe(clean));
            } catch (Throwable ignore) { }
        }
        return clean;
    }

    public static void setApiKey(Context c, String key) {
        // 存之前洗一遍：脏值一旦进 prefs，就只会在下次读的时候才被发现
        String clean = ApiKey.sanitize(key);
        c.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .edit().putString(KEY_API, clean).apply();
    }

    @Override
    public IBinder onBind(Intent intent) { return null; }

    @Override
    public void onCreate() {
        super.onCreate();
        // 跟随 DSH 主题：必须在建任何 View 之前设定，
        // 否则会拿到上一个页面留下的颜色。
        Ui.applyTheme(this);
        Ui.applySystemBars(this);
        sCreated = true;
        sInstance = this;
        createChannel();
        startForeground(NOTIF_ID, buildNotification("正在启动容器…"));
        /*
         * 通知栏那个「悬浮球」按钮：用运行时注册的接收器接住。
         *
         * 为什么不放 manifest：这个接收器只在服务活着时有意义
         * （它要做的事就是"往本服务的窗口里加个球"），
         * 随服务生死自动注册/注销最省事，也不会在服务没跑时被空唤起。
         */
        ballReceiver = new android.content.BroadcastReceiver() {
            @Override
            public void onReceive(Context context, Intent intent) {
                try {
                    if (!BallWindow.canDraw(DshService.this)) {
                        Toast.makeText(DshService.this, "请先在「手机权限 → 悬浮球」授予悬浮窗权限",
                                Toast.LENGTH_LONG).show();
                        return;
                    }
                    if (BallWindow.isShown()) {
                        BallWindow.hide(DshService.this);
                        Toast.makeText(DshService.this, "已收起悬浮球（DSH 仍在跑）",
                                Toast.LENGTH_SHORT).show();
                    } else {
                        BallWindow.show(DshService.this);
                        BallWindow.reconcile(DshService.this, true);
                        Toast.makeText(DshService.this, "已打开悬浮球", Toast.LENGTH_SHORT).show();
                    }
                    updateNotification(sState);
                } catch (Throwable t) {
                    Log.w(TAG, "通知栏悬浮球按钮失败", t);
                }
            }
        };
        android.content.IntentFilter ballFilter = new android.content.IntentFilter(ACTION_BALL_TOGGLE);
        if (Build.VERSION.SDK_INT >= 33) {
            registerReceiver(ballReceiver, ballFilter, Context.RECEIVER_NOT_EXPORTED);
        } else {
            registerReceiver(ballReceiver, ballFilter);
        }
        Foreground.setOnBackgroundListener(DshService::nudgeBallLoop);
        new Thread(this::supervise, "dsh-supervisor").start();
        // 悬浮球单独一个看护线程 —— 为什么不能塞进 supervise()，见 ballLoop() 的注释
        new Thread(this::ballLoop, "dsh-ball").start();
        new Thread(this::watchRestart, "dsh-restart-watcher").start();
        // 内存看护：dsh 那个 node 进程越跑越胖，把整机的 swap 顶满（2026-11-09 用户报告）
        new Thread(this::memLoop, "dsh-mem-watch").start();
        // 无障碍守护：厂商把无障碍开关关掉时自动写回去（需要一次性 WRITE_SECURE_SETTINGS 授权）
        A11yGuard.start(this);
        // 切网监听 + Android 实时 DNS 同步 + 网络代次发布器（#1 & #2）
        NetworkEpochMonitor.start(this);
        // 手机感知（身体读数，默认关闭）：仅用户开启时恢复采集
        PhoneBodySensor.restore(this);
        /*
         * 桌宠悬浮窗宿主**已移除**（2026-10-21，用户要求）。
         *
         * 它原来会读 /sdcard/.dsh-phone/pet-overlay.json，替 dsh-pet-android 插件
         * 建一个 `fullscreen-transparent` 的整屏透明窗来放宠物页面。
         * 问题是那个页面一报错就整块红字浮在对话上面（用户截图："dsh-pet 配置错误：
         * 配置加载失败：config http 404"）—— 而那个窗口归本类管，删掉它就不会再出现。
         * 用户明确说"我已经不需要了"，所以连带 {@code PetOverlayHost.java} 一起删除。
         */
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        // 悬浮球与原子岛严格互斥：若悬浮球已开则确保原子岛关闭，否则按原子岛开关恢复
        if (BallWindow.enabled(this)) {
            HudOverlayService.stop(this);
        } else {
            HudOverlayService.restore(this);
        }
        /*
         * 用户点了「停止 DSH」→ 即使服务被系统/开机重新拉起，也不再把容器跑起来。
         * 这是用户要的"不用的时候真能停"：以前 START_STICKY + 监督循环会让它一直起来。
         */
        if (isUserStopped(this) && (!isAlive())) {
            setState("已停止（手动）");
            stopSelf();
            return START_NOT_STICKY;
        }
        return START_STICKY;
    }

    // ── 用户手动停止 / 启动（2026-11-10 用户要求）───────────────
    /** 用户主动停止的标记：存在 prefs 里，重启 App、开机自启都不再拉容器。 */
    public static final String KEY_USER_STOPPED = "dsh_user_stopped";

    public static boolean isUserStopped(Context c) {
        try {
            return c.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                    .getBoolean(KEY_USER_STOPPED, false);
        } catch (Throwable t) {
            return false;
        }
    }

    public static void setUserStopped(Context c, boolean v) {
        try {
            c.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
                    .putBoolean(KEY_USER_STOPPED, v).apply();
        } catch (Throwable ignore) { }
    }

    /**
     * 内核升级前安全停掉当前 dsh 进程（不写 KEY_USER_STOPPED），
     * 避免热替换 @deepseek-ai 时运行中的 dsh 读到半截模块报错。
     */
    public static void stopForKernelUpgrade(Context c) {
        sManualStartPending = false;
        sUrl = null;
        try {
            Process p = sProcess;
            if (p != null) p.destroy();
        } catch (Throwable ignore) { }
        sProcess = null;
        try { Env.killStaleDsh(Env.base(c)); } catch (Throwable ignore) { }
        try { c.stopService(new Intent(c, DshService.class)); } catch (Throwable ignore) { }
    }

    /** 允许已存活的前台服务在本次启动流程中拉起 dsh。 */
    public static void markStartNeeded() {
        sManualStartPending = true;
    }

    /** 用户点「停止 DSH」：杀进程、停服务，并且**不再自动重启**。 */
    public static void stopByUser(Context c) {
        setUserStopped(c, true);
        try {
            Process p = sProcess;
            if (p != null) p.destroy();
        } catch (Throwable ignore) { }
        try { Env.killStaleDsh(Env.base(c)); } catch (Throwable ignore) { }
        try {
            c.stopService(new Intent(c, DshService.class));
            Log.i("DSH_SERVICE", "用户手动停止 DSH");
        } catch (Throwable ignore) { }
    }

    @Override
    public void onDestroy() {
        // 伴随 DSH 停止收起胶囊，但**保留开关**，下次启动自动恢复
        HudOverlayService.suspend(this);
        PhoneBodySensor.stop(this);
        keepRunning = false;
        if (sInstance == this) sInstance = null;
        try {
            if (sProcess != null) sProcess.destroy();
        } catch (Throwable ignore) { }
        sProcess = null;
        sUrl = null;
        sState = "已停止";
        // 服务没了，窗口也不该留着；但**不要动用户的开关**（见 detachQuietly 注释）
        try { BallWindow.detachQuietly(); } catch (Throwable ignore) { }
        try { if (ballReceiver != null) unregisterReceiver(ballReceiver); } catch (Throwable ignore) { }
        ballReceiver = null;
        super.onDestroy();
    }

    /**
     * 悬浮球看护线程：用户要"退到后台、有任务时自动出现；回到主界面就消失"。
     *
     * <h3>为什么必须是独立线程（这是踩出来的）</h3>
     * 一开始把它放在 {@link #supervise()} 的循环里，想着"那儿已经每 5 秒跑一次，
     * 不用多起线程"。结果**它一次都没执行过**：{@code startDsh()} 内部会
     * **阻塞读容器的输出流直到进程结束**（这是设计如此 —— 就靠它解析带 token 的 URL），
     * 所以容器活着的整个期间，那个循环根本回不到顶部。
     * 换句话说：**监督循环的"5 秒一次"只在容器没跑的时候成立**，
     * 而悬浮球恰恰要在容器跑着的时候工作。两者节奏完全不搭。
     *
     * <p>独立线程反而更省心：它的周期不受容器状态影响，
     * 也不会因为容器卡住而一起卡住。
     */
    /**
     * 悬浮球看护线程这一拍该睡多久（毫秒）。
     *
     * <h3>为什么不是固定值（2026-10-21 用户报"用久了发热严重"）</h3>
     * 这段循环原来固定 1.5 秒一拍，每拍扫一遍 /proc。手机有几百个进程，
     * 等于**永不停止**地每分钟上万次文件读取 —— 屏幕黑着也照跑，电和热都浪费在这上面。
     *
     * <p>三档依据很简单：**球看不见的时候，没有任何理由高频轮询**。
     * <ul>
     *   <li>息屏 → 15 秒：什么都看不见；</li>
     *   <li>我们的界面在前台 → 4 秒：按规则球本来就不显示（自己的界面在前台一律不显示），
     *       阶段主要由网页那一路报送上来；</li>
     *   <li>其余（在后台）→ 2 秒：球可能随时要冒出来，得跟上。</li>
     * </ul>
     */
    private long ballTickMs() {
        boolean powerSave = false;
        try {
            android.os.PowerManager pm =
                    (android.os.PowerManager) getSystemService(POWER_SERVICE);
            if (pm != null) {
                if (!pm.isInteractive()) return 15_000L;
                powerSave = pm.isPowerSaveMode();
            }
        } catch (Throwable ignore) { }
        if (powerSave) return Foreground.ours() ? 10_000L : 8_000L;
        return Foreground.ours() ? 4_000L : 2_000L;
    }

    private void ballLoop() {
        TaskWatch.Snap snap = null;
        long activeAt = 0L;
        /** 上一拍是否"有任务在跑" —— 用来算出"任务刚刚结束"（→ 已完成）。 */
        boolean wasBusy = false;
        /** 本轮持续活跃的起点（防短暂 GC 尖峰误报"已完成"）。 */
        long busyStartAt = 0L;
        /**
         * 判阶段用的 CPU 平滑器（{@link AutoBall.Heater}）。
         *
         * <p>原来是"连续两拍都重"就算有任务，实测会把容器里零散的 GC/写盘当成任务，
         * 让气泡在「思考中 / 已完成 / 空闲」之间每 2–4 秒循环一次（GitHub issue）。
         * 换成滑动平均后，一次尖峰顶不上去，持续在烧才过线。
         */
        AutoBall.Heater heater = new AutoBall.Heater();
        /**
         * 阶段判定的跨拍记忆（{@link BallStage.Memo}）：网页最近说了什么、
         * 上一次"已完成"时 stdout 长什么样。终态粘性就靠它，见 BallStage.POST_DONE_HOLD_MS。
         */
        BallStage.Memo stageMemo = new BallStage.Memo();
        /** 带 pid 缓存的采样器（进程列表 20 秒才重扫一次，见 TaskWatch.Sampler）。 */
        TaskWatch.Sampler sampler = null;
        int lastSuSessionCount = -1;
        long lastSuSessionCheckAt = 0L;
        BallWindow.trace("阶段心跳启动（悬浮球=" + BallWindow.enabled(this)
                + "，原子岛=" + HudOverlayService.isEnabled(this)
                + "，自动模式=" + BallWindow.autoMode(this) + "）");
        while (keepRunning) {
            try {
                synchronized (BALL_WAKE_LOCK) {
                    if (!sBallNudged) {
                        BALL_WAKE_LOCK.wait(ballTickMs());
                    }
                    sBallNudged = false;
                }
            } catch (InterruptedException ie) {
                return;
            }
            try {
                if (Env.IS_SU) {
                    long tNow = System.currentTimeMillis();
                    if (tNow - lastSuSessionCheckAt >= 15_000L) {
                        lastSuSessionCheckAt = tNow;
                        try {
                            String[] sess = new File(Env.base(this), "rootfs/root/.dsh/sessions").list();
                            int cnt = sess == null ? 0 : sess.length;
                            if ((lastSuSessionCount >= 0 && cnt != lastSuSessionCount)
                                    || (lastSuSessionCount < 0 && cnt > 0)) {
                                Surface.flushAsync(this);
                            }
                            lastSuSessionCount = cnt;
                        } catch (Throwable ignore) { }
                    }
                }
                final boolean ballOn = BallWindow.enabled(this);
                final boolean hudOn = HudOverlayService.isEnabled(this);
                if (!ballOn && !hudOn) {
                    snap = null;                 // 下次开启时重新取基准，避免用过期读数
                    activeAt = 0L;
                    wasBusy = false;
                    busyStartAt = 0L;
                    sLiveStage = BallStage.IDLE;
                    sLiveStageText = "空闲";
                    continue;
                }
                File rootfs = new File(Env.base(this), "rootfs");
                if (sampler == null) {
                    sampler = new TaskWatch.Sampler(rootfs, android.os.Process.myPid());
                }
                boolean busyNow = false;
                if (snap == null) {
                    snap = sampler.sample(false);
                } else {
                    TaskWatch.Snap now = sampler.sample(false);
                    long dt = now.at - snap.at;
                    busyNow = AutoBall.busy(snap.cpuMs, now.cpuMs, now.procs, dt);
                    if (now.procs <= 0) heater.reset();
                    else heater.sample(now.cpuMs - snap.cpuMs, dt);
                    activeAt = AutoBall.markActive(activeAt, now.at, busyNow);
                    snap = now;
                }
                long nowMs = System.currentTimeMillis();
                boolean alive = isAlive();
                if (!alive && sThinkTapSeen) {
                    sThinkTapSeen = false;
                    sThinkPhase = "";
                    sThinkUpdatedAt = 0L;
                    sApprovalActive = false;
                }
                boolean cpuBusy = AutoBall.stillActive(activeAt, nowMs);
                boolean pageActive = pageBusy();
                boolean approvalActive = hasActiveApproval();
                boolean thinkStreamActive = isThinkingStreamActive();
                boolean thinkStreamFresh = hasFreshThinkingStream();
                boolean tapOnline = Env.IS_SU || sThinkTapSeen;

                boolean busy = tapOnline
                        ? (approvalActive || thinkStreamActive || pageActive)
                        : (approvalActive || thinkStreamActive || cpuBusy || pageActive);
                // 已接入精确后端思考流时，不再拿空闲容器 GC CPU 冒充思考中
                boolean stageActive = tapOnline
                        ? (approvalActive || thinkStreamActive || pageActive)
                        : (approvalActive || thinkStreamActive || pageActive || heater.hot());
                if (stageActive) {
                    if (busyStartAt == 0L) busyStartAt = nowMs;
                }
                // 仅当持续活跃 >= 4 秒后再停止，才算真正的"已完成"，彻底过滤短暂 GC/界面波动误报
                boolean justFinished = wasBusy && !stageActive
                        && busyStartAt > 0L && (nowMs - busyStartAt >= 4_000L);
                if (!stageActive) busyStartAt = 0L;
                wasBusy = stageActive;

                try {
                    if (approvalActive) {
                        stageMemo.doneAt = 0L;
                        String apprTitle = (sApprovalTitle != null && !sApprovalTitle.isEmpty())
                                ? sApprovalTitle : "等待审批";
                        setLiveStage(BallStage.THINKING, apprTitle);
                        BallWindow.syncAuthoritativeStage(BallStage.THINKING, apprTitle);
                    } else if (thinkStreamFresh) {
                        // 全模式统一优先采信 DSH 后端真实思考流，避免被 ballLoop 的 CPU/stdout/dwell 反向覆盖
                        int authStage = mapThinkPhaseToStage(getThinkingPhase());
                        String authLabel = labelForThinkPhase(getThinkingPhase(), getThinkingTool());
                        if (authStage == BallStage.DONE) {
                            stageMemo.doneAt = nowMs;
                            stageMemo.lineAtDone = getCurrentLine() == null ? "" : getCurrentLine().trim();
                        } else if (authStage != BallStage.IDLE) {
                            stageMemo.doneAt = 0L;
                        }
                        if (authStage >= BallStage.IDLE) {
                            setLiveStage(authStage, authLabel);
                            BallWindow.syncAuthoritativeStage(authStage, authLabel);
                        }
                    } else if (tapOnline) {
                        // 后端 SSE 观测在线但当前无流：仅在未就绪时认 BOOT，就绪后只信新鲜网页信号，彻底消除空闲误报
                        if (!alive && !Env.IS_SU) {
                            BallWindow.updateStage(this, getCurrentLine(), getCurrentLineAgeMs(),
                                    false, false, getState(),
                                    -1, Long.MAX_VALUE, false, stageMemo, heater.pct());
                        } else {
                            int webSt = pageActive ? pageStage() : (pageStage() == BallStage.DONE ? BallStage.DONE : BallStage.IDLE);
                            long webAge = (pageActive || pageStage() == BallStage.DONE) ? pageStageAge() : Long.MAX_VALUE;
                            BallWindow.updateStage(this, "", Long.MAX_VALUE,
                                    pageActive, justFinished && pageActive, "",
                                    webSt, webAge, pageActive, stageMemo, heater.pct());
                        }
                    } else {
                        // 无后端观测的兜底路径：容器已就绪且完全空闲时不再扫描服务器杂项日志，避免误报出错/干活
                        boolean allowLine = !alive || pageActive || heater.hot();
                        BallWindow.updateStage(this,
                                allowLine ? getCurrentLine() : "",
                                allowLine ? getCurrentLineAgeMs() : Long.MAX_VALUE,
                                stageActive, justFinished, alive ? "" : getState(),
                                pageStage(), pageStageAge(), pageActive, stageMemo, heater.pct());
                    }
                    if (ballOn) BallWindow.refreshBubbleIfVisible();
                } catch (Throwable t) {
                    Log.w(TAG, "阶段更新失败（不影响悬浮球/原子岛其它行为）", t);
                }

                if (!ballOn) continue;

                boolean want;
                if (!BallWindow.autoMode(this)) {
                    want = !Foreground.ours();
                } else {
                    want = AutoBall.shouldShow(true, Foreground.ours(), busy);
                }
                if (want) {
                    if (!BallWindow.isShown()) BallWindow.show(this);
                    if (!BallWindow.isVisible()) BallWindow.reconcile(this, true);
                } else if (BallWindow.isShown()) {
                    BallWindow.reconcile(this, false);
                }
            } catch (Throwable t) {
                Log.w(TAG, "悬浮球/原子岛看护异常", t);
            }
        }
    }

    // ── 内存看护 ─────────────────────────────────────────────
    /**
     * 自动重启阈值（MB）。用户报告（2026-11-09「越用越卡」）实测：
     * dsh 的 node 进程跑一天能到 600 MB，重启后 32 分钟又回到 478 MB，
     * 而整机 swap 被顶到 7.3 GB —— 卡的不是 App，是这个进程。
     * V8 用完的堆默认不还给系统，所以只能到点自己重启。
     */
    public static final String KEY_MEM_LIMIT = "mem_limit_mb";

    /** <=0 = 用户关掉了自动重启。 */
    public static int memLimitMb(Context c) {
        return c.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .getInt(KEY_MEM_LIMIT, defaultMemLimitMb());
    }

    /**
     * 默认阈值按机器内存算（2026-11-15 用户反馈：写死 800 太小）。
     *
     * <p>反馈里的机器 11.5 GB 内存、29 个插件，正常运行就在 700~900 MB，
     * 800 的阈值等于每十几分钟砍一次。所以默认改成「总内存的 20%」，
     * 夹在 800~4000 之间：4 GB 老机器落到 800，8~12 GB 的机器落到 1600~2400。
     * 用户仍然可以在设置里滑到 8 GB。
     */
    public static int defaultMemLimitMb() {
        try {
            long totalKb = 0;
            try (java.io.BufferedReader br = new java.io.BufferedReader(
                    new java.io.InputStreamReader(
                            new java.io.FileInputStream("/proc/meminfo"), "UTF-8"))) {
                String line;
                while ((line = br.readLine()) != null) {
                    if (line.startsWith("MemTotal:")) {
                        String[] p = line.trim().split("\\s+");
                        totalKb = Long.parseLong(p[1]);
                        break;
                    }
                }
            }
            if (totalKb <= 0) return 800;
            long mb = totalKb / 1024 * 20 / 100;
            mb = (mb / 100) * 100;
            if (mb < 800) mb = 800;
            if (mb > 4000) mb = 4000;
            return (int) mb;
        } catch (Throwable t) {
            return 800;
        }
    }

    /** 只提示不重启（2026-11-15 用户反馈里的第二个请求）。 */
    public static final String KEY_MEM_WARN_ONLY = "mem_warn_only";

    public static boolean isMemWarnOnly(Context c) {
        return c.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .getBoolean(KEY_MEM_WARN_ONLY, false);
    }

    public static void setMemWarnOnly(Context c, boolean v) {
        c.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
                .putBoolean(KEY_MEM_WARN_ONLY, v).apply();
    }

    public static void setMemLimitMb(Context c, int mb) {
        c.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
                .putInt(KEY_MEM_LIMIT, mb).apply();
    }

    /** 最近一次采样到的占用（MB），设置页直接显示它。 */
    private static volatile long sLastRssMb = 0;

    public static long lastRssMb() { return sLastRssMb; }

    /** 现在 dsh 那棵进程树占多少 MB（0 = 没在跑）。 */
    public static long currentRssMb() {
        long kb = 0;
        try {
            File[] es = new File("/proc").listFiles();
            if (es == null) return 0;
            for (File e : es) {
                if (!e.isDirectory()) continue;
                String cmd = readSmallText(new File(e, "cmdline"));
                if (cmd == null || !cmd.contains("dsh") || !cmd.contains("--profile")) continue;
                kb += rssKb(e);
            }
        } catch (Throwable ignore) { }
        return kb / 1024;
    }

    private static long rssKb(File pdir) {
        try (java.io.BufferedReader br = new java.io.BufferedReader(
                new java.io.InputStreamReader(
                        new java.io.FileInputStream(new File(pdir, "status")), "UTF-8"))) {
            String line;
            while ((line = br.readLine()) != null) {
                if (line.startsWith("VmRSS:")) {
                    String[] p = line.trim().split("\\s+");
                    return Long.parseLong(p[1]);
                }
            }
        } catch (Throwable ignore) { }
        return 0;
    }

    private static String readSmallText(File f) {
        try (java.io.FileInputStream in = new java.io.FileInputStream(f)) {
            byte[] b = new byte[2048];
            int n = in.read(b);
            if (n <= 0) return null;
            return new String(b, 0, n, "UTF-8").replace('\0', ' ');
        } catch (Throwable t) {
            return null;
        }
    }

    /**
     * 每 60 秒看一眼 dsh 的占用。
     *
     * <h3>2026-11-15 用户反馈后改的三点</h3>
     * <ol>
     *   <li><b>连续 3 次超限才动手</b>（≈3 分钟）。原来踩线一次就砍 ——
     *       而 RSS 在跑长任务时会短时冲高（实测 700~900 MB 波动、峰值 1049 MB），
     *       那种尖峰根本不该算失控。</li>
     *   <li><b>只提示不重启</b>可开：开了以后只写日志 / 投影 / 通知，不杀进程。</li>
     *   <li>阈值默认按机器内存算（见 {@link #defaultMemLimitMb()}），不再写死 800。</li>
     * </ol>
     */
    private void memLoop() {
        long lastRestart = 0;
        int overCount = 0;
        boolean warned = false;
        while (keepRunning) {
            try {
                Thread.sleep(60_000L);
                if (!keepRunning) return;
                if (!isAlive()) continue;
                long mb = currentRssMb();
                if (mb <= 0) continue;
                sLastRssMb = mb;
                int limit = memLimitMb(this);
                if (limit <= 0) {
                    overCount = 0;
                    warned = false;
                    continue;
                }
                if (mb < limit) {
                    // 掉下去了：计数清零，下一次再超限重新攒 3 次
                    overCount = 0;
                    warned = false;
                    continue;
                }
                overCount++;
                if (overCount == 1) {
                    appendReport("\n⚠️ dsh 占用 " + mb + " MB，已超过阈值 " + limit
                            + " MB（连续 3 次才动作）\n");
                }
                if (isMemWarnOnly(this)) {
                    if (!warned) {
                        warned = true;
                        try {
                            Surface.emitAndFlush(this, "repair",
                                    "内存 " + mb + " MB 超限（只提示，不重启）");
                        } catch (Throwable ignore) { }
                    }
                    continue;
                }
                if (overCount < 3) continue;          // 尖峰不算，持续三分钟才算
                long now = System.currentTimeMillis();
                // 冷却 10 分钟，仅提示不自动重启（2026-11-27 取消后台自动重启，改为手动重启按钮）
                if (now - lastRestart < 10 * 60_000L) continue;
                lastRestart = now;
                overCount = 0;
                warned = true;
                appendReport("\n⚠️ dsh 已连续 3 次超过 " + limit + " MB（当前 " + mb
                        + " MB），已取消自动重启，如需释放内存请在初始化/终端界面点击「手动重启」\n");
                try {
                    Surface.emitAndFlush(this, "repair",
                            "内存占用偏高（当前 " + mb + " MB / 阈值 " + limit
                                    + " MB），可在终端手动重启 dsh");
                } catch (Throwable ignore) { }
            } catch (InterruptedException ie) {
                return;
            } catch (Throwable t) {
                Log.w(TAG, "memLoop 异常", t);
            }
        }
    }

    // ── 容器'enosys'检测（仅记录提示，不自动重启）───────────────────────
    /** 本轮连续看到几条 ENOSYS。 */
    private int sEnvBreakCount = 0;
    /** 本轮的起点（超过 2 分钟就重新计数）。 */
    private long sEnvBreakFirstAt = 0;

    private void noteContainerBreak() {
        long now = System.currentTimeMillis();
        if (sEnvBreakFirstAt == 0 || now - sEnvBreakFirstAt > 120_000L) {
            sEnvBreakFirstAt = now;
            sEnvBreakCount = 0;
        }
        int c = ++sEnvBreakCount;
        if (c < 5) return;
        sEnvBreakCount = 0;
        sEnvBreakFirstAt = 0;
        Log.w(TAG, "检测到容器 fork 异常（ENOSYS），已取消自动重启，等待用户手动重启");
        appendReport("\n⚠️ 容器 fork 异常（连续 5 条 Function not implemented），请在初始化/终端界面点击「手动重启」\n");
        try {
            Surface.emitAndFlush(this, "repair", "容器 fork 异常，请手动重启容器");
        } catch (Throwable ignore) { }
    }

    // ── 监督循环：首次启动 + 带熔断的异常自动恢复（10 分钟最多自动拉起 2 次）──────────────
    private void supervise() {
        int ticks = 0;
        boolean startedOnce = false;
        boolean stoppedNotified = false;
        final java.util.ArrayDeque<Long> autoRestartAt = new java.util.ArrayDeque<>();
        while (keepRunning) {
            try {
                if (!isAlive()) {
                    // 用户手动停过 → 别再自己起来
                    if (isUserStopped(this)) {
                        setState("已停止（手动）");
                        stopSelf();
                        return;
                    }
                    boolean canAutoRecover = false;
                    if (startedOnce && !sManualStartPending) {
                        long now = System.currentTimeMillis();
                        while (!autoRestartAt.isEmpty() && now - autoRestartAt.peekFirst() > 10 * 60_000L) {
                            autoRestartAt.removeFirst();
                        }
                        if (autoRestartAt.size() < 2) {
                            autoRestartAt.addLast(now);
                            canAutoRecover = true;
                            appendReport("  ↻ 检测到 dsh 异常退出，3 秒后自动恢复（10 分钟内第 "
                                    + autoRestartAt.size() + "/2 次）\n");
                            updateNotification("DSH 异常退出，正在自动恢复…");
                            Thread.sleep(3000L);
                        }
                    }
                    if (!startedOnce || sManualStartPending || canAutoRecover) {
                        sManualStartPending = false;
                        startedOnce = true;
                        stoppedNotified = false;
                        startDsh();
                    } else if (!stoppedNotified) {
                        stoppedNotified = true;
                        setState("已停止（10 分钟内连续异常，等待手动重启）");
                        updateNotification("DSH 多次异常退出，请查看 crash-last.log 并手动重启");
                        appendReport("\n⏸ dsh 10 分钟内已连续异常退出超过 2 次，为防死循环已暂停自动恢复；"
                                + "详细遗言见 " + Env.SHARED_DIR + "/crash-last.log\n");
                    }
                }
                if (++ticks % 60 == 0) {
                    new Thread(() -> {
                        try { AppUpdate.notifyIfNewer(DshService.this); } catch (Throwable ignore) { }
                    }, "app-update-check").start();
                }
                Thread.sleep(2000);
            } catch (InterruptedException ie) {
                return;
            } catch (Throwable t) {
                Log.e(TAG, "supervise error", t);
                setState("异常: " + t.getMessage());
                try { Thread.sleep(3000); } catch (InterruptedException ie) { return; }
            }
        }
    }

    /**
     * 处理"用户改了设置"导致的重启请求。
     *
     * 为什么必须是独立线程：startDsh() 内部会**阻塞读取 dsh 的输出流**直到进程结束，
     * 所以 supervise() 在 dsh 运行期间根本回不到循环顶部去检查重启标记。
     * （这是实际踩过的坑：改完 API Key 点保存，界面显示"正在重启"但容器纹丝不动。）
     *
     * 这里主动杀掉进程，读取线程随之 EOF、startDsh() 返回，
     * supervise() 就会用新的 API Key 重新拉起容器。
     */
    private void watchRestart() {
        while (keepRunning) {
            try {
                if (sRestartRequested) {
                    sRestartRequested = false;
                    Log.i(TAG, "收到重启请求，杀掉当前 dsh 进程");
                    setState("正在重启…");
                    updateNotification("正在按新设置重启…");
                    Process p = sProcess;
                    /*
                     * sUrl 必须在 destroy **之前**清掉。
                     * 否则会和 supervise() 里刚起来的 dsh 抢时序：
                     * 新进程已经打印了 URL、sUrl 刚被赋值，这里再清一次就把它抹掉了，
                     * 而 dsh 只在启动时打印一次 URL —— 结果是 awaitUrl 永远等不到。
                     */
                    sUrl = null;
                    if (p != null) {
                        p.destroy();
                        Thread.sleep(800);
                        /*
                         * 只有**确实杀过进程**才去扫残留。
                         * 如果 p 为 null（本来就没进程在跑，例如首次初始化的重启请求），
                         * 这里扫 /proc 会把 supervise() 刚拉起来的 dsh 一起杀掉 ——
                         * 表现就是无限重启。
                         * 启动前的清理已经在 startDsh() 里做过，这里是多余的。
                         */
                        int n = Env.killStaleDsh(Env.base(this));
                        Log.i(TAG, "清理残留进程: " + n + " 个");
                    }
                }
                Thread.sleep(1000);
            } catch (InterruptedException ie) {
                return;
            } catch (Throwable t) {
                Log.e(TAG, "watchRestart error", t);
            }
        }
    }

    static final String USER_EXTENSIONS = "local_startup_extensions";

    // 只接受私有目录内的普通文件。值是字面量，不 source 文件，不把内容写入日志。
    static void appendUserEnv(File base, java.util.List<String> env) {
        File file = new File(base, "rootfs/root/.dsh/.env.user");
        if (!file.isFile() || file.length() > 65536) return;
        try {
            if (!file.getCanonicalFile().equals(file.getAbsoluteFile())) return;
            java.util.Set<String> keys = new java.util.HashSet<>();
            for (String kv : env) {
                int eq = kv.indexOf('=');
                if (eq > 0) keys.add(kv.substring(0, eq));
            }
            for (String line : Env.readFileText(file).split("\\r?\\n")) {
                int eq = line.indexOf('=');
                if (eq <= 0 || line.indexOf('\0') >= 0) continue;
                String name = line.substring(0, eq).trim();
                if (!name.matches("[A-Za-z_][A-Za-z0-9_]*") || !keys.add(name)
                        || name.matches("TDSH_.*|DSH_.*|LD_.*|UV_.*|NODE_OPTIONS|NODE_PATH|HOME|PATH|SHELL|BASH_ENV|ENV|DEEPSEEK_API_KEY")) continue;
                env.add(name + "=" + line.substring(eq + 1).trim());
            }
        } catch (java.io.IOException ignored) { }
    }

    private void startDsh() {
        try {
            sManualStartPending = false;
            try {
                // 提升启动线程优先级，使派生的 proot + node 继承前台调度优先级而非后台小核
                android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_FOREGROUND);
            } catch (Throwable ignore) { }
            File base = Env.base(this);
            if (isUserStopped(this)) {
                appendReport("  · 用户已手动停止 DSH，本次不拉起\n");
                setState("已停止（手动）");
                stopSelf();
                return;
            }
            /*
             * 启动前先收拾两样东西（2026-11-10 用户报告）：
             *   ① 过期的 .lock —— 上次 dsh 被强杀留下的死锁会让 connection 插件永远
             *      激活不了（GitHub #18），重启手机都没用；
             *   ② 膨胀的启动日志 —— 有人堆到 1041 个文件 / 74 MB。
             * 两件都是纯 Java、毫秒级，放在每次拉起之前最稳。
             */
            int locks = Env.cleanStaleLocks(base);
            if (locks > 0) appendReport("  · 清掉过期内核锁 " + locks + " 个\n");
            int logs = Env.rotateDshLogs(base);
            if (logs > 0) appendReport("  · 轮转启动日志，删掉 " + logs + " 个旧文件\n");
            if (!Env.isInstalled(base)) {
                sNeedsProvision = true;
                setState("容器未安装完成");
                updateNotification("容器尚未安装完成，请打开 App 完成初始化");
                Thread.sleep(10000);
                return;
            }
            sNeedsProvision = false;
            /*
             * 先挑一个**没被占用**的端口。3080 很容易撞车，
             * 而端口被占时 dsh 会直接起不来、监督循环无限重启 ——
             * 用户看到的现象和"卡死"完全一样。
             */
            int port = Env.pickFreePort(Env.DSH_PORT, Env.DSH_PORT + 10);
            Env.setPort(port);
            if (port != Env.DSH_PORT) {
                appendReport("  · 默认端口 " + Env.DSH_PORT + " 被占用，改用 " + port + "\n");
                Log.w(TAG, "端口 " + Env.DSH_PORT + " 被占用，改用 " + port);
            } else {
                appendReport("  · 使用端口 127.0.0.1:" + port + "\n");
            }
            setState("正在启动 dsh web…");
            updateNotification("正在启动 DSH…");

            /*
             * 启动计时（2026-10-21，用户报"插件装多了启动特别慢"）。
             *
             * 以前只知道一个总耗时，不知道慢在哪一段 —— 是解包自带插件、
             * 还是容器里 node 加载插件。埋上之后 report.txt 会逐年段写出毫秒数，
             * 用户把日志发过来就能定位，不用再猜。
             */
            final long tBoot = System.currentTimeMillis();

            /*
             * 先把「桌宠」插件摘掉（2026-10-21）：它的显示层已经被删了，
             * 留在容器里只会每 100~200ms 写一次请求文件穿 proot，纯烧电。
             * 幂等：摘干净之后这里每次都返回 null。
             */
            try {
                String petMsg = Env.disablePetPlugin(base);
                if (petMsg != null) {
                    Log.i(TAG, petMsg);
                    appendReport("  · " + petMsg + "\n");
                }
            } catch (Throwable t) {
                Log.w(TAG, "摘桌宠插件异常", t);
            }

            // 先准备好共享存储挂载点与测试文件夹（工作区）
            String ws = Env.ensureStorageMounts(base);
            Log.i(TAG, "工作区: " + Env.WORKSPACE + " · 测试文件夹: " + ws);
            appendReport("  · [启动] 挂载点/工作区 " + (System.currentTimeMillis() - tBoot) + "ms\n");

            // 手机控制：启动回环控制桥（token 目录随后只读绑定进容器），
            // 并把 phone CLI 与 AGENTS.md 装进容器/工作区
            PhoneBridge.start(this);
            String tokenDir = PhoneBridge.tokenDir(this);
            Env.installPhoneTools(this, base);
            Log.i(TAG, "手机控制桥 token 目录: " + tokenDir
                    + " · 白名单 " + PhoneBridge.allowed(this).size() + " 个应用");
            appendReport("  · [启动] 手机控制桥 " + (System.currentTimeMillis() - tBoot) + "ms\n");

            final RuntimeMode targetMode = RuntimeRegistry.selectedMode(this);
            final ContainerRuntime runtime = RuntimeRegistry.get(targetMode);
            final boolean isBareMode = runtime.usesBareHostPaths();
            Services.reconcileAfterRestart(this);

            String libDir = isBareMode ? "" : Env.prepareProot(this, base);
            runtime.prepare(this, base);
            String apiKey = getApiKey(this);
            /*
             * 把 Key 的**形态**记进报告（不含密钥本身）。
             *
             * 为什么要留这一行：用户报"用久了 API 掉了""重装就好了"时，
             * 以前日志里只有一个"已设置/未设置"，根本看不出 Key 是被截断了、
             * 还是带了不可见字符。现在一眼能看长度和掩码，再配上
             * {@link ApiKey#plausible} 的形态警告，同类问题不用再猜。
             */
            appendReport("  · API Key：" + ApiKey.describe(apiKey) + "\n");
            appendReport("  · [启动] 运行模式 " + targetMode.displayName + "（" + targetMode.shortBadge + "）就绪 "
                    + (System.currentTimeMillis() - tBoot) + "ms\n");

            /*
             * 装随 APK 自带的 DSH 插件（phone 工具集）。
             *
             * 放在起 dsh 之前：插件是 bundle，要靠 profile 启动时加载 ——
             * 起完再装的话本次会话看不到那些工具，用户会以为没生效。
             * 幂等（已装过就跳过一次文件读），所以只在首次/升级后跑一次。
             * 失败也不阻断启动：phone CLI 那条路还在，功能不会全丢。
             */
            try {
                String pluginLog = Env.installPhonePlugin(this, base, tokenDir, libDir);
                Log.i(TAG, pluginLog);
                appendReport("  " + pluginLog + "\n");
            } catch (Throwable t) {
                Log.w(TAG, "装自带插件异常", t);
            }
            // pnpm 仅在插件市场/第三方插件安装时用到，放后台异步补齐，不阻塞 dsh 启动路径
            // 关键：裸机直跑模式（自研 / 极速）绝不在后台拉起 PRoot，改用纯 Java 安装纯 JS pnpm 并刷新隔离目录包装
            if (!isBareMode) {
                final File baseRef = base;
                final String tokenRef = tokenDir;
                final String libRef = libDir;
                Thread pnpmThread = new Thread(() -> {
                    try {
                        String pnpmLog = Env.ensurePnpm(baseRef, tokenRef, libRef);
                        Log.i(TAG, pnpmLog);
                    } catch (Throwable t) {
                        Log.w(TAG, "后台补 pnpm 异常", t);
                    }
                }, "dsh-ensure-pnpm");
                pnpmThread.setDaemon(true);
                pnpmThread.start();
            } else {
                final File baseRef = base;
                final ContainerRuntime rtRef = runtime;
                Thread suPnpmThread = new Thread(() -> {
                    try {
                        String pnpmLog = SuRuntime.ensureSuPnpm(DshService.this, baseRef);
                        if (!BuildConfig.IS_SU_EDITION) {
                            try { rtRef.prepare(DshService.this, baseRef); } catch (Throwable ignore) { }
                        }
                        Log.i(TAG, pnpmLog);
                        appendReport("  · [后台] " + pnpmLog + "\n");
                    } catch (Throwable t) {
                        Log.w(TAG, "后台补纯 JS pnpm 异常", t);
                    }
                }, "dsh-su-ensure-pnpm");
                suPnpmThread.setDaemon(true);
                suPnpmThread.start();
            }
            appendReport("  · [启动] 自带插件 " + (System.currentTimeMillis() - tBoot) + "ms\n");

            /*
             * 钩子与探针巡检（0.4.9.20）——**每次拉起 dsh 之前**都跑一遍。
             *
             * 用户报"dsh 老是把初始化问题改出来 / 把容器和工作区的钩子摧毁"。
             * 根因是 DSH 里的 agent 有 danger-full-access，能重写 profile 的
             * package.json、覆盖 AGENTS.md、删插件目录 —— 而旧版只在**首次安装/升级**
             * 时检查一次，之后再也不看，于是断了就是永久断。
             *
             * 这里做的是"启动前先把线接好"：纯 Java 文件操作，不跑 proot、不联网，
             * 实测几十毫秒。坏了就地接回去，用户根本不会遇到"功能消失"。
             */
            // 钩子与探针巡检转后台异步执行（上面已同步完成插件解包与手机工具安装，不阻塞 dsh 拉起）
            try {
                Hooks.ensureAsync(this, "启动后巡检");
            } catch (Throwable t) {
                Log.w(TAG, "钩子异步巡检调度异常", t);
            }

            /*
             * 中转站（自定义提供方）的密钥作为环境变量进容器。
             *
             * 为什么在这里注入而不是写进 settings.yaml：DSH 的 llm-pi-ai 用
             * `apiKeyEnv: ACME_GATEWAY_API_KEY` 这种**凭据引用**，配置文件里不放密钥；
             * 而容器命令是 `env -i`（清空环境），所以必须显式带到命令行上。
             * 好处是密钥始终只在这台手机上（App 私有目录 + 启动参数），
             * 容器里、容器写出来的文件里都搜不到它。
             */
            // 老容器 arm64 apt 源热修补（纯 Java 幂等，把误写的 /ubuntu/ 修正为 /ubuntu-ports/）
            if (!Env.IS_SU) {
                try {
                    if (Region.repairArm64AptSourcesIfNeeded(this, new File(base, "rootfs"))) {
                        appendReport("  · [启动] 已自动修正 arm64 容器 apt 源为 ubuntu-ports\n");
                    }
                } catch (Throwable ignore) { }
            }

            java.util.List<String> relayEnv = new java.util.ArrayList<>(Providers.envPairs(this));
            if (!relayEnv.isEmpty()) {
                appendReport("  中转站密钥注入 " + relayEnv.size() + " 个（"
                        + Providers.load(this).size() + " 个自定义提供方）\n");
            }
            if (getSharedPreferences(PREFS, MODE_PRIVATE).getBoolean(USER_EXTENSIONS, false)) {
                appendUserEnv(base, relayEnv);
                relayEnv.add("TDSH_USER_PRELOAD=1");
            }
            // Node 24 在 proot/Android 上禁用 io_uring 并给 V8 堆设合理上限（合并进 NODE_OPTIONS，绝不覆盖 --require 预加载脚本）
            int heapMb = Math.max(1024, Math.min(3072, defaultMemLimitMb()));
            if (!isBareMode) {
                Env.ensurePreload(this, base);
                NetworkEpochMonitor.syncDnsFromSystem(this, base);
            }

            /*
             * 拉之前先把 dsh/node 的**可执行位**补回来（2026-11-05 线上事故）。
             *
             * 用户日志里反复出现、重启 8 次都一样的：
             *   dsh| /usr/bin/env: '/opt/node-…/bin/dsh': Permission denied
             *   ❌ dsh 进程退出 code=126
             * 内核文件全在（钩子体检 11 项正常、快照能恢复 6 万多个文件），
             * 只是离线包/快照回滚是**纯 Java 解包**，新建文件默认 0644 —— tar 里的 0755
             * 没跟过来。Linux 上 root 执行文件同样要求至少一个执行位。
             * 这里放在**每次拉起之前**：几毫秒、纯 Java、幂等，不依赖界面走没走到那一步。
             */
            try {
                int fixedBits = KernelUpgrade.repairExecBits(this);
                if (fixedBits > 0) appendReport("  · [启动] 补回可执行位 " + fixedBits + " 个\n");
                int hotfixed = KernelUpgrade.applyKnownKernelHotfixes(this);
                if (hotfixed > 0) appendReport("  · [启动] 已应用内核热修补（dsh-system-prompt order）\n");
            } catch (Throwable t) {
                Log.w(TAG, "补可执行位/热修补失败", t);
            }

            // 起新的之前先把可能残留的旧容器进程清掉（否则 3080 端口会被占住）
            int stale = Env.killStaleDsh(base);
            if (stale > 0) Log.i(TAG, "启动前清理残留进程 " + stale + " 个");

            sUrl = null;
            sKeyError = null;          // 上一轮的错误行不能带到这一轮的报告里
            final boolean[] seenLoaderHandoff = new boolean[]{false};
            final String[] loaderProofLine = new String[]{""};
            RuntimeRegistry.reportActiveRuntime(targetMode, false, "启动中");
            if (!ChatGptPlan.prepare(this, relayEnv)) {
                appendReport("  · ChatGPT 套餐未连接。请在「模型与中转站」重新登录或选择模型。\n");
            }
            ProcessBuilder launchPb = runtime.buildDshWebProcess(this, base, apiKey, tokenDir, relayEnv, heapMb);
            Process p = launchPb.start();
            sProcess = p;
            Log.i(TAG, "dsh 进程已启动, mode=" + targetMode.id + ", apiKey=" + (apiKey.isEmpty() ? "未设置" : "已设置"));
            appendReport("  · [启动] 拉起 dsh 进程（" + targetMode.displayName + "） " + (System.currentTimeMillis() - tBoot)
                    + "ms（之后是容器里 node 加载插件的时间）\n");
            updateNotification(apiKey.isEmpty()
                    ? "运行中（未设置 API Key）"
                    : "运行中（已设置 API Key）");

            // 持续读取输出：解析带 token 的 URL，同时**保留最近若干行**用于诊断
            try (BufferedReader br = new BufferedReader(
                    new InputStreamReader(p.getInputStream(), StandardCharsets.UTF_8))) {
                String line;
                int n = 0;
                while ((line = br.readLine()) != null) {
                    n++;
                    if (sKeyError == null && looksLikeKeyError(line)) {
                        sKeyError = line.trim();
                        appendReport("    dsh! " + sKeyError + "\n");
                    }
                    synchronized (sRecent) {
                        sRecent.addLast(line);
                        sLastLineAt = System.currentTimeMillis();
                        while (sRecent.size() > RECENT_MAX) sRecent.removeFirst();
                    }
                    // 头几行 + 任何像报错的行都写进报告
                    if (n <= 30 || looksLikeError(line)) {
                        appendReport("    dsh| " + line + "\n");
                    }
                    /*
                     * 容器"烂掉"的信号（2026-11-07 用户报告，proot 崩溃诊断）。
                     *
                     * 现场：proot 跑了 2~3 分钟后，容器里**所有 fork 都返回 ENOSYS**
                     * （`sleep: write error: Function not implemented`、
                     *   `orphan-watchdog.sh: fork: Function not implemented`），
                     * 但 proot 本体还活着 —— 于是 App 以为一切正常，用户那边每点一下
                     * 都是"命令执行失败"，直到某次彻底崩掉才自动重启。
                     *
                     * 这种状态重启 dsh 没用（进程还在、功能已死），必须把 proot 一起换掉；
                     * 杀进程后 startDsh() 的读循环会 EOF，supervise() 自动重拉一个新容器。
                     * 阈值故意留宽（2 分钟 5 条）：单条可能只是某条命令自己的报错。
                     */
                    if (line.contains("Function not implemented") || line.contains("ENOSYS")) {
                        noteContainerBreak();
                    }
                    if (!seenLoaderHandoff[0] && line.contains("[tdsh-loader] handoff")) {
                        seenLoaderHandoff[0] = true;
                        loaderProofLine[0] = line.trim();
                        RuntimeRegistry.reportActiveRuntime(targetMode, true, loaderProofLine[0]);
                        appendReport("  · [自研加载器实证] " + loaderProofLine[0] + "\n");
                    }
                    if (sUrl == null) {
                        /*
                         * 只认 DSH **自己**的地址 —— 见 {@link UrlPick} 的类注释。
                         *
                         * 【真实事故】装了第三方插件（billion-context）之后，那个插件
                         * 在自己的端口上起了个面板服务，并把地址打进了 dsh 的输出；
                         * 旧逻辑"抓第一个 127.0.0.1 地址"于是抓到插件那个端口，
                         * 整个界面被加载成插件的网页 —— 用户看到的就是"点开网页退不出去"。
                         *
                         * 现在要求地址带鉴权 token（DSH 的形态），插件/本地代理的
                         * 裸端口一律不认；另外顺手把"看到的外来回环地址"记进报告，
                         * 下次再有这种事，日志里直接能看出来。
                         */
                        String foreign = UrlPick.pickForeignLoopback(line);
                        if (foreign != null && foreignReported.add(foreign)) {
                            appendReport("  · 输出里还有别的本地服务（不是 DSH，已忽略）："
                                    + foreign + "\n");
                            Log.i(TAG, "忽略非 DSH 的本机地址: " + foreign);
                        }
                        String picked = UrlPick.pickDshUrl(line);
                        if (picked != null) {
                            sUrl = picked;
                            RuntimeRegistry.reportActiveRuntime(targetMode, seenLoaderHandoff[0], loaderProofLine[0]);
                            RuntimeRegistry.markLastGoodMode(this, targetMode);
                            synchronized (URL_LOCK) {
                                URL_LOCK.notifyAll();
                            }
                            setState("运行中 · " + hostPortOf(sUrl));
                            Log.i(TAG, "就绪: " + sUrl);
                            appendReport("  dsh 就绪: " + sUrl + "\n");
                            /*
                             * 以下非关键后台任务延后执行，避免在 WebView 首次拉取页面 JS 的关键窗口
                             * 与 node / WebView 争抢 CPU 与磁盘 IO。
                             */
                            final String readyUrl = sUrl;
                            Thread postBoot = new Thread(() -> {
                                try {
                                    if (Env.IS_SU && !sSuPostBootPluginFixDone) {
                                        java.util.List<String> curBundles = Env.profileBundles(DshService.this);
                                        java.util.List<String> offBundles = Env.disabledBundles(DshService.this);
                                        boolean missingBundled = false;
                                        for (String[] spec : Env.bundledPlugins()) {
                                            if (offBundles.contains(spec[1])) continue;
                                            if (!curBundles.contains(spec[1])) {
                                                missingBundled = true;
                                                break;
                                            }
                                        }
                                        if (missingBundled) {
                                            sSuPostBootPluginFixDone = true;
                                            String fixLog = Env.installPhonePlugin(DshService.this, base, tokenDir, libDir);
                                            Log.i(TAG, "就绪后补装随包插件并重启: " + fixLog);
                                            appendReport("  · [兜底] 检测到随包插件未注册，已补装并触发一次重启：" + fixLog + "\n");
                                            requestRestart();
                                            return;
                                        }
                                    }
                                    appendReport("  · 模型路由：" + Env.modelRoutes(DshService.this) + "\n");
                                    Services.startEnabled(DshService.this);
                                    Services.startWatchdog(DshService.this);
                                    Thread.sleep(8_000L);
                                    if (!keepRunning || !readyUrl.equals(sUrl)) return;
                                    Healthy.snapshotAsync(DshService.this);
                                    Thread.sleep(4_000L);
                                    if (!keepRunning || !readyUrl.equals(sUrl)) return;
                                    String cur = KernelUpgrade.installedVersion(DshService.this);
                                    String up = KernelUpgrade.availableUpdate(DshService.this);
                                    if (up != null) {
                                        appendReport("  ⬆ 内核有新版本：现在 " + cur
                                                + "，npm 上最新 " + up
                                                + " —— 设置 →「内核升级（本机）」可一键换过去\n");
                                        KernelUpgrade.notifyUpdate(DshService.this, up);
                                    } else if (cur != null) {
                                        appendReport("  内核已是最新（" + cur + "）\n");
                                    }
                                } catch (InterruptedException ignore) {
                                } catch (Throwable t) {
                                    Log.w(TAG, "就绪后后台任务异常", t);
                                }
                            }, "dsh-post-boot");
                            postBoot.setDaemon(true);
                            postBoot.start();
                        }
                    }
                }
            }
            int code = p.waitFor();
            Log.w(TAG, "dsh 进程退出, code=" + code);
            String recentSnap = getRecentOutput();
            appendReport("  ❌ dsh 进程退出 code=" + code + "\n" + recentSnap);
            if (!isUserStopped(this) && !sRestartRequested) {
                writeCrashBlackbox(code, recentSnap);
            }
            setState("进程已退出 (" + code + ")");
            updateNotification("DSH 已退出 (code=" + code + ")");
        } catch (Throwable t) {
            Log.e(TAG, "startDsh failed", t);
            setState("启动失败: " + t.getClass().getSimpleName() + " " + t.getMessage());
            updateNotification("DSH 启动失败，详见 App 内日志");
        } finally {
            ChatGptBridge.stop();
        }
    }

    /** 进程非预期退出时写一份脱敏遗言到共享存储（crash-last.log），方便定位夜间崩溃原因。 */
    private void writeCrashBlackbox(int exitCode, String recentOutput) {
        try {
            File dir = new File(Env.SHARED_DIR);
            if (!dir.exists()) //noinspection ResultOfMethodCallIgnored
                dir.mkdirs();
            String ts = new java.text.SimpleDateFormat("yyyy-MM-dd HH:mm:ss", java.util.Locale.ROOT)
                    .format(new java.util.Date());
            StringBuilder sb = new StringBuilder();
            sb.append("== Tdsh 进程异常退出黑匣子 ==\n");
            sb.append("时间: ").append(ts).append('\n');
            sb.append("版本: ").append(BuildConfig.VERSION_NAME)
              .append(" (code=").append(BuildConfig.VERSION_CODE)
              .append(", su=").append(Env.IS_SU).append(")\n");
            sb.append("退出码: ").append(exitCode)
              .append(exitCode == 137 ? " (SIGKILL / 疑似 OOM 或系统 LMKD 强杀)"
                      : exitCode == 139 ? " (SIGSEGV)"
                      : exitCode == 134 ? " (SIGABRT)"
                      : exitCode == 143 ? " (SIGTERM)" : "").append('\n');
            sb.append("最后采样 RSS: ").append(sLastRssMb).append(" MB\n");
            sb.append("Node 目录: ").append(NodeInfo.NODE_DIR).append('\n');
            sb.append("省电模式: ").append(HighFps.isPowerSave(this)).append('\n');
            sb.append("\n-- 末尾输出（已脱敏） --\n");
            sb.append(recentOutput == null ? "(无输出)\n" : recentOutput);
            String masked = Perf.mask(sb.toString());
            try (java.io.FileOutputStream fos = new java.io.FileOutputStream(
                    new File(dir, "crash-last.log"), false)) {
                fos.write(masked.getBytes(StandardCharsets.UTF_8));
            }
        } catch (Throwable ignore) { }
    }

    private void setState(String s) { sState = s; }

    // ── 通知 ──────────────────────────────────────────────────
    private void createChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            NotificationManager nm = getSystemService(NotificationManager.class);
            if (nm != null && nm.getNotificationChannel(CH_ID) == null) {
                NotificationChannel ch = new NotificationChannel(
                        CH_ID, "DSH 运行状态", NotificationManager.IMPORTANCE_LOW);
                ch.setDescription("保持 DSH 容器在后台运行");
                ch.setShowBadge(false);
                nm.createNotificationChannel(ch);
            }
        }
    }

    /**
     * 通知右侧的大图 = 当前配色的桌面图标。
     *
     * <p>用 {@link android.graphics.drawable.Icon} 而不是 BitmapFactory：
     * v26+ 的桌面图标是**自适应图标 XML**，BitmapFactory 解不出来（返回 null），
     * 用 Icon 才能正确渲染。
     */
    private android.graphics.drawable.Icon largeIcon() {
        try {
            int res = IconSwitcher.iconRes(this);
            if (res == 0) return null;
            return android.graphics.drawable.Icon.createWithResource(this, res);
        } catch (Throwable t) {
            return null;
        }
    }

    @SuppressWarnings("deprecation")
    private Notification buildNotification(String text) {
        /*
         * 点通知栏「正在运行」要回到**原来那个** MainActivity，不能开新的。
         *
         * 2026-10-15（GitHub issue #3）：原来这里只给了 MainActivity.class、没带任何
         * ACTIVITY 标志，配上 manifest 里也没有 launchMode → 每次点通知都新建一个实例，
         * 新实例的 WebView 全新加载、显示空白会话页，用户以为会话被清空。
         *
         * 现在：manifest 已改成 singleTask（保证只有一份）；这里再补
         * CLEAR_TOP + SINGLE_TOP 双保险 —— 即使有人把 manifest 改回去，
         * 点通知也只会把已有实例提前，不会叠出第二个。
         */
        Intent open = new Intent(this, MainActivity.class);
        open.addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        PendingIntent pi = PendingIntent.getActivity(
                this, 0, open,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        /*
         * 通知上的快捷动作（用户要求"在其他软件时也能用 DSH"）：
         * 常驻通知是 App 在后台时**唯一**一直可见的入口，
         * 把「悬浮球」放这里，就不用先切回 App 再点。
         *
         * 用广播而不是 getService()：悬浮球现在**不是 Service 了**（改成由这个
         * 已经在跑的前台服务直接持有窗口 —— 见 BallWindow 类注释里那段
         * "在后台 startForegroundService 会被系统拒"的踩坑记录）。
         */
        PendingIntent overlay = PendingIntent.getBroadcast(this, 2,
                new Intent(ACTION_BALL_TOGGLE).setPackage(getPackageName()),
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        Notification.Builder b = (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O)
                ? new Notification.Builder(this, CH_ID)
                : new Notification.Builder(this);
        return b.setContentTitle("Tdsh")
                .setContentText(text)
                /*
                 * 通知图标跟随用户在「桌面图标」里选的那套配色：
                 *   setSmallIcon 用小图标（系统会按强调色着色）
                 *   setColor     决定强调色 —— 小图标和应用名都会被它染色
                 *   setLargeIcon 右侧那张大图，直接用该配色的桌面图标
                 */
                .setSmallIcon(android.R.drawable.stat_notify_sync)
                .setColor(IconSwitcher.accentColor(this))
                /*
                 * 大图 = 当前配色的桌面图标。
                 * 光靠 setColor 只能给小图标和标题染色，用户看不到"图"本身变了；
                 * 加上 largeIcon 之后，通知右侧那张方图就是桌面图标那张 ——
                 * 这才叫"通知栏里的图片也跟着换"。
                 */
                .setLargeIcon(largeIcon())
                .setContentIntent(pi)
                .addAction(new Notification.Action.Builder(
                        android.R.drawable.ic_menu_view, "悬浮窗", overlay).build())
                .setOngoing(true)
                .build();
    }

    /**
     * 用户把 App 从最近任务里划掉时**不跟着死**（用户要求"后台更稳定"）。
     *
     * <p>默认行为是：任务被移除 → 服务被杀。对 DSH 这种"后台常驻跑容器"的定位
     * 明显不合适 —— 用户划掉卡片只是"不想看界面"，不是"把容器关掉"。
     * 这里配合清单里的 {@code android:stopWithTask="false"}，
     * 让进程与容器继续活着，回到 App 时界面直接接上。
     *
     * <p>注意：这**不是**黑科技保活。用户在系统设置里"强行停止"之后，
     * 任何合规手段都无法自动复活 —— 那种需求本项目不做
     * （1px Activity / 静音音频 / 双进程互拉 一类都是要被系统打死的）。
     */
    @Override
    public void onTaskRemoved(Intent rootIntent) {
        super.onTaskRemoved(rootIntent);
        Log.i(TAG, "任务被移除，但服务继续运行（容器不受影响）");
        appendReport("  · 用户把 App 从最近任务划掉 —— 容器继续在后台运行\n");
    }

    private void updateNotification(String text) {
        try {
            NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
            if (nm != null) nm.notify(NOTIF_ID, buildNotification(text));
        } catch (Throwable t) {
            Log.w(TAG, "updateNotification failed", t);
        }
    }
}
