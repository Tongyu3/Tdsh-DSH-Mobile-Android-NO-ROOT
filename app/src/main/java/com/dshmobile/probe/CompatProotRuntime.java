package com.dshmobile.probe;

import android.content.Context;

import java.io.File;
import java.util.ArrayList;
import java.util.List;

/**
 * 兼容模式运行时后端：保留现有 PRoot + 完整 Ubuntu 24.04 容器，
 * 作为全部 Linux 开发工具与老用户数据的稳定基线与恢复入口。
 */
public final class CompatProotRuntime implements ContainerRuntime {

    @Override
    public RuntimeMode mode() {
        return RuntimeMode.COMPAT_PROOT;
    }

    @Override
    public File runtimeRoot(File base) {
        return new File(base, "rootfs");
    }

    @Override
    public boolean usesBareHostPaths() {
        return false;
    }

    private static boolean hasUbuntuShell(File base) {
        File rf = new File(base, "rootfs");
        return new File(rf, "usr/bin/bash").isFile()
                || (new File(rf, "bin/bash").isFile() && !new File(rf, ".su-glibc-ready").isFile());
    }

    @Override
    public ProbeResult probe(Context ctx, File base) {
        boolean hasShell = hasUbuntuShell(base);
        File nodeBin = new File(base, "rootfs/opt/" + Env.NODE_DIR + "/bin/node");
        File dshJs = new File(base, "rootfs/opt/" + Env.NODE_DIR
                + "/lib/node_modules/@deepseek-ai/dsh/lib/bin.js");
        boolean hasProotAsset = hasAsset(ctx, "proot");
        if (!hasProotAsset) {
            return new ProbeResult(mode(), false, false, false, false,
                    "不可用", "安装包内缺少 proot 资产", 0L);
        }
        if (!hasShell) {
            return new ProbeResult(mode(), true, false, false, false,
                    "需初始化 Ubuntu", "尚未下载或解压 Ubuntu 24.04 rootfs（首次切换需联网约 150 MB）", 0L);
        }
        if (!nodeBin.isFile() || !dshJs.isFile()) {
            return new ProbeResult(mode(), true, false, true, false,
                    "需补齐 Node/DSH", "Ubuntu 已就位，尚缺 Node 或 DSH 内核", dirSizeApprox(runtimeRoot(base)));
        }
        return new ProbeResult(mode(), true, true, true, false,
                "已就绪", null, dirSizeApprox(runtimeRoot(base)));
    }

    @Override
    public void prepare(Context ctx, File base) throws Exception {
        Env.prepareProot(ctx, base);
        Env.ensurePreload(ctx, base);
        NetworkEpochMonitor.syncDnsFromSystem(ctx, base);
    }

    @Override
    public ProcessBuilder buildDshWebProcess(
            Context ctx, File base, String apiKey, String tokenDir,
            List<String> relayEnv, int heapMb) throws Exception {
        String libDir = Env.prepareProot(ctx, base);
        Env.ensurePreload(ctx, base);
        NetworkEpochMonitor.syncDnsFromSystem(ctx, base);
        String[] cmd = Env.dshWebCommand(ctx, base, apiKey, tokenDir, relayEnv, heapMb);
        return Env.buildProcess(base, cmd, libDir);
    }

    @Override
    public ProcessBuilder buildShellProcess(
            Context ctx, File base, String shellCmd, String tokenDir, String apiKey) {
        try {
            String libDir = Env.prepareProot(ctx, base);
            Env.ensurePreload(ctx, base);
            NetworkEpochMonitor.syncDnsFromSystem(ctx, base);
            List<String> runtimeEnv = new ArrayList<>();
            String nodeOpts = "--dns-result-order=ipv4first";
            File preloadHost = new File(base, "rootfs/etc/su-preload.cjs");
            if (preloadHost.isFile() && preloadHost.length() > 0) {
                nodeOpts = Env.mergeNodeOptions(nodeOpts, "--require=/etc/su-preload.cjs");
            }
            runtimeEnv.add("NODE_OPTIONS=" + nodeOpts);
            runtimeEnv.add("UV_USE_IO_URING=0");
            runtimeEnv.add("UV_THREADPOOL_SIZE=4");
            runtimeEnv.add("NO_UPDATE_NOTIFIER=1");
            if (ctx != null) {
                runtimeEnv.add("TDSH_DNS_MODE=" + NetworkEpochMonitor.dnsMode(ctx));
                runtimeEnv.add("TDSH_NET_EPOCH=" + (NetworkEpochMonitor.isNetEpochEnabled(ctx) ? "1" : "0"));
            }
            runtimeEnv.add("TDSH_NET_EPOCH_FILE=/run/dsh-network/epoch");
            runtimeEnv.add("DSH_PHONE_PORT=" + PhoneBridge.PORT);
            runtimeEnv.add("DSH_PHONE_TOKEN_FILE=/run/dsh-phone/token");
            List<String> args = new ArrayList<>();
            args.add("-c");
            args.add(shellCmd);
            String[] cmd = Env.containerCommandDetached(base, apiKey, tokenDir, "/usr/bin/bash", args, runtimeEnv);
            return Env.buildProcess(base, cmd, libDir);
        } catch (Throwable t) {
            return new ProcessBuilder("/system/bin/sh", "-c", "echo 'proot prepare failed: " + t.getMessage() + "'; exit 1");
        }
    }

    @Override
    public ProcessBuilder buildNodeProcess(
            Context ctx, File base, List<String> nodeArgs, String tokenDir) {
        try {
            String libDir = Env.prepareProot(ctx, base);
            String[] cmd = Env.containerCommand(base, null, tokenDir,
                    "/opt/" + Env.NODE_DIR + "/bin/node",
                    nodeArgs != null ? nodeArgs : new ArrayList<String>());
            return Env.buildProcess(base, cmd, libDir);
        } catch (Throwable t) {
            return new ProcessBuilder("/system/bin/sh", "-c", "exit 1");
        }
    }

    @Override
    public ProcessBuilder buildDshPluginProcess(
            Context ctx, File base, String tokenDir, String registryOverride,
            String... pluginArgs) throws Exception {
        String libDir = Env.prepareProot(ctx, base);
        String[] cmd = Env.dshPluginCommand(base, tokenDir, pluginArgs);
        ProcessBuilder pb = Env.buildProcess(base, cmd, libDir);
        if (registryOverride != null && !registryOverride.isEmpty()) {
            pb.environment().put("npm_config_registry", registryOverride);
        }
        return pb;
    }

    @Override
    public HealthResult checkHealth(Context ctx, File base) {
        ProbeResult pr = probe(ctx, base);
        if (!pr.ready) {
            return new HealthResult(false, false, pr.missingReason != null ? pr.missingReason : "兼容模式未就绪");
        }
        return new HealthResult(true, false, "PRoot + Ubuntu 兼容基线就绪");
    }

    @Override
    public int stopProcesses(File base) {
        return Env.killStaleDsh(base);
    }

    @Override
    public String recover(Context ctx, File base) {
        try {
            prepare(ctx, base);
            return "已刷新 PRoot、preload 与实时 DNS";
        } catch (Throwable t) {
            return "兼容模式恢复失败：" + t.getMessage();
        }
    }

    static boolean hasAsset(Context ctx, String name) {
        if (ctx == null) return false;
        try (java.io.InputStream in = ctx.getAssets().open(name)) {
            return in != null;
        } catch (Throwable ignore) {
            return false;
        }
    }

    static long dirSizeApprox(File dir) {
        if (dir == null || !dir.exists()) return 0L;
        if (dir.isFile()) return dir.length();
        long sum = 0L;
        File[] list = dir.listFiles();
        if (list == null) return 0L;
        for (File f : list) {
            if (f.isFile()) sum += f.length();
        }
        return sum;
    }
}
