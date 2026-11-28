package com.dshmobile.probe;

import android.content.Context;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

/**
 * 容器里 DSH 自己的凭据库：{@code <base>/rootfs/root/.dsh/.credentials.yaml}。
 *
 * <h3>为什么必须管它（用户线上报障，2026-11-05）</h3>
 * 同一台手机上现在有**两份 Key**：
 * <ul>
 *   <li>App 设置里填的那份 —— 以环境变量 {@code DEEPSEEK_API_KEY} 注入容器；</li>
 *   <li>DSH 网页「设置 → 模型 → 编辑 deepseek」写的那份 ——
 *       落在 {@code $DSH_HOME/.credentials.yaml} 的 {@code refs.DEEPSEEK_API_KEY}。</li>
 * </ul>
 * 而 dsh 取 Key 的顺序（见内核 {@code dsh-llm-deepseek-api-key}）是
 * <b>先问 credentials 服务，命中就不再回退环境变量</b>。
 * 所以用户把 App 里的 Key 换成新的之后：
 * <pre>
 *   /models 一直 401 → 发消息 "DeepSeek Messages transport failed"
 *   而网页里那行日志从 "answered HTTP 401" 变成 "loaded 2 model(s)" 才恢复
 * </pre>
 * 根因不是"Key 错了"，是**容器里那份旧 Key 仍在使用**，而界面上完全看不出来。
 *
 * <p>所以这里做两件事：
 * <ol>
 *   <li>{@link #storedKey}：把容器里那份读出来，让设置页能当场对比、说人话；</li>
 *   <li>{@link #syncFromAppKey}：用户保存新 Key 时**顺手把容器里那份也改成同一份**，
 *       这样就只剩一份真相（先备份成 {@code .credentials.yaml.bak}）。</li>
 * </ol>
 *
 * <p>规矩和本工程其它纯逻辑类一致：**不 import android 之外的东西也不用第三方 YAML 库**。
 * 凭据文件的结构是固定的（{@code version: 1} / {@code refs:} / {@code records:}），
 * 这里只做**逐行手术**，不动 {@code records} 和注释 —— 手改整份文件才是危险动作。
 */
public final class Credentials {

    private Credentials() { }

    /** dsh 内置 deepseek 提供方用的引用名（内核里的默认 {@code apiKeyEnv}）。 */
    public static final String REF_DEEPSEEK = "DEEPSEEK_API_KEY";

    /** 容器里的凭据文件。 */
    public static File file(Context c) {
        return new File(Env.base(c), "rootfs/root/.dsh/.credentials.yaml");
    }

    /**
     * 容器里存着的 Key（没有文件 / 没有这一条时返回空串，**永不返回 null**）。
     */
    public static String storedKey(Context c) {
        return storedKey(c, REF_DEEPSEEK);
    }

    public static String storedKey(Context c, String ref) {
        try {
            File f = file(c);
            if (!f.isFile()) return "";
            List<String> lines = readLines(f);
            String v = parseRefs(lines).get(ref);
            return v == null ? "" : v;
        } catch (Throwable t) {
            return "";
        }
    }

    /** 容器里有 Key 且与 App 里这份**不一样**。 */
    public static boolean differs(Context c, String appKey) {
        String stored = storedKey(c);
        String app = ApiKey.sanitize(appKey);
        if (stored.isEmpty() || app.isEmpty()) return false;
        return !stored.equals(app);
    }

    /**
     * 把 App 里的 Key 写进容器那份凭据（**同一份真相**）。
     *
     * <p>只在"容器里本来就有这条记录"时才改 —— 容器没有凭据文件时**不新建**：
     * 那种情况下 dsh 本来就回退到环境变量，新建一份反而多出一个可能过期的来源。
     *
     * @param appKey App 设置里刚保存的 Key（会先 {@link ApiKey#sanitize}）
     * @return 给人看的一句话（设置页直接弹出来）
     */
    public static String syncFromAppKey(Context c, String appKey) {
        String key = ApiKey.sanitize(appKey);
        if (key.isEmpty()) return "Key 是空的，没动容器里的凭据";
        File f = file(c);
        if (!f.isFile()) return "容器里没有凭据文件（用的就是这里的 Key），不需要同步";
        try {
            String cur = storedKey(c);
            if (cur.isEmpty()) {
                /*
                 * 文件在但没有 DEEPSEEK_API_KEY 这一条：用户可能只配了别的提供方。
                 * 这种情况也不主动加 —— 加了就等于替他做了选择，而 dsh 现在用的
                 * 是环境变量那份，行为一致，没必要动。
                 */
                return "容器里没有 DeepSeek 的 Key（用的是这里的），不需要同步";
            }
            if (cur.equals(key)) return "容器里那份已经是同一个 Key";

            List<String> lines = readLines(f);
            if (!replaceRef(lines, REF_DEEPSEEK, key)) {
                return "容器凭据的结构不认识，没敢改（可在网页「设置 → 模型」里手动改）";
            }
            backup(f);
            writeLines(f, lines);
            android.util.Log.i("DSH_CRED", "已把 App 的 Key 同步进容器凭据（原值 " + ApiKey.mask(cur) + "）");
            return "已把容器里那份旧 Key 换成新 Key（原 " + ApiKey.mask(cur) + "），重启后生效";
        } catch (Throwable t) {
            return "同步失败：" + t;
        }
    }

    // ── YAML 逐行手术 ────────────────────────────────────────────

    /**
     * 取出 {@code refs:} 段里的所有 {@code 名字: 值}。
     *
     * <p>只认两格缩进的简单映射 —— 这是 credentials-local 自己写出来的格式；
     * 值两边的引号会剥掉。
     */
    static java.util.LinkedHashMap<String, String> parseRefs(List<String> lines) {
        java.util.LinkedHashMap<String, String> map = new java.util.LinkedHashMap<>();
        boolean inRefs = false;
        for (String raw : lines) {
            String line = raw == null ? "" : raw;
            String t = line.trim();
            if (t.isEmpty() || t.startsWith("#")) continue;
            if (!Character.isWhitespace(line.charAt(0))) {
                // 顶格键：refs / records / version
                inRefs = t.equals("refs:") || t.startsWith("refs: ");
                // 顶格里自带内容的那一行（refs: {}）不往里走
                if (inRefs && t.length() > 5) inRefs = false;
                continue;
            }
            if (!inRefs) continue;
            int c = t.indexOf(':');
            if (c <= 0) continue;
            String k = t.substring(0, c).trim();
            String v = unquote(t.substring(c + 1).trim());
            if (!v.isEmpty()) map.put(k, v);
        }
        return map;
    }

    /** 把 {@code refs.NAME} 的值换成 {@code value}；找不到这一条就返回 false。 */
    static boolean replaceRef(List<String> lines, String name, String value) {
        boolean inRefs = false;
        for (int i = 0; i < lines.size(); i++) {
            String line = lines.get(i) == null ? "" : lines.get(i);
            String t = line.trim();
            if (!t.isEmpty() && !t.startsWith("#") && !Character.isWhitespace(line.charAt(0))) {
                inRefs = t.equals("refs:") || t.startsWith("refs: ");
                continue;
            }
            if (!inRefs) continue;
            int c = t.indexOf(':');
            if (c <= 0) continue;
            if (!t.substring(0, c).trim().equals(name)) continue;
            String indent = line.substring(0, line.indexOf(t.charAt(0)));
            lines.set(i, indent + name + ": \"" + value + "\"");
            return true;
        }
        return false;
    }

    static String unquote(String v) {
        if (v.length() >= 2) {
            char a = v.charAt(0), b = v.charAt(v.length() - 1);
            if ((a == '"' && b == '"') || (a == '\'' && b == '\'')) return v.substring(1, v.length() - 1);
        }
        return v;
    }

    // ── 文件 ────────────────────────────────────────────────────

    static List<String> readLines(File f) throws Exception {
        try (InputStream in = new java.io.FileInputStream(f)) {
            java.io.ByteArrayOutputStream bos = new java.io.ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) > 0) bos.write(buf, 0, n);
            String text = new String(bos.toByteArray(), StandardCharsets.UTF_8);
            List<String> out = new ArrayList<>();
            for (String s : text.split("\n", -1)) out.add(s);
            while (!out.isEmpty() && out.get(out.size() - 1).isEmpty()) out.remove(out.size() - 1);
            return out;
        }
    }

    static void writeLines(File f, List<String> lines) throws Exception {
        StringBuilder sb = new StringBuilder();
        for (String s : lines) sb.append(s).append('\n');
        try (OutputStream os = new FileOutputStream(f)) {
            os.write(sb.toString().getBytes(StandardCharsets.UTF_8));
        }
    }

    /** 改之前先留一份（覆盖式，只留最近一次改坏前的原样）。 */
    static void backup(File f) {
        try {
            File bak = new File(f.getParentFile(), f.getName() + ".bak");
            if (bak.exists()) //noinspection ResultOfMethodCallIgnored
                bak.delete();
            Env.copy(f, bak);
        } catch (Throwable ignore) {
        }
    }
}
