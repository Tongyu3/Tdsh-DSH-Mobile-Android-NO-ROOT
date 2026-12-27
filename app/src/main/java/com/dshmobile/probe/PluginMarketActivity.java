package com.dshmobile.probe;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.ProgressDialog;
import android.graphics.Color;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.BaseAdapter;
import android.widget.Button;
import android.widget.EditText;
import android.widget.GridView;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import java.util.ArrayList;
import java.util.List;

/**
 * 🧩 插件市场：列出 npm 上的 DSH 插件，一键安装。
 *
 * 安装与卸载通过当前容器后端的 DSH CLI 处理。可单独查看本机 web 配置。
 *
 * <h3>搜索从哪来</h3>
 * 直接问 npm registry 的 {@code keywords:dsh-plugin} —— 这正是 DSH 官方的
 * 插件发现机制（发布时给仓库/包打这个标签）。自己维护一份清单会很快过期。
 *
 * 单列卡片，每页 40 条。横向分类只筛选已载入的包。
 *
 * <h3>⚠️ 安全上必须说清楚的事</h3>
 * 装一个第三方插件 = **让它的代码在用户手机上跑**，而且是在容器里、
 * 带着 danger-full-access 的权限跑。所以这个界面：
 *   · 每条结果都显示包名和描述，让用户知道自己在装什么；
 *   · 装之前弹一次确认，把上面这句话原样告诉用户；
 *   · 装完明确提示"重启 DSH 后生效"。
 * 我们不替用户做这个信任判断。
 */
public class PluginMarketActivity extends Activity {

    /* ─────────────── 分类 ─────────────── */

    private static final String[] CAT_NAMES = {
            "全部", "本地", "记忆", "主题皮肤", "预设", "界面", "工具", "其它"
    };

    /**
     * 每个分类的匹配词（小写）。下标 0 是"全部"、不参与匹配；
     * 最后一个"其它"是兜底，也参与不了匹配 —— 所以表只到「工具」。
     */
    private static final String[][] CAT_WORDS = {
            {}, {},
            {"memory", "mem", "recall", "context", "session", "记忆", "历史", "上下文"},
            {"theme", "skin", "wallpaper", "appearance", "壁纸", "美化", "外观", "皮肤"},
            {"preset", "persona", "agent", "prompt", "人格", "预设", "角色", "提示词"},
            {"ui", "web", "panel", "sidebar", "widget", "client", "界面", "组件", "可视化"},
            {"tool", "ops", "shell", "file", "git", "dev", "终端", "命令", "文件", "工具"},
    };

    private static final int CAT_ALL = 0;
    private static final int CAT_LOCAL = 1;
    private static final int CAT_OTHER = CAT_NAMES.length - 1;

    private static final int PAGE_SIZE = 40;

    /* ─────────────── 状态 ─────────────── */

    private EditText search;
    private TextView status;
    private TextView moreBtn;             // Ui.button 返回的是 TextView，不是 Button

    private final List<PhoneBridge.PluginHit> loaded = new ArrayList<>();   // 已加载的原始结果
    private final List<PhoneBridge.PluginHit> shown = new ArrayList<>();    // 当前分类筛出来的
    private int total = 0;
    private int category = CAT_ALL;
    private int requestId;
    private String lastQuery = "";

    private PhoneBridge.MarketProfile profile;
    private int profileRequest;
    private String profileStatus = "正在读取本地清单…";
    private String localQuery = "";
    private HitAdapter adapter;
    private final Handler ui = new Handler(Looper.getMainLooper());

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        // 跟随 DSH 主题：必须在建任何 View 之前设定，
        // 否则会拿到上一个页面留下的颜色。
        Ui.applyTheme(this);
        Ui.applySystemBars(this);
        LinearLayout root = Ui.fixedPage(this, "插件市场", "从 npm 搜索并安装 DSH 插件", v -> finish());

        LinearLayout controls = Ui.listControls(root);
        status = Ui.status(this, "正在读取已安装列表…", Ui.SUB);
        controls.addView(status);

        // ── 搜索行 ──
        LinearLayout srow = new LinearLayout(this);
        srow.setOrientation(LinearLayout.HORIZONTAL);
        srow.setGravity(Gravity.CENTER_VERTICAL);
        search = new EditText(this);
        search.setHint("搜索插件（留空 = 全部）");
        Ui.styleInput(search);
        search.setTextSize(14f);
        srow.setBackground(Ui.round(Ui.CARD,Ui.STROKE,24,this));
        srow.setBaselineAligned(false);
        search.setBackground(null);
        search.setMinHeight(0);
        search.setGravity(Gravity.CENTER_VERTICAL);
        search.setPadding(Ui.dp(this, 12), 0, Ui.dp(this, 12), 0);
        search.setTextColor(Ui.TEXT);
        search.setHintTextColor(Ui.SUB);
        search.setSingleLine(true);
        srow.addView(search, new LinearLayout.LayoutParams(
                0, Ui.dp(this,48), 1f));
        TextView go = Ui.button(this, "搜索", true, v -> {
            if (category == CAT_LOCAL) {
                localQuery = search.getText().toString().trim().toLowerCase(java.util.Locale.ROOT);
                refreshInstalled();
                return;
            }
            loaded.clear();
            total = 0;
            applyCategory();
            doSearch(0);
        });
        LinearLayout.LayoutParams glp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        glp.height = Ui.dp(this,48);
        go.setPadding(Ui.dp(this,18),0,Ui.dp(this,18),0);
        go.setBackground(null);
        Ui.press(go,24);
        go.setTextColor(Ui.ACCENT);
        search.setImeOptions(android.view.inputmethod.EditorInfo.IME_ACTION_SEARCH);
        search.setOnEditorActionListener((v,id,event) -> id == android.view.inputmethod.EditorInfo.IME_ACTION_SEARCH && go.performClick());
        go.setLayoutParams(glp);
        srow.addView(go);
        controls.addView(srow);

        // ── 分类抽屉 ──
        android.widget.HorizontalScrollView strip = new android.widget.HorizontalScrollView(this);
        strip.setHorizontalScrollBarEnabled(false);
        LinearLayout chips = new LinearLayout(this);
        chips.setPadding(0,Ui.dp(this,10),0,Ui.dp(this,12));
        strip.addView(chips);
        controls.addView(strip);
        for (int i=0;i<CAT_NAMES.length;i++) {
            final int index = i;
            TextView chip = Ui.inlineButton(this,CAT_NAMES[i],false,v -> {
                category = index;
                search.setHint(index == CAT_LOCAL ? "筛选本地插件" : "搜索插件（留空 = 全部）");
                search.setText(index == CAT_LOCAL ? localQuery : lastQuery);
                if (index == CAT_LOCAL) refreshInstalled();
                selectCategory(chips);
                applyCategory();
            });
            chip.setPadding(Ui.dp(this,16),0,Ui.dp(this,16),0);
            chip.setMinHeight(Ui.dp(this,38));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-2,-2);
            lp.rightMargin = Ui.dp(this,7);
            chips.addView(chip,lp);
        }
        selectCategory(chips);

        GridView grid = new GridView(this);
        grid.setNumColumns(1);
        grid.setHorizontalSpacing(Ui.dp(this, 10));
        grid.setVerticalSpacing(Ui.dp(this, 10));
        grid.setStretchMode(GridView.STRETCH_COLUMN_WIDTH);
        grid.setBackgroundColor(Ui.BG);
        adapter = new HitAdapter();
        grid.setAdapter(adapter);
        root.addView(grid, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        // ── 底部：加载更多 + 刷新已装 ──
        LinearLayout footer = Ui.buttonRow(this);
        moreBtn = Ui.inlineButton(this, "加载更多", false, v -> doSearch(loaded.size()));
        moreBtn.setVisibility(View.GONE);
        footer.addView(moreBtn);

        footer.addView(Ui.inlineButton(this, "刷新本地", false, v -> {
            localQuery = "";
            chips.getChildAt(CAT_LOCAL).performClick();
        }));
        ((LinearLayout.LayoutParams)footer.getChildAt(1).getLayoutParams()).rightMargin = 0;
        root.addView(footer);

        refreshInstalled();
        doSearch(0);
    }

    /* ─────────────── 分类 ─────────────── */

    private void selectCategory(LinearLayout chips) {
        for (int i=0;i<chips.getChildCount();i++) {
            TextView chip = (TextView)chips.getChildAt(i);
            boolean selected = i == category;
            chip.setSelected(selected);
            chip.setTextColor(selected ? Ui.BG : Ui.TEXT);
            chip.setBackground(Ui.round(selected ? Ui.ACCENT : Ui.CARD,0,20,this));
            Ui.press(chip,20);
        }
    }

    private int categoryOf(PhoneBridge.PluginHit h) {
        StringBuilder sb = new StringBuilder();
        for (String k : h.keywords) sb.append(k).append(' ');
        sb.append(h.name).append(' ').append(h.description);
        String hay = sb.toString().toLowerCase(java.util.Locale.ROOT);
        for (int c = CAT_LOCAL + 1; c < CAT_WORDS.length; c++) {
            for (String w : CAT_WORDS[c]) {
                if (hay.contains(w)) return c;
            }
        }
        return CAT_OTHER;
    }

    private void applyCategory() {
        shown.clear();
        if (category == CAT_LOCAL) {
            if (profile != null) {
                for (String name : profile.names) {
                    if (!name.toLowerCase(java.util.Locale.ROOT).contains(localQuery)) continue;
                    String version = profile.versions.get(name);
                    shown.add(new PhoneBridge.PluginHit(name, version == null ? "本地" : version,
                            profile.state(name), "", null));
                }
            }
            moreBtn.setVisibility(View.GONE);
            adapter.notifyDataSetChanged();
            status.setText(profile == null ? profileStatus : "本地 " + shown.size()
                    + " 项 · web 配置状态，实际加载请看 DSH 插件管理");
            return;
        }
        for (PhoneBridge.PluginHit h : loaded) {
            if (category == CAT_ALL || categoryOf(h) == category) shown.add(h);
        }
        adapter.notifyDataSetChanged();
        String catName = CAT_NAMES[category];
        status.setText((profile == null ? profileStatus + "\n" : "") + "共 " + total + " 个 · 已载入 " + loaded.size()
                + " · 当前「" + catName + "」" + shown.size() + " 个"
                + (category == CAT_ALL ? "" : "（筛选只作用于已载入的部分）"));
        // "其它"这一档只有在已经翻到底时才是准的，所以照常允许继续加载
        moreBtn.setVisibility(loaded.size() < total ? View.VISIBLE : View.GONE);
    }

    /* ─────────────── 数据 ─────────────── */

    private void refreshInstalled() {
        final int request = ++profileRequest;
        profile = null;
        profileStatus = "正在读取本地清单…";
        applyCategory();
        new Thread(() -> {
            try {
                PhoneBridge.MarketProfile state = PhoneBridge.marketProfile(this);
                ui.post(() -> {
                    if (request != profileRequest || isFinishing() || isDestroyed()) return;
                    profile = state;
                    applyCategory();
                });
            } catch (Exception ex) {
                ui.post(() -> {
                    if (request != profileRequest || isFinishing() || isDestroyed()) return;
                    profileStatus = ex.getMessage() == null ? "读取失败，请刷新本地清单。" : ex.getMessage();
                    applyCategory();
                });
            }
        }, "market-profile").start();
    }

    private void doSearch(final int from) {
        final String q = from == 0 ? search.getText().toString() : lastQuery;
        final int request = ++requestId;
        moreBtn.setEnabled(false);
        if (from == 0) {
            lastQuery = q;
            status.setText("正在搜索 npm…");
        } else {
            status.setText("正在加载更多…");
        }
        new Thread(() -> {
            try {
                final PhoneBridge.MarketPage page =
                        PhoneBridge.marketSearch(this, q, from, PAGE_SIZE);
                ui.post(() -> {
                    if (request != requestId) return;
                    moreBtn.setEnabled(true);
                    total = page.total;
                    loaded.addAll(page.hits);
                    applyCategory();
                });
            } catch (Throwable t) {
                ui.post(() -> {
                    if (request != requestId) return;
                    moreBtn.setEnabled(true);
                    if (category == CAT_LOCAL) return;
                    status.setText("搜索失败：" + t.getMessage()
                        + "\n（需要联网；容器里装插件同样需要联网）");
                });
            }
        }, "market-search").start();
    }

    /* ─────────────── 安装 / 卸载 ─────────────── */

    /** 装之前必须让用户知道自己在做什么。 */
    private void confirmInstall(final String pkg) {
        String warn = "即将安装：\n\n" + pkg + "\n\n"
                + "插件是第三方代码，装上之后会在你的手机里运行。"
                + "（跑在 App 的 Linux 容器内）。\n\n"
                + "请只安装你信任的来源。装完需要重启 DSH 才会生效。\n\n"
                + "确定安装吗？";
        Panels.alert(this)
                .setTitle("确认安装插件")
                .setMessage(warn)
                .setPositiveButton("安装", (d, w) -> doInstall(pkg))
                .setNegativeButton("取消", null)
                .show();
    }

    private void doInstall(final String pkg) {
        final ProgressDialog pd = Panels.progress(this, "正在安装",
                pkg + "\n\n第一次装可能会慢一些（要下依赖）", true, false);
        new Thread(() -> {
            final String r = PhoneBridge.marketAdd(this, pkg);
            ui.post(() -> {
                try { pd.dismiss(); } catch (Throwable ignore) { }
                boolean ok = r.startsWith("OK");
                Panels.alert(this)
                        .setTitle(ok ? "安装完成" : "安装失败")
                        .setMessage(r + (ok ? "\n\n要现在重启 DSH 吗？" : ""))
                        .setPositiveButton(ok ? "重启 DSH" : "好", (d, w) -> {
                            if (ok) {
                                DshService.requestRestart();
                                Toast.makeText(this, "正在重启 DSH…", Toast.LENGTH_LONG).show();
                                finish();
                            }
                        })
                        .setNegativeButton(ok ? "稍后" : null, null)
                        .show();
                refreshInstalled();
            });
        }, "market-install").start();
    }

    private void confirmRemove(final String pkg) {
        Panels.alert(this)
                .setTitle("卸载插件")
                .setMessage("确定卸载 " + pkg + " 吗？\n\n重启 DSH 后生效。")
                .setPositiveButton("卸载", (d, w) -> {
                    final ProgressDialog pd = Panels.progress(this, "正在卸载", pkg, true, false);
                    new Thread(() -> {
                        final String r = PhoneBridge.marketRemove(this, pkg);
                        ui.post(() -> {
                            try { pd.dismiss(); } catch (Throwable ignore) { }
                            Toast.makeText(this, r, Toast.LENGTH_LONG).show();
                            refreshInstalled();
                        });
                    }, "market-remove").start();
                })
                .setNegativeButton("取消", null)
                .show();
    }

    /* ─────────────── 卡片 ─────────────── */

    /** 一行两个的卡片。 */
    private class HitAdapter extends BaseAdapter {
        public int getCount() { return shown.size(); }
        public Object getItem(int i) { return shown.get(i); }
        public long getItemId(int i) { return i; }

        public View getView(int position, View convertView, ViewGroup parent) {
            LinearLayout card;
            TextView name, desc, btn, version;
            if (convertView instanceof LinearLayout
                    && ((LinearLayout) convertView).getChildCount() == 3) {
                card = (LinearLayout) convertView;
                LinearLayout heading = (LinearLayout)card.getChildAt(0);
                name = (TextView)heading.getChildAt(0);
                version = (TextView)heading.getChildAt(1);
                desc = (TextView) card.getChildAt(1);
                btn = (TextView) card.getChildAt(2);
            } else {
                card = new LinearLayout(PluginMarketActivity.this);
                card.setOrientation(LinearLayout.VERTICAL);
                card.setBackground(Ui.round(Ui.CARD, 0, 26, PluginMarketActivity.this));
                int p = Ui.dp(PluginMarketActivity.this, 12);
                card.setPadding(p, p, p, p);
                card.setLayoutParams(new android.widget.AbsListView.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

                name = new TextView(PluginMarketActivity.this);
                name.setTextSize(14.5f);
                name.setTypeface(name.getTypeface(), android.graphics.Typeface.BOLD);
                name.setMaxLines(2);
                LinearLayout heading = new LinearLayout(PluginMarketActivity.this);
                heading.setGravity(Gravity.CENTER_VERTICAL);
                name.setEllipsize(android.text.TextUtils.TruncateAt.END);
                heading.addView(name,new LinearLayout.LayoutParams(0,-2,1));
                version = Ui.pill(PluginMarketActivity.this,"",Ui.ACCENT);
                version.setMaxWidth(Ui.dp(PluginMarketActivity.this,104));
                version.setSingleLine();
                version.setEllipsize(android.text.TextUtils.TruncateAt.END);
                heading.addView(version);
                card.addView(heading);

                desc = new TextView(PluginMarketActivity.this);
                desc.setTextSize(12f);
                desc.setTextColor(Ui.SUB);
                desc.setPadding(0, Ui.dp(PluginMarketActivity.this, 6), 0, 0);
                desc.setMaxLines(2);
                desc.setEllipsize(android.text.TextUtils.TruncateAt.END);
                desc.setLineSpacing(Ui.dp(PluginMarketActivity.this, 2), 1f);
                card.addView(desc);

                btn = new TextView(PluginMarketActivity.this);
                btn.setTextSize(12f);
                btn.setGravity(Gravity.CENTER);
                btn.setMinHeight(Ui.dp(PluginMarketActivity.this, 36));
                btn.setPadding(0, Ui.dp(PluginMarketActivity.this, 8),
                        0, Ui.dp(PluginMarketActivity.this, 8));
                LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                blp.width = Ui.dp(PluginMarketActivity.this,96);
                blp.gravity = Gravity.END;
                blp.topMargin = Ui.dp(PluginMarketActivity.this, 10);
                btn.setLayoutParams(blp);
                card.addView(btn);
            }

            final PhoneBridge.PluginHit h = shown.get(position);
            boolean listed = profile != null && profile.names.contains(h.name);

            name.setText(h.name);
            name.setTextColor(listed ? Ui.ok() : Ui.TEXT);

            String d = h.description == null || h.description.isEmpty()
                    ? "（作者没写描述）" : h.description;
            if (d.length() > 80) d = d.substring(0, 80) + "…";
            version.setText(h.version);
            if (listed && category != CAT_LOCAL) d = profile.state(h.name) + " · " + d;
            desc.setText(d);

            boolean readOnly = profile == null || (listed && !profile.removable(h.name));
            btn.setEnabled(!readOnly);
            if (readOnly) {
                btn.setOnClickListener(null);
                btn.setText(profile == null ? "待核对" : "只读");
                btn.setTextColor(Ui.SUB);
                btn.setBackground(Ui.round(Ui.BG, 0, 24, PluginMarketActivity.this));
            } else if (listed) {
                btn.setText("卸载");
                btn.setTextColor(Ui.WARN);
                btn.setBackground(Ui.round(Ui.tint(Ui.WARN,22), 0, 24, PluginMarketActivity.this));
                btn.setOnClickListener(v -> confirmRemove(h.name));
            } else {
                btn.setText("安装");
                btn.setTextColor(Ui.ACCENT);
                btn.setBackground(Ui.round(Ui.tint(Ui.ACCENT,24), Ui.tint(Ui.ACCENT,70), 24, PluginMarketActivity.this));
                btn.setOnClickListener(v -> confirmInstall(h.name));
            }
            if (!readOnly) Ui.press(btn,24);
            return card;
        }
    }
}
