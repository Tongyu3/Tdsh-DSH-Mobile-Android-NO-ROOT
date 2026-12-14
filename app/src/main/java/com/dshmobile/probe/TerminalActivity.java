package com.dshmobile.probe;

import android.app.Activity;
import android.app.AlertDialog;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.InputType;
import android.view.Gravity;
import android.view.ViewGroup;
import android.view.inputmethod.EditorInfo;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * 「容器终端」：在手机上直接敲容器里的命令。
 *
 * <h3>为什么用户会想要它</h3>
 * 这个 App 的价值全在容器里（Node、DSH 内核、插件、工作区文件），
 * 但以前想看容器里到底什么样，只有两条路：DSH 里让 agent 跑命令（要消耗对话、还要模型配合），
 * 或者插电脑 adb 进去。前者绕、后者要电脑 —— 所以给一个自己的终端。
 *
 * <h3>它是怎么跑的（重要，别再踩坑）</h3>
 * 每个命令都是**新起一个 proot 会话**（{@code Env.execInContainer}），以 root 身份、
 * 工作目录 /root、{@code bash -lc} 执行 —— 也就是说它和正在跑的 DSH **不是同一个进程**，
 * 只是共享同一份 rootfs。因此：
 * <ul>
 *   <li>读类命令（ls/cat/ps/df/node -v）随便跑，互不影响；</li>
 *   <li>**写类命令要当心**：`npm install`、`dsh plugin add` 这类会同时改容器文件的操作，
 *       和正在运行的 DSH 抢同一份文件，建议先停掉 DSH（App 里"停止"）再跑；</li>
 *   <li>命令有超时上限（默认 60 秒），到点会被杀掉并把已产生的输出留下。</li>
 * </ul>
 *
 * <h3>为什么界面这么朴素</h3>
 * 终端这东西的体验就在于"输出不被 UI 抢走"：所以输出区**单独滚动**、自动贴底、
 * 可长按复制；输入区固定一行带「执行」；上面一排常用命令省得每次手打。
 * 刻意不做 ANSI 颜色、不做交互式程序（vi/top 这类需要 TTY，这里给不了）。
 */
public class TerminalActivity extends Activity {

    private final ExecutorService io = Executors.newSingleThreadExecutor();
    private final Handler ui = new Handler(Looper.getMainLooper());
    private final List<String> history = new ArrayList<>();

    private TextView out;
    private ScrollView outScroll;
    private EditText input;
    private int historyPos = -1;
    private boolean busy = false;
    private final java.util.concurrent.atomic.AtomicReference<Process> activeProc =
            new java.util.concurrent.atomic.AtomicReference<>(null);

    /** 命令超时：给足 npm 之类慢命令的时间，又不至于卡死界面。 */
    private static final long TIMEOUT_MS = 60_000L;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        // 跟随 DSH 主题：必须在建任何 View 之前设定，
        // 否则会拿到上一个页面留下的颜色。
        Ui.applyTheme(this);
        Ui.applySystemBars(this);
        LinearLayout root = Ui.scaffold(this, "容器终端", "在容器里以 root 身份直接敲命令", v -> finish());

        // ── 说明 ──
        root.addView(Ui.card(this, null,
                (Env.IS_SU
                        ? "当前为 Tdsh—su 零 proot 直跑终端（工作目录 $HOME，与 DSH 共用同一套 glibc 与 Node 运行时）。\n"
                        : "命令在容器里以 root 身份执行（工作目录 /root），和 DSH 用的是同一份 rootfs。\n")
                        + "· 只读命令随便跑；会改容器的命令（npm install / dsh plugin add）建议先停掉 DSH 再跑；\n"
                        + "· 每条命令最多跑 " + (TIMEOUT_MS / 1000) + " 秒，执行中可随时点「中止」结束；\n"
                        + "· 不支持交互式程序（vi / top 这类需要 TTY 的），要退出请按返回键。"));

        // ── 手动重启 DSH（2026-11-27 取消自动重启，由用户手动控制）──
        LinearLayout cCtl = Ui.card(this, "🔄 DSH 容器控制",
                "已取消后台自动重启（不会再打断长任务或反复拉起）。需要重启容器或更新配置后生效，请点下方按钮手动重启。");
        cCtl.addView(Ui.button(this, "手动重启 DSH", true, v -> {
            DshService.requestManualRestart(this);
            out.append("\n$ 手动重启 DSH\n已发送手动重启指令，正在重新拉起容器（约十余秒）…\n");
            outScroll.post(() -> outScroll.fullScroll(ScrollView.FOCUS_DOWN));
            Toast.makeText(this, "已触发手动重启 DSH…", Toast.LENGTH_SHORT).show();
        }));
        root.addView(cCtl);

        // ── 一键修复（放在最上面：容器真坏了的时候，用户第一眼要能看到它）──
        LinearLayout cFix = Ui.card(this, "🛠 一键修复容器",
                "容器不对劲（命令失败、插件失灵、连不上、内核报错）时先点这里。\n"
                        + "· 动手前会自动备份历史对话到 " + Env.SHARED_DIR + "/backup/；\n"
                        + "· 自动修复运行时、可执行权限、实时 DNS、预加载脚本、0.3.x 内核热修补（order 缺陷）与全部钩子探针；\n"
                        + "· 配置损坏时从健康快照回滚；\n"
                        + "· 「深度修复」额外重建内核：优先本地快照 / 离线包，不行则用纯 Java 零 SIGBUS 引擎原地重装。");
        cFix.addView(Ui.button(this, "一键修复容器（快，不联网）", true,
                v -> confirmRepair(false)));
        cFix.addView(Ui.button(this, "深度修复：内核也能修（不联网优先）", false,
                v -> confirmRepair(true)));
        cFix.addView(Ui.button(this, "只体检：看看钩子断没断（不改任何东西）", false,
                v -> doCheck()));
        root.addView(cFix);

        // ── 输出区 ──
        LinearLayout cOut = Ui.card(this, "输出", null);
        out = new TextView(this);
        out.setTextSize(11.5f);
        out.setTextColor(Ui.TEXT);
        out.setTypeface(android.graphics.Typeface.MONOSPACE);
        out.setTextIsSelectable(true);
        out.setLineSpacing(Ui.dp(this, 2), 1f);
        String initVer = KernelUpgrade.installedVersion(this);
        String initUrl = DshService.getUrl();
        out.setText("[" + (Env.IS_SU ? "Tdsh—su 零 proot" : "Tdsh proot")
                + " · 内核 " + (initVer == null ? "未检测到" : initVer)
                + " · DSH " + (initUrl != null ? "运行中 " + initUrl : DshService.getState()) + "]\n"
                + "可直接点下方常用命令测试，或输入任意 shell 命令执行。\n");
        outScroll = new ScrollView(this);
        outScroll.addView(out);
        LinearLayout.LayoutParams olp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, Ui.dp(this, 320));
        outScroll.setLayoutParams(olp);
        outScroll.setBackground(Ui.inputBg(this));
        int p = Ui.dp(this, 10);
        outScroll.setPadding(p, p, p, p);
        cOut.addView(outScroll);
        cOut.addView(Ui.button(this, "复制输出", false, v -> {
            android.content.ClipboardManager cm = (android.content.ClipboardManager)
                    getSystemService(CLIPBOARD_SERVICE);
            cm.setPrimaryClip(android.content.ClipData.newPlainText("terminal", out.getText()));
            Toast.makeText(this, "已复制", Toast.LENGTH_SHORT).show();
        }));
        cOut.addView(Ui.button(this, "清屏", false, v -> out.setText("")));
        root.addView(cOut);

        // ── 输入 ──
        LinearLayout cIn = Ui.card(this, "命令", null);
        input = new EditText(this);
        input.setHint(Env.IS_SU ? "例如：ls -la \"$HOME\"" : "例如：ls -la /root");
        input.setTextSize(13f);
        input.setTextColor(Ui.TEXT);
        input.setHintTextColor(Ui.SUB);
        input.setBackground(Ui.inputBg(this));      // 底色随主题（原来吃系统默认下划线）
        input.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        input.setTypeface(android.graphics.Typeface.MONOSPACE);
        input.setImeOptions(EditorInfo.IME_ACTION_GO);
        input.setOnEditorActionListener((v, actionId, ev) -> {
            if (actionId == EditorInfo.IME_ACTION_GO) { run(input.getText().toString()); return true; }
            return false;
        });
        cIn.addView(input);
        LinearLayout btns = new LinearLayout(this);
        btns.setOrientation(LinearLayout.HORIZONTAL);
        btns.setGravity(Gravity.CENTER_VERTICAL);
        btns.addView(Ui.inlineButton(this, "执行", true, v -> run(input.getText().toString())));
        TextView prev = Ui.inlineButton(this, "上一条", false, v -> {
            if (history.isEmpty()) return;
            historyPos = Math.max(0, Math.min(history.size() - 1, historyPos < 0 ? history.size() - 1 : historyPos - 1));
            input.setText(history.get(historyPos));
            input.setSelection(input.getText().length());
        });
        btns.addView(prev);
        TextView stop = Ui.inlineButton(this, "中止", false, v -> {
            Process proc = activeProc.getAndSet(null);
            if (proc != null) {
                try { proc.destroy(); } catch (Throwable ignore) { }
                append("\n[已手动中止当前命令]\n");
                Toast.makeText(this, "已中止命令", Toast.LENGTH_SHORT).show();
            } else {
                Toast.makeText(this, "当前没有运行中的命令", Toast.LENGTH_SHORT).show();
            }
        });
        btns.addView(stop);
        cIn.addView(btns);
        root.addView(cIn);

        // ── 常用命令 ──
        LinearLayout cQ = Ui.card(this, "常用", null);
        for (String[] q : QUICK) {
            cQ.addView(Ui.row(this, q[0], q[1], v -> {
                input.setText(q[2]);
                input.setSelection(input.getText().length());
                run(q[2]);
            }));
        }
        root.addView(cQ);
    }

    /** 一排"点一下就懂"的常用命令：名字 / 说明 / 实际命令。 */
    private static final String[][] QUICK = {
            {"容器版本", "node 与 DSH 内核版本", "node -v && dsh --version"},
            {"工作目录", "主目录里有什么", Env.IS_SU ? "ls -la \"$HOME\"" : "ls -la /root"},
            {"系统信息", "内核、内存、磁盘占用", "uname -a; (free -m 2>/dev/null || free 2>/dev/null); df -h ."},
            {"DSH 进程", "dsh 是否在跑", "(ps -A -o PID,ARGS 2>/dev/null || ps -ef 2>/dev/null || ps) | grep -v grep | grep -iE 'dsh|node' | head -12"},
            {"已装插件", "profile 里装了哪些插件", Env.IS_SU ? "ls \"$DSH_HOME/profiles/web/node_modules\" 2>/dev/null | head -30" : "ls /root/.dsh/profiles/web/node_modules 2>/dev/null | head -30"},
            {"网络自检", "验证容器内 Node DNS 与外网连通性", "node -e \"fetch('https://registry.npmmirror.com/').then(r=>console.log('网络正常 HTTP',r.status)).catch(e=>{console.error('连接失败:',e.message);process.exit(1)})\""},
    };

    // ── 一键修复 ──────────────────────────────────────────────

    /**
     * 修复前的确认框：把"会动什么、不会动什么"和盘托出。
     *
     * <p>这个项目的用户里有人被"更新完历史没了"伤过，所以这里必须写明：
     * 修复**只碰环境层**，历史对话只会被**复制**一份出去，不会被删改。
     */
    private void confirmRepair(final boolean deep) {
        if (busy) {
            Toast.makeText(this, "有命令/修复正在跑，等它结束", Toast.LENGTH_SHORT).show();
            return;
        }
        final String msg = deep
                ? "会做两段：\n"
                  + "① 环境体检与修复（同「一键修复」，含钩子与探针）；\n"
                  + "② 内核：**先用健康快照整棵换回（不联网、不跑 npm）**，"
                  + "换不回来才联网装 npm 上的最新（不锁版本）。\n\n"
                  + "内核那段可能几分钟，过程中别锁屏。\n\n"
                  + "不会动的：历史对话、API Key、你自己的文件和插件。\n"
                  + "动手前会先把历史对话备份到 " + Env.SHARED_DIR + "/backup/。"
                : "会依次检查并修复：运行时、目录权限、实时 DNS、预加载脚本、0.3.x 内核热修补、钩子与探针、工作区，"
                  + "最后重启 dsh 并等它真的就绪。\n\n"
                  + "钩子与探针 = 自带插件及其注册、AGENTS.md、phone 命令、手机桥挂载点、"
                  + "Surface 投影、虚拟屏 token —— 这些被改坏时会自动接回。\n\n"
                  + "不会动的：历史对话、API Key、你自己的文件和插件。\n"
                  + "动手前会先把历史对话备份到 " + Env.SHARED_DIR + "/backup/。\n\n"
                  + "不联网，一般 10~30 秒（最后会等 dsh 起来）。";
        new AlertDialog.Builder(this)
                .setTitle(deep ? "深度修复（内核也能修）" : "一键修复容器")
                .setMessage(msg)
                .setPositiveButton("开始", (d, w) -> doRepair(deep))
                .setNegativeButton("取消", null)
                .show();
    }

    /** 只体检：把钩子/探针逐项验一遍，全程只读、不写盘、不重启。 */
    private void doCheck() {
        if (busy) {
            Toast.makeText(this, "有命令/修复正在跑，等它结束", Toast.LENGTH_SHORT).show();
            return;
        }
        busy = true;
        append("\n==== 钩子与探针体检（只读，不改任何东西）====\n");
        io.execute(() -> {
            try {
                final Hooks.Report r = Hooks.check(this);
                final List<String> lines = r.lines();
                for (String l : Healthy.status(this)) lines.add(1, "📦 " + l);
                ui.post(() -> {
                    for (String l : lines) append(l + "\n");
                    busy = false;
                });
            } catch (Throwable t) {
                ui.post(() -> {
                    append("[体检异常] " + t + "\n");
                    busy = false;
                });
            }
        });
    }

    /** 真正执行：在 io 线程跑，行级输出贴到输出区。 */
    private void doRepair(final boolean deep) {
        busy = true;
        append("\n");
        io.execute(() -> {
            ContainerRepair.Summary s;
            try {
                s = ContainerRepair.run(this, deep, line -> ui.post(() -> append(line + "\n")));
            } catch (Throwable t) {
                ui.post(() -> {
                    append("[修复异常] " + t + "\n");
                    busy = false;
                });
                return;
            }
            final ContainerRepair.Summary r = s;
            ui.post(() -> {
                busy = false;
                Surface.emitAndFlush(this, "repair", (deep ? "深度修复：" : "一键修复：") + r.oneLine());
                Toast.makeText(this,
                        r.containerOk ? "修复完成，容器可用" : "修复完成，但容器仍不可用",
                        Toast.LENGTH_LONG).show();
            });
        });
    }

    // ── 执行 ──────────────────────────────────────────────────

    private void run(String raw) {
        final String cmd = raw == null ? "" : raw.trim();
        if (cmd.isEmpty()) return;
        if (busy) { Toast.makeText(this, "上一条还在跑，等一下", Toast.LENGTH_SHORT).show(); return; }
        busy = true;
        history.add(cmd);
        historyPos = -1;
        input.setText("");

        append("$ " + cmd + "\n");
        // Surface 投影：让容器里的 AI 知道"用户在终端里跑了什么"，排查时这是关键线索
        Surface.emitAndFlush(this, "terminal", cmd);
        final StringBuilder buf = new StringBuilder();
        io.execute(() -> {
            try {
                /*
                 * onLine 回调发生在**读线程**上，不能碰 UI —— 所以先攒进 buffer，
                 * 再按行 post 到主线程（每行一次 post，命令输出多时也不会卡）。
                 */
                Env.ExecResult res = Env.execInContainerDetailed(this, cmd, TIMEOUT_MS, line -> {
                    synchronized (buf) { buf.append(line).append('\n'); }
                    final String l = line;
                    ui.post(() -> append(l + "\n"));
                }, activeProc);
                final String tail;
                if (res == null) {
                    tail = "\n[执行失败：未获取到进程结果]\n";
                } else if (res.timedOut) {
                    tail = "\n[" + res.error + " —— 已产生的输出在上面]\n";
                } else if (res.error != null) {
                    tail = "\n[容器执行异常：" + res.error + " —— 请先点上方「一键修复容器」]\n";
                } else if ((res.output == null || res.output.isEmpty()) && res.exitCode == 0) {
                    tail = "[完成 · 退出码 0（无输出）]\n";
                } else if (res.exitCode != 0) {
                    tail = "[结束 · 退出码 " + res.exitCode + "]\n";
                } else {
                    tail = "[完成 · 退出码 0]\n";
                }
                ui.post(() -> { append(tail); busy = false; });
            } catch (Throwable t) {
                ui.post(() -> { append("[失败] " + t + "\n"); busy = false; });
            }
        });
    }

    /** 追加输出并贴到底部（不贴底的话用户要自己往下拉，体验很差）。 */
    private void append(String s) {
        out.append(s);
        outScroll.post(() -> outScroll.fullScroll(ScrollView.FOCUS_DOWN));
    }

    @Override
    protected void onDestroy() {
        Process p = activeProc.getAndSet(null);
        if (p != null) {
            try { p.destroy(); } catch (Throwable ignore) { }
        }
        io.shutdownNow();
        super.onDestroy();
    }
}
