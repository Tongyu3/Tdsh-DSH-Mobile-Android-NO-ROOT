package com.dshmobile.probe;

import android.content.Context;
import android.util.Log;

import java.io.File;
import java.io.RandomAccessFile;
import java.nio.channels.FileChannel;
import java.nio.channels.FileLock;

/**
 * 容器模式事务性安全切换管理器。
 *
 * <h3>数据安全与单写入者硬规则</h3>
 * <ol>
 *   <li>持有跨线程/跨操作文件锁 {@code runtime-switch.lock}，防止并发切换；</li>
 *   <li>切换前检查未完成任务（后台常驻任务与按需开发任务），防止中断写盘或双写同一会话历史；</li>
 *   <li>完整停止旧写入者（停止 DSH 与旧后端全部残留进程），确认无旧写入者后再准备目标后端；</li>
 *   <li>在目标后端隔离目录中执行 {@link ContainerRuntime#prepare} 与 {@link ContainerRuntime#checkHealth}；</li>
 *   <li>目标校验通过后才原子提交选择；任何一步失败自动回滚到上一个可用模式，并明确报告原因。</li>
 * </ol>
 */
public final class RuntimeSwitchManager {

    private static final String TAG = "TDSH_RT_SWITCH";
    private static final Object MEM_LOCK = new Object();

    private RuntimeSwitchManager() { }

    public static final class SwitchResult {
        public final boolean success;
        public final RuntimeMode activeMode;
        public final boolean rolledBack;
        public final String message;

        public SwitchResult(boolean success, RuntimeMode activeMode, boolean rolledBack, String message) {
            this.success = success;
            this.activeMode = activeMode;
            this.rolledBack = rolledBack;
            this.message = message;
        }
    }

    /**
     * 阻塞执行一次安全的容器运行模式切换（请在后台线程调用）。
     *
     * @param forceStopTasks true = 允许中止未完成的开发/后台任务后切换；false = 存在未完成任务时拒绝切换
     */
    public static SwitchResult switchTo(Context ctx, RuntimeMode targetMode, boolean forceStopTasks) {
        if (ctx == null || targetMode == null) {
            return new SwitchResult(false, RuntimeRegistry.selectedMode(ctx), false, "无效参数");
        }
        final Context app = ctx.getApplicationContext();
        final File base = Env.base(app);

        synchronized (MEM_LOCK) {
            File lockFile = new File(base, "runtime-switch.lock");
            try (RandomAccessFile raf = new RandomAccessFile(lockFile, "rw");
                 FileChannel ch = raf.getChannel()) {
                FileLock fl = ch.tryLock();
                if (fl == null) {
                    return new SwitchResult(false, RuntimeRegistry.selectedMode(app), false,
                            "另一个容器切换操作正在进行，请稍候再试");
                }
                try {
                    return switchLocked(app, base, targetMode, forceStopTasks);
                } finally {
                    try { fl.release(); } catch (Throwable ignore) { }
                }
            } catch (Throwable t) {
                Log.e(TAG, "切换锁异常", t);
                return new SwitchResult(false, RuntimeRegistry.selectedMode(app), false,
                        "切换异常：" + t.getMessage());
            }
        }
    }

    private static SwitchResult switchLocked(Context app, File base,
                                             RuntimeMode targetMode, boolean forceStopTasks) {
        RuntimeMode prevMode = RuntimeRegistry.selectedMode(app);
        RuntimeMode fallbackMode = RuntimeRegistry.lastGoodMode(app);
        ContainerRuntime targetRt = RuntimeRegistry.get(targetMode);
        ContainerRuntime prevRt = RuntimeRegistry.get(prevMode);

        // 1. 目标静态探测：不可用直接拒绝（不动正在运行的旧容器）
        ContainerRuntime.ProbeResult preProbe = targetRt.probe(app, base);
        if (!preProbe.available) {
            return new SwitchResult(false, prevMode, false,
                    targetMode.displayName + " 不可用：" + safe(preProbe.missingReason));
        }

        // 2. 检查未完成任务，严禁双写或静默破坏进行中的任务
        int runningDev = DevExecHostManager.activeTaskCount();
        int runningBg = Services.runningTrackedTaskCount();
        if ((runningDev > 0 || runningBg > 0) && !forceStopTasks) {
            return new SwitchResult(false, prevMode, false,
                    "检测到未完成任务（开发任务 " + runningDev + " 个 / 后台任务 " + runningBg
                            + " 个），请等待结束或确认停止后再切换");
        }

        // 3. 停止旧写入者（严禁两个实例并发写同一份会话历史）
        try {
            DevExecHostManager.stopAllDevDaemons(base);
            DshService.stopForRuntimeSwitch(app);
            prevRt.stopProcesses(base);
            Env.killStaleDsh(base);
            // 等待内核回收文件锁与端口
            Thread.sleep(600L);
            Env.cleanStaleLocks(base);
        } catch (Throwable t) {
            Log.w(TAG, "停止旧运行时告警", t);
        }

        // 4. 在目标后端独立目录准备运行库并校验
        try {
            if (preProbe.ready) {
                targetRt.prepare(app, base);
                ContainerRuntime.HealthResult hr = targetRt.checkHealth(app, base);
                if (!hr.healthy) {
                    return rollback(app, fallbackMode,
                            targetMode.displayName + " 自检未通过（" + hr.summary + "），已回退至 " + fallbackMode.displayName);
                }
            }
            // 5. 校验通过后原子提交模式选择
            RuntimeRegistry.commitSelectedMode(app, targetMode);
            if (preProbe.ready) {
                RuntimeRegistry.markLastGoodMode(app, targetMode);
            }
            Log.i(TAG, "容器运行模式已切换：" + prevMode.id + " -> " + targetMode.id);
            DshService.requestManualRestart(app);
            return new SwitchResult(true, targetMode, false,
                    "已切换至 " + targetMode.displayName + (preProbe.ready ? "（校验通过，正在重启 DSH）" : "（需完成初始化）"));
        } catch (Throwable t) {
            Log.e(TAG, "准备目标运行时失败", t);
            return rollback(app, fallbackMode,
                    "准备 " + targetMode.displayName + " 失败（" + t.getMessage() + "），已回退至 " + fallbackMode.displayName);
        }
    }

    private static SwitchResult rollback(Context app, RuntimeMode fallbackMode, String reason) {
        RuntimeRegistry.commitSelectedMode(app, fallbackMode);
        DshService.requestManualRestart(app);
        return new SwitchResult(false, fallbackMode, true, reason);
    }

    private static String safe(String s) {
        return (s == null || s.trim().isEmpty()) ? "未知原因" : s.trim();
    }
}
