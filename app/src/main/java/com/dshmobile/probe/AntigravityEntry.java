package com.dshmobile.probe;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.net.Uri;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.text.InputType;
import android.view.View;
import android.view.WindowManager;
import android.widget.EditText;
import android.widget.Toast;

import java.io.File;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Antigravity owns the session. No credential is exported to a Tdsh model route. */
final class AntigravityEntry {
    private static final String WEB = "https://antigravity.google.com/";
    private static final String STUDIO = "https://aistudio.google.com/apikey";
    private static final String[] PATHS = {
            "/root/.local/bin/agy", "/root/.antigravity/bin/agy",
            "/root/antigravity/cli/agy", "/usr/local/bin/agy", "/usr/bin/agy"
    };
    private static final AtomicBoolean ACTIVE = new AtomicBoolean();

    private AntigravityEntry() { }

    static void show(Activity a) {
        String path = find(a);
        boolean compat = !RuntimeRegistry.current(a).usesBareHostPaths();
        boolean available = compat && path != null;
        String info = "Antigravity 在官方工具中运行，登录不会为 DSH 解锁 Gemini 模型。"
                + "要在原对话中使用 Gemini，请在 AI Studio 获取 API 密钥。\n\n";
        if (path == null) {
            info += "未找到可直接运行的 agy。若已自行安装，请使用支持交互的终端运行 agy login。";
        } else {
            info += "检测到 " + path + "。";
            if (!compat) info += "请切换到兼容模式后重试，或在交互终端运行 agy login。";
        }
        AlertDialog.Builder dialog = Panels.alert(a).setTitle("Antigravity 独立登录").setMessage(info)
                .setPositiveButton("打开官方网页", (d, w) -> open(a, WEB))
                .setNeutralButton("AI Studio", (d, w) -> open(a, STUDIO));
        if (available) dialog.setNegativeButton("CLI 登录", (d, w) -> confirm(a, path));
        dialog.show();
    }

    private static String find(Activity a) {
        try {
            File root = new File(Env.base(a), "rootfs").getCanonicalFile();
            if (!root.getPath().startsWith(a.getFilesDir().getCanonicalPath() + File.separator)) return null;
            File home = new File(root, "root");
            if (!home.isDirectory() || !home.equals(home.getCanonicalFile())) return null;
            for (String path : PATHS) {
                File f = new File(root, path.substring(1));
                if (f.isFile() && f.canExecute() && f.equals(f.getCanonicalFile())) return path;
            }
        } catch (Exception ignored) { }
        return null;
    }

    private static boolean open(Activity a, String url) {
        try {
            a.startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(url)).addCategory(Intent.CATEGORY_BROWSABLE));
            return true;
        } catch (RuntimeException ignored) {
            Toast.makeText(a, "请先设置系统浏览器", Toast.LENGTH_LONG).show();
            return false;
        }
    }

    private static void confirm(Activity a, String path) {
        Panels.alert(a).setTitle("确认官方 CLI 来源")
                .setMessage("将运行 " + path + "\n\nTdsh 无法验证文件来源。仅当你亲自安装了可信的原版 agy 时继续。"
                        + "登录由系统浏览器与 CLI 完成。只输入本次官方页面生成的授权码。")
                .setPositiveButton("确认并登录", (d, w) -> new Attempt(a, path, false).start())
                .setNeutralButton("检查状态", (d, w) -> new Attempt(a, path, true).start())
                .setNegativeButton("取消", null).show();
    }

    private static final class Attempt {
        final Activity a;
        final String path;
        final boolean status;
        final Handler ui = new Handler(Looper.getMainLooper());
        final AtomicBoolean ended = new AtomicBoolean();
        volatile Process proc;
        AlertDialog dialog;
        EditText code;

        Attempt(Activity a, String path, boolean status) {
            this.a = a;
            this.path = path;
            this.status = status;
        }

        void start() {
            if (!ACTIVE.compareAndSet(false, true)) {
                Toast.makeText(a, "正在处理另一次 CLI 登录", Toast.LENGTH_SHORT).show();
                return;
            }
            code = new EditText(a);
            code.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
            code.setHint("一次性授权码");
            code.setSaveEnabled(false);
            if (Build.VERSION.SDK_INT >= 26) code.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO);
            code.setVisibility(View.GONE);
            dialog = Panels.alert(a).setTitle("Antigravity CLI").setMessage("正在等待官方 CLI 响应…")
                    .setView(code).setPositiveButton("交给 CLI", null)
                    .setNegativeButton("取消", null).create();
            if (dialog.getWindow() != null) dialog.getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
            dialog.setOnDismissListener(d -> finish(null));
            dialog.show();
            dialog.getButton(-1).setVisibility(View.GONE);
            ui.postDelayed(() -> finish("CLI 响应超时，已停止。"), status ? 15000L : 180000L);
            new Thread(this::run, "agy-login").start();
        }

        private void run() {
            try {
                if (ended.get() || !path.equals(find(a)) || RuntimeRegistry.current(a).usesBareHostPaths()) {
                    throw new IllegalStateException();
                }
                File base = Env.base(a);
                String lib = Env.prepareProot(a, base);
                // Never source the normal shell environment or mount shared storage/phone bridge.
                ProcessBuilder pb = Env.buildProcess(base, new String[]{
                        new File(base, "proot").getPath(), "-r", new File(base, "rootfs").getPath(),
                        "-0", "-w", "/root", "--kill-on-exit", "-b", "/dev", "-b", "/proc",
                        "/usr/bin/env", "-i", "HOME=/root", "PATH=/usr/local/bin:/usr/bin:/bin",
                        "LANG=C.UTF-8", "NO_COLOR=1", path, "login", status ? "--status" : "--no-browser"
                }, lib);
                Map<String, String> env = pb.environment();
                env.clear();
                env.put("LD_LIBRARY_PATH", lib);
                env.put("PROOT_TMP_DIR", new File(base, "tmp").getPath());
                env.put("PROOT_LOADER", new File(base, "libexec/loader").getPath());
                if (ended.get()) return;
                proc = pb.start();
                if (ended.get()) { proc.destroy(); return; }
                try (InputStreamReader reader = new InputStreamReader(proc.getInputStream(), StandardCharsets.UTF_8)) {
                    StringBuilder line = new StringBuilder();
                    boolean sent = false;
                    int ch;
                    while ((ch = reader.read()) >= 0 && !ended.get()) {
                        if (status || sent) continue;
                        if (ch != '\n' && ch != '\r') {
                            if (line.length() > 12000) throw new IllegalStateException();
                            line.append((char) ch);
                            continue;
                        }
                        Matcher link = Pattern.compile("https://accounts[.]google[.]com/[^\\s\\p{Cntrl}]+").matcher(line);
                        if (link.find()) {
                            String target = link.group();
                            sent = true;
                            ui.post(() -> prompt(target));
                        }
                        line.setLength(0);
                    }
                }
                int rc = proc.waitFor();
                ui.post(() -> finish(rc == 0 ? (status ? "官方 CLI 已登录。" : "官方 CLI 报告登录成功。")
                        : (status && rc == 1 ? "CLI 未确认登录，请检查安装与账号状态。" : "CLI 未完成登录，请在交互终端检查。")));
            } catch (Exception ignored) {
                ui.post(() -> finish("无法启动官方 CLI，请核对兼容模式和安装路径。"));
            }
        }

        private void prompt(String target) {
            if (ended.get() || a.isFinishing() || a.isDestroyed()) { finish(null); return; }
            if (!open(a, target)) { finish(null); return; }
            dialog.setMessage("在系统浏览器完成 Google 授权，然后把一次性授权码交给本次 CLI。");
            code.setVisibility(View.VISIBLE);
            dialog.getButton(-1).setVisibility(View.VISIBLE);
            dialog.getButton(-1).setOnClickListener(v -> {
                String value = code.getText().toString().trim();
                if (!value.matches("[!-~]{1,2048}")) { code.setError("请输入单行授权码"); return; }
                code.getText().clear();
                code.setVisibility(View.GONE);
                v.setVisibility(View.GONE);
                dialog.setMessage("正在等待官方 CLI 确认…");
                new Thread(() -> {
                    try (OutputStream out = proc.getOutputStream()) {
                        if (!ended.get()) out.write((value + "\n").getBytes(StandardCharsets.UTF_8));
                    } catch (Exception ignored) {
                        ui.post(() -> finish("CLI 已关闭，请重新登录。"));
                    }
                }, "agy-input").start();
            });
        }

        private void finish(String message) {
            if (!ended.compareAndSet(false, true)) return;
            ui.removeCallbacksAndMessages(null);
            code.getText().clear();
            if (proc != null) proc.destroy();
            ACTIVE.set(false);
            if (a.isFinishing() || a.isDestroyed()) return;
            if (dialog.isShowing()) dialog.dismiss();
            if (message != null) Toast.makeText(a, message, Toast.LENGTH_LONG).show();
        }
    }
}
