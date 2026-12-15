package com.dshmobile.probe;

import android.app.Activity;
import android.app.AlertDialog;
import android.os.Bundle;
import android.view.Gravity;
import android.view.View;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.util.List;

/**
 * 「图标」页：挑桌面快捷方式的配色，通知栏图标跟着一起换。
 *
 * @see IconSwitcher 为什么只能"从预置的一套里选"
 */
public class IconActivity extends Activity {

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        // 跟随 DSH 主题：必须在建任何 View 之前设定，
        // 否则会拿到上一个页面留下的颜色。
        Ui.applyTheme(this);
        Ui.applySystemBars(this);

        int pad = (int) (16 * getResources().getDisplayMetrics().density);
        LinearLayout root = Ui.scaffold(this, "桌面图标",
                "换桌面快捷方式的图标，通知栏跟着变", v -> finish());

        TextView tip = new TextView(this);
        tip.setTextSize(12.5f);
        tip.setTextColor(Ui.SUB);
        tip.setLineSpacing(Ui.dp(this, 2), 1f);
        tip.setPadding(0, 0, 0, pad / 2);
        tip.setText("· 换的是桌面快捷方式上的图标；通知栏的图标和强调色会跟着一起换\n"
                + "· 切换后系统会重启一下 App（组件状态变了，躲不掉），桌面图标随即更新\n"
                + "· 如果桌面上原来那个图标没变，删掉重新拖一个就好\n\n"
                + "说明：Android 不允许 App 用**任意图片**当桌面图标（图标必须是打包进 APK 的资源），\n"
                + "所以图片得由开发者预先收进安装包。「uu们添加的图标」就是群里大家发来的图，\n"
                + "想加自己的图，把图片发给开发者即可（加进去之后这里会多一个）。");
        Ui.fold(tip);
        root.addView(tip);

        List<IconSwitcher.Variant> all = IconSwitcher.all(this);
        IconSwitcher.Variant cur = IconSwitcher.current(this);

        int perRow = Ui.columns(this);
        LinearLayout row = null;
        String lastGroup = null;
        for (int i = 0; i < all.size(); i++) {
            IconSwitcher.Variant v = all.get(i);
            // 分组小标题：第一组直接排，换组时插一行标题并强制换行
            if (!v.group.equals(lastGroup)) {
                lastGroup = v.group;
                row = null;
                root.addView(groupTitle(v.group, pad));
            }
            if (row == null) {
                row = new LinearLayout(this);
                row.setOrientation(LinearLayout.HORIZONTAL);
                row.setWeightSum(Ui.columns(this));
                root.addView(row);
            }
            row.addView(buildCell(v, cur, pad));
            if (row.getChildCount() == perRow) row = null;
        }

    }

    /** 一组的小标题。 */
    private View groupTitle(String name, int pad) {
        TextView t = new TextView(this);
        t.setText(name);
        t.setTextSize(13f);
        t.setTextColor(Ui.SUB);
        t.setPadding(0, pad, 0, pad / 2);
        return t;
    }

    private View buildCell(final IconSwitcher.Variant v, IconSwitcher.Variant cur, int pad) {
        LinearLayout cell = new LinearLayout(this);
        cell.setOrientation(LinearLayout.VERTICAL);
        cell.setGravity(Gravity.CENTER_HORIZONTAL);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        int margin = Ui.dp(this,3);
        lp.setMargins(margin,margin,margin,margin);
        cell.setLayoutParams(lp);
        cell.setPadding(0, pad / 2, 0, pad / 2);

        ImageView iv = new ImageView(this);
        int px = (int) (56 * getResources().getDisplayMetrics().density);
        iv.setLayoutParams(new LinearLayout.LayoutParams(px, px));
        int res = getResources().getIdentifier(v.mipmapName(), "mipmap", getPackageName());
        if (res != 0) iv.setImageResource(res);
        cell.addView(iv);

        TextView label = new TextView(this);
        label.setText(v.label + (v.id.equals(cur.id) ? "\n（使用中）" : ""));
        label.setTextSize(11f);
        label.setTextColor(v.id.equals(cur.id) ? Ui.TEXT : Ui.SUB);
        label.setGravity(Gravity.CENTER);
        label.setMinLines(2);
        label.setPadding(0,Ui.dp(this,6),0,0);
        cell.addView(label);
        boolean selected = v.id.equals(cur.id);
        cell.setSelected(selected);
        cell.setBackground(Ui.round(selected ? Ui.selectedFill() : Ui.CARD,
                selected ? Ui.ACCENT : 0,22,this));

        Ui.press(cell,22);
        cell.setOnClickListener(view -> confirm(v, v.id.equals(cur.id)));
        return cell;
    }

    private void confirm(final IconSwitcher.Variant v, boolean isCurrent) {
        if (isCurrent) {
            Toast.makeText(this, "现在用的就是「" + v.label + "」", Toast.LENGTH_SHORT).show();
            return;
        }
        // 用词跟着分组走：配色是"这套配色"，用户投稿的图是"这张图"
        boolean pic = IconSwitcher.GROUP_UU.equals(v.group);
        Panels.alert(this)
                .setTitle("换成「" + v.label + "」？")
                .setMessage("桌面图标和通知栏图标都会换成" + (pic ? "这张图" : "这套配色") + "。\n\n"
                        + "切换时 App 会重启一下（系统的要求），几秒后桌面图标就更新了。\n"
                        + "会话、API Key、插件、白名单都不受影响。")
                .setPositiveButton("换", (d, w) -> {
                    String err = IconSwitcher.apply(this, v);
                    if (err == null) {
                        Toast.makeText(this, "已切换为「" + v.label + "」——桌面图标马上更新",
                                Toast.LENGTH_LONG).show();
                        finish();
                    } else {
                        Toast.makeText(this, err, Toast.LENGTH_LONG).show();
                    }
                })
                .setNegativeButton("取消", null)
                .show();
    }
}
