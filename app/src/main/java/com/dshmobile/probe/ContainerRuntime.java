package com.dshmobile.probe;

import android.content.Context;

import java.io.File;
import java.util.List;

/**
 * 统一的容器运行时 SPI 接口：将容器选择、UI、会话与插件管理同底层执行后端彻底解耦。
 *
 * <p>新增后端只需实现本接口并通过 {@link RuntimeRegistry#register(ContainerRuntime)} 注册，
 * 无需在各 Activity 中散落容器类型判断。
 */
public interface ContainerRuntime {

    /** 后端模式标识。 */
    RuntimeMode mode();

    /** 能力与就绪状态探测（纯只读，绝不修改任何文件）。 */
    ProbeResult probe(Context ctx, File base);

    /** 幂等准备本后端所需的独立运行库/加载器/包装脚本，严禁改写其他后端的 rootfs 系统文件。 */
    void prepare(Context ctx, File base) throws Exception;

    /** 构造启动 DSH Web 主进程的 ProcessBuilder。 */
    ProcessBuilder buildDshWebProcess(
            Context ctx, File base, String apiKey, String tokenDir,
            List<String> relayEnv, int heapMb) throws Exception;

    /** 构造执行单条 Shell 命令的 ProcessBuilder（供容器终端、自检、常驻服务使用）。 */
    ProcessBuilder buildShellProcess(
            Context ctx, File base, String shellCmd, String tokenDir, String apiKey);

    /** 构造执行 Node 命令的 ProcessBuilder（如 node --version）。 */
    ProcessBuilder buildNodeProcess(
            Context ctx, File base, List<String> nodeArgs, String tokenDir);

    /** 构造执行 dsh plugin --profile web <args...> 的 ProcessBuilder。 */
    ProcessBuilder buildDshPluginProcess(
            Context ctx, File base, String tokenDir, String registryOverride,
            String... pluginArgs) throws Exception;

    /** 健康检查（验证核心运行库/加载器与最小进程能力）。 */
    HealthResult checkHealth(Context ctx, File base);

    /** 停止本后端残留进程，返回清理的进程数量。 */
    int stopProcesses(File base);

    /** 恢复/修复本后端运行环境（不动用户会话与配置），返回可读日志。 */
    String recover(Context ctx, File base);

    /** 本后端独立的运行库、缓存与系统文件目录。 */
    File runtimeRoot(File base);

    /** 是否运行在裸 Android 宿主机路径语义下（无 PRoot 虚拟 /root）。 */
    boolean usesBareHostPaths();

    /** 能力探测结果。 */
    final class ProbeResult {
        public final RuntimeMode mode;
        public final boolean available;
        public final boolean ready;
        public final boolean hasFullDevTools;
        public final boolean supportsOnDemandDev;
        public final String statusLabel;
        public final String missingReason;
        public final long diskBytes;

        public ProbeResult(RuntimeMode mode, boolean available, boolean ready,
                           boolean hasFullDevTools, boolean supportsOnDemandDev,
                           String statusLabel, String missingReason, long diskBytes) {
            this.mode = mode;
            this.available = available;
            this.ready = ready;
            this.hasFullDevTools = hasFullDevTools;
            this.supportsOnDemandDev = supportsOnDemandDev;
            this.statusLabel = statusLabel;
            this.missingReason = missingReason;
            this.diskBytes = diskBytes;
        }
    }

    /** 健康检查结果。 */
    final class HealthResult {
        public final boolean healthy;
        public final boolean passedThroughSelfLoader;
        public final String summary;

        public HealthResult(boolean healthy, boolean passedThroughSelfLoader, String summary) {
            this.healthy = healthy;
            this.passedThroughSelfLoader = passedThroughSelfLoader;
            this.summary = summary;
        }
    }
}
