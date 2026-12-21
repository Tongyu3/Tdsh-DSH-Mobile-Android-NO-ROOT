package com.dshmobile.probe;

import android.content.Context;
import android.util.Log;

import java.io.File;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * 按需 Linux 开发执行端管理器（主进程直跑 + 开发环境按需启动）。
 *
 * <h3>设计原则</h3>
 * <ul>
 *   <li>普通聊天期间 Ubuntu / PRoot 进程数为 <b>0</b>；</li>
 *   <li>仅在首次开发调用时通过可信父子进程专用 stdio 管道拉起
 *       {@code daemon.js serve --stdio}（协议走 stdout，诊断独立走 stderr，绝不合并）；</li>
 *   <li>开发进程环境严格脱敏：<b>不继承</b> {@code DEEPSEEK_API_KEY}、手机桥 token 或无关宿主私有凭据；</li>
 *   <li>连续任务复用单进程，空闲超时自动回收；</li>
 *   <li>若任务执行中开发端失联或进程退出，标记为 {@link TaskState#UNKNOWN}（结果未知），
 *       严禁自动重放有副作用的编译/安装/写文件命令。</li>
 * </ul>
 */
public final class DevExecHostManager {

    private static final String TAG = "TDSH_DEV_HOST";
    public static final String DEV_HOST_HANDLE = "tdsh-ubuntu-dev";
    public static final long DEFAULT_IDLE_RELEASE_MS = 180_000L;

    public enum TaskState {
        PENDING, RUNNING, SUCCEEDED, FAILED, CANCELLED, TIMED_OUT, UNKNOWN
    }

    public static final class DevTaskStatus {
        public final String taskId;
        public final String summary;
        public final boolean hasSideEffects;
        public volatile TaskState state;
        public volatile int exitCode = -1;
        public volatile long startedAt;
        public volatile long endedAt;
        public volatile String errorSummary = "";

        public DevTaskStatus(String taskId, String summary, boolean hasSideEffects) {
            this.taskId = taskId;
            this.summary = summary;
            this.hasSideEffects = hasSideEffects;
            this.state = TaskState.RUNNING;
            this.startedAt = System.currentTimeMillis();
        }
    }

    private static final Map<String, DevTaskStatus> TASKS = new ConcurrentHashMap<>();
    private static final AtomicInteger SEQ = new AtomicInteger(0);
    private static volatile Process sDaemonProc = null;
    private static volatile long sLastUsedAt = 0L;

    private DevExecHostManager() { }

    /** Ubuntu 完整开发容器是否已就绪（只读探测，绝不拉起任何进程）。 */
    public static boolean isUbuntuDevAvailable(File base) {
        if (base == null) return false;
        File rf = new File(base, "rootfs");
        return (new File(rf, "usr/bin/bash").isFile() && !new File(rf, ".su-glibc-ready").isFile())
                && new File(rf, "opt/" + Env.NODE_DIR + "/bin/node").isFile();
    }

    /** 定位容器内同版本 DSH 的 {@code dsh-exec-host/lib/daemon.js}（guest 路径）。 */
    public static String daemonGuestPath(File base) {
        String rel = "/opt/" + Env.NODE_DIR
                + "/lib/node_modules/@deepseek-ai/dsh-exec-host/lib/daemon.js";
        File hostFile = new File(base, "rootfs" + rel);
        if (hostFile.isFile()) return rel;
        String nested = "/opt/" + Env.NODE_DIR
                + "/lib/node_modules/@deepseek-ai/dsh/node_modules/@deepseek-ai/dsh-exec-host/lib/daemon.js";
        if (new File(base, "rootfs" + nested).isFile()) return nested;
        return null;
    }

    /**
     * 构造按需 PRoot + Ubuntu {@code daemon.js serve --stdio} 进程。
     *
     * <p>关键安全与协议保证：
     * <ul>
     *   <li>{@code pb.redirectErrorStream(false)}：stdout 仅承载 v8 二进制帧协议，stderr 独立记录诊断；</li>
     *   <li>使用最小化环境（{@code env -i}），严禁传入 {@code DEEPSEEK_API_KEY}、中转站密钥或 {@code DSH_PHONE_TOKEN_FILE}；</li>
     *   <li>工作区同时映射应用私有构建工作区 {@code /dev-workspace} 与已授权共享目录 {@code /sdcard}，确保对话端与开发端看到同一份项目内容。</li>
     * </ul>
     */
    public static ProcessBuilder buildOnDemandDevDaemon(Context ctx, File base) throws Exception {
        if (!isUbuntuDevAvailable(base)) {
            throw new IllegalStateException("未安装 Ubuntu 开发容器，无法启动按需开发执行端");
        }
        String daemonGuest = daemonGuestPath(base);
        if (daemonGuest == null) {
            throw new IllegalStateException("容器内未找到 @deepseek-ai/dsh-exec-host/lib/daemon.js");
        }
        String libDir = Env.prepareProot(ctx, base);
        File privWs = new File(base, "dev-workspace");
        ExpressSuRuntime.mkdirs(privWs);

        List<String> cmd = new ArrayList<>();
        cmd.add(new File(base, "proot").getAbsolutePath());
        cmd.add("-r"); cmd.add(new File(base, "rootfs").getAbsolutePath());
        cmd.add("-0");
        cmd.add("-w"); cmd.add("/dev-workspace");
        cmd.add("--link2symlink");
        cmd.add("--kill-on-exit");
        cmd.add("-b"); cmd.add("/dev");
        cmd.add("-b"); cmd.add("/proc");
        cmd.add("-b"); cmd.add("/sys");
        cmd.add("-b"); cmd.add(privWs.getAbsolutePath() + ":/dev-workspace");
        File sdWs = new File(Env.SDCARD_HOST, Env.TEST_DIR_NAME);
        if (sdWs.isDirectory()) {
            cmd.add("-b"); cmd.add(Env.SDCARD_HOST + ":" + Env.SDCARD_GUEST);
            cmd.add("-b"); cmd.add(Env.SDCARD_HOST + ":" + Env.SDCARD_HOST);
        }
        // 严禁绑定 /run/dsh-phone 与 /app-data，严禁传入任何 API Key！
        cmd.add("/usr/bin/env"); cmd.add("-i");
        cmd.add("HOME=/root");
        cmd.add("LANG=C.UTF-8");
        cmd.add("TERM=xterm-256color");
        cmd.add("UV_USE_IO_URING=0");
        cmd.add("NO_UPDATE_NOTIFIER=1");
        cmd.add("TDSH_DEV_DAEMON=1");
        cmd.add("PATH=/opt/" + Env.NODE_DIR + "/bin:/usr/local/sbin:/usr/local/bin:/usr/sbin:/usr/bin:/sbin:/bin");
        cmd.add("/opt/" + Env.NODE_DIR + "/bin/node");
        cmd.add(daemonGuest);
        cmd.add("serve");
        cmd.add("--stdio");

        ProcessBuilder pb = new ProcessBuilder(cmd);
        // 关键：协议 stdout 与诊断 stderr 严格分流！
        pb.redirectErrorStream(false);
        pb.environment().put("LD_LIBRARY_PATH", libDir);
        pb.environment().put("PROOT_TMP_DIR", new File(base, "tmp").getAbsolutePath());
        pb.environment().put("PROOT_LOADER", new File(base, "libexec/loader").getAbsolutePath());
        File l32 = new File(base, "libexec/loader32");
        if (l32.exists()) pb.environment().put("PROOT_LOADER_32", l32.getAbsolutePath());
        return pb;
    }

    public static String registerTask(String summary, boolean hasSideEffects) {
        String id = "dev-" + SEQ.incrementAndGet() + "-" + System.currentTimeMillis();
        TASKS.put(id, new DevTaskStatus(id, summary, hasSideEffects));
        sLastUsedAt = System.currentTimeMillis();
        return id;
    }

    public static void finishTask(String id, TaskState state, int exitCode, String err) {
        DevTaskStatus st = TASKS.get(id);
        if (st == null) return;
        st.state = state;
        st.exitCode = exitCode;
        st.errorSummary = err == null ? "" : err;
        st.endedAt = System.currentTimeMillis();
        sLastUsedAt = st.endedAt;
    }

    /** 开发端异常断开时，将全部在途任务标记为 UNKNOWN（严禁自动重放）。 */
    public static void onDaemonDisconnected(String reason) {
        long now = System.currentTimeMillis();
        for (DevTaskStatus st : TASKS.values()) {
            if (st.state == TaskState.RUNNING) {
                st.state = TaskState.UNKNOWN;
                st.errorSummary = "开发端失联（结果未知，未自动重放）：" + (reason == null ? "" : reason);
                st.endedAt = now;
            }
        }
    }

    public static int activeTaskCount() {
        int n = 0;
        for (DevTaskStatus st : TASKS.values()) {
            if (st.state == TaskState.RUNNING) n++;
        }
        return n;
    }

    public static List<DevTaskStatus> recentTasks() {
        return Collections.unmodifiableList(new ArrayList<>(TASKS.values()));
    }

    public static boolean isDaemonAlive() {
        Process p = sDaemonProc;
        if (p == null) return false;
        try {
            p.exitValue();
            return false;
        } catch (IllegalThreadStateException alive) {
            return true;
        }
    }

    public static synchronized int stopAllDevDaemons(File base) {
        int killed = 0;
        Process p = sDaemonProc;
        sDaemonProc = null;
        if (p != null) {
            try { p.destroy(); killed++; } catch (Throwable ignore) { }
            onDaemonDisconnected("手动停止或切换容器");
        }
        killed += ExpressSuRuntime.killByMarker("dsh-exec-host/lib/daemon.js");
        Log.i(TAG, "已释放按需开发执行端进程：" + killed + " 个");
        return killed;
    }

    public static String statusSummary(File base) {
        if (!isUbuntuDevAvailable(base)) {
            return "未安装 Ubuntu 开发容器（普通对话不受影响）";
        }
        boolean alive = isDaemonAlive();
        int running = activeTaskCount();
        if (!alive) {
            return "已就绪 · 待命（当前 Ubuntu/PRoot 进程数 = 0，首次开发调用按需拉起）";
        }
        long idleSec = sLastUsedAt > 0 ? Math.max(0L, (System.currentTimeMillis() - sLastUsedAt) / 1000L) : 0L;
        return "运行中（活跃任务 " + running + " 个 · 空闲 " + idleSec + "s）";
    }
}
