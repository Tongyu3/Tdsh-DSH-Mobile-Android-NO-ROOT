package com.dshmobile.probe;

import android.content.Context;
import android.system.Os;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;

/**
 * 容器运行环境：proot / 依赖库 / loader / dsh 启动命令的统一出口。
 *
 * 由 MainActivity（首次安装与自检）和 DshService（常驻保活）共用，
 * 避免同一套路径逻辑写两遍而漂移。
 *
 * 关于 proot 的三个必须项（都是实测踩出来的）：
 *  1. LD_LIBRARY_PATH  → proot 依赖 libtalloc.so.2 / libandroid-shmem.so
 *  2. PROOT_TMP_DIR    → 必须存在且路径里不能有 ".."
 *  3. PROOT_LOADER     → Termux 的 proot 把 loader 路径硬编码成自己的目录，
 *                        不覆盖就无法加载"解释器在 guest 内"的动态链接程序
 */
public final class Env {

    /**
     * Node 的安装目录名（解压在容器 /opt 下）。
     *
     * <p>真源在 {@link NodeInfo} —— 那边**不依赖 Android**，所以纯逻辑类
     * （{@code ProcCleanup}）可以引用它而不把 Android 拖进离线自检。
     * 这里保留一个同名别名，是免得改所有既有引用点。
     */
    public static final String NODE_DIR = NodeInfo.NODE_DIR;
    /** 是否为独立测试版 Tdsh—su（直跑精简 glibc，免 Ubuntu / 免 proot）。 */
    public static final boolean IS_SU = BuildConfig.IS_SU_EDITION;
    /** 共享存储辅助目录（主版 /sdcard/.dsh-phone，Tdsh—su /sdcard/.dsh-su，完全隔离）。 */
    public static final String SHARED_DIR = "/sdcard/" + BuildConfig.SHARED_DIR_NAME;
    /** dsh web 的监听端口（回环，主版 3080，Tdsh—su 3088）。 */
    public static final int DSH_PORT = BuildConfig.DEFAULT_DSH_PORT;

    /**
     * 实际使用的端口。默认 {@link #DSH_PORT}，但**被别的进程占用时会自动往后找一个**。
     *
     * 为什么需要：`dsh --port 3080` 在端口被占时起不来（EADDRINUSE），
     * 而我们的监督循环会不停地重启、永远拿不到 URL ——
     * 用户看到的就是"初始化失败 / 一直起不来"，且现象和别的原因长得一样。
     * 3080 是个很容易撞车的端口，所以这里先自己探一遍。
     */
    private static volatile int sPort = DSH_PORT;

    public static int port() { return sPort; }

    public static void setPort(int p) { sPort = p; }

    /** 从 from 开始找一个**能绑定**的回环端口；全被占就返回 from（让 dsh 自己报错）。 */
    public static int pickFreePort(int from, int to) {
        for (int p = from; p <= to; p++) {
            java.net.ServerSocket ss = null;
            try {
                ss = new java.net.ServerSocket(p, 1,
                        java.net.InetAddress.getByName("127.0.0.1"));
                return p;
            } catch (Throwable ignore) {
                // 该端口被占用，试下一个
            } finally {
                try { if (ss != null) ss.close(); } catch (Throwable ignore) { }
            }
        }
        return from;
    }

    /** 手机共享存储在宿主机上的真实路径。 */
    public static final String SDCARD_HOST = "/storage/emulated/0";
    /** 共享存储挂进容器后使用的路径（和安卓习惯一致）。 */
    public static final String SDCARD_GUEST = "/sdcard";
    /**
     * 用户要求的测试文件夹名。
     * 必须声明在 WORKSPACE 之前 —— Java 静态字段按声明顺序初始化，
     * 反过来的话 WORKSPACE 会拼出 "/sdcard/null"。
     */
    public static final String TEST_DIR_NAME = "dsh";
    /**
     * 默认工作区 = 手机共享存储里的 dsh 文件夹（用户指定的测试工作区）。
     *
     * 注意：因为容器跑在 DSH_PERMISSION_MODE=danger-full-access 下，
     * 工作区只是"项目目录"语义，并不会限制文件访问范围 ——
     * agent 依然可以按绝对路径访问整个 /sdcard。
     * 若想让工作区变成整个共享存储，把这里改成 SDCARD_GUEST 即可。
     */
    public static final String WORKSPACE = SDCARD_GUEST + "/" + TEST_DIR_NAME;

    /**
     * App 私有目录挂进容器后的路径（用户要求："能让 dsh 访问软件私有目录"）。
     *
     * <h3>为什么要这么做，以及为什么不用 Shizuku</h3>
     * 容器里访问不到 {@code /data/data/com.dshmobile.probe/} —— **不是权限问题，
     * 是 proot 没有挂载它**。PRoot 官方语义：未绑定的宿主路径在 guest 里根本不存在
     * （典型表现是 "No such file or directory"，而不是 EACCES）。
     *
     * <p>所以解法就是这里一行 {@code -b}，**零提权**：进程的真实 uid 就是 App 自己、
     * SELinux 上下文也是它自己的，访问自己的 filesDir 内核本来就允许；
     * proot 的 {@code -0} 只是伪装身份，不做提权。
     *
     * <p>反过来，**用 Shizuku（uid 2000）去读私有目录是做不到的**：
     * DAC（/data/data/&lt;pkg&gt; 是 0700，且 /data/data 不让 shell 穿越）加上
     * SELinux 的 per-app MLS category（{@code app_data_file} 带只有该 App 才持有的
     * category，shell 域不持有 → allow 规则在 MLS 层根本不匹配）。
     * 所以 {@code chmod 0771} 没用，而"为了给 shell 开洞把私有目录变全局可读"
     * 本身就是错的 —— 那会连 API Key、容器 rootfs、会话日志一起暴露。
     *
     * <p>刻意**不绑整个 /data**：DSH 跑在 danger-full-access 下，
     * 绑整个 /data 只会给它一堆"看着在、打不开"的路径（别的应用的私有目录），
     * 白烧 token 又没有任何用处。
     */
    public static final String APPDATA_GUEST = "/app-data";

    /** 手机控制 CLI 在容器里的安装位置。 */
    public static final String PHONE_CLI_PATH = "/usr/local/bin/phone";
    /** token 目录在容器里的挂载点（由 App 只读绑定进来）。 */
    public static final String PHONE_RUN_DIR = "/run/dsh-phone";

    private Env() { }

    /** App 沙箱内的容器根目录。 */
    public static File base(Context c) {
        File f = new File(c.getFilesDir(), "probe");
        //noinspection ResultOfMethodCallIgnored
        f.mkdirs();
        /*
         * 老用户容器里只有旧 Node 目录：在这里（每进程一次、毫秒级）补一条
         * opt/<新目录名> -> <旧目录名> 的相对符号链接，让全仓库 40 多处 Env.NODE_DIR 引用
         * 在新 Node 迁完之前继续指到能跑的旧 Node（见 NodeMigrate）。
         */
        NodeMigrate.ensureCompat(f);
        return f;
    }

    public static void copy(File src, File dst) throws Exception {
        try (InputStream in = new FileInputStream(src);
             OutputStream os = new FileOutputStream(dst)) {
            byte[] buf = new byte[65536];
            int n;
            while ((n = in.read(buf)) > 0) os.write(buf, 0, n);
        }
    }

    public static File extractAsset(Context c, String name, File dst) throws Exception {
        File parent = dst.getParentFile();
        if (parent != null) //noinspection ResultOfMethodCallIgnored
            parent.mkdirs();
        try (InputStream in = c.getAssets().open(name);
             OutputStream os = new FileOutputStream(dst)) {
            byte[] buf = new byte[65536];
            int n;
            while ((n = in.read(buf)) > 0) os.write(buf, 0, n);
        }
        Os.chmod(dst.getAbsolutePath(), 0700);
        return dst;
    }

    /**
     * 安全安装一个可执行文件：先写到 <dst>.new，再 rename 覆盖。
     *
     * 为什么不能直接原地写：如果 dst 正在被执行（例如旧的 proot 进程还在跑），
     * Linux 会以 **ETXTBSY (Text file busy)** 拒绝打开它写入。
     * 这个坑实际踩到过——导致"改完 API Key 后容器永远重启不了"。
     * rename 是原子替换，旧 inode 会留给仍在运行的进程，互不影响。
     */
    public static File installAsset(Context c, String name, File dst) throws Exception {
        File parent = dst.getParentFile();
        if (parent != null) //noinspection ResultOfMethodCallIgnored
            parent.mkdirs();
        File tmp = new File(dst.getAbsolutePath() + ".new");
        //noinspection ResultOfMethodCallIgnored
        if (tmp.exists()) tmp.delete();
        try (InputStream in = c.getAssets().open(name);
             OutputStream os = new FileOutputStream(tmp)) {
            byte[] buf = new byte[65536];
            int n;
            while ((n = in.read(buf)) > 0) os.write(buf, 0, n);
        }
        Os.chmod(tmp.getAbsolutePath(), 0700);
        Os.rename(tmp.getAbsolutePath(), dst.getAbsolutePath());
        return dst;
    }

    /**
     * 清理残留的容器进程。
     *
     * proot 用 ptrace 托管子进程：当 proot 被杀掉时，它的 tracee（node/dsh）
     * 会被 detach 并**继续存活**，变成占着 3080 端口的孤儿进程，
     * 导致新的 dsh 起不来。所以重启前主动扫 /proc 清掉。
     * 只动本 App UID 自己的进程。
     */
    public static int killStaleDsh(File base) {
        int killed = 0;
        File proc = new File("/proc");
        File[] entries = proc.listFiles();
        if (entries == null) return 0;
        int myPid = android.os.Process.myPid();
        String rootfsPath = new File(base, "rootfs").getAbsolutePath();
        for (File e : entries) {
            if (!e.isDirectory()) continue;
            int pid;
            try {
                pid = Integer.parseInt(e.getName());
            } catch (NumberFormatException nfe) {
                continue;
            }
            if (pid == myPid) continue;
            String cmd = readSmall(new File(e, "cmdline"));
            if (cmd == null) continue;
            boolean isDsh = (cmd.contains("/bin/dsh") || cmd.contains("@deepseek-ai/dsh"))
                    && cmd.contains("--profile");
            boolean isOurProot = cmd.contains("proot") && cmd.contains(rootfsPath);
            boolean isOurSuLd = IS_SU && cmd.contains("ld-linux-aarch64") && cmd.contains(rootfsPath);
            if (isDsh || isOurProot || isOurSuLd) {
                try {
                    android.os.Process.sendSignal(pid, 9);
                    killed++;
                } catch (Throwable ignore) { }
            }
        }
        return killed;
    }

    /**
     * 清掉容器里**过期的原子写锁**（2026-11-10 用户报告 GitHub #18）。
     *
     * <h3>现场</h3>
     * <pre>
     *   dsh: startup failed: 1 required plugin did not activate
     *   Package: @deepseek-ai/dsh-client-connection
     *   Error: atomic-write: timed out waiting for the writer lock
     *          at /root/.dsh/.credentials.yaml.lock
     * </pre>
     * 上一次 dsh 被强杀（用户上滑清后台 / 系统省电清理）时，锁文件留在磁盘上
     * 而持有它的进程已经没了 —— 这个锁**不会自己过期**，于是之后每次启动都卡在
     * 同一个地方，重启手机也没用（锁在容器里，不随系统重启消失）。
     *
     * <p>策略：只在**没有 dsh 进程在跑**的时候清，并且只清超过 30 秒没被动过的
     * （正在写的锁 mtime 是新的，不会被误删）。
     *
     * @return 清掉了几个
     */
    public static int cleanStaleLocks(File base) {
        int n = 0;
        try {
            File dshDir = new File(base, "rootfs/root/.dsh");
            File[] list = dshDir.listFiles();
            if (list == null) return 0;
            long now = System.currentTimeMillis();
            for (File f : list) {
                if (!f.isFile() || !f.getName().endsWith(".lock")) continue;
                if (now - f.lastModified() < 30_000L) continue;   // 可能是真的在用
                if (f.delete()) n++;
            }
            if (n > 0) android.util.Log.i("DSH_ENV", "清掉过期内核锁 " + n + " 个");
        } catch (Throwable t) {
            android.util.Log.w("DSH_ENV", "清锁失败", t);
        }
        return n;
    }

    /**
     * 启动日志轮转：{@code /root/.dsh/logs} 只留最近 50 个、总量 20 MB。
     *
     * <p>用户报告（2026-11-10）：1041 个文件 / 74 MB，全部堆在容器里，
     * 既占空间（proot 下每一次读写都贵），也让内核每次启动都要扫目录。
     * 启动前做一次，纯 Java，毫秒级。
     *
     * @return 删掉了几个
     */
    public static int rotateDshLogs(File base) {
        int n = 0;
        try {
            File dir = new File(base, "rootfs/root/.dsh/logs");
            File[] list = dir.listFiles();
            if (list == null || list.length <= 50) return 0;
            java.util.Arrays.sort(list, new java.util.Comparator<File>() {
                public int compare(File a, File b) {
                    return Long.compare(b.lastModified(), a.lastModified());   // 新的在前
                }
            });
            long total = 0;
            for (int i = 0; i < list.length; i++) {
                File f = list[i];
                if (!f.isFile()) continue;
                total += f.length();
                if (i < 50 && total < 20L * 1024 * 1024) continue;
                if (f.delete()) n++;
            }
            if (n > 0) android.util.Log.i("DSH_ENV", "轮转启动日志，删掉 " + n + " 个");
        } catch (Throwable t) {
            android.util.Log.w("DSH_ENV", "日志轮转失败", t);
        }
        return n;
    }

    private static String readSmall(File f) {
        try (InputStream in = new FileInputStream(f)) {
            byte[] buf = new byte[4096];
            int n = in.read(buf);
            if (n <= 0) return null;
            return new String(buf, 0, n, "UTF-8").replace('\0', ' ');
        } catch (Throwable t) {
            return null;
        }
    }

    /**
     * 把 proot、它的两个依赖库、以及 loader 解到沙箱。
     * 幂等：已存在就覆盖（文件很小）。
     *
     * @return 库目录路径（供 LD_LIBRARY_PATH）
     */
    public static String prepareProot(Context c, File base) throws Exception {
        File libDir = new File(base, "lib");
        File tmpDir = new File(base, "tmp");
        File libexec = new File(base, "libexec");
        //noinspection ResultOfMethodCallIgnored
        libDir.mkdirs();
        //noinspection ResultOfMethodCallIgnored
        tmpDir.mkdirs();
        //noinspection ResultOfMethodCallIgnored
        libexec.mkdirs();

        File prootBin = new File(base, "proot");
        File loaderBin = new File(libexec, "loader");
        File stamp = new File(base, "proot.stamp");
        String wantStamp = "v1";
        try {
            wantStamp = String.valueOf(c.getPackageManager()
                    .getPackageInfo(c.getPackageName(), 0).versionCode);
        } catch (Throwable ignore) { }
        if (prootBin.isFile() && prootBin.length() > 0
                && loaderBin.isFile() && loaderBin.length() > 0
                && new File(libDir, "libtalloc.so.2").isFile()
                && wantStamp.equals(readFileText(stamp).trim())) {
            return libDir.getAbsolutePath();
        }

        installAsset(c, "proot", prootBin);
        String[] libs = c.getAssets().list("libs");
        if (libs != null) {
            for (String n : libs) installAsset(c, "libs/" + n, new File(libDir, n));
        }
        installAsset(c, "loader", loaderBin);
        try {
            installAsset(c, "loader32", new File(libexec, "loader32"));
        } catch (Throwable ignore) {
            /* 32 位 loader 可选 */
        }
        try { writeText(stamp, wantStamp); } catch (Throwable ignore) { }
        return libDir.getAbsolutePath();
    }

    /** 注入 proot 需要的全部环境变量。 */
    public static ProcessBuilder buildProcess(File base, String[] cmd, String libDir) {
        ProcessBuilder pb = new ProcessBuilder(cmd);
        pb.redirectErrorStream(true);
        if (libDir != null) {
            pb.environment().put("LD_LIBRARY_PATH", libDir);
            pb.environment().put("PROOT_TMP_DIR", new File(base, "tmp").getAbsolutePath());
            /*
             * ⚠️ 这里**故意不设** PROOT_NO_SECCOMP。
             *
             * 它原本是 `1`，含义是"关掉 proot 的 seccomp 加速、只用纯 ptrace"。
             * 关掉之后**每一个系统调用**都要陷入 ptrace 再被翻译一遍，
             * 而 `dsh web` 启动时要读几百个 JS 文件 ——
             * 实测那 12 秒里绝大部分就花在这儿（见 CHANGELOG 的启动计时）。
             *
             * seccomp 加速才是 proot 的正常模式；只有当内核/SELinux 不允许
             * 时才需要退回去。真退回去会很明显：proot 会直接报
             * "ptrace acceleration (seccomp) not available" 或者容器起不来，
             * 而自检的 TEST 4/5（proot 能否运行 / 容器内 bash）会立刻抓到。
             */
            pb.environment().put("PROOT_LOADER", new File(base, "libexec/loader").getAbsolutePath());
            File l32 = new File(base, "libexec/loader32");
            if (l32.exists()) pb.environment().put("PROOT_LOADER_32", l32.getAbsolutePath());
        }
        return pb;
    }

    /**
     * 组装启动 dsh web 的完整命令。
     *
     * ⚠️ 这里用的是 `env -i`（清空继承的环境），所以 ProcessBuilder 里设的
     * DEEPSEEK_API_KEY 会被丢掉 —— API Key 必须作为参数显式传给容器内的 env。
     * 这也是 DSH 读取凭据的第一优先级来源。
     */
    public static String[] dshWebCommand(File base, String apiKey, String phoneTokenDir) {
        return dshWebCommand(base, apiKey, phoneTokenDir, null);
    }

    /** 同上，外加自定义提供方（中转站）的环境变量（见 containerCommand 的说明）。 */
    /** 按机器内存计算 V8 old-space 上限（MB），防止 Node 堆无限膨胀顶满 ZRAM swap 导致卡顿。 */
    private static int recommendedNodeHeapMb() {
        try {
            long totalKb = 0;
            try (java.io.BufferedReader br = new java.io.BufferedReader(
                    new java.io.InputStreamReader(
                            new java.io.FileInputStream("/proc/meminfo"), StandardCharsets.UTF_8))) {
                String line;
                while ((line = br.readLine()) != null) {
                    if (line.startsWith("MemTotal:")) {
                        String[] p = line.trim().split("\\s+");
                        totalKb = Long.parseLong(p[1]);
                        break;
                    }
                }
            }
            if (totalKb <= 0) return 768;
            long mb = (totalKb / 1024L) * 18L / 100L;
            if (mb < 512) mb = 512;
            if (mb > 1536) mb = 1536;
            return (int) mb;
        } catch (Throwable t) {
            return 768;
        }
    }

    /**
     * 安全合并两段 {@code NODE_OPTIONS}，避免后写入的参数（如 {@code --max-old-space-size}）
     * 覆盖掉先前注入的 {@code --require=.../su-preload.cjs} 或 {@code --dns-result-order=ipv4first}。
     *
     * <p>规则：
     * <ul>
     *   <li>保留原有所有 token 顺序；</li>
     *   <li>若两段都带 {@code --max-old-space-size=...} 或 {@code --dns-result-order=...}，以 {@code extraOpts} 覆盖旧值；</li>
     *   <li>完全相同的 token 去重，绝不丢弃任何 {@code --require=} 预加载脚本。</li>
     * </ul>
     */
    public static String mergeNodeOptions(String baseOpts, String extraOpts) {
        java.util.ArrayList<String> tokens = new java.util.ArrayList<>();
        appendNodeOptionTokens(tokens, baseOpts, false);
        appendNodeOptionTokens(tokens, extraOpts, true);
        StringBuilder sb = new StringBuilder();
        for (String t : tokens) {
            if (sb.length() > 0) sb.append(' ');
            sb.append(t);
        }
        return sb.toString();
    }

    private static void appendNodeOptionTokens(java.util.List<String> out, String raw, boolean replaceKeyed) {
        if (raw == null || raw.trim().isEmpty()) return;
        for (String tok : raw.trim().split("\\s+")) {
            if (tok.isEmpty()) continue;
            if (replaceKeyed) {
                String prefix = null;
                if (tok.startsWith("--max-old-space-size=")) prefix = "--max-old-space-size=";
                else if (tok.startsWith("--dns-result-order=")) prefix = "--dns-result-order=";
                if (prefix != null) {
                    for (int i = out.size() - 1; i >= 0; i--) {
                        if (out.get(i).startsWith(prefix)) out.remove(i);
                    }
                }
            }
            if (!out.contains(tok)) out.add(tok);
        }
    }

    /**
     * 为正式版（proot）同步预加载脚本 {@code assets/su-preload.cjs} 到 {@code rootfs/etc/su-preload.cjs}。
     * 仅在缺失或字节长度变化时写入（~1 ms），供容器内 Node 启用双栈 DNS 兜底（宿主 /net/resolve）
     * 与切网僵尸连接回收（模块 1/4 在非裸机模式下自动跳过，不影响 proot 文件系统）。
     */
    public static synchronized boolean ensurePreload(Context c, File base) {
        try {
            File dst = new File(base, "rootfs/etc/su-preload.cjs");
            byte[] data;
            try (InputStream in = c.getAssets().open("su-preload.cjs");
                 java.io.ByteArrayOutputStream bos = new java.io.ByteArrayOutputStream(32768)) {
                byte[] buf = new byte[16384];
                int n;
                while ((n = in.read(buf)) > 0) bos.write(buf, 0, n);
                data = bos.toByteArray();
            }
            if (dst.isFile() && dst.length() == data.length) {
                boolean same = true;
                try (FileInputStream fis = new FileInputStream(dst)) {
                    byte[] cur = new byte[data.length];
                    int off = 0, r;
                    while (off < cur.length && (r = fis.read(cur, off, cur.length - off)) > 0) off += r;
                    if (off != data.length) same = false;
                    else {
                        for (int i = 0; i < data.length; i++) {
                            if (cur[i] != data[i]) { same = false; break; }
                        }
                    }
                }
                if (same) return true;
            }
            File parent = dst.getParentFile();
            if (parent != null && !parent.isDirectory()) //noinspection ResultOfMethodCallIgnored
                parent.mkdirs();
            File tmp = new File(dst.getAbsolutePath() + ".tmp");
            try (FileOutputStream fos = new FileOutputStream(tmp)) {
                fos.write(data);
                fos.flush();
            }
            if (!tmp.renameTo(dst)) {
                try (FileOutputStream fos = new FileOutputStream(dst)) {
                    fos.write(data);
                    fos.flush();
                }
                //noinspection ResultOfMethodCallIgnored
                tmp.delete();
            }
            try { Os.chmod(dst.getAbsolutePath(), 0644); } catch (Throwable ignore) { }
            return true;
        } catch (Throwable t) {
            android.util.Log.w("DSH_ENV", "同步 su-preload.cjs 失败", t);
            return false;
        }
    }

    public static String[] dshWebCommand(File base, String apiKey, String phoneTokenDir,
                                        java.util.List<String> extraEnv) {
        return dshWebCommand(null, base, apiKey, phoneTokenDir, extraEnv, recommendedNodeHeapMb());
    }

    public static String[] dshWebCommand(Context ctx, File base, String apiKey, String phoneTokenDir,
                                        java.util.List<String> extraEnv, int heapMb) {
        java.util.List<String> extra = new java.util.ArrayList<>();
        extra.add("--no-open");
        extra.add("--port"); extra.add(String.valueOf(sPort));
        int safeHeap = heapMb >= 512 ? heapMb : recommendedNodeHeapMb();
        String nodeOpts = "--max-old-space-size=" + safeHeap + " --dns-result-order=ipv4first";
        File preloadHost = new File(base, "rootfs/etc/su-preload.cjs");
        if (preloadHost.isFile() && preloadHost.length() > 0) {
            nodeOpts = mergeNodeOptions(nodeOpts, "--require=/etc/su-preload.cjs");
        }
        java.util.List<String> runtimeEnv = new java.util.ArrayList<>();
        runtimeEnv.add("NODE_OPTIONS=" + nodeOpts);
        runtimeEnv.add("UV_USE_IO_URING=0");
        runtimeEnv.add("UV_THREADPOOL_SIZE=4");
        runtimeEnv.add("NO_UPDATE_NOTIFIER=1");
        runtimeEnv.add("TDSH_DNS_MODE=" + (ctx != null ? NetworkEpochMonitor.dnsMode(ctx) : NetworkEpochMonitor.DNS_AUTO));
        runtimeEnv.add("TDSH_NET_EPOCH=" + ((ctx == null || NetworkEpochMonitor.isNetEpochEnabled(ctx)) ? "1" : "0"));
        runtimeEnv.add("TDSH_NET_EPOCH_FILE=/run/dsh-network/epoch");
        runtimeEnv.add("DSH_PHONE_PORT=" + PhoneBridge.PORT);
        runtimeEnv.add("DSH_PHONE_TOKEN_FILE=/run/dsh-phone/token");
        return dshCommand(base, apiKey, phoneTokenDir, extra, extraEnv, runtimeEnv);
    }

    /**
     * 跑 dsh 的 plugin 子命令。
     *
     * <p>⚠️ 参数顺序是 {@code dsh plugin --profile web add <包>} ——
     * {@code --profile} 必须放在子命令**之后**。
     * 一开始按 {@code dsh --profile web plugin add} 写，dsh 直接报
     * {@code error: --profile <name> is required}，看着像"没给参数"，
     * 其实是位置不对。
     */
    public static String[] dshPluginCommand(File base, String tokenDir, String... pluginArgs) {
        java.util.List<String> args = new java.util.ArrayList<>();
        args.add("plugin");
        args.add("--profile"); args.add("web");
        for (String s : pluginArgs) args.add(s);
        return containerCommand(base, null, tokenDir,
                "/opt/" + NODE_DIR + "/bin/dsh", args);
    }

    /**
     * 在容器里跑任意 dsh 子命令。
     *
     * <p>proot 的挂载与环境变量和 {@code dsh web} 完全一致，只有尾部参数不同 ——
     * 所以抽出来共用，避免两处各写一份 proot 参数、改一处漏一处。
     */
    public static String[] dshCommand(File base, String apiKey, String phoneTokenDir,
                                      java.util.List<String> extra) {
        return dshCommand(base, apiKey, phoneTokenDir, extra, null);
    }

    /** 同上，外加自定义提供方的环境变量。 */
    public static String[] dshCommand(File base, String apiKey, String phoneTokenDir,
                                      java.util.List<String> extra,
                                      java.util.List<String> extraEnv) {
        return dshCommand(base, apiKey, phoneTokenDir, extra, extraEnv, null);
    }

    /**
     * 启动 DSH 主入口：若容器内 lib/bin.js 存在，直接由 node 启动，
     * 省去 /bin/dsh shebang → /usr/bin/env → node 的两次 proot execve 跳转。
     */
    public static String[] dshCommand(File base, String apiKey, String phoneTokenDir,
                                      java.util.List<String> extra,
                                      java.util.List<String> extraEnv,
                                      java.util.List<String> publicEnv) {
        String binJsGuest = "/opt/" + NODE_DIR + "/lib/node_modules/@deepseek-ai/dsh/lib/bin.js";
        File binJsHost = new File(base, "rootfs" + binJsGuest);
        File nodeHost = new File(base, "rootfs/opt/" + NODE_DIR + "/bin/node");
        java.util.List<String> args = new java.util.ArrayList<>();
        String exe;
        if (binJsHost.isFile() && nodeHost.exists()) {
            exe = "/opt/" + NODE_DIR + "/bin/node";
            args.add(binJsGuest);
        } else {
            exe = "/opt/" + NODE_DIR + "/bin/dsh";
        }
        args.add("--profile"); args.add("web");
        args.addAll(extra);
        return containerCommand(base, apiKey, phoneTokenDir, exe, args, extraEnv, publicEnv);
    }

    /**
     * 在容器里跑任意可执行文件（proot 参数与挂载对所有命令都一样）。
     *
     * <p>抽出来的原因：{@code dsh} 和 {@code npm} 共用同一套 proot 环境，
     * 但命令行完全不同。之前图省事在 dsh 命令里塞了个占位符再替换成 npm，
     * 结果**两个可执行文件同时出现在命令行上**，dsh 先跑起来并报
     * {@code error: --profile <name> is required} —— 排查了一轮才看明白。
     * 可执行文件必须作为参数传进来，不能靠替换。
     */
    public static String[] containerCommand(File base, String apiKey, String phoneTokenDir,
                                            String exe, java.util.List<String> args) {
        return containerCommand(base, apiKey, phoneTokenDir, exe, args, null);
    }

    /**
     * 同上，外加**自定义提供方（中转站）的密钥**。
     *
     * <p>为什么要单独传进来：容器命令用的是 {@code env -i}（清空继承的环境），
     * 所以 ProcessBuilder 里设的变量一个都传不进去 —— 凭据必须显式写成
     * {@code NAME=value} 放在 {@code env -i} 之后。DSH 的 {@code apiKeyEnv} 走的是
     * "凭据引用"，它会从进程环境里解析这个名字，因此这样注入的密钥**不落盘**：
     * settings.yaml 里只有 {@code apiKeyEnv: ACME_GATEWAY_API_KEY}，密钥留在手机里。
     *
     * <p>格式是 {@code NAME=value}（{@link Providers#envPairs} 生成），
     * 名字由 Provider ID 派生（{@code acme-gateway} → {@code ACME_GATEWAY_API_KEY}），
     * 与 DSH 的派生规则一致。
     */
    public static String[] containerCommand(File base, String apiKey, String phoneTokenDir,
                                            String exe, java.util.List<String> args,
                                            java.util.List<String> extraEnv) {
        return containerCommand(base, apiKey, phoneTokenDir, exe, args, extraEnv, null);
    }

    public static String[] containerCommand(File base, String apiKey, String phoneTokenDir,
                                            String exe, java.util.List<String> args,
                                            java.util.List<String> extraEnv,
                                            java.util.List<String> publicEnv) {
        String nodePath = "/opt/" + NODE_DIR + "/bin";
        java.util.ArrayList<String> a = new java.util.ArrayList<>();
        a.add(new File(base, "proot").getAbsolutePath());
        a.add("-r"); a.add(new File(base, "rootfs").getAbsolutePath());
        a.add("-0");                       // 伪装成 root
        String workDir = (new File(WORKSPACE).isDirectory()) ? WORKSPACE : "/root";
        a.add("-w"); a.add(workDir);       // 工作目录 = 手机共享存储里的 dsh 文件夹（不可达时兜底 /root）
        /*
         * ★ 必须加 --link2symlink：
         *   Android 自 6.0 起通过 SELinux 禁止普通 App 创建硬链接
         *   （实测 App 进程自身 Os.link() 也返回 EACCES）。
         *   而 DSH 写会话日志用的是"临时文件 + 硬链接"的原子替换
         *   （@deepseek-ai/dsh-atomic-write），没有这个选项每一轮对话都会直接失败：
         *     EACCES: permission denied, link '.../session.v3.jsonl.zstd.xxx.tmp' -> '...'
         *   proot 的 --link2symlink 用符号链接模拟硬链接，正是为此场景设计
         *   （help 原文：Emulates hard links with symbolic links when SELinux
         *    policies do not allow hard links.）
         */
        a.add("--link2symlink");
        a.add("--kill-on-exit");           // 主命令退出时一并收掉残留的子进程
        a.add("-b"); a.add("/dev");
        a.add("-b"); a.add("/proc");
        a.add("-b"); a.add("/sys");
        // ★ 关键：把手机共享存储绑进容器。不绑的话容器里看不到手机上的任何文件，
        //   DSH 的"读取手机文件"就无从谈起。
        a.add("-b"); a.add(SDCARD_HOST + ":" + SDCARD_GUEST);
        a.add("-b"); a.add(SDCARD_HOST + ":" + SDCARD_HOST);
        /*
         * 手机控制桥的 token 走**只读绑定**进来，不放在共享存储 ——
         * 共享存储上任何应用都能读，token 就等于公开了。
         */
        if (phoneTokenDir != null && !phoneTokenDir.isEmpty()) {
            a.add("-b"); a.add(phoneTokenDir + ":" + PHONE_RUN_DIR);
        }
        /*
         * App 私有目录（见 APPDATA_GUEST 的说明）：一行 bind，零提权。
         * 挂在 /app-data 而不是 /data —— 别把整个 /data 递进去。
         */
        a.add("-b"); a.add(base.getAbsolutePath() + ":" + APPDATA_GUEST);
        a.add("/usr/bin/env"); a.add("-i");
        a.add("HOME=/root");
        a.add("PATH=" + nodePath + ":/usr/local/sbin:/usr/local/bin:/usr/sbin:/usr/bin:/sbin:/bin");
        a.add("LANG=C.UTF-8");
        a.add("TERM=xterm-256color");
        /*
         * Node 22 的模块编译缓存（0.4.9.19 起）。
         *
         * 实测冷启动：proot 0.65s → 拉起 dsh 0.7s → dsh 就绪 14.7s，
         * 那 14 秒几乎全在容器里解析/编译几十 MB 插件 JS，proot 的 ptrace 翻译
         * 又把它放大一截。NODE_COMPILE_CACHE 把 V8 编译结果落盘复用，
         * 同一份 A/B 测到 14.7s → 13.4s（Node 22.1+ 支持，低版本静默忽略）。
         */
        // 确保 V8 编译缓存目录已就绪（避免 Node 首次写缓存目录失败或反复建目录）
        try {
            File cacheDir = new File(base, "rootfs/root/.dsh/.node-compile-cache");
            if (!cacheDir.isDirectory()) {
                //noinspection ResultOfMethodCallIgnored
                cacheDir.mkdirs();
                try { Os.chmod(cacheDir.getAbsolutePath(), 0755); } catch (Throwable ignore) { }
            }
        } catch (Throwable ignore) { }
        a.add("NODE_COMPILE_CACHE=/root/.dsh/.node-compile-cache");
        String mergedNodeOpts = null;
        if (publicEnv != null) {
            for (String kv : publicEnv) {
                if (kv == null || kv.trim().isEmpty()) continue;
                String trimmed = kv.trim();
                if (trimmed.startsWith("NODE_OPTIONS=")) {
                    mergedNodeOpts = mergeNodeOptions(mergedNodeOpts, trimmed.substring("NODE_OPTIONS=".length()));
                } else {
                    a.add(trimmed);
                }
            }
        }
        /*
         * ★ 必须用 danger-full-access：
         *   DSH 的 bash 工具默认（workspace-write）要求宿主机有可用的沙箱后端
         *   （bubblewrap 或 Landlock）。容器里两者都没有 —— Ubuntu base 不含
         *   bubblewrap，而 Android 内核不给普通应用用户命名空间 / Landlock。
         *   实测默认模式下每条命令都会失败：
         *     Error: sandbox mode "workspace-write" is requested but no sandbox
         *     backend is usable on this host; refusing to run the command unconfined.
         *   而本 App 的容器**本身就是一个沙箱**（proot + 应用私有目录 + 显式绑定的
         *   /sdcard），再叠一层无法启用的沙箱只会让 agent 完全不能干活。
         *   DSH 的报错信息也明确指向这个选项。
         *
         *   副作用：此模式下审批策略为 never（不再逐条弹窗确认），
         *   文件工具也不再限制在工作区内 —— 这正是"文件管理器级别访问"所需。
         *   可达范围仍限于：容器 rootfs + 手机共享存储（App 无法触及 /system
         *   与其他应用私有数据）。
         */
        a.add("DSH_PERMISSION_MODE=danger-full-access");
        /*
         * ★ 密钥不进 argv（2026-11-09 用户报告 P0-1）。
         *
         * 原来把 DEEPSEEK_API_KEY=sk-... 直接写成 `env -i` 的参数 —— 于是容器里
         * 随便 `ps -eo args` 就能看到明文 key，报告里贴出的启动命令行就是证据。
         * 现在先把这些 KEY=VALUE 写进 App 私有目录里的 /root/.dsh/.env-launch
         * （只在 rootfs 内，别的应用读不到），再让容器自己 source：
         *   bash -lc '. /root/.dsh/.env-launch; exec "$0" "$@"' <exe> <args...>
         * argv 里只剩这个文件名，没有密钥。
         *
         * 写文件失败时**退回老写法**：宁可这一版仍暴露在 argv 里，也不能让容器起不来。
         */
        java.util.List<String> envPairs = new java.util.ArrayList<>();
        if (apiKey != null && !apiKey.trim().isEmpty()) {
            envPairs.add("DEEPSEEK_API_KEY=" + apiKey.trim());
        }
        // 中转站的密钥（见上面那段说明）：同样走这个文件；若混入 NODE_OPTIONS 则合并而不覆盖
        if (extraEnv != null) {
            for (String kv : extraEnv) {
                if (kv == null || kv.trim().isEmpty()) continue;
                String trimmed = kv.trim();
                if (trimmed.startsWith("NODE_OPTIONS=")) {
                    mergedNodeOpts = mergeNodeOptions(mergedNodeOpts, trimmed.substring("NODE_OPTIONS=".length()));
                } else {
                    envPairs.add(trimmed);
                }
            }
        }
        if (mergedNodeOpts != null && !mergedNodeOpts.isEmpty()) {
            a.add("NODE_OPTIONS=" + mergedNodeOpts);
        }
        boolean wrapped = !envPairs.isEmpty() && writeLaunchEnv(base, envPairs);
        if (wrapped) {
            a.add("/usr/bin/bash");
            a.add("-c");
            a.add(". " + LAUNCH_ENV_GUEST + " 2>/dev/null; exec \"$0\" \"$@\"");
            a.add(exe);
            a.addAll(args);
        } else {
            for (String kv : envPairs) a.add(kv);
            a.add(exe);
            a.addAll(args);
        }
        return a.toArray(new String[0]);
    }

    /** 容器里那份"密钥环境文件"的路径（rootfs 内路径，宿主机同样能直接写）。 */
    public static final String LAUNCH_ENV_GUEST = "/root/.dsh/.env-launch";

    /**
     * 把 KEY=VALUE 写进容器可见的文件 —— 让密钥离开命令行。
     *
     * @return false = 没写成（调用方退回 argv 注入）
     */
    static synchronized boolean writeLaunchEnv(File base, java.util.List<String> pairs) {
        try {
            File f = new File(base, "rootfs" + LAUNCH_ENV_GUEST);
            File dir = f.getParentFile();
            if (dir != null && !dir.isDirectory()) dir.mkdirs();
            StringBuilder sb = new StringBuilder();
            for (String kv : pairs) {
                int e = kv.indexOf('=');
                if (e <= 0) continue;
                String name = kv.substring(0, e).trim();
                String val = kv.substring(e + 1);
                if (!name.matches("[A-Za-z_][A-Za-z0-9_]*")) continue;
                sb.append("export ").append(name).append('=')
                  .append('\'').append(val.replace("'", "'\\''")).append('\'').append('\n');
            }
            if (sb.length() == 0) return false;
            if (f.isFile() && f.length() <= 131072 && sb.toString().equals(readFileText(f))) return true;
            /*
             * 先写 .tmp 再 rename：同一个文件会被多条容器命令并发覆盖写，
             * 直接覆盖可能被正在启动的容器读到半截（少一行 export → 没 key → 401）。
             * rename 在同一个目录里是原子的。
             */
            File tmp = new File(f.getAbsolutePath() + ".tmp");
            java.io.FileOutputStream os = new java.io.FileOutputStream(tmp, false);
            try {
                os.write(sb.toString().getBytes("UTF-8"));
                os.flush();
            } finally {
                os.close();
            }
            if (!tmp.renameTo(f)) {
                // 极少数文件系统不允许覆盖式 rename：退回直接写
                java.io.FileOutputStream os2 = new java.io.FileOutputStream(f, false);
                try {
                    os2.write(sb.toString().getBytes("UTF-8"));
                } finally {
                    os2.close();
                }
                //noinspection ResultOfMethodCallIgnored
                tmp.delete();
            }
            try { android.system.Os.chmod(f.getAbsolutePath(), 0600); } catch (Throwable ignore) { }
            return true;
        } catch (Throwable t) {
            android.util.Log.w("DSH_ENV", "写密钥环境文件失败，退回 argv 注入", t);
            return false;
        }
    }

    /**
     * 给**要长期驻留**的容器服务用的容器命令：去掉 {@code --kill-on-exit}。
     *
     * <p>{@link #containerCommand} 会带上 {@code --kill-on-exit}（"主命令退出时
     * 一并收掉残留子进程"），这对一次性命令是对的 —— 但常驻服务恰恰要反过来：
     * 启动器（proot + bash）**退出了，服务还得活着**。
     *
     * <p>带上它的话，`nohup ... &` 起来的后台进程会在 bash 退出那一刻被 proot 收掉，
     * 表现就是"启动成功了，一秒后进程没了"。
     */
    public static String[] containerCommandDetached(File base, String apiKey, String tokenDir,
                                                    String exe, java.util.List<String> args) {
        return containerCommandDetached(base, apiKey, tokenDir, exe, args, null);
    }

    public static String[] containerCommandDetached(File base, String apiKey, String tokenDir,
                                                    String exe, java.util.List<String> args,
                                                    java.util.List<String> publicEnv) {
        String[] full = containerCommand(base, apiKey, tokenDir, exe, args, null, publicEnv);
        java.util.ArrayList<String> out = new java.util.ArrayList<>();
        for (int i = 0; i < full.length; i++) {
            String s = full[i];
            if ("--kill-on-exit".equals(s)) continue;
            if ("-w".equals(s) && i + 1 < full.length) {
                out.add("-w");
                out.add("/root");
                i++;
                continue;
            }
            out.add(s);
        }
        return out.toArray(new String[0]);
    }

    /** 容器命令执行详细结果（供容器终端显示退出码与精准失败原因）。 */
    public static final class ExecResult {
        public final String output;
        public final int exitCode;
        public final boolean timedOut;
        public final String error;

        public ExecResult(String output, int exitCode, boolean timedOut, String error) {
            this.output = output;
            this.exitCode = exitCode;
            this.timedOut = timedOut;
            this.error = error;
        }
    }

    /**
     * 在容器里跑一段 shell，返回完整输出、退出码与失败原因（支持外部取消）。
     */
    public static ExecResult execInContainerDetailed(
            android.content.Context c, String script,
            long timeoutMs,
            java.util.function.Consumer<String> onLine,
            java.util.concurrent.atomic.AtomicReference<Process> activeProc) {
        try {
            File base = base(c);
            String tokenDir = PhoneBridge.tokenDir(c);
            String apiKey = DshService.getApiKey(c);
            ProcessBuilder pb = RuntimeRegistry.current(c).buildShellProcess(c, base, script, tokenDir, apiKey);
            final Process p = pb.start();
            if (activeProc != null) activeProc.set(p);
            final StringBuilder sb = new StringBuilder();
            Thread reader = new Thread(() -> {
                try {
                    java.io.BufferedReader br = new java.io.BufferedReader(
                            new java.io.InputStreamReader(p.getInputStream(), "UTF-8"));
                    String line;
                    while ((line = br.readLine()) != null) {
                        synchronized (sb) {
                            if (sb.length() < 200000) sb.append(line).append('\n');
                        }
                        if (onLine != null) {
                            try { onLine.accept(line); } catch (Throwable ignore) { }
                        }
                    }
                } catch (Throwable ignore) { }
            }, "dsh-exec-out");
            reader.setDaemon(true);
            reader.start();
            try {
                if (!Proc.waitFor(p, timeoutMs)) {
                    p.destroy();
                    android.util.Log.w("DSH_ENV", "容器命令超时（" + timeoutMs + "ms）");
                    reader.join(1000L);
                    synchronized (sb) {
                        return new ExecResult(sb.toString(), -1, true, "命令超时（" + (timeoutMs / 1000) + " 秒）");
                    }
                }
                reader.join(2000L);
                int code = 0;
                try { code = p.exitValue(); } catch (Throwable ignore) { }
                synchronized (sb) {
                    return new ExecResult(sb.toString(), code, false, null);
                }
            } finally {
                if (activeProc != null) activeProc.compareAndSet(p, null);
            }
        } catch (Throwable t) {
            android.util.Log.w("DSH_ENV", "容器命令失败", t);
            return new ExecResult(null, -1, false, t.getClass().getSimpleName() + ": " + t.getMessage());
        }
    }

    /**
     * 在容器里跑一段 shell，把输出取回来（**有界超时**）。
     *
     * @param timeoutMs 超时上限；到点就 destroy，绝不无限等
     * @param onLine    每读到一行回调一次（可为 null），用来做进度显示
     * @return 输出文本；起不来或超时返回 null
     */
    public static String execInContainer(android.content.Context c, String script,
                                         long timeoutMs,
                                         java.util.function.Consumer<String> onLine) {
        ExecResult r = execInContainerDetailed(c, script, timeoutMs, onLine, null);
        if (r == null || r.timedOut || r.error != null) return null;
        return r.output;
    }

    /**
     * 该不该写工作区里的 AGENTS.md。
     *
     * <p>文件不存在 → 写；
     * 存在且**是我们写的**（含固定标题）→ 覆盖成最新版；
     * 存在但不是我们写的（用户自己编辑过）→ **不碰**。
     *
     * <p>这样既保证说明书能跟着版本升级，又不会覆盖用户自己的内容。
     */
    private static boolean shouldWriteAgents(File f) {
        if (!f.exists()) return true;
        try (InputStream in = new FileInputStream(f)) {
            byte[] head = new byte[512];
            int n = in.read(head);
            if (n <= 0) return true;          // 空文件当没写过
            String s = new String(head, 0, n, java.nio.charset.StandardCharsets.UTF_8);
            return s.contains(AGENTS_MARKER);
        } catch (Throwable t) {
            return false;                     // 读不出来就别动它
        }
    }

    /** 我们写的那份 AGENTS.md 的固定标题，用来识别"这是我们写的"。 */
    private static final String AGENTS_MARKER = "这是手机上的工作区";

    /** 追加到别人 AGENTS.md 里的那一段的起止标记（块内就是下面 asset 的全文）。 */
    public static final String AGENTS_BLOCK_BEGIN = "<!-- tdsh:begin -->";
    public static final String AGENTS_BLOCK_END = "<!-- tdsh:end -->";

    /** 工作区里那份 AGENTS.md 的宿主路径。 */
    public static File workspaceAgents() {
        return new File(SDCARD_HOST + "/" + TEST_DIR_NAME, "AGENTS.md");
    }

    /** 容器里那份全局 AGENTS.md（$DSH_HOME/AGENTS.md）的宿主路径。 */
    public static File globalAgents(File base) {
        return new File(base, "rootfs/root/.dsh/AGENTS.md");
    }

    /**
     * 写工作区的 AGENTS.md —— **这块是"容器 ↔ 工作区"最重要的钩子之一**。
     *
     * <h3>0.4.9.20 改成四种情况（旧版只有"覆盖 / 不碰"两种）</h3>
     * <ol>
     *   <li>文件不存在 / 空的 → 直接写整份；</li>
     *   <li>含我们的块标记 → **只替换块内内容**，块外面（用户自己写的）一个字不动；</li>
     *   <li>整份都是我们写的（含固定标题） → 覆盖成最新版；</li>
     *   <li>用户自己写的、且没有我们的块 → 在末尾**追加**我们的块，正文不动。</li>
     * </ol>
     *
     * <p>为什么第 4 条必须存在：DSH 里的 agent 有 danger-full-access，
     * 它写文件时会**整份覆盖** AGENTS.md（真机上就这么丢过"手机操作说明书"），
     * 之后 agent 再也不知道有 phone 这套工具 —— 而且没有任何报错。
     * 光"不覆盖用户文件"救不了这种情况，必须能把我们那段重新长回去。
     */
    private static String agentsContent(Context c) {
        String asset = assetText(c, "AGENTS.md");
        if (asset == null || asset.trim().isEmpty()) return asset;
        if (!IS_SU) return asset;
        return asset.trim()
                + "\n\n## Tdsh—su 零 proot 真实路径说明\n\n"
                + "当前运行在 **Tdsh—su 零 proot 直跑模式**（`TDSH_SU_BARE=1`），shell 中没有 `/root`、`/run`、`/usr` 虚拟根，请以环境变量与当前会话目录为准：\n"
                + "- 当前工作区：以当前会话 `pwd` 为准；手机共享存储在 `/sdcard`（默认工作区 `/sdcard/dsh`）。\n"
                + "- 容器根目录：`$TDSH_ROOTFS`；DSH 配置与会话目录：`$DSH_HOME`（即 `$TDSH_ROOTFS/root/.dsh`）。\n"
                + "- 手机控制桥：端口 `$DSH_PHONE_PORT`（`3199`），Token 文件 `$DSH_PHONE_TOKEN_FILE`（即 `$TDSH_ROOTFS/run/dsh-phone/token`）。\n"
                + "- 共享辅助与截图目录：`$TDSH_SHARED_DIR`（`/sdcard/.dsh-su`，截图默认在 `$TDSH_SHARED_DIR/shot.png`）。\n"
                + "- `node` / `npm` / `npx` / `pnpm` / `dsh` / `phone` 均位于 `$TDSH_ROOTFS/bin` 并已在 `PATH` 最前面，可直接调用。\n";
    }

    public static void writeWorkspaceAgents(Context c) {
        String asset = agentsContent(c);
        if (asset == null || asset.trim().isEmpty()) return;
        File f = workspaceAgents();
        try {
            String cur = f.exists() ? readText(f) : null;
            if (cur == null || cur.trim().isEmpty()) {
                writeText(f, asset);
                return;
            }
            int a = cur.indexOf(AGENTS_BLOCK_BEGIN);
            int b = cur.indexOf(AGENTS_BLOCK_END);
            if (a >= 0 && b > a) {
                String next = cur.substring(0, a) + agentBlock(asset)
                        + cur.substring(b + AGENTS_BLOCK_END.length());
                if (!next.equals(cur)) writeText(f, next);
                return;
            }
            if (cur.contains(AGENTS_MARKER)) {
                if (!cur.equals(asset)) writeText(f, asset);
                return;
            }
            writeText(f, cur + "\n\n" + agentBlock(asset) + "\n");
        } catch (Throwable t) {
            android.util.Log.w("DSH_ENV", "写工作区 AGENTS.md 失败", t);
        }
    }

    /** 把说明书包成一段可替换的块。 */
    public static String agentBlock(String asset) {
        return AGENTS_BLOCK_BEGIN + "\n" + asset.trim() + "\n" + AGENTS_BLOCK_END;
    }

    /** 工作区/全局 AGENTS.md 里"我们的那段"还在不在（Hooks 体检用，只读）。 */
    public static boolean hasAgentsHook(File f, boolean requireMarker) {
        try {
            if (!f.isFile() || f.length() == 0) return false;
            String s = readText(f);
            if (s.contains(AGENTS_BLOCK_BEGIN) && s.contains(AGENTS_BLOCK_END)) return true;
            return requireMarker && s.contains(AGENTS_MARKER);
        } catch (Throwable t) {
            return false;
        }
    }

    /** 把 assets 里的文本读成字符串（读不到返回 null）。 */
    public static String assetText(Context c, String name) {
        try (InputStream in = c.getAssets().open(name)) {
            java.io.ByteArrayOutputStream bos = new java.io.ByteArrayOutputStream();
            byte[] buf = new byte[16384];
            int n;
            while ((n = in.read(buf)) > 0) bos.write(buf, 0, n);
            return new String(bos.toByteArray(), java.nio.charset.StandardCharsets.UTF_8);
        } catch (Throwable t) {
            return null;
        }
    }

    /** 整份写一个文本文件（自动建父目录）。 */
    public static void writeText(File f, String s) throws Exception {
        File p = f.getParentFile();
        if (p != null) //noinspection ResultOfMethodCallIgnored
            p.mkdirs();
        try (OutputStream os = new FileOutputStream(f)) {
            os.write(s.getBytes(java.nio.charset.StandardCharsets.UTF_8));
        }
    }

    /** 读一个小文本文件（读不到返回空串）。 */
    public static String readFileText(File f) {
        try {
            return readText(f);
        } catch (Throwable t) {
            return "";
        }
    }


    /** 我们自带的 DSH 插件（tgz 打进 assets，首次启动自动装进 profile）。 */
    public static final String PHONE_PLUGIN_NAME = "dsh-phone";
    /*
     * ⚠️ 改这个文件名就等于"发布新版本"。
     *
     * 下面判重用的是**文件名**而不是包名 —— 因为包名永远是 dsh-phone，
     * 用它判重的话，App 升级带了新插件也永远会被当成"已安装、跳过"，
     * 用户就再也拿不到插件的更新了。
     */
    public static final String PHONE_PLUGIN_TGZ = "dsh-phone-1.0.4.tgz";
    /** 右侧栏「手机文件」插件（浏览手机存储 + 多选加进会话）。 */
    public static final String PHONE_FILES_TGZ = "dsh-phone-files-1.0.2.tgz";
    public static final String PHONE_FILES_NAME = "dsh-phone-files";
    /** 双端互通插件（狼狼做的 dsh-link）：纯 host 侧、只拨号出站，随 APK 一起装。 */
    public static final String DSLINK_TGZ = "dsh-link-1.2.3.tgz";
    public static final String DSLINK_NAME = "dsh-link";
    /**
     * 虚拟屏客户端插件（受信任虚拟屏那套；守护由群友「如月雨露」制作）。
     *
     * <p>它只负责让 DSH 里的 agent 会调虚拟屏（取帧/点按/放应用上屏），
     * 真正的两个 dex 在 {@code assets/vsd/}，由「手机权限 → 虚拟屏自动化」装起来。
     */
    public static final String VSCREEN_TGZ = "dsh-vscreen-1.1.0.tgz";
    public static final String VSCREEN_NAME = "dsh-vscreen";
    /**
     * 环境预设插件：往 systemPrompt 里注入"你在安卓手机上、在 proot 容器里"那段。
     *
     * <p>解决的是"模型以为自己在服务器上"这类反复出现的错（用 systemctl、
     * 以为有 GUI、以为 apt 能拿到真 root、不知道 phone_* 工具存在）。
     */
    public static final String ANDROID_ENV_TGZ = "dsh-android-env-1.0.3.tgz";
    public static final String ANDROID_ENV_NAME = "dsh-android-env";

    private static final java.util.regex.Pattern TOKEN_REDACT_RE =
            java.util.regex.Pattern.compile("([?&]token=|\\btoken=)[A-Za-z0-9_.~-]{6,}");

    /**
     * 共享存储日志脱敏：将 DSH Web 登录 token 替换为 {@code ****}，
     * 防止 /sdcard/.dsh-phone/report-mirror.log 等共享日志泄露本地回环控制令牌。
     */
    public static String redactSecrets(String text) {
        if (text == null || text.isEmpty()) return text;
        if (!text.contains("token=")) return text;
        return TOKEN_REDACT_RE.matcher(text).replaceAll("$1****");
    }

    /**
     * 思考链插件：**探针 + 只读诊断**。
     *
     * <p>刻意不提供"一键删思考链"的开关 —— 上一轮实测证明包 {@code llm.stream}
     * 那条路是死的（插件看到的是门面，适配器那层拦不到）。先探明真正可用的钩子，
     * 再谈实现；在那之前给开关只会让人以为它在生效。
     */
    public static final String THINKING_TGZ = "dsh-thinking-1.0.1.tgz";
    public static final String THINKING_NAME = "dsh-thinking";
    /**
     * 语音朗读插件（界面侧）：输入框下方的小喇叭 + 设置页「语音朗读」。
     *
     * <p>声音本身不在这里 —— 安卓 WebView 没有 speechSynthesis，
     * 系统语音与云端 TTS 都由 {@link Tts} 走原生。插件只决定"读哪段、怎么读"。
     */
    public static final String TTS_TGZ = "dsh-tts-1.1.0.tgz";
    public static final String TTS_NAME = "dsh-tts";
    /**
     * 手机界面适配插件（2026-11-26）：把 App 的手机补丁 tools/patch.js 做成 DSH 客户端插件。
     *
     * <p>为什么值得单独一个包：界面问题以后**改插件就能修**，不用重装 39 MB 的 APK，
     * 也不用跟着内核/Node 一起升级。DSH 的客户端模块系统按启动图加载它
     * （{@code dsh.client} 声明 + {@code ./client} 入口），属官方机制。
     *
     * <p>包内容由 {@code plugin\build-tgz.ps1} 从 {@code tools/patch.js} 生成 ——
     * 不要手改 {@code plugin\dsh-mobile-ui\lib\client.js}。
     *
     * <p>兜底：插件没装/没加载时，App 仍会在 onPageFinished 里注入同一份补丁；
     * 两条路以 {@code window.__dshMobileUiActive} 互斥，不会重复注册监听器。
     */
    public static final String MOBILE_UI_TGZ = "dsh-mobile-ui-1.0.16.tgz";
    public static final String MOBILE_UI_NAME = "dsh-mobile-ui";
    /** Tdsh—su 专属：跨网端到端加密双向远程遥控插件（仅打包在 app/src/su/assets/，主版 tdsh 不包含）。 */
    public static final String ANYWHERE_TGZ = "dsh-anywhere-1.2.3.tgz";
    public static final String ANYWHERE_NAME = "dsh-anywhere";
    /**
     * 随 APK 内置的插件：{tarball 名, 包名}。
     * 加新插件只要在这里追加一行 + 跑 plugin\build-tgz.ps1。
     */
    private static final String[][] BUNDLED_PLUGINS = {
            { PHONE_PLUGIN_TGZ, PHONE_PLUGIN_NAME },
            { PHONE_FILES_TGZ, PHONE_FILES_NAME },
            { DSLINK_TGZ, DSLINK_NAME },
            { VSCREEN_TGZ, VSCREEN_NAME },
            { ANDROID_ENV_TGZ, ANDROID_ENV_NAME },
            { THINKING_TGZ, THINKING_NAME },
            { TTS_TGZ, TTS_NAME },
            { MOBILE_UI_TGZ, MOBILE_UI_NAME },
    };

    /** 当前构建变体生效的随包插件清单（主版 tdsh 保持原列表不变；su 额外内置 dsh-anywhere）。 */
    private static String[][] activeBundledPlugins() {
        if (!IS_SU) return BUNDLED_PLUGINS;
        String[][] all = new String[BUNDLED_PLUGINS.length + 1][];
        System.arraycopy(BUNDLED_PLUGINS, 0, all, 0, BUNDLED_PLUGINS.length);
        all[BUNDLED_PLUGINS.length] = new String[]{ ANYWHERE_TGZ, ANYWHERE_NAME };
        return all;
    }

    /**
     * 把随 APK 自带的 DSH 插件装进 profile —— 只需装一次。
     *
     * <h3>为什么不走官方的 {@code dsh plugin add}</h3>
     * 那条路内部转发给 **pnpm**，而容器里根本没有 pnpm
     * （实测 {@code /opt/node-…/bin/} 下只有 corepack / dsh / node / npm / npx）。
     * 为了装一个插件去下载整个 pnpm，既慢又多一个失败点。
     *
     * <p>而我们的插件**零依赖**，所以"装"这件事可以完全离线、确定性地做掉：
     * 把 tgz 解到 {@code profiles/web/node_modules/dsh-phone/}，
     * 再把包名写进 profile 的 {@code dsh.profile.bundles} 与 {@code dependencies}。
     * 这正是 pnpm 装完之后该有的样子。
     *
     * <p>运行期解析不用担心：dsh 会维护 {@code ~/.dsh/profiles/node_modules}
     * 作为依赖备援目录，插件里 import 的 {@code @deepseek-ai/*} 从那里解析得到。
     *
     * @return 给日志用的一句话
     */
    public static synchronized String installPhonePlugin(Context c, File base, String tokenDir, String libDir) {
        File profileDir = new File(base, "rootfs/root/.dsh/profiles/web");
        File pkgJson = new File(profileDir, "package.json");
        boolean seededProfile = false;
        if (!pkgJson.exists()) {
            // 两个版本首次运行都先按官方 web 模板建立 profile。第一次启动即可加载 Mobile UI。
            try {
                //noinspection ResultOfMethodCallIgnored
                profileDir.mkdirs();
                org.json.JSONObject seed = new org.json.JSONObject();
                seed.put("name", "dsh-profile-web");
                seed.put("private", true);
                seed.put("dependencies", new org.json.JSONObject());
                org.json.JSONArray seedBundles = new org.json.JSONArray();
                seedBundles.put("@deepseek-ai/dsh-base");
                seedBundles.put("@deepseek-ai/dsh-web-app");
                org.json.JSONObject seedProf = new org.json.JSONObject();
                seedProf.put("bundles", seedBundles);
                seedProf.put("patchReload", "live");
                org.json.JSONObject seedDsh = new org.json.JSONObject();
                seedDsh.put("profile", seedProf);
                seed.put("dsh", seedDsh);
                try (OutputStream os = new FileOutputStream(pkgJson)) {
                    os.write(seed.toString(2).getBytes(StandardCharsets.UTF_8));
                }
                seededProfile = true;
            } catch (Throwable t) {
                return "预置 web profile package.json 失败（" + t.getClass().getSimpleName() + "）";
            }
        }

        /*
         * ── 判定方式换成**逐项 JSON 校验**（0.4.9.20）──────────────────
         *
         * 旧实现用 {@code pkgText.contains("<tgz 文件名>")} 判断"装过了"。
         * 问题是那个文件名**同时**出现在 {@code dependencies}（{@code file:./x.tgz}）里：
         * 只要 DSH 把 {@code dsh.profile.bundles} 里那一行删掉（它自己重写
         * package.json 时真的会这么干），App 依然认为"已安装" → 跳过 →
         * 插件从此不加载。用户看到的是"手机功能突然全没了，重装 App 才好"。
         *
         * 现在三件事分开验：① 目录在不在（package.json / main / patch 文件齐全）；
         * ② bundles 里有没有它；③ dependencies 里有没有它。缺哪个补哪个，
         * 三件都齐才跳过。代价是每次启动多读 7 个小 JSON（实测 &lt; 20ms），
         * 换来的是**钩子坏了能自己长回来**。
         */
        org.json.JSONObject o;
        try {
            o = new org.json.JSONObject(readText(pkgJson));
        } catch (Throwable t) {
            return "profile 的 package.json 已损坏（" + t.getClass().getSimpleName()
                    + "）—— 在「容器终端 → 一键修复」里可以修";
        }

        StringBuilder bad = new StringBuilder();
        int okCount = 0, extracted = 0, registered = 0, failed = 0;
        /*
         * 用户自己「停用」过的插件不往回装 —— 这是 App 的插件管理里有按钮的功能，
         * 自愈不该把它踩掉。停用名单存在 App 的 prefs 里（不写进 DSH 的配置）。
         *
         * ⚠️ 特例（2026-11-27 修复 dsh-mobile-ui 1.0.0 坏包遗留）：
         * 1.0.0 因缺少 __ModuleLoader__ 包装崩溃后，许多机器的安全模式把 dsh-mobile-ui
         * 挪进了 .dsh-disabled 并写入停用名单，但 dependencies 仍指着 dsh-mobile-ui-1.0.0.tgz，
         * 导致升级新版后一直跳过解包、DSH 插件页永久显示「异常 / 包不可用」。
         * 只迁移已知的 1.0.0 坏包，保留用户对其余版本的停用选择。
         */
        java.util.List<String> off = new java.util.ArrayList<>(disabledBundles(c));
        org.json.JSONObject depsObj = o.optJSONObject("dependencies");
        if (off.contains(MOBILE_UI_NAME)) {
            String depSpec = depsObj == null ? "" : depsObj.optString(MOBILE_UI_NAME, "");
            boolean staleUi = depSpec.endsWith("dsh-mobile-ui-1.0.0.tgz");
            if (staleUi) {
                off.remove(MOBILE_UI_NAME);
                setDisabled(c, off);
                deleteRecursively(new File(profileDir, DISABLED_DIR + "/" + MOBILE_UI_NAME));
                bad.append("已解除旧版 dsh-mobile-ui 停用并重装新版；");
            }
        }
        final String[][] activePlugins = activeBundledPlugins();
        if (IS_SU && !off.isEmpty()) {
            boolean offChanged = false;
            for (String[] spec : activePlugins) {
                String tgzName = spec[0], pkgName = spec[1];
                if (!off.contains(pkgName) || MOBILE_UI_NAME.equals(pkgName)) continue;
                String depSpec = depsObj == null ? "" : depsObj.optString(pkgName, "");
                boolean stale = depSpec.isEmpty() || !depSpec.endsWith(tgzName);
                if (stale) {
                    off.remove(pkgName);
                    offChanged = true;
                    deleteRecursively(new File(profileDir, DISABLED_DIR + "/" + pkgName));
                    bad.append("已解除旧版 ").append(pkgName).append(" 停用并重装新版；");
                }
            }
            if (offChanged) setDisabled(c, off);
        }
        for (String[] spec : activePlugins) {
            String tgzName = spec[0], pkgName = spec[1];
            if (off.contains(pkgName)) continue;
            File destDir = new File(profileDir, "node_modules/" + pkgName);
            // 清理可能残留在 .dsh-disabled 里的旧目录，避免混淆
            deleteRecursively(new File(profileDir, DISABLED_DIR + "/" + pkgName));
            /*
             * 版本也要比（2026-11-26）：只验"文件齐不齐"的话，App 带了新版插件
             * 也永远装的是旧的 —— dsh-mobile-ui 这种"更新插件即修界面"的包
             * 就完全失效了。tgz 文件名里带版本（pkg-1.0.0.tgz），两边一比即可。
             */
            String wantVer = tgzVersion(tgzName);
            String haveVer = pluginInstalledVersion(destDir);
            boolean versionChanged = wantVer != null && !wantVer.equals(haveVer);
            boolean mobileUi = MOBILE_UI_NAME.equals(pkgName);
            if (mobileUi && new File(destDir, "lib/client.js").length() == 0) versionChanged = true;
            if (pluginIntegrityProblem(destDir) != null || versionChanged) {
                try {
                    if (mobileUi) {
                        replaceMobileUi(c, tgzName, destDir, wantVer);
                    } else {
                        deleteRecursively(destDir);
                        if (!destDir.mkdirs()) throw new java.io.IOException("建不了目录");
                        extractPluginPackage(c, tgzName, destDir);
                    }
                    // 移除同包名的旧 tgz 文件，避免 profile 目录里同时残留 1.0.0 / 1.0.1 / 1.0.2
                    File[] oldTgzs = profileDir.listFiles();
                    if (oldTgzs != null) {
                        String prefix = pkgName + "-";
                        for (File ot : oldTgzs) {
                            String fn = ot.getName();
                            if (fn.startsWith(prefix) && fn.endsWith(".tgz") && !fn.equals(tgzName)) {
                                //noinspection ResultOfMethodCallIgnored
                                ot.delete();
                            }
                        }
                    }
                    if (versionChanged) {
                        bad.append(pkgName).append(' ').append(haveVer)
                           .append(" → ").append(wantVer).append(" 已重装；");
                    }
                    File tgzCopy = new File(profileDir, tgzName);
                    if (!tgzCopy.isFile() || tgzCopy.length() == 0) {
                        try (InputStream in = c.getAssets().open(tgzName);
                             OutputStream os = new FileOutputStream(tgzCopy)) {
                            byte[] buf = new byte[8192];
                            int n;
                            while ((n = in.read(buf)) > 0) os.write(buf, 0, n);
                        }
                    }
                    extracted++;
                } catch (Throwable t) {
                    failed++;
                    bad.append(pkgName).append(" 解包失败（").append(t).append("）；");
                    continue;
                }
            }
            try {
                if (registerBundle(o, pkgName, tgzName)) registered++;
            } catch (Throwable t) {
                failed++;
                bad.append(pkgName).append(" 注册失败（").append(t).append("）；");
            }
            /*
             * ★ 每条 file: 依赖都必须真的有那个文件（2026-11-09 用户报告 P1-2）。
             *
             * 报告现场：profile/package.json 写 `file:./dsh-phone-1.0.4.tgz`，
             * 而目录里只有 1.0.2 —— 于是 `dsh plugin add <任何插件>` 全部报
             * "Could not install from ... as it does not exist"，所有插件操作被卡死，
             * 用户只能自己手改 JSON。根因是"目录完好时不补 tgz"这条捷径。
             * 现在无论如何都保证 tgz 在（从 assets 补，几 KB~几十 KB，很快）。
             */
            try {
                if (copyTgzIfMissing(c, profileDir, tgzName)) extracted++;
            } catch (Throwable t) {
                bad.append(tgzName).append(" 补拷失败（").append(t).append("）；");
            }
            if (pluginIntegrityProblem(destDir) == null) okCount++;
        }
        /*
         * 再把**所有** file: 依赖扫一遍：指向不存在文件的条目一律处理掉
         * （我们自己的 tgz 上面已补齐；别的插件的 tgz 丢了就删掉这条依赖，
         *  否则 npm 的依赖树永远解不开，用户装什么插件都失败）。
         */
        int depsFixed = fixProfileFileDeps(profileDir, o);
        if (depsFixed > 0) {
            registered++;
            bad.append("清掉 ").append(depsFixed).append(" 条失效的 file: 依赖；");
        }
        if (seededProfile || registered > 0 || extracted > 0) {
            try {
                byte[] outBytes = o.toString(2).getBytes(StandardCharsets.UTF_8);
                // 先留备份再原子写，绝不因中途被杀截断用户 package.json
                if (pkgJson.isFile() && pkgJson.length() > 0) {
                    File bak = new File(profileDir, "package.json.bak");
                    try (InputStream in = new java.io.FileInputStream(pkgJson);
                         OutputStream bos = new FileOutputStream(bak)) {
                        byte[] b = new byte[4096];
                        int n;
                        while ((n = in.read(b)) > 0) bos.write(b, 0, n);
                    } catch (Throwable ignore) { }
                }
                File tmp = new File(profileDir, "package.json.tmp");
                try (OutputStream os = new FileOutputStream(tmp)) {
                    os.write(outBytes);
                    os.flush();
                }
                if (!tmp.renameTo(pkgJson)) {
                    try (OutputStream os = new FileOutputStream(pkgJson)) {
                        os.write(outBytes);
                    }
                    //noinspection ResultOfMethodCallIgnored
                    tmp.delete();
                }
            } catch (Throwable t) {
                failed++;
                bad.append("写 package.json 失败（").append(t).append("）；");
            }
        }
        StringBuilder sb = new StringBuilder("自带插件 ").append(activePlugins.length)
                .append(" 个：完好 ").append(okCount)
                .append("，本次补装 ").append(extracted)
                .append("、补注册 ").append(registered);
        if (failed > 0) sb.append("，失败 ").append(failed);
        if (bad.length() > 0) sb.append("（").append(bad).append("）");
        return sb.toString();
    }

    // 仅替换随包 UI。先解包验收，再在同一目录改名，失败时原版本仍可用。
    private static void replaceMobileUi(Context c, String archive, File dest, String version) throws Exception {
        File stage = new File(dest.getParentFile(), ".tdsh-ui-stage");
        File previous = new File(dest.getParentFile(), ".tdsh-ui-previous");
        if (previous.exists() && !dest.exists() && !previous.renameTo(dest))
            throw new java.io.IOException("无法恢复旧版界面插件");
        deleteRecursively(stage);
        if (!stage.mkdirs()) throw new java.io.IOException("无法建立界面暂存目录");
        try {
            extractPluginPackage(c, archive, stage);
            if (pluginIntegrityProblem(stage) != null || version == null ||
                    !version.equals(pluginInstalledVersion(stage)) ||
                    new File(stage, "lib/client.js").length() == 0)
                throw new java.io.IOException("界面插件内容不完整");
            if (previous.exists()) deleteRecursively(previous);
            boolean replacing = dest.exists();
            if (replacing && !dest.renameTo(previous)) throw new java.io.IOException("无法暂存旧界面");
            if (!stage.renameTo(dest)) {
                if (replacing && !previous.renameTo(dest)) throw new java.io.IOException("原界面保留在暂存目录");
                throw new java.io.IOException("未能切换界面插件");
            }
            if (replacing) deleteRecursively(previous);
        } finally {
            if (stage.exists()) deleteRecursively(stage);
        }
    }

    /** profile 目录里缺哪个随包 tgz 就从 assets 补一份；返回 true = 补了。 */
    static boolean copyTgzIfMissing(Context c, File profileDir, String tgzName) {
        File dst = new File(profileDir, tgzName);
        if (dst.isFile() && dst.length() > 0) return false;
        try (InputStream in = c.getAssets().open(tgzName);
             OutputStream os = new FileOutputStream(dst)) {
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) > 0) os.write(buf, 0, n);
            return true;
        } catch (Throwable t) {
            android.util.Log.w("DSH_ENV", "补拷 tgz 失败: " + tgzName, t);
            return false;
        }
    }

    /**
     * 清掉 profile 里**指向不存在文件**的 {@code file:./xxx.tgz} 依赖。
     *
     * <p>为什么必须清（2026-11-09 用户报告 P1-2）：npm 解析依赖树时看到
     * {@code file:./dsh-phone-1.0.4.tgz} 但文件不在，会直接抛
     * "Could not install from ... as it does not exist"，而且这个错误**与被装的插件无关** ——
     * 用户装任何插件都失败，只能手改 package.json。
     *
     * <p>被清掉的包名同时从 {@code dsh.profile.bundles} 里摘掉，
     * 免得启动时"加载一个不存在的包"再报一轮错。
     *
     * @return 清掉的条数
     */
    static int fixProfileFileDeps(File profileDir, org.json.JSONObject o) {
        int fixed = 0;
        try {
            org.json.JSONObject deps = o.optJSONObject("dependencies");
            if (deps == null) return 0;
            // 反推容器 rootfs 根，供解析 `file:/root/...` 等容器内绝对路径
            File rootfs = null;
            try {
                // profileDir = <base>/rootfs/root/.dsh/profiles/web
                File p = profileDir;
                for (int up = 0; up < 5 && p != null; up++) {
                    if ("rootfs".equals(p.getName())) { rootfs = p; break; }
                    p = p.getParentFile();
                }
            } catch (Throwable ignore) { }
            java.util.List<String> drop = new java.util.ArrayList<>();
            java.util.Iterator<String> it = deps.keys();
            while (it.hasNext()) {
                String name = it.next();
                String spec = deps.optString(name, "");
                if (!spec.startsWith("file:")) continue;
                String rel = spec.substring(5);
                // 已经正确装进 node_modules 的第三方插件，绝不误删！
                File installedPkg = new File(profileDir, "node_modules/" + name + "/package.json");
                if (installedPkg.isFile() && installedPkg.length() > 0) continue;
                File f;
                if (rel.startsWith("/")) {
                    // 容器内绝对路径（如 /root/... 或 /sdcard/...）
                    File hostAbs = new File(rel);
                    File inRootfs = rootfs != null ? new File(rootfs, rel.substring(1)) : null;
                    if (hostAbs.exists()) f = hostAbs;
                    else if (inRootfs != null && inRootfs.exists()) f = inRootfs;
                    else f = hostAbs;
                } else {
                    while (rel.startsWith("./")) rel = rel.substring(2);
                    f = new File(profileDir, rel);
                }
                // 同时兼容文件（.tgz）与目录（本地目录插件），仅真正缺失时才清理
                boolean exists = f.isDirectory() || (f.isFile() && f.length() > 0);
                if (!exists) drop.add(name);
            }
            for (String name : drop) {
                deps.remove(name);
                fixed++;
            }
            if (!drop.isEmpty()) {
                org.json.JSONObject dsh = o.optJSONObject("dsh");
                org.json.JSONObject profile = dsh == null ? null : dsh.optJSONObject("profile");
                org.json.JSONArray bundles = profile == null ? null : profile.optJSONArray("bundles");
                if (bundles != null) {
                    org.json.JSONArray keep = new org.json.JSONArray();
                    for (int i = 0; i < bundles.length(); i++) {
                        String b = bundles.optString(i);
                        if (!drop.contains(b)) keep.put(b);
                    }
                    profile.put("bundles", keep);
                }
            }
        } catch (Throwable t) {
            android.util.Log.w("DSH_ENV", "修 profile file: 依赖失败", t);
        }
        return fixed;
    }

    /** 随包插件清单（{tgz 文件名, 包名}）—— Hooks 体检表要用，给的是副本。 */
    public static String[][] bundledPlugins() {
        String[][] src = activeBundledPlugins();
        String[][] copy = new String[src.length][];
        for (int i = 0; i < src.length; i++) copy[i] = src[i].clone();
        return copy;
    }

    /**
     * 一个插件目录"能不能被 DSH 正常加载"。
     *
     * @return null = 完好；否则是一句人话，说明缺什么
     */
    public static String pluginIntegrityProblem(File dir) {
        if (dir == null) return "目录未知";
        if (!dir.isDirectory()) return "目录不在了";
        File pkg = new File(dir, "package.json");
        if (!pkg.isFile() || pkg.length() == 0) return "package.json 丢了";
        org.json.JSONObject o;
        try {
            o = new org.json.JSONObject(readText(pkg));
        } catch (Throwable t) {
            return "package.json 不是合法 JSON";
        }
        if (o.optString("name", "").isEmpty()) return "package.json 没写名字";
        String main = o.optString("main", "index.js");
        if (!new File(dir, main).isFile()) return main + " 不在";
        org.json.JSONObject dsh = o.optJSONObject("dsh");
        org.json.JSONObject bundle = dsh == null ? null : dsh.optJSONObject("bundle");
        String patch = bundle == null ? null : bundle.optString("patch", null);
        if (patch != null && !patch.isEmpty() && !new File(dir, patch).isFile()) return patch + " 不在";
        return null;
    }

    /**
     * 从 tarball 名里取版本：{@code dsh-mobile-ui-1.0.0.tgz} → {@code 1.0.0}。
     * 取不到返回 null（那种情况退回"只看文件在不在"的旧判据）。
     */
    static String tgzVersion(String tgzName) {
        if (tgzName == null) return null;
        String s = tgzName.endsWith(".tgz") ? tgzName.substring(0, tgzName.length() - 4) : tgzName;
        int i = s.lastIndexOf('-');
        if (i < 0 || i == s.length() - 1) return null;
        return s.substring(i + 1);
    }

    /** 已安装插件目录里 package.json 的版本；读不到返回空串。 */
    static String pluginInstalledVersion(File dir) {
        try {
            File pkg = new File(dir, "package.json");
            if (!pkg.isFile()) return "";
            return new org.json.JSONObject(readText(pkg)).optString("version", "");
        } catch (Throwable t) {
            return "";
        }
    }

    /**
     * 解一个随包插件的 tgz 到 {@code destDir}（只认 {@code package/} 前缀，防目录穿越）。
     *
     * @return 解出来的文件数
     */
    public static int extractPluginPackage(Context c, String tgzName, File destDir) throws Exception {
        String destPath = destDir.getCanonicalPath();
        int files = 0;
        try (InputStream raw = c.getAssets().open(tgzName);
             java.util.zip.GZIPInputStream gz = new java.util.zip.GZIPInputStream(raw, 1 << 16);
             org.apache.commons.compress.archivers.tar.TarArchiveInputStream tin =
                     new org.apache.commons.compress.archivers.tar.TarArchiveInputStream(gz)) {
            org.apache.commons.compress.archivers.tar.TarArchiveEntry e;
            byte[] buf = new byte[1 << 16];
            while ((e = tin.getNextEntry()) != null) {
                String name = e.getName();
                if (!name.startsWith("package/")) continue;      // npm tarball 的外层目录
                String rel = name.substring("package/".length());
                if (rel.isEmpty()) continue;
                File out = new File(destDir, rel);
                if (!out.getCanonicalPath().startsWith(destPath)) continue;
                if (e.isDirectory()) {
                    //noinspection ResultOfMethodCallIgnored
                    out.mkdirs();
                    try { Os.chmod(out.getAbsolutePath(), 0755); } catch (Throwable ignore) { }
                } else {
                    File parent = out.getParentFile();
                    if (parent != null) {
                        //noinspection ResultOfMethodCallIgnored
                        parent.mkdirs();
                        try { Os.chmod(parent.getAbsolutePath(), 0755); } catch (Throwable ignore) { }
                    }
                    try (OutputStream os = new FileOutputStream(out)) {
                        int n;
                        while ((n = tin.read(buf)) > 0) os.write(buf, 0, n);
                    }
                    try { Os.chmod(out.getAbsolutePath(), 0644); } catch (Throwable ignore) { }
                    files++;
                }
            }
        }
        return files;
    }

    /**
     * 把一个随包插件登记进 profile：{@code dependencies} + {@code dsh.profile.bundles}。
     *
     * <p><b>只补不改</b>：已经存在的条目原样留着，别人的条目一个不碰。
     * 这是"能自愈"和"把用户插件搞坏"之间的分界线。
     *
     * @return true = 这次确实补了东西（调用方据此决定要不要写回文件）
     */
    public static boolean registerBundle(org.json.JSONObject o, String pkgName, String tgzName)
            throws org.json.JSONException {
        boolean changed = false;
        org.json.JSONObject deps = o.optJSONObject("dependencies");
        if (deps == null) {
            deps = new org.json.JSONObject();
            o.put("dependencies", deps);
            changed = true;
        }
        String want = "file:./" + tgzName;
        if (!deps.has(pkgName) || !want.equals(deps.optString(pkgName))) {
            deps.put(pkgName, want);
            changed = true;
        }
        org.json.JSONObject dsh = o.optJSONObject("dsh");
        if (dsh == null) {
            dsh = new org.json.JSONObject();
            o.put("dsh", dsh);
            changed = true;
        }
        org.json.JSONObject profile = dsh.optJSONObject("profile");
        if (profile == null) {
            profile = new org.json.JSONObject();
            dsh.put("profile", profile);
            changed = true;
        }
        org.json.JSONArray bundles = profile.optJSONArray("bundles");
        if (bundles == null) {
            bundles = new org.json.JSONArray();
            profile.put("bundles", bundles);
            changed = true;
        }
        boolean has = false;
        for (int i = 0; i < bundles.length(); i++) {
            if (pkgName.equals(bundles.optString(i))) {
                has = true;
                break;
            }
        }
        if (!has) {
            bundles.put(pkgName);
            changed = true;
        }
        return changed;
    }

    /**
     * 把「桌宠」插件从容器里摘掉 —— 它的宿主已经被删了，留着只会白烧电。
     *
     * <h3>为什么必须做（2026-10-21 用户报"用久了发烫"）</h3>
     * 桌宠的显示层（{@code PetOverlayHost}）已经按用户要求删掉了，但**插件本身还在容器里**：
     * 它每隔一两百毫秒改一次 {@code /sdcard/.dsh-phone/pet-overlay.json}，等宿主来读。
     * 宿主没了，这些写盘就全是白费 —— 而每一次写都要穿过 proot（ptrace 拦截，
     * 系统调用成本约 3 倍），正好是持续发热的来源之一。
     * 实测证据：每次 DSH 启动后那份 json 的修改时间都会刷新。
     *
     * <p>所以从 profile 的 {@code dependencies} 与 {@code dsh.profile.bundles} 里摘掉
     * {@code dsh-pet*} 这两个字段。**只动这两个名字**，别的插件一个不碰；
     * 改之前把原文件备份成 {@code package.json.bak-pet}，用户想恢复随时能恢复。
     *
     * @return 给人看的一句话；没什么可做时返回 null
     */
    public static String disablePetPlugin(File base) {
        File profileDir = new File(base, "rootfs/root/.dsh/profiles/web");
        File pkgJson = new File(profileDir, "package.json");
        if (!pkgJson.exists()) return null;
        try {
            String text = readText(pkgJson);
            org.json.JSONObject o = new org.json.JSONObject(text);
            boolean changed = false;

            org.json.JSONObject deps = o.optJSONObject("dependencies");
            if (deps != null) {
                java.util.List<String> drop = new java.util.ArrayList<>();
                java.util.Iterator<String> it = deps.keys();
                while (it.hasNext()) {
                    String k = it.next();
                    if (k.contains("dsh-pet")) drop.add(k);
                }
                for (String k : drop) { deps.remove(k); changed = true; }
            }

            org.json.JSONObject dsh = o.optJSONObject("dsh");
            org.json.JSONObject profile = dsh == null ? null : dsh.optJSONObject("profile");
            org.json.JSONArray bundles = profile == null ? null : profile.optJSONArray("bundles");
            if (bundles != null) {
                org.json.JSONArray keep = new org.json.JSONArray();
                for (int i = 0; i < bundles.length(); i++) {
                    String n = bundles.optString(i, "");
                    if (n.contains("dsh-pet")) { changed = true; continue; }
                    keep.put(n);
                }
                if (changed) profile.put("bundles", keep);
            }
            if (!changed) return null;

            // 备份（只在第一次覆盖时留，别把原备份冲掉）
            File bak = new File(profileDir, "package.json.bak-pet");
            if (!bak.exists()) {
                try (java.io.OutputStream os = new java.io.FileOutputStream(bak)) {
                    os.write(text.getBytes(StandardCharsets.UTF_8));
                }
            }
            try (java.io.OutputStream os = new java.io.FileOutputStream(pkgJson)) {
                os.write(o.toString(2).getBytes(StandardCharsets.UTF_8));
            }
            return "已从容器里摘掉桌宠插件（省电；原配置备份在 package.json.bak-pet）";
        } catch (Throwable t) {
            return "摘桌宠插件失败（不影响其它功能）：" + t;
        }
    }

    // ══════════ 插件自救：停用某个插件 / 安全模式 ══════════
    //
    // 【为什么必须有这套东西】真机事故：用户装了两个**为 DSH 0.1.x 写的**第三方插件
    // （dsh-speech / dsh-mobile-gateway），它们的客户端声明
    // `inject = ["slots", "settingsScope"]` —— 而 `settingsScope` 这个服务名在 DSH 0.2
    // 里已经改成了 settings / settingsSchema。服务等不到，前端**永远停在 pending**，
    // 整个 GUI 起不来（白屏或 "Failed to load plugins"）。
    //
    // 而 App 在"服务就绪"后会把状态栏收起来 —— 用户连「重试」都点不到，
    // 唯一出路是卸载重装（等于把 150MB 容器再下一遍）。
    //
    // 所以要有"从 App 侧把坏插件摘掉"的能力：直接改 profile 的 bundles
    // （那才是真正决定加载谁的地方），被摘掉的记在 App 自己的 prefs 里，可一键恢复。

    /** 安全模式只加载这些：两个官方包 + 自带插件。 */
    private static final String[] SAFE_BUNDLES = {
            "@deepseek-ai/dsh-base", "@deepseek-ai/dsh-web-app",
            PHONE_PLUGIN_NAME, PHONE_FILES_NAME
    };

    /**
     * 安全名单（官方 + 自带）—— 给 {@code PluginMsg.parse} 和 MainActivity 共用。
     *
     * <p>只此一份：以前 MainActivity 里另抄了一遍同样的四个名字，
     * 改名单时两边容易走散。
     * <p>Tdsh—su 下把全部随包插件纳入安全名单，防止自动安全模式把自带插件误当第三方停掉。
     */
    public static java.util.List<String> safeBundles() {
        if (!IS_SU) return java.util.Arrays.asList(SAFE_BUNDLES);
        java.util.LinkedHashSet<String> all = new java.util.LinkedHashSet<>(java.util.Arrays.asList(SAFE_BUNDLES));
        for (String[] spec : activeBundledPlugins()) all.add(spec[1]);
        return new java.util.ArrayList<>(all);
    }

    private static final String KEY_DISABLED = "disabled_bundles";
    /** 停用时把"依赖声明"也记下来（恢复时要照原样写回 dependencies）。 */
    private static final String KEY_DISABLED_SPECS = "disabled_bundle_specs";
    /** 被停用的插件包挪到这里 —— 目录都不在了，DSH 就没法把它加载回来。 */
    private static final String DISABLED_DIR = "node_modules/.dsh-disabled";

    /** profile 的 package.json —— 决定"加载哪些插件"的就是它。 */
    public static File profilePkg(Context c) {
        return new File(base(c), "rootfs/root/.dsh/profiles/web/package.json");
    }

    /** profile 的 patch 层 —— 模型路由（provider / model）就写在这里面。 */
    private static File profilePatch(Context c) {
        return new File(base(c), "rootfs/root/.dsh/profiles/web/cordis.patch.yml");
    }

    /**
     * 当前配的模型路由（provider / model），给报告用。
     *
     * <p>为什么要记：用户反馈"压缩上下文时报
     * {@code gateway/internal: …imageRequestPricing is not a function}"。
     * 追到 DSH 内核后发现，这个错只会在**某个 provider 的适配器没实现
     * {@code imageRequestPricing}** 时出现（DSH 自带的两个适配器都实现了，
     * 详见 CHANGELOG v0.2.8.3）。所以"这台机器配的是哪个 provider"就是定位的关键 ——
     * 它写在 {@code cordis.patch.yml} 里，App 直接读得到，顺手记进报告。
     *
     * <p>**只记 provider / model 这类标识，不碰任何凭据**（凭据在
     * {@code .credentials.yaml}，我们不读它）。
     */
    public static String modelRoutes(Context c) {
        try {
            File f = profilePatch(c);
            if (!f.exists()) return "（读不到 cordis.patch.yml）";
            java.util.List<String> routes = new java.util.ArrayList<>();
            String provider = null;
            String model = null;
            for (String raw : readText(f).split("\n")) {
                String line = raw.trim();
                if (line.startsWith("provider:")) {
                    if (provider != null) routes.add(provider + "/" + (model == null ? "?" : model));
                    provider = unquote(line.substring("provider:".length()));
                    model = null;
                } else if (line.startsWith("model:") && provider != null) {
                    model = unquote(line.substring("model:".length()));
                }
            }
            if (provider != null) routes.add(provider + "/" + (model == null ? "?" : model));
            return routes.isEmpty() ? "（没写 provider，用默认）" : String.join("、", routes);
        } catch (Throwable t) {
            return "（读取失败：" + t.getClass().getSimpleName() + "）";
        }
    }

    /**
     * {@code cordis.patch.yml} 里"插"进来的插件（App 停不了它们，只能报给用户看）。
     *
     * <h3>为什么必须把它们摊出来</h3>
     * "加载哪些插件"**不止** profile 的 {@code dsh.profile.bundles} 一处（DSH 0.2 的
     * profile 是分层 patch 组合出来的）：
     * <pre>
     *   ~/.dsh/profiles/web/package.json   dsh.profile.bundles   ← App 一直只认这里
     *   ~/.dsh/profiles/web/cordis.patch.yml   - insert: [{id, name}]  ← 也能挂插件
     *   ~/.dsh/cordis.patch.yml                同上，而且对**所有** profile 生效
     * </pre>
     * 用户反馈过"界面起不来，但 profile 里只有 4 个插件、没有第三方可停"——
     * 因为插件是写在 patch 层里的：App 的自救看不到它们，那句"问题不在插件上"
     * 就成了误导。这里把名字读出来放进面板/日志，至少让排查有的放矢。
     *
     * <p>**只读、不改**：动 patch 层要理解 DSH 的组合规则（insert / id 定向覆盖 /
     * {@code !!js} 表达式），猜错了会把用户整个 profile 弄坏 —— 那不是 App 该做的，
     * 所以只在面板里如实说"要停得自己改那个文件"。
     *
     * @return "、" 连接的包名（没有则空串）
     */
    public static String patchLayerPlugins(Context c) {
        java.util.LinkedHashSet<String> names = new java.util.LinkedHashSet<>();
        try {
            for (File f : new File[]{ profilePatch(c), homePatch(c) }) {
                if (f == null || !f.exists()) continue;
                for (String raw : readText(f).split("\n")) {
                    String line = raw.trim();
                    if (line.startsWith("- ")) line = line.substring(2).trim();
                    if (!line.startsWith("name:")) continue;
                    String v = unquote(line.substring("name:".length()));
                    // package.json / YAML 里可能出现别的 name:（比如系统提示词的名字），
                    // 只留下"像 npm 包名、又不是官方那几件"的
                    if (v.isEmpty() || v.contains(" ") || !looksLikePackageName(v)) continue;
                    if (SAFE_BUNDLES.length > 0 && safeBundles().contains(v)) continue;
                    names.add(v);
                }
            }
        } catch (Throwable ignore) { }
        return String.join("、", names);
    }

    /** 家目录那一层 patch（对所有 profile 生效）。 */
    private static File homePatch(Context c) {
        return new File(base(c), "rootfs/root/.dsh/cordis.patch.yml");
    }

    private static String unquote(String s) {
        String v = s == null ? "" : s.trim();
        if (v.length() >= 2 && (v.charAt(0) == '"' || v.charAt(0) == '\'')
                && v.charAt(v.length() - 1) == v.charAt(0)) {
            v = v.substring(1, v.length() - 1);
        }
        return v;
    }

    /** 当前 profile 里登记的 bundle 列表（读不到返回空表）。 */
    public static java.util.List<String> profileBundles(Context c) {
        java.util.List<String> out = new java.util.ArrayList<>();
        try {
            File f = profilePkg(c);
            if (!f.exists()) return out;
            org.json.JSONObject dsh = new org.json.JSONObject(readText(f)).optJSONObject("dsh");
            org.json.JSONObject prof = dsh == null ? null : dsh.optJSONObject("profile");
            org.json.JSONArray b = prof == null ? null : prof.optJSONArray("bundles");
            for (int i = 0; b != null && i < b.length(); i++) out.add(b.optString(i));
        } catch (Throwable ignore) { }
        return out;
    }

    /**
     * 从**磁盘上**找出所有可能是"肇事者"的第三方插件名字。
     *
     * <h3>为什么不能只看 profile.bundles（真机事故）</h3>
     * 用户（小米 25091RP04C）装了个插件之后 App 直接进不去。日志里点名的是
     * `dsh-agnes-multimodal-fixed`，但那个名字**不在 profile.bundles 里** ——
     * 它是通过 `cordis.patch.yml` 或别的路径被加载的。
     * 结果自动自救连续两次都"停用 0 个"（因为 {@link #disableBundles} 当时只认
     * bundles 里的名字），撞到上限后放弃，用户就一直卡在报错页。
     *
     * <p>所以这里把"可能加载插件的三个地方"都扫一遍：
     * <ol>
     *   <li>profile 的 `package.json` → `dsh.profile.bundles`（正常安装的插件在这里）；</li>
     *   <li>`cordis.patch.yml` 全文里的插件名（正则捞 `@scope/name` 与 `dsh-xxx`）；</li>
     *   <li>`node_modules/` 下的实际包目录（前面两处都没登记、但文件确实躺在那儿）。</li>
     * </ol>
     * 官方包与自带插件（{@link #SAFE_BUNDLES}）一律排除 —— 停它们没有意义。
     *
     * <p>纯文件读取，不改任何东西；调用方决定要停谁。
     */
    public static java.util.List<String> discoverThirdParty(Context c) {
        java.util.LinkedHashSet<String> out = new java.util.LinkedHashSet<>();
        try {
            // ① profile.bundles
            for (String b : profileBundles(c)) if (!isSafeBundle(b)) out.add(b);

            // ② cordis.patch.yml 里出现的**包名** + 每个条目的 **id**
            //
            // 为什么 id 也要收：有的插件是 `- id: agnes-multimodal` 这样挂进来的，
            // id 里没有包名，只按包名过滤会漏掉它 —— 而漏掉就是"重启多少次都没用"。
            // `llm-pi-ai` 是我们自己写的中转站条目，绝不能停（摘了模型配置就没了）。
            try {
                File patch = profilePatch(c);
                if (patch.exists()) {
                    String yml = readText(patch);
                    for (String n : PluginMsg.pluginNamesIn(yml, safeBundles())) {
                        out.add(n);
                    }
                    for (String id : PluginMsg.entryIdsIn(yml)) {
                        if (Relay.PI_AI_ENTRY_ID.equals(id)) continue;   // 中转站那条，永远不动
                        if (!isSafeBundle(id)) out.add(id);
                    }
                }
            } catch (Throwable ignore) { }

            // ③ node_modules 下的实际目录
            //
            // ⚠️ 这里**必须**用 looksLikeDshPlugin 过滤，不能"见到目录就当插件"。
            // 上一版就是那样：第三方插件自带的**普通依赖**（lodash 之类）也会被当成
            // "插件"收进来，于是面板上冒出几百个根本不是插件的东西。
            // 用户报的"怎么这么多插件"里，这是 App 侧唯一能产生大数字的地方
            // （另一个"200 多个"是 DSH 自己的官方依赖包，见 docs/第三方插件清单.md）。
            try {
                File nm = new File(profilePkg(c).getParentFile(), "node_modules");
                File[] kids = nm.listFiles();
                if (kids != null) {
                    for (File k : kids) {
                        String n = k.getName();
                        if (n.startsWith(".")) continue;            // .bin / .dsh-disabled / .pnpm
                        if (n.startsWith("@")) {                     // scope 目录
                            File[] sub = k.listFiles();
                            if (sub == null) continue;
                            for (File s : sub) {
                                String full = n + "/" + s.getName();
                                if (isSafeBundle(full)) continue;
                                if (looksLikeDshPlugin(s)) out.add(full);
                            }
                        } else if (!isSafeBundle(n) && looksLikeDshPlugin(k)) {
                            out.add(n);
                        }
                    }
                }
            } catch (Throwable ignore) { }
        } catch (Throwable ignore) { }
        return new java.util.ArrayList<>(out);
    }

    /**
     * 这个 node_modules 目录到底是不是一个 **DSH 插件**。
     *
     * <p>判据（任一成立即可，全部来自 DSH 的发布约定）：
     * <ul>
     *   <li>{@code keywords} 里有 {@code dsh-plugin} —— 官方发现机制就是找这个标签；</li>
     *   <li>声明了 {@code dsh.bundle}（host 侧 patch）；</li>
     *   <li>声明了 {@code dsh.client}（浏览器侧注入）。</li>
     * </ul>
     *
     * <p>为什么要判：第三方插件会把自己的普通依赖装进**同一个** node_modules，
     * 那些包不是插件，不该出现在插件管理里，更不该被安全模式当成可疑对象。
     */
    private static boolean looksLikeDshPlugin(File dir) {
        try {
            File pj = new File(dir, "package.json");
            if (!pj.isFile() || pj.length() > 512 * 1024) return false;
            String t = readText(pj);
            if (t == null) return false;
            org.json.JSONObject o = new org.json.JSONObject(t);
            org.json.JSONArray kw = o.optJSONArray("keywords");
            for (int i = 0; kw != null && i < kw.length(); i++) {
                if ("dsh-plugin".equals(kw.optString(i))) return true;
            }
            org.json.JSONObject dsh = o.optJSONObject("dsh");
            return dsh != null && (dsh.has("bundle") || dsh.has("client"));
        } catch (Throwable t) {
            return false;
        }
    }

    /** 是不是"官方包 / 自带插件"（这些不该被安全模式停掉）。 */
    private static boolean isSafeBundle(String name) {
        if (name == null || name.isEmpty()) return true;
        for (String s : SAFE_BUNDLES) if (s.equals(name)) return true;
        if (IS_SU) {
            for (String[] spec : activeBundledPlugins()) {
                if (spec[1].equals(name)) return true;
            }
        }
        // 官方两个包的任何子路径也算官方
        return name.startsWith("@deepseek-ai/");
    }

    /** 被我们停用的 bundle（存 App 的 prefs，不往 DSH 的配置里塞自定义字段）。 */
    public static java.util.List<String> disabledBundles(Context c) {
        java.util.List<String> out = new java.util.ArrayList<>();
        try {
            String s = c.getSharedPreferences(PhoneBridge.PREFS, Context.MODE_PRIVATE)
                    .getString(KEY_DISABLED, "");
            if (s != null && !s.isEmpty()) {
                org.json.JSONArray a = new org.json.JSONArray(s);
                for (int i = 0; i < a.length(); i++) out.add(a.optString(i));
            }
        } catch (Throwable ignore) { }
        return out;
    }

    private static void setDisabled(Context c, java.util.List<String> list) {
        try {
            c.getSharedPreferences(PhoneBridge.PREFS, Context.MODE_PRIVATE).edit()
                    .putString(KEY_DISABLED, new org.json.JSONArray(list).toString()).apply();
        } catch (Throwable ignore) { }
    }

    /** 安全模式是否生效中（即：有插件被我们摘掉了）。 */
    public static boolean safeModeActive(Context c) {
        return !disabledBundles(c).isEmpty();
    }

    /**
     * 某个被停用的插件，**它的文件现在在哪**（给「插件安全模式」页展示）。
     *
     * <p>为什么要把这件事摊给用户看：用户反馈"开了安全模式之后插件直接没了，
     * 但文件还在"。真相是 —— 我们只把 {@code node_modules/<包名>} 挪进了
     * {@code node_modules/.dsh-disabled/}（所以 DSH 加载不到它了），
     * 而 **pnpm 的共享商店 {@code node_modules/.pnpm/} 里还留着一份真身**：
     * 那是包管理器自己的缓存，不跟着我们挪。所以"文件还在"是正常的，
     * 但用户看不到这个解释，就会以为没停干净或者恢复不了。
     */
    public static String pluginFileState(Context c, String name) {
        try {
            File nm = new File(profilePkg(c).getParentFile(), "node_modules");
            File grave = new File(new File(nm, ".dsh-disabled"), name);
            File orig = new File(nm, name);
            int store = pnpmStoreCopies(nm, name);
            StringBuilder sb = new StringBuilder();
            // exists() 会跟进链接：链接还在、目标没了时它也报 false，所以单独认一下
            sb.append(grave.exists() ? "已挪到 .dsh-disabled"
                    : (isSymlink(grave) ? "坟场里有个失效的链接" : "坟场里没有"));
            sb.append(" · 原位").append(orig.exists() ? "还在" : "已不在");
            if (store > 0) sb.append(" · pnpm 商店里还有 ").append(store).append(" 份");
            return sb.toString();
        } catch (Throwable t) {
            return "读不到文件状态";
        }
    }

    /** pnpm 商店里与这个包有关的目录数（也就是"文件还在"的那些）。 */
    private static int pnpmStoreCopies(File nodeModules, String name) {
        try {
            File store = new File(nodeModules, ".pnpm");
            if (!store.isDirectory()) return 0;
            String flat = name.replace('/', '+');          // @scope/name → @scope+name
            File[] kids = store.listFiles();
            if (kids == null) return 0;
            int n = 0;
            for (File k : kids) {
                String kn = k.getName();
                if (kn.equals(flat) || kn.startsWith(flat + "@")) n++;
            }
            return n;
        } catch (Throwable t) {
            return 0;
        }
    }

    /**
     * 彻底删除所有"被停用"的插件：坟场里的、原位的、以及 pnpm 商店里的副本，
     * 并把 App 里的停用记录一并抹掉。
     *
     * <p>这是**不可逆**操作（用户要的就是"别留文件"），所以界面上必须先确认。
     *
     * <h3>三处不能想当然的地方（都是复查时发现并改掉的）</h3>
     * <ol>
     *   <li><b>范围校验不能用 {@code getCanonicalPath()}</b>：pnpm 装出来的
     *       {@code node_modules/<包名>} 常常是**符号链接**，canonical 会解析到链接目标 ——
     *       目标在 node_modules 内时能过（走 {@code .pnpm/}），
     *       目标在外时（{@code file:../xxx}）就被判成"越界"而整条跳过。
     *       现在改成校验**父目录**（不解析叶子），叶子交给符号链接安全的删除去处理；
     *       跨目录的名字则由 {@link #looksLikePackageName} 挡掉。</li>
     *   <li><b>删不掉的项必须留在"待恢复"名单里</b>：早先的写法是无论成功失败都
     *       把停用记录清空 —— 万一某个包没删掉（名字畸形 / 权限），用户就得到
     *       "文件还在、但恢复入口没了"，正是这次要修的那种状态。</li>
     *   <li><b>只有真的删掉了，才从 profile 里抹掉名字</b>，否则那个包既不在
     *       bundle 列表里、文件又还在，谁也说不清它到底算不算装过。</li>
     * </ol>
     *
     * @return 真正处理掉的插件个数
     */
    public static int purgeDisabledPlugins(Context c) {
        java.util.List<String> dis = disabledBundles(c);
        if (dis.isEmpty()) return 0;
        java.util.List<String> purged = new java.util.ArrayList<>();
        java.util.List<String> kept = new java.util.ArrayList<>();
        try {
            File nm = new File(profilePkg(c).getParentFile(), "node_modules");
            File grave = new File(nm, ".dsh-disabled");
            File store = new File(nm, ".pnpm");
            String nmCanon = nm.getCanonicalPath() + File.separator;
            for (String name : dis) {
                try {
                    if (!looksLikePackageName(name)) {
                        android.util.Log.w("DSH_SAFEMODE", "包名不像包名，保留记录不动：" + name);
                        kept.add(name);
                        continue;
                    }
                    File target = new File(nm, name);
                    File graveTarget = new File(grave, name);
                    // 只看父目录：既挡住 ../.. 这类越界，又不会因为叶子是符号链接而误判
                    File p1 = target.getParentFile();
                    File p2 = graveTarget.getParentFile();
                    if (p1 == null || p2 == null
                            || !p1.getCanonicalPath().startsWith(nmCanon)
                            || !p2.getCanonicalPath().startsWith(nmCanon)) {
                        android.util.Log.w("DSH_SAFEMODE", "路径越界，保留记录不动：" + name);
                        kept.add(name);
                        continue;
                    }
                    deleteRecursively(graveTarget);                // 坟场里那份（是链接就只摘链接）
                    deleteRecursively(target);                     // 万一没挪走
                    String flat = name.replace('/', '+');
                    File[] kids = store.listFiles();
                    if (kids != null) {
                        for (File k : kids) {
                            String kn = k.getName();
                            if (kn.equals(flat) || kn.startsWith(flat + "@")) {
                                deleteRecursively(k);              // pnpm 商店里那份
                            }
                        }
                    }
                    purged.add(name);
                    android.util.Log.i("DSH_SAFEMODE", "已彻底删除 " + name);
                } catch (Throwable e) {
                    android.util.Log.w("DSH_SAFEMODE", "删除失败，保留记录：" + name, e);
                    kept.add(name);
                }
            }
            // 只有删成功的才清记录；没删掉的仍旧留在"待恢复"里（用户还能恢复或再试）
            setDisabled(c, kept);
            try {
                String specs = c.getSharedPreferences(PhoneBridge.PREFS, Context.MODE_PRIVATE)
                        .getString(KEY_DISABLED_SPECS, "{}");
                org.json.JSONObject sj = new org.json.JSONObject(specs);
                for (String x : purged) sj.remove(x);
                c.getSharedPreferences(PhoneBridge.PREFS, Context.MODE_PRIVATE).edit()
                        .putString(KEY_DISABLED_SPECS, sj.toString()).apply();
            } catch (Throwable ignore) { }
            // profile 里也只抹掉真的删掉了的那些
            try {
                File f = profilePkg(c);
                if (f.exists()) {
                    org.json.JSONObject o = new org.json.JSONObject(readText(f));
                    org.json.JSONObject dsh = o.optJSONObject("dsh");
                    org.json.JSONObject prof = dsh == null ? null : dsh.optJSONObject("profile");
                    org.json.JSONArray b = prof == null ? null : prof.optJSONArray("bundles");
                    if (b != null) {
                        org.json.JSONArray nb = new org.json.JSONArray();
                        for (int i = 0; i < b.length(); i++) {
                            if (!purged.contains(b.optString(i))) nb.put(b.optString(i));
                        }
                        prof.put("bundles", nb);
                    }
                    org.json.JSONObject deps = o.optJSONObject("dependencies");
                    if (deps != null) for (String n : purged) deps.remove(n);
                    try (OutputStream os = new FileOutputStream(f)) {
                        os.write(o.toString(2).getBytes(StandardCharsets.UTF_8));
                    }
                }
            } catch (Throwable ignore) { }
        } catch (Throwable t) {
            android.util.Log.w("DSH_SAFEMODE", "彻底删除失败", t);
        }
        return purged.size();
    }

    public static void report(Context c, String line) {
        if (line == null || line.isEmpty()) return;
        synchronized (Env.class) {
            try (OutputStream os = new FileOutputStream(new File(base(c), "report.txt"), true)) {
                os.write(line.getBytes(StandardCharsets.UTF_8));
            } catch (Throwable ignore) {
                // 报告写不进去不能影响主流程（磁盘满、目录被删都可能）
            }
        }
    }

    /**
     * 把运行报告（report.txt）末尾若干行复制到剪贴板。
     *
     * <p>存在的意义：App 的大量现场诊断都写在这个文件里 ——
     * 界面白屏后的自动重连、附件为什么没进去、自带插件的安装结果……
     * 而它在 App 私有目录里，用户既看不见也导不出来。
     * 没有这个入口，"让用户把日志发我"就只是一句空话。
     *
     * @return 给界面显示的一句话（成功/失败原因）
     */
    public static String copyReportToClipboard(Context c, int maxLines) {
        File f = new File(base(c), "report.txt");
        if (!f.exists()) return "还没有日志文件";
        try {
            // 文件可能很大（几十万行），从尾部倒着攒够行数就停
            java.util.ArrayDeque<String> lines = new java.util.ArrayDeque<>();
            try (java.io.BufferedReader br =
                         new java.io.BufferedReader(new java.io.InputStreamReader(
                                 new java.io.FileInputStream(f), StandardCharsets.UTF_8))) {
                String line;
                while ((line = br.readLine()) != null) {
                    lines.addLast(line);
                    while (lines.size() > maxLines) lines.removeFirst();
                }
            }
            String text = String.join("\n", lines);
            android.content.ClipboardManager cm = (android.content.ClipboardManager)
                    c.getSystemService(Context.CLIPBOARD_SERVICE);
            if (cm == null) return "这台设备不支持剪贴板";
            cm.setPrimaryClip(android.content.ClipData.newPlainText("DSH 日志", text));
            return "已复制最近 " + lines.size() + " 行日志，粘贴发出来即可";
        } catch (Throwable t) {
            return "复制失败：" + t;
        }
    }

    /**
     * 【仅调试用】往 profile 的 bundles 里塞一个**不存在的包名**。
     *
     * <p>为什么需要它：真机事故里罪魁祸首是第三方插件，而这台测试机上
     * profile 只有官方两个包 + 自带的 dsh-phone（后者我特意放进安全名单），
     * 于是"停用第三方插件"这条路径永远是空集、测不到。
     * 塞一个假包名就能复现出**和真机一样的启动失败**（DSH 会报
     * "did not activate / waiting for service"），从而把
     * 「前端自检 → 自救面板 → 摘插件 → 重启恢复」整条链路跑通。
     *
     * @return 给界面看的一句话
     */
    public static String debugAddFakeBundle(Context c, String name) {
        try {
            File f = profilePkg(c);
            if (!f.exists()) return "profile 还不存在";
            org.json.JSONObject o = new org.json.JSONObject(readText(f));
            org.json.JSONObject dsh = o.optJSONObject("dsh");
            org.json.JSONObject prof = dsh == null ? null : dsh.optJSONObject("profile");
            if (prof == null) return "profile 结构不对";
            org.json.JSONArray b = prof.optJSONArray("bundles");
            if (b == null) { b = new org.json.JSONArray(); prof.put("bundles", b); }
            for (int i = 0; i < b.length(); i++) {
                if (name.equals(b.optString(i))) return "里面已经有 " + name + " 了";
            }
            b.put(name);
            try (OutputStream os = new FileOutputStream(f)) {
                os.write(o.toString(2).getBytes(StandardCharsets.UTF_8));
            }
            return "已加入 " + name + "（现在共 " + b.length() + " 个 bundle）";
        } catch (Throwable t) {
            return "加入失败: " + t;
        }
    }

    /** 【仅调试用】把调试塞进去的假包名彻底移除（bundles + 待恢复清单）。 */
    public static String debugRemoveFakeBundle(Context c, String name) {
        int n = disableBundles(c, java.util.Arrays.asList(name));
        java.util.List<String> dis = disabledBundles(c);
        if (dis.remove(name)) setDisabled(c, dis);
        return "移除 " + name + "（bundles 命中 " + n + " 个）";
    }

    /**
     * 从 profile 的 bundles 里摘掉指定的几个。
     *
     * @return 实际摘掉的个数（0 表示这几个本来就不在，或 profile 还没建好）
     */
    public static int disableBundles(Context c, java.util.List<String> names) {
        if (names == null || names.isEmpty()) {
            android.util.Log.i("DSH_SAFEMODE", "disableBundles: 名字为空，不动");
            return 0;
        }
        try {
            File f = profilePkg(c);
            android.util.Log.i("DSH_SAFEMODE", "disableBundles(" + names + ") 文件=" + f
                    + " 存在=" + f.exists());
            if (!f.exists()) return 0;
            org.json.JSONObject o = new org.json.JSONObject(readText(f));
            org.json.JSONObject dsh = o.optJSONObject("dsh");
            org.json.JSONObject prof = dsh == null ? null : dsh.optJSONObject("profile");
            if (prof == null) return 0;
            org.json.JSONArray b = prof.optJSONArray("bundles");
            if (b == null) return 0;

            java.util.List<String> keep = new java.util.ArrayList<>();
            java.util.List<String> off = new java.util.ArrayList<>();
            for (int i = 0; i < b.length(); i++) {
                String name = b.optString(i);
                if (names.contains(name)) off.add(name); else keep.add(name);
            }

            /*
             * ⚠️ 关键修复（2026-10-05）：**除了 bundles 里点名的，还要处理"只在别处被引用"的插件**。
             *
             * 原来的写法是 `if (off.isEmpty()) return 0;` —— 也就是"这个名字不在 profile.bundles
             * 里就什么都不做"。真机事故（小米 25091RP04C，用户装插件后直接进不去）：
             * 肇事插件是通过 `cordis.patch.yml` / 别的路径被加载的，压根不在 bundles 里，
             * 于是自动自救连续两次都"停用 0 个"，撞到上限后彻底放弃，用户就一直卡在报错页。
             *
             * 现在按两部分处理，**互不依赖**：
             *   · off     —— 在 bundles 里 → 从 bundles/dependencies 摘掉（原声明记下来）；
             *   · alsoOff —— 不在 bundles 里，但**名字是我们确认该停的** → 只挪包目录。
             * 挪目录这一招不依赖任何配置文件，只要包目录不在了，它就没法被加载。
             */
            java.util.List<String> alsoOff = new java.util.ArrayList<>();
            for (String n : names) {
                if (!off.contains(n) && !keep.contains(n)) alsoOff.add(n);
            }
            if (off.isEmpty() && alsoOff.isEmpty()) return 0;
            java.util.List<String> allOff = new java.util.ArrayList<>(off);
            allOff.addAll(alsoOff);

            org.json.JSONArray nb = new org.json.JSONArray();
            for (String k : keep) nb.put(k);
            prof.put("bundles", nb);

            /*
             * ⚠️ 只改 bundles **不够** —— 用户实测"停用不生效"：
             * DSH 还会按自己的库存/依赖把包加载回来。所以这里同时做两件事：
             *   1) 从 dependencies 里摘掉（原声明记下来，恢复时照原样写回）；
             *   2) 把 node_modules/<包名> 整个挪到 .dsh-disabled/ 下 ——
             *      包目录都不在了，它绝无可能被加载。
             * 挪走而不是删除，所以能一键挪回来（这就是"回退到装插件之前"）。
             */
            java.util.Map<String, String> specs = new java.util.HashMap<>();
            org.json.JSONObject deps = o.optJSONObject("dependencies");
            File nodeModules = new File(profilePkg(c).getParentFile(), "node_modules");
            File grave = new File(nodeModules, ".dsh-disabled");
            for (String n : allOff) {
                try {
                    if (deps != null && deps.has(n)) { specs.put(n, deps.optString(n)); deps.remove(n); }
                    File from = new File(nodeModules, n);
                    if (from.exists()) {
                        File to = new File(grave, n);
                        File toParent = to.getParentFile();
                        if (toParent != null && !toParent.exists()) //noinspection ResultOfMethodCallIgnored
                            toParent.mkdirs();
                        if (!grave.exists()) //noinspection ResultOfMethodCallIgnored
                            grave.mkdirs();
                        deleteRecursively(to);
                        boolean moved = from.renameTo(to);
                        android.util.Log.i("DSH_SAFEMODE", "挪走包目录 " + n + " → " + moved
                                + " [源还在=" + from.exists() + " 目标目录在=" + to.exists()
                                + " 目标含package.json=" + new File(to, "package.json").exists() + "]");
                    } else {
                        /*
                         * 包目录不在 —— 这**不代表没事**。
                         * `cordis.patch.yml` 里 `- insert:` 进来的插件就是这样：
                         * 它根本不是 node_modules 里的包，所以"挪目录"对它无效，
                         * 只能靠下面那段"摘配置"处理（群友笔记第 43 行点名的正是这个缺口）。
                         */
                        android.util.Log.i("DSH_SAFEMODE", "包目录不存在（交给摘配置处理）：" + n);
                    }
                } catch (Throwable e2) {
                    android.util.Log.w("DSH_SAFEMODE", "挪走失败 " + n, e2);
                }
            }

            /*
             * ★ 关键补上的一步：**从 cordis.patch.yml 里摘掉这些条目**。
             *
             * 只挪 node_modules 目录是不够的 —— 通过 patch 文件 `- insert:` 挂进来的插件
             * 根本不在 node_modules 里，挪目录对它完全无效，于是每次冷启动都重复同一个错，
             * 用户"重启多少次都没用"（群友笔记里写得很清楚）。
             *
             * 摘之前**先备份**：改错了要能一键回到原样，这是用户唯一的路由配置文件。
             */
            try {
                File patch = profilePatch(c);
                if (patch.exists()) {
                    String before = readText(patch);
                    String after = PluginMsg.stripEntries(before, allOff);
                    if (!after.equals(before)) {
                        File bak = new File(patch.getParentFile(),
                                "cordis.patch.yml.bak-" + System.currentTimeMillis());
                        try (OutputStream bos = new FileOutputStream(bak)) {
                            bos.write(before.getBytes(StandardCharsets.UTF_8));
                        }
                        try (OutputStream os = new FileOutputStream(patch)) {
                            os.write(after.getBytes(StandardCharsets.UTF_8));
                        }
                        android.util.Log.i("DSH_SAFEMODE",
                                "已从 cordis.patch.yml 摘掉引用这些插件的条目；备份=" + bak.getName());
                    } else {
                        android.util.Log.i("DSH_SAFEMODE", "cordis.patch.yml 里没有这些插件的条目，未改动");
                    }
                }
            } catch (Throwable e3) {
                android.util.Log.w("DSH_SAFEMODE", "摘 cordis.patch.yml 条目失败", e3);
            }
            try {
                /*
                 * ⚠️ 这里是**合并**写回，不是覆盖：
                 * 早先的写法是 `putString(KEY_DISABLED_SPECS, new JSONObject(specs))`，
                 * 于是第二次停用（例如先自动停了一个、用户又手动进了一次安全模式）
                 * 会把上一批的依赖声明冲掉。恢复时 dependencies 写不回去，
                 * 插件目录挪回来了、pnpm 却认为它没装 —— "恢复了但还是坏的"。
                 */
                android.content.SharedPreferences sp =
                        c.getSharedPreferences(PhoneBridge.PREFS, Context.MODE_PRIVATE);
                org.json.JSONObject merged = new org.json.JSONObject();
                try {
                    merged = new org.json.JSONObject(sp.getString(KEY_DISABLED_SPECS, "{}"));
                } catch (Throwable ignore2) { merged = new org.json.JSONObject(); }
                for (java.util.Map.Entry<String, String> e : specs.entrySet()) {
                    merged.put(e.getKey(), e.getValue());
                }
                sp.edit().putString(KEY_DISABLED_SPECS, merged.toString()).apply();
            } catch (Throwable ignore) { }
            // 缩进写回，保持和 pnpm/dsh 自己写出来的格式一致（便于用户自己看）
            try (OutputStream os = new FileOutputStream(f)) {
                os.write(o.toString(2).getBytes(StandardCharsets.UTF_8));
            }

            java.util.List<String> dis = disabledBundles(c);
            for (String x : allOff) if (!dis.contains(x)) dis.add(x);
            setDisabled(c, dis);
            android.util.Log.i("DSH_SAFEMODE", "停用成功 bundles内=" + off + " 仅挪目录=" + alsoOff
                    + " 剩余bundle=" + keep + " 待恢复=" + dis);
            return allOff.size();
        } catch (Throwable t) {
            android.util.Log.w("DSH_SAFEMODE", "停用失败", t);
            return 0;
        }
    }

    /**
     * 进安全模式：只留官方包 + 自带插件，其余（第三方插件）全部停用并记下来。
     *
     * @return 被停用的个数
     */
    public static int enterSafeMode(Context c) {
        java.util.List<String> off = new java.util.ArrayList<>();
        java.util.List<String> all = profileBundles(c);
        for (String b : all) {
            if (!isSafeBundle(b)) off.add(b);
        }
        android.util.Log.i("DSH_SAFEMODE", "enterSafeMode: 当前=" + all + " 判定要停=" + off);
        return disableBundles(c, off);
    }

    /**
     * 把之前停用的插件全部恢复（一键回到正常模式）。
     *
     * @return 恢复的个数
     */
    public static int restoreDisabledBundles(Context c) {
        return restoreBundles(c, disabledBundles(c));
    }

    /**
     * 只恢复指定的这些包 —— 二分排查用（2026-11-09 用户报告问题 2）。
     *
     * <p>为什么需要：一次停用 13 个插件、只能"一键全恢复"，等于没有排查手段 ——
     * 全恢复又崩，用户只能一个个手动加回来，每加一个重启一次。
     * 现在可以"先放回一半"：崩了就下一次进来自动把这半收回去，再试另一半。
     *
     * @return 恢复的个数
     */
    public static int restoreBundles(Context c, java.util.List<String> names) {
        try {
            if (names == null || names.isEmpty()) return 0;
            org.json.JSONObject specsJson;
            try {
                specsJson = new org.json.JSONObject(c.getSharedPreferences(PhoneBridge.PREFS, Context.MODE_PRIVATE)
                        .getString(KEY_DISABLED_SPECS, "{}"));
            } catch (Throwable t2) { specsJson = new org.json.JSONObject(); }
            File f = profilePkg(c);
            if (!f.exists()) return 0;
            org.json.JSONObject o = new org.json.JSONObject(readText(f));
            org.json.JSONObject dsh = o.optJSONObject("dsh");
            org.json.JSONObject prof = dsh == null ? null : dsh.optJSONObject("profile");
            if (prof == null) return 0;
            org.json.JSONArray b = prof.optJSONArray("bundles");
            if (b == null) { b = new org.json.JSONArray(); prof.put("bundles", b); }

            java.util.List<String> cur = new java.util.ArrayList<>();
            for (int i = 0; i < b.length(); i++) cur.add(b.optString(i));
            int n = 0;
            for (String x : names) {
                if (!cur.contains(x)) { b.put(x); cur.add(x); n++; }
                // 包目录挪回来（停用时挪到了 .dsh-disabled/），依赖声明照原样写回
                try {
                    File nodeModules = new File(f.getParentFile(), "node_modules");
                    File from = new File(nodeModules, DISABLED_DIR.replace("node_modules/", "") + "/" + x);
                    File to = new File(nodeModules, x);
                    if (from.exists()) {
                        File parent = to.getParentFile();
                        if (parent != null) //noinspection ResultOfMethodCallIgnored
                            parent.mkdirs();
                        deleteRecursively(to);
                        android.util.Log.i("DSH_SAFEMODE", "挪回包目录 " + x + " → " + from.renameTo(to));
                    }
                    String spec = specsJson.optString(x, null);
                    if (spec != null && !spec.isEmpty()) {
                        org.json.JSONObject deps2 = o.optJSONObject("dependencies");
                        if (deps2 == null) { deps2 = new org.json.JSONObject(); o.put("dependencies", deps2); }
                        deps2.put(x, spec);
                    }
                } catch (Throwable ignore) { }
            }
            try (OutputStream os = new FileOutputStream(f)) {
                os.write(o.toString(2).getBytes(StandardCharsets.UTF_8));
            }
            java.util.List<String> still = disabledBundles(c);
            still.removeAll(names);
            setDisabled(c, still);
            return n;
        } catch (Throwable t) {
            return 0;
        }
    }

    /**
     * 确保容器里有 pnpm —— 插件市场要用。
     *
     * <h3>为什么必须要它</h3>
     * {@code dsh plugin add <npm包>} 内部转发给 pnpm 做依赖解析与安装。
     * 我们自己的插件能靠"手工解包"绕过 pnpm，**只是因为它是零依赖的**；
     * 市场上任何一个正常的插件都带依赖，没有 pnpm 就装不了。
     *
     * <p>实测容器里 {@code /opt/node-…/bin/} 只有 corepack / dsh / node / npm / npx，
     * 没有 pnpm。所以这一步是插件市场的前置条件。
     *
     * <p>幂等：pnpm 已存在就直接返回。失败也不阻断启动 ——
     * 只是插件市场用不了，其它功能不受影响。
     */
    public static String ensurePnpm(File base, String tokenDir, String libDir) {
        try {
            File rootfs = new File(base, "rootfs");
            File binDir = new File(rootfs, "opt/" + NODE_DIR + "/bin");
            File pnpm = new File(binDir, "pnpm");
            if (pnpm.exists()) return "pnpm 已就绪";

            String nodePath = "/opt/" + NODE_DIR + "/bin";
            java.util.List<String> args = new java.util.ArrayList<>();
            args.add("-g"); args.add("install"); args.add("pnpm");
            String[] cmd = containerCommand(base, null, tokenDir, nodePath + "/npm", args);

            Process p = buildProcess(base, cmd, libDir).start();
            StringBuilder out = new StringBuilder();
            Thread reader = new Thread(() -> {
                try (java.io.BufferedReader r = new java.io.BufferedReader(
                        new java.io.InputStreamReader(p.getInputStream(), StandardCharsets.UTF_8))) {
                    String line;
                    while ((line = r.readLine()) != null) {
                        synchronized (out) { out.append(line).append('\n'); }
                    }
                } catch (Throwable ignore) { }
            }, "pnpm-install-reader");
            reader.setDaemon(true);
            reader.start();

            boolean done = Proc.waitFor(p, PLUGIN_INSTALL_TIMEOUT_MS);
            if (!done) {
                Proc.killForcibly(p);
                return "装 pnpm 超时，插件市场暂时不可用（其它功能不受影响）";
            }
            reader.join(2000);

            // 以文件是否存在为准，而不是退出码
            if (pnpm.exists()) return "pnpm 已装好，插件市场可用";
            String log;
            synchronized (out) { log = out.toString().trim(); }
            return "装 pnpm 没成功（插件市场将不可用）：" + tail(log, 300);
        } catch (Throwable t) {
            return "装 pnpm 异常（插件市场将不可用）: " + t;
        }
    }

    /**
     * 删除文件/目录，**绝不跟进符号链接**。
     *
     * <h3>为什么必须这样（这是"彻底删除"按钮的安全底线）</h3>
     * pnpm / npm 的 node_modules 里大量使用符号链接：
     * <ul>
     *   <li>{@code node_modules/<包名>} 往往是指向 {@code .pnpm/<包名>@<版本>/...} 的**链接**；</li>
     *   <li>{@code .pnpm/<包名>@<版本>/node_modules/} 里，每个依赖又是一个指向**别的**包目录的链接。</li>
     * </ul>
     * 而 {@link File#isDirectory()} 对"指向目录的链接"返回 true —— 于是天真的递归删除
     * 会**跟进链接、把链接目标里的真实文件删掉**：轻则删掉别的包（pnpm 商店被删花），
     * 重则删掉 {@code file:../xxx} 这种链接指向的用户自己的目录。
     *
     * <p>所以这里先判断"这一项本身是不是链接"（{@code Os.lstat}，API 21+，O(1)），
     * 是链接就只删链接本身；不是才往下递归。
     */
    public static void deleteRecursively(File f) {
        if (f == null) return;
        if (isSymlink(f)) {
            //noinspection ResultOfMethodCallIgnored
            f.delete();                 // 只摘掉链接，不碰目标
            return;
        }
        if (!f.exists()) return;
        if (f.isDirectory()) {
            File[] kids = f.listFiles();
            if (kids != null) for (File k : kids) deleteRecursively(k);
        }
        //noinspection ResultOfMethodCallIgnored
        f.delete();
    }

    /**
     * 这一项本身是不是符号链接（不看它指向谁）。
     *
     * <p>用 {@code Os.lstat} 而不是 {@code File.isDirectory()/exists()}：
     * 后两者都会**跟进**链接，判断不出"这是个链接"。
     * 也不能用 {@code java.nio.file.Files.isSymbolicLink} —— 那是 API 26+，
     * 而本 App 的 minSdk 是 24。
     *
     * <p>包内可见（不是 private）：{@link HistoryArchive} 打包历史时也要判断，
     * 各自抄一份迟早抄歪。
     */
    static boolean isSymlink(File f) {
        try {
            android.system.StructStat st = android.system.Os.lstat(f.getAbsolutePath());
            return android.system.OsConstants.S_ISLNK(st.st_mode);
        } catch (Throwable t) {
            return false;               // 问不出来就当它不是链接，按普通文件走
        }
    }

    /**
     * 这个字符串像不像一个 npm 包名（用于"彻底删除"前的基本校验）。
     *
     * <p>包名来自 profile 的 {@code bundles}，而那是**插件自己也能写**的地方。
     * 删除是不可逆操作，所以先挡掉 {@code ..}、绝对路径、反斜杠这类东西 ——
     * 免得一个畸形（或恶意）的包名把删除带到 node_modules 之外去。
     */
    private static boolean looksLikePackageName(String n) {
        if (n == null || n.isEmpty() || n.length() > 200) return false;
        if (n.contains("..") || n.contains("\\") || n.contains("\u0000")) return false;
        if (n.startsWith("/") || n.startsWith(".")) return false;
        return n.matches("@?[A-Za-z0-9._-]+(/[A-Za-z0-9._-]+)?");
    }

    /** 插件安装最多等这么久（留给将来可能恢复的 pnpm 路径）。 */
    private static final long PLUGIN_INSTALL_TIMEOUT_MS = 240_000L;

    private static String readText(File f) {
        try (InputStream in = new FileInputStream(f)) {
            java.io.ByteArrayOutputStream bos = new java.io.ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) > 0) bos.write(buf, 0, n);
            return new String(bos.toByteArray(), StandardCharsets.UTF_8);
        } catch (Throwable t) {
            return "";
        }
    }

    private static String tail(String s, int max) {
        return s.length() <= max ? s : "…" + s.substring(s.length() - max);
    }

    /**
     * 把"操作手机"所需的工具装进容器：
     *   · /usr/local/bin/phone —— CLI（agent 用 bash 工具调用它）
     *   · /run/dsh-phone       —— token 的挂载点
     *   · 工作区里的 AGENTS.md  —— 告诉 agent 这个能力怎么用（已存在则不覆盖）
     *
     * 幂等，每次启动都会重写（文件很小）。
     */
    public static void installPhoneTools(Context c, File base) {
        try {
            File rootfs = new File(base, "rootfs");
            File binDir = new File(rootfs, "usr/local/bin");
            //noinspection ResultOfMethodCallIgnored
            binDir.mkdirs();
            File cli = new File(binDir, "phone");
            try (InputStream in = c.getAssets().open("phone-cli.js");
                 OutputStream os = new FileOutputStream(cli)) {
                byte[] buf = new byte[8192];
                int n;
                while ((n = in.read(buf)) > 0) os.write(buf, 0, n);
            }
            Os.chmod(cli.getAbsolutePath(), 0755);

            //noinspection ResultOfMethodCallIgnored
            new File(rootfs, "run/dsh-phone").mkdirs();

            /*
             * 虚拟屏守护的 token 也放一份进容器（/run/dsh-vsd/token）。
             *
             * 为什么要放：容器里的 DSH 插件要直连 127.0.0.1:18240 取帧/点按，
             * 而那个守护从 0.3.2 起**每个请求都校验 X-Token**（原来是绑所有网卡 + 零鉴权）。
             * token 本身不含任何外部凭据，只是一个"访问本机回环"的口令；
             * 每次容器启动重写一次，用户清过容器也不会丢。
             */
            VScreen.writeContainerToken(c, base);

            /*
             * 工作区里也放一份 AGENTS.md。
             *
             * 早先是"已存在就不覆盖"，结果踩了坑：修好微信读取方式（改用截图）之后，
             * 老用户工作区里那份**旧说明一直留着**，还在教 agent 用 `phone ui` 读微信
             * —— 而那条路对微信永远返回空树。能力升级了，说明书却没升级。
             *
             * 改法：**只覆盖我们自己写的那份**。判断依据是文件里有我们的固定标题；
             * 用户自己写的 / 改过的 AGENTS.md 不含这个标记，原样保留，绝不覆盖。
             */
            writeWorkspaceAgents(c);

            /*
             * 同时写进 DSH 的**全局**指令目录（容器里的 $DSH_HOME/AGENTS.md）。
             *
             * 为什么必须：放在工作区里的 AGENTS.md 只对那个工作区生效。
             * 用户一旦把工作区切到别处（例如 /sdcard/Download），
             * agent 就看不到"手机操作"这份说明 —— 能力等于消失了。
             * 全局位置对**所有工作区**生效，这份每次覆盖以保证是最新版。
             */
            File globalAgents = new File(rootfs, "root/.dsh/AGENTS.md");
            File globalDir = globalAgents.getParentFile();
            if (globalDir != null) //noinspection ResultOfMethodCallIgnored
                globalDir.mkdirs();
            String ga = agentsContent(c);
            if (ga != null && !ga.isEmpty()) {
                writeText(globalAgents, ga);
            } else {
                try (InputStream in = c.getAssets().open("AGENTS.md");
                     OutputStream os = new FileOutputStream(globalAgents)) {
                    byte[] buf = new byte[8192];
                    int n;
                    while ((n = in.read(buf)) > 0) os.write(buf, 0, n);
                }
            }
        } catch (Throwable t) {
            android.util.Log.e("DSH_ENV", "installPhoneTools failed", t);
        }
    }

    /**
     * 准备容器内的存储挂载点，并创建测试工作区文件夹。
     *
     * 挂载点目录必须**预先存在**：proot 在 guest 侧找不到挂载点时会尝试自己创建，
     * 我们此前实测它会失败并报 "can't sanitize binding"。
     *
     * @return 测试文件夹的宿主机路径（失败时返回 null）
     */
    public static String ensureStorageMounts(File base) {
        File rootfs = new File(base, "rootfs");
        //noinspection ResultOfMethodCallIgnored
        new File(rootfs, "sdcard").mkdirs();
        //noinspection ResultOfMethodCallIgnored
        new File(rootfs, "storage/emulated/0").mkdirs();
        // 用户要求的测试文件夹：/sdcard/dsh
        File test = new File(SDCARD_HOST, TEST_DIR_NAME);
        boolean ok = test.exists() || test.mkdirs();
        return ok ? test.getAbsolutePath() : null;
    }

    /**
     * 容器里的组件是否都已就绪。
     *
     * <p>【为什么要连 /usr/bin/env 和 /bin/sh 一起看】这两个是**快速路径的守门人**：
     * 启动时 {@code isInstalled()} 为真 + 自检标记有效，就会跳过全部探针直接启动。
     * 而"rootfs 解压到一半"的坏容器恰恰能骗过原来那条只看 bash 的判断
     * （归档按字母序解压，bash 在 env 前面），于是每次启动都直接跳过自检、
     * 然后在 proot 里报 `'/usr/bin/env' not found` —— 用户看到的就是
     * "装不上、点重试也没用"。这里把判据补齐，坏容器一定会重新走完整自检。
     *
     * <p>{@code bin/sh} 是 merged-/usr 的符号链接，顺手验证符号链接有没有正确还原。
     */
    public static boolean isInstalled(File base) {
        if (IS_SU) {
            return SuRuntime.isInstalled(base);
        }
        return new File(base, "rootfs/usr/bin/bash").exists()
                && new File(base, "rootfs/usr/bin/env").exists()
                && new File(base, "rootfs/bin/sh").exists()
                && new File(base, "rootfs/opt/" + NODE_DIR + "/bin/node").exists()
                && new File(base, "rootfs/opt/" + NODE_DIR + "/bin/dsh").exists();
    }
}
