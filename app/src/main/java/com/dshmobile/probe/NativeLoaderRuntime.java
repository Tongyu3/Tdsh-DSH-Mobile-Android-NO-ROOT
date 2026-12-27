package com.dshmobile.probe;

import android.content.Context;
import android.util.Log;

import java.io.BufferedReader;
import java.io.File;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * 自研模式（实验）运行时后端：基于 Tdsh 自主实现的 ARM64 用户态 ELF64 加载器 {@code tdsh-loader}。
 *
 * <h3>真实装载流程（非命令行包装）</h3>
 * <ol>
 *   <li>{@code tdsh-loader} 在独立目录 {@code <base>/runtime-native/} 中运行，绝不修改老用户 Ubuntu {@code rootfs/}；</li>
 *   <li>在用户态校验未改写官方 ARM64 Node / bash 的 ELF64 头与 {@code PT_LOAD} 段，按实际内核页大小（4KB/16KB）
 *       完成文件映射、{@code .bss} 清零与 {@code mprotect} 权限收敛（零 RWX）；</li>
 *   <li>解析 {@code PT_INTERP}，独立映射隔离 glibc 目录中的 {@code ld-linux-aarch64.so.1}，构造标准
 *       Linux AArch64 初始栈与 {@code auxv}（保留干净的原始 {@code argv[0]}，修复 {@code su} 模式的
 *       {@code ld.so} 参数污染），交由标准未改写 glibc 动态链接器完成符号与原生插件（{@code .node}）重定位；</li>
 *   <li>普通对话零 PRoot 进程；检测到已安装 Ubuntu 容器时，支持通过 {@link DevExecHostManager}
 *       按需拉起 Linux 开发执行端（{@code ctx.execHosts} + {@code daemon.js serve --stdio}）。</li>
 * </ol>
 */
public final class NativeLoaderRuntime implements ContainerRuntime {

    private static final String TAG = "TDSH_NATIVE_RT";
    private static final String LOADER_ASSET = "tdsh-loader";
    private static final String GLIBC_ASSET = "su-glibc-arm64.tgz";
    private static final String MARKER_VERSION = "tdsh-native-loader-v1.1.0-attest";

    @Override
    public RuntimeMode mode() {
        return RuntimeMode.NATIVE_LOADER_EXP;
    }

    @Override
    public boolean usesBareHostPaths() {
        return true;
    }

    @Override
    public File runtimeRoot(File base) {
        return new File(base, "runtime-native");
    }

    public File loaderBin(File base) {
        return new File(runtimeRoot(base), "bin/tdsh-loader");
    }

    public File glibcRoot(File base) {
        return new File(runtimeRoot(base), "glibc");
    }

    public File ldSo(File base) {
        return new File(glibcRoot(base), "lib/ld-linux-aarch64.so.1");
    }

    public File libDir(File base) {
        return new File(glibcRoot(base), "lib");
    }

    public File bashReal(File base) {
        return new File(glibcRoot(base), "libexec/bash.real");
    }

    public File preloadFile(File base) {
        return new File(runtimeRoot(base), "etc/su-preload.cjs");
    }

    public File nodeBin(File base) {
        return SuRuntime.nodeBin(base);
    }

    public File dshBinJs(File base) {
        return SuRuntime.dshBinJs(base);
    }

    private boolean hasUbuntuDevRootfs(File base) {
        File rf = new File(base, "rootfs");
        return new File(rf, "usr/bin/bash").isFile()
                && !new File(rf, ".su-glibc-ready").isFile();
    }

    private boolean isLoaderAndGlibcReady(File base) {
        return loaderBin(base).isFile() && loaderBin(base).length() > 0
                && ldSo(base).isFile()
                && new File(libDir(base), "libc.so.6").isFile()
                && bashReal(base).isFile();
    }

    @Override
    public ProbeResult probe(Context ctx, File base) {
        boolean hasLoaderAsset = CompatProotRuntime.hasAsset(ctx, LOADER_ASSET);
        boolean hasGlibcAsset = CompatProotRuntime.hasAsset(ctx, GLIBC_ASSET);
        if (!hasLoaderAsset) {
            return new ProbeResult(mode(), false, false, false, false,
                    "不可用", "安装包内缺少自研加载器资产（assets/tdsh-loader）", 0L);
        }
        if (!hasGlibcAsset && !ldSo(base).isFile()) {
            return new ProbeResult(mode(), false, false, false, false,
                    "不可用", "缺少隔离 glibc 动态链接库资产（su-glibc-arm64.tgz）", 0L);
        }
        boolean nodeOk = nodeBin(base).isFile();
        boolean dshOk = dshBinJs(base).isFile();
        boolean devAvail = hasUbuntuDevRootfs(base);
        if (!nodeOk || !dshOk) {
            return new ProbeResult(mode(), true, false, false, devAvail,
                    "需补齐 Node/DSH", "缺少未改写官方 Node 24 或 DSH 内核", 0L);
        }
        boolean readyOnDisk = isLoaderAndGlibcReady(base);
        String label = readyOnDisk
                ? (devAvail ? "已就绪（支持按需开发端）" : "已就绪（未装 Ubuntu 开发端）")
                : "可即刻部署就绪";
        return new ProbeResult(mode(), true, true, false, devAvail,
                label, null, CompatProotRuntime.dirSizeApprox(runtimeRoot(base)));
    }

    @Override
    public void prepare(Context ctx, File base) throws Exception {
        File rt = runtimeRoot(base);
        File glibc = glibcRoot(base);
        ExpressSuRuntime.mkdirs(new File(rt, "bin"));
        ExpressSuRuntime.mkdirs(new File(rt, "tmp"));
        ExpressSuRuntime.mkdirs(new File(rt, "etc"));
        ExpressSuRuntime.mkdirs(new File(rt, "native-addons-arm64"));
        ExpressSuRuntime.mkdirs(new File(rt, "node-compile-cache"));
        ExpressSuRuntime.mkdirs(glibc);

        // 原子安装自研加载器（避免 ETXTBSY）
        File loader = loaderBin(base);
        Env.installAsset(ctx, LOADER_ASSET, loader);
        ExpressSuRuntime.chmodExec(loader);

        File marker = new File(rt, ".native-runtime-ready");
        boolean markerOk = marker.isFile() && MARKER_VERSION.equals(Env.readFileText(marker).trim());
        if (!ldSo(base).isFile() || !new File(libDir(base), "libc.so.6").isFile() || !markerOk) {
            ExpressSuRuntime.extractTarGzAsset(ctx, GLIBC_ASSET, glibc);
            ExpressSuRuntime.chmodExec(ldSo(base));
            ExpressSuRuntime.chmodExec(bashReal(base));
            Env.writeText(marker, MARKER_VERSION + "\n");
        }

        // 确保共享用户数据目录存在（只建缺失目录，绝不改写 Ubuntu 系统文件）
        File dataRoot = new File(base, "rootfs");
        ExpressSuRuntime.mkdirs(new File(dataRoot, "root/.dsh/profiles/web"));
        ExpressSuRuntime.mkdirs(new File(dataRoot, "root/.agents"));
        ExpressSuRuntime.mkdirs(new File(dataRoot, "run/dsh-network"));
        ExpressSuRuntime.mkdirs(new File(dataRoot, "run/dsh-phone"));

        ExpressSuRuntime.syncPreloadTo(ctx, preloadFile(base));
        writeLoaderWrappers(base, rt);
        NetworkEpochMonitor.syncDnsFromSystem(ctx, base);
    }

    private List<String> loaderPrefix(File base, boolean trace) {
        List<String> cmd = new ArrayList<>();
        cmd.add(loaderBin(base).getAbsolutePath());
        if (trace) cmd.add("--tdsh-trace");
        cmd.add("--tdsh-interp");
        cmd.add(ldSo(base).getAbsolutePath());
        cmd.add("--tdsh-lib-dir");
        cmd.add(libDir(base).getAbsolutePath());
        cmd.add("--");
        return cmd;
    }

    @Override
    public ProcessBuilder buildDshWebProcess(
            Context ctx, File base, String apiKey, String tokenDir,
            List<String> relayEnv, int heapMb) throws Exception {
        prepare(ctx, base);
        File dataRoot = new File(base, "rootfs");
        File wsDir = new File(Env.SDCARD_HOST, "dsh");
        ExpressSuRuntime.mkdirs(wsDir);

        // 启用 --tdsh-trace 输出 stderr 装载实证（DshService 启动日志可见真实经由 tdsh-loader 装载）
        List<String> cmd = loaderPrefix(base, true);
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
        populateNativeEnv(ctx, base, pb.environment(), tokenDir, apiKey);
        ExpressSuRuntime.applyExtraDshEnv(pb.environment(), relayEnv, heapMb);
        ExpressSuRuntime.applyWebRegistryDefault(ctx, dataRoot, pb.environment());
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
        List<String> cmd;
        if (isLoaderAndGlibcReady(base)) {
            cmd = loaderPrefix(base, false);
            cmd.add(bashReal(base).getAbsolutePath());
            cmd.add("-c");
            cmd.add(shellCmd);
        } else {
            cmd = new ArrayList<>();
            cmd.add("/system/bin/sh");
            cmd.add("-c");
            cmd.add(shellCmd);
        }
        ProcessBuilder pb = new ProcessBuilder(cmd);
        pb.redirectErrorStream(true);
        pb.directory(new File(base, "rootfs/root"));
        populateNativeEnv(ctx, base, pb.environment(), tokenDir, apiKey);
        return pb;
    }

    @Override
    public ProcessBuilder buildNodeProcess(
            Context ctx, File base, List<String> nodeArgs, String tokenDir) {
        try { prepare(ctx, base); } catch (Throwable ignore) { }
        List<String> cmd = loaderPrefix(base, false);
        cmd.add(nodeBin(base).getAbsolutePath());
        if (nodeArgs != null) cmd.addAll(nodeArgs);
        ProcessBuilder pb = new ProcessBuilder(cmd);
        pb.redirectErrorStream(true);
        pb.directory(new File(base, "rootfs/root"));
        populateNativeEnv(ctx, base, pb.environment(), tokenDir, null);
        return pb;
    }

    @Override
    public ProcessBuilder buildDshPluginProcess(
            Context ctx, File base, String tokenDir, String registryOverride,
            String... pluginArgs) throws Exception {
        prepare(ctx, base);
        File profileDir = new File(base, "rootfs/root/.dsh/profiles/web");
        ExpressSuRuntime.mkdirs(profileDir);
        List<String> cmd = loaderPrefix(base, false);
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
        populateNativeEnv(ctx, base, pb.environment(), tokenDir, null);
        if (registryOverride != null && !registryOverride.isEmpty()) {
            pb.environment().put("npm_config_registry", registryOverride);
        }
        return pb;
    }

    /**
     * 真实运行 {@code tdsh-loader --tdsh-version} 与 {@code --tdsh-inspect <node>} 验证自研加载器可执行性。
     */
    @Override
    public HealthResult checkHealth(Context ctx, File base) {
        try {
            ProbeResult pr = probe(ctx, base);
            if (!pr.available || !pr.ready) {
                return new HealthResult(false, false,
                        pr.missingReason != null ? pr.missingReason : "自研模式未就绪");
            }
            prepare(ctx, base);
            String verOut = runQuick(new ProcessBuilder(
                    loaderBin(base).getAbsolutePath(), "--tdsh-version"), 5000L);
            if (verOut == null || !verOut.contains("tdsh-loader")) {
                return new HealthResult(false, false,
                        "tdsh-loader --tdsh-version 未通过：" + (verOut == null ? "timeout/null" : verOut.trim()));
            }
            String insOut = runQuick(new ProcessBuilder(
                    loaderBin(base).getAbsolutePath(), "--tdsh-inspect",
                    nodeBin(base).getAbsolutePath()), 8000L);
            if (insOut == null || !insOut.contains("TDSH_LOADER_INSPECT OK")) {
                return new HealthResult(false, false,
                        "tdsh-loader 校验官方 Node ELF 失败：" + (insOut == null ? "timeout/null" : insOut.trim()));
            }
            String fpOut = runQuick(new ProcessBuilder(
                    loaderBin(base).getAbsolutePath(), "--tdsh-fingerprint"), 5000L);
            String fpSuffix = (fpOut != null && fpOut.contains("TDSH-PROVENANCE-V1"))
                    ? (" · 宿主签章=" + NativeLoaderAttest.FINGERPRINT_TAG)
                    : "";
            return new HealthResult(true, true,
                    verOut.trim() + " · 官方 Node ELF 校验通过" + fpSuffix);
        } catch (Throwable t) {
            return new HealthResult(false, false, "自研加载器自检异常：" + t.getMessage());
        }
    }

    @Override
    public int stopProcesses(File base) {
        int n = Env.killStaleDsh(base);
        n += ExpressSuRuntime.killByMarker(runtimeRoot(base).getAbsolutePath());
        n += DevExecHostManager.stopAllDevDaemons(base);
        return n;
    }

    @Override
    public String recover(Context ctx, File base) {
        try {
            prepare(ctx, base);
            HealthResult hr = checkHealth(ctx, base);
            return hr.healthy ? ("自研加载器恢复成功：" + hr.summary)
                    : ("自研加载器恢复后自检未通过：" + hr.summary);
        } catch (Throwable t) {
            return "自研模式恢复失败：" + t.getMessage();
        }
    }

    private void populateNativeEnv(Context ctx, File base, Map<String, String> env,
                                   String tokenDir, String apiKey) {
        File rt = runtimeRoot(base);
        File glibc = glibcRoot(base);
        File dataRoot = new File(base, "rootfs");
        String rootHome = new File(dataRoot, "root").getAbsolutePath();
        String binPath = new File(rt, "bin").getAbsolutePath();
        String nodeBinDir = new File(dataRoot, "opt/" + Env.NODE_DIR + "/bin").getAbsolutePath();
        String caFile = new File(glibc, "etc/ssl/certs/ca-certificates.crt").getAbsolutePath();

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
        env.put("TDSH_LOADER_BIN", loaderBin(base).getAbsolutePath());
        env.put("TDSH_LOADER_INTERP", ldSo(base).getAbsolutePath());
        env.put("TDSH_LOADER_LIB_DIR", libDir(base).getAbsolutePath());
        String hostAttest = NativeLoaderAttest.computeHostAttest(ctx);
        if (hostAttest != null && !hostAttest.isEmpty()) {
            env.put("TDSH_HOST_ATTEST", hostAttest);
        }
        env.put("TDSH_ROOTFS", dataRoot.getAbsolutePath());
        env.put("TDSH_RUNTIME_DIR", rt.getAbsolutePath());
        env.put("TDSH_NATIVE_ADDON_DIR", new File(rt, "native-addons-arm64").getAbsolutePath());
        env.put("TDSH_DEV_EXECHOST_AVAILABLE", hasUbuntuDevRootfs(base) ? "1" : "0");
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
        ExpressSuRuntime.injectHostTimezone(dataRoot, env);
    }

    private void writeLoaderWrappers(File base, File rt) throws Exception {
        File dataRoot = new File(base, "rootfs");
        String loader = loaderBin(base).getAbsolutePath();
        String ld = ldSo(base).getAbsolutePath();
        String lib = libDir(base).getAbsolutePath();
        String bash = bashReal(base).getAbsolutePath();
        String node = nodeBin(base).getAbsolutePath();
        String dshJs = dshBinJs(base).getAbsolutePath();
        String npmCliJs = new File(dataRoot, "opt/" + Env.NODE_DIR + "/lib/node_modules/npm/bin/npm-cli.js").getAbsolutePath();
        String npxCliJs = new File(dataRoot, "opt/" + Env.NODE_DIR + "/lib/node_modules/npm/bin/npx-cli.js").getAbsolutePath();
        String pnpmCjs = findPnpmCli(dataRoot, "pnpm.cjs");
        String pnpxCjs = findPnpmCli(dataRoot, "pnpx.cjs");
        String phoneJs = new File(dataRoot, "usr/local/bin/phone").getAbsolutePath();
        String pfx = "exec \"" + loader + "\" --tdsh-interp \"" + ld + "\" --tdsh-lib-dir \"" + lib + "\" -- ";
        ExpressSuRuntime.writeExec(new File(rt, "bin/sh"), "#!/system/bin/sh\nexec /system/bin/sh \"$@\"\n");
        ExpressSuRuntime.writeExec(new File(rt, "bin/env"), "#!/system/bin/sh\nexec /system/bin/env \"$@\"\n");
        ExpressSuRuntime.writeExec(new File(rt, "bin/bash"),
                "#!/system/bin/sh\nexport GLIBC_TUNABLES=glibc.pthread.rseq=0\n" + pfx + "\"" + bash + "\" \"$@\"\n");
        ExpressSuRuntime.writeExec(new File(rt, "bin/node"),
                "#!/system/bin/sh\nexport GLIBC_TUNABLES=glibc.pthread.rseq=0 UV_USE_IO_URING=0\n" + pfx + "\"" + node + "\" \"$@\"\n");
        ExpressSuRuntime.writeExec(new File(rt, "bin/dsh"),
                "#!/system/bin/sh\nexport GLIBC_TUNABLES=glibc.pthread.rseq=0 UV_USE_IO_URING=0\n" + pfx + "\"" + node + "\" \"" + dshJs + "\" \"$@\"\n");
        ExpressSuRuntime.writeExec(new File(rt, "bin/npm"),
                "#!/system/bin/sh\nexport GLIBC_TUNABLES=glibc.pthread.rseq=0 UV_USE_IO_URING=0\n" + pfx + "\"" + node + "\" \"" + npmCliJs + "\" \"$@\"\n");
        ExpressSuRuntime.writeExec(new File(rt, "bin/npx"),
                "#!/system/bin/sh\nexport GLIBC_TUNABLES=glibc.pthread.rseq=0 UV_USE_IO_URING=0\n" + pfx + "\"" + node + "\" \"" + npxCliJs + "\" \"$@\"\n");
        if (pnpmCjs != null) {
            ExpressSuRuntime.writeExec(new File(rt, "bin/pnpm"),
                    "#!/system/bin/sh\nexport GLIBC_TUNABLES=glibc.pthread.rseq=0 UV_USE_IO_URING=0 npm_config_package_import_method=copy\n"
                            + pfx + "\"" + node + "\" \"" + pnpmCjs + "\" \"$@\"\n");
        } else {
            ExpressSuRuntime.writeExec(new File(rt, "bin/pnpm"),
                    "#!/system/bin/sh\nexport GLIBC_TUNABLES=glibc.pthread.rseq=0 UV_USE_IO_URING=0 npm_config_package_import_method=copy\n"
                            + pfx + "\"" + node + "\" \"" + npmCliJs + "\" exec --yes pnpm -- \"$@\"\n");
        }
        if (pnpxCjs != null) {
            ExpressSuRuntime.writeExec(new File(rt, "bin/pnpx"),
                    "#!/system/bin/sh\nexport GLIBC_TUNABLES=glibc.pthread.rseq=0 UV_USE_IO_URING=0 npm_config_package_import_method=copy\n"
                            + pfx + "\"" + node + "\" \"" + pnpxCjs + "\" \"$@\"\n");
        } else {
            ExpressSuRuntime.writeExec(new File(rt, "bin/pnpx"),
                    "#!/system/bin/sh\nexport GLIBC_TUNABLES=glibc.pthread.rseq=0 UV_USE_IO_URING=0 npm_config_package_import_method=copy\n"
                            + pfx + "\"" + node + "\" \"" + npxCliJs + "\" \"$@\"\n");
        }
        if (new File(phoneJs).isFile()) {
            ExpressSuRuntime.writeExec(new File(rt, "bin/phone"),
                    "#!/system/bin/sh\nexport GLIBC_TUNABLES=glibc.pthread.rseq=0 UV_USE_IO_URING=0\n"
                            + pfx + "\"" + node + "\" \"" + phoneJs + "\" \"$@\"\n");
        }
    }

    static String findPnpmCli(File dataRoot, String fileName) {
        String[] rels = {
                "opt/pnpm-9/bin/" + fileName,
                "opt/" + Env.NODE_DIR + "/lib/node_modules/pnpm/bin/" + fileName,
                "usr/local/lib/node_modules/pnpm/bin/" + fileName,
                "usr/lib/node_modules/pnpm/bin/" + fileName,
        };
        for (String rel : rels) {
            File f = new File(dataRoot, rel);
            if (f.isFile() && f.length() > 0) return f.getAbsolutePath();
        }
        return null;
    }

    private static String runQuick(ProcessBuilder pb, long timeoutMs) {
        try {
            pb.redirectErrorStream(true);
            Process p = pb.start();
            StringBuilder sb = new StringBuilder();
            try (BufferedReader br = new BufferedReader(
                    new InputStreamReader(p.getInputStream(), StandardCharsets.UTF_8))) {
                String line;
                while ((line = br.readLine()) != null) {
                    if (sb.length() < 8192) sb.append(line).append('\n');
                }
            }
            if (!Proc.waitFor(p, timeoutMs)) {
                p.destroy();
                return null;
            }
            return p.exitValue() == 0 ? sb.toString() : ("exit=" + p.exitValue() + " " + sb);
        } catch (Throwable t) {
            return "ERR: " + t.getMessage();
        }
    }
}
