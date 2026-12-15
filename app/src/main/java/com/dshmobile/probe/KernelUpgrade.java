package com.dshmobile.probe;

import android.content.Context;
import android.content.SharedPreferences;
import android.util.Log;

import java.io.BufferedReader;
import java.io.File;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URL;

/**
 * 容器里那份 DSH 内核的版本检测与一键升级。
 *
 * <h3>为什么要做这个</h3>
 * App 装容器时执行的是 {@code npm install -g @deepseek-ai/dsh}（不锁版本）。
 * 于是"装完那一版"就**永远停在那一版**了 —— 上游发新版，用户完全不知道，
 * 只能卸载重装。这里补上"检测到旧版本 → 提示一键升级"。
 *
 * <h3>版本从哪读</h3>
 * 直接读 rootfs 里的 package.json（{@code <base>/rootfs/opt/node-…/lib/node_modules/
 * @deepseek-ai/dsh/package.json}）—— **不用起容器**，几毫秒就有结果。
 * 起一次 proot 要几百毫秒到几秒，检测这种事不该那么贵。
 *
 * <h3>最新版从哪来</h3>
 * 查 npm registry 的 dist-tags：
 * {@code <registry>/-/package/@deepseek-ai%2Fdsh/dist-tags}
 * 这个端点只回三个标签（latest / next / alpha），比拉整包文档小得多。
 *
 * <p>registry **按地区选**（见 {@link Region}）：大陆用 npmmirror，
 * 海外用 npmjs.org。写死官方源会让大陆用户"检测新版本"这一步就卡住 ——
 * 而它恰恰是升级流程的第一步。
 */
public final class KernelUpgrade {

    private static final String TAG = "DSH_UPGRADE";
    /** 内核 npm 包名（MainActivity 首次装机也要用，所以是 public）。 */
    public static final String PKG = "@deepseek-ai/dsh";
    private static final String TAGS_PATH = "/-/package/@deepseek-ai%2Fdsh/dist-tags";

    /*
     * ── 版本锁已删除（2026-11-05，用户要求「别忘记删干净版本锁先」）────────────────
     *
     * 历史：0.4.9.14 起 App 里钉死了一个 {@code TARGET_VERSION = "0.2.1-rc.3"}，
     * 新装机装它、启动时比对它、升级页默认目标也是它。锁死是为了"排查问题时代号能对上"，
     * 代价却很大：
     *
     *   ① 上游发新版，App 永远不会自己跟上去，只能靠用户手动改源码；
     *   ② 任何"版本 ≠ 锁"的机器都被当成"需要修"，于是启动/修复路径反复去跑 npm，
     *      而这台机器上 npm 解包必 SIGBUS、proot 的 rm 又会 ENOSYS ——
     *      一次"对齐版本"就把内核树删成半截（2026-10-31 真机事故）。
     *
     * 现在改为**不锁版本**：
     *   · 判"内核好不好"只看**能不能跑**（{@link #probeKernel}，真跑一次 dsh --version），
     *     不再看版本号等于几；
     *   · 升级 / 重装都装 npm 上的最新（不带版本号时由 registry 决定），
     *     要装指定版本时由调用方显式传进来（升级页下拉框、PhoneBridge 的 op=kernel）；
     *   · 离线内核包 / 健康快照里的树**是什么版本就装什么版本**，不再做版本比对。
     *
     * 于是"换内核"变成纯粹的搬运，不需要再改源码里的常量。
     */

    /** 现在装的内核能不能跑（与版本号无关，null = 能跑）。 */
    public static boolean healthy(Context c) {
        return probeKernel(c, null) == null;
    }

    /** dist-tags 地址（按地区选源）。 */
    private static String tagsUrl(Context c) {
        return Region.npmRegistries(c)[0] + TAGS_PATH;
    }

    private static final String KEY_CACHE_TAGS = "npm_tags_json";
    private static final String KEY_CACHE_AT = "npm_tags_at";
    private static final long CACHE_MS = 6 * 60 * 60 * 1000L;   // 6 小时

    private KernelUpgrade() { }

    // ── 已安装版本 ──────────────────────────────────────────

    /** 容器里 dsh 的安装路径（宿主机视角，直接读文件即可）。 */
    private static File installedPkgJson(Context c) {
        return new File(Env.base(c), "rootfs/opt/" + Env.NODE_DIR
                + "/lib/node_modules/@deepseek-ai/dsh/package.json");
    }

    /** 当前装的版本；读不到返回 null。 */
    public static String installedVersion(Context c) {
        try {
            File f = installedPkgJson(c);
            if (!f.exists()) return null;
            BufferedReader br = new BufferedReader(
                    new InputStreamReader(new java.io.FileInputStream(f), "UTF-8"));
            try {
                String line;
                while ((line = br.readLine()) != null) {
                    int i = line.indexOf("\"version\"");
                    if (i < 0) continue;
                    int a = line.indexOf('"', line.indexOf(':', i));
                    int b = line.indexOf('"', a + 1);
                    if (a > 0 && b > a) return line.substring(a + 1, b).trim();
                }
            } finally {
                br.close();
            }
        } catch (Throwable t) {
            Log.w(TAG, "读已安装版本失败", t);
        }
        return null;
    }

    // ── 最新版本 ────────────────────────────────────────────

    /** npm 的三个标签：latest / next / alpha。 */
    public static final class Tags {
        public String latest;
        public String next;
        public String alpha;

        /**
         * "最新" = latest 与 next 里更新的那个。
         *
         * <p>⚠️ **2026-11-25 起不再把 alpha 算进来**：0.4.10 把基线抬到
         * {@code 0.2.3-alpha.2}，结果真机上 Web 打不开（3080 返回 4xx/5xx）、
         * 启动还被内核重装拖慢 —— alpha 与随包插件（dsh-phone / vscreen / tts…）
         * 的兼容性没人验证过，不该自动装上用户的手机。
         * 现在只跟 latest / next；想试 alpha 由用户自己在「内核升级」里指定版本。
         */
        public String newest() {
            String best = latest;
            if (next != null && (best == null || compare(next, best) > 0)) best = next;
            return best;
        }
    }

    /** 查 dist-tags；带 6 小时缓存。失败返回 null。 */
    public static Tags fetchTags(Context c, boolean force) {
        SharedPreferences sp = c.getSharedPreferences(DshService.PREFS, Context.MODE_PRIVATE);
        long at = sp.getLong(KEY_CACHE_AT, 0L);
        if (!force && System.currentTimeMillis() - at < CACHE_MS) {
            Tags t = parse(sp.getString(KEY_CACHE_TAGS, null));
            if (t != null) return t;
        }
        /*
         * 主源按地区选，失败再试另一个源。
         *
         * 为什么要试第二个：镜像偶发不同步时，主源会直接回 404/超时，
         * 而"查不到新版本"在界面上和"已经是最新版"长得一模一样 ——
         * 用户会以为没有更新可用。换一个源的成本只有一次 HTTP 请求。
         */
        String[] regs = Region.npmRegistries(c);
        for (int i = 0; i < regs.length; i++) {
            try {
                HttpURLConnection conn =
                        (HttpURLConnection) new URL(regs[i] + TAGS_PATH).openConnection();
                conn.setConnectTimeout(8000);
                conn.setReadTimeout(8000);
                conn.setRequestProperty("accept", "application/json");
                int code = conn.getResponseCode();
                if (code != 200) {
                    Log.w(TAG, "registry 返回 " + code + "（源 " + regs[i] + "）");
                    continue;
                }
                StringBuilder sb = new StringBuilder();
                BufferedReader br = new BufferedReader(
                        new InputStreamReader(conn.getInputStream(), "UTF-8"));
                try {
                    String line;
                    while ((line = br.readLine()) != null) sb.append(line);
                } finally {
                    br.close();
                }
                String body = sb.toString();
                sp.edit().putString(KEY_CACHE_TAGS, body)
                  .putLong(KEY_CACHE_AT, System.currentTimeMillis()).apply();
                return parse(body);
            } catch (Throwable t) {
                Log.w(TAG, "查 npm 版本失败（源 " + regs[i] + "）", t);
            }
        }
        // 两个源都不通：退回旧缓存（有就用，没有就是"查不到"）
        return parse(sp.getString(KEY_CACHE_TAGS, null));
    }

    private static Tags parse(String json) {
        if (json == null) return null;
        try {
            org.json.JSONObject o = new org.json.JSONObject(json);
            Tags t = new Tags();
            t.latest = o.optString("latest", null);
            t.next = o.optString("next", null);
            t.alpha = o.optString("alpha", null);
            return (t.latest == null && t.next == null) ? null : t;
        } catch (Throwable t) {
            return null;
        }
    }

    /**
     * 有没有比现在更新的版本；返回目标版本号，没有则 null。
     *
     * <p>2026-11-05 起**按谁更新算**（版本锁已删）：只提示"官方出了比你现在新的"，
     * 不再把"不是某个指定版本"当成待修问题。装的是 rc.5、官方 latest 也是 rc.5 → 不提示；
     * 装的是 rc.3、latest 已经 rc.5 → 提示可升到 rc.5。
     */
    public static String availableUpdate(Context c) {
        if (NodeMigrate.pending(c)) return null;        // Node 还没迁到新版：先别提示升内核（新内核要求 Node >= 24.22.3）
        String cur = installedVersion(c);
        Tags t = fetchTags(c, false);
        if (t == null) return null;
        String newest = t.newest();
        if (newest == null) return null;
        if (compare(newest, BUNDLED_VERSION) < 0) newest = BUNDLED_VERSION;   // 镜像没同步到 alpha 标签时也不低于基线
        if (cur == null) return newest;                  // 没装内核 → 就装最新的
        return compare(newest, cur) > 0 ? newest : null;
    }

    /**
     * 比版本号大小。
     *
     * <p>规则够用就行：先按 {@code .} 分段比数字，某一段相同再比后一段。
     * **带预发布后缀的（如 {@code 0.2.0-rc.2}）按"更小"处理** ——
     * 这是 semver 的规矩，否则 {@code 0.2.0-rc.2} 会被判成大于 {@code 0.2.0}。
     * 两个都带后缀时，按后缀里的序号比。
     */
    static int compare(String a, String b) {
        if (a == null || b == null) return 0;
        String[] pa = a.split("-", 2), pb = b.split("-", 2);
        String[] na = pa[0].split("\\."), nb = pb[0].split("\\.");
        for (int i = 0; i < Math.max(na.length, nb.length); i++) {
            int x = i < na.length ? num(na[i]) : 0;
            int y = i < nb.length ? num(nb[i]) : 0;
            if (x != y) return x > y ? 1 : -1;
        }
        boolean ra = pa.length > 1, rb = pb.length > 1;
        if (ra != rb) return ra ? -1 : 1;          // 带后缀的算小
        if (!ra) return 0;
        String[] sa = pa[1].split("\\."), sb = pb[1].split("\\.");
        for (int i = 0; i < Math.max(sa.length, sb.length); i++) {
            String x = i < sa.length ? sa[i] : "";
            String y = i < sb.length ? sb[i] : "";
            int nx = num(x), ny = num(y);
            if (nx != ny) return nx > ny ? 1 : -1;  // 数字段比数字
            int cmp = x.compareTo(y);               // 字母段比字母（rc > alpha）
            if (cmp != 0) return cmp > 0 ? 1 : -1;
        }
        return 0;
    }

    private static int num(String s) {
        try { return Integer.parseInt(s.trim()); } catch (Throwable t) { return -1; }
    }

    // ── 升级 ────────────────────────────────────────────────

    public interface Progress {
        /** 一行输出（可能来自 npm，也可能是我们自己打的状态）。 */
        void onLine(String line);
    }

    /**
     * 随包内核的版本（与 {@code /sdcard/.dsh-phone/kernel.tgz} 是同一份）。
     *
     * <p>**不是版本锁**：只作为"最低基线"用 —— 容器里的内核比它旧才离线重装一次；
     * 用户自己装得比它新就一概不动（见 {@link #bundledNewer}）。
     *
     * <p>为什么需要它（2026-11-05 线上事故）：去掉版本锁之后，修内核走的是
     * 容器里 {@code npm install -g @deepseek-ai/dsh}（不指定版本），而 registry 的
     * latest 当时是 **0.2.1-rc.5** —— 比随包的 0.2.2-rc.1 还旧，于是：
     *   · 界面退回 0.2.1 的老外壳（侧栏变成常驻图标列、设置页挤成两栏叠在一起）；
     *   · 还白等了 2~15 分钟 npm。
     * 现在：比基线旧就直接用随包内核离线覆盖（几十秒、不联网）。
     *
     * <p><b>0.2.2-rc.1 → 0.2.2-rc.5（2026-11-22 用户报障）</b>：rc.1 的
     * <b>设置写盘整条路是坏的</b> —— 任何要落进 {@code cordis.patch.yml} 的修改
     * （新增自定义模型提供商、模型目录编辑、欢迎页确认…）都会抛
     * <pre>
     *   dsh: profile reload requires the root Include entry
     * </pre>
     * 于是设置页看着能点、点完什么也没保存，模型选择器里永远是"暂无可用模型"，
     * 用户描述就是「添加了自定义模型也选不到」。同一份配置在 rc.5 上写盘正常、
     * 模型立刻出现在选择器里（本地 0.2.2-rc.1 / 0.2.2-rc.5 双版本实测）。
     * 所以基线抬到 rc.5 —— 装了 rc.1 的机器会在后台被换掉。
     *
     * <p><b>0.2.3-alpha.2 → 退回 0.2.2-rc.5（2026-11-25 用户报障后）</b>：
     * 0.4.10 把基线抬到 alpha.2，真机上立刻出问题 ——
     * <ul>
     *   <li>Web 打不开：{@code 127.0.0.1:3080} 回 4xx/5xx（ERR_HTTP_RESPONSE_CODE_FAILURE）；</li>
     *   <li>启动变慢：为了上 alpha 必须先搬 Node（58 MB 下载 + 几万个文件），
     *       叠上内核重装，开屏要等很久。</li>
     * </ul>
     * 结论：alpha 不进自动升级链。基线退回 **rc.5**（已由大量用户日常验证），
     * {@link Tags#newest} 也不再返回 alpha；用户要试 alpha 请自己在「内核升级」里指定。
     * 已经被升到 alpha 的机器由 {@code MainActivity} 的页面失败自愈按基线重装回来。
     */
    public static final String BUNDLED_VERSION = "0.3.0-rc.2";

    /** 容器里的 dsh 启动器（npm 的 bin 软链；离线包只带 node_modules，不会自动生成）。 */
    public static File dshBinFile(Context c) {
        return new File(Env.base(c), "rootfs/opt/" + Env.NODE_DIR + "/bin/dsh");
    }

    /** 容器里已安装的内核是否**比随包的旧**（旧的才值得离线重装一次）。 */
    public static boolean bundledNewer(Context c) {
        String cur = installedVersion(c);
        if (NodeMigrate.pending(c)) return false;   // Node 还没迁完：新内核要求新 Node，别在老 Node 上装
        if (cur == null) return false;          // 压根没装 → 交给正常的安装流程，别在这儿抢
        try {
            return compare(BUNDLED_VERSION, cur) > 0;
        } catch (Throwable t) {
            return false;
        }
    }

    /**
     * 补上 dsh 启动器。
     *
     * <p>离线包的 tgz 里只有 {@code node_modules/*}（见 {@link #installFromTgz}），
     * 而 npm 安装时由 npm 自己生成的 {@code bin/dsh} 软链**不在包里**。
     * 少了它，下一轮自检的 {@code dshBin.exists()} 就是 false →
     * 又会走"npm install（2~15 分钟）"那条老路 —— 这就是用户反复遇到的
     * "初始化一直结束不了"。这里直接写一个三行的 sh 启动器补上。
     *
     * @return true = 启动器可用
     */
    public static boolean ensureDshLauncher(Context c) {
        try {
            File bin = dshBinFile(c);
            if (bin.exists() && bin.length() > 0) return true;
            File nm = new File(Env.base(c), "rootfs/opt/" + Env.NODE_DIR + "/lib/node_modules/@deepseek-ai/dsh/lib/bin.js");
            if (!nm.isFile()) return false;
            File dir = bin.getParentFile();
            if (dir != null && !dir.isDirectory() && !dir.mkdirs()) return false;
            String sh = "#!/bin/sh\nexec /opt/" + Env.NODE_DIR + "/bin/node "
                    + "/opt/" + Env.NODE_DIR + "/lib/node_modules/@deepseek-ai/dsh/lib/bin.js \"$@\"\n";
            java.io.FileOutputStream os = new java.io.FileOutputStream(bin);
            try {
                os.write(sh.getBytes("UTF-8"));
            } finally {
                os.close();
            }
            //noinspection ResultOfMethodCallIgnored
            bin.setExecutable(true, false);
            Log.i(TAG, "已补上 dsh 启动器: " + bin.getAbsolutePath());
            return true;
        } catch (Throwable t) {
            Log.w(TAG, "补 dsh 启动器失败", t);
            return false;
        }
    }

    /**
     * 一键升级 / 安装内核。
     *
     * <p>2026-11-06 用户反馈「升级后内核异常」，现场是这样的：
     * {@code package.json} 写着 0.2.2-rc.1、入口文件也都还在，可 dsh 一起来就崩在
     * <pre>
     *   node:internal/modules/esm/resolve:205
     *   const resolvedOption = FSLegacyMainResolve(pkgPath, packageConfig.main, baseStringified);
     * </pre>
     * 也就是「版本号对、树是半截」。旧实现认不出来：它只核对 npm 退出码和
     * package.json 上的版本号，两个都对就报成功，用户拿到的却是一棵 import 不进任何子包的树。
     *
     * <p>现在整个方法直接委托 {@link #repairKernel}：旧树先原子挪开
     * （{@code @deepseek-ai.prev}，同盘 rename，毫秒级），装完验「子包齐不齐」
     * 再真跑一次 {@code dsh --version}，任何一步不过就删掉新树、把旧的换回来。
     * 升级失败的最坏结果是「还是原来那版能用」，不会停在起不来的半截状态。
     *
     * @return null 表示成功，否则是失败原因
     */
    public static String upgrade(Context c, final String version, final Progress cb) {
        if (NodeMigrate.pending(c)
                && (version == null || version.isEmpty() || compare(version, BUNDLED_VERSION) >= 0)) {
            return "容器里的 Node 还没迁到 " + NodeInfo.NODE_VERSION + "（后台迁移中，或迁移未成功），内核 "
                    + ((version == null || version.isEmpty()) ? "最新版" : version)
                    + " 要求新 Node，暂时不能升；可以先选更旧的版本";
        }
        return repairKernel(c, version, cb);
    }

    // ── 离线内核包（0.4.9.20 新增）────────────────────────────

    /**
     * 离线内核包的位置：{@code /sdcard/.dsh-phone/kernel.tgz}。
     *
     * <p>为什么放在共享存储：容器坏了的时候，App 仍然读得到它；
     * 而且用户/维护者可以用 adb 直接替换，不用重装 APK。
     */
    public static File offlinePkg() {
        return new File(Env.SHARED_DIR + "/kernel.tgz");
    }

    /**
     * 离线内核包里装的是**哪一版**内核；读不出来返回 {@code null}。
     *
     * <p>为什么要问（2026-11-22）：{@code kernel.tgz} 是"从当前这棵能跑的树打包"，
     * 所以它可能是任意的旧版本。以前启动路径只认「容器内核比随包旧」就解它 ——
     * 一旦随包基线抬到 rc.5，而用户 SD 上那份 tgz 是 rc.1 打的，
     * 每次开机都会把 rc.1 又覆盖回来（设置保存坏掉的那版），永远好不了。
     * 现在解包前先读包里的版本号，比基线旧就不动它。
     *
     * <p>实现：只顺着 tar 头走，读到 {@code @deepseek-ai/dsh/package.json} 就停，
     * 不落盘、不解压整包（几十毫秒）。
     */
    public static String offlinePkgVersion() {
        File tgz = offlinePkg();
        if (!tgz.isFile() || tgz.length() <= 1024 * 1024) return null;
        try (java.io.InputStream raw = new java.io.FileInputStream(tgz);
             java.util.zip.GZIPInputStream gz = new java.util.zip.GZIPInputStream(raw, 1 << 16);
             org.apache.commons.compress.archivers.tar.TarArchiveInputStream tin =
                     new org.apache.commons.compress.archivers.tar.TarArchiveInputStream(gz)) {
            org.apache.commons.compress.archivers.tar.TarArchiveEntry e;
            while ((e = tin.getNextEntry()) != null) {
                String name = e.getName() == null ? "" : e.getName();
                if (!name.endsWith("@deepseek-ai/dsh/package.json")) continue;
                byte[] buf = new byte[8192];
                int n = 0, r;
                while (n < buf.length && (r = tin.read(buf, n, buf.length - n)) > 0) n += r;
                String json = new String(buf, 0, n, "UTF-8");
                java.util.regex.Matcher m =
                        java.util.regex.Pattern.compile("\"version\"\\s*:\\s*\"([^\"]+)\"").matcher(json);
                return m.find() ? m.group(1) : null;
            }
        } catch (Throwable t) {
            android.util.Log.w("DshKernel", "读离线包版本失败", t);
        }
        return null;
    }

    /**
     * 这份离线包能不能在启动时当"随包基线"解出来（不联网的那条路）。
     *
     * <p>判据（2026-11-25 收紧）：包在、**且包里的内核版本正好等于基线**。
     * 以前是"读不出就当新鲜"+"比基线新也行"，结果是启动路径反复解一个
     * 版本不对的 tgz —— 真机上表现为开屏卡在「已解压 30000 个文件…」，
     * 而且解出来的内核还会被后台 npm 再换一遍（两套版本互相覆盖）。
     * 现在只认与基线完全一致的那份；版本读不出来、或版本对不上，
     * 一律不在启动路径解包（升级交给用户主动点「内核升级」）。
     */
    public static boolean offlinePkgFresh() {
        if (!hasOfflinePkg()) return false;
        String ver = offlinePkgVersion();
        if (ver == null) return false;
        try {
            return compare(ver, BUNDLED_VERSION) == 0;
        } catch (Throwable t) {
            return false;
        }
    }

    /**
     * 用**现在这棵能跑的内核**打包一份离线包，给"以后坏了"留条腿。
     *
     * <h3>为什么要有它（2026-11-09 用户报告问题 3）</h3>
     * 内核坏掉时唯一的离线路是 {@code /sdcard/.dsh-phone/kernel.tgz}，
     * 而用户报告里写得很清楚：**这个文件从来不存在** —— 它一直是维护者手动放进去的。
     * 往 APK 里塞 150 MB 不现实，那就让 App 在自己状态还好的时候自己留一份：
     * 解包走纯 Java（{@link #installFromTgz}），不联网、不跑 npm。
     *
     * <p>只在新内核第一次跑通后做一次（记住版本），之后不再重复占空间。
     *
     * @return 一行结果
     */
    public static String makeOfflinePkg(Context c, Progress cb) {
        File nm = new File(Env.base(c), "rootfs/opt/" + Env.NODE_DIR + "/lib/node_modules");
        if (!nm.isDirectory()) return "内核目录不存在，跳过留底";
        String ver = String.valueOf(installedVersion(c));
        File out = offlinePkg();
        try {
            android.content.SharedPreferences sp =
                    c.getSharedPreferences(DshService.PREFS, Context.MODE_PRIVATE);
            if (out.isFile() && out.length() > 20L * 1024 * 1024
                    && ver.equals(sp.getString(KEY_OFFLINE_VER, ""))) {
                return "离线包已是最新（" + ver + "），跳过";
            }
            File dir = out.getParentFile();
            if (dir != null && !dir.isDirectory()) //noinspection ResultOfMethodCallIgnored
                dir.mkdirs();
            long free = dir == null ? 0 : dir.getUsableSpace();
            if (free < 600L * 1024 * 1024) {
                return "空间不够（剩 " + (free / 1024 / 1024) + " MB），这次不留底";
            }
            say(cb, "给内核留底（" + ver + "）→ " + out.getAbsolutePath());
            File tmp = new File(out.getAbsolutePath() + ".tmp");
            long t0 = System.currentTimeMillis();
            int files = 0;
            try (java.io.OutputStream raw = new java.io.FileOutputStream(tmp);
                 java.util.zip.GZIPOutputStream gz = new java.util.zip.GZIPOutputStream(raw, 1 << 16);
                 org.apache.commons.compress.archivers.tar.TarArchiveOutputStream to =
                         new org.apache.commons.compress.archivers.tar.TarArchiveOutputStream(gz)) {
                to.setLongFileMode(org.apache.commons.compress.archivers.tar.TarArchiveOutputStream.LONGFILE_POSIX);
                appendTree(to, nm, "node_modules", cb, filesHolder);
                files = filesHolder[0];
            }
            //noinspection ResultOfMethodCallIgnored
            out.delete();
            if (!tmp.renameTo(out)) return "改名失败（" + tmp.getAbsolutePath() + "）";
            sp.edit().putString(KEY_OFFLINE_VER, ver).apply();
            return "离线包已留底：" + (out.length() / 1024 / 1024) + " MB / " + files
                    + " 个文件，用时 " + ((System.currentTimeMillis() - t0) / 1000) + "s";
        } catch (Throwable t) {
            Log.w(TAG, "留底离线内核包失败", t);
            try { new File(out.getAbsolutePath() + ".tmp").delete(); } catch (Throwable ignore) { }
            return "留底失败：" + t;
        }
    }

    private static final String KEY_OFFLINE_VER = "offline_pkg_ver";
    private static final int[] filesHolder = new int[1];

    /** 递归把一棵树写进 tar（名字前缀 relPrefix，例如 node_modules）。 */
    private static void appendTree(org.apache.commons.compress.archivers.tar.TarArchiveOutputStream to,
                                   File dir, String relPrefix, Progress cb, int[] counter) throws Exception {
        File[] kids = dir.listFiles();
        if (kids == null) return;
        byte[] buf = new byte[1 << 16];
        for (File f : kids) {
            String rel = relPrefix + "/" + f.getName();
            String abs = f.getAbsolutePath();
            boolean isLink = false;
            String target = null;
            try {
                target = android.system.Os.readlink(abs);
                isLink = target != null;
            } catch (Throwable ignore) { }
            org.apache.commons.compress.archivers.tar.TarArchiveEntry e;
            if (isLink) {
                e = new org.apache.commons.compress.archivers.tar.TarArchiveEntry(
                        rel, org.apache.commons.compress.archivers.tar.TarConstants.LF_SYMLINK);
                e.setLinkName(target);
                to.putArchiveEntry(e);
                to.closeArchiveEntry();
                continue;
            }
            if (f.isDirectory()) {
                e = new org.apache.commons.compress.archivers.tar.TarArchiveEntry(rel + "/");
                e.setMode(0755);
                to.putArchiveEntry(e);
                to.closeArchiveEntry();
                appendTree(to, f, rel, cb, counter);
                continue;
            }
            if (!f.isFile()) continue;
            e = new org.apache.commons.compress.archivers.tar.TarArchiveEntry(rel);
            e.setSize(f.length());
            e.setMode(f.canExecute() ? 0755 : 0644);
            to.putArchiveEntry(e);
            try (java.io.FileInputStream in = new java.io.FileInputStream(f)) {
                int n;
                while ((n = in.read(buf)) > 0) to.write(buf, 0, n);
            }
            to.closeArchiveEntry();
            counter[0]++;
            if (counter[0] % 5000 == 0) say(cb, "已打包 " + counter[0] + " 个文件…");
        }
    }

    /**
     * "正在装内核"标记文件。
     *
     * <h3>为什么必须有（2026-11-10 用户报告：npm 还在跑，巡检就报「bin/dsh 不在了」）</h3>
     * 首次安装要在容器里跑 npm 5~15 分钟，而 npm 只有在**最后一步**才建 bin/dsh。
     * 这段时间里钩子巡检、启动前对齐、崩溃自愈都会认为"内核坏了"，
     * 于是各自动手修 —— 一边删树一边 npm 在写，越修越坏（用户看到的就是
     * "npn 下载中途被打断、bin/dsh 消失、4 个插件目录也不见"）。
     * 现在安装开始时写这个标记，所有"要不要修内核"的判断都先看它：装的时候一律不动。
     */
    public static File installMark(Context c) {
        return new File(c.getFilesDir(), "kernel-installing");
    }

    public static void beginInstall(Context c) {
        try {
            File f = installMark(c);
            //noinspection ResultOfMethodCallIgnored
            f.createNewFile();
        } catch (Throwable ignore) { }
    }

    public static void endInstall(Context c) {
        try {
            //noinspection ResultOfMethodCallIgnored
            installMark(c).delete();
        } catch (Throwable ignore) { }
    }

    /** 安装中（含刚被杀掉还没到 30 分钟的残局）。 */
    public static boolean installInProgress(Context c) {
        try {
            File f = installMark(c);
            if (!f.isFile()) return false;
            // 超过 30 分钟还留着 = 上一次被杀了没来得及清，不算"正在装"
            return System.currentTimeMillis() - f.lastModified() < 30L * 60_000L;
        } catch (Throwable t) {
            return false;
        }
    }

    /** 有没有可用的离线内核包（>1MB 才算，避免半截文件）。 */
    public static boolean hasOfflinePkg() {
        try {
            File f = offlinePkg();
            return f.isFile() && f.length() > 1024 * 1024;
        } catch (Throwable t) {
            return false;
        }
    }
    /**
     * 用离线内核包重建整棵内核树 —— **不联网、不跑 npm、不进 proot**。
     *
     * <h3>为什么这是 0.4.9.20 的核心</h3>
     * 这台机器上「内核坏了」以前无解，因为唯一的修法是在容器里跑
     * {@code npm install -g}，而它会：
     * <pre>
     *   ① 解包阶段 SIGBUS（Bus error）；
     *   ② 先 rm -rf 旧树，rm 又因为 proot 的 ENOSYS 半途失败
     *      → 内核被删一半，App 彻底起不来（2026-10-31 真机事故）。
     * </pre>
     * 这个方法的每一步都是 App 自己的 Java 文件操作：读 tgz、写文件、建符号链接。
     * 没有 npm、没有网络、没有 proot 的 ptrace —— 也就没有那两种失败模式。
     *
     * <h3>包的结构</h3>
     * {@code tar -czf kernel.tgz -C <某个空目录> node_modules}，
     * 里面是 npm 全局安装后的 {@code node_modules/*}（含 {@code @deepseek-ai/*}
     * 与所有第三方依赖）。解压时剥掉开头的 {@code node_modules/}，
     * 直接落到容器里的 {@code lib/node_modules/} 下。
     *
     * @return null = 成功；否则是一句原因
     */
    public static String installFromTgz(Context c, File tgz, Progress cb) {
        File nm = new File(Env.base(c), "rootfs/opt/" + Env.NODE_DIR + "/lib/node_modules");
        if (!nm.isDirectory()) return "容器的 node_modules 目录不存在（容器还没装好）";
        if (tgz == null || !tgz.isFile()) return "内核包不存在";
        long t0 = System.currentTimeMillis();
        File live = new File(nm, "@deepseek-ai");
        File debris = new File(nm, "@deepseek-ai.broken");
        try {
            if (live.exists()) {
                say(cb, "把旧内核挪到 " + debris.getName() + "（不删，留着回退）…");
                Env.deleteRecursively(debris);
                if (!live.renameTo(debris)) {
                    // 有些 ROM 上目录 rename 会失败；旧树本来就是坏的，直接删
                    say(cb, "rename 失败，改为删除旧内核树…");
                    Env.deleteRecursively(live);
                    debris = null;
                }
            }
        } catch (Throwable t) {
            return "无法挪开旧内核：" + t;
        }

        String basePath;
        try {
            basePath = nm.getCanonicalPath();
        } catch (Throwable t) {
            return "路径解析失败：" + t;
        }
        int files = 0, links = 0, skipped = 0, lastReport = 0;
        try (java.io.InputStream raw = new java.io.FileInputStream(tgz);
             java.util.zip.GZIPInputStream gz = new java.util.zip.GZIPInputStream(raw, 1 << 16);
             org.apache.commons.compress.archivers.tar.TarArchiveInputStream tin =
                     new org.apache.commons.compress.archivers.tar.TarArchiveInputStream(gz)) {
            org.apache.commons.compress.archivers.tar.TarArchiveEntry e;
            byte[] buf = new byte[1 << 16];
            while ((e = tin.getNextEntry()) != null) {
                String name = e.getName();
                while (name.startsWith("./")) name = name.substring(2);
                if (name.startsWith("node_modules/")) {
                    name = name.substring("node_modules/".length());
                } else if (name.startsWith("node_modules")) {
                    continue;                       // 就是那个外层目录本身
                }
                if (name.isEmpty()) continue;
                File out = new File(nm, name);
                try {
                    if (!out.getCanonicalPath().startsWith(basePath)) continue;   // 防目录穿越
                } catch (Throwable ignore) {
                    continue;
                }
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
                        android.system.Os.symlink(e.getLinkName(), out.getAbsolutePath());
                        links++;
                    } catch (Throwable ignore) {
                        skipped++;                   // 链不出来就跳过：多半只是 .bin 快捷方式
                    }
                    continue;
                }
                if (!e.isFile()) continue;
                try (java.io.OutputStream os = new java.io.FileOutputStream(out)) {
                    int n;
                    while ((n = tin.read(buf)) > 0) os.write(buf, 0, n);
                }
                int mode = e.getMode() & 0777;
                if (mode != 0) {
                    try { android.system.Os.chmod(out.getAbsolutePath(), mode); } catch (Throwable ignore) { }
                }
                files++;
                if (files - lastReport >= 2000) {
                    lastReport = files;
                    say(cb, "已解压 " + files + " 个文件…（" + ((System.currentTimeMillis() - t0) / 1000) + "s）");
                }
            }
        } catch (Throwable t) {
            Log.w(TAG, "解压离线内核包失败", t);
            return "解压失败：" + t;
        }
        String msg = "解压完成：" + files + " 个文件、" + links + " 个链接"
                + (skipped > 0 ? "、" + skipped + " 个链接跳过" : "")
                + "，用时 " + ((System.currentTimeMillis() - t0) / 1000) + "s";
        say(cb, msg);
        if (files < 1000) return "解压出来的文件太少（" + files + " 个），包可能不完整";
        ensureDshLauncher(c);
        repairExecBits(c);
        int patched = applyKnownKernelHotfixes(c);
        if (patched > 0) say(cb, "已自动应用内核热修补（dsh-system-prompt order 兼容补丁）");
        // 旧树确认新树能跑之后再清：这里先留着，由调用方在自检通过后删
        return null;
    }

    /** 自检通过后，把 {@code @deepseek-ai.broken} 那棵旧树删掉，回收空间。 */
    public static void dropBrokenTree(Context c) {
        try {
            File nm = new File(Env.base(c), "rootfs/opt/" + Env.NODE_DIR + "/lib/node_modules");
            Env.deleteRecursively(new File(nm, "@deepseek-ai.broken"));
        } catch (Throwable ignore) { }
    }

    /**
     * 内核**能不能真的跑起来**（null = 能）。
     *
     * <p>为什么光看 package.json 版本不够：2026-10-28 真机上出现过
     * {@code package.json 写着 rc.3、但 dsh 一启动就崩}：
     * <pre>
     *   Error: Invalid package config .../dsh/node_modules/@deepseek-ai/dsh-app-boot/package.json
     *   code: 'ERR_INVALID_PACKAGE_CONFIG'
     * </pre>
     * 那是上一次 npm 换版本时被打断留下的半截文件。版本号对、树是坏的，
     * 只有真跑一次 {@code dsh --version} 才看得见。
     */
    /**
     * 把容器里 dsh / node / npm 的**可执行位**补回来。
     *
     * <h3>为什么必须有这一步（2026-11-05 大量用户"初始化进不去"的真凶）</h3>
     * 用户日志里只有一行关键信息：
     * <pre>
     *   /bin/bash: line 1: /opt/node-*-linux-arm64/bin/dsh: Permission denied
     *   （当时的目录是 v22.23.2；现在是 {@link NodeInfo#NODE_DIR}）
     * </pre>
     * 内核文件**都在**（自检 11 项全过、快照能恢复 63042 个文件），只是权限位掉了：
     * Linux 上即便是 root，执行一个普通文件也要求它至少有**某一个**执行位。
     *
     * <p>权限位是怎么掉的：我们自己的"纯 Java 解包"（离线内核包 {@link #installFromTgz}
     * 和健康快照回滚 {@link Healthy#restoreKernel}）写文件走的是
     * {@code FileOutputStream} —— 新建文件默认 0644，**tar 里记的 0755 不会跟过来**。
     * 所以凡是用"离线/快照"重建过的机器，dsh 都会变成"在但跑不了"。
     * 更坑的是它看起来像"内核坏了"，于是又触发一轮重装（那一步在这台机器上还会
     * 因为 proot 的 {@code rm} 报 Function not implemented 而失败）—— 死循环。
     *
     * <p>修法：每次探测/启动前把这几个入口的 x 位补上，纯 Java、秒级、幂等。
     *
     * @return 实际改了几个
     */
    public static int repairExecBits(Context c) {
        int fixed = 0;
        try {
            String nodeDir = Env.base(c).getAbsolutePath() + "/rootfs/opt/" + Env.NODE_DIR;
            String[] bins = {
                    nodeDir + "/bin/node",
                    nodeDir + "/bin/dsh",
                    nodeDir + "/bin/npm",
                    nodeDir + "/bin/npx",
                    nodeDir + "/lib/node_modules/@deepseek-ai/dsh/lib/bin.js",
                    nodeDir + "/lib/node_modules/@vscode/ripgrep-linux-arm64/bin/rg",
                    nodeDir + "/lib/node_modules/node-pty/prebuilds/linux-arm64/spawn-helper",
                    nodeDir + "/lib/node_modules/@deepseek-ai/dsh/node_modules/node-pty/prebuilds/linux-arm64/spawn-helper",
            };
            for (String p : bins) {
                File f = new File(p);
                try {
                    if (!f.exists() || f.canExecute()) continue;
                    if (f.setExecutable(true, false)) fixed++;
                } catch (Throwable ignore) {
                }
            }
            if (Env.IS_SU) {
                File base = Env.base(c);
                File rf = SuRuntime.rootfs(base);
                File[] suBins = {
                        SuRuntime.ldSo(base),
                        SuRuntime.bashReal(base),
                        new File(rf, "bin/sh"),
                        new File(rf, "bin/env"),
                        new File(rf, "bin/bash"),
                        new File(rf, "bin/node"),
                        new File(rf, "bin/dsh"),
                        new File(rf, "bin/npm"),
                        new File(rf, "bin/npx"),
                        new File(rf, "bin/pnpm"),
                        new File(rf, "bin/pnpx"),
                        new File(rf, "bin/phone"),
                };
                for (File f : suBins) {
                    try {
                        if (!f.exists() || f.canExecute()) continue;
                        if (f.setExecutable(true, false)) fixed++;
                    } catch (Throwable ignore) {
                    }
                }
            }
            if (fixed > 0) Log.i(TAG, "repairExecBits: 修复 " + fixed + " 个入口的可执行位");
        } catch (Throwable t) {
            Log.w(TAG, "repairExecBits 失败", t);
        }
        return fixed;
    }

    /**
     * 判断 {@code dsh --version} 的输出是否为合法的内核版本号（不再硬编码 {@code 0.2.}）。
     * 兼容 {@code 0.2.2-rc.5}、{@code 0.3.0-rc.1}、{@code 1.0.0} 等任意语义化版本，同时过滤报错输出。
     */
    public static boolean isValidVersionOutput(String out) {
        return extractVersionFromOutput(out) != null;
    }

    /** 从 {@code dsh --version} 输出中提取合法语义化版本号；失败或包含致命错误时返回 null。 */
    public static String extractVersionFromOutput(String out) {
        if (out == null) return null;
        if (out.contains("ERR_INVALID_PACKAGE_CONFIG")
                || out.contains("ERR_MODULE_NOT_FOUND")
                || out.contains("Cannot find module")
                || out.contains("Cannot find package")
                || out.contains("Permission denied")
                || out.contains("Segmentation fault")
                || out.contains("Bus error")) {
            return null;
        }
        for (String raw : out.split("\n")) {
            String s = raw.trim();
            if (s.isEmpty() || s.startsWith("PROBE_EXIT=")) continue;
            if (s.startsWith("v") && s.length() > 1 && Character.isDigit(s.charAt(1))) {
                s = s.substring(1);
            }
            if (s.matches("\\d+\\.\\d+\\.\\d+(?:[-+][A-Za-z0-9._-]+)?")) {
                return s;
            }
        }
        return null;
    }

    /**
     * 定位已安装内核里的 {@code @deepseek-ai/dsh-system-prompt/lib/index.js}（顶层及嵌套路径）。
     */
    private static java.util.List<File> systemPromptEntryFiles(Context c) {
        java.util.List<File> list = new java.util.ArrayList<>(2);
        try {
            File rootNm = new File(Env.base(c), "rootfs/opt/" + Env.NODE_DIR + "/lib/node_modules");
            File a = new File(rootNm, "@deepseek-ai/dsh-system-prompt/lib/index.js");
            if (a.isFile()) list.add(a);
            File b = new File(rootNm, "@deepseek-ai/dsh/node_modules/@deepseek-ai/dsh-system-prompt/lib/index.js");
            if (b.isFile() && !b.equals(a)) list.add(b);
        } catch (Throwable ignore) { }
        return list;
    }

    /**
     * 针对 DSH 0.3.0-rc.1 {@code @deepseek-ai/dsh-system-prompt/lib/index.js} 的纯文本热修补：
     * <ul>
     *   <li>{@code appendRetirement()} 遗漏必填 {@code order} 字段，导致退役 section 时
     *       {@code system/message} 写入 {@code order: undefined} 并触发
     *       {@code carries non-JSON-serializable data (UNKNOWN)} 永久打坏会话；</li>
     *   <li>{@code appendSection()} 对 {@code section.order} 补齐数字兜底，防未知扩展传入非数字。</li>
     * </ul>
     *
     * @return 修补后的完整文本；若已修补或无需修补返回 {@code null}（严格幂等）。
     */
    static String patchSystemPromptOrderBug(String src) {
        if (src == null || src.isEmpty()) return null;
        String out = src;
        boolean changed = false;

        // 1. appendRetirement: 若函数体内 push 对象缺少 order 字段，则在 name: section.name, 后补上 order 兜底
        int retIdx = out.indexOf("function appendRetirement(");
        if (retIdx >= 0) {
            int retOpen = out.indexOf('{', retIdx);
            int retClose = findMatchingBrace(out, retOpen);
            if (retOpen > 0 && retClose > retOpen) {
                String body = out.substring(retOpen, retClose + 1);
                if (!body.contains("order:")) {
                    int nameIdx = body.indexOf("name: section.name,");
                    if (nameIdx >= 0) {
                        int lineStart = body.lastIndexOf('\n', nameIdx);
                        String indent = "";
                        if (lineStart >= 0) {
                            String prefix = body.substring(lineStart + 1, nameIdx);
                            if (prefix.trim().isEmpty()) indent = prefix;
                        }
                        String nl = body.contains("\r\n") ? "\r\n" : "\n";
                        int insertPos = nameIdx + "name: section.name,".length();
                        String patchedBody = body.substring(0, insertPos)
                                + nl + indent + "order: typeof section.order === \"number\" ? section.order : 0,"
                                + body.substring(insertPos);
                        out = out.substring(0, retOpen) + patchedBody + out.substring(retClose + 1);
                        changed = true;
                    }
                }
            }
        }

        // 2. appendSection: 防止 section.order 为 undefined/非数字
        int secIdx = out.indexOf("function appendSection(");
        if (secIdx >= 0) {
            int secOpen = out.indexOf('{', secIdx);
            int secClose = findMatchingBrace(out, secOpen);
            if (secOpen > 0 && secClose > secOpen) {
                String body = out.substring(secOpen, secClose + 1);
                String target = "order: section.order,";
                if (body.contains(target)) {
                    String patchedBody = body.replace(
                            target,
                            "order: typeof section.order === \"number\" ? section.order : 0,");
                    if (!patchedBody.equals(body)) {
                        out = out.substring(0, secOpen) + patchedBody + out.substring(secClose + 1);
                        changed = true;
                    }
                }
            }
        }

        return changed ? out : null;
    }

    private static int findMatchingBrace(String s, int openIdx) {
        if (s == null || openIdx < 0 || openIdx >= s.length() || s.charAt(openIdx) != '{') return -1;
        int depth = 0;
        boolean inSingle = false, inDouble = false, inTemplate = false, esc = false;
        for (int i = openIdx; i < s.length(); i++) {
            char ch = s.charAt(i);
            if (esc) { esc = false; continue; }
            if (inSingle) {
                if (ch == '\\') esc = true;
                else if (ch == '\'') inSingle = false;
                continue;
            }
            if (inDouble) {
                if (ch == '\\') esc = true;
                else if (ch == '"') inDouble = false;
                continue;
            }
            if (inTemplate) {
                if (ch == '\\') esc = true;
                else if (ch == '`') inTemplate = false;
                continue;
            }
            if (ch == '\'') inSingle = true;
            else if (ch == '"') inDouble = true;
            else if (ch == '`') inTemplate = true;
            else if (ch == '{') depth++;
            else if (ch == '}') {
                depth--;
                if (depth == 0) return i;
            }
        }
        return -1;
    }

    /** 只读检查：当前已装内核是否仍存在已知未修补的内核缺陷（供 Hooks 体检用）。 */
    public static boolean hasPendingKernelHotfixes(Context c) {
        for (File f : systemPromptEntryFiles(c)) {
            try {
                if (patchSystemPromptOrderBug(readFile(f)) != null) return true;
            } catch (Throwable ignore) { }
        }
        return false;
    }

    /**
     * 纯 Java 幂等应用所有已知内核热修补（~1 ms，不跑 proot、不联网、不动用户数据）。
     *
     * @return 实际修补的文件数（0 表示已全部修补或当前版本无此缺陷）
     */
    public static int applyKnownKernelHotfixes(Context c) {
        int patched = 0;
        for (File f : systemPromptEntryFiles(c)) {
            try {
                String src = readFile(f);
                String next = patchSystemPromptOrderBug(src);
                if (next == null) continue;
                File tmp = new File(f.getAbsolutePath() + ".hotfix.tmp");
                try (java.io.FileOutputStream fos = new java.io.FileOutputStream(tmp, false)) {
                    fos.write(next.getBytes(java.nio.charset.StandardCharsets.UTF_8));
                    fos.flush();
                }
                if (!tmp.renameTo(f)) {
                    try (java.io.FileOutputStream fos = new java.io.FileOutputStream(f, false)) {
                        fos.write(next.getBytes(java.nio.charset.StandardCharsets.UTF_8));
                        fos.flush();
                    }
                    //noinspection ResultOfMethodCallIgnored
                    tmp.delete();
                }
                try { android.system.Os.chmod(f.getAbsolutePath(), 0644); } catch (Throwable ignore) { }
                patched++;
                Log.i(TAG, "applyKnownKernelHotfixes: 已修补 " + f.getAbsolutePath());
            } catch (Throwable t) {
                Log.w(TAG, "applyKnownKernelHotfixes 失败: " + f, t);
            }
        }
        return patched;
    }

    /**
     * 检查内核树**装全了没有** —— 主包在、但嵌套子包缺一个，dsh 起来就报
     * {@code ERR_MODULE_NOT_FOUND}（2026-11-05 用户报告里就是这么坏的）。
     *
     * <p>做法：读主包 package.json 的 dependencies，把所有 {@code @deepseek-ai/*}
     * 的名字逐个到 node_modules 里找（顶层 hoist 的和嵌套在 dsh/node_modules 里的都算）。
     *
     * @return 缺失的包名；空列表 = 齐全
     */
    public static java.util.List<String> missingNestedPackages(Context c) {
        java.util.List<String> missing = new java.util.ArrayList<>();
        try {
            File rootNm = new File(Env.base(c), "rootfs/opt/" + Env.NODE_DIR + "/lib/node_modules");
            File dshPkg = new File(rootNm, "@deepseek-ai/dsh/package.json");
            if (!dshPkg.isFile()) { missing.add("@deepseek-ai/dsh（主包）"); return missing; }
            org.json.JSONObject o = new org.json.JSONObject(readFile(dshPkg));
            org.json.JSONObject deps = o.optJSONObject("dependencies");
            if (deps == null) return missing;
            java.util.Iterator<String> it = deps.keys();
            File nested = new File(rootNm, "@deepseek-ai/dsh/node_modules");
            while (it.hasNext()) {
                String name = it.next();
                if (!name.startsWith("@deepseek-ai/")) continue;
                File a = new File(rootNm, name + "/package.json");
                File b = new File(nested, name + "/package.json");
                if (!a.isFile() && !b.isFile()) missing.add(name + "@" + deps.optString(name));
            }
            /*
             * 必检平台原生扩展（2026-11-27 线上报错 & 0.3.0-rc.1 新增）：
             * @deepseek-ai/node-addon-system（flock）与 node-addon-require-builtin（cordis loader）
             * 运行时都依赖 linux-arm64 平台扩展包；它们在 optionalDependencies 里而不在主包
             * dependencies 里，dsh --version 也测不到，缺失时会在会话恢复或插件加载阶段报错。
             */
            String[] nativeOwners = {
                    "@deepseek-ai/node-addon-system",
                    "node-addon-require-builtin"
            };
            for (String owner : nativeOwners) {
                File addonPkg = new File(rootNm, owner + "/package.json");
                if (!addonPkg.isFile()) addonPkg = new File(nested, owner + "/package.json");
                if (addonPkg.isFile()) {
                    org.json.JSONObject ao = new org.json.JSONObject(readFile(addonPkg));
                    org.json.JSONObject opt = ao.optJSONObject("optionalDependencies");
                    if (opt != null) {
                        java.util.Iterator<String> oit = opt.keys();
                        while (oit.hasNext()) {
                            String oname = oit.next();
                            if (!oname.contains("linux-arm64") || oname.contains("musl")) continue;
                            File oa = new File(rootNm, oname + "/package.json");
                            File ob = new File(nested, oname + "/package.json");
                            File oc = new File(addonPkg.getParentFile(), "node_modules/" + oname + "/package.json");
                            if (!oa.isFile() && !ob.isFile() && !oc.isFile()) {
                                missing.add(oname + "@" + opt.optString(oname));
                            }
                        }
                    }
                }
            }
        } catch (Throwable t) {
            Log.w(TAG, "检查嵌套包失败", t);
        }
        return missing;
    }

    /**
     * 只补缺的那几个子包 —— 不整棵重装。
     *
     * <p>用户现场的坏法（2026-11-06）：主包 {@code @deepseek-ai/dsh} 在、版本号也对，
     * 但 {@code @deepseek-ai/dsh-app-boot} 这类嵌套子包少装了一个，dsh 一起来就
     * {@code ERR_MODULE_NOT_FOUND}。整棵重装要下 90 个直接依赖，慢网必断；
     * 只补缺的那一个通常几十秒就好。
     *
     * @return null = 已经齐了；否则是一句原因
     */
    public static String fillMissingPackages(Context c, Progress cb) {
        java.util.List<String> miss = missingNestedPackages(c);
        java.util.List<String> specs = new java.util.ArrayList<>();
        for (String m : miss) {
            if (m.startsWith("@deepseek-ai/") && m.indexOf('@', 1) > 0) specs.add(m);
        }
        if (specs.isEmpty()) return null;
        say(cb, "只补缺失的子包（" + specs.size() + " 个）：" + specs);
        String npm = "/opt/" + Env.NODE_DIR + "/bin/npm";
        String args = String.join(" ", specs);
        String out = null;
        for (String reg : Region.npmRegistries(c)) {
            String s = "npm_config_registry=" + reg + " " + npm + " install -g " + args
                    + " --force --no-audit --no-fund 2>&1; echo \"NPM_EXIT=$?\"";
            out = Env.execInContainer(c, s, 5 * 60 * 1000L, line -> say(cb, line));
            if (out != null && out.contains("NPM_EXIT=0")) break;
            say(cb, "这一源没成：" + (out == null ? "超时/中断" : "退出码不是 0") + "，换源重试");
        }
        if (out == null) return "补包超时（5 分钟）";
        if (!out.contains("NPM_EXIT=0")) return "补包失败：" + keyError(out);
        java.util.List<String> left = missingNestedPackages(c);
        return left.isEmpty() ? null : "补完仍缺：" + left;
    }

    private static String readFile(File f) {
        try (java.io.InputStream in = new java.io.FileInputStream(f)) {
            java.io.ByteArrayOutputStream bos = new java.io.ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) > 0) bos.write(buf, 0, n);
            return new String(bos.toByteArray(), java.nio.charset.StandardCharsets.UTF_8);
        } catch (Throwable t) {
            return "";
        }
    }

    public static String probeKernel(Context c, Progress cb) {
        // 探之前先把可执行位与已知内核热修补补回来
        int fixed = repairExecBits(c);
        if (fixed > 0) say(cb, "可执行位丢失 → 已修复 " + fixed + " 个（dsh/node/npm）");
        int hotfixed = applyKnownKernelHotfixes(c);
        if (hotfixed > 0) say(cb, "已自动应用内核热修补（dsh-system-prompt order 兼容补丁）");
        String dshCmd;
        if (Env.IS_SU) {
            File base = Env.base(c);
            dshCmd = "\"" + SuRuntime.ldSo(base).getAbsolutePath() + "\" --library-path \""
                    + SuRuntime.libDir(base).getAbsolutePath() + "\" \""
                    + SuRuntime.nodeBin(base).getAbsolutePath() + "\" \""
                    + SuRuntime.dshBinJs(base).getAbsolutePath() + "\"";
        } else {
            dshCmd = "/opt/" + Env.NODE_DIR + "/bin/dsh";
        }
        String script = dshCmd + " --version 2>&1; echo \"PROBE_EXIT=$?\"";
        String out = Env.execInContainer(c, script, 3 * 60 * 1000L, line -> say(cb, line));
        if (out == null) return "内核自检超时（容器没起来？）";
        if (!out.contains("PROBE_EXIT=0")) {
            return "dsh --version 没跑通：" + keyError(out);
        }
        if (out.contains("ERR_INVALID_PACKAGE_CONFIG") || out.contains("Cannot find module")
                || out.contains("Cannot find package")) {
            return "dsh 启动即报错：" + keyError(out);
        }
        return null;
    }

    /**
     * 从 node 的崩溃输出里挑出**真正有信息的那一行**。
     *
     * <p>为什么不能直接给 {@code tail(out, 800)}：node 崩溃时打的是
     * <pre>
     *   node:internal/modules/esm/resolve:205
     *     const resolvedOption = FSLegacyMainResolve(pkgPath, packageConfig.main, baseStringified);
     *                                                                   ^
     *   Error [ERR_MODULE_NOT_FOUND]: Cannot find package '@deepseek-ai/dsh-app-boot' imported from …
     * </pre>
     * 最后 800 个字符全是栈帧和源码片段 —— 2026-11-06 用户把这段贴过来，
     * 通篇没有一个字说明「到底缺什么」，等于没贴。真正有用的是那行 {@code Error …}。
     */
    static String keyError(String out) {
        if (out == null) return "（无输出）";
        String fallback = null;
        for (String raw : out.split("\n")) {
            String s = raw.trim();
            if (s.isEmpty()) continue;
            if (s.startsWith("at ") || s.startsWith("Node.js v") || s.startsWith("^")
                    || s.contains("PROBE_EXIT=") || s.contains("NPM_EXIT=")) continue;
            String low = s.toLowerCase();
            if (s.startsWith("Error") || s.contains("ERR_") || low.contains("cannot find")
                    || s.startsWith("SyntaxError") || s.startsWith("TypeError")) {
                return s;
            }
            if (fallback == null && !s.startsWith("node:internal")) fallback = s;
        }
        return fallback == null ? tail(out, 300) : fallback;
    }

    /** 回滚备份目录（升级时旧树挪到这里）。 */
    private static File prevTree(Context c) {
        File core = new File(Env.base(c), "rootfs/opt/" + Env.NODE_DIR + "/lib/node_modules/@deepseek-ai");
        return new File(core.getParentFile(), "@deepseek-ai.prev");
    }

    /**
     * 处理「上一次升级被系统杀掉」留下的现场 —— 不联网、不跑 npm。
     *
     * <p>npm 装内核要 5~15 分钟，用户中途划掉 App、系统省电清理、手机重启都会把
     * 它打断。打断之后的状态是：{@code @deepseek-ai.prev} 留着（好树）、
     * {@code @deepseek-ai} 是半截（package.json 已经写成新版本号，但文件不全）。
     * 用户看到的现象就是「内核版本 0.2.2-rc.1，一启动 node:internal/modules/esm/resolve 崩」。
     *
     * <p>这里把那次的中断收尾掉：新树能跑就删掉备份，不能跑就把备份 rename 回来
     * （同盘 rename，毫秒级，比快照抄 6 万个文件快得多）。
     *
     * @return null = 没有待处理的中断（或已处理完）；否则是处理失败的原因
     */
    public static String recoverInterrupted(Context c, Progress cb) {
        try {
            File nm = new File(Env.base(c), "rootfs/opt/" + Env.NODE_DIR + "/lib/node_modules");
            File core = new File(nm, "@deepseek-ai");
            // .prev = 升级时挪开的旧树；.broken = 离线包重建时挪开的旧树。两个都可能是好树。
            String[] names = {"@deepseek-ai.prev", "@deepseek-ai.prev2", "@deepseek-ai.broken"};
            boolean any = false;
            for (String n : names) if (new File(nm, n).isDirectory()) any = true;
            if (!any) return null;                    // 没有备份 = 没有被打断的安装
            repairExecBits(c);
            if (core.isDirectory() && missingNestedPackages(c).isEmpty() && probeKernel(c, cb) == null) {
                for (String n : names) deleteDirAsync(new File(nm, n));
                say(cb, "上次安装留下的旧内核备份已转后台回收（现在这棵能跑）");
                return null;
            }
            for (String n : names) {
                File bak = new File(nm, n);
                if (!bak.isDirectory()) continue;
                say(cb, "上次安装被打断（新树跑不起来）→ 用 " + n + " 换回来（不联网、不跑 npm）");
                deleteDirAsync(core);
                boolean ok = bak.renameTo(core);
                repairExecBits(c);
                if (!ok) return "旧内核 rename 回去失败";
                String p = probeKernel(c, cb);
                if (p == null) return null;
                say(cb, "这一棵也不行：" + p);
            }
            return "没有可用的旧内核备份";
        } catch (Throwable t) {
            Log.w(TAG, "处理中断的升级失败", t);
            return "处理中断状态失败：" + t;
        }
    }

    /**
     * 内核坏了就自己修好 —— 全是离线路，不联网、不跑 npm。
     *
     * <p>顺序按「代价从小到大」：
     * <ol>
     *   <li>上一次升级留下的 {@code @deepseek-ai.prev}（rename，毫秒级）；</li>
     *   <li>离线内核包 {@code /sdcard/.dsh-phone/kernel.tgz}（Java 解压，几秒）；</li>
     *   <li>健康快照 {@link Healthy#restoreKernel}（Java 复制，几十秒）。</li>
     * </ol>
     * 三条都不通才返回原因，交给「容器终端 → 深度修复」联网重装。
     *
     * <p>来电场景（2026-11-06 用户反馈）：dsh 连续起不来。以前这里的自愈只管
     * 钩子和配置，内核坏了就永远修不好，用户只能自己去点体检 —— 而且体检也只
     * 能回滚快照。现在这条路会自动跑。
     *
     * @return null = 最后内核是能跑的；否则是一句原因
     */
    public static String selfHealKernel(Context c, java.util.function.Consumer<String> log) {
        java.util.function.Consumer<String> say = s -> { if (log != null) log.accept(s); };
        // 正在装内核：这时候去"自愈"只会和 npm 抢同一棵目录（2026-11-10 用户报告）
        if (installInProgress(c)) {
            say.accept("内核正在安装中，本次不做自愈");
            return "内核正在安装中（别打断它）";
        }
        repairExecBits(c);
        applyKnownKernelHotfixes(c);
        String p = probeKernel(c, null);
        if (p == null) { say.accept("内核自检通过（" + installedVersion(c) + "）"); return null; }
        say.accept("内核跑不通：" + p);

        String r = recoverInterrupted(c, null);
        if (r == null && probeKernel(c, null) == null) {
            say.accept("已用升级前的旧内核恢复 ← 上次升级被打断");
            return null;
        }

        if (hasOfflinePkg()) {
            say.accept("用离线内核包重建（不联网）…");
            String e = installFromTgz(c, offlinePkg(), s -> say.accept("   " + s));
            if (e == null && probeKernel(c, null) == null) {
                dropBrokenTree(c);
                say.accept("已用离线包修好：" + installedVersion(c));
                return null;
            }
            say.accept("离线包没修好：" + (e == null ? "自检仍失败" : e));
        }

        String h = Healthy.restoreKernel(c, s -> say.accept("   " + s));
        if (h == null) {
            repairExecBits(c);
            if (probeKernel(c, null) == null) {
                say.accept("已用健康快照恢复：" + installedVersion(c));
                return null;
            }
            say.accept("快照恢复后自检仍失败");
        } else {
            say.accept("快照回滚不可用：" + h);
        }

        /*
         * 最后一招（要联网，但只装缺的那几个包）：用户现场的坏法往往只是
         * 「主包在、某个子包缺」，整棵重装要 90 个直接依赖、慢网必断；
         * 只补缺的那一个，通常几十秒就好了。
         */
        String f = fillMissingPackages(c, s -> say.accept("   " + s));
        if (f == null && probeKernel(c, null) == null) {
            say.accept("已补齐缺失子包：" + installedVersion(c));
            return null;
        }
        if (f != null) say.accept("补包没成功：" + f);
        return "离线包和快照都没救回来";
    }

    /**
     * 内核**整棵重装** —— 上面那两档都救不回来时用。
     *
     * <p>只删 {@code <global>/@deepseek-ai}（内核本体）+ npm 下载缓存；
     * {@code /root/.dsh} 里的会话、配置、凭据一个字节都不动。
     * 之所以要删干净：npm 在"已经很旧/很坏"的树上再 install 时，
     * 有的文件它认为没问题就不重写（2026-10-28 两次踩到）。
     *
     * @return null 表示成功，否则是失败原因
     */
    /**
     * 毫秒级挪走目录并转后台线程递归删除，彻底避免删 5 万个 node_modules 小文件卡死启动线程。
     */
    static void deleteDirAsync(final File dir) {
        if (dir == null || !dir.exists()) return;
        File parent = dir.getParentFile();
        final File trash;
        if (parent != null) {
            File cand = new File(parent, ".dsh-trash-" + System.nanoTime());
            trash = dir.renameTo(cand) ? cand : dir;
        } else {
            trash = dir;
        }
        if (trash == dir) {
            Env.deleteRecursively(dir);
            return;
        }
        Thread t = new Thread(() -> {
            try { Env.deleteRecursively(trash); } catch (Throwable ignore) { }
        }, "dsh-trash-clean");
        t.setPriority(Thread.MIN_PRIORITY);
        t.setDaemon(true);
        t.start();
    }

    public static String repairKernel(Context c, String version, Progress cb) {
        // 优先走纯 Java 零 SIGBUS 安装通道（彻底绕过 Android 16 proot 下 npm Bus error）
        String want = (version == null || version.isEmpty()) ? BUNDLED_VERSION : version.trim();
        if (PureKernelInstall.supportsVersion(c, want)) {
            String pe = PureKernelInstall.install(c, new PureKernelInstall.ProgressListener() {
                @Override public void onLine(String line) { say(cb, line); }
                @Override public void onFraction(float fraction) { }
            });
            if (pe == null) return null;
            say(cb, "⚠ 纯 Java 通道未完成（" + pe + "），回退到容器 npm 重试…");
        }
        beginInstall(c);
        try {
            return repairKernelInner(c, version, cb);
        } finally {
            endInstall(c);
        }
    }

    private static String repairKernelInner(Context c, String version, Progress cb) {
        final String spec = (version == null || version.isEmpty()) ? PKG : PKG + "@" + version;
        String npm = "/opt/" + Env.NODE_DIR + "/bin/npm";
        String registry = Region.npmRegistries(c)[0];
        String core = "/opt/" + Env.NODE_DIR + "/lib/node_modules/@deepseek-ai";
        say(cb, "整棵重装内核：" + spec + "（清空 " + core + "，会话在 /root/.dsh，不在这里）");
        say(cb, "使用 npm 源：" + registry);
        /*
         * ⚠️ 清空这一步**必须用 Java 删**，不能 `rm -rf`（2026-11-05 真机日志）：
         * proot 里这台机器的 rm 会一路报
         *   rm: cannot remove '…/openai/internal/values.d.ts': Function not implemented
         * 一个文件都删不掉，于是"清空旧内核"永远失败、重装永远起不来 ——
         * 用户看到的就是"点深度修复也没用"。
         * Java 的 File 删除走的是普通系统调用，这条路一直是好的（离线包安装就是这么删的）。
         */
        boolean cleaned = false;
        /*
         * ★ 原子化（2026-11-05 用户报告）：**先把旧树挪到旁边，装完验完整性再决定去留**。
         *
         * 报告里的现场是"主包装上了、嵌套子包没装全"→ dsh 一启动就
         * ERR_MODULE_NOT_FOUND，而旧的 0.2.1 已经被删干净，用户只剩"修不动"。
         * 现在：旧树 rename 到 @deepseek-ai.prev（同盘 rename，毫秒级，不拷数据）；
         * 新树验不过就**把它删掉、旧的 rename 回来**，用户至少还能用旧版。
         */
        File coreDirJava = new File(Env.base(c), "rootfs" + core);
        File prevDirJava = new File(coreDirJava.getParentFile(), "@deepseek-ai.prev");
        File backupDirJava = prevDirJava;
        boolean hasBackup = false;
        try {
            /*
             * ⚠️ 先收尾上一次被打断的升级（2026-11-06 用户报告的真凶）。
             *
             * 原来这里第一句就是 Env.deleteRecursively(prevDirJava) —— 如果上一次
             * npm 装到一半 App 被系统杀掉，.prev 里躺着**唯一一棵好树**，这一删就再
             * 也没有退路了；接着新树又装不全，用户就只剩"内核版本号对、一启动就崩"。
             * 现在的顺序：先把中断状态处理干净（好树换回来 / 好树回收），处理不了的
             * 备份改名成 .prev2 留着，绝不当垃圾删。
             */
            if (prevDirJava.isDirectory()) {
                String rec = recoverInterrupted(c, cb);
                say(cb, rec == null ? "上次中断的升级已收尾" : "上次中断没处理干净：" + rec);
                if (prevDirJava.isDirectory()) {
                    File p2 = new File(coreDirJava.getParentFile(), "@deepseek-ai.prev2");
                    Env.deleteRecursively(p2);
                    if (prevDirJava.renameTo(p2)) {
                        backupDirJava = p2;
                        say(cb, "旧内核备份改名为 " + p2.getName() + " 留作回滚");
                    }
                }
            }
            Env.deleteRecursively(prevDirJava);
            if (coreDirJava.isDirectory()) {
                hasBackup = coreDirJava.renameTo(prevDirJava);
                say(cb, "旧内核已挪到 " + prevDirJava.getName() + "（" + (hasBackup ? "可以回滚" : "rename 失败，将直接覆盖") + "）");
            }
            cleaned = !coreDirJava.exists();
            say(cb, "旧内核树：已让位（" + (cleaned ? "干净" : "仍有残留") + "）");
        } catch (Throwable t) {
            say(cb, "准备旧内核目录失败：" + t + "（继续装）");
        }
        /*
         * ★ 脏树 → 整棵清空（2026-11-25 真机确认的坏法）。
         *
         * 现场（vivo V2408A，0.4.10 → 0.4.10.1）：
         *   依赖全被塞进 {@code @deepseek-ai/dsh/node_modules/}，包解析全断
         *   （yaml / zod / @earendil-works/pi-ai 都 "Cannot find package"），
         *   最后 {@code dsh-web-frontend is not resolvable} —— 前端包不存在，
         *   3080 只能回 404，用户看到的就是"网页打不开"。
         * 成因：搬 Node 时复制了 node_modules，随后 npm 在**脏树**上 --force 装，
         * 于是新包被塞进 dsh 自己的 node_modules 里、hoisting 全乱。
         * npm 在这种树上重装只会越装越糊，所以这里直接把整棵清掉再装。
         *
         * ⚠️ **不能删 npm / corepack**：它们就住在 lib/node_modules 里，
         * 删了就没有 npm 可用了（这一步曾经想过"整目录删"，是个坑）。
         */
        try {
            File probe = coreDirJava.exists() ? coreDirJava : prevDirJava;
            boolean poisoned = new File(new File(probe, "dsh"), "node_modules").isDirectory();
            if (poisoned) {
                File nmJava = coreDirJava.getParentFile();
                say(cb, "内核树被搬乱（依赖嵌在 dsh/node_modules 下）→ 整棵清空重装");
                File[] kids = nmJava.listFiles();
                int n = 0;
                if (kids != null) {
                    for (File k : kids) {
                        String nm0 = k.getName();
                        if ("npm".equals(nm0) || "corepack".equals(nm0)) continue;
                        Env.deleteRecursively(k);
                        n++;
                    }
                }
                say(cb, "已清掉 " + n + " 项（保留 npm / corepack）");
                hasBackup = false;
                backupDirJava = null;   // 那棵脏树不值得回滚
            }
        } catch (Throwable t) {
            say(cb, "脏树清理异常：" + t + "（继续装）");
        }

        String script = "npm_config_registry=" + registry + " " + npm
                + " install -g " + spec + " --force --no-audit --no-fund 2>&1; "
                + "echo \"NPM_EXIT=$?\"";
        /*
         * ★ 换源重试（2026-11-05 用户报告：本机 registry.npmjs.org 单次元数据要 8.6 秒，
         * 内核 90 个直接依赖、嵌套数百个包 → 很常见的结局是"装了半个就断"）。
         * 顺序：先按地区选的主源，失败就换另一个 —— 不重复同一个慢源三次。
         * 每次换源前用 Java 把上次的半成品删掉，保证干净。
         */
        String out = null;
        String[] regs = Region.npmRegistries(c);
        for (int i = 0; i < regs.length; i++) {
            String reg = regs[i];
            if (i > 0) {
                try { deleteDirAsync(coreDirJava); } catch (Throwable ignore) { }
                say(cb, "换源重试（第 " + (i + 1) + " 个）" + reg);
            }
            String s = "npm_config_registry=" + reg + " " + npm
                    + " install -g " + spec + " --include=optional --force --no-audit --no-fund 2>&1; "
                    + "echo \"NPM_EXIT=$?\"";
            out = Env.execInContainer(c, s, 30 * 60 * 1000L, line -> say(cb, line));
            if (out != null && out.contains("NPM_EXIT=0")) break;
            say(cb, "这一源没成：" + (out == null ? "超时/中断" : "退出码不是 0"));
        }
        if (out == null) return rollback(c, backupDirJava, hasBackup, "重装超时（30 分钟）或被中断", cb);
        if (!out.contains("NPM_EXIT=0")) {
            return rollback(c, backupDirJava, hasBackup, "重装 npm 失败：\n" + tail(out, 800), cb);
        }
        String now = installedVersion(c);
        say(cb, "现在装的是：" + now);
        // 指定了版本才核对版本；没指定（= 装最新）只要求"真的跑得起来"
        if (version != null && !version.isEmpty()
                && (now == null || !now.equals(version))) {
            return rollback(c, backupDirJava, hasBackup,
                    "重装后版本不对（期望 " + version + "，实际 " + now + "）", cb);
        }
        /*
         * ★ 装完先验"全不全"（含 @deepseek-ai/node-addon-system-linux-arm64）：
         * 若只缺少数几个子包，先尝试精准补齐一次再决定是否回滚。
         */
        java.util.List<String> miss = missingNestedPackages(c);
        if (!miss.isEmpty() && miss.size() <= 6) {
            say(cb, "⚠ 装完缺 " + miss.size() + " 个子包，尝试精准补齐：" + miss);
            fillMissingPackages(c, cb);
            miss = missingNestedPackages(c);
        }
        if (!miss.isEmpty()) {
            say(cb, "⚠ 装完仍缺 " + miss.size() + " 个子包：" + miss);
            return rollback(c, backupDirJava, hasBackup,
                    "内核装不全（缺 " + miss.size() + " 个："
                            + miss.subList(0, Math.min(5, miss.size())) + "）", cb);
        }
        applyKnownKernelHotfixes(c);
        String probe = probeKernel(c, cb);
        if (probe != null) {
            return rollback(c, backupDirJava, hasBackup, "装完自检不过：" + probe, cb);
        }
        // 都过了 → 备份转后台毫秒级回收（含上一次升级遗留的 .prev2），不卡启动
        try { deleteDirAsync(backupDirJava); } catch (Throwable ignore) { }
        try { deleteDirAsync(new File(coreDirJava.getParentFile(), "@deepseek-ai.prev2")); } catch (Throwable ignore) { }
        return null;
    }

    /**
     * 升级失败时把旧内核换回来（用户报告里的"半装"就是没这一步造成的）。
     *
     * @return 给调用方的错误描述（已经带上"旧内核已恢复"的说明）
     */
    private static String rollback(Context c, File prevDir, boolean hasBackup, String reason, Progress cb) {
        try {
            if (hasBackup && prevDir.isDirectory()) {
                File core = new File(Env.base(c),
                        "rootfs/opt/" + Env.NODE_DIR + "/lib/node_modules/@deepseek-ai");
                Env.deleteRecursively(core);
                boolean ok = prevDir.renameTo(core);
                say(cb, ok ? "已回滚到旧内核（用原来的版本继续）" : "回滚失败：旧内核挪不回去");
                KernelUpgrade.repairExecBits(c);
                return reason + (ok ? "\n（已自动回滚到原来的内核，界面不受影响）"
                                    : "\n（⚠ 回滚也失败了，去「容器终端 → 深度修复」重试）");
            }
        } catch (Throwable t) {
            return reason + "\n（回滚异常：" + t + "）";
        }
        return reason;
    }

    private static String tail(String s, int n) {
        if (s == null) return "";
        return s.length() <= n ? s : s.substring(s.length() - n);
    }

    private static void say(Progress cb, String line) {
        // 同时打进 logcat：真机上排查"到底装到哪一步了"时，logcat 是唯一不依赖界面的证据
        Log.i(TAG, line);
        if (cb != null) {
            try { cb.onLine(line); } catch (Throwable ignore) { }
        }
    }

    // ── 启动时提示 ──────────────────────────────────────────

    private static final String CHANNEL = "dsh_kernel";
    private static final int NOTI_ID = 0x4458;

    /** 同一个版本 12 小时内只提示一次。 */
    private static final long NOTIFY_THROTTLE_MS = 12 * 60 * 60 * 1000L;

    /**
     * 发现新版本时发一条「一键升级」通知。
     *
     * <p>为什么要通知而不是只在设置页里放个入口：用户根本不会主动去看那个页 ——
     * "检测到旧版本"这件事的价值就在于**主动告诉用户**。
     */
    public static void notifyUpdate(Context c, String version) {
        try {
            SharedPreferences sp = c.getSharedPreferences(DshService.PREFS, Context.MODE_PRIVATE);
            String last = sp.getString("upgrade_notified_ver", "");
            long at = sp.getLong("upgrade_notified_at", 0L);
            if (version.equals(last)
                    && System.currentTimeMillis() - at < NOTIFY_THROTTLE_MS) return;
            sp.edit().putString("upgrade_notified_ver", version)
              .putLong("upgrade_notified_at", System.currentTimeMillis()).apply();

            android.app.NotificationManager nm =
                    (android.app.NotificationManager) c.getSystemService(Context.NOTIFICATION_SERVICE);
            if (nm == null) return;
            if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.O
                    && nm.getNotificationChannel(CHANNEL) == null) {
                android.app.NotificationChannel ch = new android.app.NotificationChannel(
                        CHANNEL, "内核升级", android.app.NotificationManager.IMPORTANCE_DEFAULT);
                ch.setDescription("DSH 内核有新版本时提示");
                nm.createNotificationChannel(ch);
            }
            android.content.Intent open = new android.content.Intent(c, UpgradeActivity.class)
                    .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK
                            | android.content.Intent.FLAG_ACTIVITY_CLEAR_TOP);
            android.app.PendingIntent pi = android.app.PendingIntent.getActivity(
                    c, NOTI_ID, open,
                    android.app.PendingIntent.FLAG_UPDATE_CURRENT
                            | android.app.PendingIntent.FLAG_IMMUTABLE);
            String cur = installedVersion(c);
            String text = "你现在是 " + cur + "，官方最新是 " + version
                    + "（一键换过去，会话和插件不受影响）";
            android.app.Notification.Builder b =
                    (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.O)
                            ? new android.app.Notification.Builder(c, CHANNEL)
                            : new android.app.Notification.Builder(c);
            b.setContentTitle("DSH 内核有新版本：" + version)
             .setContentText(text)
             .setStyle(new android.app.Notification.BigTextStyle().bigText(text))
             .setSmallIcon(android.R.drawable.stat_notify_sync)
             .setContentIntent(pi)
             .setAutoCancel(true)
             .setOnlyAlertOnce(true)
             .addAction(new android.app.Notification.Action.Builder(null, "一键升级", pi).build());
            nm.notify(NOTI_ID, b.build());
        } catch (Throwable t) {
            Log.w(TAG, "发升级提示失败", t);
        }
    }

    /** 升级成功后把提示撤掉。 */
    public static void clearNotify(Context c) {
        try {
            android.app.NotificationManager nm =
                    (android.app.NotificationManager) c.getSystemService(Context.NOTIFICATION_SERVICE);
            if (nm != null) nm.cancel(NOTI_ID);
        } catch (Throwable ignore) { }
    }

    // ── 异步升级（给界面和控制桥共用）────────────────────────

    private static final StringBuilder sProgress = new StringBuilder();
    private static volatile boolean sRunning;
    private static volatile String sResult;
    private static volatile String sTarget;

    /**
     * 后台跑升级，立刻返回。
     *
     * <p>为什么必须异步：升级要 2~8 分钟，而控制桥的 HTTP 请求 25 秒就超时
     * （{@code REQUEST_TIMEOUT_MS}）。同步跑的结果就是"桥说超时、其实还在装"，
     * 那比不报还糟。所以这里只管踢一脚，进度靠 {@link #progressText()} 轮询。
     */
    public static synchronized String runAsync(Context c, String version) {
        if (sRunning) return "已经在升级中（目标 " + sTarget + "）";
        if (NodeMigrate.pending(c)) {
            return "ERROR 容器里的 Node 还在迁移到 " + NodeInfo.NODE_VERSION
                    + "（后台进行中，要求新 Node 的内核得等它换完），请几分钟后再试";
        }
        /*
         * 没指定版本时：直接追 registry 上最新的那一版。
         *
         * 2026-11-05 删掉了原来的"先对齐本版 App 指定的版本"——
         * 那是版本锁残留，会让每次升级都被拽回同一个旧版本。
         */
        String pick = (version == null || version.isEmpty()) ? newestVersion(c) : version;
        final String v = pick;
        if (v == null) return "ERROR 查不到最新内核版本（网络或镜像不通），可在「内核升级」页选已知版本再试";
        sRunning = true;
        sResult = null;
        sTarget = v;
        synchronized (sProgress) { sProgress.setLength(0); }
        final Context app = c.getApplicationContext();
        new Thread(() -> {
            String err;
            try {
                err = upgrade(app, v, line -> {
                    synchronized (sProgress) {
                        sProgress.append(line).append('\n');
                        if (sProgress.length() > 20000) {
                            sProgress.delete(0, sProgress.length() - 20000);
                        }
                    }
                });
            } catch (Throwable t) {
                err = "异常: " + t;
            }
            sResult = err;
            sRunning = false;
            if (err == null) {
                clearNotify(app);
                DshService.requestRestart();
            }
        }, "dsh-upgrade-async").start();
        return "OK 已开始升级到 " + v + "\n用 op=status 看进度（可能要几分钟）\n";
    }

    private static String newestVersion(Context c) {
        Tags t = fetchTags(c, false);
        if (t == null) return null;
        String n = t.newest();
        // 镜像没同步到 alpha 标签时 newest 可能是 rc.5：不能把用户降到基线以下
        return (n == null || compare(n, BUNDLED_VERSION) < 0) ? BUNDLED_VERSION : n;
    }

    /** 给界面 / 控制桥看的状态文本。 */
    public static String progressText() {
        StringBuilder sb = new StringBuilder();
        sb.append("状态: ").append(sRunning ? "升级中（目标 " + sTarget + "）" : "空闲").append('\n');
        if (sResult != null) sb.append("上次结果: ").append(sResult).append('\n');
        synchronized (sProgress) {
            if (sProgress.length() > 0) {
                String s = sProgress.toString();
                if (s.length() > 1500) s = "…（省略前面）\n" + s.substring(s.length() - 1500);
                sb.append("---- 输出 ----\n").append(s);
            }
        }
        return sb.toString();
    }
}
