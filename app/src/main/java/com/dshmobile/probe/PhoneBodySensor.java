package com.dshmobile.probe;

import android.app.AppOpsManager;
import android.app.KeyguardManager;
import android.app.usage.UsageEvents;
import android.app.usage.UsageStats;
import android.app.usage.UsageStatsManager;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.hardware.Sensor;
import android.hardware.SensorEvent;
import android.hardware.SensorEventListener;
import android.hardware.SensorManager;
import android.net.ConnectivityManager;
import android.net.NetworkInfo;
import android.os.BatteryManager;
import android.os.Build;
import android.os.PowerManager;
import android.os.Process;
import android.os.SystemClock;
import android.provider.Settings;
import android.util.Log;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.Collections;
import java.util.Date;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * 内置手机感知模块（「身体读数」L0 契约，**默认关闭**）。
 *
 * <p>功能与边界：
 * <ul>
 *   <li>输出与外部伴生包 {@code com.dsh.body} 完全兼容的 L0 双文件：
 *       {@code /sdcard/dsh/phone-body.jsonl}（状态）与
 *       {@code /sdcard/dsh/phone-events.jsonl}（实时事件）；</li>
 *   <li>事件驱动：动态注册广播监听亮屏/灭屏/解锁/充电插拔（修复静态注册在 Android 8+ 失效问题）；</li>
 *   <li>前台感知：优先由 {@link DshAccessibilityService} 实时推送，未开无障碍时回退 {@link UsageStatsManager}；</li>
 *   <li>省电：开关关闭时零线程零开销；息屏降频至 10 分钟、低电量降频至 3 分钟、每日应用时长排行缓存 10 分钟；</li>
 *   <li>隐私红线：通知事件仅记录包名与时间戳，绝不读取标题、正文或发送人；</li>
 *   <li>磁盘保护：单文件超过 10 MB 自动轮转为 {@code .1.jsonl}，既留历史又不撑爆存储。</li>
 * </ul>
 */
public final class PhoneBodySensor {

    private static final String TAG = "DSH_BODY";
    private static final String PREFS = "dsh_body_sensor";
    private static final String KEY_ENABLED = "enabled";

    public static final String STATE_FILE = "/sdcard/dsh/phone-body.jsonl";
    public static final String EVENT_FILE = "/sdcard/dsh/phone-events.jsonl";
    private static final long MAX_FILE_BYTES = 10L * 1024L * 1024L;
    private static final long TOP_APPS_CACHE_MS = 10 * 60_000L;

    private static final Object LOCK = new Object();
    private static final Object FILE_LOCK = new Object();

    private static volatile boolean sRunning = false;
    private static Context sApp;
    private static Thread sLoop;
    private static BroadcastReceiver sReceiver;
    private static SensorEventListener sStepListener;

    private static volatile long sLastInteractRt = SystemClock.elapsedRealtime();
    private static volatile String sFgPkg = null;
    private static volatile long sFgStartRt = SystemClock.elapsedRealtime();
    private static volatile int sSteps = -1;

    private static volatile JSONArray sTopAppsCache = new JSONArray();
    private static volatile long sTopAppsAt = 0L;

    private PhoneBodySensor() { }

    /** 默认关闭。 */
    public static boolean isEnabled(Context c) {
        try {
            return c.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(KEY_ENABLED, false);
        } catch (Throwable t) {
            return false;
        }
    }

    public static boolean isRunning() { return sRunning; }

    public static void setEnabled(Context c, boolean on) {
        try {
            c.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean(KEY_ENABLED, on).apply();
        } catch (Throwable ignore) { }
        if (on) start(c);
        else stop(c);
    }

    /** 服务启动时按开关恢复（默认关闭则直接返回，零开销）。 */
    public static void restore(Context c) {
        if (isEnabled(c)) start(c);
    }

    public static void start(Context c) {
        if (c == null) return;
        synchronized (LOCK) {
            if (sRunning) return;
            sApp = c.getApplicationContext();
            sRunning = true;
            sLastInteractRt = SystemClock.elapsedRealtime();
            sFgStartRt = sLastInteractRt;

            // 1. 动态注册系统事件广播（Android 8+ 亮灭屏必须动态注册）
            try {
                sReceiver = new BroadcastReceiver() {
                    @Override
                    public void onReceive(Context ctx, Intent intent) {
                        if (!sRunning || intent == null) return;
                        String a = intent.getAction();
                        if (a == null) return;
                        String ev = null;
                        if (Intent.ACTION_SCREEN_ON.equals(a)) ev = "亮屏";
                        else if (Intent.ACTION_SCREEN_OFF.equals(a)) ev = "灭屏";
                        else if (Intent.ACTION_USER_PRESENT.equals(a)) ev = "解锁";
                        else if (Intent.ACTION_POWER_CONNECTED.equals(a)) ev = "充电插";
                        else if (Intent.ACTION_POWER_DISCONNECTED.equals(a)) ev = "充电拔";
                        if (ev != null) {
                            if ("亮屏".equals(ev) || "解锁".equals(ev)) {
                                sLastInteractRt = SystemClock.elapsedRealtime();
                            }
                            recordEvent(ev, null);
                            appendStateAsync(sApp);
                        }
                    }
                };
                IntentFilter f = new IntentFilter();
                f.addAction(Intent.ACTION_SCREEN_ON);
                f.addAction(Intent.ACTION_SCREEN_OFF);
                f.addAction(Intent.ACTION_USER_PRESENT);
                f.addAction(Intent.ACTION_POWER_CONNECTED);
                f.addAction(Intent.ACTION_POWER_DISCONNECTED);
                sApp.registerReceiver(sReceiver, f);
            } catch (Throwable t) {
                Log.w(TAG, "注册动态广播失败", t);
            }

            // 2. 步数传感器（可选，没权限/没硬件静默跳过）
            try {
                SensorManager sm = (SensorManager) sApp.getSystemService(Context.SENSOR_SERVICE);
                Sensor step = sm == null ? null : sm.getDefaultSensor(Sensor.TYPE_STEP_COUNTER);
                if (step != null) {
                    sStepListener = new SensorEventListener() {
                        @Override public void onSensorChanged(SensorEvent e) {
                            if (e != null && e.sensor.getType() == Sensor.TYPE_STEP_COUNTER) {
                                sSteps = (int) e.values[0];
                            }
                        }
                        @Override public void onAccuracyChanged(Sensor s, int acc) { }
                    };
                    sm.registerListener(sStepListener, step, SensorManager.SENSOR_DELAY_NORMAL);
                }
            } catch (Throwable ignore) { }

            // 3. 自适应采样线程（息屏/低电量自动大幅降频）
            sLoop = new Thread(PhoneBodySensor::loop, "dsh-body-sensor");
            sLoop.setDaemon(true);
            sLoop.start();
            Log.i(TAG, "手机感知已启动");
        }
    }

    public static void stop(Context c) {
        synchronized (LOCK) {
            if (!sRunning) return;
            sRunning = false;
            try {
                if (sReceiver != null && sApp != null) sApp.unregisterReceiver(sReceiver);
            } catch (Throwable ignore) { }
            sReceiver = null;
            try {
                if (sStepListener != null && sApp != null) {
                    SensorManager sm = (SensorManager) sApp.getSystemService(Context.SENSOR_SERVICE);
                    if (sm != null) sm.unregisterListener(sStepListener);
                }
            } catch (Throwable ignore) { }
            sStepListener = null;
            if (sLoop != null) {
                try { sLoop.interrupt(); } catch (Throwable ignore) { }
                sLoop = null;
            }
            Log.i(TAG, "手机感知已停止");
        }
    }

    /** 供无障碍服务在窗口切换时实时推入前台包名（零轮询）。 */
    public static void onA11yForeground(Context c, String pkg) {
        if (!sRunning || pkg == null || pkg.isEmpty()) return;
        if ("com.android.systemui".equals(pkg)) return;
        sLastInteractRt = SystemClock.elapsedRealtime();
        handleForegroundChange(c, pkg);
    }

    /** 供通知监听服务上报通知事件（仅包名与时刻，绝不读取内容）。 */
    public static void onNotificationPosted(Context c, String pkg) {
        if (!sRunning || pkg == null || pkg.isEmpty()) return;
        if (c != null && pkg.equals(c.getPackageName())) return;
        Map<String, String> extra = new HashMap<>();
        extra.put("应用", pkg);
        recordEvent("通知", extra);
    }

    private static void handleForegroundChange(Context c, String nextPkg) {
        if (nextPkg == null || nextPkg.isEmpty()) return;
        String prev = sFgPkg;
        if (nextPkg.equals(prev)) return;
        sFgPkg = nextPkg;
        long nowRt = SystemClock.elapsedRealtime();
        sFgStartRt = nowRt;
        sLastInteractRt = nowRt;
        Map<String, String> extra = new HashMap<>();
        extra.put("从", prev == null ? "" : prev);
        extra.put("到", nextPkg);
        recordEvent("前台切换", extra);
        if (c != null) appendStateAsync(c.getApplicationContext());
    }

    private static void loop() {
        while (sRunning) {
            try {
                Context ctx = sApp;
                if (ctx != null) {
                    // 未开无障碍时通过 UsageEvents 补齐前台检测
                    if (!DshAccessibilityService.isRunning()) {
                        String ufg = pollUsageForeground(ctx);
                        if (ufg != null && !ufg.equals(sFgPkg)) {
                            handleForegroundChange(ctx, ufg);
                        }
                    }
                    appendLine(STATE_FILE, buildSnapshot(ctx).toString() + "\n");
                }
            } catch (Throwable t) {
                Log.w(TAG, "采样异常", t);
            }
            try {
                Thread.sleep(nextIntervalMs());
            } catch (InterruptedException ie) {
                return;
            }
        }
    }

    private static long nextIntervalMs() {
        Context ctx = sApp;
        if (ctx == null) return 60_000L;
        try {
            PowerManager pm = (PowerManager) ctx.getSystemService(Context.POWER_SERVICE);
            if (pm != null) {
                if (!pm.isInteractive()) return 10 * 60_000L;    // 息屏 10 分钟一拍，亮屏事件会立刻补写
                if (pm.isPowerSaveMode()) return 3 * 60_000L;    // 低电量 3 分钟一拍
            }
        } catch (Throwable ignore) { }
        return 60_000L;
    }

    private static void appendStateAsync(final Context ctx) {
        if (ctx == null || !sRunning) return;
        Thread t = new Thread(() -> {
            try {
                appendLine(STATE_FILE, buildSnapshot(ctx).toString() + "\n");
            } catch (Throwable ignore) { }
        }, "dsh-body-flush");
        t.setDaemon(true);
        t.start();
    }

    /** 供 PhoneBridge `/body/now` 即时查询当前读数（即使未开后台记录也可按需查一次）。 */
    public static String snapshotJson(Context c) {
        try {
            return buildSnapshot(c.getApplicationContext()).toString();
        } catch (Throwable t) {
            return "{\"error\":\"" + String.valueOf(t.getMessage()).replace("\"", "'") + "\"}";
        }
    }

    private static JSONObject buildSnapshot(Context ctx) {
        JSONObject o = new JSONObject();
        try {
            o.put("t", new SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.CHINA).format(new Date()));
            o.put("版", "1.4-tdsh");

            Intent bat = ctx.registerReceiver(null, new IntentFilter(Intent.ACTION_BATTERY_CHANGED));
            if (bat != null) {
                int lvl = bat.getIntExtra(BatteryManager.EXTRA_LEVEL, -1);
                int scale = bat.getIntExtra(BatteryManager.EXTRA_SCALE, 100);
                o.put("电量", scale > 0 ? (int) (lvl * 100.0 / scale) : lvl);
                int st = bat.getIntExtra(BatteryManager.EXTRA_STATUS, -1);
                boolean chg = (st == BatteryManager.BATTERY_STATUS_CHARGING
                        || st == BatteryManager.BATTERY_STATUS_FULL);
                o.put("充电", chg ? "充电中" : "放电");
                int temp = bat.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, -1);
                if (temp > 0) o.put("温度", temp / 10.0);
            }

            PowerManager pm = (PowerManager) ctx.getSystemService(Context.POWER_SERVICE);
            boolean on = pm != null && pm.isInteractive();
            o.put("屏", on ? "亮" : "灭");

            KeyguardManager km = (KeyguardManager) ctx.getSystemService(Context.KEYGUARD_SERVICE);
            o.put("锁", (km != null && km.isKeyguardLocked()) ? "锁着" : "开着");

            ConnectivityManager cm = (ConnectivityManager) ctx.getSystemService(Context.CONNECTIVITY_SERVICE);
            String net = "断";
            if (cm != null) {
                @SuppressWarnings("deprecation")
                NetworkInfo ni = cm.getActiveNetworkInfo();
                if (ni != null && ni.isConnected()) {
                    @SuppressWarnings("deprecation")
                    int ty = ni.getType();
                    net = ty == ConnectivityManager.TYPE_WIFI ? "wifi"
                            : (ty == ConnectivityManager.TYPE_MOBILE ? "移动网" : "其他");
                }
            }
            o.put("网", net);

            String fg = sFgPkg;
            if (fg == null && DshAccessibilityService.isRunning()) {
                fg = DshAccessibilityService.foregroundPackage();
            }
            if (fg == null) fg = pollUsageForeground(ctx);
            o.put("前台", fg == null ? "" : fg);

            long nowRt = SystemClock.elapsedRealtime();
            o.put("静默秒", Math.max(0L, (nowRt - sLastInteractRt) / 1000L));
            o.put("前台持续秒", fg != null ? Math.max(0L, (nowRt - sFgStartRt) / 1000L) : 0L);
            if (sSteps >= 0) o.put("步数", sSteps);
            o.put("用最多", cachedTopApps(ctx));
        } catch (Throwable ignore) { }
        return o;
    }

    private static String pollUsageForeground(Context ctx) {
        try {
            if (!hasUsageAccess(ctx)) return sFgPkg;
            UsageStatsManager usm = (UsageStatsManager) ctx.getSystemService(Context.USAGE_STATS_SERVICE);
            if (usm == null) return sFgPkg;
            long now = System.currentTimeMillis();
            UsageEvents ev = usm.queryEvents(now - 90_000L, now);
            if (ev == null) return sFgPkg;
            UsageEvents.Event e = new UsageEvents.Event();
            String last = null;
            while (ev.getNextEvent(e)) {
                int t = e.getEventType();
                if (t == UsageEvents.Event.MOVE_TO_FOREGROUND) {
                    String p = e.getPackageName();
                    if (p != null && !p.isEmpty()) last = p;
                }
            }
            return last != null ? last : sFgPkg;
        } catch (Throwable t) {
            return sFgPkg;
        }
    }

    private static JSONArray cachedTopApps(Context ctx) {
        long now = System.currentTimeMillis();
        if (now - sTopAppsAt < TOP_APPS_CACHE_MS && sTopAppsCache != null) {
            return sTopAppsCache;
        }
        JSONArray a = new JSONArray();
        try {
            if (!hasUsageAccess(ctx)) return a;
            UsageStatsManager usm = (UsageStatsManager) ctx.getSystemService(Context.USAGE_STATS_SERVICE);
            if (usm == null) return a;
            Calendar cal = Calendar.getInstance();
            cal.set(Calendar.HOUR_OF_DAY, 0);
            cal.set(Calendar.MINUTE, 0);
            cal.set(Calendar.SECOND, 0);
            List<UsageStats> list = usm.queryUsageStats(
                    UsageStatsManager.INTERVAL_DAILY, cal.getTimeInMillis(), now);
            if (list == null) return a;
            Map<String, Long> map = new HashMap<>();
            for (UsageStats u : list) {
                long fg = u.getTotalTimeInForeground();
                if (fg <= 0) continue;
                Long old = map.get(u.getPackageName());
                map.put(u.getPackageName(), old == null ? fg : Math.max(old, fg));
            }
            List<Map.Entry<String, Long>> entries = new ArrayList<>(map.entrySet());
            Collections.sort(entries, (x, y) -> Long.compare(y.getValue(), x.getValue()));
            for (int i = 0; i < entries.size() && i < 5; i++) {
                JSONArray row = new JSONArray();
                row.put(entries.get(i).getKey());
                row.put(entries.get(i).getValue() / 1000L);
                a.put(row);
            }
            sTopAppsCache = a;
            sTopAppsAt = now;
        } catch (Throwable ignore) { }
        return a;
    }

    private static void recordEvent(String kind, Map<String, String> extra) {
        try {
            JSONObject o = new JSONObject();
            o.put("t", new SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ssZ", Locale.CHINA).format(new Date()));
            o.put("事", kind);
            if (extra != null) {
                for (Map.Entry<String, String> e : extra.entrySet()) {
                    o.put(e.getKey(), e.getValue());
                }
            }
            appendLine(EVENT_FILE, o.toString() + "\n");
        } catch (Throwable ignore) { }
    }

    private static void appendLine(String path, String line) {
        synchronized (FILE_LOCK) {
            try {
                File f = new File(path);
                File parent = f.getParentFile();
                if (parent != null && !parent.exists()) //noinspection ResultOfMethodCallIgnored
                    parent.mkdirs();
                // 超过 10 MB 自动轮转为 .1.jsonl，保留历史且防无限膨胀
                if (f.exists() && f.length() > MAX_FILE_BYTES) {
                    File rotated = new File(path.replace(".jsonl", ".1.jsonl"));
                    if (rotated.exists()) //noinspection ResultOfMethodCallIgnored
                        rotated.delete();
                    //noinspection ResultOfMethodCallIgnored
                    f.renameTo(rotated);
                }
                try (FileOutputStream fos = new FileOutputStream(f, true)) {
                    fos.write(line.getBytes(StandardCharsets.UTF_8));
                    fos.flush();
                }
            } catch (Throwable ignore) { }
        }
    }

    /* ── 权限检测与跳转 ── */

    public static boolean hasUsageAccess(Context c) {
        try {
            AppOpsManager ops = (AppOpsManager) c.getSystemService(Context.APP_OPS_SERVICE);
            if (ops == null) return false;
            @SuppressWarnings("deprecation")
            int mode = ops.checkOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS,
                    Process.myUid(), c.getPackageName());
            return mode == AppOpsManager.MODE_ALLOWED;
        } catch (Throwable t) {
            return false;
        }
    }

    public static boolean hasNotifAccess(Context c) {
        try {
            String flat = Settings.Secure.getString(c.getContentResolver(),
                    "enabled_notification_listeners");
            return flat != null && flat.contains(c.getPackageName());
        } catch (Throwable t) {
            return false;
        }
    }

    public static void openUsageSettings(Context c) {
        try {
            Intent i = new Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS);
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            c.startActivity(i);
        } catch (Throwable ignore) { }
    }

    public static void openNotifSettings(Context c) {
        try {
            Intent i = new Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS);
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            c.startActivity(i);
        } catch (Throwable ignore) { }
    }

    public static String statusText(Context c) {
        if (!isEnabled(c)) return "已关闭（默认）";
        return "采集中 · 使用情况" + (hasUsageAccess(c) ? "✓" : "未开")
                + " · 通知事件" + (hasNotifAccess(c) ? "✓" : "未开");
    }
}
