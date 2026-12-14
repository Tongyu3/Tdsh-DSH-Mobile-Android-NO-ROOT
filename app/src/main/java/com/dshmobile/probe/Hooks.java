package com.dshmobile.probe;

import android.content.Context;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * 「钩子与探针」体检 —— 容器 ↔ 工作区 ↔ App 之间那几根线，逐根验、断了就接回去。
 *
 * <h3>为什么需要这么一个类（0.4.9.20）</h3>
 * 用户的原话是：<i>"dsh 老是容易把初始化问题改出来，部分可以一键修复，部分没办法，
 * 而且老是可能把容器和工作区之间的钩子和探针摧毁，一键修复还没办法修复这个问题"</i>。
 *
 * <p>先把"钩子和探针"翻译成具体的东西 —— 它们其实是同一个东西：**容器里的 DSH 与
 * 外面这台手机之间的连接件**：
 * <table>
 *   <tr><td>随包插件（7 个）</td><td>phone 工具集、手机文件、dsh-link、虚拟屏、
 *       安卓环境说明、思考链探针、语音朗读 —— 目录 + profile 里的注册</td></tr>
 *   <tr><td>工作区 AGENTS.md</td><td>告诉 agent "你在手机上、有 phone 这套工具"</td></tr>
 *   <tr><td>全局 AGENTS.md</td><td>同上，但对所有工作区生效</td></tr>
 *   <tr><td>/usr/local/bin/phone</td><td>agent 用 bash 调手机的唯一入口</td></tr>
 *   <tr><td>/run/dsh-phone</td><td>token 只读挂载点（手机控制桥的钥匙孔）</td></tr>
 *   <tr><td>/sdcard/.dsh-phone/surface.json</td><td>App 状态投影：AI 靠它知道 App 这边发生了什么</td></tr>
 *   <tr><td>/run/dsh-vsd/token</td><td>虚拟屏守护的口令</td></tr>
 *   <tr><td>~/.dsh/profiles/web/*</td><td>profile 的 package.json / patch 层（加载谁、走哪个模型）</td></tr>
 *   <tr><td>@deepseek-ai/*</td><td>内核树本身</td></tr>
 * </table>
 *
 * <h3>它们为什么会被"摧毁"</h3>
 * 因为 DSH 里的 agent 有 {@code danger-full-access}（见 {@code Env.containerCommand} 里
 * 那段说明：容器里没有可用的沙箱后端，只能用这个模式），它能改容器里的任何文件。
 * 于是只要用户让它"帮我装个插件 / 改个配置 / 整理一下 ~/.dsh"，它就可能：
 * <ul>
 *   <li>重写 {@code profiles/web/package.json}，把 bundles 换成它自己那份 —— 我们的插件全掉；</li>
 *   <li>整份覆盖 {@code AGENTS.md} —— 手机工具说明书没了；</li>
 *   <li>跑 {@code npm install -g} 换内核，半途 SIGBUS —— 内核树成了半截。</li>
 * </ul>
 * 这些都不是"用户操作失误"，所以修复也不该要求用户懂命令行。
 *
 * <h3>设计上的两个硬约束</h3>
 * <ol>
 *   <li><b>只补不删</b>：补插件注册时只把缺的条目加回去，绝不重写整个 package.json，
 *       更不动别人的插件（那才是把用户配置搞坏的经典方式）；</li>
 *   <li><b>纯 Java 文件操作</b>：整套体检不起来 proot、不联网、不跑 npm ——
 *       所以在"容器已经起不来"的时候它**照样能跑**。这一点是刻意设计的：
 *       真正需要修复的场景，恰恰是容器起不来的时候。</li>
 * </ol>
 */
public final class Hooks {

    private static final String TAG = "DSH_HOOKS";

    /** 一项体检结果。 */
    public static final class Check {
        public final String name;
        public boolean ok;
        public boolean fixed;
        public boolean deepOnly;        // 只能靠「深度修复」解决
        public String detail = "";

        Check(String name) { this.name = name; }

        public String mark() {
            if (ok && fixed) return "🔧";
            if (ok) return "✅";
            return deepOnly ? "⏳" : "❌";
        }

        public String line() {
            return mark() + " " + name + (detail.isEmpty() ? "" : " —— " + detail);
        }
    }

    /** 一次体检（可选带修复）的结果。 */
    public static final class Report {
        public final List<Check> checks = new ArrayList<>();
        public int fixed, failed, deepPending;

        public String oneLine() {
            int total = checks.size();
            int ok = 0;
            for (Check c : checks) if (c.ok) ok++;
            StringBuilder sb = new StringBuilder("钩子体检：");
            sb.append(total).append(" 项，正常 ").append(ok);
            if (fixed > 0) sb.append("，本次接回 ").append(fixed);
            if (failed > 0) sb.append("，仍断 ").append(failed);
            if (deepPending > 0) sb.append("，需深度修复 ").append(deepPending);
            return sb.toString();
        }

        public List<String> lines() {
            List<String> out = new ArrayList<>();
            for (Check c : checks) out.add(c.line());
            out.add(oneLine());
            return out;
        }
    }

    private Hooks() { }

    /** 只读体检：什么都不改。 */
    public static Report check(Context c) {
        return run(c, false, null);
    }

    /** 体检 + 自动接回去（幂等；已经好的项不做任何写盘）。 */
    public static Report ensure(Context c, java.util.function.Consumer<String> log) {
        return run(c, true, log);
    }

    /**
     * 低频后台巡检：每次启动/回到前台都可以调，内部按 3 分钟节流。
     *
     * <p>为什么要有它：用户不会天天点"一键修复"。真正需要的是"坏了就自己接回去"，
     * 而且修完要留痕（Surface + report.txt），不然下次出问题又得从头猜。
     */
    public static void ensureAsync(final Context c, final String reason) {
        final Context app = c.getApplicationContext();
        final long now = System.currentTimeMillis();
        synchronized (LOCK) {
            if (now - sLastEnsure < 3 * 60_000L) return;
            sLastEnsure = now;
        }
        Thread t = new Thread(() -> {
            try {
                Report r = ensure(app, null);
                if (r.fixed > 0 || r.failed > 0 || r.deepPending > 0) {
                    android.util.Log.i(TAG, "[" + reason + "] " + r.oneLine());
                    Env.report(app, "  [钩子巡检·" + reason + "] " + r.oneLine() + "\n");
                    for (String l : r.lines()) Env.report(app, "    " + l + "\n");
                    if (r.fixed > 0) {
                        Surface.emitAndFlush(app, "repair", "钩子自愈（" + reason + "）：" + r.oneLine());
                    }
                }
            } catch (Throwable e) {
                android.util.Log.w(TAG, "巡检失败", e);
            }
        }, "hooks-ensure");
        t.setDaemon(true);
        t.start();
    }

    private static final Object LOCK = new Object();
    private static long sLastEnsure = 0;

    // ── 主流程 ───────────────────────────────────────────────

    private static Report run(Context c, boolean repair, java.util.function.Consumer<String> log) {
        Report r = new Report();
        File base = Env.base(c);
        File rootfs = new File(base, "rootfs");
        File profileDir = new File(rootfs, "root/.dsh/profiles/web");

        if (!rootfs.isDirectory()) {
            Check ck = new Check("容器文件系统");
            ck.ok = false;
            ck.detail = "rootfs 还没解压过 —— 初始化还没开始";
            r.checks.add(ck);
            r.failed++;
            return r;
        }

        // ① 随包插件目录
        String[][] bundled = Env.bundledPlugins();
        Check dirs = new Check("随包插件（" + bundled.length + " 个）");
        List<String> dirBad = new ArrayList<>();
        for (String[] spec : bundled) {
            File d = new File(profileDir, "node_modules/" + spec[1]);
            String p = Env.pluginIntegrityProblem(d);
            if (p != null) dirBad.add(spec[1] + "：" + p);
        }
        /*
         * 装内核期间不判也不补（2026-11-10 用户报告）：这时 profile 的 node_modules
         * 正在被 npm 改，补装只会和它抢同一个目录，最后两边都不完整。
         */
        boolean installingKernel = KernelUpgrade.installInProgress(c);
        dirs.ok = dirBad.isEmpty() || installingKernel;
        dirs.detail = dirBad.isEmpty()
                ? "目录、package.json、入口文件都在"
                : (installingKernel ? "正在安装内核（装完再补，缺 " + dirBad.size() + " 个）"
                                    : String.join("；", dirBad));
        if (!dirs.ok && repair) {
            String msg = Env.installPhonePlugin(c, base, null, null);
            say(log, "   → 补装插件：" + msg);
            dirs.ok = true;
            for (String[] spec : Env.bundledPlugins()) {
                if (Env.pluginIntegrityProblem(new File(profileDir, "node_modules/" + spec[1])) != null) {
                    dirs.ok = false;
                }
            }
            dirs.fixed = dirs.ok;
            if (!dirs.ok) dirs.detail = "补装后仍有缺：" + String.join("；", dirBad);
        }
        r.checks.add(dirs);
        if (dirs.fixed) r.fixed++;
        if (!dirs.ok) r.failed++;

        // ② 插件注册（bundles / dependencies）—— 这一项最容易被 DSH 自己改掉
        Set<String> disabled = new HashSet<>(Env.disabledBundles(c));
        Check reg = new Check("插件注册（profile）");
        String regBad = "";
        try {
            File pkg = new File(profileDir, "package.json");
            if (!pkg.isFile()) {
                regBad = "profile 的 package.json 不在了";
            } else {
                JSONObject o = new JSONObject(Env.readFileText(pkg));
                Set<String> bundles = new HashSet<>();
                JSONObject dsh = o.optJSONObject("dsh");
                JSONObject prof = dsh == null ? null : dsh.optJSONObject("profile");
                JSONArray arr = prof == null ? null : prof.optJSONArray("bundles");
                for (int i = 0; arr != null && i < arr.length(); i++) bundles.add(arr.optString(i));
                JSONObject deps = o.optJSONObject("dependencies");
                List<String> miss = new ArrayList<>();
                for (String[] spec : Env.bundledPlugins()) {
                    String name = spec[1];
                    if (disabled.contains(name)) continue;      // 用户自己停用的，不硬装回去
                    boolean inBundles = bundles.contains(name);
                    boolean inDeps = deps != null && deps.has(name);
                    if (!inBundles || !inDeps) {
                        miss.add(name + (inBundles ? "" : "（bundles 里没有）")
                                + (inDeps ? "" : "（dependencies 里没有）"));
                    }
                }
                regBad = String.join("；", miss);
            }
        } catch (Throwable t) {
            regBad = "package.json 解析失败（" + t.getClass().getSimpleName() + "）";
        }
        reg.ok = regBad.isEmpty();
        reg.detail = reg.ok ? (Env.bundledPlugins().length + " 个插件都在加载名单里") : regBad;
        if (!reg.ok && repair) {
            int restored = Healthy.restoreConfig(c, log);
            if (restored > 0) reg.detail += "；已从快照恢复 " + restored + " 个配置";
            String msg = Env.installPhonePlugin(c, base, null, null);
            say(log, "   → 补注册：" + msg);
            File pkg = new File(profileDir, "package.json");
            try {
                JSONObject o = new JSONObject(Env.readFileText(pkg));
                JSONObject dsh = o.optJSONObject("dsh");
                JSONObject prof = dsh == null ? null : dsh.optJSONObject("profile");
                JSONArray arr = prof == null ? null : prof.optJSONArray("bundles");
                Set<String> bundles = new HashSet<>();
                for (int i = 0; arr != null && i < arr.length(); i++) bundles.add(arr.optString(i));
                boolean all = true;
                for (String[] spec : Env.bundledPlugins()) {
                    if (disabled.contains(spec[1])) continue;
                    if (!bundles.contains(spec[1])) all = false;
                }
                reg.ok = all;
                reg.fixed = all;
                if (all) reg.detail = "已把缺的条目补回去（别人的插件一个没动）";
            } catch (Throwable t) {
                reg.ok = false;
                reg.detail = "补注册后仍不合法：" + t;
            }
        }
        r.checks.add(reg);
        if (reg.fixed) r.fixed++;
        if (!reg.ok) r.failed++;

        // ③ 工作区钩子：AGENTS.md
        Check wsAgents = new Check("工作区钩子 AGENTS.md");
        File wa = Env.workspaceAgents();
        wsAgents.ok = Env.hasAgentsHook(wa, true);
        wsAgents.detail = wsAgents.ok ? "在（" + kb(wa) + "）" : (wa.exists() ? "在，但我们的那段没了" : "文件不在了");
        if (!wsAgents.ok && repair) {
            Env.writeWorkspaceAgents(c);
            wsAgents.ok = Env.hasAgentsHook(wa, true);
            wsAgents.fixed = wsAgents.ok;
            if (wsAgents.ok) wsAgents.detail = "已补回（块外内容没动）";
        }
        r.checks.add(wsAgents);
        if (wsAgents.fixed) r.fixed++;
        if (!wsAgents.ok) r.failed++;

        // ④ 全局钩子：~/.dsh/AGENTS.md
        Check glAgents = new Check("全局钩子 ~/.dsh/AGENTS.md");
        File ga = Env.globalAgents(base);
        glAgents.ok = Env.hasAgentsHook(ga, true);
        glAgents.detail = glAgents.ok ? "在（" + kb(ga) + "）" : "不在了";
        if (!glAgents.ok && repair) {
            Env.installPhoneTools(c, base);
            glAgents.ok = Env.hasAgentsHook(ga, true);
            glAgents.fixed = glAgents.ok;
            if (glAgents.ok) glAgents.detail = "已重写";
        }
        r.checks.add(glAgents);
        if (glAgents.fixed) r.fixed++;
        if (!glAgents.ok) r.failed++;

        // ⑤ 手机桥 CLI
        Check cli = new Check("手机桥 /usr/local/bin/phone");
        File phone = new File(rootfs, "usr/local/bin/phone");
        cli.ok = phone.isFile() && phone.length() > 0 && phone.canExecute();
        cli.detail = cli.ok ? "在且可执行" : (phone.exists() ? "在但不可执行/是空的" : "不在了");
        if (!cli.ok && repair) {
            Env.installPhoneTools(c, base);
            cli.ok = phone.isFile() && phone.length() > 0 && phone.canExecute();
            cli.fixed = cli.ok;
            if (cli.ok) cli.detail = "已重写并 chmod 755";
        }
        r.checks.add(cli);
        if (cli.fixed) r.fixed++;
        if (!cli.ok) r.failed++;

        // ⑥ 手机桥 token 挂载点（proot 绑定的目标目录，必须预先存在）
        Check td = new Check("手机桥挂载点 /run/dsh-phone");
        File tdFile = new File(rootfs, Env.PHONE_RUN_DIR.substring(1));
        td.ok = tdFile.isDirectory();
        td.detail = td.ok ? "在" : "不在了（proot 会报 can't sanitize binding）";
        if (!td.ok && repair) {
            //noinspection ResultOfMethodCallIgnored
            tdFile.mkdirs();
            td.ok = tdFile.isDirectory();
            td.fixed = td.ok;
            if (td.ok) td.detail = "已重建";
        }
        r.checks.add(td);
        if (td.fixed) r.fixed++;
        if (!td.ok) r.failed++;

        // ⑦ Surface 投影（App → AI 的那条只读探针）
        Check sf = new Check("Surface 投影 " + Env.SHARED_DIR);
        sf.ok = Surface.file().isFile() && Surface.file().length() > 0
                && Surface.mdFile().isFile();
        sf.detail = sf.ok ? "在（surface.json + surface.md）" : "少了（AI 看不到 App 侧状态）";
        if (!sf.ok && repair) {
            Surface.flush(c);
            sf.ok = Surface.file().isFile() && Surface.file().length() > 0
                    && Surface.mdFile().isFile();
            sf.fixed = sf.ok;
            if (sf.ok) sf.detail = "已重写";
        }
        r.checks.add(sf);
        if (sf.fixed) r.fixed++;
        if (!sf.ok) r.failed++;

        // ⑧ 虚拟屏 token
        Check vs = new Check("虚拟屏探针 /run/dsh-vsd/token");
        File vsTok = new File(rootfs, "run/dsh-vsd/token");
        vs.ok = vsTok.isFile() && vsTok.length() > 0;
        vs.detail = vs.ok ? "在" : "不在了（虚拟屏工具会全部失败）";
        if (!vs.ok && repair) {
            VScreen.writeContainerToken(c, base);
            vs.ok = vsTok.isFile() && vsTok.length() > 0;
            vs.fixed = vs.ok;
            if (vs.ok) vs.detail = "已重写";
        }
        r.checks.add(vs);
        if (vs.fixed) r.fixed++;
        if (!vs.ok) r.failed++;

        // ⑨ profile 配置能不能解析（起不来的头号原因）
        Check cfg = new Check("profile 配置");
        File pkgFile = new File(profileDir, "package.json");
        File patchFile = new File(profileDir, "cordis.patch.yml");
        String cfgWhy = null;
        if (!pkgFile.isFile()) cfgWhy = "package.json 不在了";
        else {
            try {
                new JSONObject(Env.readFileText(pkgFile));
            } catch (Throwable t) {
                cfgWhy = "package.json 解析失败";
            }
        }
        if (cfgWhy == null && !patchFile.isFile()) cfgWhy = "cordis.patch.yml 不在了";
        cfg.ok = cfgWhy == null;
        cfg.detail = cfg.ok ? "都能解析（" + kb(pkgFile) + " / " + kb(patchFile) + "）" : cfgWhy;
        if (!cfg.ok && repair) {
            int n = Healthy.restoreConfig(c, log);
            boolean nowOk;
            try {
                nowOk = pkgFile.isFile() && new JSONObject(Env.readFileText(pkgFile)) != null;
            } catch (Throwable t) {
                nowOk = false;
            }
            cfg.ok = nowOk;
            cfg.fixed = nowOk && n > 0;
            cfg.detail = nowOk
                    ? (n > 0 ? "已从健康快照恢复 " + n + " 个文件" : "已修好")
                    : "修不动 —— 快照也没有" + (n > 0 ? "" : "（这台机器还没成功启动过）");
        }
        r.checks.add(cfg);
        if (cfg.fixed) r.fixed++;
        if (!cfg.ok) r.failed++;

        // ⑩ 内核入口（文件层；缺入口但主包在时可本地重建，真坏再走深度修复）
        Check ke = new Check("内核入口");
        File kPkg = new File(Healthy.kernelTree(c), "dsh/package.json");
        File kBinJs = new File(Healthy.kernelTree(c), "dsh/lib/bin.js");
        File kBin = Env.IS_SU
                ? new File(rootfs, "bin/dsh")
                : new File(rootfs, "opt/" + Env.NODE_DIR + "/bin/dsh");
        String kWhy = null;
        if (KernelUpgrade.installInProgress(c)) {
            ke.ok = true;
            ke.detail = "正在安装内核（进行中，先不判）";
        } else {
            if (!kBin.isFile() && kBinJs.isFile() && repair) {
                try {
                    if (Env.IS_SU) SuRuntime.ensureRuntime(c, base);
                    else KernelUpgrade.ensureDshLauncher(c);
                    KernelUpgrade.repairExecBits(c);
                    ke.fixed = kBin.isFile();
                } catch (Throwable ignore) { }
            }
            if (!kBin.isFile()) kWhy = (Env.IS_SU ? "bin/dsh 包装脚本不在了" : "bin/dsh 不在了");
            else if (!kBinJs.isFile()) kWhy = "@deepseek-ai/dsh/lib/bin.js 不在了";
            else if (!kPkg.isFile()) kWhy = "@deepseek-ai/dsh/package.json 不在了";
            else {
                try {
                    new JSONObject(Env.readFileText(kPkg));
                    List<String> missPkgs = KernelUpgrade.missingNestedPackages(c);
                    if (!missPkgs.isEmpty()) {
                        kWhy = "缺 " + missPkgs.size() + " 个子包（" + missPkgs.get(0) + " 等）";
                    }
                } catch (Throwable t) {
                    kWhy = "@deepseek-ai/dsh/package.json 解析失败";
                }
            }
            ke.ok = kWhy == null;
            ke.detail = ke.ok
                    ? (ke.fixed ? "已重建入口脚本并校正权限" : "包、入口与原生子包都齐全")
                    : kWhy;
            ke.deepOnly = !ke.ok;
            if (!ke.ok) {
                ke.detail += Healthy.hasKernelBackup(c)
                        ? "；有内核快照，深度修复可原地换回（不联网）"
                        : "；点「深度修复」可用纯 Java 引擎原地重装";
                r.deepPending++;
            }
        }
        r.checks.add(ke);
        if (ke.fixed) r.fixed++;
        if (!ke.ok) r.failed++;

        // ⑪ 会话目录（只保证结构在，不碰内容）
        Check ses = new Check("会话目录");
        File sesDir = new File(rootfs, "root/.dsh/sessions");
        ses.ok = sesDir.isDirectory();
        ses.detail = ses.ok ? "在" : "不在了";
        if (!ses.ok && repair) {
            //noinspection ResultOfMethodCallIgnored
            sesDir.mkdirs();
            try { android.system.Os.chmod(sesDir.getAbsolutePath(), 0700); } catch (Throwable ignore) { }
            ses.ok = sesDir.isDirectory();
            ses.fixed = ses.ok;
            if (ses.ok) ses.detail = "已重建（里面的历史没动过）";
        }
        r.checks.add(ses);
        if (ses.fixed) r.fixed++;
        if (!ses.ok) r.failed++;

        // ⑫ 内核热修补（0.3.0-rc.1 dsh-system-prompt order 缺陷）
        Check hf = new Check("内核热修补（dsh-system-prompt）");
        boolean pendingHotfix = KernelUpgrade.hasPendingKernelHotfixes(c);
        hf.ok = !pendingHotfix;
        hf.detail = hf.ok ? "已应用（无已知会话损坏缺陷）" : "存在 0.3.0-rc.1 缺失 order 字段缺陷（会触发 system/message UNKNOWN）";
        if (!hf.ok && repair) {
            int patched = KernelUpgrade.applyKnownKernelHotfixes(c);
            hf.ok = !KernelUpgrade.hasPendingKernelHotfixes(c);
            hf.fixed = hf.ok && patched > 0;
            if (hf.ok) hf.detail = "已自动热修补 " + patched + " 个文件（appendRetirement/appendSection order 兜底）";
            else hf.detail = "热修补写入失败，请检查文件权限";
        }
        r.checks.add(hf);
        if (hf.fixed) r.fixed++;
        if (!hf.ok) r.failed++;

        // ⑬ 网络预加载与实时 DNS
        Check net = new Check("网络预加载与 DNS");
        File preload = new File(rootfs, "etc/su-preload.cjs");
        File resolv = NetworkEpochMonitor.resolvFile(base);
        net.ok = preload.isFile() && preload.length() > 0 && resolv.isFile() && resolv.length() > 0;
        net.detail = net.ok ? "su-preload.cjs 与 resolv.conf 就绪" : "预加载脚本或 DNS 配置缺失";
        if (!net.ok && repair) {
            Env.ensurePreload(c, base);
            NetworkEpochMonitor.syncDnsFromSystem(c, base);
            net.ok = preload.isFile() && preload.length() > 0 && resolv.isFile() && resolv.length() > 0;
            net.fixed = net.ok;
            if (net.ok) net.detail = "已同步最新 su-preload.cjs 与系统 DNS";
        }
        r.checks.add(net);
        if (net.fixed) r.fixed++;
        if (!net.ok) r.failed++;

        if (log != null) {
            for (String l : r.lines()) say(log, "  " + l);
        }
        return r;
    }

    private static String kb(File f) {
        try {
            if (!f.isFile()) return "0 B";
            long n = f.length();
            return n >= 1024 ? (n / 1024) + " KB" : n + " B";
        } catch (Throwable t) {
            return "?";
        }
    }

    private static void say(java.util.function.Consumer<String> log, String s) {
        if (log == null) return;
        try { log.accept(s); } catch (Throwable ignore) { }
    }
}
