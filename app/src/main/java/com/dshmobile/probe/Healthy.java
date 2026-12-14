package com.dshmobile.probe;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.StatFs;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/**
 * 「健康快照」：在容器**能正常跑**的那一刻，把"能被 DSH 自己改坏、改坏之后又救不回来"
 * 的东西留一份底 —— 一键修复就有东西可回滚，而不是只能重装。
 *
 * <h3>它解决什么</h3>
 * 0.4.9.19 及以前的一键修复只能修"环境层"（权限 / DNS / 工作区 / Node 在不在）。
 * 真机上真正让用户喊"容器坏了"的，往往是下面两类，而它们一个都修不了：
 * <ol>
 *   <li><b>配置被改坏</b>：{@code ~/.dsh/profiles/web/package.json} 被写成半截 JSON、
 *       bundles 被整段替换 —— DSH 直接起不来，而"重装 App"是唯一出路（历史全丢）；</li>
 *   <li><b>内核树被改坏</b>：{@code @deepseek-ai/*} 被 npm 换版本打断/被删掉一半。
 *       想修只能 {@code npm i -g}，而这台机器上 npm 解包会 Bus error（SIGBUS），
 *       等于修不了。</li>
 * </ol>
 *
 * <p>有了快照，这两类都变成"复制回去"。内核那份尤其关键：**完全绕开 npm 和 proot**，
 * 用 Java 直接抄文件 —— 那条路在这台机器上从来没崩过。
 *
 * <h3>代价</h3>
 * 配置快照是几十 KB；内核快照是本机 {@code @deepseek-ai} 那一棵树，
 * 几十 MB。所以：
 * <ul>
 *   <li>都在**后台线程**做，不占启动时间；</li>
 *   <li>内核快照一个内核版本只做一次（{@code stamp.txt} 对上就跳过）；</li>
 *   <li>剩余空间不足 3 倍体积就不做，并在日志里写清楚"没留底"——
 *       悄悄不做，比做一半更糟。</li>
 * </ul>
 */
public final class Healthy {

    private static final String TAG = "DSH_HEALTHY";

    /** 需要留底的关键配置（相对 rootfs）。 */
    private static final String[] CFG = {
            "root/.dsh/config.yml",
            "root/.dsh/cordis.patch.yml",
            "root/.dsh/profiles/web/package.json",
            "root/.dsh/profiles/web/cordis.patch.yml",
            "root/.dsh/AGENTS.md",
    };

    /** 快照时间（毫秒），用来限制频率。 */
    private static final String KEY_SNAP_AT = "healthy_snap_at";
    /** 内核快照对应的内核版本。 */
    private static final String KEY_SNAP_KERNEL = "healthy_kernel_ver";

    private Healthy() { }

    public static File dir(Context c) {
        /*
         * ⚠️ 放在 files/healthy，**不是** files/probe/healthy。
         *
         * 因为整个 files/probe 会被 proot 以 /app-data 绑进容器（见 Env.containerCommand），
         * 容器里的 agent 想删就删 —— 把救命用的快照放在它能碰到的地方，
         * 等于把消防栓锁在火场里。files/healthy 不在任何绑定里，容器看不见。
         */
        return new File(c.getFilesDir(), "healthy");
    }

    public static File cfgDir(Context c) {
        return new File(dir(c), "cfg");
    }

    /** 内核快照里的那一棵树（等价于容器里的 @deepseek-ai）。 */
    public static File kernelBackup(Context c) {
        return new File(dir(c), "kernel/@deepseek-ai");
    }

    private static File kernelStamp(Context c) {
        return new File(dir(c), "kernel/stamp.txt");
    }

    private static SharedPreferences prefs(Context c) {
        return c.getSharedPreferences(DshService.PREFS, Context.MODE_PRIVATE);
    }

    /** 容器里那棵内核树的宿主路径。 */
    public static File kernelTree(Context c) {
        return new File(Env.base(c), "rootfs/opt/" + Env.NODE_DIR + "/lib/node_modules/@deepseek-ai");
    }

    // ── 配置快照 ─────────────────────────────────────────────

    /**
     * 后台做一次快照。
     *
     * <p>配置快照 6 小时一次（"正常状态"就是上一次启动后的状态，没必要每次抄）；
     * **内核快照每次调用都看一眼**，但它自己先比版本戳，对上就立刻返回，
     * 所以真正抄盘只发生在"内核刚换过"的那一次 —— 不然升完内核 6 小时内出事，
     * 手里还是旧版本的底，等于没留。
     */
    public static void snapshotAsync(final Context c) {
        final Context app = c.getApplicationContext();
        boolean due = false;
        try {
            long last = prefs(app).getLong(KEY_SNAP_AT, 0);
            due = System.currentTimeMillis() - last >= 6L * 3600_000L;
        } catch (Throwable ignore) { }
        final boolean cfgDue = due;
        Thread t = new Thread(() -> {
            try {
                if (cfgDue) {
                    String r = snapshot(app);
                    if (r != null) android.util.Log.i(TAG, r);
                }
            } catch (Throwable e) {
                android.util.Log.w(TAG, "配置快照失败", e);
            }
            try {
                String k = snapshotKernel(app, null);
                if (k != null) android.util.Log.i(TAG, k);
            } catch (Throwable e) {
                android.util.Log.w(TAG, "内核快照失败", e);
            }
        }, "healthy-snapshot");
        t.setDaemon(true);
        t.start();
    }

    /** 同步做一次配置快照。@return 一行结果；没做返回 null */
    public static String snapshot(Context c) {
        File base = Env.base(c);
        if (!Env.isInstalled(base)) return null;        // 容器没好，快照没有意义
        File dst = cfgDir(c);
        //noinspection ResultOfMethodCallIgnored
        dst.mkdirs();
        int n = 0;
        for (String rel : CFG) {
            File src = new File(base, "rootfs/" + rel);
            if (!src.isFile() || src.length() == 0) continue;
            try {
                Env.copy(src, new File(dst, flat(rel)));
                n++;
            } catch (Throwable t) {
                android.util.Log.w(TAG, "快照 " + rel + " 失败", t);
            }
        }
        if (n == 0) return null;
        String meta = "时间=" + new SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(new Date())
                + "\nApp=" + appVersion(c)
                + "\n内核=" + safe(KernelUpgrade.installedVersion(c))
                + "\n文件数=" + n + "\n";
        try {
            Env.writeText(new File(dir(c), "meta.txt"), meta);
        } catch (Throwable ignore) { }
        try {
            prefs(c).edit().putLong(KEY_SNAP_AT, System.currentTimeMillis()).apply();
        } catch (Throwable ignore) { }
        return "配置快照已更新：" + n + " 个文件 → " + dst.getAbsolutePath();
    }

    /**
     * 从快照恢复"丢了的 / 写坏了的"配置。
     *
     * <p>只恢复**确实坏了**的：不存在、0 字节、或者 JSON 解析不出来。
     * 能解析的一律不动 —— 那里面可能装着用户自己改的模型路由/插件。
     *
     * @return 恢复的文件数
     */
    public static int restoreConfig(Context c, java.util.function.Consumer<String> log) {
        File base = Env.base(c);
        File src = cfgDir(c);
        if (!src.isDirectory()) {
            say(log, "     · 没有配置快照（这台机器还没成功启动过一次，或快照被清理了）");
            return 0;
        }
        int n = 0;
        for (String rel : CFG) {
            File now = new File(base, "rootfs/" + rel);
            File bak = new File(src, flat(rel));
            if (!bak.isFile() || bak.length() == 0) continue;
            String why = brokenReason(now);
            if (why == null) continue;
            try {
                Env.copy(bak, now);
                n++;
                say(log, "     · 已从快照恢复 " + rel + "（" + why + "）");
            } catch (Throwable t) {
                say(log, "     · 恢复 " + rel + " 失败：" + t);
            }
        }
        return n;
    }

    /**
     * 强制回滚：**不论现在看起来坏没坏**，都用快照覆盖回去。
     *
     * <p>只给一个场景用：dsh 连续起不来（拉起就退）。那种时候配置文件往往"语法没坏、
     * 语义被改了"（比如 provider 指到一个不存在的适配器、bundles 里写了个不存在的包），
     * 我这边看不出毛病，但 dsh 每次都在同一个地方死。
     *
     * <p>安全措施：覆盖前把当前文件先抄到 {@code healthy/replaced-<时间>/}，
     * 用户想找死前的现场随时能翻出来 —— 这是"修"和"毁"之间的那条线。
     *
     * @return 覆盖的文件数
     */
    public static int restoreConfigForce(Context c, java.util.function.Consumer<String> log) {
        File base = Env.base(c);
        File src = cfgDir(c);
        if (!src.isDirectory()) return 0;
        File keep = new File(dir(c), "replaced-"
                + new SimpleDateFormat("MMdd-HHmmss", Locale.US).format(new Date()));
        int n = 0;
        for (String rel : CFG) {
            File bak = new File(src, flat(rel));
            if (!bak.isFile() || bak.length() == 0) continue;
            File now = new File(base, "rootfs/" + rel);
            try {
                if (now.isFile() && now.length() > 0) {
                    File saved = new File(keep, flat(rel));
                    File parent = saved.getParentFile();
                    if (parent != null) //noinspection ResultOfMethodCallIgnored
                        parent.mkdirs();
                    Env.copy(now, saved);
                }
                Env.copy(bak, now);
                n++;
                say(log, "     · 已回滚 " + rel + "（原文件已另存一份）");
            } catch (Throwable t) {
                say(log, "     · 回滚 " + rel + " 失败：" + t);
            }
        }
        return n;
    }

    /** 这个配置文件是不是"坏的"：null = 好的。 */
    private static String brokenReason(File f) {
        if (!f.exists()) return "文件不在了";
        if (f.length() == 0) return "是空文件";
        if (f.getName().endsWith(".json")) {
            try {
                new org.json.JSONObject(Env.readFileText(f));
            } catch (Throwable t) {
                return "JSON 解析失败";
            }
        }
        return null;
    }

    // ── 内核快照 ─────────────────────────────────────────────

    /** 后台做一次内核快照（同一内核版本只做一次）。 */
    public static void snapshotKernelAsync(final Context c) {
        new Thread(() -> snapshotKernel(c, null), "healthy-kernel-snap").start();
    }

    /**
     * 同步做一次内核快照。
     *
     * @return 一行结果；没必要/空间不够时也是一行说明（不返回 null）
     */
    public static String snapshotKernel(Context c, java.util.function.Consumer<String> log) {
        File src = kernelTree(c);
        if (!src.isDirectory()) return "内核还没装，跳过内核快照";
        String ver = safe(KernelUpgrade.installedVersion(c));
        if (ver.isEmpty() || "读不到".equals(ver)) return "内核版本读不到，跳过内核快照";
        /*
         * 只拿**长得完整的内核**当底（2026-11-06 用户反馈「升级后内核异常」）。
         *
         * 原来不看树是否完整：升级装了一半（package.json 已经是新版本号、子包却缺）
         * 时也照抄一份快照，于是"用快照回滚"把坏树原样抄回来 —— 用户点两遍体检
         * 都修不好，还以为是快照坏了。真正的底必须同时满足：主包入口在、子包齐全。
         */
        java.util.List<String> miss = KernelUpgrade.missingNestedPackages(c);
        if (!miss.isEmpty()) return "内核子包不全（缺 " + miss.size() + " 个），不拿它当底";
        if (!new File(src, "dsh/lib/bin.js").isFile()) return "内核入口 dsh/lib/bin.js 缺失，不拿它当底";
        try { KernelUpgrade.applyKnownKernelHotfixes(c); } catch (Throwable ignore) { }
        try {
            if (ver.equals(prefs(c).getString(KEY_SNAP_KERNEL, ""))) {
                File stamp = kernelStamp(c);
                if (stamp.isFile() && stamp.length() > 0) return "内核快照已是最新（" + ver + "），跳过";
            }
        } catch (Throwable ignore) { }

        long size = treeSize(src);
        long free = freeBytes(dir(c));
        if (size <= 0) return "内核目录是空的，跳过快照";
        if (free < size * 3) {
            return "空间不够，没留内核快照（需要 " + mb(size * 3) + "，剩 " + mb(free) + "）";
        }
        File dst = kernelBackup(c);
        try {
            Env.deleteRecursively(dst);
            File parent = dst.getParentFile();
            if (parent != null) //noinspection ResultOfMethodCallIgnored
                parent.mkdirs();
            int files = copyTree(src, dst);
            Env.writeText(kernelStamp(c), ver + "\n");
            prefs(c).edit().putString(KEY_SNAP_KERNEL, ver).apply();
            String msg = "内核快照已留底：" + files + " 个文件 / " + mb(size) + "（" + ver + "）";
            say(log, "     · " + msg);
            return msg;
        } catch (Throwable t) {
            android.util.Log.w(TAG, "内核快照失败", t);
            say(log, "     · 内核快照失败：" + t);
            return "内核快照失败：" + t;
        }
    }

    /** 有没有可用的内核快照。 */
    public static boolean hasKernelBackup(Context c) {
        File d = kernelBackup(c);
        try {
            return d.isDirectory() && d.list() != null && d.list().length > 0;
        } catch (Throwable t) {
            return false;
        }
    }

    /**
     * 用快照把内核树整个换回来 —— **不联网、不跑 npm、不进 proot**。
     *
     * <p>这是 0.4.9.20 里最关键的一句：以前"内核坏了"等于"重装 App"，
     * 因为唯一的修法是 {@code npm install -g}，而 npm 在这台机器上解包会 SIGBUS。
     * 现在只要有过一次成功启动，就有这棵树的完整副本，坏了大不了抄回去。
     *
     * @return null = 成功；否则是一句原因
     */
    public static String restoreKernel(Context c, java.util.function.Consumer<String> log) {
        File bak = kernelBackup(c);
        if (!hasKernelBackup(c)) return "没有内核快照可用（先让容器正常启动一次，App 会自动留底）";
        File dst = kernelTree(c);
        try {
            say(log, "     · 用快照覆盖内核树（不联网）：" + dst.getAbsolutePath());
            Env.deleteRecursively(dst);
            File parent = dst.getParentFile();
            if (parent != null) //noinspection ResultOfMethodCallIgnored
                parent.mkdirs();
            int files = copyTree(bak, dst);
            KernelUpgrade.ensureDshLauncher(c);
            KernelUpgrade.repairExecBits(c);
            KernelUpgrade.applyKnownKernelHotfixes(c);
            say(log, "     · 已恢复 " + files + " 个文件（已同步可执行位与内核热修补）");
            return null;
        } catch (Throwable t) {
            android.util.Log.w(TAG, "内核快照恢复失败", t);
            return "恢复失败：" + t;
        }
    }

    // ── 小工具 ───────────────────────────────────────────────

    /** 相对路径压成一个平铺文件名（root/.dsh/config.yml → root__dsh__config.yml）。 */
    private static String flat(String rel) {
        return rel.replace('/', '_').replace('\\', '_');
    }

    private static String appVersion(Context c) {
        try {
            return c.getPackageManager().getPackageInfo(c.getPackageName(), 0).versionName;
        } catch (Throwable t) {
            return "?";
        }
    }

    private static String safe(String s) {
        return s == null ? "" : s.trim();
    }

    private static void say(java.util.function.Consumer<String> log, String s) {
        if (log == null) return;
        try { log.accept(s); } catch (Throwable ignore) { }
    }

    private static String mb(long bytes) {
        return String.format(Locale.US, "%.1f MB", bytes / 1048576.0);
    }

    /** 目录总字节数（不跟随符号链接的环）。 */
    public static long treeSize(File f) {
        if (f == null || !f.exists()) return 0;
        if (f.isFile()) return f.length();
        long sum = 0;
        File[] kids = f.listFiles();
        if (kids == null) return 0;
        for (File k : kids) {
            try {
                if (Env.isSymlink(k)) continue;
            } catch (Throwable ignore) { }
            sum += treeSize(k);
        }
        return sum;
    }

    private static long freeBytes(File any) {
        try {
            File d = any;
            while (d != null && !d.exists()) d = d.getParentFile();
            if (d == null) d = any;
            return new StatFs(d.getAbsolutePath()).getAvailableBytes();
        } catch (Throwable t) {
            return Long.MAX_VALUE;      // 查不到就当作够用，交给写入时的异常兜底
        }
    }

    /**
     * 递归复制一棵树。
     *
     * <p>符号链接**只复制成链接本身**，绝不跟进去 —— 内核树里
     * {@code node_modules/.bin} 那类链接一旦被"跟进去复制"，会把整棵依赖树复制两遍，
     * 体积翻倍还可能出现环。
     *
     * @return 复制出的文件数
     */
    public static int copyTree(File src, File dst) throws Exception {
        int n = 0;
        if (src.isDirectory()) {
            if (!dst.exists() && !dst.mkdirs()) throw new java.io.IOException("建不了目录 " + dst);
            String[] kids = src.list();
            if (kids == null) return 0;
            for (String k : kids) n += copyTree(new File(src, k), new File(dst, k));
            return n;
        }
        if (Env.isSymlink(src)) {
            try {
                android.system.Os.symlink(android.system.Os.readlink(src.getAbsolutePath()),
                        dst.getAbsolutePath());
                return 1;
            } catch (Throwable ignore) {
                return 0;               // 链不出来就跳过：它只是个快捷方式
            }
        }
        File parent = dst.getParentFile();
        if (parent != null) //noinspection ResultOfMethodCallIgnored
            parent.mkdirs();
        try (InputStream in = new FileInputStream(src); OutputStream os = new FileOutputStream(dst)) {
            byte[] buf = new byte[65536];
            int m;
            while ((m = in.read(buf)) > 0) os.write(buf, 0, m);
        }
        return 1;
    }

    /** 给界面用的：快照现在是什么状态（只读）。 */
    public static List<String> status(Context c) {
        List<String> out = new ArrayList<>();
        try {
            File meta = new File(dir(c), "meta.txt");
            if (meta.isFile()) {
                for (String line : Env.readFileText(meta).split("\n")) {
                    if (!line.trim().isEmpty()) out.add("配置快照 " + line.trim());
                }
            } else {
                out.add("配置快照：还没有");
            }
            File stamp = kernelStamp(c);
            if (stamp.isFile()) {
                out.add("内核快照：" + Env.readFileText(stamp).trim()
                        + "，共 " + mb(treeSize(kernelBackup(c))));
            } else {
                out.add("内核快照：还没有");
            }
        } catch (Throwable t) {
            out.add("快照状态读不出来：" + t);
        }
        return out;
    }
}
