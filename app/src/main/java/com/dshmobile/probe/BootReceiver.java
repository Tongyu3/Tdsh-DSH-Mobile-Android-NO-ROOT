package com.dshmobile.probe;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.os.Build;
import android.util.Log;

/**
 * 开机 / 应用更新后**预热容器**，让下一次打开 App 是秒开。
 *
 * <h3>为什么值得做</h3>
 * 实测冷启动时间轴：proot 0.6s → 拉起 dsh 0.7s → **dsh 就绪 13~15s** → 页面再 1~2s。
 * 那 13 秒全在容器里：node 解析几十 MB 的插件 JS，proot 的 ptrace 翻译又把它放大一截。
 * 只要 dsh 先跑起来，用户点开 App 就是「把就绪的 URL 交给 WebView」——不到 1 秒。
 *
 * <h3>两种触发</h3>
 * <ul>
 *   <li>{@code BOOT_COMPLETED}：开机后先把容器拉起来（前台服务，有常驻通知）；</li>
 *   <li>{@code MY_PACKAGE_REPLACED}：App 升级后进程被杀过一次，顺手也预热。</li>
 * </ul>
 *
 * <h3>边界</h3>
 * 容器没装好就什么都不做（不能凭空起一个不存在的 rootfs）；
 * 所有异常一律吞掉 —— 开机广播里崩一次会影响系统对本 App 的印象，
 * 而预热失败最多就是下次打开 App 回到原来的冷启动节奏，属于可接受退化。
 */
public class BootReceiver extends BroadcastReceiver {

    private static final String TAG = "DSH_BOOT";

    @Override
    public void onReceive(Context c, Intent i) {
        if (c == null || i == null) return;
        String a = i.getAction();
        if (!Intent.ACTION_BOOT_COMPLETED.equals(a)
                && !Intent.ACTION_MY_PACKAGE_REPLACED.equals(a)) return;
        try {
            if (!Env.isInstalled(Env.base(c))) {
                Log.i(TAG, "容器没装好，跳过预热");
                return;
            }
            if (DshService.isUserStopped(c)) {
                Log.i(TAG, "用户已手动停止 DSH，跳过预热");
                return;
            }
            // 新内核未装完前绝不抢先拉起旧 dsh（避免与启动前无损升级冲突）
            if (KernelUpgrade.bundledNewer(c) || !KernelUpgrade.missingNestedPackages(c).isEmpty()) {
                Log.i(TAG, "检测到待升级/补齐内核，跳过预热，交由启动流程先完成升级");
                return;
            }
            Intent svc = new Intent(c, DshService.class);
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                c.startForegroundService(svc);
            } else {
                c.startService(svc);
            }
            Surface.emit(c, "app", "开机/更新后预热容器（" + a + "）");
            Log.i(TAG, "已请求预热：" + a);
        } catch (Throwable t) {
            Log.w(TAG, "预热失败（不影响使用）", t);
        }
    }
}
