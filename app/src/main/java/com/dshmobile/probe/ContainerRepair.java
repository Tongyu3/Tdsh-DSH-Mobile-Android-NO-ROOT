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

        // ② rootfs 还在不在（纯本地文件检查，不需要容器能跑）
        File base = Env.base(app);
        File rootfs = new File(base, "rootfs");
        boolean hasShell = new File(rootfs, "usr/bin/bash").exists()
                || new File(rootfs, "bin/bash").exists();
        if (!hasShell) {
            say(log, "② rootfs：❌ 找不到 /bin/bash —— 容器文件系统本身不在了，这里修不了");
            say(log, "   → 回 App 初始化页点「重试」会重新下载安装（历史对话会先备份一次，见 ①）");
            s.failed++;
            s.containerOk = false;
            return s;
        }
        say(log, "② rootfs：✅ 存在（" + rootfs.getAbsolutePath() + "）");

        // ③ 容器能不能真的执行命令
        String probe = sh(app, "echo __REPAIR_OK__", T);
        if (probe == null || !probe.contains("__REPAIR_OK__")) {
            say(log, "③ 执行探测：❌ 起不来（proot/bash 没跑通）");
            say(log, "   → 先确定 App 有「存储/所有文件」权限；还不行就回初始化页重试");
            /*
             * 仍然把钩子体检跑一遍：它不依赖 proot。
             * "容器起不来"和"钩子断了"经常同时发生，而且往往是钩子断了才起不来
             * （profile 的 package.json 坏掉时 dsh 直接退出）。
             */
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
        say(log, "③ 执行探测：✅ 容器能跑命令");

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

        // ⑤ DNS（只在 resolv.conf 为空时补；有自己的配置就不动）
        String resolvTarget = Env.IS_SU ? "\"$TDSH_RESOLV_FILE\"" : "/etc/resolv.conf";
        String dns = sh(app, "if [ -s " + resolvTarget + " ]; then echo \"DNS_KEEP:$(head -n1 " + resolvTarget + ")\";"
                + " else printf 'nameserver 223.5.5.5\\nnameserver 1.1.1.1\\n' > " + resolvTarget + " 2>/dev/null"
                + " && echo DNS_FIXED || echo DNS_FAIL; fi", T);
        if (dns != null && dns.contains("DNS_KEEP")) {
            say(log, "⑤ DNS：✅ 已有配置，未改动（" + trim(dns) + "）");
        } else if (dns != null && dns.contains("DNS_FIXED")) {
            s.fixed++;
            say(log, "⑤ DNS：🔧 /etc/resolv.conf 原本是空的，已补上公共 DNS");
        } else {
            s.warn++;
            say(log, "⑤ DNS：⚠️ 补不上（离线时连不上网属正常，先看 App 有没有网络权限）");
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

        // ⑧ 内核
        String dshVerCmd = Env.IS_SU ? "dsh --version 2>&1 | head -n3" : ("/opt/" + Env.NODE_DIR + "/bin/dsh --version 2>&1 | head -n3");
        String kver = KernelUpgrade.installedVersion(app);
        String kout = trim(sh(app, dshVerCmd, 3 * 60 * 1000L));
        boolean kRuns = kout != null && kout.contains("0.2.");
        s.kernelOk = kRuns;
        say(log, "⑧ 内核：" + (kRuns ? "✅ " + firstLine(kout) : "❌ 跑不通（" + safe(kout) + "）")
                + "；已装版本 " + (kver == null ? "读不到" : kver));

        if (!kRuns) {
            /*
             * 内核坏的修法有三档，从"最确定"到"最冒险"：
             *   ① 离线内核包（/sdcard/.dsh-phone/kernel.tgz）—— 纯 Java 解压，不联网不跑 npm
             *   ② 健康快照回滚 —— 纯 Java 复制，同样是本机数据
             *   ③ npm 重装 —— 联网；这台机器上会 SIGBUS/把树删一半，只在深度修复里兜底
             *
             * 0.4.9.20 之前只有 ③，于是"内核坏了"实际等于"重装 App"。
             */
            /*
             * ⚠️ 只用**与随包基线同版本**的离线包（2026-11-25）。
             *
             * 真机上见过 304 MB 的 kernel.tgz 是 rc.1 时期打的：拿它修内核等于
             * 把用户降回那个"设置保存坏掉"的版本，还会盖掉刚装好的 rc.5。
             * 版本读不出来/对不上时直接跳过，走后面的快照与 npm。
             */
            if (KernelUpgrade.hasOfflinePkg() && KernelUpgrade.offlinePkgFresh()) {
                say(log, "   → 找到离线内核包：" + KernelUpgrade.offlinePkg().getAbsolutePath()
                        + "（" + (KernelUpgrade.offlinePkg().length() / 1024 / 1024) + " MB）");
                String err = KernelUpgrade.installFromTgz(app, KernelUpgrade.offlinePkg(),
                        line -> say(log, "     " + line));
                if (err == null) {
                    say(log, "   → 解压完成，验证内核…");
                    String again = trim(sh(app, dshVerCmd,
                            3 * 60 * 1000L));
                    boolean okNow = again != null && again.contains("0.2.");
                    s.kernelOk = okNow;
                    if (okNow) {
                        s.fixed++;
                        KernelUpgrade.dropBrokenTree(app);
                        say(log, "   → ✅ 内核已用离线包修好：" + firstLine(again));
                    } else {
                        s.failed++;
                        say(log, "   → ❌ 解压成功但内核仍跑不通（" + safe(again) + "）");
                    }
                } else {
                    say(log, "   → 离线包不可用：" + err);
                }
            } else {
                say(log, "   → 没有离线内核包（/sdcard/.dsh-phone/kernel.tgz）");
            }
            if (!s.kernelOk && Healthy.hasKernelBackup(app)) {
                say(log, "   → 用内核快照回滚（不联网、不跑 npm）…");
                String err = Healthy.restoreKernel(app, sink(log));
                if (err == null) {
                    String again = trim(sh(app, dshVerCmd,
                            3 * 60 * 1000L));
                    boolean okNow = again != null && again.contains("0.2.");
                    s.kernelOk = okNow;
                    if (okNow) {
                        s.fixed++;
                        say(log, "   → ✅ 快照回滚成功：" + firstLine(again));
                    } else {
                        s.failed++;
                        say(log, "   → ❌ 快照回滚后仍跑不通（" + safe(again) + "）");
                    }
                } else {
                    say(log, "   → 快照回滚不可用：" + err);
                }
            }
            if (!s.kernelOk) {
                say(log, "   → 两条离线路都没修好；点「深度修复」才会联网重装内核（这台机器上可能失败）");
            }
        }

        if (deep && !s.kernelOk) {
            /*
             * 深度修复才联网。2026-11-05：**不再"对齐到某个锁定版本"** ——
             * 版本锁已删，这里直接装 npm 上的最新；离线包/快照都救不回来才走到这一步。
             * 判据也从"版本号等不等于常量"改成"真的能不能跑"。
             */
            say(log, "→ 深度修复：联网重装内核（装 npm 最新，不锁版本；可能几分钟）");
            KernelUpgrade.Progress cb = line -> say(log, "     " + line);
            String p = KernelUpgrade.probeKernel(app, cb);
            if (p != null) {
                say(log, "     自检没过，整棵重装内核（只动 @deepseek-ai，会话不动）");
                String err = KernelUpgrade.repairKernel(app, null, cb);
                if (err == null) {
                    s.kernelOk = true;
                    s.fixed++;
                    say(log, "     内核：✅ 已重装并跑通");
                } else {
                    s.failed++;
                    s.kernelOk = false;
                    say(log, "     内核：❌ 重装也失败：" + err);
                }
            } else {
                s.kernelOk = true;
                say(log, "     内核：✅ 自检通过");
            }
            // 残留的半截目录（npm 换版本被打断会留下 .dsh-XXXX）
            String dshScoped = Env.IS_SU
                    ? ("\"$TDSH_ROOTFS/opt/" + Env.NODE_DIR + "/lib/node_modules/@deepseek-ai\"/.dsh-*")
                    : ("/opt/" + Env.NODE_DIR + "/lib/node_modules/@deepseek-ai/.dsh-*");
            String leftover = sh(app, "ls -d " + dshScoped + " 2>/dev/null | head -n5", T);
            if (leftover != null && !leftover.trim().isEmpty()) {
                sh(app, "rm -rf " + dshScoped + " 2>/dev/null; echo CLEARED", T);
                s.fixed++;
                say(log, "     npm 残留：🔧 已清掉 " + leftover.trim().replace('\n', ' '));
            } else {
                say(log, "     npm 残留：✅ 没有半截目录");
            }
            // 内核弄好之后，立刻把新的这棵树留个底，下次就不用再冒险联网了
            String snap = Healthy.snapshotKernel(app, sink(log));
            say(log, "     留底：" + snap);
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
            DshService.requestRestart();
            /*
             * 服务没在跑的时候（用户可能手动停过），requestRestart 只是立了个标记，
             * 没有任何人会来拉起它 —— 那样这一步就会白等 120 秒。
             * 所以这里顺手把前台服务叫起来（和 App 启动时走的是同一条意图）。
             */
            if (!DshService.isCreated()) {
                try {
                    android.content.Intent i = new android.content.Intent(c, DshService.class);
                    if (android.os.Build.VERSION.SDK_INT >= 26) c.startForegroundService(i);
                    else c.startService(i);
                    say(log, "   前台服务没在跑，已请求启动");
                } catch (Throwable t) {
                    say(log, "   启动前台服务失败：" + t);
                }
            }
        } catch (Throwable t) {
            say(log, "⑫ 重启请求失败：" + t);
            return false;
        }
        long deadline = System.currentTimeMillis() + 120_000L;
        while (System.currentTimeMillis() < deadline) {
            try {
                Thread.sleep(1500);
            } catch (InterruptedException ie) {
                return false;
            }
            String u = DshService.getUrl();
            if (u != null && reachable(u)) {
                say(log, "⑫ ✅ dsh 已重新就绪：" + u);
                return true;
            }
        }
        say(log, "⑫ ⚠️ 等了 120 秒还没就绪 —— dsh 可能起不来，看「复制报告」里的 dsh 输出");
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
                os.write((s + "\n").getBytes("UTF-8"));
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
