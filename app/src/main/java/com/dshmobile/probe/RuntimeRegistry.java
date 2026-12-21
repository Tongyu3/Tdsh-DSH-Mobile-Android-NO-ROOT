package com.dshmobile.probe;

import android.content.Context;
import android.content.SharedPreferences;

import java.io.File;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 容器运行时注册表与模式选择真源。
 *
 * <h3>核心设计约束</h3>
 * <ul>
 *   <li>新增后端只需调用 {@link #register(ContainerRuntime)}，无需修改 UI 页面或分散判断；</li>
 *   <li>已安装的老用户自动默认沿用既有模式（正式版已装 Ubuntu → {@link RuntimeMode#COMPAT_PROOT}，
 *       su 版已装精简 glibc → {@link RuntimeMode#EXPRESS_SU}），不强制弹窗打断；</li>
 *   <li>明确区分“用户期望模式”与“当前实际运行后端”（{@link #activeMode()}），
 *       绝不静默降级后把成绩记入自研模式；</li>
 *   <li>后台自启（{@link BootReceiver} / {@link DshService}）不弹窗、不等待。</li>
 * </ul>
 */
public final class RuntimeRegistry {

    private static final String KEY_SELECTED_MODE = "runtime_selected_mode";
    private static final String KEY_ASK_ON_LAUNCH = "runtime_ask_on_launch";
    private static final String KEY_LAST_GOOD_MODE = "runtime_last_good_mode";

    private static final Map<RuntimeMode, ContainerRuntime> REGISTRY = new LinkedHashMap<>();
    private static volatile RuntimeMode sActiveMode = null;
    private static volatile boolean sActivePassedSelfLoader = false;
    private static volatile String sActiveProofSummary = "";

    static {
        register(new CompatProotRuntime());
        register(new ExpressSuRuntime());
        register(new NativeLoaderRuntime());
    }

    private RuntimeRegistry() { }

    public static synchronized void register(ContainerRuntime rt) {
        if (rt != null && rt.mode() != null) {
            REGISTRY.put(rt.mode(), rt);
        }
    }

    public static synchronized ContainerRuntime get(RuntimeMode mode) {
        ContainerRuntime rt = REGISTRY.get(mode);
        if (rt != null) return rt;
        return REGISTRY.get(defaultFlavorMode());
    }

    public static synchronized List<ContainerRuntime> all() {
        return Collections.unmodifiableList(new ArrayList<>(REGISTRY.values()));
    }

    public static RuntimeMode defaultFlavorMode() {
        return BuildConfig.IS_SU_EDITION ? RuntimeMode.EXPRESS_SU : RuntimeMode.COMPAT_PROOT;
    }

    private static SharedPreferences prefs(Context c) {
        return c.getApplicationContext().getSharedPreferences(DshService.PREFS, Context.MODE_PRIVATE);
    }

    /** 用户是否已显式保存过运行模式选择。 */
    public static boolean hasExplicitSelection(Context c) {
        if (c == null) return false;
        String raw = prefs(c).getString(KEY_SELECTED_MODE, null);
        return RuntimeMode.fromId(raw) != null;
    }

    /**
     * 当前配置的期望运行模式：
     * 已显式选择则取配置；否则老用户默认沿用原有容器模式（不强制迁移）。
     */
    public static RuntimeMode selectedMode(Context c) {
        if (c == null) return defaultFlavorMode();
        String raw = prefs(c).getString(KEY_SELECTED_MODE, null);
        RuntimeMode saved = RuntimeMode.fromId(raw);
        if (saved != null) return saved;
        return detectLegacyDefault(c);
    }

    /** 根据磁盘既有容器判断老用户的默认模式（纯只读）。 */
    public static RuntimeMode detectLegacyDefault(Context c) {
        if (c == null) return defaultFlavorMode();
        File base = Env.base(c);
        File rf = new File(base, "rootfs");
        if (BuildConfig.IS_SU_EDITION) {
            return RuntimeMode.EXPRESS_SU;
        }
        if (new File(rf, "usr/bin/bash").isFile() || new File(rf, "bin/bash").isFile()) {
            return RuntimeMode.COMPAT_PROOT;
        }
        return RuntimeMode.COMPAT_PROOT;
    }

    /** 仅由 {@link RuntimeSwitchManager} 或容器选择页提交选择。 */
    public static void commitSelectedMode(Context c, RuntimeMode mode) {
        if (c == null || mode == null) return;
        prefs(c).edit().putString(KEY_SELECTED_MODE, mode.id).apply();
    }

    /** 记录最近一次成功跑通的稳定模式（供切换失败自动回退）。 */
    public static RuntimeMode lastGoodMode(Context c) {
        if (c == null) return defaultFlavorMode();
        RuntimeMode m = RuntimeMode.fromId(prefs(c).getString(KEY_LAST_GOOD_MODE, null));
        return m != null ? m : detectLegacyDefault(c);
    }

    public static void markLastGoodMode(Context c, RuntimeMode mode) {
        if (c == null || mode == null) return;
        prefs(c).edit().putString(KEY_LAST_GOOD_MODE, mode.id).apply();
    }

    public static boolean isAskOnLaunch(Context c) {
        if (c == null) return false;
        return prefs(c).getBoolean(KEY_ASK_ON_LAUNCH, false);
    }

    public static void setAskOnLaunch(Context c, boolean ask) {
        if (c == null) return;
        prefs(c).edit().putBoolean(KEY_ASK_ON_LAUNCH, ask).apply();
    }

    /**
     * 前台打开 App 时是否需要弹出容器选择器：
     * <ul>
     *   <li>若开启了“每次启动询问” → true；</li>
     *   <li>若已记住选择 → false（零额外倒计时，直接启动）；</li>
     *   <li>若从未选择且磁盘已有老容器 → 自动默认老模式并记住，不弹窗；</li>
     *   <li>全新安装且未选过 → true（首次进入提供选择）。</li>
     * </ul>
     * 注意：后台自启（BootReceiver / DshService）绝不调用此弹窗逻辑。
     */
    public static boolean shouldPromptSelectorOnForegroundLaunch(Context c) {
        if (c == null) return false;
        if (isAskOnLaunch(c)) return true;
        if (hasExplicitSelection(c)) return false;
        File base = Env.base(c);
        boolean legacyInstalled = Env.isInstalled(base);
        if (legacyInstalled) {
            RuntimeMode def = detectLegacyDefault(c);
            commitSelectedMode(c, def);
            markLastGoodMode(c, def);
            return false;
        }
        return true;
    }

    /** 记录当前 DshService 真实启动的后端及自研加载器实证状态（绝不谎报）。 */
    public static void reportActiveRuntime(RuntimeMode mode, boolean passedSelfLoader, String proof) {
        sActiveMode = mode;
        sActivePassedSelfLoader = passedSelfLoader;
        sActiveProofSummary = proof == null ? "" : proof;
    }

    public static void clearActiveRuntime() {
        sActiveMode = null;
        sActivePassedSelfLoader = false;
        sActiveProofSummary = "";
    }

    public static RuntimeMode activeMode() {
        return sActiveMode;
    }

    public static boolean activePassedSelfLoader() {
        return sActivePassedSelfLoader;
    }

    public static String activeProofSummary() {
        return sActiveProofSummary;
    }

    public static ContainerRuntime current(Context c) {
        RuntimeMode m = sActiveMode != null ? sActiveMode : selectedMode(c);
        return get(m);
    }

    /** 当前实际运行或已选中的后端是否采用裸 Android 宿主机路径（非 PRoot）。 */
    public static boolean isBareHostMode(Context c) {
        return current(c).usesBareHostPaths();
    }

    /** 给 UI 状态条展示的真实后端标签（明确标出实际生效后端）。 */
    public static String activeBadge(Context c) {
        RuntimeMode act = sActiveMode;
        RuntimeMode sel = selectedMode(c);
        if (act == null) return sel.displayName + "（待启动）";
        if (act != sel) {
            return act.displayName + "（已回退，期望 " + sel.displayName + "）";
        }
        if (act == RuntimeMode.NATIVE_LOADER_EXP && !sActivePassedSelfLoader) {
            return act.displayName + "（未通过加载器校验）";
        }
        return act.displayName + " · " + act.shortBadge;
    }
}
