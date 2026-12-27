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
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.zip.GZIPInputStream;

/**
 * 极速模式运行时后端：复用 Tdsh—su 的精简 glibc + 官方 Node 24 直跑（零 PRoot）。
 *
 * <h3>严格隔离保证</h3>
 * <ul>
 *   <li>在 {@code su} flavor 上沿用既有 {@code <base>/rootfs}，保障老 su 用户零迁移成本；</li>
 *   <li>在 {@code tdsh} flavor 上，精简 glibc、wrapper 与缓存全部隔离在 {@code <base>/runtime-su/}，
 *       <b>绝不改写老用户的 Ubuntu {@code <base>/rootfs/} 系统目录</b>；</li>
 *   <li>共享同一份用户数据目录（{@code rootfs/root/.dsh}）与官方 Node/DSH 目录，
 *       并由 {@link RuntimeSwitchManager} 保证单写入者互斥。</li>
 * </ul>
 */
public final class ExpressSuRuntime implements ContainerRuntime {

    private static final String TAG = "TDSH_EXPRESS_RT";
    private static final String BUNDLE_ASSET = "su-glibc-arm64.tgz";
    private static final String MARKER_VERSION = "express-glibc-v1";

    @Override
    public RuntimeMode mode() {
        return RuntimeMode.EXPRESS_SU;
    }

    @Override
    public boolean usesBareHostPaths() {
        return true;
    }

    @Override
    public File runtimeRoot(File base) {
        if (BuildConfig.IS_SU_EDITION) {
            return SuRuntime.rootfs(base);
        }
        return new File(base, "runtime-su");
    }

    private File ldSo(File base) {
        return new File(runtimeRoot(base), "lib/ld-linux-aarch64.so.1");
    }

    private File libDir(File base) {
        return new File(runtimeRoot(base), "lib");
    }

    private File bashReal(File base) {
        return new File(runtimeRoot(base), "libexec/bash.real");
    }

    private File preloadFile(File base) {
        if (BuildConfig.IS_SU_EDITION) return SuRuntime.preloadFile(base);
        return new File(runtimeRoot(base), "etc/su-preload.cjs");
    }

    private File nodeBin(File base) {
        return SuRuntime.nodeBin(base);
    }

    private File dshBinJs(File base) {
        return SuRuntime.dshBinJs(base);
    }

    private boolean isGlibcReady(File base) {
        return ldSo(base).isFile()
                && new File(libDir(base), "libc.so.6").isFile()
                && bashReal(base).isFile();
    }

    @Override
    public ProbeResult probe(Context ctx, File base) {
        boolean hasAsset = CompatProotRuntime.hasAsset(ctx, BUNDLE_ASSET);
        boolean glibcOk = isGlibcReady(base);
        if (!glibcOk && !hasAsset) {
            return new ProbeResult(mode(), false, false, false, false,
                    "不可用", "缺少内置精简 glibc 运行库资产（su-glibc-arm64.tgz）", 0L);
        }
        boolean nodeOk = nodeBin(base).isFile();
        boolean dshOk = dshBinJs(base).isFile();
        if (!nodeOk || !dshOk) {
            return new ProbeResult(mode(), true, false, false, false,
                    "需补齐 Node/DSH", "缺少 Node 24 或 DSH 内核（不含 GCC/CMake/Python/Git 等开发工具）", 0L);
        }
        return new ProbeResult(mode(), true, true, false, false,
                glibcOk ? "已就绪" : "可即刻解压就绪",
                null,
                CompatProotRuntime.dirSizeApprox(runtimeRoot(base)));
    }

    @Override
    public void prepare(Context ctx, File base) throws Exception {
        if (BuildConfig.IS_SU_EDITION) {
            SuRuntime.ensureRuntime(ctx, base);
            return;
        }
        File rt = runtimeRoot(base);
        File marker = new File(rt, ".express-ready");
        boolean markerOk = marker.isFile() && MARKER_VERSION.equals(Env.readFileText(marker).trim());
        if (!isGlibcReady(base) || !markerOk) {
            if (!rt.exists()) //noinspection ResultOfMethodCallIgnored
                rt.mkdirs();
            extractTarGzAsset(ctx, BUNDLE_ASSET, rt);
            chmodExec(ldSo(base));
            chmodExec(bashReal(base));
            Env.writeText(marker, MARKER_VERSION + "\n");
        }
        // 隔离创建缓存、原生插件 ABI 目录、临时目录与预加载脚本（绝不修改 rootfs/bin 或 rootfs/lib！）
        mkdirs(new File(rt, "bin"));
        mkdirs(new File(rt, "tmp"));
        mkdirs(new File(rt, "etc"));
        mkdirs(new File(rt, "native-addons-arm64"));
        mkdirs(new File(rt, "node-compile-cache"));
        // 确保共享用户数据目录存在（只建目录，绝不覆盖用户文件）
        File dataRoot = new File(base, "rootfs");
        mkdirs(new File(dataRoot, "root/.dsh/profiles/web"));
        mkdirs(new File(dataRoot, "root/.agents"));
        mkdirs(new File(dataRoot, "run/dsh-network"));
        mkdirs(new File(dataRoot, "run/dsh-phone"));

        syncPreloadTo(ctx, preloadFile(base));
        writeIsolatedWrappers(base, rt);
        NetworkEpochMonitor.syncDnsFromSystem(ctx, base);
    }

    @Override
    public ProcessBuilder buildDshWebProcess(
            Context ctx, File base, String apiKey, String tokenDir,
            List<String> relayEnv, int heapMb) throws Exception {
        prepare(ctx, base);
        if (BuildConfig.IS_SU_EDITION) {
            ProcessBuilder pb = SuRuntime.buildDirectDshProcess(ctx, base, apiKey, tokenDir);
            applyExtraDshEnv(pb.environment(), relayEnv, heapMb);
            pb.environment().put("TDSH_RUNTIME_MODE", mode().id);
            return pb;
        }
        File dataRoot = new File(base, "rootfs");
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
        pb.directory(wsDir.isDirectory() ? wsDir : new File(dataRoot, "root"));
        populateIsolatedEnv(ctx, base, pb.environment(), tokenDir, apiKey);
        applyExtraDshEnv(pb.environment(), relayEnv, heapMb);
        applyWebRegistryDefault(ctx, dataRoot, pb.environment());
        return pb;
    }

    @Override
    public ProcessBuilder buildShellProcess(
            Context ctx, File base, String shellCmd, String tokenDir, String apiKey) {
        try {
            prepare(ctx, base);
        } catch (Throwable t) {
            Log.w(TAG, "prepare failed: " + t);
        }
        if (BuildConfig.IS_SU_EDITION) {
            return SuRuntime.buildDirectShellProcess(ctx, base, shellCmd, tokenDir, apiKey);
        }
        List<String> cmd = new ArrayList<>();
        if (ldSo(base).isFile() && bashReal(base).isFile()) {
            cmd.add(ldSo(base).getAbsolutePath());
            cmd.add("--library-path");
            cmd.add(libDir(base).getAbsolutePath());
            cmd.add(bashReal(base).getAbsolutePath());
            cmd.add("-c");
            cmd.add(shellCmd);
        } else {
            cmd.add("/system/bin/sh");
            cmd.add("-c");
            cmd.add(shellCmd);
        }
        ProcessBuilder pb = new ProcessBuilder(cmd);
        pb.redirectErrorStream(true);
        pb.directory(new File(base, "rootfs/root"));
        populateIsolatedEnv(ctx, base, pb.environment(), tokenDir, apiKey);
        return pb;
    }

    @Override
    public ProcessBuilder buildNodeProcess(
            Context ctx, File base, List<String> nodeArgs, String tokenDir) {
        try { prepare(ctx, base); } catch (Throwable ignore) { }
        if (BuildConfig.IS_SU_EDITION) {
            return SuRuntime.buildDirectNodeProcess(ctx, base, nodeArgs, tokenDir);
        }
        List<String> cmd = new ArrayList<>();
        cmd.add(ldSo(base).getAbsolutePath());
        cmd.add("--library-path");
        cmd.add(libDir(base).getAbsolutePath());
        cmd.add(nodeBin(base).getAbsolutePath());
        if (nodeArgs != null) cmd.addAll(nodeArgs);
        ProcessBuilder pb = new ProcessBuilder(cmd);
        pb.redirectErrorStream(true);
        pb.directory(new File(base, "rootfs/root"));
        populateIsolatedEnv(ctx, base, pb.environment(), tokenDir, null);
        return pb;
    }

    @Override
    public ProcessBuilder buildDshPluginProcess(
            Context ctx, File base, String tokenDir, String registryOverride,
            String... pluginArgs) throws Exception {
        prepare(ctx, base);
        if (BuildConfig.IS_SU_EDITION) {
            return SuRuntime.buildDirectDshPluginProcess(ctx, base, tokenDir, registryOverride, pluginArgs);
        }
        File profileDir = new File(base, "rootfs/root/.dsh/profiles/web");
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
            for (String a : pluginArgs) if (a != null) cmd.add(a);
        }
        ProcessBuilder pb = new ProcessBuilder(cmd);
        pb.redirectErrorStream(true);
        pb.directory(profileDir);
        populateIsolatedEnv(ctx, base, pb.environment(), tokenDir, null);
        if (registryOverride != null && !registryOverride.isEmpty()) {
            pb.environment().put("npm_config_registry", registryOverride);
        }
        return pb;
    }

    @Override
    public HealthResult checkHealth(Context ctx, File base) {
        ProbeResult pr = probe(ctx, base);
        if (!pr.available || !pr.ready) {
            return new HealthResult(false, false, pr.missingReason != null ? pr.missingReason : "极速模式未就绪");
        }
        return new HealthResult(true, false, "极速模式就绪（精简 glibc 直跑，无完整 Linux 编译链）");
    }

    @Override
    public int stopProcesses(File base) {
        int n = Env.killStaleDsh(base);
        n += killByMarker(runtimeRoot(base).getAbsolutePath());
        return n;
    }

    @Override
    public String recover(Context ctx, File base) {
        try {
            prepare(ctx, base);
            return "已重建隔离精简 glibc 运行库与包装脚本";
        } catch (Throwable t) {
            return "极速模式恢复失败：" + t.getMessage();
        }
    }

    private void populateIsolatedEnv(Context ctx, File base, Map<String, String> env,
                                     String tokenDir, String apiKey) {
        File rt = runtimeRoot(base);
        File dataRoot = new File(base, "rootfs");
        String rootHome = new File(dataRoot, "root").getAbsolutePath();
        String binPath = new File(rt, "bin").getAbsolutePath();
        String nodeBinDir = new File(dataRoot, "opt/" + Env.NODE_DIR + "/bin").getAbsolutePath();
        String caFile = new File(rt, "etc/ssl/certs/ca-certificates.crt").getAbsolutePath();

        env.remove("LD_PRELOAD");
        env.remove("LD_LIBRARY_PATH");
        env.put("HOME", rootHome);
        env.put("USER", "root");
        env.put("LOGNAME", "root");
        env.put("DSH_HOME", new File(dataRoot, "root/.dsh").getAbsolutePath());
        env.put("DSH_AGENTS_HOME", new File(dataRoot, "root/.agents").getAbsolutePath());
        env.put("TMPDIR", new File(rt, "tmp").getAbsolutePath());
        env.put("TEMP", new File(rt, "tmp").getAbsolutePath());
        env.put("TMP", new File(rt, "tmp").getAbsolutePath());
        env.put("TERM", "xterm-256color");
        env.put("LANG", "C");
        env.remove("LC_ALL");
        env.put("DSH_PERMISSION_MODE", "danger-full-access");
        env.put("NO_UPDATE_NOTIFIER", "1");
        env.put("npm_config_package_import_method", "copy");
        env.put("SHELL", new File(rt, "bin/bash").getAbsolutePath());
        env.put("PATH", binPath + ":" + nodeBinDir + ":/system/bin:/system/xbin");
        env.put("SSL_CERT_FILE", caFile);
        env.put("NODE_EXTRA_CA_CERTS", caFile);
        env.put("GLIBC_TUNABLES", "glibc.pthread.rseq=0");
        env.put("UV_USE_IO_URING", "0");
        env.put("UV_THREADPOOL_SIZE", "4");
        env.put("NODE_COMPILE_CACHE", new File(rt, "node-compile-cache").getAbsolutePath());
        env.put("NARB_DISABLE_NATIVE_CACHE", "1");
        env.put("NODE_OPTIONS", Env.mergeNodeOptions(
                env.get("NODE_OPTIONS"),
                "--dns-result-order=ipv4first --require=" + preloadFile(base).getAbsolutePath()));

        env.put("TDSH_RUNTIME_MODE", mode().id);
        env.put("TDSH_SU_BARE", "1");
        env.put("TDSH_ROOTFS", dataRoot.getAbsolutePath());
        env.put("TDSH_RUNTIME_DIR", rt.getAbsolutePath());
        env.put("TDSH_NATIVE_ADDON_DIR", new File(rt, "native-addons-arm64").getAbsolutePath());
        env.put("TDSH_LD_SO", ldSo(base).getAbsolutePath());
        env.put("TDSH_LIB_DIR", libDir(base).getAbsolutePath());
        env.put("TDSH_NODE_BIN", nodeBin(base).getAbsolutePath());
        env.put("TDSH_APP_BASE", base.getAbsolutePath());
        env.put("TDSH_SHARED_DIR", Env.SHARED_DIR);
        env.put("TDSH_RESOLV_FILE", NetworkEpochMonitor.resolvFile(base).getAbsolutePath());
        env.put("TDSH_NET_EPOCH_FILE", NetworkEpochMonitor.epochFile(base).getAbsolutePath());
        env.put("TDSH_DNS_MODE", ctx != null ? NetworkEpochMonitor.dnsMode(ctx) : NetworkEpochMonitor.DNS_AUTO);
        env.put("TDSH_NET_EPOCH", (ctx == null || NetworkEpochMonitor.isNetEpochEnabled(ctx)) ? "1" : "0");
        env.put("DSH_PHONE_PORT", String.valueOf(PhoneBridge.PORT));
        env.put("DSH_PHONE_URL", "http://127.0.0.1:" + PhoneBridge.PORT);
        if (tokenDir != null && !tokenDir.isEmpty()) {
            env.put("DSH_PHONE_TOKEN_FILE", new File(tokenDir, "token").getAbsolutePath());
        }
        if (apiKey != null && !apiKey.isEmpty()) {
            env.put("DEEPSEEK_API_KEY", apiKey);
        }
        env.put("DSH_WORKSPACE", Env.SDCARD_HOST + "/dsh");
        env.put("ANDROID_DATA", "/data");
        env.put("ANDROID_ROOT", "/system");
        injectHostTimezone(dataRoot, env);
    }

    /** Web 插件管理器从父进程继承 npm 配置。仅补缺省值，已有配置由 pnpm 自行解析。 */
    static void applyWebRegistryDefault(Context ctx, File dataRoot, Map<String, String> env) {
        if (ctx == null || BuildConfig.IS_SU_EDITION) return;
        for (String key : env.keySet()) {
            if ("npm_config_registry".equalsIgnoreCase(key) || "npm_config_userconfig".equalsIgnoreCase(key)
                    || "npm_config_globalconfig".equalsIgnoreCase(key)) return;
        }
        // 不读取可能含凭据的配置内容，也不以环境变量覆盖用户目录或 web 项目中的源。
        File home = new File(dataRoot, "root");
        if (new File(home, ".npmrc").exists() || new File(home, ".dsh/profiles/web/.npmrc").exists()
                || new File(dataRoot, "etc/npmrc").exists()) return;
        String[] registries = Region.npmRegistries(ctx);
        if (registries.length > 0) env.put("npm_config_registry", registries[0]);
    }

    /**
     * 统一裸机模式（自研 / 极速）下 Android toybox 与 glibc（Node/Python）的时区。
     * 若 rootfs 内存在 zoneinfo 则注入 TZ=<IANA> + TZDIR；否则使用标准 POSIX TZ（如 CST-8），
     * 两者均可被 glibc 与 Android 系统命令原生识别，彻底消除 8 小时时区分裂。
     */
    static void injectHostTimezone(File dataRoot, Map<String, String> env) {
        try {
            java.util.TimeZone tz = java.util.TimeZone.getDefault();
            String id = tz != null ? tz.getID() : "UTC";
            File zoneDir = dataRoot != null ? new File(dataRoot, "usr/share/zoneinfo") : null;
            if (zoneDir != null && id != null && !id.isEmpty() && new File(zoneDir, id).isFile()) {
                env.put("TZDIR", zoneDir.getAbsolutePath());
                env.put("TZ", id);
                return;
            }
            // 无 zoneinfo 文件时，生成 glibc 与 toybox 均原生支持的 POSIX TZ 字符串（注意 POSIX 符号取反：东八区为 CST-8）
            int offsetMs = tz != null ? tz.getOffset(System.currentTimeMillis()) : 0;
            int totalMin = offsetMs / 60000;
            int absMin = Math.abs(totalMin);
            int hh = absMin / 60;
            int mm = absMin % 60;
            String sign = totalMin >= 0 ? "-" : "+";
            String abbr = (totalMin == 480) ? "CST" : "UTC";
            String posix = mm == 0
                    ? (abbr + sign + hh)
                    : String.format(java.util.Locale.US, "%s%s%d:%02d", abbr, sign, hh, mm);
            env.put("TZ", posix);
        } catch (Throwable ignore) { }
    }

    private void writeIsolatedWrappers(File base, File rt) throws Exception {
        File dataRoot = new File(base, "rootfs");
        String ld = ldSo(base).getAbsolutePath();
        String lib = libDir(base).getAbsolutePath();
        String bash = bashReal(base).getAbsolutePath();
        String node = nodeBin(base).getAbsolutePath();
        String dshJs = dshBinJs(base).getAbsolutePath();
        String npmCliJs = new File(dataRoot, "opt/" + Env.NODE_DIR + "/lib/node_modules/npm/bin/npm-cli.js").getAbsolutePath();
        String npxCliJs = new File(dataRoot, "opt/" + Env.NODE_DIR + "/lib/node_modules/npm/bin/npx-cli.js").getAbsolutePath();
        String pnpmCjs = NativeLoaderRuntime.findPnpmCli(dataRoot, "pnpm.cjs");
        String pnpxCjs = NativeLoaderRuntime.findPnpmCli(dataRoot, "pnpx.cjs");
        String phoneJs = new File(dataRoot, "usr/local/bin/phone").getAbsolutePath();
        String pfx = "exec \"" + ld + "\" --library-path \"" + lib + "\" ";
        writeExec(new File(rt, "bin/sh"), "#!/system/bin/sh\nexec /system/bin/sh \"$@\"\n");
        writeExec(new File(rt, "bin/env"), "#!/system/bin/sh\nexec /system/bin/env \"$@\"\n");
        writeExec(new File(rt, "bin/bash"),
                "#!/system/bin/sh\nexport GLIBC_TUNABLES=glibc.pthread.rseq=0\n" + pfx + "\"" + bash + "\" \"$@\"\n");
        writeExec(new File(rt, "bin/node"),
                "#!/system/bin/sh\nexport GLIBC_TUNABLES=glibc.pthread.rseq=0 UV_USE_IO_URING=0\n" + pfx + "\"" + node + "\" \"$@\"\n");
        writeExec(new File(rt, "bin/dsh"),
                "#!/system/bin/sh\nexport GLIBC_TUNABLES=glibc.pthread.rseq=0 UV_USE_IO_URING=0\n" + pfx + "\"" + node + "\" \"" + dshJs + "\" \"$@\"\n");
        writeExec(new File(rt, "bin/npm"),
                "#!/system/bin/sh\nexport GLIBC_TUNABLES=glibc.pthread.rseq=0 UV_USE_IO_URING=0\n" + pfx + "\"" + node + "\" \"" + npmCliJs + "\" \"$@\"\n");
        writeExec(new File(rt, "bin/npx"),
                "#!/system/bin/sh\nexport GLIBC_TUNABLES=glibc.pthread.rseq=0 UV_USE_IO_URING=0\n" + pfx + "\"" + node + "\" \"" + npxCliJs + "\" \"$@\"\n");
        if (pnpmCjs != null) {
            writeExec(new File(rt, "bin/pnpm"),
                    "#!/system/bin/sh\nexport GLIBC_TUNABLES=glibc.pthread.rseq=0 UV_USE_IO_URING=0 npm_config_package_import_method=copy\n"
                            + pfx + "\"" + node + "\" \"" + pnpmCjs + "\" \"$@\"\n");
        } else {
            writeExec(new File(rt, "bin/pnpm"),
                    "#!/system/bin/sh\nexport GLIBC_TUNABLES=glibc.pthread.rseq=0 UV_USE_IO_URING=0 npm_config_package_import_method=copy\n"
                            + pfx + "\"" + node + "\" \"" + npmCliJs + "\" exec --yes pnpm -- \"$@\"\n");
        }
        if (pnpxCjs != null) {
            writeExec(new File(rt, "bin/pnpx"),
                    "#!/system/bin/sh\nexport GLIBC_TUNABLES=glibc.pthread.rseq=0 UV_USE_IO_URING=0 npm_config_package_import_method=copy\n"
                            + pfx + "\"" + node + "\" \"" + pnpxCjs + "\" \"$@\"\n");
        } else {
            writeExec(new File(rt, "bin/pnpx"),
                    "#!/system/bin/sh\nexport GLIBC_TUNABLES=glibc.pthread.rseq=0 UV_USE_IO_URING=0 npm_config_package_import_method=copy\n"
                            + pfx + "\"" + node + "\" \"" + npxCliJs + "\" \"$@\"\n");
        }
        if (new File(phoneJs).isFile()) {
            writeExec(new File(rt, "bin/phone"),
                    "#!/system/bin/sh\nexport GLIBC_TUNABLES=glibc.pthread.rseq=0 UV_USE_IO_URING=0\n"
                            + pfx + "\"" + node + "\" \"" + phoneJs + "\" \"$@\"\n");
        }
    }

    static void applyExtraDshEnv(Map<String, String> env, List<String> relayEnv, int heapMb) {
        env.put("UV_USE_IO_URING", "0");
        env.put("NODE_OPTIONS", Env.mergeNodeOptions(
                env.get("NODE_OPTIONS"),
                "--max-old-space-size=" + heapMb + " --dns-result-order=ipv4first"));
        if (relayEnv != null) {
            for (String kv : relayEnv) {
                int eq = kv.indexOf('=');
                if (eq > 0) {
                    String k = kv.substring(0, eq);
                    String v = kv.substring(eq + 1);
                    if ("NODE_OPTIONS".equals(k)) {
                        env.put("NODE_OPTIONS", Env.mergeNodeOptions(env.get("NODE_OPTIONS"), v));
                    } else {
                        env.put(k, v);
                    }
                }
            }
        }
    }

    static void syncPreloadTo(Context ctx, File dst) throws Exception {
        byte[] data;
        try (InputStream in = ctx.getAssets().open("su-preload.cjs");
             java.io.ByteArrayOutputStream bos = new java.io.ByteArrayOutputStream(32768)) {
            byte[] buf = new byte[16384];
            int n;
            while ((n = in.read(buf)) > 0) bos.write(buf, 0, n);
            data = bos.toByteArray();
        }
        File parent = dst.getParentFile();
        if (parent != null) { mkdirs(parent); }
        try (FileOutputStream fos = new FileOutputStream(dst)) {
            fos.write(data);
        }
        try { Os.chmod(dst.getAbsolutePath(), 0644); } catch (Throwable ignore) { }
    }

    static void extractTarGzAsset(Context ctx, String assetName, File destDir) throws Exception {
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
                    if (parent != null) { mkdirs(parent); }
                    //noinspection ResultOfMethodCallIgnored
                    out.delete();
                    Os.symlink(entry.getLinkName(), out.getAbsolutePath());
                } else if (entry.isFile()) {
                    File parent = out.getParentFile();
                    if (parent != null) { mkdirs(parent); }
                    //noinspection ResultOfMethodCallIgnored
                    out.delete();
                    try (FileOutputStream fos = new FileOutputStream(out)) {
                        int n;
                        while ((n = tis.read(buf)) > 0) fos.write(buf, 0, n);
                    }
                    if ((entry.getMode() & 0111) != 0) chmodExec(out);
                }
            }
        }
    }

    static int killByMarker(String marker) {
        int killed = 0;
        File proc = new File("/proc");
        File[] entries = proc.listFiles();
        if (entries == null || marker == null || marker.isEmpty()) return 0;
        int myPid = android.os.Process.myPid();
        for (File e : entries) {
            if (!e.isDirectory()) continue;
            int pid;
            try { pid = Integer.parseInt(e.getName()); } catch (NumberFormatException nfe) { continue; }
            if (pid == myPid) continue;
            String cmd = Env.readFileText(new File(e, "cmdline")).replace('\0', ' ');
            if (cmd.contains(marker)) {
                try {
                    android.os.Process.sendSignal(pid, 9);
                    killed++;
                } catch (Throwable ignore) { }
            }
        }
        return killed;
    }

    static void writeExec(File f, String content) throws Exception {
        Env.writeText(f, content);
        chmodExec(f);
    }

    static void chmodExec(File f) {
        if (f == null || !f.exists()) return;
        try {
            Os.chmod(f.getAbsolutePath(), 0700);
        } catch (Throwable ignore) {
            //noinspection ResultOfMethodCallIgnored
            f.setExecutable(true, true);
        }
    }

    static void mkdirs(File d) {
        if (d != null && !d.exists()) //noinspection ResultOfMethodCallIgnored
            d.mkdirs();
    }
}
