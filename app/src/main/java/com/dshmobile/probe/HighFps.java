package com.dshmobile.probe;

import android.app.Activity;
import android.content.Context;
import android.os.Build;
import android.os.PowerManager;
import android.util.Log;
import android.view.Display;
import android.view.WindowManager;

/**
 * 让窗口按屏幕**支持的最高刷新率**出帧。
 *
 * <h3>为什么需要这个类（用户报：「帧数仅仅有 60，我希望有 120 帧率」）</h3>
 *
 * 这台机器的屏幕支持 60 / 90 / 120 / 144Hz（`dumpsys display` 实测），
 * 但 **窗口不声明偏好就只能拿到 60Hz**：Android 对没要求的窗口一律按 60Hz 上屏，
 * 屏幕有高刷也不会主动给 —— 于是 WebView 的 rAF 稳定在 16.7ms（=60fps），
 * 用户看到的就是"只有 60 帧、滑动发飘"。
 *
 * CSS 解决不了这件事：CSS 只决定"每帧画什么"，
 * **每帧什么时候送显是窗口属性说了算**。所以只能原生侧开口要：
 *
 * <ol>
 *   <li>{@code LayoutParams.preferredDisplayModeId} —— 直接点名要 120Hz 那个 mode，
 *       最硬、厂商 ROM 普遍认（API 23+）；</li>
 *   <li>{@code LayoutParams.preferredRefreshRate} —— 软偏好，两个一起写更稳。</li>
 * </ol>
 *
 * <h3>为什么不用 SurfaceControl.setFrameRate</h3>
 * 试过：{@code View.getRootSurfaceControl()} 返回的是 {@code AttachedSurfaceControl}
 * （接口），拿不到 {@code setFrameRate}，javac 直接报错。而
 * {@code Window.setFrameRate} 这个方法**根本不存在**。
 * 窗口级 mode 选择已经足够，不必绕那么远。
 *
 * <h3>热量边界</h3>
 * 高刷是耗电的，所以**只在前台要 120**，退后台立刻降回 60（见 MainActivity 的
 * onResume/onPause）—— 这是 0.4.9「发热控制」的延续：看不见的时候不该为高刷耗电。
 */
final class HighFps {

    private static final String TAG = "DSH_FPS";

    /** 用户想要的帧率（屏幕不支持就钳到屏幕最高值，但不超过这个数）。 */
    static final float WANT_Hz = 120f;

    /** 屏幕能给的最高刷新率（拿不到就是 60）。 */
    static float maxRate = 60f;

    /** 最高刷那个 Display.Mode 的 id（-1 = 不知道）。 */
    private static int highModeId = -1;

    /** 60Hz 那个 Display.Mode 的 id（-1 = 不知道）。 */
    private static int lowModeId = -1;

    private HighFps() { }

    /** 探一次屏幕能力。要在 setContentView **之前**调用（之后窗口属性会被重建）。 */
    static void init(Activity act) {
        try {
            Display d = act.getWindowManager().getDefaultDisplay();
            float best = 60f, lowDiff = 1e9f;
            if (Build.VERSION.SDK_INT >= 23) {
                Display.Mode[] modes = d.getSupportedModes();
                if (modes != null) {
                    for (int i = 0; i < modes.length; i++) {
                        float r = modes[i].getRefreshRate();
                        if (r > best) { best = r; highModeId = modes[i].getModeId(); }
                        float diff = Math.abs(r - 60f);
                        if (diff < lowDiff) { lowDiff = diff; lowModeId = modes[i].getModeId(); }
                    }
                }
            }
            if (d.getRefreshRate() > best) best = d.getRefreshRate();
            maxRate = best;
            Log.i(TAG, "screen max=" + best + "Hz highMode=" + highModeId
                       + " lowMode=" + lowModeId + " current=" + d.getRefreshRate() + "Hz");
        } catch (Throwable t) {
            Log.i(TAG, "init failed: " + t);
        }
    }

    /** 系统是否处于低电量 / 省电模式（API 21+，minSdk 24 恒可用）。 */
    static boolean isPowerSave(Context c) {
        if (c == null) return false;
        try {
            PowerManager pm = (PowerManager) c.getSystemService(Context.POWER_SERVICE);
            return pm != null && pm.isPowerSaveMode();
        } catch (Throwable ignore) {
            return false;
        }
    }

    /**
     * 要求窗口按 {@code targetHz} 出帧。
     *
     * <p>低电量模式（{@link #isPowerSave}）下强制降回 60Hz：系统此时会锁帧降频，
     * 窗口继续硬要 120/144Hz mode 反而会与 ROM 刷新率调度冲突导致卡顿掉帧。
     *
     * @param act      当前 Activity
     * @param targetHz 期望帧率（前台传 {@link #WANT_Hz}，后台传 60）
     */
    static void request(Activity act, float targetHz) {
        if (act == null) return;
        final boolean powerSave = isPowerSave(act);
        final boolean wantHigh = !powerSave && targetHz > 61f;
        final float hz = wantHigh ? Math.min(targetHz, maxRate) : 60f;
        try {
            WindowManager.LayoutParams lp = act.getWindow().getAttributes();
            boolean changed = false;
            if (Build.VERSION.SDK_INT >= 23) {
                int modeId = wantHigh ? highModeId : lowModeId;
                if (modeId > 0 && lp.preferredDisplayModeId != modeId) {
                    lp.preferredDisplayModeId = modeId;
                    changed = true;
                }
            }
            if (lp.preferredRefreshRate != hz) {
                lp.preferredRefreshRate = hz;
                changed = true;
            }
            if (changed) act.getWindow().setAttributes(lp);
            Log.i(TAG, "request " + hz + "Hz (powerSave=" + powerSave + ") mode=" + lp.preferredDisplayModeId
                       + " → now " + getScreenRate(act) + "Hz");
        } catch (Throwable t) {
            Log.i(TAG, "request " + targetHz + "Hz failed: " + t);
        }
    }

    /** 当前屏幕真实刷新率（Hz）。 */
    static float getScreenRate(Activity act) {
        try {
            Display d = act.getWindowManager().getDefaultDisplay();
            return d.getRefreshRate();
        } catch (Throwable t) {
            return 0f;
        }
    }

    /** 给日志/诊断用的一句话。 */
    static String describe(Activity act) {
        boolean ps = isPowerSave(act);
        return "屏幕最高 " + maxRate + "Hz · 当前 " + getScreenRate(act) + "Hz"
             + " · 目标 " + (ps ? 60f : Math.min(WANT_Hz, maxRate)) + "Hz"
             + (ps ? "（低电量模式）" : "")
             + " · mode=" + (highModeId > 0 ? highModeId : "-");
    }
}
