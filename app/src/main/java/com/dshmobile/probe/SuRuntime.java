package com.dshmobile.probe;

import android.content.Context;
import android.os.Build;
import android.system.Os;
import android.util.Log;

import org.apache.commons.compress.archivers.tar.TarArchiveEntry;
import org.apache.commons.compress.archivers.tar.TarArchiveInputStream;

import java.io.BufferedInputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.zip.GZIPInputStream;

/**
 * Tdsh—su 专属极速直跑运行时（零 Ubuntu / 零 proot / 零 ptrace 开销）。
 *
 * <h3>为什么能做到秒启动</h3>
 * <ul>
 *   <li>不再下载 150 MB Ubuntu rootfs，APK 内置约 4 MB 的精简 arm64 glibc + busybox-static + bash + CA 证书包
 *       （{@code assets/su-glibc-arm64.tar.gz}），首次解压仅需 ~0.4 秒。</li>
 *   <li>彻底移除 {@code proot}（无 ptrace 系统调用拦截），直接通过 glibc 动态链接器运行官方 arm64 Node 24：
 *       <pre>{@code <rootfs>/lib/ld-linux-aarch64.so.1 --library-path <rootfs>/lib <nodeBin> <dshBinJs> ...}</pre>
 *       所有 glibc 原生插件（{@code node-addon-system}、{@code sharp}、{@code koffi}）原速加载，冷启动缩短至 1.5–3 秒。</li>
 *   <li>通过 {@code NODE_OPTIONS=--require=<rootfs>/etc/su-preload.cjs} 注入：
 *       切网连接回收（#1）、双栈 DNS 兼容与 Android 实时 DNS（#2）、以及裸 Android 兼容层
 *       （{@code os.userInfo}、{@code fs.link} 兜底、{@code child_process} 路径重写、桥端口路由）。</li>
 * </ul>
 */
public final class SuRuntime {

    private static final String TAG = "TDSH_SU";
    private static final String BUNDLE_ASSET = "su-glibc-arm64.tgz";
    private static final String PRELOAD_ASSET = "su-preload.cjs";
    private static final String MARKER_VERSION = "su-glibc-v2-android";
    private static final String PNPM_VERSION = "9.15.9";
    private static final String PNPM_TARBALL_PATH = "/pnpm/-/pnpm-" + PNPM_VERSION + ".tgz";

    private SuRuntime() { }

    public static File rootfs(File base) {
        return new File(base, "rootfs");
    }

    public static File ldSo(File base) {
        return new File(rootfs(base), "lib/ld-linux-aarch64.so.1");
    }

    public static File libDir(File base) {
        return new File(rootfs(base), "lib");
    }

    public static File busybox(File base) {
        return new File(rootfs(base), "bin/busybox");
    }

    public static File bashReal(File base) {
        return new File(rootfs(base), "libexec/bash.real");
    }

    public static File preloadFile(File base) {
        return new File(rootfs(base), "etc/su-preload.cjs");
    }

    public static File nodeBin(File base) {
        return new File(rootfs(base), "opt/" + Env.NODE_DIR + "/bin/node");
    }

    public static File dshBinJs(File base) {
        return new File(rootfs(base), "opt/" + Env.NODE_DIR + "/lib/node_modules/@deepseek-ai/dsh/lib/bin.js");
    }

    public static File pnpmCjs(File base) {
        return new File(rootfs(base), "opt/pnpm-9/bin/pnpm.cjs");
    }

    public static File pnpxCjs(File base) {
        return new File(rootfs(base), "opt/pnpm-9/bin/pnpx.cjs");
    }

    /**
     * 纯 Java 零 proot 补齐纯 JS 版 pnpm 9.15.9（用于 DSH 插件安装与 dsh plugin 命令）。
     * pnpm 12 原生二进制写死 /lib/ld-linux-aarch64.so.1 在裸机 Android 不可用；
     * pnpm 9.15.9 为纯 JS，通过 rootfs/bin/pnpm 包装经 glibc loader 直跑 node。
     */
    public static synchronized String ensureSuPnpm(Context ctx, File base) {
        try {
            File cjs = pnpmCjs(base);
            if (cjs.isFile() && cjs.length() > 0) {
                writeWrappers(base);
                return "pnpm " + PNPM_VERSION + " 已就绪";
            }
            File rf = rootfs(base);
            File optDir = new File(rf, "opt");
            mkdirs(optDir);
            File targetDir = new File(optDir, "pnpm-9");
            File staging = new File(optDir, "pnpm-9.staging-" + System.currentTimeMillis());
            mkdirs(staging);

            String[] registries = Region.npmRegistries(ctx);
            String lastErr = "未知错误";
            boolean ok = false;
            for (int attempt = 0; attempt < 4 && !ok; attempt++) {
                String reg = registries[attempt % registries.length];
                while (reg.endsWith("/")) reg = reg.substring(0, reg.length() - 1);
                String urlStr = reg + PNPM_TARBALL_PATH;
                HttpURLConnection conn = null;
                try {
                    Env.deleteRecursively(staging);
                    mkdirs(staging);
                    String baseCanon = staging.getCanonicalPath();
                    conn = (HttpURLConnection) new URL(urlStr).openConnection();
                    conn.setInstanceFollowRedirects(true);
                    conn.setConnectTimeout(15_000);
                    conn.setReadTimeout(60_000);
                    conn.setRequestProperty("User-Agent", "Tdsh-Su-Pnpm/1.0");
                    int code = conn.getResponseCode();
                    if (code >= 300 && code < 400) {
                        String loc = conn.getHeaderField("Location");
                        conn.disconnect();
                        if (loc == null || loc.isEmpty()) throw new IOException("重定向无 Location");
                        conn = (HttpURLConnection) new URL(loc).openConnection();
                        conn.setConnectTimeout(15_000);
                        conn.setReadTimeout(60_000);
                        code = conn.getResponseCode();
                    }
                    if (code != 200) throw new IOException("HTTP " + code);

                    byte[] buf = new byte[32 * 1024];
                    try (InputStream raw = new BufferedInputStream(conn.getInputStream(), 32 * 1024);
                         GZIPInputStream gz = new GZIPInputStream(raw, 32 * 1024);
                         TarArchiveInputStream tin = new TarArchiveInputStream(gz)) {
                        TarArchiveEntry entry;
                        while ((entry = tin.getNextEntry()) != null) {
                            String name = entry.getName();
                            if (name == null) continue;
                            String rel = name.replace('\\', '/');
                            while (rel.startsWith("./")) rel = rel.substring(2);
                            while (rel.startsWith("/")) rel = rel.substring(1);
                            int slash = rel.indexOf('/');
                            rel = slash < 0 ? "" : rel.substring(slash + 1);
                            if (rel.isEmpty()) continue;
                            File out = new File(staging, rel);
                            String outCanon = out.getCanonicalPath();
                            if (!outCanon.equals(baseCanon) && !outCanon.startsWith(baseCanon + File.separator)) {
                                continue;
                            }
                            if (entry.isDirectory()) {
                                mkdirs(out);
                            } else if (entry.isSymbolicLink()) {
                                File parent = out.getParentFile();
                                if (parent != null) mkdirs(parent);
                                if (out.exists() || isSymlink(out)) {
                                    //noinspection ResultOfMethodCallIgnored
                                    out.delete();
                                }
                                if (Build.VERSION.SDK_INT >= 21) {
                                    try { Os.symlink(entry.getLinkName(), out.getAbsolutePath()); } catch (Throwable ignore) { }
                                }
                            } else if (entry.isFile()) {
                                File parent = out.getParentFile();
                                if (parent != null) mkdirs(parent);
                                try (FileOutputStream fos = new FileOutputStream(out)) {
                                    int n;
                                    while ((n = tin.read(buf)) > 0) fos.write(buf, 0, n);
                                }
                                if ((entry.getMode() & 0111) != 0) chmodExec(out);
                            }
                        }
                    }
                    if (new File(staging, "bin/pnpm.cjs").isFile()) {
                        ok = true;
                    } else {
                        lastErr = "包内缺少 bin/pnpm.cjs";
                    }
                } catch (Throwable t) {
                    lastErr = t.getClass().getSimpleName() + ": " + t.getMessage();
                    try { Thread.sleep(500L * (attempt + 1)); } catch (InterruptedException ie) {
                        Thread.currentThread().interrupt();
                        break;
                    }
                } finally {
                    if (conn != null) {
                        try { conn.disconnect(); } catch (Throwable ignore) { }
                    }
                }
            }
            if (!ok) {
                Env.deleteRecursively(staging);
                return "后台补纯 JS pnpm 失败（" + lastErr + "），下次启动将重试";
            }
            if (targetDir.exists()) Env.deleteRecursively(targetDir);
            if (!staging.renameTo(targetDir)) {
                Env.deleteRecursively(staging);
                return "后台补 pnpm 切换目录失败";
            }
            writeWrappers(base);
            return "pnpm " + PNPM_VERSION + "（纯 JS）已装好，插件市场与第三方插件安装可用";
        } catch (Throwable t) {
            return "后台补 pnpm 异常：" + t.getMessage();
        }
    }

    /** 精简 glibc 包是否已解压到位。 */
    public static boolean isGlibcReady(File base) {
        return ldSo(base).isFile()
                && new File(libDir(base), "libc.so.6").isFile()
                && bashReal(base).isFile();
    }

    /** Tdsh—su 全部运行时（精简 glibc + Node + DSH）是否已就绪。 */
    public static boolean isInstalled(File base) {
        return isGlibcReady(base)
                && nodeBin(base).isFile()
                && dshBinJs(base).isFile();
    }

    /**
     * 解压 APK 内置的 4 MB 精简 glibc 运行时并落盘 {@code su-preload.cjs} 与包装脚本。
     * 幂等：若已就绪，仅刷新 {@code su-preload.cjs} 与包装脚本（~2 ms）。
     */
    public static void ensureRuntime(Context ctx, File base) throws Exception {
        File rf = rootfs(base);
        File marker = new File(rf, ".su-glibc-ready");
        boolean markerOk = false;
        if (marker.isFile()) {
            try {
                byte[] b = new byte[64];
                try (java.io.FileInputStream fis = new java.io.FileInputStream(marker)) {
                    int n = fis.read(b);
                    if (n > 0) markerOk = MARKER_VERSION.equals(new String(b, 0, n, StandardCharsets.UTF_8).trim());
                }
            } catch (Throwable ignore) { }
        }
        if (!isGlibcReady(base) || !markerOk) {
            long t0 = System.currentTimeMillis();
            if (!rf.exists()) {
                //noinspection ResultOfMethodCallIgnored
                rf.mkdirs();
            }
            extractTarGzAsset(ctx, BUNDLE_ASSET, rf);
            // 确保关键可执行文件具备 +x
            chmodExec(ldSo(base));
            chmodExec(busybox(base));
            chmodExec(bashReal(base));
            writeUtf8(marker, MARKER_VERSION + "\n");
            Log.i(TAG, "精简 glibc 解压完成，耗时 " + (System.currentTimeMillis() - t0) + " ms");
        }

        // 创建标准目录结构（完全在私有 rootfs 下，不依赖 /root 或 /tmp）
        mkdirs(new File(rf, "root/.dsh/profiles/web"));
        mkdirs(new File(rf, "root/.agents"));
        mkdirs(new File(rf, "root/.node-compile-cache"));
        mkdirs(new File(rf, "root/.local/share/pnpm/store"));
        mkdirs(new File(rf, "root/.local/state"));
        mkdirs(new File(rf, "root/.cache/npm"));
        mkdirs(new File(rf, "root/.config"));
        mkdirs(new File(rf, "tmp"));
        mkdirs(new File(rf, "etc/ssl/certs"));
        mkdirs(new File(rf, "run/dsh-network"));
        mkdirs(new File(rf, "run/dsh-phone"));
        mkdirs(new File(rf, "bin"));

        // 总是同步最新版 su-preload.cjs，确保升级 APK 立即生效
        copyAsset(ctx, PRELOAD_ASSET, preloadFile(base));

        // 写 bin/bash、bin/node、bin/dsh 包装脚本（兼容外部脚本直接调用）
        writeWrappers(base);

        // 同步实时 Android DNS 到 rootfs/etc/resolv.conf
        NetworkEpochMonitor.syncDnsFromSystem(ctx, base);
    }

    private static void writeWrappers(File base) {
        try {
            File rf = rootfs(base);
            String ld = ldSo(base).getAbsolutePath();
            String lib = libDir(base).getAbsolutePath();
            String bash = bashReal(base).getAbsolutePath();
            String node = nodeBin(base).getAbsolutePath();
            String dshJs = dshBinJs(base).getAbsolutePath();

            // 清理可能残留的 Ubuntu busybox-static 软链（静态链接旧 glibc 在 App seccomp 下会 SIGSYS），
            // 让常规 POSIX 命令（ls/cat/grep/sed/find/tar 等）直接走系统原生 Bionic Toybox。
            File binDir = new File(rf, "bin");
            File[] bins = binDir.listFiles();
            if (bins != null) {
                for (File f : bins) {
                    String n = f.getName();
                    if ("bash".equals(n) || "sh".equals(n) || "node".equals(n)
                            || "dsh".equals(n) || "phone".equals(n)
                            || "npm".equals(n) || "npx".equals(n)
                            || "pnpm".equals(n) || "pnpx".equals(n)
                            || "env".equals(n)) continue;
                    //noinspection ResultOfMethodCallIgnored
                    f.delete();
                }
            }

            File shWrap = new File(rf, "bin/sh");
            if (isSymlink(shWrap)) {
                //noinspection ResultOfMethodCallIgnored
                shWrap.delete();
            }
            writeUtf8(shWrap, "#!/system/bin/sh\nexec /system/bin/sh \"$@\"\n");
            chmodExec(shWrap);

            File envWrap = new File(rf, "bin/env");
            if (isSymlink(envWrap)) {
                //noinspection ResultOfMethodCallIgnored
                envWrap.delete();
            }
            writeUtf8(envWrap, "#!/system/bin/sh\nexec /system/bin/env \"$@\"\n");
            chmodExec(envWrap);

            File bashWrap = new File(rf, "bin/bash");
            writeUtf8(bashWrap,
                    "#!/system/bin/sh\n"
                            + "export GLIBC_TUNABLES=glibc.pthread.rseq=0\n"
                            + "exec \"" + ld + "\" --library-path \"" + lib + "\" \"" + bash + "\" \"$@\"\n");
            chmodExec(bashWrap);

            File nodeWrap = new File(rf, "bin/node");
            writeUtf8(nodeWrap,
                    "#!/system/bin/sh\n"
                            + "export GLIBC_TUNABLES=glibc.pthread.rseq=0 UV_USE_IO_URING=0\n"
                            + "exec \"" + ld + "\" --library-path \"" + lib + "\" \"" + node + "\" \"$@\"\n");
            chmodExec(nodeWrap);

            File dshWrap = new File(rf, "bin/dsh");
            writeUtf8(dshWrap,
                    "#!/system/bin/sh\n"
                            + "export GLIBC_TUNABLES=glibc.pthread.rseq=0 UV_USE_IO_URING=0\n"
                            + "exec \"" + ld + "\" --library-path \"" + lib + "\" \"" + node + "\" \"" + dshJs + "\" \"$@\"\n");
            chmodExec(dshWrap);

            String npmCliJs = new File(rf, "opt/" + Env.NODE_DIR + "/lib/node_modules/npm/bin/npm-cli.js").getAbsolutePath();
            File npmWrap = new File(rf, "bin/npm");
            writeUtf8(npmWrap,
                    "#!/system/bin/sh\n"
                            + "export GLIBC_TUNABLES=glibc.pthread.rseq=0 UV_USE_IO_URING=0\n"
                            + "exec \"" + ld + "\" --library-path \"" + lib + "\" \"" + node + "\" \"" + npmCliJs + "\" \"$@\"\n");
            chmodExec(npmWrap);

            String npxCliJs = new File(rf, "opt/" + Env.NODE_DIR + "/lib/node_modules/npm/bin/npx-cli.js").getAbsolutePath();
            File npxWrap = new File(rf, "bin/npx");
            writeUtf8(npxWrap,
                    "#!/system/bin/sh\n"
                            + "export GLIBC_TUNABLES=glibc.pthread.rseq=0 UV_USE_IO_URING=0\n"
                            + "exec \"" + ld + "\" --library-path \"" + lib + "\" \"" + node + "\" \"" + npxCliJs + "\" \"$@\"\n");
            chmodExec(npxWrap);

            File pnpmJs = pnpmCjs(base);
            if (pnpmJs.isFile()) {
                File pnpmWrap = new File(rf, "bin/pnpm");
                writeUtf8(pnpmWrap,
                        "#!/system/bin/sh\n"
                                + "export GLIBC_TUNABLES=glibc.pthread.rseq=0 UV_USE_IO_URING=0 npm_config_package_import_method=copy\n"
                                + "exec \"" + ld + "\" --library-path \"" + lib + "\" \"" + node + "\" \"" + pnpmJs.getAbsolutePath() + "\" \"$@\"\n");
                chmodExec(pnpmWrap);
            }
            File pnpxJs = pnpxCjs(base);
            if (pnpxJs.isFile()) {
                File pnpxWrap = new File(rf, "bin/pnpx");
                writeUtf8(pnpxWrap,
                        "#!/system/bin/sh\n"
                                + "export GLIBC_TUNABLES=glibc.pthread.rseq=0 UV_USE_IO_URING=0 npm_config_package_import_method=copy\n"
                                + "exec \"" + ld + "\" --library-path \"" + lib + "\" \"" + node + "\" \"" + pnpxJs.getAbsolutePath() + "\" \"$@\"\n");
                chmodExec(pnpxWrap);
            }

            String phoneJs = new File(rf, "usr/local/bin/phone").getAbsolutePath();
            File phoneWrap = new File(rf, "bin/phone");
            writeUtf8(phoneWrap,
                    "#!/system/bin/sh\n"
                            + "export GLIBC_TUNABLES=glibc.pthread.rseq=0 UV_USE_IO_URING=0\n"
                            + "exec \"" + ld + "\" --library-path \"" + lib + "\" \"" + node + "\" \"" + phoneJs + "\" \"$@\"\n");
            chmodExec(phoneWrap);
        } catch (Throwable t) {
            Log.w(TAG, "写包装脚本失败: " + t);
        }
    }

    /**
     * 构造零 proot 直跑 DSH Web 的 ProcessBuilder。
     */
    public static ProcessBuilder buildDirectDshProcess(
            Context ctx, File base, String apiKey, String tokenDir) throws Exception {
        ensureRuntime(ctx, base);
        File rf = rootfs(base);
        File rootHome = new File(rf, "root");
        File tmpDir = new File(rf, "tmp");
        File wsDir = new File(Env.SDCARD_HOST, "dsh");
        mkdirs(wsDir);

        List<String> cmd = new ArrayList<>();
        cmd.add(ldSo(base).getAbsolutePath());
        cmd.add("--library-path");
        cmd.add(libDir(base).getAbsolutePath());
        cmd.add(nodeBin(base).getAbsolutePath());
        cmd.add(dshBinJs(base).getAbsolutePath());
        cmd.add("--profile");
        cmd.add("web");
        cmd.add("--host");
        cmd.add("127.0.0.1");
        cmd.add("--port");
        cmd.add(String.valueOf(Env.port()));
        cmd.add("--no-open");

        ProcessBuilder pb = new ProcessBuilder(cmd);
        pb.redirectErrorStream(true);
        pb.directory(wsDir.isDirectory() ? wsDir : rootHome);

        Map<String, String> env = pb.environment();
        populateSuEnv(ctx, base, env, tokenDir, apiKey);
        return pb;
    }

    /**
     * 构造在精简 glibc + busybox 环境下直接执行一条 shell 命令的 ProcessBuilder
     * （供容器终端、npm/node 子任务、健康自检使用，零 proot）。
     */
    public static ProcessBuilder buildDirectShellProcess(
            Context ctx, File base, String shellCmd, String tokenDir, String apiKey) {
        try {
            ensureRuntime(ctx, base);
        } catch (Throwable t) {
            Log.w(TAG, "ensureRuntime 失败: " + t);
        }
        File rf = rootfs(base);
        File rootHome = new File(rf, "root");
        mkdirs(rootHome);
        mkdirs(new File(rf, "tmp"));
        List<String> cmd = new ArrayList<>();
        File ld = ldSo(base);
        File bash = bashReal(base);
        if (ld.isFile() && bash.isFile()) {
            chmodExec(ld);
            chmodExec(bash);
            cmd.add(ld.getAbsolutePath());
            cmd.add("--library-path");
            cmd.add(libDir(base).getAbsolutePath());
            cmd.add(bash.getAbsolutePath());
            cmd.add("-c");
            cmd.add(shellCmd);
        } else {
            cmd.add("/system/bin/sh");
            cmd.add("-c");
            cmd.add(shellCmd);
        }

        ProcessBuilder pb = new ProcessBuilder(cmd);
        pb.redirectErrorStream(true);
        pb.directory(rootHome.isDirectory() ? rootHome : rf);
        populateSuEnv(ctx, base, pb.environment(), tokenDir, apiKey);
        return pb;
    }

    /** 直接以 glibc 动态链接器跑一次 node 命令（如 node -v）。 */
    public static ProcessBuilder buildDirectNodeProcess(
            Context ctx, File base, List<String> nodeArgs, String tokenDir) {
        try {
            ensureRuntime(ctx, base);
        } catch (Throwable ignore) { }
        List<String> cmd = new ArrayList<>();
        cmd.add(ldSo(base).getAbsolutePath());
        cmd.add("--library-path");
        cmd.add(libDir(base).getAbsolutePath());
        cmd.add(nodeBin(base).getAbsolutePath());
        if (nodeArgs != null) cmd.addAll(nodeArgs);

        ProcessBuilder pb = new ProcessBuilder(cmd);
        pb.redirectErrorStream(true);
        pb.directory(new File(rootfs(base), "root"));
        populateSuEnv(ctx, base, pb.environment(), tokenDir, null);
        return pb;
    }

    /**
     * 构造零 proot 直跑 {@code dsh plugin --profile web <args...>} 的 ProcessBuilder
     * （供内置插件市场安装/卸载插件使用，彻底摆脱 proot 与 Ubuntu rootfs 依赖）。
     */
    public static ProcessBuilder buildDirectDshPluginProcess(
            Context ctx, File base, String tokenDir, String registryOverride, String... pluginArgs) throws Exception {
        ensureRuntime(ctx, base);
        File rf = rootfs(base);
        File profileDir = new File(rf, "root/.dsh/profiles/web");
        mkdirs(profileDir);

        List<String> cmd = new ArrayList<>();
        cmd.add(ldSo(base).getAbsolutePath());
        cmd.add("--library-path");
        cmd.add(libDir(base).getAbsolutePath());
        cmd.add(nodeBin(base).getAbsolutePath());
        cmd.add(dshBinJs(base).getAbsolutePath());
        cmd.add("plugin");
        cmd.add("--profile");
        cmd.add("web");
        if (pluginArgs != null) {
            for (String a : pluginArgs) {
                if (a != null) cmd.add(a);
            }
        }

        ProcessBuilder pb = new ProcessBuilder(cmd);
        pb.redirectErrorStream(true);
        pb.directory(profileDir);
        Map<String, String> env = pb.environment();
        populateSuEnv(ctx, base, env, tokenDir, null);
        if (registryOverride != null && !registryOverride.isEmpty()) {
            env.put("npm_config_registry", registryOverride);
        }
        return pb;
    }

    /** 填充 Tdsh—su 裸机运行所需的全部环境变量。 */
    public static void populateSuEnv(
            Context ctx, File base, Map<String, String> env, String tokenDir, String apiKey) {
        File rf = rootfs(base);
        String rfPath = rf.getAbsolutePath();
        String rootHome = new File(rf, "root").getAbsolutePath();
        String dshHome = new File(rf, "root/.dsh").getAbsolutePath();
        String agentsHome = new File(rf, "root/.agents").getAbsolutePath();
        String tmpPath = new File(rf, "tmp").getAbsolutePath();
        String caFile = new File(rf, "etc/ssl/certs/ca-certificates.crt").getAbsolutePath();
        String preload = preloadFile(base).getAbsolutePath();
        String binPath = new File(rf, "bin").getAbsolutePath();
        String nodeBinDir = new File(rf, "opt/" + Env.NODE_DIR + "/bin").getAbsolutePath();

        // 清除可能干扰 glibc 链接器的 Android Bionic LD_PRELOAD / LD_LIBRARY_PATH
        env.remove("LD_PRELOAD");
        env.remove("LD_LIBRARY_PATH");

        env.put("HOME", rootHome);
        env.put("USER", "root");
        env.put("LOGNAME", "root");
        env.put("DSH_HOME", dshHome);
        env.put("DSH_AGENTS_HOME", agentsHome);
        env.put("TMPDIR", tmpPath);
        env.put("TEMP", tmpPath);
        env.put("TMP", tmpPath);
        env.put("TERM", "xterm-256color");
        // 精简 glibc 不含 locale-archive：用内建 C locale 消除 bash 每条命令 stderr 的 setlocale 警告
        env.put("LANG", "C");
        env.remove("LC_ALL");
        // 与主版 Env.containerCommand 对齐：Android 无 bubblewrap / Landlock，必须默认 danger-full-access
        env.put("DSH_PERMISSION_MODE", "danger-full-access");
        env.put("NO_UPDATE_NOTIFIER", "1");
        env.put("npm_config_package_import_method", "copy");
        env.put("XDG_DATA_HOME", new File(rf, "root/.local/share").getAbsolutePath());
        env.put("XDG_CACHE_HOME", new File(rf, "root/.cache").getAbsolutePath());
        env.put("XDG_CONFIG_HOME", new File(rf, "root/.config").getAbsolutePath());
        env.put("XDG_STATE_HOME", new File(rf, "root/.local/state").getAbsolutePath());
        env.put("PNPM_HOME", binPath);
        env.put("npm_config_store_dir", new File(rf, "root/.local/share/pnpm/store").getAbsolutePath());
        env.put("npm_config_cache", new File(rf, "root/.cache/npm").getAbsolutePath());
        if (ctx != null && !env.containsKey("npm_config_registry")) {
            String[] regs = Region.npmRegistries(ctx);
            if (regs != null && regs.length > 0 && regs[0] != null && !regs[0].isEmpty()) {
                env.put("npm_config_registry", regs[0]);
            }
        }
        env.put("SHELL", new File(rf, "bin/bash").getAbsolutePath());
        env.put("PATH", binPath + ":" + nodeBinDir + ":/system/bin:/system/xbin");

        // SSL 证书（Node + curl/busybox）
        env.put("SSL_CERT_FILE", caFile);
        env.put("NODE_EXTRA_CA_CERTS", caFile);

        // Node 启动加速 + 稳定性 + Android App SECCOMP 兼容
        // glibc 2.35+ 默认调用 rseq(293)，libuv 在 6.x 内核默认探测 io_uring_setup(425)，
        // 两者均会被 Android untrusted_app seccomp-bpf 直接 SIGSYS(159) 杀掉；必须关闭。
        env.put("GLIBC_TUNABLES", "glibc.pthread.rseq=0");
        env.put("UV_USE_IO_URING", "0");
        env.put("NODE_COMPILE_CACHE", new File(rf, "root/.node-compile-cache").getAbsolutePath());
        env.put("NARB_DISABLE_NATIVE_CACHE", "1");

        // 注入统一预加载脚本（裸 Android 兼容 + 双栈 DNS + 切网僵尸连接回收）与 IPv4 优先，
        // 统一经 Env.mergeNodeOptions 合并，绝不丢失 --require。
        env.put("NODE_OPTIONS", Env.mergeNodeOptions(
                env.get("NODE_OPTIONS"),
                "--dns-result-order=ipv4first --require=" + preload));

        // su-preload.cjs 所需元数据
        env.put("TDSH_SU_BARE", "1");
        env.put("TDSH_ROOTFS", rfPath);
        env.put("TDSH_LD_SO", ldSo(base).getAbsolutePath());
        env.put("TDSH_LIB_DIR", libDir(base).getAbsolutePath());
        env.put("TDSH_NODE_BIN", nodeBin(base).getAbsolutePath());
        env.put("TDSH_APP_BASE", base.getAbsolutePath());
        env.put("TDSH_SHARED_DIR", Env.SHARED_DIR);
        env.put("TDSH_RESOLV_FILE", NetworkEpochMonitor.resolvFile(base).getAbsolutePath());
        env.put("TDSH_NET_EPOCH_FILE", NetworkEpochMonitor.epochFile(base).getAbsolutePath());
        env.put("TDSH_DNS_MODE", ctx != null ? NetworkEpochMonitor.dnsMode(ctx) : NetworkEpochMonitor.DNS_AUTO);
        env.put("TDSH_NET_EPOCH", (ctx == null || NetworkEpochMonitor.isNetEpochEnabled(ctx)) ? "1" : "0");

        // 隔离的手机控制桥端口与 token 文件
        env.put("DSH_PHONE_PORT", String.valueOf(PhoneBridge.PORT));
        env.put("DSH_PHONE_URL", "http://127.0.0.1:" + PhoneBridge.PORT);
        if (tokenDir != null && !tokenDir.isEmpty()) {
            env.put("DSH_PHONE_TOKEN_FILE", new File(tokenDir, "token").getAbsolutePath());
        }

        if (apiKey != null && !apiKey.isEmpty()) {
            env.put("DEEPSEEK_API_KEY", apiKey);
        }

        // 确保 DSH 工作区环境变量指向真实共享目录
        env.put("DSH_WORKSPACE", Env.SDCARD_HOST + "/dsh");
        env.put("ANDROID_DATA", "/data");
        env.put("ANDROID_ROOT", "/system");
    }

    // ── 工具方法 ─────────────────────────────────────────────

    private static void extractTarGzAsset(Context ctx, String assetName, File destDir) throws Exception {
        byte[] buf = new byte[65536];
        try (InputStream raw = ctx.getAssets().open(assetName);
             BufferedInputStream bis = new BufferedInputStream(raw, 65536);
             GZIPInputStream gzis = new GZIPInputStream(bis, 65536);
             TarArchiveInputStream tis = new TarArchiveInputStream(gzis)) {
            TarArchiveEntry entry;
            while ((entry = tis.getNextEntry()) != null) {
                String name = entry.getName();
                if (name == null || name.isEmpty() || name.contains("..")) continue;
                File out = new File(destDir, name);
                if (entry.isDirectory()) {
                    mkdirs(out);
                } else if (entry.isSymbolicLink()) {
                    File parent = out.getParentFile();
                    if (parent != null) mkdirs(parent);
                    if (out.exists() || isSymlink(out)) {
                        //noinspection ResultOfMethodCallIgnored
                        out.delete();
                    }
                    String target = entry.getLinkName();
                    if (Build.VERSION.SDK_INT >= 21) {
                        Os.symlink(target, out.getAbsolutePath());
                    }
                } else if (entry.isFile()) {
                    File parent = out.getParentFile();
                    if (parent != null) mkdirs(parent);
                    if (out.exists() || isSymlink(out)) {
                        //noinspection ResultOfMethodCallIgnored
                        out.delete();
                    }
                    try (FileOutputStream fos = new FileOutputStream(out)) {
                        int n;
                        while ((n = tis.read(buf)) > 0) {
                            fos.write(buf, 0, n);
                        }
                    }
                    if ((entry.getMode() & 0111) != 0) {
                        chmodExec(out);
                    }
                }
            }
        }
    }

    private static boolean isSymlink(File f) {
        try {
            if (Build.VERSION.SDK_INT >= 21) {
                return android.system.OsConstants.S_ISLNK(Os.lstat(f.getAbsolutePath()).st_mode);
            }
        } catch (Throwable ignore) { }
        return false;
    }

    private static void copyAsset(Context ctx, String assetName, File dest) throws Exception {
        File parent = dest.getParentFile();
        if (parent != null) mkdirs(parent);
        byte[] buf = new byte[16384];
        try (InputStream in = ctx.getAssets().open(assetName);
             FileOutputStream out = new FileOutputStream(dest)) {
            int n;
            while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
        }
    }

    private static void writeUtf8(File f, String s) throws Exception {
        File parent = f.getParentFile();
        if (parent != null) mkdirs(parent);
        try (FileOutputStream fos = new FileOutputStream(f)) {
            fos.write(s.getBytes(StandardCharsets.UTF_8));
        }
    }

    private static void chmodExec(File f) {
        if (f == null || !f.exists()) return;
        //noinspection ResultOfMethodCallIgnored
        f.setExecutable(true, false);
        //noinspection ResultOfMethodCallIgnored
        f.setReadable(true, false);
    }

    private static void mkdirs(File d) {
        if (d != null && !d.exists()) {
            //noinspection ResultOfMethodCallIgnored
            d.mkdirs();
        }
    }
}
