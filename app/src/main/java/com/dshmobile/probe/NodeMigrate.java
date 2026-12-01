package com.dshmobile.probe;

import android.content.Context;
import android.system.Os;
import android.system.OsConstants;
import android.util.Log;

import java.io.File;

/**
 * 容器里 Node 的代际迁移（v22.23.2 → v24.22.3）。
 *
 * <h3>为什么需要</h3>
 * 内核 0.2.3-alpha.2 要求 Node ^24.22.3 || >=26.13.1，而老用户容器里只有
 * /opt/node-v22.23.2-linux-arm64。启动路径不能跑 npm、必须秒级，所以迁移放在后台线程。
 *
 * <h3>兼容链接（ensureCompat）</h3>
 * 全仓库 40 多处用 Env.NODE_DIR（现在指向新目录）。老用户新目录还不存在时，
 * 补一条 opt/&lt;新目录名&gt; -> &lt;旧目录名&gt; 的相对符号链接，让这些引用继续指到能跑的旧 Node；
 * 新 Node 验证通过、真目录换上去之后，链接即被替换。链接存在 = 「迁移待办」（{@link #pending}）。
 *
 * <h3>流程</h3>
 * 下载（Region 镜像顺序）→ 解压到 opt/.node-staging → 纯 Java 拷全局包 + 补 bin/dsh →
 * 在 staging 里真跑 node --version → 换链接为真目录 → 再跑 dsh --version →
 * 旧目录改名 .old（下一次进程启动、dsh 起来后再删）。任何一步失败都保持旧 Node 不动。
 */
public final class NodeMigrate {

    private static final String TAG = "DSH_NODEMIG";

    static final String NEW_DIR = NodeInfo.NODE_DIR;
    static final String OLD_DIR = NodeInfo.OLD_NODE_DIR;
    static final String STAGING = ".node-staging";
    static final String OLD_KEEP = OLD_DIR + ".old";

    private static final Object LOCK = new Object();
    private static volatile boolean sMigrating;
    private static volatile boolean sSwappedThisProcess;
    private static final java.util.concurrent.atomic.AtomicBoolean sRunning =
            new java.util.concurrent.atomic.AtomicBoolean(false);

    private NodeMigrate() { }

    // ── 路径与符号链接小工具（不跟随链接，避免误删旧 Node 的真身）──────────

    static File optDir(File base) {
        return new File(base, "rootfs/opt");
    }

    /** 不跟随符号链接的「存在」判断（悬空链接也算存在）。 */
    static boolean lexists(File f) {
        try {
            Os.lstat(f.getAbsolutePath());
            return true;
        } catch (Throwable t) {
            return false;
        }
    }

    static boolean isLink(File f) {
        try {
            return OsConstants.S_ISLNK(Os.lstat(f.getAbsolutePath()).st_mode);
        } catch (Throwable t) {
            return false;
        }
    }

    /** 递归删除，**不跟随符号链接**（链接只删链接本身）。 */
    static void deleteTree(File f) {
        if (f == null || !lexists(f)) return;
        if (!isLink(f) && f.isDirectory()) {
            File[] kids = f.listFiles();
            if (kids != null) for (File k : kids) deleteTree(k);
        }
        //noinspection ResultOfMethodCallIgnored
        f.delete();
    }

    // ── 兼容链接 ─────────────────────────────────────────────

    /**
     * 在 {@code opt/} 下寻找任意旧版 Node 真实目录（覆盖 v22 / v23 等所有旧版，不限于写死的 OLD_DIR）。
     * 若存在多个旧目录，按字典序取最新版本（例如 node-v23.* 优先于 node-v22.*）。
     */
    static File findLegacyNodeDir(File opt) {
        if (opt == null || !opt.isDirectory()) return null;
        File[] kids = opt.listFiles();
        if (kids == null) return null;
        File best = null;
        for (File f : kids) {
            String n = f.getName();
            if (n.equals(NEW_DIR) || n.equals(STAGING) || n.endsWith(".old")) continue;
            if (!n.startsWith("node-v")) continue;
            if (isLink(f) || !f.isDirectory()) continue;
            if (!new File(f, "bin/node").isFile()) continue;
            if (best == null || n.compareTo(best.getName()) > 0) best = f;
        }
        return best;
    }

    /** 解析兼容链接实际指向的旧 Node 目录名（兼容 v22 / v23 等任意旧目录）。 */
    static String resolveLegacyName(File opt) {
        File nu = new File(opt, NEW_DIR);
        if (isLink(nu)) {
            try {
                String target = Os.readlink(nu.getAbsolutePath());
                if (target != null && !target.isEmpty()) {
                    File tf = target.startsWith("/") ? new File(target) : new File(opt, target);
                    if (new File(tf, "bin/node").isFile()) return tf.getName();
                }
            } catch (Throwable ignore) { }
        }
        File legacy = findLegacyNodeDir(opt);
        return legacy != null ? legacy.getName() : OLD_DIR;
    }

    /**
     * 老用户（只有旧 Node 目录，如 v22 / v23）→ 补 opt/新目录名 -> 旧目录名。幂等、毫秒级、纯 Java。
     * 由 {@link Env#base} 调用，所以每次取容器根目录都会顺手保证它在。
     */
    public static void ensureCompat(File base) {
        if (sMigrating) return;
        try {
            File opt = optDir(base);
            File nu = new File(opt, NEW_DIR);
            if (lexists(nu)) return;
            File old = findLegacyNodeDir(opt);
            if (old == null) return;
            Os.symlink(old.getName(), nu.getAbsolutePath());
            Log.i(TAG, "已补兼容链接 " + NEW_DIR + " -> " + old.getName());
        } catch (Throwable t) {
            Log.w(TAG, "补兼容链接失败", t);
        }
    }

    /** 新目录现在是不是指向旧 Node 的兼容链接（= 还没迁完）。 */
    public static boolean isCompat(File base) {
        return isLink(new File(optDir(base), NEW_DIR));
    }

    /** 迁移待办或进行中：此时内核升级必须等（新内核要求新 Node）。 */
    public static boolean pending(Context c) {
        try {
            return sMigrating || isCompat(Env.base(c));
        } catch (Throwable t) {
            return false;
        }
    }

    // ── 日志 ─────────────────────────────────────────────────
    private static volatile String sStatus = "";

    /** 给界面 / 控制桥看的最近一行状态。 */
    public static String status() { return sStatus; }

    static void say(KernelUpgrade.Progress cb, String s) {
        Log.i(TAG, s);
        sStatus = s;
        if (cb != null) {
            try { cb.onLine(s); } catch (Throwable ignore) { }
        }
    }

    // ── 下载 + 解压到 staging ────────────────────────────────

    /** 下载 Node 归档到 base/<目录名>.tar.gz（与首装 testNode 同一路径；已有且体积够就复用）。 */
    static File downloadArchive(Context c, File base, KernelUpgrade.Progress cb) {
        File archive = new File(base, NEW_DIR + ".tar.gz");
        if (archive.exists() && archive.length() < NodeInfo.NODE_MIN_BYTES) {
            say(cb, "本地 Node 归档偏小（" + archive.length() + " 字节）→ 丢掉重下");
            deleteTree(archive);
        }
        if (archive.isFile()) return archive;
        String[] urls = Region.nodeUrls(c);
        for (int i = 0; i < urls.length; i++) {
            say(cb, "下载 Node（源 " + (i + 1) + "/" + urls.length + "）：" + urls[i]);
            try {
                downloadTo(urls[i], archive, NodeInfo.NODE_MIN_BYTES, cb);
                return archive;
            } catch (Throwable t) {
                say(cb, "该源失败：" + t.getMessage());
                deleteTree(new File(archive.getAbsolutePath() + ".part"));
                deleteTree(archive);
            }
        }
        return null;
    }

    /** 带停滞检测 / 总时长上限 / Content-Length 与最小体积校验的下载；任何异常都不留 .part。 */
    private static void downloadTo(String urlStr, File dst, long minBytes,
                                   KernelUpgrade.Progress cb) throws Exception {
        java.net.HttpURLConnection conn =
                (java.net.HttpURLConnection) new java.net.URL(urlStr).openConnection();
        conn.setConnectTimeout(20000);
        conn.setReadTimeout(60000);
        conn.setInstanceFollowRedirects(true);
        conn.setRequestProperty("User-Agent", "DSH-Mobile-Probe");
        File tmp = new File(dst.getAbsolutePath() + ".part");
        long total = -1, got = 0, lastReported = 0;
        final long startedAt = System.currentTimeMillis();
        long lastByteAt = startedAt;
        try {
            conn.connect();
            int code = conn.getResponseCode();
            if (code != 200 && code != 206) throw new java.io.IOException("HTTP " + code);
            total = conn.getContentLengthLong();
            try (java.io.InputStream in = new java.io.BufferedInputStream(conn.getInputStream(), 1 << 16);
                 java.io.OutputStream os = new java.io.FileOutputStream(tmp)) {
                byte[] buf = new byte[1 << 16];
                int n;
                while ((n = in.read(buf)) > 0) {
                    os.write(buf, 0, n);
                    got += n;
                    long now = System.currentTimeMillis();
                    if (now - lastByteAt > 45_000L) throw new java.io.IOException("下载停滞（45 秒无数据）");
                    lastByteAt = now;
                    if (now - startedAt > 25 * 60_000L) throw new java.io.IOException("下载超时（超过 25 分钟）");
                    if (got - lastReported >= (8L << 20)) {
                        lastReported = got;
                        say(cb, "  下载中 " + (got >> 20) + " / " + (total > 0 ? (total >> 20) + " MB" : "? MB"));
                    }
                }
            }
        } catch (Throwable t) {
            //noinspection ResultOfMethodCallIgnored
            tmp.delete();
            throw t;
        } finally {
            conn.disconnect();
        }
        if (total > 0 && got != total) {
            //noinspection ResultOfMethodCallIgnored
            tmp.delete();
            throw new java.io.IOException("下载不完整（收到 " + got + " / 应为 " + total + " 字节）");
        }
        if (got < minBytes) {
            //noinspection ResultOfMethodCallIgnored
            tmp.delete();
            throw new java.io.IOException("下载的文件偏小（" + got + " 字节 < " + minBytes + "）");
        }
        if (!tmp.renameTo(dst)) {
            Env.copy(tmp, dst);
            //noinspection ResultOfMethodCallIgnored
            tmp.delete();
        }
    }

    /** 把 tar.gz 解到 destParent（包内顶层就是 node-vX-linux-arm64/）。纯 Java；null = 成功。 */
    static String extractTo(File archive, File destParent, KernelUpgrade.Progress cb) {
        int files = 0, links = 0;
        try (java.io.InputStream fin = new java.io.FileInputStream(archive);
             java.util.zip.GZIPInputStream gz = new java.util.zip.GZIPInputStream(fin, 1 << 16);
             org.apache.commons.compress.archivers.tar.TarArchiveInputStream tin =
                     new org.apache.commons.compress.archivers.tar.TarArchiveInputStream(gz)) {
            org.apache.commons.compress.archivers.tar.TarArchiveEntry e;
            byte[] buf = new byte[1 << 16];
            while ((e = tin.getNextEntry()) != null) {
                String name = e.getName();
                while (name.startsWith("./")) name = name.substring(2);
                if (name.isEmpty() || name.startsWith("/") || name.contains("../")) continue;   // 防目录穿越
                File out = new File(destParent, name);
                if (e.isDirectory()) {
                    //noinspection ResultOfMethodCallIgnored
                    out.mkdirs();
                    continue;
                }
                File parent = out.getParentFile();
                if (parent != null) //noinspection ResultOfMethodCallIgnored
                    parent.mkdirs();
                if (e.isSymbolicLink()) {
                    try {
                        //noinspection ResultOfMethodCallIgnored
                        out.delete();
                        Os.symlink(e.getLinkName(), out.getAbsolutePath());
                        links++;
                    } catch (Throwable ignore) { }
                } else if (e.isLink()) {
                    try {
                        Env.copy(new File(destParent, e.getLinkName()), out);
                        try { Os.chmod(out.getAbsolutePath(), e.getMode() & 0777); } catch (Throwable ignore) { }
                        files++;
                    } catch (Throwable t) {
                        return "硬链接条目还原失败：" + name + "（" + t + "）";
                    }
                } else if (e.isFile()) {
                    try (java.io.OutputStream os = new java.io.FileOutputStream(out)) {
                        int n;
                        while ((n = tin.read(buf)) > 0) os.write(buf, 0, n);
                    }
                    // tar 里的 0755 不会自己跟过来（FileOutputStream 新建默认 0644），必须显式 chmod
                    try { Os.chmod(out.getAbsolutePath(), e.getMode() & 0777); } catch (Throwable ignore) { }
                    files++;
                    if (files % 2000 == 0) say(cb, "已解压 " + files + " 个文件…");
                }
            }
        } catch (Throwable t) {
            Log.w(TAG, "解压 Node 失败", t);
            return "解压失败：" + t;
        }
        say(cb, "Node 解压完成：" + files + " 个文件、" + links + " 个链接");
        if (files < 500) return "解压出来的文件太少（" + files + " 个），包可能不完整";
        return null;
    }

    // ── 拷贝全局包 + 切换 + 回滚 + 后台入口 ─────────────────────

    /** 递归复制（不跟随符号链接；保留链接与权限位）。纯 Java，不碰容器里的 cp/rm。 */
    static void copyTree(File src, File dst) throws Exception {
        if (isLink(src)) {
            String target = Os.readlink(src.getAbsolutePath());
            deleteTree(dst);
            Os.symlink(target, dst.getAbsolutePath());
            return;
        }
        if (src.isDirectory()) {
            //noinspection ResultOfMethodCallIgnored
            dst.mkdirs();
            File[] kids = src.listFiles();
            if (kids != null) for (File k : kids) copyTree(k, new File(dst, k.getName()));
            return;
        }
        try (java.io.InputStream in = new java.io.FileInputStream(src);
             java.io.OutputStream os = new java.io.FileOutputStream(dst)) {
            byte[] buf = new byte[1 << 16];
            int n;
            while ((n = in.read(buf)) > 0) os.write(buf, 0, n);
        }
        try { Os.chmod(dst.getAbsolutePath(), Os.stat(src.getAbsolutePath()).st_mode & 0777); } catch (Throwable ignore) { }
    }

    /** 把旧 Node 的全局包（含 @deepseek-ai 内核与插件）搬到新 Node；npm / corepack 用新 Node 自带的。null = 成功。 */
    static String copyGlobalPackages(File oldDir, File newDir, KernelUpgrade.Progress cb) {
        File from = new File(oldDir, "lib/node_modules");
        File to = new File(newDir, "lib/node_modules");
        File[] kids = from.listFiles();
        if (kids == null) return "旧 Node 的 node_modules 读不出来";
        //noinspection ResultOfMethodCallIgnored
        to.mkdirs();
        int n = 0;
        try {
            for (File k : kids) {
                String nm = k.getName();
                if (nm.equals("npm") || nm.equals("corepack")) continue;
                copyTree(k, new File(to, nm));
                n++;
                say(cb, "已搬运全局包 " + nm);
            }
        } catch (Throwable t) {
            Log.w(TAG, "拷贝全局包失败", t);
            return "拷贝全局包失败：" + t;
        }
        say(cb, "全局包搬运完成（" + n + " 项）");
        return null;
    }

    private static void restoreLink(File opt, String legacyName) {
        try {
            File nu = new File(opt, NEW_DIR);
            String tgt = (legacyName != null && !legacyName.isEmpty()) ? legacyName : OLD_DIR;
            if (!lexists(nu)) Os.symlink(tgt, nu.getAbsolutePath());
        } catch (Throwable t) {
            Log.w(TAG, "恢复兼容链接失败", t);
        }
    }

    private static String tail(String s, int n) {
        if (s == null) return "超时/中断";
        s = s.trim();
        return s.length() <= n ? s : s.substring(s.length() - n);
    }

    /** 同步执行整条迁移（调用方必须在后台线程）。null = 成功（或无需迁移）；否则是失败原因，旧 Node 保持原样可用。 */
    static String migrate(Context c, KernelUpgrade.Progress cb) {
        File base = Env.base(c);
        File opt = optDir(base);
        String legacyName = resolveLegacyName(opt);
        File old = new File(opt, legacyName);
        File nu = new File(opt, NEW_DIR);
        File stage = new File(opt, STAGING);
        if (!isCompat(base)) return null;
        if (!new File(old, "bin/node").isFile()) return "旧 Node（" + legacyName + "）不存在，无法迁移";
        say(cb, "检测到旧 Node 目录：" + legacyName + " → 准备迁移到 " + NEW_DIR);
        File archive = downloadArchive(c, base, cb);
        if (archive == null) return "Node 下载失败（所有源都不行）";
        deleteTree(stage);
        //noinspection ResultOfMethodCallIgnored
        stage.mkdirs();
        String err = extractTo(archive, stage, cb);
        if (err != null) {
            deleteTree(stage);
            deleteTree(archive);
            return err;
        }
        File ns = new File(stage, NEW_DIR);
        if (!new File(ns, "bin/node").isFile()) {
            deleteTree(stage);
            deleteTree(archive);
            return "解压后找不到新 Node 的 bin/node";
        }
        say(cb, "在 staging 里验证新 Node …");
        String out = Env.execInContainer(c, "/opt/" + STAGING + "/" + NEW_DIR + "/bin/node --version 2>&1; echo EXIT=$?",
                120000L, l -> say(cb, l));
        if (out == null || !out.contains(NodeInfo.NODE_VERSION) || !out.contains("EXIT=0")) {
            deleteTree(stage);
            deleteTree(archive);
            return "新 Node 在容器里跑不起来：" + tail(out, 200);
        }
        err = copyGlobalPackages(old, ns, cb);
        if (err != null) {
            deleteTree(stage);
            return err;
        }
        say(cb, "切换到新 Node …");
        sMigrating = true;
        try {
            deleteTree(nu);   // 只删兼容链接本身
            if (!ns.renameTo(nu)) {
                restoreLink(opt, legacyName);
                deleteTree(stage);
                return "新 Node 换位失败（rename）";
            }
            deleteTree(stage);
            KernelUpgrade.ensureDshLauncher(c);
            KernelUpgrade.repairExecBits(c);
            String v = Env.execInContainer(c, "/opt/" + NEW_DIR + "/bin/dsh --version 2>&1; echo EXIT=$?",
                    180000L, l -> say(cb, l));
            if (v == null || !v.contains("EXIT=0")) {
                say(cb, "新环境下 dsh 起不来，回滚到旧 Node");
                deleteTree(nu);
                restoreLink(opt, legacyName);
                return "新环境下 dsh 起不来：" + tail(v, 300);
            }
        } catch (Throwable t) {
            Log.w(TAG, "切换异常", t);
            try { deleteTree(nu); } catch (Throwable ignore) { }
            restoreLink(opt, legacyName);
            return "切换异常：" + t;
        } finally {
            sMigrating = false;
        }
        sSwappedThisProcess = true;
        say(cb, "Node 已从 " + legacyName + " 迁移到 " + NodeInfo.NODE_VERSION + "（旧目录暂留，dsh 起来后再清）");
        return null;
    }

    /** 后台迁移入口：同一时刻只跑一个；done 在后台线程回调，参数 null = 成功。 */
    public static void startAsync(final Context c, final KernelUpgrade.Progress cb,
                                  final java.util.function.Consumer<String> done) {
        if (!sRunning.compareAndSet(false, true)) return;
        final Context app = c.getApplicationContext();
        Thread t = new Thread(() -> {
            String err;
            try {
                synchronized (LOCK) {
                    err = migrate(app, cb);
                }
            } catch (Throwable x) {
                Log.w(TAG, "迁移异常", x);
                err = "迁移异常：" + x;
            } finally {
                sRunning.set(false);
            }
            if (err != null) say(cb, "Node 迁移失败（继续用旧 Node）：" + err);
            if (done != null) {
                try { done.accept(err); } catch (Throwable ignore) { }
            }
        }, "node-migrate");
        t.setPriority(Thread.MIN_PRIORITY);
        t.setDaemon(true);
        t.start();
    }

    /** 迁移成功且 dsh 已起来后，清掉旧 Node 目录（后台、低优先级，只在新 Node 可用时动手）。 */
    public static void cleanupOld(Context c) {
        final File base = Env.base(c.getApplicationContext());
        Thread t = new Thread(() -> {
            try {
                File opt = optDir(base);
                if (isCompat(base) || sMigrating || sRunning.get()) return;
                if (!new File(opt, NEW_DIR + "/bin/node").isFile()) return;
                // 清理所有残留旧版 Node 目录（v22 / v23 / .old 等）
                File[] kids = opt.listFiles();
                if (kids != null) {
                    for (File f : kids) {
                        String n = f.getName();
                        if (n.equals(NEW_DIR)) continue;
                        if (n.startsWith("node-v") && !isLink(f)) {
                            Log.i(TAG, "清理旧 Node 目录：" + n);
                            deleteTree(f);
                        }
                    }
                }
                deleteTree(new File(opt, OLD_KEEP));
                deleteTree(new File(opt, STAGING));
            } catch (Throwable x) {
                Log.w(TAG, "清理旧 Node 失败", x);
            }
        }, "node-cleanup");
        t.setPriority(Thread.MIN_PRIORITY);
        t.setDaemon(true);
        t.start();
    }

}
