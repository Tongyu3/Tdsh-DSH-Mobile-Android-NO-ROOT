package com.dshmobile.probe;

import android.content.Context;

import java.io.File;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.net.URL;

/**
 * 「一键修复」：把"容器好像坏了"做成一次可解释、可回退、**分层**的体检 + 修复。
 *
 * <h3>0.4.9.20 改了什么（用户原话）</h3>
 * <i>"dsh 老是容易把初始化问题改出来，部分可以一键修复，部分没办法，而且老是可能把
 * 容器和工作区之间的钩子和探针摧毁，一键修复还没办法修复这个问题。"</i>
 *
 * <p>旧版只做"环境层"：目录权限、DNS、工作区、Node/内核对不对，
 * 然后重启一次 dsh 就结束。它能修好"权限被打乱"这种小病，但修不了真正让用户
 * 抓狂的两类：
 * <ol>
 *   <li><b>钩子被删</b>（插件不再加载、AGENTS.md 没了、phone CLI 没了、
 *       surface 投影没了）—— 这些以前连"检查"都没有；</li>
 *   <li><b>内核树被改坏</b> —— 以前唯一的修法是联网 {@code npm install -g}，
 *       而这台机器上 npm 解包会 SIGBUS。</li>
 * </ol>
 *
 * <p>现在分四层，从便宜到贵，能便宜解决就绝不动贵的：
 * <pre>
 *   L0 结构     mkdir / chmod / 补文件            —— 纯本地，毫秒级
 *   L1 钩子     {@link Hooks#ensure}              —— 纯 Java，不用 proot，秒级
 *   L2 配置     {@link Healthy#restoreConfig}     —— 只恢复确实坏掉的（快照）
 *   L3 内核     {@link Healthy#restoreKernel}     —— 用快照整棵换回，不联网
 *   L4 重装     内核对齐 / 重装（联网，npm）      —— 最后手段，随时会失败
 * </pre>
 *
 * <h3>铁律：不碰历史对话</h3>
 * 整个类对 {@code /root/.dsh} 只做四件事：{@code mkdir -p}（补缺失的 sessions 目录）、
 * {@code chmod}（目录权限）、{@code ls}/{@code du}（只读统计）、以及**先备份一份**。
 * 任何一行命令里都不会出现针对 {@code /root/.dsh} 的 {@code rm}/{@code mv}。
 * 这条不是风格问题：会话只有一份，误删没有任何补救办法。
 *
 * <p>修完不再"请求重启就完事"：会**等 dsh 真的重新就绪**（URL 能连上）再报告结果。
 * 用户点一次就该知道"好了没有"，而不是自己回去点两下试试。
 */
public final class ContainerRepair {

    private ContainerRepair() { }

    /** 输出一行给界面（会在后台线程被调用）。 */
    public interface Log { void line(String s); }

    /** 一次修复的结果。 */
    public static final class Summary {
        public int fixed;           // 修好的项数
        public int failed;          // 修不动的项数
        public int warn;            // 只报告、没动的项数
        public boolean containerOk; // 容器最后能不能跑命令
        public boolean kernelOk;    // 内核最后能不能跑
        public boolean hooksOk;     // 钩子/探针最后是不是全通
        public boolean ready;       // 修完之后 dsh 有没有真的重新就绪
        public String backup = "未备份";

        public String oneLine() {
            return "修复完成：修好 " + fixed + " 项，修不动 " + failed + " 项，仅报告 " + warn + " 项"
                    + "；容器" + (containerOk ? "可用" : "仍不可用")
                    + "，钩子" + (hooksOk ? "全通" : "仍有断线")
                    + "，内核" + (kernelOk ? "正常" : "异常")
                    + (ready ? "，dsh 已重新就绪" : "，dsh 还没起来")
                    + "；历史对话 " + backup;
        }
    }

    /** 一般命令的等待上限：proot 第一次启动最慢，给足。 */
    private static final long T = 90_000L;

    /**
     * 跑一次修复。**阻塞**，必须在后台线程调用。
     *
     * @param deep true = 允许动内核（先用快照回滚，不行才联网重装；可能几分钟）
     */
    public static Summary run(Context c, boolean deep, Log log) {
        final Summary s = new Summary();
        final Context app = c.getApplicationContext();
        try { //noinspection ResultOfMethodCallIgnored
            new File(Env.SHARED_DIR + "/repair-last.txt").delete(); } catch (Throwable ignore) { }
        say(log, "==== 容器体检与修复 ====");
        say(log, deep ? "模式：深度修复（可以动内核树）" : "模式：快速修复（不联网、不动内核）");

        // ① 先备份：唯一的"写共享存储"动作。失败只记账，不影响修复。
        try {
            SessionBackup.Result r = SessionBackup.run(app, "pre-repair");
            s.backup = "已备份（" + r.sessions + " 个会话 / " + r.archived + " 个归档，"
                    + (r.bytes / 1024) + " KB）";
            say(log, "① 历史对话：" + s.backup + " → " + r.dir.getAbsolutePath());
        } catch (Throwable t) {
            s.backup = "备份失败：" + t;
            say(log, "① 历史对话：⚠️ " + s.backup + "（修复本身不动会话，但这次没有副本）");
            s.warn++;
        }

        // ② 运行时与 rootfs 自愈（纯 Java 本地检查与修复，不依赖容器已能跑）
        File base = Env.base(app);
        File rootfs = new File(base, "rootfs");
        if (Env.IS_SU) {
            try {
                if (!SuRuntime.isGlibcReady(base) || !new File(rootfs, "bin/bash").isFile()) {
                    say(log, "② 运行时：🔧 精简 glibc 或包装脚本缺失，正在原地重建…");
                    SuRuntime.ensureRuntime(app, base);
                    s.fixed++;
                } else {
                    SuRuntime.ensureRuntime(app, base);
                }
            } catch (Throwable t) {
                say(log, "② 运行时：❌ 重建精简 glibc 失败：" + t);
                s.failed++;
                s.containerOk = false;
                return s;
            }
            if (!SuRuntime.isGlibcReady(base)) {
                say(log, "② 运行时：❌ 精简 glibc 仍未就绪，请回初始化页点「重试」");
                s.failed++;
                s.containerOk = false;
                return s;
            }
            say(log, "② 运行时：✅ 零 proot 精简 glibc + 包装脚本就绪（" + rootfs.getAbsolutePath() + "）");
        } else {
            boolean hasShell = new File(rootfs, "usr/bin/bash").exists()
                    || new File(rootfs, "bin/bash").exists();
            if (!hasShell) {
                say(log, "② rootfs：❌ 找不到 /bin/bash —— 容器文件系统本身不在了，这里修不了");
                say(log, "   → 回 App 初始化页点「重试」会重新下载安装（历史对话会先备份一次，见 ①）");
                s.failed++;
                s.containerOk = false;
                return s;
            }
            try {
                Env.prepareProot(app, base);
                Env.ensurePreload(app, base);
            } catch (Throwable t) {
                say(log, "② proot：⚠️ 刷新 proot/预加载失败：" + t);
                s.warn++;
            }
            say(log, "② rootfs：✅ 存在且 proot 已就绪（" + rootfs.getAbsolutePath() + "）");
        }

        // 执行前先做纯 Java 预修：清陈旧锁、补可执行位、应用已知内核热修补、同步系统 DNS
        try {
            int locks = Env.cleanStaleLocks(base);
            if (locks > 0) {
                s.fixed++;
                say(log, "   · 🔧 已清理陈旧锁文件 " + locks + " 个");
            }
        } catch (Throwable ignore) { }
        try {
            KernelUpgrade.ensureDshLauncher(app);
            int bits = KernelUpgrade.repairExecBits(app);
            if (bits > 0) {
                s.fixed++;
                say(log, "   · 🔧 已修复可执行权限位 " + bits + " 个");
            }
            int hotfixed = KernelUpgrade.applyKnownKernelHotfixes(app);
            if (hotfixed > 0) {
                s.fixed++;
                say(log, "   · 🔧 已应用内核热修补（dsh-system-prompt order 兼容补丁）");
            }
            NetworkEpochMonitor.syncDnsFromSystem(app, base);
        } catch (Throwable ignore) { }

        // ③ 容器能不能真的执行命令（首次失败自动做一次运行时自愈并重试）
        String probe = sh(app, "echo __REPAIR_OK__", T);
        if (probe == null || !probe.contains("__REPAIR_OK__")) {
            say(log, "③ 执行探测：⚠️ 首次探测未通过（" + safe(probe) + "），尝试原地重建运行时后重试…");
            try {
                if (Env.IS_SU) SuRuntime.ensureRuntime(app, base);
                else Env.prepareProot(app, base);
                KernelUpgrade.repairExecBits(app);
                probe = sh(app, "echo __REPAIR_OK__", T);
            } catch (Throwable ignore) { }
        }
        if (probe == null || !probe.contains("__REPAIR_OK__")) {
            say(log, "③ 执行探测：❌ 仍起不来（" + (Env.IS_SU ? "glibc/bash" : "proot/bash") + " 没跑通：" + safe(probe) + "）");
            say(log, "   → 先确定 App 有「存储/所有文件」权限；还不行就回初始化页重试");
            say(log, "   → 顺带做一次钩子体检（不需要容器能跑）：");
            Hooks.Report hr = Hooks.ensure(app, line -> say(log, line));
            s.hooksOk = hr.failed == 0;
            if (!s.hooksOk) {
                s.failed++;
            } else if (hr.fixed > 0) {
                s.fixed++;
                say(log, "   → 钩子已接回 " + hr.fixed + " 项，重启 dsh 试试");
                s.ready = restartAndWait(app, log);
            }
            s.containerOk = false;
            return s;
        }
        s.containerOk = true;
        say(log, "③ 执行探测：✅ 容器能正常执行命令");

        // ④ 目录与权限（只改属性，不碰内容）
        String permCmd = Env.IS_SU
                ? ("mkdir -p \"$TMPDIR\" \"$DSH_HOME/sessions\" \"$DSH_HOME/dsh-session-archive\" 2>/dev/null;"
                    + " chmod 700 \"$HOME\" \"$DSH_HOME\" 2>/dev/null;"
                    + " echo PERM_DONE;"
                    + " { test -w \"$TMPDIR\" && echo TMP_W; } 2>/dev/null;"
                    + " { test -w \"$DSH_HOME\" && echo DSH_W; } 2>/dev/null;"
                    + " { test -r \"$DSH_HOME/sessions\" && echo SES_R; } 2>/dev/null")
                : ("mkdir -p /tmp /var/tmp /run /dev/shm"
                    + " /root/.dsh/sessions /root/.dsh/dsh-session-archive 2>/dev/null;"
                    + " chmod 1777 /tmp /var/tmp /dev/shm 2>/dev/null;"
                    + " chmod 700 /root /root/.dsh 2>/dev/null;"
                    + " echo PERM_DONE;"
                    + " { test -w /tmp && echo TMP_W; } 2>/dev/null;"
                    + " { test -w /root/.dsh && echo DSH_W; } 2>/dev/null;"
                    + " { test -r /root/.dsh/sessions && echo SES_R; } 2>/dev/null");
        String perm = sh(app, permCmd, T);
        if (perm != null && perm.contains("TMP_W") && perm.contains("DSH_W") && perm.contains("SES_R")) {
            s.fixed++;
            say(log, "④ 目录权限：✅ 已校正（/tmp、/root、/root/.dsh、sessions 都可读写）");
        } else {
            s.failed++;
            say(log, "④ 目录权限：❌ 校正后仍不可写 —— 可能是存储权限没给，或 rootfs 权限位彻底乱了");
        }

        // ⑤ DNS 与网络预加载（自动同步 Android 实时 DNS + 刷新 su-preload.cjs）
        Env.ensurePreload(app, base);
        NetworkEpochMonitor.syncDnsFromSystem(app, base);
        File resolvFile = NetworkEpochMonitor.resolvFile(base);
        if (resolvFile.isFile() && resolvFile.length() > 0) {
            say(log, "⑤ DNS 与网络：✅ 已同步系统 DNS 与预加载（" + firstLine(Env.readFileText(resolvFile)) + "）");
        } else {
            String resolvTarget = Env.IS_SU ? "\"$TDSH_RESOLV_FILE\"" : "/etc/resolv.conf";
            String dns = sh(app, "printf 'nameserver 223.5.5.5\\nnameserver 1.1.1.1\\noptions timeout:1 attempts:1\\n' > " + resolvTarget
                    + " 2>/dev/null && echo DNS_FIXED || echo DNS_FAIL", T);
            if (dns != null && dns.contains("DNS_FIXED")) {
                s.fixed++;
                say(log, "⑤ DNS 与网络：🔧 resolv.conf 原本为空，已补上公共 DNS");
            } else {
                s.warn++;
                say(log, "⑤ DNS 与网络：⚠️ 补不上（离线时属正常，先确认 App 网络权限）");
            }
        }

        // ⑥ Node
        String nodeCmd = Env.IS_SU ? "node -v 2>&1 | head -n1" : ("/opt/" + Env.NODE_DIR + "/bin/node -v 2>&1 | head -n1");
        String node = trim(sh(app, nodeCmd, T));
        if (node != null && node.startsWith("v")) {
            say(log, "⑥ Node：✅ " + node);
        } else {
            s.failed++;
            say(log, "⑥ Node：❌ 跑不起来（" + safe(node) + "）—— 这个只能回初始化页重装");
        }

        // ⑦ 钩子与探针（新）：不依赖 proot，坏了就地接回去
        say(log, "⑦ 钩子与探针（容器 ↔ 工作区 ↔ App）：");
        Hooks.Report hr = Hooks.ensure(app, sink(log));
        s.hooksOk = hr.failed == 0;
        if (hr.fixed > 0) s.fixed++;
        if (hr.failed > 0) s.failed++;
        Surface.emitAndFlush(app, "repair", "钩子体检：" + hr.oneLine());

        // ⑧ 内核（兼容 0.2.x / 0.3.x 及未来任意语义化版本，不再硬编码 0.2.）
        String dshVerCmd = Env.IS_SU
                ? "dsh --version 2>&1 | head -n5"
                : ("/opt/" + Env.NODE_DIR + "/bin/dsh --version 2>&1 | head -n5");
        String kver = KernelUpgrade.installedVersion(app);
        java.util.List<String> missPkgs = KernelUpgrade.missingNestedPackages(app);
        String kout = trim(sh(app, dshVerCmd, 3 * 60 * 1000L));
        String parsedVer = KernelUpgrade.extractVersionFromOutput(kout);
        boolean kRuns = parsedVer != null && missPkgs.isEmpty();
        s.kernelOk = kRuns;
        if (kRuns) {
            say(log, "⑧ 内核：✅ " + parsedVer + "（子包齐全，已应用热修补）；已装版本 " + (kver == null ? parsedVer : kver));
        } else {
            String why = parsedVer == null
                    ? ("跑不通（" + safe(kout) + "）")
                    : ("版本 " + parsedVer + " 但缺 " + missPkgs.size() + " 个子包：" + missPkgs.get(0));
            say(log, "⑧ 内核：❌ " + why + "；已装版本 " + (kver == null ? "读不到" : kver));
        }

        if (!kRuns) {
            // 优先收尾可能被打断的上一次升级（毫秒级 rename，不联网）
            String rec = KernelUpgrade.recoverInterrupted(app, line -> say(log, "     " + line));
            if (rec == null) {
                KernelUpgrade.applyKnownKernelHotfixes(app);
                String again = trim(sh(app, dshVerCmd, 3 * 60 * 1000L));
                String vNow = KernelUpgrade.extractVersionFromOutput(again);
                if (vNow != null && KernelUpgrade.missingNestedPackages(app).isEmpty()) {
                    s.kernelOk = true;
                    s.fixed++;
                    say(log, "   → ✅ 已用中断备份恢复内核：" + vNow);
                }
            }
            if (!s.kernelOk && KernelUpgrade.hasOfflinePkg() && KernelUpgrade.offlinePkgFresh()) {
                say(log, "   → 找到离线内核包：" + KernelUpgrade.offlinePkg().getAbsolutePath()
                        + "（" + (KernelUpgrade.offlinePkg().length() / 1024 / 1024) + " MB）");
                String err = KernelUpgrade.installFromTgz(app, KernelUpgrade.offlinePkg(),
                        line -> say(log, "     " + line));
                if (err == null) {
                    say(log, "   → 解压完成，验证内核…");
                    String again = trim(sh(app, dshVerCmd, 3 * 60 * 1000L));
                    String vNow = KernelUpgrade.extractVersionFromOutput(again);
                    boolean okNow = vNow != null && KernelUpgrade.missingNestedPackages(app).isEmpty();
                    s.kernelOk = okNow;
                    if (okNow) {
                        s.fixed++;
                        KernelUpgrade.dropBrokenTree(app);
                        say(log, "   → ✅ 内核已用离线包修好：" + vNow);
                    } else {
                        say(log, "   → ❌ 解压成功但内核仍异常（" + safe(again) + "）");
                    }
                } else {
                    say(log, "   → 离线包不可用：" + err);
                }
            } else if (!s.kernelOk) {
                say(log, "   → 没有可用离线内核包（" + KernelUpgrade.offlinePkg().getAbsolutePath() + "）");
            }
            if (!s.kernelOk && Healthy.hasKernelBackup(app)) {
                say(log, "   → 用内核快照回滚（不联网、不跑 npm）…");
                String err = Healthy.restoreKernel(app, sink(log));
                if (err == null) {
                    String again = trim(sh(app, dshVerCmd, 3 * 60 * 1000L));
                    String vNow = KernelUpgrade.extractVersionFromOutput(again);
                    boolean okNow = vNow != null && KernelUpgrade.missingNestedPackages(app).isEmpty();
                    s.kernelOk = okNow;
                    if (okNow) {
                        s.fixed++;
                        say(log, "   → ✅ 快照回滚成功：" + vNow);
                    } else {
                        say(log, "   → ❌ 快照回滚后仍异常（" + safe(again) + "）");
                    }
                } else {
                    say(log, "   → 快照回滚不可用：" + err);
                }
            }
            if (!s.kernelOk && !deep) {
                s.failed++;
                say(log, "   → 离线路未修好；点「深度修复」将启用纯 Java 零 SIGBUS 引擎原地重装内核（会话不动）");
            }
        }

        if (deep && !s.kernelOk) {
            say(log, "→ 深度修复：使用纯 Java 零 SIGBUS 引擎重建内核（会话与插件不动）");
            KernelUpgrade.Progress cb = line -> say(log, "     " + line);
            String err = null;
            if (PureKernelInstall.supportsVersion(app, KernelUpgrade.BUNDLED_VERSION)) {
                err = PureKernelInstall.install(app, new PureKernelInstall.ProgressListener() {
                    @Override public void onLine(String line) { say(log, "     " + line); }
                    @Override public void onFraction(float fraction) { }
                });
            } else {
                err = "无内置纯 Java 清单";
            }
            if (err != null) {
                say(log, "     纯 Java 引擎未完成（" + err + "），回退到内核修复通道…");
                err = KernelUpgrade.repairKernel(app, null, cb);
            }
            if (err == null) {
                KernelUpgrade.applyKnownKernelHotfixes(app);
                s.kernelOk = true;
                s.fixed++;
                say(log, "     内核：✅ 已重建并验证通过（" + KernelUpgrade.installedVersion(app) + "）");
            } else {
                s.failed++;
                s.kernelOk = false;
                say(log, "     内核：❌ 重建失败：" + err);
            }
            // 用纯 Java 清理 npm 半截目录（避免 proot rm -rf 报 ENOSYS）
            try {
                File scopeDir = new File(base, "rootfs/opt/" + Env.NODE_DIR + "/lib/node_modules/@deepseek-ai");
                File[] kids = scopeDir.listFiles();
                int cleanedLeft = 0;
                if (kids != null) {
                    for (File k : kids) {
                        if (k.getName().startsWith(".dsh-")) {
                            KernelUpgrade.deleteDirAsync(k);
                            cleanedLeft++;
                        }
                    }
                }
                if (cleanedLeft > 0) {
                    s.fixed++;
                    say(log, "     残留清理：🔧 已回收 " + cleanedLeft + " 个半截目录");
                } else {
                    say(log, "     残留清理：✅ 没有半截目录");
                }
            } catch (Throwable ignore) { }
            // 内核弄好之后，立刻把新的这棵树留个底，下次离线就能直接恢复
            if (s.kernelOk) {
                String snap = Healthy.snapshotKernel(app, sink(log));
                say(log, "     留底：" + snap);
            }
        }

        // ⑨ 工作区（宿主机路径，不需要进容器）
        try {
            File ws = new File(Env.WORKSPACE);
            if (!ws.exists()) {
                boolean ok = ws.mkdirs();
                if (ok) {
                    s.fixed++;
                    say(log, "⑨ 工作区：🔧 " + Env.WORKSPACE + " 不存在，已创建");
                } else {
                    s.warn++;
                    say(log, "⑨ 工作区：⚠️ " + Env.WORKSPACE + " 建不出来（检查存储权限）");
                }
            } else if (!ws.canWrite()) {
                s.warn++;
                say(log, "⑨ 工作区：⚠️ 存在但不可写（" + Env.WORKSPACE + "）");
            } else {
                say(log, "⑨ 工作区：✅ 可写（" + Env.WORKSPACE + "）");
            }
        } catch (Throwable t) {
            s.warn++;
            say(log, "⑨ 工作区：⚠️ 检查失败：" + t);
        }

        // ⑩ 会话与插件：只读统计（证明"历史还在"）
        String dshBase = Env.IS_SU ? "\"$DSH_HOME\"" : "/root/.dsh";
        String ses = trim(sh(app, "echo G=$(ls " + dshBase + "/sessions 2>/dev/null | wc -l)"
                + "; echo D=$(find " + dshBase + "/sessions -type d 2>/dev/null | wc -l)"
                + "; echo P=$(ls " + dshBase + "/profiles/web/node_modules 2>/dev/null | wc -l)", T));
        say(log, "⑩ 只读统计：工作区分组/容器内目录数/插件 = " + (ses == null ? "读不到" : ses.replace("\n", " ")));
        if (ses == null) s.warn++;

        // ⑪ 快照：把"现在这个能跑的状态"留个底，下次再坏就有东西可回滚
        try {
            String snap = Healthy.snapshot(app);
            say(log, "⑪ 健康快照：" + (snap == null ? "本次没做（容器还没完全就绪）" : snap));
        } catch (Throwable t) {
            say(log, "⑪ 健康快照：⚠️ " + t);
        }

        // ⑫ 让 dsh 用修好的环境重来一次，并**等它真的就绪**
        s.ready = restartAndWait(app, log);

        say(log, s.oneLine());
        return s;
    }

    /**
     * 重启 dsh 并等它重新就绪。
     *
     * <p>为什么要等：修复报告说"完成"但 dsh 其实没起来，是最伤信任的一种结果。
     * 宁可多花 30 秒，也要把"到底起没起来"写进最后一行。
     *
     * @return true = 拿到了能连通的 URL
     */
    private static boolean restartAndWait(Context c, Log log) {
        try {
            String old = DshService.getUrl();
            say(log, "⑫ 重启 dsh（原地址 " + (old == null ? "无" : old) + "）…");
            // 使用 requestManualRestart：清除 userStopped 标志、若服务未起则拉起前台服务并触发重启
            DshService.requestManualRestart(c);
        } catch (Throwable t) {
            say(log, "⑫ 重启请求失败：" + t);
            return false;
        }
        long startAt = System.currentTimeMillis();
        long deadline = startAt + 120_000L;
        while (System.currentTimeMillis() < deadline) {
            try {
                Thread.sleep(1500);
            } catch (InterruptedException ie) {
                return false;
            }
            // 等前 2 秒让重启真正生效，避免立刻命中重启前的旧 URL
            if (System.currentTimeMillis() - startAt < 2500L) continue;
            String u = DshService.getUrl();
            if (u != null && reachable(u)) {
                say(log, "⑫ ✅ dsh 已重新就绪：" + u);
                return true;
            }
        }
        say(log, "⑫ ⚠️ 等了 120 秒还没就绪 —— dsh 可能起不来，看「复制运行日志」里的 dsh 输出");
        return false;
    }

    /** 端口通不通（只握手，不发请求）。 */
    private static boolean reachable(String url) {
        try {
            URL u = new URL(url);
            int port = u.getPort() > 0 ? u.getPort() : ("https".equals(u.getProtocol()) ? 443 : 80);
            try (Socket s = new Socket()) {
                s.connect(new InetSocketAddress(u.getHost(), port), 1200);
                return true;
            }
        } catch (Throwable t) {
            return false;
        }
    }

    // ── 小工具 ───────────────────────────────────────────────

    private static String sh(Context c, String script, long timeoutMs) {
        return Env.execInContainer(c, script, timeoutMs, null);
    }

    /** 把界面回调转成 Hooks/Healthy 用的 Consumer（允许 null）。 */
    private static java.util.function.Consumer<String> sink(Log log) {
        return log == null ? null : log::line;
    }

    /**
     * 一行修复日志：同时给界面、给 logcat、也给 /sdcard/.dsh-phone/repair-last.txt。
     *
     * <p>为什么要写文件：真机上"修复到底卡在哪一步"经常只能靠用户截图，
     * 而输出区在页面底部、还套了个滚动框。落一份文件后，adb 或文件管理器直接能看。
     */
    private static void say(Log log, String s) {
        android.util.Log.i("DSH_REPAIR", s);
        try {
            File f = new File(Env.SHARED_DIR + "/repair-last.txt");
            File d = f.getParentFile();
            if (d != null && !d.exists()) //noinspection ResultOfMethodCallIgnored
                d.mkdirs();
            try (java.io.FileOutputStream os = new java.io.FileOutputStream(f, true)) {
                os.write((Env.redactSecrets(s) + "\n").getBytes("UTF-8"));
            }
        } catch (Throwable ignore) { }
        if (log == null) return;
        try { log.line(s); } catch (Throwable ignore) { }
    }

    private static String trim(String s) {
        return s == null ? null : s.trim();
    }

    private static String safe(String s) {
        String t = trim(s);
        if (t == null) return "无输出";
        return t.length() <= 200 ? t.replace('\n', ' ') : t.substring(0, 200).replace('\n', ' ') + "…";
    }

    private static String firstLine(String s) {
        String t = trim(s);
        if (t == null) return "?";
        int i = t.indexOf('\n');
        return i < 0 ? t : t.substring(0, i);
    }
}
