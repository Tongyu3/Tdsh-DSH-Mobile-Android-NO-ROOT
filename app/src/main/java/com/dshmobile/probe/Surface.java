package com.dshmobile.probe;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.Build;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.FileOutputStream;
import java.io.OutputStream;
import java.text.SimpleDateFormat;
import java.util.ArrayDeque;
import java.util.Date;
import java.util.Deque;
import java.util.Locale;

/**
 * 「Surface 注入」：把 App 自己这一侧的状态与动作，**投影**成会话里 AI 能读到的一份上下文。
 *
 * <h3>它解决什么</h3>
 * DSH 里的 agent 能力很强，但它只能看到"容器里"的世界：命令输出、文件、手机控制桥。
 * App 本体（外壳）自己干了什么 —— 初始化走到哪一步、刚才那次失败为什么失败、
 * 用户点了清空容器、刚在一键修复里修好了什么 —— 它一概看不见，
 * 于是同一个问题用户得口头复述一遍。
 *
 * <p>这里给的就是那个"口子"：App 侧把状态与最近动作写成
 * {@code /sdcard/.dsh-phone/surface.json}（人读版是 {@code surface.md}），
 * 随包的环境插件 {@code dsh-android-env} 每轮把它注入系统提示词。
 * 模型看到的是**母本里复制出来的一份投影**，不是实时 RPC，所以：
 * <ul>
 *   <li>不占网络、不需要新插件、不侵入 DSH 内核；</li>
 *   <li>文件就在共享存储上，用户和 AI 都能直接 {@code cat}；</li>
 *   <li>开关关掉时同时把 {@code enabled=false} 写进去，插件立刻停止注入 ——
 *       "关"是真的关，不是只藏了界面。</li>
 * </ul>
 *
 * <h3>纪律</h3>
 * 全部写盘都在后台线程、且 {@code try/catch} 到底：投影失败绝不能反过来影响 App 主流程。
 */
public final class Surface {

    private Surface() { }

    /** 开关（默认开：官方开源版里这个口子本来就是开的）。 */
    public static final String KEY_ENABLED = "surface_inject";

    /** 只留最近这么多条动作，再多就是噪声，也会把提示词撑大。 */
    private static final int MAX_EVENTS = 30;

    /** 内存里的事件环：闹钟/终端/修复都会从不同线程进，加锁。 */
    private static final Deque<String[]> EVENTS = new ArrayDeque<>();

    public static File file() {
        return new File("/sdcard/.dsh-phone/surface.json");
    }

    public static File mdFile() {
        return new File("/sdcard/.dsh-phone/surface.md");
    }

    private static SharedPreferences prefs(Context c) {
        return c.getSharedPreferences(DshService.PREFS, Context.MODE_PRIVATE);
    }

    public static boolean enabled(Context c) {
        try {
            return prefs(c).getBoolean(KEY_ENABLED, true);
        } catch (Throwable t) {
            return true;
        }
    }

    /** 切开关：写偏好 + 立刻落盘（关掉时插件下一轮就看不到内容了）。 */
    public static void setEnabled(Context c, boolean on) {
        try {
            prefs(c).edit().putBoolean(KEY_ENABLED, on).apply();
        } catch (Throwable ignore) { }
        emit(c, "switch", on ? "Surface 注入 已开启" : "Surface 注入 已关闭");
        flushAsync(c);
    }

    /**
     * 记一条动作。
     *
     * @param kind 分类：app / terminal / repair / kernel / settings / error
     * @param text 一句话（会截到 300 字，避免把长命令原样塞进提示词）
     */
    public static void emit(Context c, String kind, String text) {
        try {
            ensureLoaded();
            String t = text == null ? "" : text.replace('\n', ' ');
            if (t.length() > 300) t = t.substring(0, 300) + "…";
            String[] ev = new String[]{
                    new SimpleDateFormat("HH:mm:ss", Locale.US).format(new Date()),
                    kind == null ? "app" : kind,
                    t
            };
            synchronized (EVENTS) {
                EVENTS.addLast(ev);
                while (EVENTS.size() > MAX_EVENTS) EVENTS.removeFirst();
            }
        } catch (Throwable ignore) { }
    }

    /** 记一条动作并落盘（用户会看到结果的那种动作，比如修复完成）。 */
    public static void emitAndFlush(Context c, String kind, String text) {
        emit(c, kind, text);
        flushAsync(c);
    }

    /** 异步落盘：主线程上调用是安全的。 */
    public static void flushAsync(final Context c) {
        final Context app = c.getApplicationContext();
        new Thread(() -> {
            try { flush(app); } catch (Throwable ignore) { }
        }, "surface-flush").start();
    }

    /** 同步落盘（调用方自己保证不在主线程时才好用）。 */
    public static void flush(Context c) {
        JSONObject o = build(c);
        /*
         * 落盘前把 dshUrl 里的 token 抹掉（2026-11-10 用户报告 P0-2 仍未修完）：
         * surface.json 跟 surface.md 一样躺在 /sdcard/.dsh-phone，任何有存储权限的
         * 应用都能读；拿到 token 就能连本机 3080 控制整个会话。
         * App 内部要用的真地址走 DshService.getUrl()，不从这里读。
         */
        try {
            JSONObject st = o.optJSONObject("state");
            if (st != null && st.has("dshUrl")) {
                st.put("dshUrl", maskUrl(st.optString("dshUrl")));
            }
        } catch (Throwable ignore) { }
        try {
            File f = file();
            File dir = f.getParentFile();
            if (dir != null && !dir.exists()) dir.mkdirs();
            try (OutputStream os = new FileOutputStream(f)) {
                os.write(o.toString(2).getBytes("UTF-8"));
            }
        } catch (Throwable ignore) { }
        try {
            try (OutputStream os = new FileOutputStream(mdFile())) {
                os.write(renderMd(o).getBytes("UTF-8"));
            }
        } catch (Throwable ignore) { }
    }

    // ── 构建内容 ─────────────────────────────────────────────

    /** 进程重启后把上次落盘的动作捡回来（否则每次冷启动"最近动作"都会清零）。 */
    private static boolean sLoaded = false;

    private static void ensureLoaded() {
        if (sLoaded) return;
        sLoaded = true;
        try {
            File f = file();
            if (!f.isFile() || f.length() > 512 * 1024) return;
            byte[] buf = new byte[(int) f.length()];
            try (java.io.InputStream in = new java.io.FileInputStream(f)) {
                int off = 0, n;
                while (off < buf.length && (n = in.read(buf, off, buf.length - off)) > 0) off += n;
            }
            JSONArray arr = new JSONObject(new String(buf, "UTF-8")).optJSONArray("events");
            if (arr == null) return;
            int from = Math.max(0, arr.length() - MAX_EVENTS);
            synchronized (EVENTS) {
                if (!EVENTS.isEmpty()) return;
                for (int i = from; i < arr.length(); i++) {
                    JSONObject e = arr.optJSONObject(i);
                    if (e == null) continue;
                    EVENTS.addLast(new String[]{
                            e.optString("t"), e.optString("kind"), e.optString("text")});
                }
            }
        } catch (Throwable ignore) { }
    }

    private static JSONObject build(Context c) {
        JSONObject o = new JSONObject();
        try {
            ensureLoaded();
            o.put("enabled", enabled(c));
            o.put("updated", new SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(new Date()));

            JSONObject app = new JSONObject();
            try {
                android.content.pm.PackageInfo pi =
                        c.getPackageManager().getPackageInfo(c.getPackageName(), 0);
                app.put("version", pi.versionName);
                app.put("code", pi.versionCode);
            } catch (Throwable ignore) { }
            o.put("app", app);

            JSONObject dev = new JSONObject();
            dev.put("model", Build.MANUFACTURER + " " + Build.MODEL);
            dev.put("android", Build.VERSION.RELEASE);
            o.put("device", dev);

            JSONObject st = new JSONObject();
            try {
                st.put("containerReady", Env.isInstalled(Env.base(c)));
                st.put("dshUrl", String.valueOf(DshService.getUrl()));
                st.put("kernel", String.valueOf(KernelUpgrade.installedVersion(c)));
                st.put("workspace", Env.WORKSPACE);
                st.put("sessions", countSessions(c));
            } catch (Throwable ignore) { }
            o.put("state", st);

            JSONArray arr = new JSONArray();
            synchronized (EVENTS) {
                for (String[] e : EVENTS) {
                    JSONObject j = new JSONObject();
                    j.put("t", e[0]);
                    j.put("kind", e[1]);
                    j.put("text", e[2]);
                    arr.put(j);
                }
            }
            o.put("events", arr);
        } catch (Throwable ignore) { }
        return o;
    }

    private static String renderMd(JSONObject o) {
        StringBuilder sb = new StringBuilder();
        sb.append("# Tdsh Surface（宿主状态投影）\n\n");
        sb.append("开关：").append(o.optBoolean("enabled", false) ? "已开启" : "已关闭").append('\n');
        sb.append("更新：").append(o.optString("updated")).append("\n\n");
        JSONObject app = o.optJSONObject("app");
        if (app != null) {
            sb.append("- App：").append(app.optString("version"))
              .append("（versionCode ").append(app.optInt("code")).append("）\n");
        }
        JSONObject dev = o.optJSONObject("device");
        if (dev != null) {
            sb.append("- 设备：").append(dev.optString("model")).append(" / Android ")
              .append(dev.optString("android")).append('\n');
        }
        JSONObject st = o.optJSONObject("state");
        if (st != null) {
            sb.append("- 容器就绪：").append(st.optBoolean("containerReady")).append('\n');
            sb.append("- 内核：").append(st.optString("kernel")).append('\n');
            sb.append("- DSH：").append(maskUrl(st.optString("dshUrl"))).append('\n');
            sb.append("- 工作区：").append(st.optString("workspace")).append('\n');
            sb.append("- 会话数：").append(st.optInt("sessions")).append('\n');
        }
        JSONArray arr = o.optJSONArray("events");
        if (arr != null && arr.length() > 0) {
            sb.append("\n## 最近动作（新的在最后）\n");
            for (int i = 0; i < arr.length(); i++) {
                JSONObject e = arr.optJSONObject(i);
                if (e == null) continue;
                sb.append("- `").append(e.optString("t")).append("` [")
                  .append(e.optString("kind")).append("] ")
                  .append(e.optString("text")).append('\n');
            }
        }
        return sb.toString();
    }

    /**
     * 投影文件里的 DSH 地址**抹掉 token**（2026-11-09 用户报告 P0-2）。
     *
     * <p>surface.md / surface.json 落在 /sdcard/.dsh-phone —— 共享存储，任何有
     * 存储权限的应用都能读。而 DSH 的地址形如
     * {@code http://127.0.0.1:3080/?token=qH4mJk...}：拿到 token 就能连本机 3080
     * 控制 DSH（等于交出会话控制权）。投影只需要告诉人"服务在哪、是否就绪"，
     * 不需要 token，所以这里只保留 host:port 与路径。
     */
    private static String maskUrl(String url) {
        if (url == null || url.isEmpty()) return "";
        return url.replaceAll("(?i)([?&](token|t|key|sig)=)[^&\\s]+", "$1****");
    }

    private static int countSessions(Context c) {
        try {
            File d = new File(Env.base(c), "rootfs/root/.dsh/sessions");
            String[] a = d.list();
            return a == null ? 0 : a.length;
        } catch (Throwable t) {
            return -1;
        }
    }
}
