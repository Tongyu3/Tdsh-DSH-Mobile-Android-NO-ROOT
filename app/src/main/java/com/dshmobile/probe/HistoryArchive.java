package com.dshmobile.probe;

import android.content.Context;

import java.io.BufferedOutputStream;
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
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import java.util.zip.ZipOutputStream;

/**
 * 历史对话的「压缩备份 / 拆开还原」。
 *
 * <h3>为什么不是又一个拷贝目录</h3>
 * {@link SessionBackup} 的职责是"动手之前顺手留一份"，落在 App 自己的隐藏目录里，
 * 用户看不见也带不走。这里要的是**用户能拿在手里的东西**：一个 zip，
 * 在 {@code /sdcard/Download/Tdsh备份/} 里，插上电脑就能拷走、换机也能带过去。
 *
 * <h3>包里长什么样（自己定义的格式，越简单越不容易坏）</h3>
 * <pre>
 *   manifest.json            谁、什么时候、多少会话、App 版本
 *   sessions/&lt;会话ID&gt;/...     活跃会话
 *   archive/&lt;会话ID&gt;/...      已归档会话
 * </pre>
 *
 * <h3>还原的规矩（会话只有一份，宁可少还原也不能多删）</h3>
 * <ul>
 *   <li>默认**合并**：容器里已经有的会话不动，只补缺的；</li>
 *   <li>要覆盖同名会话必须显式选「覆盖」，且还原前会自动先把当前历史再备一份；</li>
 *   <li>解压带路径校验（拒绝 {@code ..} 与绝对路径），防止别人构造的 zip 写到容器外面去。</li>
 * </ul>
 */
final class HistoryArchive {

    private HistoryArchive() { }

    /** 用户可拿走的 zip 落点。 */
    static File zipDir() {
        return new File("/sdcard/Download/Tdsh备份");
    }

    /** 自动备份（文件夹形式，SessionBackup 写的）所在目录。 */
    static File autoDir() {
        return new File("/sdcard/.dsh-phone/backup");
    }

    static File dotDsh(Context c) {
        return new File(Env.base(c), "rootfs/root/.dsh");
    }

    /** 输出回调（在后台线程上被调用）。 */
    interface Log { void line(String s); }

    // ── 备份 ─────────────────────────────────────────────────

    static final class Result {
        File file;
        int sessions;
        int archived;
        int files;
        long bytes;
    }

    /**
     * 把所有会话（含归档）压成一个 zip。
     *
     * @return 结果；失败抛 IOException（调用方如实告诉用户，别伪造成功）
     */
    static Result backup(Context c, Log log) throws IOException {
        File dot = dotDsh(c);
        File ses = new File(dot, "sessions");
        File arc = new File(dot, "dsh-session-archive");
        if (!ses.isDirectory() && !arc.isDirectory()) {
            throw new IOException("找不到会话目录（容器还没装好？）");
        }
        File dir = zipDir();
        if (!dir.exists() && !dir.mkdirs()) {
            // Download 写不了（没给「所有文件」权限）时退回到自己的目录 —— 宁可不显眼，也别备份失败
            dir = autoDir();
            if (!dir.exists() && !dir.mkdirs()) throw new IOException("建不了备份目录：" + dir);
            if (log != null) log.line("Download 不可写，改存：" + dir.getAbsolutePath());
        }
        String stamp = new SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(new Date());
        Result r = new Result();
        r.file = new File(dir, "Tdsh-history-" + stamp + ".zip");

        int total = countFiles(ses) + countFiles(arc);
        // 会话数按"叶子目录"算：真实结构是 sessions/<工作区分组>/<会话ID>/…，
        // 数一级目录得到的是工作区个数，不是对话个数。
        r.sessions = leafSessions(ses);
        r.archived = leafSessions(arc);
        if (log != null) log.line("共 " + r.sessions + " 个会话 / " + total + " 个文件，开始压缩…");

        try (ZipOutputStream zos = new ZipOutputStream(
                new BufferedOutputStream(new FileOutputStream(r.file), 1 << 16))) {
            zos.setLevel(6);
            addTree(zos, ses, "sessions", r, log, total);
            addTree(zos, arc, "archive", r, log, total);
            if (r.sessions == 0 && r.archived == 0 && r.files == 0) {
                throw new IOException("没有可备份的会话");
            }
            // 清单最后写：先有了内容，清单里的数字才是真的
            zos.putNextEntry(new ZipEntry("manifest.json"));
            zos.write(manifest(c, r).getBytes("UTF-8"));
            zos.closeEntry();
        } catch (IOException e) {
            // 半截 zip 比没有更危险：它会让人以为备份成功了
            try { Env.deleteRecursively(r.file); } catch (Throwable ignore) { }
            throw e;
        }
        r.bytes = r.file.length();
        if (log != null) log.line("完成：" + r.file.getName() + "（" + human(r.bytes) + "）");
        return r;
    }

    private static String manifest(Context c, Result r) {
        String ver = "?";
        try {
            ver = c.getPackageManager().getPackageInfo(c.getPackageName(), 0).versionName;
        } catch (Throwable ignore) { }
        return "{\n"
                + "  \"kind\": \"tdsh-history\",\n"
                + "  \"format\": 1,\n"
                + "  \"app\": \"" + ver + "\",\n"
                + "  \"time\": \"" + new Date() + "\",\n"
                + "  \"sessions\": " + r.sessions + ",\n"
                + "  \"archived\": " + r.archived + ",\n"
                + "  \"files\": " + r.files + "\n"
                + "}\n";
    }

    /** 把一个目录树写进 zip；返回顶层会话数。 */
    private static int addTree(ZipOutputStream zos, File src, String root, Result r,
                               Log log, int total) throws IOException {
        if (src == null || !src.isDirectory()) return 0;
        File[] kids = src.listFiles();
        if (kids == null) return 0;
        for (File kid : kids) {
            writeEntry(zos, kid, root + "/" + kid.getName(), r, log, total);
        }
        return 0;
    }

    private static void writeEntry(ZipOutputStream zos, File f, String name, Result r,
                                   Log log, int total) throws IOException {
        if (Env.isSymlink(f)) return;                    // 链接一律不进包（防顺着爬到 /sdcard 外面）
        if (f.isDirectory()) {
            File[] kids = f.listFiles();
            if (kids == null || kids.length == 0) {
                /*
                 * 空目录也要写进包（用带 / 的条目）。
                 *
                 * 真机上踩到过：测试用的空会话目录没进包，还原时自然"什么都不缺"，看起来还原成功、
                 * 实际那个目录根本没回来。目录也是数据。
                 */
                zos.putNextEntry(new ZipEntry(name + "/"));
                zos.closeEntry();
                return;
            }
            for (File k : kids) writeEntry(zos, k, name + "/" + k.getName(), r, log, total);
            return;
        }
        if (!f.isFile()) return;
        zos.putNextEntry(new ZipEntry(name));
        try (InputStream in = new FileInputStream(f)) {
            byte[] buf = new byte[1 << 15];
            int n;
            while ((n = in.read(buf)) > 0) zos.write(buf, 0, n);
        }
        zos.closeEntry();
        r.files++;
        r.bytes += f.length();
        if (log != null && r.files % 200 == 0) log.line("已打包 " + r.files + " / " + total + " 个文件…");
    }

    // ── 列表 ─────────────────────────────────────────────────

    /** 一份可还原的东西：zip 包，或老版本的自动备份目录。 */
    static final class Item {
        File f;
        boolean zip;
        long size;
        long time;

        String title() {
            return f.getName();
        }

        String desc() {
            return (zip ? "压缩包" : "自动备份（文件夹）")
                    + " · " + human(size)
                    + " · " + new SimpleDateFormat("MM-dd HH:mm", Locale.US)
                            .format(new Date(time));
        }
    }

    static List<Item> list() {
        List<Item> out = new ArrayList<>();
        collect(out, zipDir());
        collect(out, autoDir());
        out.sort(Comparator.comparingLong((Item i) -> i.time).reversed());
        return out;
    }

    private static void collect(List<Item> out, File dir) {
        File[] a = dir.listFiles();
        if (a == null) return;
        for (File f : a) {
            boolean zip = f.isFile() && f.getName().toLowerCase(Locale.US).endsWith(".zip");
            boolean legacy = f.isDirectory() && new File(f, "sessions").isDirectory();
            if (!zip && !legacy) continue;               // README.txt 之类的杂项不列
            Item it = new Item();
            it.f = f;
            it.zip = zip;
            it.time = f.lastModified();
            it.size = zip ? f.length() : dirSize(f);
            out.add(it);
        }
    }

    // ── 还原 ─────────────────────────────────────────────────

    static final class Restore {
        /*
         * 计数口径：真实结构是 sessions/<工作区分组>/<会话ID>/文件，
         * 所以这里数的是**一级目录组**（新增/覆盖/跳过）＋实际写入的文件数。
         * 早先写成"会话数"会让人误以为 5 个对话，其实那是 4 个工作区 + 1 个测试目录。
         */
        int added;      // 新增的目录组
        int replaced;   // 覆盖的目录组
        int skipped;    // 已存在、合并模式下跳过的组
        int files;      // 实际写入的文件数
        String preBackup;   // 还原前自动备份落在哪（可空）

        boolean touched() {
            return files > 0 || added + replaced + skipped > 0;
        }

        @Override
        public String toString() {
            return "新增 " + added + " 组（含空目录）、覆盖 " + replaced + " 组、跳过 " + skipped
                    + " 组（已存在），写入 " + files + " 个文件";
        }
    }

    /**
     * 把备份拆开、合并回容器。
     *
     * @param overwrite true = 同名会话用备份里的替换；false = 只补缺的（默认，最安全）
     */
    static Restore restore(Context c, Item it, boolean overwrite, Log log) throws IOException {
        File dot = dotDsh(c);
        File sesDst = new File(dot, "sessions");
        File arcDst = new File(dot, "dsh-session-archive");
        if (!sesDst.exists() && !sesDst.mkdirs()) throw new IOException("建不了会话目录：" + sesDst);

        Restore rr = new Restore();

        // ① 先给当前状态留一份整体备份：还原是不可逆的，这一步不能省
        try {
            Result pre = backup(c, null);
            rr.preBackup = pre.file.getAbsolutePath();
            if (log != null) log.line("还原前已自动备份当前历史：" + pre.file.getName());
        } catch (Throwable t) {
            if (log != null) log.line("⚠️ 还原前的自动备份失败：" + t + "（继续还原）");
        }

        if (it.zip) restoreZip(it.f, sesDst, arcDst, overwrite, rr, log);
        else restoreLegacyDir(it.f, sesDst, arcDst, overwrite, rr, log);

        if (rr.added + rr.replaced == 0 && rr.skipped == 0 && rr.files == 0) {
            throw new IOException("这个备份里没有会话记录");
        }
        return rr;
    }

    private static void restoreZip(File zip, File sesDst, File arcDst, boolean overwrite,
                                   Restore rr, Log log) throws IOException {
        Set<String> seenIds = new HashSet<>();
        try (ZipInputStream zis = new ZipInputStream(
                new java.io.BufferedInputStream(new FileInputStream(zip), 1 << 16))) {
            ZipEntry e;
            while ((e = zis.getNextEntry()) != null) {
                String name = e.getName();
                if (name.equals("manifest.json")) { zis.closeEntry(); continue; }
                String root;
                String rest;
                if (name.startsWith("sessions/")) { root = "sessions"; rest = name.substring(9); }
                else if (name.startsWith("archive/")) { root = "archive"; rest = name.substring(8); }
                else { zis.closeEntry(); continue; }        // 不是我们的格式，忽略
                if (rest.isEmpty() || rest.contains("..") || rest.startsWith("/")) { zis.closeEntry(); continue; }

                File base = "sessions".equals(root) ? sesDst : arcDst;

                // 目录条目（我们给空目录也写了条目）：只建目录，不算文件
                if (e.isDirectory() || name.endsWith("/")) {
                    String dirRel = rest.endsWith("/") ? rest.substring(0, rest.length() - 1) : rest;
                    File dir = new File(base, dirRel);
                    if (inside(base, dir) && !dir.exists()) {
                        String g = dirRel.indexOf('/') < 0 ? dirRel : dirRel.substring(0, dirRel.indexOf('/'));
                        if (overwrite || !new File(base, g).exists()) {
                            if (dir.mkdirs() && seenIds.add(root + "/" + g + ":add")) rr.added++;
                        }
                    }
                    zis.closeEntry();
                    continue;
                }

                int slash = rest.indexOf('/');
                String id = slash < 0 ? rest : rest.substring(0, slash);
                if (id.isEmpty()) { zis.closeEntry(); continue; }
                File dst = new File(base, rest);
                if (!inside(base, dst)) { zis.closeEntry(); continue; }

                String key = root + "/" + id;
                boolean existed = new File(base, id).exists();
                if (!overwrite && existed) {
                    if (seenIds.add(key + ":skip")) rr.skipped++;
                    zis.closeEntry();
                    continue;
                }
                if (overwrite && existed && seenIds.add(key + ":del")) {
                    Env.deleteRecursively(new File(base, id));
                    rr.replaced++;
                } else if (!existed && seenIds.add(key + ":add")) {
                    rr.added++;
                }
                File parent = dst.getParentFile();
                if (parent != null && !parent.exists() && !parent.mkdirs()) { zis.closeEntry(); continue; }
                try (OutputStream os = new FileOutputStream(dst)) {
                    byte[] buf = new byte[1 << 15];
                    int n;
                    while ((n = zis.read(buf)) > 0) os.write(buf, 0, n);
                }
                rr.files++;
                zis.closeEntry();
            }
        }
        if (log != null) log.line("拆包完成：" + rr);
    }

    /** 老格式：&lt;tag&gt;-&lt;时间&gt;/sessions/... 与 .../archive/... 两个目录。 */
    private static void restoreLegacyDir(File src, File sesDst, File arcDst, boolean overwrite,
                                         Restore rr, Log log) throws IOException {
        mergeDir(new File(src, "sessions"), sesDst, overwrite, rr, false);
        mergeDir(new File(src, "archive"), arcDst, overwrite, rr, true);
        if (log != null) log.line("拆包完成：" + rr);
    }

    private static void mergeDir(File from, File to, boolean overwrite, Restore rr, boolean archive)
            throws IOException {
        if (!from.isDirectory()) return;
        File[] kids = from.listFiles();
        if (kids == null) return;
        if (!to.exists() && !to.mkdirs()) throw new IOException("建不了目录：" + to);
        for (File kid : kids) {
            File dst = new File(to, kid.getName());
            boolean existed = dst.exists();
            if (!existed) {
                rr.files += copyTree(kid, dst);
                rr.added++;
            } else if (!overwrite) {
                rr.skipped++;
            } else {
                Env.deleteRecursively(dst);
                rr.files += copyTree(kid, dst);
                rr.replaced++;
            }
        }
    }

    /** 拷一棵树（返回拷了几个文件）。链接跳过：与打包时的口径一致。 */
    private static int copyTree(File from, File to) throws IOException {
        if (Env.isSymlink(from)) return 0;
        if (from.isDirectory()) {
            if (!to.exists() && !to.mkdirs()) throw new IOException("建不了目录：" + to);
            File[] kids = from.listFiles();
            int n = 0;
            if (kids != null) for (File k : kids) n += copyTree(k, new File(to, k.getName()));
            return n;
        }
        if (from.isFile()) {
            File parent = to.getParentFile();
            if (parent != null && !parent.exists() && !parent.mkdirs()) throw new IOException("建不了目录");
            try (InputStream in = new FileInputStream(from);
                 OutputStream os = new FileOutputStream(to)) {
                byte[] buf = new byte[1 << 15];
                int n;
                while ((n = in.read(buf)) > 0) os.write(buf, 0, n);
            }
            return 1;
        }
        return 0;
    }

    // ── 小工具 ───────────────────────────────────────────────

    private static boolean inside(File base, File child) {
        try {
            String b = base.getCanonicalPath();
            String c = child.getCanonicalPath();
            return c.startsWith(b + File.separator);
        } catch (Throwable t) {
            return false;
        }
    }

    private static int countFiles(File d) {        if (d == null || !d.isDirectory()) return 0;
        int n = 0;
        File[] kids = d.listFiles();
        if (kids == null) return 0;
        for (File k : kids) n += k.isDirectory() ? countFiles(k) : 1;
        return n;
    }

    private static long dirSize(File d) {        if (d == null) return 0;
        if (d.isFile()) return d.length();
        long n = 0;
        File[] kids = d.listFiles();
        if (kids == null) return 0;
        for (File k : kids) n += dirSize(k);
        return n;
    }

    static String human(long b) {
        if (b < 1024) return b + " B";
        if (b < 1024 * 1024) return (b / 1024) + " KB";
        return String.format(Locale.US, "%.1f MB", b / 1024.0 / 1024.0);
    }

    /**
     * 叶子目录数 = 真实的会话个数。
     *
     * <p>真机结构是 {@code sessions/<工作区分组>/<会话ID>/…}：直接数一级目录会得到
     * "4 个工作区"而被当成 4 个对话（0.4.9.15 真机验证时就撞见这个口径错误）。
     *
     * <p>空目录也算一个会话目录 —— 真机验证第二课上来的：空目录如果按 0 算，
     * 新建/还原出来的空会话目录在界面上就"不存在"，用户会觉得还原没生效。
     */
    static int leafSessions(File d) {
        if (d == null || !d.isDirectory()) return 0;
        File[] kids = d.listFiles();
        if (kids == null) return 0;
        int n = 0;
        for (File k : kids) {
            if (!k.isDirectory()) continue;
            if (hasSubDir(k)) n += leafSessions(k);
            else n += 1;
        }
        return n;
    }

    private static boolean hasSubDir(File d) {
        File[] kids = d.listFiles();
        if (kids == null) return false;
        for (File k : kids) if (k.isDirectory()) return true;
        return false;
    }
}
