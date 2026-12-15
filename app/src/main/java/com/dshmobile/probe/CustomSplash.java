package com.dshmobile.probe;

import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.util.Log;

import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;

/**
 * 自定义 HTML 开屏动画管理器（Tdsh 正式版与 Tdsh—su 极速版共用）。
 *
 * <p>同时支持两种来源：
 * <ul>
 *   <li>用户通过设置 / 手机权限页上传任意单文件 HTML 动画；</li>
 *   <li>容器内 DSH 智能体直接读写 {@code <SHARED_DIR>/custom-splash/index.html}
 *       或通过 {@code phone splash} 控制桥接口实时生成与修改动画。</li>
 * </ul>
 *
 * <p>双副本策略：上传或写入时同步落盘到 App 私有目录与共享目录 {@code <SHARED_DIR>/custom-splash/index.html}。
 * 启动加载时优先检查共享目录（若智能体刚修改过则即时生效并反向同步私有副本），
 * 即使未授存储权限也可从私有副本无感加载。
 */
public final class CustomSplash {

    private static final String TAG = "DSH_CUSTOM_SPLASH";
    private static final String PREFS = "dsh_splash";
    private static final String KEY_STYLE = "style";
    private static final int MAX_HTML_BYTES = 2 * 1024 * 1024; // 2 MB 上限防 OOM

    public static final String STYLE_COSMIC = TdshSplashView.STYLE_COSMIC;
    public static final String STYLE_MONO = TdshSplashView.STYLE_MONO;
    public static final String STYLE_HTML = "html";

    private CustomSplash() { }

    /** 共享目录路径（容器内与智能体均可直接读写）：/sdcard/.dsh-phone/custom-splash 或 /sdcard/.dsh-su/custom-splash */
    public static File sharedDir() {
        return new File(Env.SHARED_DIR, "custom-splash");
    }

    public static File sharedHtmlFile() {
        return new File(sharedDir(), "index.html");
    }

    /** App 私有兜底目录（无存储权限时照样可用）。 */
    public static File privateDir(Context c) {
        return new File(c.getApplicationContext().getFilesDir(), "custom-splash");
    }

    public static File privateHtmlFile(Context c) {
        return new File(privateDir(c), "index.html");
    }

    /** 读取用户/智能体设定的原始风格值（不做存在性回退）。 */
    public static String rawStyle(Context c) {
        try {
            String s = c.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                    .getString(KEY_STYLE, STYLE_COSMIC);
            if (STYLE_MONO.equals(s) || STYLE_HTML.equals(s)) return s;
        } catch (Throwable ignore) { }
        return STYLE_COSMIC;
    }

    /** 当前实际生效的开屏风格：若设为 html 但文件不存在，自动安全回落到宇宙色彩。 */
    public static String activeStyle(Context c) {
        String s = rawStyle(c);
        if (STYLE_HTML.equals(s) && !hasCustomHtml(c)) return STYLE_COSMIC;
        return s;
    }

    public static boolean isHtmlActive(Context c) {
        return STYLE_HTML.equals(activeStyle(c));
    }

    public static void setStyle(Context c, String style) {
        String normalized = STYLE_MONO.equals(style) ? STYLE_MONO
                : (STYLE_HTML.equals(style) ? STYLE_HTML : STYLE_COSMIC);
        c.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .edit().putString(KEY_STYLE, normalized).apply();
    }

    public static String styleLabel(String style) {
        if (STYLE_MONO.equals(style)) return "黑白简约";
        if (STYLE_HTML.equals(style)) return "自定义 HTML";
        return "宇宙色彩（默认）";
    }

    public static String activeStyleLabel(Context c) {
        return styleLabel(activeStyle(c));
    }

    /** 定位当前可用的最新自定义 HTML 文件（优先共享目录，便于智能体实时编辑即时生效）。 */
    public static File resolveHtmlFile(Context c) {
        File sh = sharedHtmlFile();
        File pr = privateHtmlFile(c);
        boolean shOk = sh.isFile() && sh.length() > 0;
        boolean prOk = pr.isFile() && pr.length() > 0;
        if (shOk) {
            // 智能体或用户直接更新了共享目录中的 index.html → 静默同步私有副本
            if (!prOk || sh.lastModified() > pr.lastModified() || sh.length() != pr.length()) {
                try {
                    String content = readUtf8(sh);
                    if (content != null && !content.isEmpty()) writeAtomicUtf8(pr, content);
                } catch (Throwable ignore) { }
            }
            return sh;
        }
        if (prOk) {
            // 若共享目录已可写但文件缺失，尝试反向补写一份便于智能体看到并继续修改
            try {
                String content = readUtf8(pr);
                if (content != null && !content.isEmpty()) writeAtomicUtf8(sh, content);
            } catch (Throwable ignore) { }
            return pr;
        }
        return null;
    }

    public static boolean hasCustomHtml(Context c) {
        return resolveHtmlFile(c) != null;
    }

    /** 读取自定义 HTML 正文（读取失败返回 null）。 */
    public static String readHtml(Context c) {
        File f = resolveHtmlFile(c);
        if (f == null) return null;
        return readUtf8(f);
    }

    /** 供 WebView loadDataWithBaseURL 使用的本地目录基准 URL（支持同目录相对资源）。 */
    public static String baseUrl(Context c) {
        File f = resolveHtmlFile(c);
        File dir = (f != null && f.getParentFile() != null) ? f.getParentFile() : privateDir(c);
        String p = dir.getAbsolutePath();
        if (!p.endsWith("/")) p += "/";
        return "file://" + p;
    }

    /**
     * 保存自定义 HTML 并可选立即切换为自定义 HTML 开屏模式。
     *
     * @return null 表示成功；否则返回错误原因
     */
    public static String saveHtml(Context c, String html, boolean activate) {
        if (html == null || html.trim().isEmpty()) return "HTML 内容为空";
        byte[] bytes = html.getBytes(StandardCharsets.UTF_8);
        if (bytes.length > MAX_HTML_BYTES) {
            return "HTML 文件过大（超过 2 MB 上限）";
        }
        boolean wrotePrivate = false;
        boolean wroteShared = false;
        try {
            writeAtomicBytes(privateHtmlFile(c), bytes);
            wrotePrivate = true;
        } catch (Throwable t) {
            Log.w(TAG, "写私有 custom-splash 失败", t);
        }
        try {
            writeAtomicBytes(sharedHtmlFile(), bytes);
            wroteShared = true;
        } catch (Throwable t) {
            Log.w(TAG, "写共享 custom-splash 失败（可能未授存储权限）", t);
        }
        if (!wrotePrivate && !wroteShared) {
            return "写入自定义开屏文件失败";
        }
        if (activate) setStyle(c, STYLE_HTML);
        return null;
    }

    /** 从系统文件选择器返回的 SAF Uri 导入 HTML 动画。 */
    public static String importFromUri(Context c, Uri uri, boolean activate) {
        if (uri == null) return "未选择文件";
        try (InputStream in = c.getContentResolver().openInputStream(uri)) {
            if (in == null) return "无法读取所选文件";
            byte[] data = readStreamCapped(in, MAX_HTML_BYTES + 1);
            if (data.length == 0) return "所选文件为空";
            if (data.length > MAX_HTML_BYTES) return "文件超过 2 MB 上限，请精简后再上传";
            String html = new String(data, StandardCharsets.UTF_8);
            return saveHtml(c, html, activate);
        } catch (Throwable t) {
            return "读取文件失败：" + t.getMessage();
        }
    }

    /** 从本地文件路径导入（供控制桥 / 智能体调用）。 */
    public static String importFromFile(Context c, File src, boolean activate) {
        if (src == null || !src.isFile()) return "找不到文件：" + (src == null ? "null" : src.getAbsolutePath());
        if (src.length() <= 0) return "文件为空：" + src.getAbsolutePath();
        if (src.length() > MAX_HTML_BYTES) return "文件超过 2 MB 上限";
        String html = readUtf8(src);
        if (html == null || html.trim().isEmpty()) return "读取文件失败：" + src.getAbsolutePath();
        return saveHtml(c, html, activate);
    }

    /** 清除自定义 HTML 并恢复默认宇宙开屏。 */
    public static void clear(Context c) {
        try {
            File sh = sharedHtmlFile();
            if (sh.exists()) //noinspection ResultOfMethodCallIgnored
                sh.delete();
        } catch (Throwable ignore) { }
        try {
            File pr = privateHtmlFile(c);
            if (pr.exists()) //noinspection ResultOfMethodCallIgnored
                pr.delete();
        } catch (Throwable ignore) { }
        if (STYLE_HTML.equals(rawStyle(c))) {
            setStyle(c, STYLE_COSMIC);
        }
    }

    /** 构造打开系统文件选择器挑选 HTML 文件的 Intent。 */
    public static Intent buildPickerIntent() {
        Intent it = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        it.addCategory(Intent.CATEGORY_OPENABLE);
        it.setType("*/*");
        it.putExtra(Intent.EXTRA_MIME_TYPES, new String[]{"text/html", "application/xhtml+xml", "text/plain"});
        return it;
    }

    /** 一行状态摘要（供设置项副标题显示）。 */
    public static String summary(Context c) {
        File f = resolveHtmlFile(c);
        if (f == null) {
            return "未上传 · 可上传 .html 或让智能体写入 " + sharedHtmlFile().getAbsolutePath();
        }
        long kb = Math.max(1L, (f.length() + 1023L) / 1024L);
        return (isHtmlActive(c) ? "已启用" : "已就绪（未启用）")
                + " · index.html (" + kb + " KB)";
    }

    /** 返回给控制桥 / 智能体的结构化 JSON 状态。 */
    public static String statusJson(Context c) {
        try {
            File f = resolveHtmlFile(c);
            JSONObject o = new JSONObject();
            o.put("ok", true);
            o.put("mode", activeStyle(c));
            o.put("rawMode", rawStyle(c));
            o.put("label", activeStyleLabel(c));
            o.put("htmlActive", isHtmlActive(c));
            o.put("sharedPath", sharedHtmlFile().getAbsolutePath());
            o.put("sharedDir", sharedDir().getAbsolutePath());
            o.put("exists", f != null);
            o.put("sizeBytes", f != null ? f.length() : 0L);
            o.put("updatedAt", f != null ? f.lastModified() : 0L);
            o.put("jsApi", "window.onTdshSplashProgress(p,status), window.onTdshSplashTheme(isLight), window.onTdshSplashCollapse(), window.TdshSplash.skip(), window.TdshSplash.getInfo()");
            return o.toString() + "\n";
        } catch (Throwable t) {
            return "{\"ok\":false,\"error\":\"" + t.getMessage() + "\"}\n";
        }
    }

    /** 写入一份精美、支持 120fps 与真实进度回调的内置示例 HTML 模板。 */
    public static String installStarterTemplate(Context c, boolean activate) {
        return saveHtml(c, STARTER_TEMPLATE, activate);
    }

    private static String readUtf8(File f) {
        try (InputStream in = new FileInputStream(f)) {
            byte[] data = readStreamCapped(in, MAX_HTML_BYTES);
            return new String(data, StandardCharsets.UTF_8);
        } catch (Throwable t) {
            return null;
        }
    }

    private static byte[] readStreamCapped(InputStream in, int maxBytes) throws Exception {
        ByteArrayOutputStream bos = new ByteArrayOutputStream(8192);
        byte[] buf = new byte[8192];
        int n;
        int total = 0;
        while ((n = in.read(buf)) > 0) {
            total += n;
            if (total > maxBytes) {
                bos.write(buf, 0, n - (total - maxBytes));
                break;
            }
            bos.write(buf, 0, n);
        }
        return bos.toByteArray();
    }

    private static void writeAtomicUtf8(File dst, String s) throws Exception {
        writeAtomicBytes(dst, s.getBytes(StandardCharsets.UTF_8));
    }

    private static void writeAtomicBytes(File dst, byte[] data) throws Exception {
        File parent = dst.getParentFile();
        if (parent != null && !parent.isDirectory()) {
            //noinspection ResultOfMethodCallIgnored
            parent.mkdirs();
        }
        File tmp = new File(dst.getAbsolutePath() + ".tmp");
        try (FileOutputStream fos = new FileOutputStream(tmp, false)) {
            fos.write(data);
            fos.flush();
        }
        if (!tmp.renameTo(dst)) {
            try (FileOutputStream fos = new FileOutputStream(dst, false)) {
                fos.write(data);
                fos.flush();
            }
            //noinspection ResultOfMethodCallIgnored
            tmp.delete();
        }
    }

    /** 内置自定义 HTML 开屏示例模板（支持 120Hz Canvas 粒子星云、明暗主题、实时启动进度与收尾过渡）。 */
    private static final String STARTER_TEMPLATE =
            "<!DOCTYPE html>\n"
            + "<html lang=\"zh-CN\">\n"
            + "<head>\n"
            + "<meta charset=\"utf-8\">\n"
            + "<meta name=\"viewport\" content=\"width=device-width,initial-scale=1,viewport-fit=cover,user-scalable=no\">\n"
            + "<title>Tdsh Custom Splash</title>\n"
            + "<style>\n"
            + "  :root { --bg:#05070e; --ink:#eef4ff; --sub:rgba(210,225,255,.68); --accent:#68b5ff; --accent2:#e7be8f; }\n"
            + "  body.light { --bg:#f2f1ee; --ink:#111318; --sub:rgba(17,19,24,.56); --accent:#2d6cdf; --accent2:#a67c52; }\n"
            + "  * { box-sizing:border-box; margin:0; padding:0; -webkit-tap-highlight-color:transparent; }\n"
            + "  html,body { width:100%; height:100%; overflow:hidden; background:var(--bg); color:var(--ink);\n"
            + "    font-family:-apple-system,BlinkMacSystemFont,'Segoe UI',Roboto,sans-serif; user-select:none; }\n"
            + "  canvas { position:fixed; inset:0; width:100%; height:100%; display:block; }\n"
            + "  .hud { position:fixed; inset:0; display:flex; flex-direction:column; align-items:center;\n"
            + "    justify-content:space-between; padding:18vh 32px 10vh; pointer-events:none; transition:opacity .28s ease, transform .28s ease; }\n"
            + "  body.closing .hud { opacity:0; transform:scale(1.04); }\n"
            + "  .brand { text-align:center; }\n"
            + "  .title { font-size:34px; font-weight:700; letter-spacing:.26em; text-indent:.26em;\n"
            + "    background:linear-gradient(120deg,var(--ink),var(--accent),var(--accent2));\n"
            + "    -webkit-background-clip:text; color:transparent; }\n"
            + "  .sub { margin-top:10px; font-size:11px; letter-spacing:.32em; text-indent:.32em; color:var(--sub); }\n"
            + "  .foot { width:100%; max-width:260px; text-align:center; }\n"
            + "  .track { height:2px; background:rgba(130,150,190,.22); border-radius:99px; overflow:hidden; }\n"
            + "  .fill { height:100%; width:8%; background:linear-gradient(90deg,var(--accent),var(--accent2));\n"
            + "    border-radius:99px; transition:width .16s ease-out; }\n"
            + "  .status { margin-top:12px; font-size:12px; color:var(--sub); letter-spacing:.06em; }\n"
            + "</style>\n"
            + "</head>\n"
            + "<body>\n"
            + "<canvas id=\"c\"></canvas>\n"
            + "<div class=\"hud\">\n"
            + "  <div class=\"brand\">\n"
            + "    <div class=\"title\">TDSH</div>\n"
            + "    <div class=\"sub\">CUSTOM HTML SPLASH</div>\n"
            + "  </div>\n"
            + "  <div class=\"foot\">\n"
            + "    <div class=\"track\"><div class=\"fill\" id=\"fill\"></div></div>\n"
            + "    <div class=\"status\" id=\"st\">正在唤醒本地引擎 · 0%</div>\n"
            + "  </div>\n"
            + "</div>\n"
            + "<script>\n"
            + "(function(){\n"
            + "  var cv = document.getElementById('c'), ctx = cv.getContext('2d');\n"
            + "  var fill = document.getElementById('fill'), st = document.getElementById('st');\n"
            + "  var w = 0, h = 0, dpr = Math.min(window.devicePixelRatio || 1, 2);\n"
            + "  var light = false, progress = 0, t0 = performance.now(), statusText = '';\n"
            + "  var pts = Array.from({length:72}, function(_, i){\n"
            + "    return { a: i * 0.41, r: 42 + (i % 12) * 14, sp: 0.35 + (i % 7) * 0.09, sz: 1.1 + (i % 4) * 0.55 };\n"
            + "  });\n"
            + "  function resize(){\n"
            + "    w = window.innerWidth; h = window.innerHeight;\n"
            + "    cv.width = Math.round(w * dpr); cv.height = Math.round(h * dpr);\n"
            + "    ctx.setTransform(dpr, 0, 0, dpr, 0, 0);\n"
            + "  }\n"
            + "  window.addEventListener('resize', resize); resize();\n"
            + "  window.onTdshSplashTheme = function(isLight){\n"
            + "    light = !!isLight; document.body.classList.toggle('light', light);\n"
            + "  };\n"
            + "  window.onTdshSplashProgress = function(p, text){\n"
            + "    if (typeof p === 'number') progress = Math.max(progress, Math.min(1, p));\n"
            + "    if (text) statusText = text;\n"
            + "    var pct = Math.round(progress * 100);\n"
            + "    fill.style.width = Math.max(6, pct) + '%';\n"
            + "    st.textContent = (statusText || (pct >= 100 ? '已就绪' : '正在唤醒本地引擎')) + ' · ' + pct + '%';\n"
            + "  };\n"
            + "  window.onTdshSplashCollapse = function(){ document.body.classList.add('closing'); };\n"
            + "  try {\n"
            + "    if (window.TdshSplash && window.TdshSplash.getInfo) {\n"
            + "      var info = JSON.parse(window.TdshSplash.getInfo());\n"
            + "      window.onTdshSplashTheme(info.isLight);\n"
            + "      window.onTdshSplashProgress(info.progress || 0, info.status || '');\n"
            + "    }\n"
            + "  } catch(e){}\n"
            + "  function draw(now){\n"
            + "    var t = (now - t0) * 0.001;\n"
            + "    var floor = Math.min(0.95, t / 6.5);\n"
            + "    if (floor > progress) window.onTdshSplashProgress(floor, statusText);\n"
            + "    ctx.clearRect(0, 0, w, h);\n"
            + "    var cx = w * 0.5, cy = h * 0.46;\n"
            + "    var g = ctx.createRadialGradient(cx, cy, 8, cx, cy, Math.min(w, h) * 0.46);\n"
            + "    if (light) { g.addColorStop(0,'rgba(45,108,223,.14)'); g.addColorStop(1,'rgba(45,108,223,0)'); }\n"
            + "    else { g.addColorStop(0,'rgba(104,181,255,.22)'); g.addColorStop(.55,'rgba(231,190,143,.07)'); g.addColorStop(1,'rgba(5,7,14,0)'); }\n"
            + "    ctx.fillStyle = g; ctx.fillRect(0, 0, w, h);\n"
            + "    for (var i = 0; i < pts.length; i++) {\n"
            + "      var p = pts[i], ang = p.a + t * p.sp;\n"
            + "      var rx = p.r * (0.92 + 0.08 * Math.sin(t * 1.4 + i));\n"
            + "      var x = cx + Math.cos(ang) * rx;\n"
            + "      var y = cy + Math.sin(ang) * rx * 0.56 + Math.sin(t + i) * 6;\n"
            + "      ctx.beginPath(); ctx.arc(x, y, p.sz, 0, Math.PI * 2);\n"
            + "      ctx.fillStyle = light ? 'rgba(17,19,24,' + (0.16 + 0.34 * ((Math.sin(ang)+1)/2)) + ')'\n"
            + "                            : 'rgba(180,214,255,' + (0.20 + 0.55 * ((Math.sin(ang)+1)/2)) + ')';\n"
            + "      ctx.fill();\n"
            + "    }\n"
            + "    requestAnimationFrame(draw);\n"
            + "  }\n"
            + "  requestAnimationFrame(draw);\n"
            + "})();\n"
            + "</script>\n"
            + "</body>\n"
            + "</html>\n";
}
