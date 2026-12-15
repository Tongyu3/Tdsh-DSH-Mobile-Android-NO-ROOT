package com.dshmobile.probe;

import android.app.Activity;
import android.app.AlertDialog;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import java.io.File;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * 「历史备份」页：一键把全部历史压成 zip、以及拆开还原。
 *
 * <h3>为什么单独一页</h3>
 * 会话只有一份，用户在意的就是"能不能带走、丢了能不能捡回来"。
 * 埋在设置的一个按钮里没人找得到，所以放到「手机权限 → 历史备份」这一层，
 * 页面上直接给三样东西：当前有多少会话、一键备份、备份列表（每项可还原/删除）。
 *
 * <h3>默认最保守的那条路</h3>
 * 还原默认是**合并**：容器里已经有的会话一律不动，只补备份里多出来的。
 * 要覆盖同名会话必须再选一次「覆盖」，而且还原前会自动把当前历史再压一份，
 * 出现意外还能反悔。这一页所有耗时动作都在后台线程跑，界面只负责显示进度与结果。
 */
public class HistoryBackupActivity extends Activity {

    private final ExecutorService io = Executors.newSingleThreadExecutor();
    private final Handler ui = new Handler(Looper.getMainLooper());

    private LinearLayout listBox;
    private TextView status;
    private TextView summary;
    private boolean busy = false;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        Ui.applyTheme(this);
        Ui.applySystemBars(this);
        LinearLayout root = Ui.scaffold(this, "历史备份", "一键压缩全部会话，随时拆开还原", v -> finish());

        // ── 当前状态 ──
        LinearLayout cInfo = Ui.card(this, "当前历史", null);
        summary = new TextView(this);
        summary.setTextSize(15f);
        summary.setTextColor(Ui.TEXT);
        summary.setLineSpacing(Ui.dp(this, 3), 1f);
        cInfo.addView(summary);
        root.addView(cInfo);

        // ── 一键备份 ──
        LinearLayout cAct = Ui.card(this, "备份",
                "把容器里的全部会话（含已归档）压成一个 zip，放到：\n"
                        + HistoryArchive.zipDir().getAbsolutePath() + "\n"
                        + "· 插电脑就能拷走，换机也能带过去；\n"
                        + "· 只读历史，不动容器里的任何东西。");
        cAct.addView(Ui.button(this, "一键备份历史（压缩）", true, v -> confirmBackup()));
        status = new TextView(this);
        status.setTextSize(12f);
        status.setTextColor(Ui.SUB);
        status.setPadding(0, Ui.dp(this, 8), 0, 0);
        status.setLineSpacing(Ui.dp(this, 2), 1f);
        cAct.addView(status);
        root.addView(cAct);

        // ── 备份列表 ──
        LinearLayout cList = Ui.card(this, "备份列表",
                "点一项可以「拆开还原」或「删除」。还原默认只补缺的，同名会话不覆盖。");
        archiveCount = Ui.badge(cList,"读取中");
        listBox = new LinearLayout(this);
        listBox.setOrientation(LinearLayout.VERTICAL);
        listBox.setLayoutParams(new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        cList.addView(listBox);
        root.addView(cList);
    }

    @Override
    protected void onResume() {
        super.onResume();
        refreshSummary();
        refreshList();
    }

    // ── 状态与列表 ────────────────────────────────────────────

    private TextView archiveCount;

    private void refreshSummary() {
        int n = HistoryArchive.leafSessions(new File(HistoryArchive.dotDsh(this), "sessions"));
        int a = HistoryArchive.leafSessions(new File(HistoryArchive.dotDsh(this), "dsh-session-archive"));
        summary.setText("活跃  " + n + "     ·     归档  " + a);
        archiveCount.setText(HistoryArchive.list().size() + " 份");
    }

    private void refreshList() {
        listBox.removeAllViews();
        List<HistoryArchive.Item> items = HistoryArchive.list();
        if (items.isEmpty()) {
            TextView empty = new TextView(this);
            empty.setText("还没有备份。点上面「一键备份历史」生成第一份。");
            empty.setTextColor(Ui.SUB);
            empty.setTextSize(13f);
            empty.setPadding(0, Ui.dp(this, 6), 0, Ui.dp(this, 6));
            listBox.addView(empty);
            return;
        }
        for (HistoryArchive.Item it : items) {
            if (listBox.getChildCount()>0) listBox.addView(Ui.divider(this));
            LinearLayout entry = Ui.item(this,"📂",Ui.ACCENT,it.title(),it.desc(),
                    Ui.pill(this,"还原",Ui.ACCENT),v -> openItem(it));
            entry.setPadding(0,Ui.dp(this,10),0,Ui.dp(this,10));
            Ui.itemRight(entry).setOnClickListener(v -> confirmRestore(it,false));
            listBox.addView(entry);
        }
    }

    // ── 备份 ─────────────────────────────────────────────────

    private void confirmBackup() {
        if (busy) { toast("上一个任务还在跑"); return; }
        int n = HistoryArchive.leafSessions(new File(HistoryArchive.dotDsh(this), "sessions"))
                + HistoryArchive.leafSessions(new File(HistoryArchive.dotDsh(this), "dsh-session-archive"));
        Panels.alert(this)
                .setTitle("一键备份历史")
                .setMessage("会把当前的 " + n + " 个会话（含归档）压成一个 zip：\n"
                        + HistoryArchive.zipDir().getAbsolutePath() + "\n\n"
                        + "· 不动容器里的任何数据；\n"
                        + "· 会话多的话要十几秒，别锁屏。")
                .setPositiveButton("开始备份", (d, w) -> doBackup())
                .setNegativeButton("取消", null)
                .show();
    }

    private void doBackup() {
        busy = true;
        status.setText("正在备份…\n");
        io.execute(() -> {
            String msg;
            try {
                HistoryArchive.Result r = HistoryArchive.backup(this,
                        line -> ui.post(() -> status.append(line + "\n")));
                msg = "已备份 " + r.sessions + " 个会话 / " + r.archived + " 个归档（"
                        + HistoryArchive.human(r.bytes) + "）\n→ " + r.file.getAbsolutePath();
                Surface.emitAndFlush(this, "app", "一键备份历史：" + r.file.getName());
            } catch (Throwable t) {
                msg = "备份失败：" + t;
            }
            final String m = msg;
            ui.post(() -> {
                busy = false;
                status.append("\n" + m + "\n");
                toast(m.startsWith("备份失败") ? "备份失败" : "备份完成");
                refreshSummary();
                refreshList();
            });
        });
    }

    // ── 单项操作 ─────────────────────────────────────────────

    private void openItem(final HistoryArchive.Item it) {
        final String[] opts = {"拆开还原（合并，保留现有）", "拆开还原（覆盖同名会话）", "删除这份备份"};
        Panels.alert(this)
                .setTitle(it.title())
                .setItems(opts, (d, which) -> {
                    if (which == 0) confirmRestore(it, false);
                    else if (which == 1) confirmRestore(it, true);
                    else confirmDelete(it);
                })
                .setNegativeButton("取消", null)
                .show();
    }

    private void confirmRestore(final HistoryArchive.Item it, final boolean overwrite) {
        if (busy) { toast("上一个任务还在跑"); return; }
        String msg = (overwrite
                ? "会用备份里的同名会话替换现在的（覆盖模式）。\n"
                : "会只补容器里没有的会话，已经存在的一律不动（合并模式，最安全）。\n")
                + "\n" + it.desc()
                + "\n\n还原前会自动把当前历史再压一份 zip，出问题还能反悔。\n"
                + "还原完成后会重启 DSH，回到界面就能看到会话。";
        Panels.alert(this)
                .setTitle(overwrite ? "覆盖还原？" : "合并还原？")
                .setMessage(msg)
                .setPositiveButton("开始还原", (d, w) -> doRestore(it, overwrite))
                .setNegativeButton("取消", null)
                .show();
    }

    private void doRestore(final HistoryArchive.Item it, final boolean overwrite) {
        busy = true;
        status.setText("正在还原…\n");
        io.execute(() -> {
            String msg;
            try {
                HistoryArchive.Restore r = HistoryArchive.restore(this, it, overwrite,
                        line -> ui.post(() -> status.append(line + "\n")));
                msg = "还原完成：" + r;
                Surface.emitAndFlush(this, "app", "拆解备份 " + it.title() + "：" + r);
            } catch (Throwable t) {
                msg = "还原失败：" + t;
            }
            final String m = msg;
            ui.post(() -> {
                busy = false;
                status.append("\n" + m + "\n");
                refreshSummary();
                refreshList();
                if (!m.startsWith("还原失败")) {
                    Panels.alert(this)
                            .setTitle("还原完成")
                            .setMessage(m + "\n\n要让 DSH 重新读会话列表，需要重启它。现在重启？")
                            .setPositiveButton("重启 DSH", (d, w) -> {
                                DshService.requestRestart();
                                toast("已请求重启 DSH，几秒后生效");
                            })
                            .setNegativeButton("稍后", null)
                            .show();
                } else {
                    toast("还原失败");
                }
            });
        });
    }

    private void confirmDelete(final HistoryArchive.Item it) {
        Panels.alert(this)
                .setTitle("删除这份备份？")
                .setMessage(it.title() + "\n" + it.desc()
                        + "\n\n只删这份备份文件，不动容器里的会话。")
                .setPositiveButton("删除", (d, w) -> {
                    try {
                        Env.deleteRecursively(it.f);
                        toast("已删除");
                    } catch (Throwable t) {
                        toast("删除失败：" + t);
                    }
                    refreshSummary();
                    refreshList();
                })
                .setNegativeButton("取消", null)
                .show();
    }

    // ── 小工具 ───────────────────────────────────────────────

    private void toast(String s) {
        try {
            Toast.makeText(this, s, Toast.LENGTH_LONG).show();
        } catch (Throwable ignore) { }
    }

    @Override
    protected void onDestroy() {
        io.shutdownNow();
        super.onDestroy();
    }
}
