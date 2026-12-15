package com.dshmobile.probe;

import android.content.ComponentName;
import android.content.Context;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.util.Log;

import java.util.ArrayList;
import java.util.List;

/**
 * 桌面图标（快捷方式）配色的选择与切换，通知栏图标跟着一起用同一套配色。
 *
 * <h3>为什么只能"从预置的一套里选"</h3>
 * Android **不允许第三方 App 用任意图片当桌面图标**：manifest 里的
 * {@code android:icon} 必须是编译进 APK 的资源，运行时改不了
 * （能换图标的只有系统/桌面自己）。
 *
 * <p>官方留的唯一口子是 {@code <activity-alias>}：预先声明若干个桌面入口、
 * 每个带不同图标，运行时用 {@link PackageManager#setComponentEnabledSetting}
 * 只启用其中一个。所以这里做的是"预置一套，用户选一套"。
 *
 * <p>可选分组：
 * <ul>
 *   <li>{@link #GROUP_ORBIT}：航迹鲸鱼（仅正式版）；</li>
 *   <li>{@link #GROUP_COLOR}：8 套配色，共用同一张前景图（那只鲸鱼），只换背景色；</li>
 *   <li>{@link #GROUP_UU}：群里 uu 们投稿的图（26 张），由
 *       {@code tools/make-user-icons.ps1} 在打包时转成图标资源。</li>
 * </ul>
 *
 * <h3>两个坑</h3>
 * <ol>
 *   <li><b>绝不能出现"一个都没启用"的空档</b> —— 那会让桌面图标直接消失。
 *       所以顺序是：**先启用新的，再禁用旧的**。</li>
 *   <li>切换会让系统**重启这个 App**（组件状态变了）。这是系统行为，躲不掉，
 *       界面上要提前告诉用户。</li>
 * </ol>
 */
public final class IconSwitcher {

    private static final String TAG = "DSH_ICON";
    private static final String KEY = "icon_variant";

    /** 分组名：预置配色。 */
    public static final String GROUP_ORBIT = "航迹鲸鱼";
    public static final String GROUP_COLOR = "配色";
    /** 分组名：用户投稿的图片。 */
    public static final String GROUP_UU = "uu们添加的图标";

    /** 一套配色（或一张用户投稿的图）。 */
    public static final class Variant {
        public final String id;
        public final String label;
        public final String alias;        // 完整的组件名
        /** 所属分组，见 {@link #GROUP_ORBIT} / {@link #GROUP_COLOR} / {@link #GROUP_UU}。 */
        public final String group;
        public final int bgColorRes;
        public final int accentColorRes;

        Variant(String id, String label, String group, String alias, int bg, int accent) {
            this.id = id;
            this.label = label;
            this.group = group;
            this.alias = alias;
            this.bgColorRes = bg;
            this.accentColorRes = accent;
        }

        /** 桌面图标资源名（回退用 getIdentifier 取）。 */
        public String mipmapName() {
            return "ic_launcher_" + id;
        }
    }

    private static List<Variant> sAll;

    /**
     * 全部可选项，**按分组连续排列**（界面按 group 变化切小标题）。
     *
     * <p>加一项的话：这里 + manifest 的 activity-alias + 资源。
     * 用户投稿的图还要先过一遍 {@code tools/make-user-icons.ps1}。
     */
    public static synchronized List<Variant> all(Context c) {
        if (sAll == null) {
            // Activity-alias 类名按 namespace（com.dshmobile.probe）解析，
            // 即使 applicationId 为 com.dshmobile.su，类名仍以 com.dshmobile.probe 开头。
            String p = IconSwitcher.class.getPackage() != null
                    ? IconSwitcher.class.getPackage().getName()
                    : "com.dshmobile.probe";
            List<Variant> l = new ArrayList<>();
            l.add(v(c, "cosmic", "宇宙晨昏", GROUP_ORBIT, p, R.color.icon_bg_cosmic, R.color.icon_accent_cosmic));
            l.add(v(c, "obsidian", "曜石纯黑", GROUP_ORBIT, p, R.color.icon_bg_obsidian, R.color.icon_accent_obsidian));
            l.add(v(c, "paper", "温润纸白", GROUP_ORBIT, p, R.color.icon_bg_paper, R.color.icon_accent_paper));
            // ── 预置配色：同一只鲸鱼，换背景色 ──
            l.add(v(c, "white", "经典白", GROUP_COLOR, p, R.color.icon_bg_white, R.color.icon_accent_white));
            l.add(v(c, "sky", "天空蓝", GROUP_COLOR, p, R.color.icon_bg_sky, R.color.icon_accent_sky));
            l.add(v(c, "mint", "薄荷绿", GROUP_COLOR, p, R.color.icon_bg_mint, R.color.icon_accent_mint));
            l.add(v(c, "lilac", "淡紫", GROUP_COLOR, p, R.color.icon_bg_lilac, R.color.icon_accent_lilac));
            l.add(v(c, "peach", "暖橙", GROUP_COLOR, p, R.color.icon_bg_peach, R.color.icon_accent_peach));
            l.add(v(c, "forest", "松林绿", GROUP_COLOR, p, R.color.icon_bg_forest, R.color.icon_accent_forest));
            l.add(v(c, "navy", "深空蓝", GROUP_COLOR, p, R.color.icon_bg_navy, R.color.icon_accent_navy));
            l.add(v(c, "ink", "墨黑", GROUP_COLOR, p, R.color.icon_bg_ink, R.color.icon_accent_ink));
            // ── 用户投稿（群里 uu 们发来的图，见 tools/make-user-icons.ps1）──
            l.add(v(c, "uu01", "四格·大胆孝", GROUP_UU, p, R.color.icon_bg_uu01, R.color.icon_accent_white));
            l.add(v(c, "uu02", "蒲公英", GROUP_UU, p, R.color.icon_bg_uu02, R.color.icon_accent_white));
            l.add(v(c, "uu03", "上菜了", GROUP_UU, p, R.color.icon_bg_uu03, R.color.icon_accent_white));
            l.add(v(c, "uu04", "震撼美味", GROUP_UU, p, R.color.icon_bg_uu04, R.color.icon_accent_white));
            l.add(v(c, "uu05", "劣等模型", GROUP_UU, p, R.color.icon_bg_uu05, R.color.icon_accent_white));
            l.add(v(c, "uu06", "蓝发女仆", GROUP_UU, p, R.color.icon_bg_uu06, R.color.icon_accent_white));
            l.add(v(c, "uu07", "红星19", GROUP_UU, p, R.color.icon_bg_uu07, R.color.icon_accent_white));
            l.add(v(c, "uu08", "傻笑鲸鱼", GROUP_UU, p, R.color.icon_bg_uu08, R.color.icon_accent_white));
            l.add(v(c, "uu09", "黑白鲸鱼", GROUP_UU, p, R.color.icon_bg_uu09, R.color.icon_accent_white));
            l.add(v(c, "uu10", "Q版女仆", GROUP_UU, p, R.color.icon_bg_uu10, R.color.icon_accent_white));
            l.add(v(c, "uu11", "蓝紫少女", GROUP_UU, p, R.color.icon_bg_uu11, R.color.icon_accent_white));
            l.add(v(c, "uu12", "弱小可怜但能吃", GROUP_UU, p, R.color.icon_bg_uu12, R.color.icon_accent_white));
            l.add(v(c, "uu13", "哦鲸鲸…", GROUP_UU, p, R.color.icon_bg_uu13, R.color.icon_accent_white));
            l.add(v(c, "uu14", "太有魅力了", GROUP_UU, p, R.color.icon_bg_uu14, R.color.icon_accent_white));
            l.add(v(c, "uu15", "我不是安卓AI！", GROUP_UU, p, R.color.icon_bg_uu15, R.color.icon_accent_white));
            l.add(v(c, "uu16", "紫猫猫叠叠乐", GROUP_UU, p, R.color.icon_bg_uu16, R.color.icon_accent_white));
            l.add(v(c, "uu17", "所以呢", GROUP_UU, p, R.color.icon_bg_uu17, R.color.icon_accent_white));
            l.add(v(c, "uu18", "爱希娜大哭？", GROUP_UU, p, R.color.icon_bg_uu18, R.color.icon_accent_white));
            l.add(v(c, "uu19", "委屈", GROUP_UU, p, R.color.icon_bg_uu19, R.color.icon_accent_white));
            l.add(v(c, "uu20", "吃惊", GROUP_UU, p, R.color.icon_bg_uu20, R.color.icon_accent_white));
            l.add(v(c, "uu21", "这种可爱多搞点", GROUP_UU, p, R.color.icon_bg_uu21, R.color.icon_accent_white));
            l.add(v(c, "uu22", "无语", GROUP_UU, p, R.color.icon_bg_uu22, R.color.icon_accent_white));
            l.add(v(c, "uu23", "开心", GROUP_UU, p, R.color.icon_bg_uu23, R.color.icon_accent_white));
            l.add(v(c, "uu24", "害羞", GROUP_UU, p, R.color.icon_bg_uu24, R.color.icon_accent_white));
            l.add(v(c, "uu25", "嫌弃", GROUP_UU, p, R.color.icon_bg_uu25, R.color.icon_accent_white));
            l.add(v(c, "uu26", "睡着了", GROUP_UU, p, R.color.icon_bg_uu26, R.color.icon_accent_white));
            /*
             * 第三批（uu27~uu30）：同一位画师的女仆系列。
             * 名字刻意不带官方产品名 —— 这个 App 从 0.3.0 起就叫 Tdsh，
             * 图标是"群里 uu 投稿的图"，标签按画面内容起个短名就够了。
             */
            l.add(v(c, "uu27", "鲸鱼女仆", GROUP_UU, p, R.color.icon_bg_uu27, R.color.icon_accent_white));
            l.add(v(c, "uu28", "困困女仆", GROUP_UU, p, R.color.icon_bg_uu28, R.color.icon_accent_white));
            l.add(v(c, "uu29", "举蒲公英", GROUP_UU, p, R.color.icon_bg_uu29, R.color.icon_accent_white));
            l.add(v(c, "uu30", "端茶女仆", GROUP_UU, p, R.color.icon_bg_uu30, R.color.icon_accent_white));
            l.add(v(c, "uu31", "肥鱼", GROUP_UU, p, R.color.icon_bg_uu31, R.color.icon_accent_white));
            l.add(v(c, "uu32", "暗夜鲸尾", GROUP_UU, p, R.color.icon_bg_uu32, R.color.icon_accent_white));
            sAll = l;
        }
        return sAll;
    }

    private static Variant v(Context c, String id, String label, String group, String pkg, int bg, int accent) {
        String alias = pkg + ".Icon" + Character.toUpperCase(id.charAt(0)) + id.substring(1);
        return new Variant(id, label, group, alias, bg, accent);
    }

    public static Variant current(Context c) {
        String id = prefs(c).getString(KEY, "cosmic");
        for (Variant x : all(c)) if (x.id.equals(id)) return x;
        for (Variant x : all(c)) if ("cosmic".equals(x.id)) return x;
        throw new IllegalStateException("Missing default icon");
    }

    private static SharedPreferences prefs(Context c) {
        return c.getSharedPreferences(DshService.PREFS, Context.MODE_PRIVATE);
    }

    /** 当前配色的通知强调色。 */
    public static int accentColor(Context c) {
        try {
            return c.getResources().getColor(current(c).accentColorRes);
        } catch (Throwable t) {
            return 0xFF2F6BFF;
        }
    }

    /** 当前配色的桌面图标资源 id（给通知的大图用）；取不到返回 0。 */
    public static int iconRes(Context c) {
        try {
            return c.getResources().getIdentifier(
                    current(c).mipmapName(), "mipmap", c.getPackageName());
        } catch (Throwable t) {
            return 0;
        }
    }

    /**
     * 切到指定配色。
     *
     * @return null 表示已切换（调用方该提示用户"App 会重启一下"），否则是失败原因
     */
    public static String apply(Context c, Variant target) {
        try {
            PackageManager pm = c.getPackageManager();
            ComponentName want = new ComponentName(c, target.alias);
            Variant cur = current(c);

            // ① 先启用新的（绝不能先禁用旧的，否则中间会出现"没有桌面入口"）
            pm.setComponentEnabledSetting(want,
                    PackageManager.COMPONENT_ENABLED_STATE_ENABLED,
                    PackageManager.DONT_KILL_APP);

            // ② 再禁用其它的
            for (Variant x : all(c)) {
                if (x.id.equals(target.id)) continue;
                pm.setComponentEnabledSetting(new ComponentName(c, x.alias),
                        PackageManager.COMPONENT_ENABLED_STATE_DISABLED,
                        PackageManager.DONT_KILL_APP);
            }

            prefs(c).edit().putString(KEY, target.id).apply();
            Log.i(TAG, "桌面图标已切换: " + cur.id + " → " + target.id);
            // 常驻通知的强调色/大图是构建那一刻定下的，催服务重建一次，
            // 否则通知栏里会一直挂着旧颜色
            DshService.refreshNotification();
            return null;
        } catch (Throwable t) {
            Log.w(TAG, "切图标失败", t);
            return "切换失败: " + t;
        }
    }

    /**
     * 在启动时把组件状态**对齐**到用户选的那一套。
     *
     * <p>为什么需要：组件启用状态存在系统里，而用户可能清了 App 数据、
     * 或者升级时 manifest 默认值把它顶回去了 —— 那就会出现
     * "设置里写着深空蓝，桌面却是白的"。这里每次启动对一次账。
     */
    public static void reconcile(Context c) {
        try {
            String want = prefs(c).getString(KEY, null);
            if (want == null) return;               // 用户没选过，保持 manifest 默认
            Variant cur = current(c);
            PackageManager pm = c.getPackageManager();
            ComponentName cn = new ComponentName(c, cur.alias);
            int state = pm.getComponentEnabledSetting(cn);
            if (state != PackageManager.COMPONENT_ENABLED_STATE_ENABLED) {
                Log.i(TAG, "图标组件状态与设置不一致，重新对齐到 " + cur.id);
                apply(c, cur);
            }
        } catch (Throwable t) {
            Log.w(TAG, "对齐图标状态失败", t);
        }
    }
}
