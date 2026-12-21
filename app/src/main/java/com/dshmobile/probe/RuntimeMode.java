package com.dshmobile.probe;

/**
 * Tdsh 容器运行模式枚举（与包名/Flavor 解耦）。
 *
 * <p>同一实验版 App 内支持三种模式：
 * <ul>
 *   <li>{@link #COMPAT_PROOT}：兼容模式（PRoot + 完整 Ubuntu 24.04，完整基线与恢复入口）</li>
 *   <li>{@link #EXPRESS_SU}：极速模式（精简 glibc + 官方 Node 直跑，零 PRoot，明确提示缺少编译工具链）</li>
 *   <li>{@link #NATIVE_LOADER_EXP}：自研模式（实验，通过 Tdsh 自研 ARM64 ELF64 用户态加载器
 *       {@code tdsh-loader} 装载官方 Node + DSH，并支持按需拉起 Linux 开发执行端）</li>
 * </ul>
 */
public enum RuntimeMode {

    COMPAT_PROOT(
            "compat_proot",
            "兼容模式",
            "PRoot + Ubuntu",
            "保留现有 PRoot + 完整 Ubuntu 24.04 容器，全部 Linux 开发工具与插件完全兼容，作为稳定基线与恢复入口。",
            "完整 Linux 开发链（GCC/G++/CMake/Make/Python/Git/Bash/apt）",
            "约 150 MB 下载 · 约 550 MB 磁盘（老用户已安装无需重下）",
            true
    ),

    EXPRESS_SU(
            "express_su",
            "极速模式",
            "精简 glibc 直跑",
            "复用精简 glibc + 官方 Node 24 直接运行 DSH，免 PRoot 拦截，启动快；不含完整 Linux 编译工具链。",
            "仅基础 Shell / Node / DSH 插件；缺少 GCC/G++/CMake/Make/Python/Git/apt",
            "内置精简运行库（零额外系统下载）· 约 35 MB 独立运行库空间",
            false
    ),

    NATIVE_LOADER_EXP(
            "native_loader_exp",
            "自研模式（实验）",
            "tdsh-loader",
            "由 Tdsh 自研 ARM64 用户态 ELF64 加载器直接装载官方未改写 Node + DSH（普通对话 0 个 PRoot 进程），开发任务按需拉起 Linux 执行端。",
            "主进程自研直跑 + 按需 Linux 开发端（安装 Ubuntu 后可用 GCC/G++/CMake/Python/Git）",
            "内置自研加载器 + 精简运行库（约 35 MB 隔离空间；按需开发端复用 Ubuntu 容器）",
            false
    );

    public final String id;
    public final String displayName;
    public final String shortBadge;
    public final String description;
    public final String devCapability;
    public final String diskRequirement;
    public final boolean requiresUbuntuRootfs;

    RuntimeMode(String id, String displayName, String shortBadge,
                String description, String devCapability, String diskRequirement,
                boolean requiresUbuntuRootfs) {
        this.id = id;
        this.displayName = displayName;
        this.shortBadge = shortBadge;
        this.description = description;
        this.devCapability = devCapability;
        this.diskRequirement = diskRequirement;
        this.requiresUbuntuRootfs = requiresUbuntuRootfs;
    }

    public static RuntimeMode fromId(String id) {
        if (id == null) return null;
        for (RuntimeMode m : values()) {
            if (m.id.equals(id)) return m;
        }
        return null;
    }
}
