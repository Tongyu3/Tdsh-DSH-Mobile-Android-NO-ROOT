package com.dshmobile.probe;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;

/**
 * 「中转站」里需要 Android 的那一半：**存**（prefs 里的提供方与密钥）、
 * **问**（向中转站要模型列表）、**写**（把配置落进容器里的 DSH 设置）。
 *
 * <p>纯逻辑（数据模型、id 规则、YAML 渲染、合并、顶层键扫描）在 {@link Relay} 里，
 * 那一半有回归测试；这里只做胶水，读起来应该很短。
 *
 * <h3>密钥放哪</h3>
 * 只放 App 私有目录的 prefs 里。写进 DSH 设置的只有 {@code apiKeyEnv: XXX_API_KEY}
 * 这种**凭据引用**；启动容器时 {@link #envPairs} 把它作为环境变量带进去
 * （容器命令是 {@code env -i}，所以必须显式注入）。任何文件里都不会出现密钥。
 */
public final class Providers {

    private Providers() { }

    private static final String K_LIST = "relay_providers";
    private static final String K_KEYS = "relay_keys";          // id → 密钥（只在本机）
    private static final String K_OWNED = "relay_owned_ids";    // 我们写进 DSH 设置过的 id

    private static SharedPreferences sp(Context c) {
        return c.getSharedPreferences(PhoneBridge.PREFS, Context.MODE_PRIVATE);
    }

    // ─────────────────────────── 存（App 私有目录）───────────────────────────

    public static List<Relay.Route> load(Context c) {
        List<Relay.Route> out = new ArrayList<>();
        try {
            String s = sp(c).getString(K_LIST, "[]");
            JSONArray arr = new JSONArray(s == null ? "[]" : s);
            for (int i = 0; i < arr.length(); i++) {
                JSONObject o = arr.optJSONObject(i);
                if (o != null) out.add(fromJson(o));
            }
        } catch (Throwable ignore) { }
        return out;
    }

    // ── 密钥：只在本机 ──

    public static String key(Context c, String id) {
        try {
            String s = sp(c).getString(K_KEYS, "{}");
            return new JSONObject(s == null ? "{}" : s).optString(id, "");
        } catch (Throwable t) { return ""; }
    }

    /** 启动容器时要注入的环境变量（供 {@link Env#containerCommand} 使用）。 */
    public static List<String> envPairs(Context c) {
        List<String> out = new ArrayList<>();
        for (Relay.Route r : load(c)) {
            if (Relay.isPlan(r)) continue;
            String k = key(c, r.id);
            if (k == null || k.trim().isEmpty()) continue;
            out.add(Relay.envNameOf(r.id) + "=" + k.trim());
        }
        return out;
    }

    // ─────────────────────────── JSON 与纯逻辑之间的桥 ───────────────────────────

    private static JSONObject toJson(Relay.Route r) throws Exception {
        JSONObject o = new JSONObject();
        o.put("id", r.id);
        o.put("name", r.name == null ? "" : r.name);
        o.put("api", r.api);
        o.put("baseUrl", r.baseUrl);
        if (Relay.isPlan(r)) o.put("planRegistration", r.registration);
        JSONArray arr = new JSONArray();
        for (Relay.Model m : r.models) {
            JSONObject mo = new JSONObject();
            mo.put("id", m.id);
            mo.put("name", m.name);
            mo.put("image", m.image);
            arr.put(mo);
        }
        o.put("models", arr);
        // 重试策略（老数据里没有这些键，读的时候用默认值兜住）
        o.put("retryMode", r.retryMode == null ? "" : r.retryMode);
        o.put("retryMax", r.retryMax);
        o.put("retryDelayMs", r.retryDelayMs);
        o.put("retryMaxDelayMs", r.retryMaxDelayMs);
        return o;
    }

    private static Relay.Route fromJson(JSONObject o) {
        Relay.Route r = new Relay.Route();
        r.id = o.optString("id");
        r.name = o.optString("name");
        r.api = o.optString("api", Relay.API_OPENAI_CHAT);
        r.baseUrl = o.optString("baseUrl");
        r.registration = o.optString("planRegistration", "");
        r.retryMode = o.optString("retryMode", "");
        r.retryMax = o.optInt("retryMax", -1);
        r.retryDelayMs = o.optInt("retryDelayMs", -1);
        r.retryMaxDelayMs = o.optInt("retryMaxDelayMs", -1);
        JSONArray arr = o.optJSONArray("models");
        for (int i = 0; arr != null && i < arr.length(); i++) {
            JSONObject m = arr.optJSONObject(i);
            if (m != null) r.models.add(new Relay.Model(
                    m.optString("id"), m.optString("name"), m.optBoolean("image", false)));
        }
        return r;
    }

    // ─────────────────────────── 写进容器里的 DSH 设置 ───────────────────────────

    /**
     * 容器里 DSH 的**设置文件**：profile 的补丁层。
     *
     * <p>真机验证纠正过一次：DSH 0.2 的设置在 `~/.dsh/profiles/web/cordis.patch.yml`
     * 里，是一串"id 定向的 config 覆盖"（主题、模型选择、插件设置都写在这）。
     * `~/.dsh/` 下只有 `settings.yaml.imported`（迁移留下的），没有 settings.yaml ——
     * 按 0.1.5 桌面的形态写到那个文件等于白写。
     */
    public static File settingsFile(Context c) {
        return new File(Env.base(c), "rootfs/root/.dsh/profiles/web/cordis.patch.yml");
    }

    // Stage both the profile patch and private settings. Never delete the existing
    // patch first or restore an unrelated backup after a failed read.
    public static synchronized String saveRoute(Context c, Relay.Route route, String key, boolean remove) {
        File f = settingsFile(c);
        File tmp = null;
        File bak = new File(f.getParentFile(), "cordis.patch.yml.dshmobile.bak");
        boolean replaced = false;
        boolean existed = f.exists();
        try {
            if (!existed && !f.getParentFile().isDirectory()) {
                return "请先初始化 DSH 的 web 配置。";
            }
            if (!f.getCanonicalFile().equals(new File(f.getParentFile().getCanonicalFile(), f.getName()))) {
                return "配置文件使用了链接，请先核对目录。";
            }
            String old = existed ? readText(f) : "";
            SharedPreferences prefs = sp(c);
            String oldList = prefs.getString(K_LIST, "[]");
            String oldKeys = prefs.getString(K_KEYS, "{}");
            String oldOwned = prefs.getString(K_OWNED, "[]");
            JSONArray input = new JSONArray(oldList);
            JSONObject keys = new JSONObject(oldKeys);
            List<Relay.Route> routes = new ArrayList<>();
            JSONArray ids = new JSONArray();
            JSONArray list = new JSONArray();
            List<String> owned = new ArrayList<>();
            JSONArray previous = new JSONArray(oldOwned);
            for (int i = 0; i < previous.length(); i++) owned.add(previous.getString(i));
            for (int i = 0; i < input.length(); i++) {
                Relay.Route item = fromJson(input.getJSONObject(i));
                if (!route.id.equals(item.id)) {
                    routes.add(item);
                } else if (Relay.isPlan(item) != Relay.isPlan(route)) {
                    return "同名提供方已存在，请先核对配置。";
                }
            }
            if (!remove) routes.add(route);
            for (Relay.Route item : routes) {
                if (!Relay.validateId(item.id).isEmpty()) return "提供商标识无效，请检查配置。";
                ids.put(item.id);
                list.put(toJson(item));
            }
            if (remove || key.isEmpty() || Relay.isPlan(route)) {
                keys.remove(route.id);
            } else {
                keys.put(route.id, key);
            }
            String merged = Relay.mergeSection(old, routes, owned);
            List<String> mergedIds = Relay.entryIds(merged);
            for (String id : Relay.entryIds(old)) {
                if (!Relay.PI_AI_ENTRY_ID.equals(id) && !mergedIds.contains(id))
                    return "原配置有无法保留的条目，已取消保存。";
            }
            tmp = File.createTempFile("tdsh-profile-", ".tmp", f.getParentFile());
            writeSync(tmp, merged);
            if (!merged.equals(readText(tmp))) return "配置写入校验失败。";
            if (existed) {
                File b = File.createTempFile("tdsh-backup-", ".tmp", f.getParentFile());
                try {
                    writeSync(b, old);
                    android.system.Os.rename(b.getPath(), bak.getPath());
                } finally { if (b.exists() && !b.delete()) b.deleteOnExit(); }
            }
            if (f.exists() != existed || (existed && !old.equals(readText(f))))
                return "DSH 正在修改配置，请稍后再保存。";
            android.system.Os.rename(tmp.getPath(), f.getPath());
            replaced = true;
            if (!prefs.edit().putString(K_LIST, list.toString()).putString(K_KEYS, keys.toString())
                    .putString(K_OWNED, ids.toString()).commit()) {
                prefs.edit().putString(K_LIST, oldList).putString(K_KEYS, oldKeys)
                    .putString(K_OWNED, oldOwned).apply();
                throw new java.io.IOException("preferences");
            }
            return "已保存 " + routes.size() + " 个提供方。重启 DSH 后生效。";
        } catch (Exception error) {
            if (replaced) {
                try {
                    if (existed) android.system.Os.rename(bak.getPath(), f.getPath());
                    else android.system.Os.remove(f.getPath());
                } catch (Exception rollbackError) {
                    return "配置回滚失败，请保留配置与备份，暂勿重启。";
                }
            }
            return "保存失败。请检查存储空间、配置格式和同名提供商。";
        } finally {
            if (tmp != null && tmp.exists() && !tmp.delete()) tmp.deleteOnExit();
        }
    }

    private static void writeSync(File f, String text) throws java.io.IOException {
        try (FileOutputStream stream = new FileOutputStream(f)) {
            stream.write(text.getBytes(StandardCharsets.UTF_8));
            stream.getFD().sync();
        }
    }

    // ─────────────────────────── 获取可用模型 ───────────────────────────

    /**
     * 问一遍这个中转站有哪些模型（同步方法，调用方要放工作线程）。
     *
     * <p>两条路，与 DSH 自己的行为一致（见 pi-ai README）：
     * <ul>
     *   <li>OpenAI 系：{@code GET {baseURL}/models} + {@code Authorization: Bearer}；</li>
     *   <li>Anthropic 原生：{@code GET /v1/models?limit=1000} + {@code x-api-key}
     *       与 {@code anthropic-version}（列表地址接受带或不带 /v1）。</li>
     * </ul>
     */
    public static List<Relay.Model> discover(Relay.Route r, String apiKey) throws Exception {
        String base = r.baseUrl == null ? "" : r.baseUrl.trim();
        while (base.endsWith("/")) base = base.substring(0, base.length() - 1);
        if (base.isEmpty()) throw new IllegalStateException("先填 API 地址");
        boolean anthropic = Relay.API_ANTHROPIC.equals(r.api);
        boolean gemini = Relay.API_GEMINI.equals(r.api);
        String url = Relay.modelListUrl(r);
        String key = apiKey == null ? "" : apiKey.trim();

        HttpURLConnection conn = null;
        try {
            conn = (HttpURLConnection) new URL(url).openConnection();
            conn.setInstanceFollowRedirects(false);
            conn.setRequestMethod("GET");
            conn.setConnectTimeout(15000);
            conn.setReadTimeout(30000);
            if (gemini) {
                if (!key.isEmpty()) conn.setRequestProperty("x-goog-api-key", key);
            } else if (anthropic) {
                if (!key.isEmpty()) conn.setRequestProperty("x-api-key", key);
                conn.setRequestProperty("anthropic-version", "2023-06-01");
            } else if (!key.isEmpty()) {
                conn.setRequestProperty("Authorization", "Bearer " + key);
            }
            int code = conn.getResponseCode();
            InputStream in = code >= 200 && code < 300 ? conn.getInputStream() : conn.getErrorStream();
            String body = readAll(in, 2 * 1024 * 1024);
            if (code < 200 || code >= 300) {
                throw new IllegalStateException("HTTP " + code + "，请检查地址、权限与 API 密钥");
            }
            return parseModelList(body, gemini);
        } finally {
            if (conn != null) conn.disconnect();
        }
    }

    /**
     * 解析"有哪些模型"的返回体。
     *
     * <p>见过的三种形态：
     * <pre>
     *   {"data":[{"id":"grok-4.7"},{"id":"grok-4.6"}]}           // OpenAI 系
     *   {"data":["grok-4.7","grok-4.6"]}                         // 有的中转站只给字符串
     *   {"models":[{"id":"claude-sonnet-4","max_tokens":64000}]}  // Anthropic 原生
     * </pre>
     * 去重、去空、保持服务端给的顺序。
     */
    public static List<Relay.Model> parseModelList(String body) throws Exception {
        return parseModelList(body, false);
    }

    static List<Relay.Model> parseModelList(String body, boolean gemini) throws Exception {
        List<Relay.Model> out = new ArrayList<>();
        if (body == null || body.trim().isEmpty()) return out;
        JSONObject o = new JSONObject(body);
        JSONArray arr = o.optJSONArray("data");
        if (arr == null) arr = o.optJSONArray("models");
        LinkedHashSet<String> seen = new LinkedHashSet<>();
        for (int i = 0; arr != null && i < arr.length(); i++) {
            Object item = arr.opt(i);
            String id = null, name = null;
            if (item instanceof String) {
                id = (String) item;
            } else if (item instanceof JSONObject) {
                JSONObject mo = (JSONObject) item;
                id = mo.optString("id", mo.optString("name", ""));
                name = mo.optString("display_name", mo.optString("name", ""));
                if (gemini) {
                    JSONArray methods = mo.optJSONArray("supportedGenerationMethods");
                    if (methods != null) {
                        boolean generates = false;
                        for (int j = 0; j < methods.length(); j++)
                            if ("generateContent".equals(methods.optString(j))) generates = true;
                        if (!generates) continue;
                    }
                    if (id.startsWith("models/")) id = id.substring(7);
                    name = mo.optString("displayName", id);
                }
            }
            if (id == null || id.trim().isEmpty()) continue;
            id = id.trim();
            if (!seen.add(id)) continue;
            out.add(new Relay.Model(id, name == null || name.trim().isEmpty() ? id : name.trim(), false));
        }
        return out;
    }

    /**
     * 测一次**官方 API**（{@code https://api.deepseek.com}）能不能用。
     *
     * <p>为什么直接测官方、而不是复用 {@link #discover}：官方那家由 DSH 自带的
     * 适配器提供（provider 名 {@code deepseek-official}），它的地址与协议**不在**
     * 我们写的 {@code llm-pi-ai.providers} 里，所以没有 route 对象可传。
     * 这里按官方文档的 {@code GET /models} 打一发，只要 200 就说明
     * "密钥有效 + 网络通 + 地址对" —— 这三件事正是用户"爆红"时要区分的。
     *
     * @return 成功时给人看的一句话（含可用模型数）
     * @throws Exception 失败时抛出**已经翻译成人话**的原因（{@link Relay#explainOfficialError}）
     */
    public static String testOfficial(String apiKey) throws Exception {
        String key = apiKey == null ? "" : apiKey.trim();
        if (key.isEmpty()) throw new IllegalStateException("还没填官方 API Key");
        HttpURLConnection conn = null;
        int code = 0;
        String body = "";
        try {
            conn = (HttpURLConnection) new URL(Relay.OFFICIAL_BASE + "/models").openConnection();
            conn.setInstanceFollowRedirects(false);
            conn.setRequestMethod("GET");
            conn.setConnectTimeout(12000);
            conn.setReadTimeout(20000);
            conn.setRequestProperty("Authorization", "Bearer " + key);
            code = conn.getResponseCode();
            body = readAll(code >= 200 && code < 300 ? conn.getInputStream() : conn.getErrorStream(),
                    256 * 1024);
        } catch (java.io.IOException io) {
            // 连 DNS 都没解析出来也走这里 —— code=0 在 explain 里就是"检查网络"
            throw new IllegalStateException(Relay.explainOfficialError(0,
                    io.getMessage() == null ? "" : io.getMessage()));
        } finally {
            if (conn != null) conn.disconnect();
        }
        if (code < 200 || code >= 300) throw new IllegalStateException(Relay.explainOfficialError(code, body));
        int n = 0;
        try {
            n = parseModelList(body).size();
        } catch (Throwable ignore) { /* 数不出来不影响"能连上"这个结论 */ }
        return "官方 API 正常（HTTP 200" + (n > 0 ? "，看到 " + n + " 个模型" : "") + "）";
    }

    private static String readAll(InputStream in, int max) {
        if (in == null) return "";
        try (InputStream is = in) {
            java.io.ByteArrayOutputStream bos = new java.io.ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int n;
            while ((n = is.read(buf)) > 0 && bos.size() < max) bos.write(buf, 0, n);
            return new String(bos.toByteArray(), StandardCharsets.UTF_8);
        } catch (Throwable t) {
            return "";
        }
    }

    private static String readText(File f) throws java.io.IOException {
        if (f.length() > 4 * 1024 * 1024) throw new java.io.IOException("profile too large");
        try (InputStream in = new java.io.FileInputStream(f)) {
            java.io.ByteArrayOutputStream bytes = new java.io.ByteArrayOutputStream();
            byte[] buffer = new byte[8192];
            int n;
            while ((n = in.read(buffer)) > 0) {
                if (bytes.size() + n > 4 * 1024 * 1024) throw new java.io.IOException("profile too large");
                bytes.write(buffer, 0, n);
            }
            return StandardCharsets.UTF_8.newDecoder().decode(java.nio.ByteBuffer.wrap(bytes.toByteArray())).toString();
        }
    }
}
