package com.dshmobile.probe;

import android.content.Context;
import android.content.SharedPreferences;
import android.net.ConnectivityManager;
import android.net.LinkProperties;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.os.SystemClock;
import android.util.Log;

import java.io.File;
import java.io.FileOutputStream;
import java.net.Inet4Address;
import java.net.Inet6Address;
import java.net.InetAddress;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * 切网状态监控 + 实时 Android DNS 同步 + 网络代次发布器（借鉴 DSHA #1 & #2）。
 *
 * <h3>核心职责</h3>
 * <ol>
 *   <li>监听 Android 默认网络变化（{@link ConnectivityManager#registerDefaultNetworkCallback}，API 24+）。</li>
 *   <li>当默认网络切换、重新通过 VALIDATED 验证或解除后台阻断时，原子更新
 *       {@code <rootfs>/run/dsh-network/epoch}（单行 ASCII 代次），通知 Node 侧
 *       {@code su-preload.cjs} 立即回收空闲外网僵尸连接、对卡死流启动 20s 宽限回收；
 *       纯断网本身不推进代次。</li>
 *   <li>实时把当前网络 {@link LinkProperties#getDnsServers()} 写入
 *       {@code <rootfs>/etc/resolv.conf}，让裸 Android / 容器内 Node 与 glibc 始终拿到真实 DNS。</li>
 *   <li>保存用户的 DNS 解析模式偏好（{@code auto} 双栈兜底 / {@code ipv4} 纯 IPv4 / {@code native} 原生）
 *       及切网连接回收总开关。</li>
 * </ol>
 */
public final class NetworkEpochMonitor {

    private static final String TAG = "TDSH_NET";
    private static final String KEY_DNS_MODE = "net_dns_mode";
    private static final String KEY_NET_EPOCH_ENABLED = "net_epoch_enabled";

    public static final String DNS_AUTO = "auto";
    public static final String DNS_IPV4 = "ipv4";
    public static final String DNS_NATIVE = "native";

    private static final AtomicInteger SEQ = new AtomicInteger(0);
    private static volatile boolean sStarted = false;
    private static volatile Network sActiveNet = null;
    private static volatile boolean sWasValidated = false;
    private static volatile boolean sWasBlocked = false;
    private static volatile String sLastEpoch = "";
    private static volatile int sSwitchCount = 0;

    private NetworkEpochMonitor() { }

    static final String PUBLIC_FIRST = "dns_public_first";

    public static String dnsMode(Context c) {
        SharedPreferences sp = c.getSharedPreferences(DshService.PREFS, Context.MODE_PRIVATE);
        String v = sp.getString(KEY_DNS_MODE, DNS_AUTO);
        if (DNS_IPV4.equals(v) || DNS_NATIVE.equals(v)) return v;
        return DNS_AUTO;
    }

    public static void setDnsMode(Context c, String mode) {
        String clean = (DNS_IPV4.equals(mode) || DNS_NATIVE.equals(mode)) ? mode : DNS_AUTO;
        c.getSharedPreferences(DshService.PREFS, Context.MODE_PRIVATE)
                .edit().putString(KEY_DNS_MODE, clean).apply();
    }

    public static boolean isNetEpochEnabled(Context c) {
        return c.getSharedPreferences(DshService.PREFS, Context.MODE_PRIVATE)
                .getBoolean(KEY_NET_EPOCH_ENABLED, true);
    }

    public static void setNetEpochEnabled(Context c, boolean enabled) {
        c.getSharedPreferences(DshService.PREFS, Context.MODE_PRIVATE)
                .edit().putBoolean(KEY_NET_EPOCH_ENABLED, enabled).apply();
    }

    public static String currentEpoch() {
        return sLastEpoch;
    }

    public static int switchCount() {
        return sSwitchCount;
    }

    public static File epochFile(File base) {
        return new File(new File(base, "rootfs"), "run/dsh-network/epoch");
    }

    public static File resolvFile(File base) {
        return new File(new File(base, "rootfs"), "etc/resolv.conf");
    }

    /** 启动全 App 唯一的默认网络监听器（幂等，API 24+ 安全）。 */
    public static synchronized void start(final Context ctx) {
        final Context app = ctx.getApplicationContext();
        final File base = Env.base(app);
        // 先落一次初始 resolv.conf 与基线 epoch，确保 Node 首次启动前就有可用 DNS
        syncDnsFromSystem(app, base);
        if (sLastEpoch.isEmpty()) {
            writeEpoch(base, nextEpochValue());
        }
        if (sStarted) return;
        sStarted = true;

        try {
            ConnectivityManager cm = (ConnectivityManager) app.getSystemService(Context.CONNECTIVITY_SERVICE);
            if (cm == null) return;
            cm.registerDefaultNetworkCallback(new ConnectivityManager.NetworkCallback() {
                @Override
                public void onAvailable(Network network) {
                    boolean changed = (sActiveNet == null || !sActiveNet.equals(network));
                    sActiveNet = network;
                    sWasBlocked = false;
                    syncDnsForNetwork(app, cm, network, base);
                    if (changed) {
                        advanceEpoch(base, "network-available");
                    }
                }

                @Override
                public void onCapabilitiesChanged(Network network, NetworkCapabilities caps) {
                    if (caps == null) return;
                    boolean validated = caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED);
                    boolean sameNet = (sActiveNet != null && sActiveNet.equals(network));
                    if (!sameNet) {
                        sActiveNet = network;
                        sWasValidated = validated;
                        syncDnsForNetwork(app, cm, network, base);
                        advanceEpoch(base, "network-caps-switch");
                        return;
                    }
                    if (!sWasValidated && validated) {
                        sWasValidated = true;
                        advanceEpoch(base, "network-validated");
                    } else {
                        sWasValidated = validated;
                    }
                }

                @Override
                public void onLinkPropertiesChanged(Network network, LinkProperties lp) {
                    if (lp != null) {
                        writeResolvConf(app, base, extractDnsIps(lp));
                    }
                }

                @Override
                public void onBlockedStatusChanged(Network network, boolean blocked) {
                    if (sWasBlocked && !blocked) {
                        sWasBlocked = false;
                        advanceEpoch(base, "network-unblocked");
                    } else {
                        sWasBlocked = blocked;
                    }
                }

                @Override
                public void onLost(Network network) {
                    // 纯断网不推进代次：断网时新建连接也无益，保留可能恢复的流
                    if (sActiveNet != null && sActiveNet.equals(network)) {
                        sActiveNet = null;
                        sWasValidated = false;
                    }
                }
            });
            Log.i(TAG, "默认网络监听已启动");
        } catch (Throwable t) {
            Log.w(TAG, "注册默认网络监听失败: " + t);
        }
    }

    /** 主动同步一次当前系统默认网络 DNS（启动前调用）。 */
    public static void syncDnsFromSystem(Context ctx, File base) {
        try {
            ConnectivityManager cm = (ConnectivityManager) ctx.getSystemService(Context.CONNECTIVITY_SERVICE);
            if (cm != null) {
                Network net = cm.getActiveNetwork();
                if (net != null) {
                    syncDnsForNetwork(ctx, cm, net, base);
                    return;
                }
            }
        } catch (Throwable ignore) { }
        writeResolvConf(ctx, base, new ArrayList<>());
    }

    private static void syncDnsForNetwork(Context ctx, ConnectivityManager cm, Network network, File base) {
        try {
            LinkProperties lp = cm.getLinkProperties(network);
            writeResolvConf(ctx, base, lp != null ? extractDnsIps(lp) : new ArrayList<>());
        } catch (Throwable ignore) {
            writeResolvConf(ctx, base, new ArrayList<>());
        }
    }

    private static List<String> extractDnsIps(LinkProperties lp) {
        Set<String> ips = new LinkedHashSet<>();
        try {
            List<InetAddress> servers = lp.getDnsServers();
            if (servers != null) {
                // IPv4 优先，剔除链路本地 / 回环 / 未指定地址（无 scope id 的 fe80:: 会让 glibc/c-ares 空等超时）
                for (InetAddress a : servers) {
                    if (a instanceof Inet4Address) {
                        if (a.isLoopbackAddress() || a.isAnyLocalAddress() || a.isLinkLocalAddress()) continue;
                        String host = a.getHostAddress();
                        if (host != null && !host.isEmpty()) ips.add(host);
                    }
                }
                for (InetAddress a : servers) {
                    if (a instanceof Inet6Address) {
                        if (a.isLoopbackAddress() || a.isAnyLocalAddress() || a.isLinkLocalAddress()) continue;
                        String host = a.getHostAddress();
                        if (host != null && !host.isEmpty()) {
                            int pct = host.indexOf('%');
                            ips.add(pct > 0 ? host.substring(0, pct) : host);
                        }
                    }
                }
            }
        } catch (Throwable ignore) { }
        return new ArrayList<>(ips);
    }

    private static synchronized void writeResolvConf(Context ctx, File base, List<String> systemDns) {
        try {
            File f = resolvFile(base);
            File parent = f.getParentFile();
            if (parent != null && !parent.exists()) {
                //noinspection ResultOfMethodCallIgnored
                parent.mkdirs();
            }
            // glibc 只采用前三个地址。默认保留系统优先（内网、VPN、DNS64），
            // 用户选择公共优先时也为系统解析器留一个位置。
            boolean publicFirst = ctx != null && ctx.getSharedPreferences(DshService.PREFS,
                    Context.MODE_PRIVATE).getBoolean(PUBLIC_FIRST, false);
            boolean cn = ctx == null || Region.isCn(ctx);
            Set<String> merged = new LinkedHashSet<>();
            if (publicFirst) merged.add(cn ? "223.5.5.5" : "8.8.8.8");
            int sysCount = 0;
            for (String ip : systemDns) {
                if (merged.add(ip) && ++sysCount >= (publicFirst ? 1 : 2)) break;
            }
            merged.add(cn ? "223.5.5.5" : "8.8.8.8");
            merged.add(cn ? "119.29.29.29" : "1.1.1.1");
            merged.add(cn ? "1.1.1.1" : "223.5.5.5");
            StringBuilder sb = new StringBuilder();
            for (String ip : merged) sb.append("nameserver ").append(ip).append('\n');
            sb.append("options timeout:1 attempts:1\n");
            if (f.isFile() && f.length() == sb.length() && sb.toString().equals(Env.readFileText(f))) return;
            atomicWrite(f, sb.toString());
        } catch (Throwable t) {
            Log.w(TAG, "写 resolv.conf 失败: " + t);
        }
    }

    private static String nextEpochValue() {
        long mono = SystemClock.elapsedRealtime();
        int seq = SEQ.incrementAndGet();
        return mono + "-" + seq;
    }

    private static void advanceEpoch(File base, String reason) {
        String val = nextEpochValue();
        sSwitchCount++;
        writeEpoch(base, val);
        Log.i(TAG, "网络代次推进 [" + reason + "] -> " + val);
    }

    private static void writeEpoch(File base, String val) {
        sLastEpoch = val;
        try {
            File f = epochFile(base);
            File parent = f.getParentFile();
            if (parent != null && !parent.exists()) {
                //noinspection ResultOfMethodCallIgnored
                parent.mkdirs();
            }
            atomicWrite(f, val + "\n");
        } catch (Throwable t) {
            Log.w(TAG, "写网络代次失败: " + t);
        }
    }

    private static void atomicWrite(File target, String content) throws Exception {
        File tmp = new File(target.getParentFile(), target.getName() + ".tmp");
        try (FileOutputStream fos = new FileOutputStream(tmp)) {
            fos.write(content.getBytes(StandardCharsets.UTF_8));
            fos.flush();
        }
        if (!tmp.renameTo(target)) {
            try (FileOutputStream fos = new FileOutputStream(target)) {
                fos.write(content.getBytes(StandardCharsets.UTF_8));
                fos.flush();
            }
            //noinspection ResultOfMethodCallIgnored
            tmp.delete();
        }
    }
}
