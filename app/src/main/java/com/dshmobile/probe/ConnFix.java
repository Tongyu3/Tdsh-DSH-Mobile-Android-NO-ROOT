package com.dshmobile.probe;

import android.content.Context;
import android.util.Log;

import java.io.BufferedReader;
import java.io.File;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.net.URL;

/**
 * 「修复连接」—— 手机控制 / 工作区连不上时的一键自检 + 重连。
 *
 * <h3>为什么需要它（2026-10-28 用户反馈）</h3>
 * 用户原话："与工作区的连接总是丢失"。这个"连接"实际是两条腿：
 * <ol>
 *   <li><b>手机控制桥</b>：App 进程里 127.0.0.1:3099 上的一个 HTTP 服务，
 *       容器里的 {@code phone} 命令拿 token 调它（点界面、发通知、读剪贴板…）；</li>
 *   <li><b>工作区挂载</b>：容器里的 {@code /root} 是 proot 把手机上的
 *       {@code /sdcard/dsh} 绑进去的。dsh 进程一旦被系统杀掉过、或者启动时
 *       挂载没成功，文件侧栏就会一直转圈 / 报连不上。</li>
 * </ol>
 * 这两处坏掉时，界面上只有一个"转圈"，用户能做的只有划掉 App 重开 ——
 * 甚至更糟：以为要重新初始化。
 *
 * <h3>这个类做什么</h3>
 * 依次检查并修复（**全程不碰会话**：只动网络端口、token 文件、挂载目录）：
 * <ol>
 *   <li>控制桥在不在监听；不在就重启它；再用真 HTTP 请求验一次（不只是看端口）；</li>
 *   <li>token 文件重写一份 —— 容器里读的是这个文件，两边不一致就是 403；</li>
 *   <li>工作区目录存在且可写；缺了就建；</li>
 *   <li>容器里 {@code /root} 能不能读写（挂没挂上）；</li>
 *   <li>最后交给调用方重启 dsh —— 设 {@code DshService.requestRestart()}。</li>
 * </ol>
 * 每一步都出一行结论，用户/开发者能直接看出是哪一段坏了。
 */
final class ConnFix {

    private static final String TAG = "DSH_CONNFIX";

    private ConnFix() { }

    interface Cb {
        /** @param report 多行报告；@param ok 是否全部通过 */
        void done(String report, boolean ok);
    }

    /** 后台跑完整套检查 + 修复，结果回主线程。 */
    static void run(final Context ctx, final Cb cb) {
        final Context app = ctx.getApplicationContext();
        new Thread(() -> {
            StringBuilder sb = new StringBuilder();
            boolean ok = true;
            try {
                ok &= bridge(app, sb);
                ok &= token(app, sb);
                ok &= workspace(app, sb);
                ok &= mount(app, sb);
            } catch (Throwable t) {
                Log.w(TAG, "修复连接异常", t);
                sb.append("❌ 修复过程异常：").append(t).append('\n');
                ok = false;
            }
            final String report = sb.toString();
            final boolean allOk = ok;
            /*
             * ★ 回调必须切回主线程（2026-10-28 真机闪退）。
             *
             * 这里原来直接在工作线程里调 cb.done(...)，而调用方（设置页）在回调里
             * 弹 AlertDialog —— 在非 UI 线程建 Window 会直接
             * CalledFromWrongThreadException / BadTokenException，表现就是"一点就闪退"。
             * 所有界面动作统一由这里 post 回主线程，调用方不用再关心线程。
             */
            final Cb fcb = cb;
            new android.os.Handler(android.os.Looper.getMainLooper()).post(() -> {
                if (fcb != null) {
                    try {
                        fcb.done(report, allOk);
                    } catch (Throwable t) {
                        Log.w(TAG, "回调失败", t);
                    }
                }
            });
        }, "conn-fix").start();
    }

    // ① 控制桥：在不在监听 → 不在就重启 → 真发一个 HTTP 验
    private static boolean bridge(Context c, StringBuilder sb) {
        boolean alive = portOpen();
        sb.append(alive ? "✅ 控制桥：在监听 127.0.0.1:" : "⚠️ 控制桥：没在监听 127.0.0.1:")
          .append(PhoneBridge.PORT).append('\n');
        if (!alive) {
            PhoneBridge.restart(c);
            sb.append("   → 已重新拉起控制桥\n");
        }
        String err = ping(c);
        if (err == null) {
            sb.append("✅ 控制桥自检：/status 正常响应\n");
            return true;
        }
        // 端口开着但请求不通：再重启一次（可能是上一次的线程卡死了）
        sb.append("⚠️ 控制桥请求失败：").append(err).append("\n   → 重启后重试\n");
        PhoneBridge.restart(c);
        err = ping(c);
        if (err == null) {
            sb.append("✅ 控制桥自检：重启后正常\n");
            return true;
        }
        sb.append("❌ 控制桥仍不可用：").append(err).append('\n');
        return false;
    }

    // ② token 文件：容器里读的就是它，两边不一致就是 403
    private static boolean token(Context c, StringBuilder sb) {
        try {
            String dir = PhoneBridge.tokenDir(c);
            File f = new File(dir, "token");
            String want = PhoneBridge.token(c);
            if (!f.isFile()) {
                sb.append("❌ token 文件写不出来：").append(f.getAbsolutePath()).append('\n');
                return false;
            }
            String have = readSmall(f);
            if (have == null || !have.trim().equals(want)) {
                sb.append("⚠️ token 文件内容不一致 → 已重写\n");
                PhoneBridge.tokenDir(c);
                have = readSmall(f);
            }
            boolean same = have != null && have.trim().equals(want);
            sb.append(same ? "✅ token 文件：与 App 一致\n" : "❌ token 文件：重写后仍不一致\n");
            return same;
        } catch (Throwable t) {
            sb.append("❌ token 检查失败：").append(t).append('\n');
            return false;
        }
    }

    // ③ 工作区目录（手机共享存储）
    private static boolean workspace(Context c, StringBuilder sb) {
        try {
            File ws = new File(Env.WORKSPACE);
            if (!ws.isDirectory() && !ws.mkdirs()) {
                sb.append("❌ 工作区目录建不出来：").append(Env.WORKSPACE)
                  .append("（多半是「所有文件访问权限」没了）\n");
                return false;
            }
            File probe = new File(ws, ".tdsh-conn-test");
            java.io.FileOutputStream os = new java.io.FileOutputStream(probe);
            try { os.write("ok".getBytes("UTF-8")); } finally { os.close(); }
            boolean rw = probe.delete();
            sb.append(rw ? "✅ 工作区：" : "⚠️ 工作区可写但删不掉探测文件：")
              .append(Env.WORKSPACE).append('\n');
            return true;
        } catch (Throwable t) {
            sb.append("❌ 工作区不可写：").append(t).append('\n');
            return false;
        }
    }

    // ④ 容器里的 /root（= 手机工作区）能不能读写
    private static boolean mount(Context c, StringBuilder sb) {
        String script = "if [ -d /root ]; then "
                + "  touch /root/.tdsh-conn-test 2>/dev/null && "
                + "  (ls /root >/dev/null 2>&1) && "
                + "  rm -f /root/.tdsh-conn-test && echo MOUNT_OK || echo MOUNT_RO; "
                + "else echo MOUNT_MISSING; fi";
        String out = Env.execInContainer(c, script, 60 * 1000L, null);
        if (out == null) {
            sb.append("❌ 容器里的 /root 检查超时（容器可能没起来）\n");
            return false;
        }
        if (out.contains("MOUNT_OK")) {
            sb.append("✅ 容器内 /root：可读写（工作区已挂上）\n");
            return true;
        }
        if (out.contains("MOUNT_RO")) {
            sb.append("⚠️ 容器内 /root 只读（挂载掉了一半）→ 重启 dsh 会重新挂\n");
            return false;
        }
        sb.append("❌ 容器内 /root 不存在 → 需要重建容器\n");
        return false;
    }

    // ── 小工具 ──────────────────────────────────────────────

    private static boolean portOpen() {
        Socket s = new Socket();
        try {
            s.connect(new InetSocketAddress("127.0.0.1", PhoneBridge.PORT), 800);
            return true;
        } catch (Throwable t) {
            return false;
        } finally {
            try { s.close(); } catch (Throwable ignore) { }
        }
    }

    /** 真发一个 /status 请求；返回 null 表示通，否则是原因。 */
    private static String ping(Context c) {
        try {
            URL u = new URL("http://127.0.0.1:" + PhoneBridge.PORT + "/status?token="
                    + PhoneBridge.token(c));
            HttpURLConnection conn = (HttpURLConnection) u.openConnection();
            conn.setConnectTimeout(3000);
            conn.setReadTimeout(5000);
            int code = conn.getResponseCode();
            if (code == 200) {
                // 读掉 body，避免连接池里挂着半截
                BufferedReader br = new BufferedReader(
                        new InputStreamReader(conn.getInputStream(), "UTF-8"));
                try { while (br.readLine() != null) { /* drain */ } } finally { br.close(); }
                return null;
            }
            return "HTTP " + code;
        } catch (Throwable t) {
            return t.getClass().getSimpleName() + (t.getMessage() == null ? "" : "：" + t.getMessage());
        }
    }

    private static String readSmall(File f) {
        try {
            java.io.FileInputStream in = new java.io.FileInputStream(f);
            try {
                byte[] b = new byte[256];
                int n = in.read(b);
                return n <= 0 ? "" : new String(b, 0, n, "UTF-8");
            } finally { in.close(); }
        } catch (Throwable t) {
            return null;
        }
    }
}
