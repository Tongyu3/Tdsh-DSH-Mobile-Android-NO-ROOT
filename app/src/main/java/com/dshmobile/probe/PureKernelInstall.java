package com.dshmobile.probe;

import android.content.Context;
import android.util.Log;

import org.apache.commons.compress.archivers.tar.TarArchiveEntry;
import org.apache.commons.compress.archivers.tar.TarArchiveInputStream;
import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.zip.GZIPInputStream;

/**
 * 纯 Java 零 proot 内核安装器（彻底绕过 Android 16 proot 下 npm 的 SIGBUS / Bus error）。
 *
 * <h3>原理</h3>
 * <p>随包附带一份极小（~20 KB）的预解析锁表 {@code assets/kernel-030-manifest.json}，
 * 列出 {@code @deepseek-ai/dsh@0.3.0-rc.4}（linux-arm64）全部精确依赖与相对 tarball 路径。
 * 安装时全部在 Android ART Java 层完成：
 * <ol>
 *   <li>新建干净暂存目录 {@code lib/node_modules.rc5-staging}（绝不动正在用的旧目录）；</li>
 *   <li>6 线程并发从国内镜像（失败自动回退 npmjs 官方源）流式下载 .tgz 并纯 Java 解包，
 *       不进 proot、不跑 npm，彻底免疫 Bus error 与 ENOSYS；</li>
 *   <li>保留原有 {@code npm / corepack / pnpm}，1 毫秒原子替换 {@code lib/node_modules}；</li>
 *   <li>补全 {@code bin/dsh} 启动器与执行位，校验嵌套包（含 {@code node-addon-system-linux-arm64}）
 *       并跑通 {@code dsh --version}；若任意环节失败立即 1 毫秒回滚旧目录，用户数据与会话零风险。</li>
 * </ol>
 */
public final class PureKernelInstall {

    private static final String TAG = "DSH_PURE_KERNEL";
    private static final String MANIFEST_ASSET = "kernel-030-manifest.json";
    private static final int WORKERS = 8;
    private static final int MAX_RETRIES = 4;
    /** 超大可选组件（如 239 MB 的 LibreOfficeKit）低于该剩余空间时跳过，防止低存储机型升级失败。 */
    private static final long OPTIONAL_MIN_FREE_BYTES = 600L * 1024L * 1024L;

    public interface ProgressListener {
        void onLine(String line);
        void onFraction(float fraction);
    }

    private PureKernelInstall() { }

    /** 随包是否带有该版本的纯 Java 清单。 */
    public static boolean supportsVersion(Context c, String version) {
        if (version == null || !KernelUpgrade.BUNDLED_VERSION.equals(version.trim())) return false;
        try (InputStream in = c.getAssets().open(MANIFEST_ASSET)) {
            return in != null;
        } catch (Throwable t) {
            return false;
        }
    }

    private static final class PkgItem {
        final String dir;
        final String path;
        final boolean optional;
        PkgItem(String dir, String path, boolean optional) {
            this.dir = dir;
            this.path = path;
            this.optional = optional;
        }
    }

    /**
     * 纯 Java 安装 0.3.0-rc.4 内核。
     *
     * @return null 表示成功；否则返回错误原因（失败时旧内核已完整回滚）。
     */
    public static String install(Context c, ProgressListener cb) {
        KernelUpgrade.beginInstall(c);
        try {
            return installInner(c, cb);
        } finally {
            KernelUpgrade.endInstall(c);
        }
    }

    private static String installInner(Context c, ProgressListener cb) {
        long t0 = System.currentTimeMillis();
        File nodeLib = new File(Env.base(c), "rootfs/opt/" + Env.NODE_DIR + "/lib");
        File liveNm = new File(nodeLib, "node_modules");
        if (!nodeLib.isDirectory()) return "容器 Node 目录不存在（容器未完成初始化）";

        // 1. 读取随包预解析清单
        List<PkgItem> items = new ArrayList<>();
        String targetVer;
        try {
            JSONObject root = new JSONObject(readAsset(c, MANIFEST_ASSET));
            targetVer = root.getString("version");
            if (!KernelUpgrade.BUNDLED_VERSION.equals(targetVer)) return "内核锁表与随包版本不一致";
            JSONArray arr = root.getJSONArray("packages");
            for (int i = 0; i < arr.length(); i++) {
                JSONObject o = arr.getJSONObject(i);
                String dir = o.getString("dir");
                String path = o.getString("path");
                boolean opt = o.optBoolean("optional", false);
                items.add(new PkgItem(dir, path, opt));
            }
        } catch (Throwable t) {
            return "读取内核清单失败：" + t;
        }
        if (items.isEmpty()) return "内核清单为空";

        say(cb, "纯 Java 零 SIGBUS 安装引擎启动：" + targetVer + "（共 " + items.size() + " 个包）");
        frac(cb, 0.05f);

        // 2. 准备干净暂存目录（完全不碰正在使用的 liveNm）
        File staging = new File(nodeLib, "node_modules.k-staging");
        if (staging.exists()) KernelUpgrade.deleteDirAsync(staging);
        staging = new File(nodeLib, "node_modules.k-staging-" + System.currentTimeMillis());
        if (!staging.mkdirs()) return "无法创建暂存目录：" + staging.getAbsolutePath();

        final String[] registries = Region.npmRegistries(c);
        say(cb, "使用镜像源：" + registries[0] + "（失败自动切备用源）");

        final File stagingFinal = staging;
        final long usableSpace = nodeLib.getUsableSpace();
        final int total = items.size();
        final AtomicInteger done = new AtomicInteger(0);
        final AtomicInteger lastReported = new AtomicInteger(0);

        ExecutorService pool = Executors.newFixedThreadPool(WORKERS);
        List<Future<String>> futures = new ArrayList<>(total);
        for (final PkgItem item : items) {
            futures.add(pool.submit((Callable<String>) () -> {
                if (item.optional) {
                    boolean skipForSu = BuildConfig.IS_SU_EDITION
                            && item.dir.contains("libreoffice-kit-linux-arm64");
                    boolean skipForSpace = usableSpace > 0 && usableSpace < OPTIONAL_MIN_FREE_BYTES;
                    if (skipForSu || skipForSpace) {
                        say(cb, "↷ 跳过可选大型组件：" + item.dir
                                + (skipForSu ? "（极速直跑版按需省略以节省 240 MB 空间）" : "（剩余存储不足 600 MB）"));
                        done.incrementAndGet();
                        return null;
                    }
                }
                String err = downloadAndExtract(item, stagingFinal, registries);
                if (err != null) {
                    if (item.optional) {
                        say(cb, "⚠ 可选组件下载跳过（不影响核心运行）：" + item.dir + " -> " + err);
                        done.incrementAndGet();
                        return null;
                    }
                    return item.dir + " -> " + err;
                }
                int d = done.incrementAndGet();
                int prev = lastReported.get();
                if (d == total || (d - prev >= 25 && lastReported.compareAndSet(prev, d))) {
                    say(cb, "已安装 " + d + " / " + total + " 个包（" + (d * 100 / total) + "%）");
                    frac(cb, 0.08f + 0.72f * (d / (float) total));
                }
                return null;
            }));
        }

        List<String> errors = new ArrayList<>();
        for (Future<String> f : futures) {
            try {
                String e = f.get();
                if (e != null) errors.add(e);
            } catch (Throwable t) {
                errors.add(String.valueOf(t));
            }
        }
        pool.shutdownNow();

        if (!errors.isEmpty()) {
            KernelUpgrade.deleteDirAsync(staging);
            return "下载/解压失败（" + errors.size() + " 个包，首条：" + errors.get(0) + "）";
        }
        say(cb, "全部 " + total + " 个包解压完成（用时 " + ((System.currentTimeMillis() - t0) / 1000) + " 秒），准备原子切换…");
        frac(cb, 0.84f);

        // 3. 把原目录里的 npm / corepack / pnpm 迁进 staging，保证包管理器完整保留
        String[] keepTools = {"npm", "corepack", "pnpm"};
        List<String> movedTools = new ArrayList<>();
        for (String tool : keepTools) {
            File src = new File(liveNm, tool);
            File dst = new File(staging, tool);
            if (src.exists() && !dst.exists()) {
                if (src.renameTo(dst)) movedTools.add(tool);
            }
        }

        // 4. 毫秒级原子切换 node_modules
        File prevNm = new File(nodeLib, "node_modules.prev-rc5-" + System.currentTimeMillis());
        boolean hadLive = liveNm.exists();
        if (hadLive && !liveNm.renameTo(prevNm)) {
            restoreTools(staging, liveNm, movedTools);
            KernelUpgrade.deleteDirAsync(staging);
            return "无法原子切换 node_modules（旧目录仍完好）";
        }
        if (!staging.renameTo(liveNm)) {
            if (hadLive) prevNm.renameTo(liveNm);
            restoreTools(staging, liveNm, movedTools);
            KernelUpgrade.deleteDirAsync(staging);
            return "暂存目录切换失败（已回滚旧内核）";
        }

        // 5. 补齐启动器、可执行位与已知内核热修补，然后做完整自检
        KernelUpgrade.ensureDshLauncher(c);
        KernelUpgrade.repairExecBits(c);
        int hotfixed = KernelUpgrade.applyKnownKernelHotfixes(c);
        if (hotfixed > 0) say(cb, "已自动应用内核热修补（dsh-system-prompt order 补丁）");
        frac(cb, 0.90f);

        String nowVer = KernelUpgrade.installedVersion(c);
        List<String> miss = KernelUpgrade.missingNestedPackages(c);
        String probe = miss.isEmpty() ? KernelUpgrade.probeKernel(c, line -> say(cb, "  " + line)) : null;

        if (!targetVer.equals(nowVer) || !miss.isEmpty() || probe != null) {
            String why = !targetVer.equals(nowVer)
                    ? ("版本不匹配（期望 " + targetVer + "，实际 " + nowVer + "）")
                    : (!miss.isEmpty() ? ("缺失子包：" + miss) : ("自检未通过：" + probe));
            say(cb, "⚠ 校验未通过（" + why + "），正在 1ms 原子回滚旧内核…");
            if (hadLive && prevNm.exists()) {
                File badNew = new File(nodeLib, "node_modules.bad-" + System.currentTimeMillis());
                liveNm.renameTo(badNew);
                restoreTools(badNew, prevNm, movedTools);
                prevNm.renameTo(liveNm);
                KernelUpgrade.ensureDshLauncher(c);
                KernelUpgrade.repairExecBits(c);
                KernelUpgrade.deleteDirAsync(badNew);
            }
            return "纯 Java 内核校验失败：" + why;
        }

        // 6. 校验全通：旧目录转后台低优先级清理（不卡启动）
        if (hadLive && prevNm.exists()) {
            KernelUpgrade.deleteDirAsync(prevNm);
        }
        // 同时清理历史上残留的 @deepseek-ai.prev*，避免下次启动误判为中断
        try {
            File[] oldPrev = liveNm.listFiles();
            if (oldPrev != null) {
                for (File f : oldPrev) {
                    if (f.getName().startsWith("@deepseek-ai.prev") || f.getName().startsWith("@deepseek-ai.broken")) {
                        KernelUpgrade.deleteDirAsync(f);
                    }
                }
            }
        } catch (Throwable ignore) { }

        frac(cb, 1f);
        say(cb, "✅ 内核 " + targetVer + " 已通过纯 Java 零 SIGBUS 通道安装并验证完成（总耗时 "
                + ((System.currentTimeMillis() - t0) / 1000) + " 秒）");
        return null;
    }

    private static void restoreTools(File fromNm, File toNm, List<String> moved) {
        for (String tool : moved) {
            try {
                File s = new File(fromNm, tool);
                File d = new File(toNm, tool);
                if (s.exists() && !d.exists()) s.renameTo(d);
            } catch (Throwable ignore) { }
        }
    }

    private static String downloadAndExtract(PkgItem item, File stagingRoot, String[] registries) {
        String lastErr = "未知错误";
        File destDir = new File(stagingRoot, item.dir);
        for (int attempt = 0; attempt < MAX_RETRIES; attempt++) {
            String reg = registries[attempt % registries.length];
            String urlStr = trimTrailingSlash(reg) + item.path;
            HttpURLConnection conn = null;
            try {
                if (!destDir.mkdirs() && !destDir.isDirectory()) {
                    throw new IOException("无法创建目录 " + destDir);
                }
                String baseCanon = destDir.getCanonicalPath();
                URL u = new URL(urlStr);
                conn = (HttpURLConnection) u.openConnection();
                conn.setInstanceFollowRedirects(true);
                int readMs = item.optional ? 180_000 : 60_000;
                conn.setConnectTimeout(15_000);
                conn.setReadTimeout(readMs);
                conn.setRequestProperty("User-Agent", "Tdsh-PureKernel/1.0");
                int code = conn.getResponseCode();
                if (code >= 300 && code < 400) {
                    String loc = conn.getHeaderField("Location");
                    conn.disconnect();
                    if (loc == null || loc.isEmpty()) throw new IOException("重定向无 Location");
                    conn = (HttpURLConnection) new URL(loc).openConnection();
                    conn.setConnectTimeout(15_000);
                    conn.setReadTimeout(readMs);
                    code = conn.getResponseCode();
                }
                if (code != 200) throw new IOException("HTTP " + code + " (" + urlStr + ")");

                try (InputStream raw = new BufferedInputStream(conn.getInputStream(), 32 * 1024);
                     GZIPInputStream gz = new GZIPInputStream(raw, 32 * 1024);
                     TarArchiveInputStream tin = new TarArchiveInputStream(gz)) {
                    byte[] buf = new byte[32 * 1024];
                    TarArchiveEntry entry;
                    while ((entry = tin.getNextEntry()) != null) {
                        String rel = stripFirstSegment(entry.getName());
                        if (rel == null || rel.isEmpty()) continue;
                        File out = new File(destDir, rel);
                        String outCanon = out.getCanonicalPath();
                        if (!outCanon.equals(baseCanon) && !outCanon.startsWith(baseCanon + File.separator)) {
                            continue;
                        }
                        if (entry.isDirectory()) {
                            //noinspection ResultOfMethodCallIgnored
                            out.mkdirs();
                            continue;
                        }
                        File parent = out.getParentFile();
                        if (parent != null) //noinspection ResultOfMethodCallIgnored
                            parent.mkdirs();
                        if (entry.isSymbolicLink()) {
                            try {
                                //noinspection ResultOfMethodCallIgnored
                                out.delete();
                                android.system.Os.symlink(entry.getLinkName(), out.getAbsolutePath());
                            } catch (Throwable ignore) { }
                            continue;
                        }
                        if (!entry.isFile()) continue;
                        try (OutputStream os = new FileOutputStream(out)) {
                            int n;
                            while ((n = tin.read(buf)) > 0) os.write(buf, 0, n);
                        }
                        int mode = entry.getMode() & 0777;
                        boolean needExec = (mode & 0111) != 0
                                || out.getName().equals("spawn-helper")
                                || out.getName().equals("rg")
                                || out.getName().endsWith(".node");
                        if (needExec) {
                            try { android.system.Os.chmod(out.getAbsolutePath(), mode != 0 ? (mode | 0111) : 0755); } catch (Throwable ignore) { }
                        }
                    }
                }
                return null;
            } catch (Throwable t) {
                lastErr = t.getClass().getSimpleName() + ": " + t.getMessage();
                try { Thread.sleep(400L * (attempt + 1)); } catch (InterruptedException ie) {
                    Thread.currentThread().interrupt();
                    return "安装被中断";
                }
            } finally {
                if (conn != null) {
                    try { conn.disconnect(); } catch (Throwable ignore) { }
                }
            }
        }
        return lastErr;
    }

    /** 剥掉 npm tarball 首段（通常是 package/），保留内部相对路径。 */
    private static String stripFirstSegment(String raw) {
        if (raw == null) return null;
        String s = raw.replace('\\', '/');
        while (s.startsWith("./")) s = s.substring(2);
        while (s.startsWith("/")) s = s.substring(1);
        int slash = s.indexOf('/');
        if (slash < 0) return "";
        return s.substring(slash + 1);
    }

    private static String trimTrailingSlash(String s) {
        if (s == null) return "";
        while (s.endsWith("/")) s = s.substring(0, s.length() - 1);
        return s;
    }

    private static String readAsset(Context c, String name) throws IOException {
        try (InputStream in = c.getAssets().open(name);
             ByteArrayOutputStream bos = new ByteArrayOutputStream()) {
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) > 0) bos.write(buf, 0, n);
            return new String(bos.toByteArray(), StandardCharsets.UTF_8);
        }
    }

    private static void say(ProgressListener cb, String line) {
        Log.i(TAG, line);
        if (cb != null) {
            try { cb.onLine(line); } catch (Throwable ignore) { }
        }
    }

    private static void frac(ProgressListener cb, float f) {
        if (cb != null) {
            try { cb.onFraction(f); } catch (Throwable ignore) { }
        }
    }
}
