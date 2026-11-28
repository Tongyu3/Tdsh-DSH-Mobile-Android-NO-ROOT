package com.dshmobile.probe;

import android.content.Context;
import android.system.Os;
import android.system.OsConstants;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/**
 * 历史对话备份：把容器里的会话目录**复制**到共享存储。
 *
 * <h3>为什么要有它</h3>
 * 这个 App 里"历史对话"只有一份，躺在
 * {@code <base>/rootfs/root/.dsh/sessions}。整棵树会消失的路径只有一条
 * —— 长按「重试」清空容器；但用户对这件事的记忆成本很高，
 * 一次误触就是全部对话没了（0.4.9.5 那次事故就是这个味道）。
 *
 * <p>所以这里给一份**独立于容器**的副本：放在 {@code /sdcard/.dsh-phone/backup/}，
 * 它在共享存储上，卸载 App 都不会跟着没。
 *
 * <h3>边界（很重要）</h3>
 * <ul>
 *   <li>只**读** {@code .dsh/sessions} 与 {@code .dsh/dsh-session-archive}，
 *       不写、不删、不改容器里任何东西 —— 备份本身绝不可能是"历史消失"的原因；</li>
 *   <li>备份写失败就当没备份过，调用方自己决定要不要继续（绝不因为备份失败去动原文件）；</li>
 *   <li>符号链接一律跳过（会话目录里理论上没有，但真出现过指向 /sdcard 的链接，
 *       顺着爬会把整个手机存储拖进来 —— 与 {@link Env#deleteRecursively} 同一条纪律）；</li>
 *   <li>总量超过 {@link #MAX_BYTES} 就停手并如实报告"备份不完整"，
 *       宁可少备也不把用户的手机塞满。</li>
 * </ul>
 */
public final class SessionBackup {

    private SessionBackup() { }

    /** 备份根目录：共享存储，与容器和 App 私有目录都无关。 */
    public static File root() {
        return new File("/sdcard/.dsh-phone/backup");
    }

    /** 单次备份的体积上限（足够装几万个会话 JSON，又能防止意外塞爆存储）。 */
    private static final long MAX_BYTES = 256L * 1024 * 1024;

    /** 保留最近几份：这是"救命副本"，不是归档系统。 */
    private static final int KEEP = 5;

    /** 一次备份的结果。 */
    public static final class Result {
        public int sessions;        // 活跃会话目录数
        public int archived;        // 归档会话目录数
        public long bytes;          // 写出去多少字节
        public boolean truncated;   // 撞到体积上限，没备完
        public int skippedLinks;    // 跳过的符号链接
        public File dir;            // 这次的备份目录

        @Override
        public String toString() {
            if (dir == null) return "没有备份";
            return "会话 " + sessions + " 个 / 归档 " + archived + " 个，"
                    + (bytes / 1024) + " KB → " + dir.getAbsolutePath()
                    + (truncated ? "（体积超限，未备完）" : "");
        }
    }

    /**
     * 备份一次。
     *
     * @param tag 备份目录名前缀（"manual" / "pre-wipe" / "pre-repair"），只为好认
     * @throws IOException 连备份目录都建不出来时（调用方应把"备份失败"如实告诉用户）
     */
    public static Result run(Context c, String tag) throws IOException {
        File dotDsh = new File(Env.base(c), "rootfs/root/.dsh");
        File dst = new File(root(), tag + "-" + stamp());
        Result r = new Result();
        if (!dst.exists() && !dst.mkdirs()) throw new IOException("建不了备份目录：" + dst);
        r.dir = dst;

        copyTree(new File(dotDsh, "sessions"), new File(dst, "sessions"), r);
        // 口径与「历史备份」页一致：数真实会话目录（叶子目录），不是工作区分组
        r.sessions = HistoryArchive.leafSessions(new File(dotDsh, "sessions"));
        copyTree(new File(dotDsh, "dsh-session-archive"), new File(dst, "archive"), r);
        r.archived = HistoryArchive.leafSessions(new File(dotDsh, "dsh-session-archive"));

        // 顺手留一份"这个备份是什么时候、哪个版本备的"，恢复时不用猜
        writeNote(dst, c, r);
        prune();
        return r;
    }

    /** 最新的一份备份目录（没有就返回 null）—— 设置页显示"上次备份"用。 */
    public static File latest() {
        File[] a = root().listFiles();
        if (a == null || a.length == 0) return null;
        Arrays.sort(a, Comparator.comparingLong(File::lastModified));
        return a[a.length - 1];
    }

    // ── 内部 ─────────────────────────────────────────────────

    private static String stamp() {
        return new SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(new Date());
    }

    /** 目录里有多少项（会话目录按"一项 = 一个会话"数，与设置页的统计口径一致）。 */
    private static int entries(File d) {
        String[] a = d.list();
        return a == null ? 0 : a.length;
    }

    private static void copyTree(File src, File dst, Result r) {
        if (src == null || !src.isDirectory()) return;
        if (!dst.exists() && !dst.mkdirs()) return;
        File[] kids = src.listFiles();
        if (kids == null) return;
        for (File f : kids) {
            if (r.bytes > MAX_BYTES) { r.truncated = true; return; }
            if (isLink(f)) { r.skippedLinks++; continue; }
            if (f.isDirectory()) {
                copyTree(f, new File(dst, f.getName()), r);
            } else if (f.isFile()) {
                try {
                    copyFile(f, new File(dst, f.getName()), r);
                } catch (IOException ignore) {
                    // 单个文件读不出来不该让整次备份失败：会话 JSON 偶有正在写的
                }
            }
        }
    }

    private static void copyFile(File from, File to, Result r) throws IOException {
        File parent = to.getParentFile();
        if (parent != null && !parent.exists() && !parent.mkdirs()) throw new IOException("建目录失败");
        try (InputStream in = new FileInputStream(from);
             OutputStream out = new FileOutputStream(to)) {
            byte[] buf = new byte[1 << 15];
            int n;
            while ((n = in.read(buf)) > 0) {
                out.write(buf, 0, n);
                r.bytes += n;
                if (r.bytes > MAX_BYTES) { r.truncated = true; return; }
            }
        }
    }

    /** 这一项**本身**是不是符号链接（不是"指向哪"）——照 {@link Env#deleteRecursively} 的做法。 */
    private static boolean isLink(File f) {
        try {
            android.system.StructStat st = Os.lstat(f.getAbsolutePath());
            return OsConstants.S_ISLNK(st.st_mode);
        } catch (Throwable t) {
            return false;               // 问不出来就当它不是链接，按普通文件走
        }
    }

    private static void writeNote(File dir, Context c, Result r) {
        String ver = "?";
        try {
            ver = c.getPackageManager().getPackageInfo(c.getPackageName(), 0).versionName;
        } catch (Throwable ignore) { }
        String note = "Tdsh 历史对话备份\n"
                + "time=" + new Date() + "\n"
                + "app=" + ver + "\n"
                + "sessions=" + r.sessions + " archived=" + r.archived + "\n"
                + "bytes=" + r.bytes + "\n"
                + "\n恢复方法（手动）：把 sessions/ 里的会话目录拷回\n"
                + "  <App私有目录>/probe/rootfs/root/.dsh/sessions/\n"
                + "再重启 DSH 即可看到。这份副本不会被 App 升级或清空容器影响。\n";
        try {
            try (OutputStream os = new FileOutputStream(new File(dir, "README.txt"))) {
                os.write(note.getBytes("UTF-8"));
            }
        } catch (Throwable ignore) { }
    }

    /** 只保留最近 {@link #KEEP} 份（旧的先删，删的是我们自己写的备份，不碰任何原文件）。 */
    private static void prune() {
        File[] a = root().listFiles();
        if (a == null || a.length <= KEEP) return;
        Arrays.sort(a, Comparator.comparingLong(File::lastModified));
        List<File> all = new ArrayList<>(Arrays.asList(a));
        while (all.size() > KEEP) {
            File old = all.remove(0);
            try { Env.deleteRecursively(old); } catch (Throwable ignore) { }
        }
    }
}
