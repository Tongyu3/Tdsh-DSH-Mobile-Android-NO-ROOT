package com.dshmobile.probe;

import android.content.Context;
import android.database.Cursor;
import android.database.MatrixCursor;
import android.os.CancellationSignal;
import android.os.ParcelFileDescriptor;
import android.provider.DocumentsContract.Document;
import android.provider.DocumentsContract.Root;
import android.provider.DocumentsProvider;
import android.util.Log;
import android.webkit.MimeTypeMap;

import java.io.File;
import java.io.FileNotFoundException;
import java.io.IOException;
import java.util.Locale;

/**
 * SAF {@link DocumentsProvider}：将应用私有数据目录直接暴露给 MT 管理器 / 系统「文件」应用（借鉴 DSHA #5）。
 *
 * <h3>安全边界</h3>
 * <ul>
 *   <li>仅暴露 {@code <base>/rootfs/root}（个人数据、会话、插件、配置）与 {@code <base>/rootfs}（运行环境）。</li>
 *   <li>所有 {@code documentId} 均经过规范路径（{@link File#getCanonicalPath()}）前缀校验，严防目录穿越。</li>
 *   <li>权威域名通过 manifest 的 {@code ${applicationId}.documents} 自动按 flavor 隔离，
 *       主版 Tdsh 与独立测试版 Tdsh—su 互不冲突。</li>
 * </ul>
 */
public final class TdshDocumentsProvider extends DocumentsProvider {

    private static final String TAG = "TDSH_DOC";

    private static final String ROOT_DATA = "user_data";
    private static final String ROOT_RUNTIME = "runtime_root";

    private static final String[] DEFAULT_ROOT_PROJECTION = new String[]{
            Root.COLUMN_ROOT_ID,
            Root.COLUMN_FLAGS,
            Root.COLUMN_ICON,
            Root.COLUMN_TITLE,
            Root.COLUMN_SUMMARY,
            Root.COLUMN_DOCUMENT_ID,
            Root.COLUMN_AVAILABLE_BYTES,
    };

    private static final String[] DEFAULT_DOCUMENT_PROJECTION = new String[]{
            Document.COLUMN_DOCUMENT_ID,
            Document.COLUMN_MIME_TYPE,
            Document.COLUMN_DISPLAY_NAME,
            Document.COLUMN_LAST_MODIFIED,
            Document.COLUMN_FLAGS,
            Document.COLUMN_SIZE,
    };

    @Override
    public boolean onCreate() {
        return true;
    }

    private File rootfsDir() {
        Context ctx = getContext();
        File base = Env.base(ctx);
        File rf = new File(base, "rootfs");
        if (!rf.exists()) {
            //noinspection ResultOfMethodCallIgnored
            rf.mkdirs();
        }
        return rf;
    }

    private File rootDirFor(String rootId) throws FileNotFoundException {
        File rf = rootfsDir();
        if (ROOT_DATA.equals(rootId)) {
            File d = new File(rf, "root");
            if (!d.exists()) {
                //noinspection ResultOfMethodCallIgnored
                d.mkdirs();
            }
            return d;
        }
        if (ROOT_RUNTIME.equals(rootId)) {
            return rf;
        }
        throw new FileNotFoundException("Unknown root: " + rootId);
    }

    private String toDocId(String rootId, File rootDir, File target) throws FileNotFoundException {
        try {
            String rootCanon = rootDir.getCanonicalPath();
            String targetCanon = target.getCanonicalPath();
            if (targetCanon.equals(rootCanon)) {
                return rootId + ":";
            }
            if (!targetCanon.startsWith(rootCanon + File.separator)) {
                throw new FileNotFoundException("Path escapes root: " + targetCanon);
            }
            String rel = targetCanon.substring(rootCanon.length() + 1);
            return rootId + ":" + rel;
        } catch (IOException e) {
            throw new FileNotFoundException("Canonical path error: " + e.getMessage());
        }
    }

    private static final class Resolved {
        final String rootId;
        final File rootDir;
        final File file;

        Resolved(String r, File rd, File f) {
            this.rootId = r;
            this.rootDir = rd;
            this.file = f;
        }
    }

    private Resolved resolveDocId(String documentId) throws FileNotFoundException {
        if (documentId == null) throw new FileNotFoundException("Null documentId");
        int colon = documentId.indexOf(':');
        if (colon <= 0) throw new FileNotFoundException("Invalid documentId: " + documentId);
        String rootId = documentId.substring(0, colon);
        String rel = documentId.substring(colon + 1);
        File rootDir = rootDirFor(rootId);
        File target = rel.isEmpty() ? rootDir : new File(rootDir, rel);
        try {
            String rootCanon = rootDir.getCanonicalPath();
            String targetCanon = target.getCanonicalPath();
            if (!targetCanon.equals(rootCanon) && !targetCanon.startsWith(rootCanon + File.separator)) {
                throw new FileNotFoundException("Traversal blocked: " + documentId);
            }
            return new Resolved(rootId, rootDir, target);
        } catch (IOException e) {
            throw new FileNotFoundException("Resolve failed: " + e.getMessage());
        }
    }

    @Override
    public Cursor queryRoots(String[] projection) throws FileNotFoundException {
        MatrixCursor result = new MatrixCursor(
                projection != null ? projection : DEFAULT_ROOT_PROJECTION);
        int flags = Root.FLAG_SUPPORTS_CREATE | Root.FLAG_LOCAL_ONLY;
        String brand = BuildConfig.APP_BRAND;

        File dataDir = rootDirFor(ROOT_DATA);
        result.newRow()
                .add(Root.COLUMN_ROOT_ID, ROOT_DATA)
                .add(Root.COLUMN_FLAGS, flags)
                .add(Root.COLUMN_ICON, R.mipmap.ic_launcher)
                .add(Root.COLUMN_TITLE, brand + " 数据与会话")
                .add(Root.COLUMN_SUMMARY, ".dsh / 会话 / 插件 / 配置")
                .add(Root.COLUMN_DOCUMENT_ID, ROOT_DATA + ":")
                .add(Root.COLUMN_AVAILABLE_BYTES, dataDir.getFreeSpace());

        File rtDir = rootDirFor(ROOT_RUNTIME);
        result.newRow()
                .add(Root.COLUMN_ROOT_ID, ROOT_RUNTIME)
                .add(Root.COLUMN_FLAGS, flags)
                .add(Root.COLUMN_ICON, R.mipmap.ic_launcher)
                .add(Root.COLUMN_TITLE, brand + " 运行环境")
                .add(Root.COLUMN_SUMMARY, "rootfs / glibc / Node / DSH")
                .add(Root.COLUMN_DOCUMENT_ID, ROOT_RUNTIME + ":")
                .add(Root.COLUMN_AVAILABLE_BYTES, rtDir.getFreeSpace());

        return result;
    }

    @Override
    public Cursor queryDocument(String documentId, String[] projection) throws FileNotFoundException {
        MatrixCursor result = new MatrixCursor(
                projection != null ? projection : DEFAULT_DOCUMENT_PROJECTION);
        Resolved r = resolveDocId(documentId);
        if (!r.file.exists()) {
            throw new FileNotFoundException("Not found: " + documentId);
        }
        includeFile(result, documentId, r.file, r.rootId);
        return result;
    }

    @Override
    public Cursor queryChildDocuments(String parentDocumentId, String[] projection, String sortOrder)
            throws FileNotFoundException {
        MatrixCursor result = new MatrixCursor(
                projection != null ? projection : DEFAULT_DOCUMENT_PROJECTION);
        Resolved parent = resolveDocId(parentDocumentId);
        if (!parent.file.isDirectory()) {
            throw new FileNotFoundException("Not a directory: " + parentDocumentId);
        }
        File[] children = parent.file.listFiles();
        if (children != null) {
            for (File child : children) {
                try {
                    String childId = toDocId(parent.rootId, parent.rootDir, child);
                    includeFile(result, childId, child, parent.rootId);
                } catch (Throwable ignore) { }
            }
        }
        return result;
    }

    @Override
    public ParcelFileDescriptor openDocument(
            String documentId, String mode, CancellationSignal signal) throws FileNotFoundException {
        Resolved r = resolveDocId(documentId);
        if (r.file.isDirectory()) {
            throw new FileNotFoundException("Cannot open directory: " + documentId);
        }
        int accessMode = ParcelFileDescriptor.parseMode(mode);
        return ParcelFileDescriptor.open(r.file, accessMode);
    }

    @Override
    public String createDocument(String parentDocumentId, String mimeType, String displayName)
            throws FileNotFoundException {
        Resolved parent = resolveDocId(parentDocumentId);
        if (!parent.file.isDirectory()) {
            throw new FileNotFoundException("Parent is not directory");
        }
        if (displayName == null || displayName.trim().isEmpty()
                || displayName.contains("/") || displayName.contains("\\")
                || "..".equals(displayName)) {
            throw new FileNotFoundException("Invalid displayName: " + displayName);
        }
        File target = new File(parent.file, displayName);
        if (target.exists()) {
            throw new FileNotFoundException("Already exists: " + displayName);
        }
        boolean ok;
        if (Document.MIME_TYPE_DIR.equals(mimeType)) {
            ok = target.mkdir();
        } else {
            try {
                ok = target.createNewFile();
            } catch (IOException e) {
                throw new FileNotFoundException("Create failed: " + e.getMessage());
            }
        }
        if (!ok) throw new FileNotFoundException("Failed to create " + displayName);
        return toDocId(parent.rootId, parent.rootDir, target);
    }

    @Override
    public void deleteDocument(String documentId) throws FileNotFoundException {
        Resolved r = resolveDocId(documentId);
        try {
            if (r.file.getCanonicalPath().equals(r.rootDir.getCanonicalPath())) {
                throw new FileNotFoundException("Cannot delete root directory");
            }
        } catch (IOException e) {
            throw new FileNotFoundException("Canonical check failed");
        }
        if (!deleteRecursive(r.file)) {
            throw new FileNotFoundException("Failed to delete " + documentId);
        }
    }

    @Override
    public String renameDocument(String documentId, String displayName) throws FileNotFoundException {
        if (displayName == null || displayName.trim().isEmpty()
                || displayName.contains("/") || displayName.contains("\\")
                || "..".equals(displayName)) {
            throw new FileNotFoundException("Invalid new name");
        }
        Resolved r = resolveDocId(documentId);
        File parent = r.file.getParentFile();
        if (parent == null) throw new FileNotFoundException("Cannot rename root");
        File dst = new File(parent, displayName);
        if (dst.exists()) throw new FileNotFoundException("Destination exists");
        if (!r.file.renameTo(dst)) {
            throw new FileNotFoundException("Rename failed");
        }
        return toDocId(r.rootId, r.rootDir, dst);
    }

    private void includeFile(MatrixCursor result, String docId, File file, String rootId) {
        int flags = 0;
        if (file.isDirectory()) {
            if (file.canWrite()) {
                flags |= Document.FLAG_DIR_SUPPORTS_CREATE;
            }
        } else if (file.canWrite()) {
            flags |= Document.FLAG_SUPPORTS_WRITE;
        }
        if (file.getParentFile() != null && file.getParentFile().canWrite()) {
            flags |= Document.FLAG_SUPPORTS_DELETE | Document.FLAG_SUPPORTS_RENAME;
        }
        String name = file.getName();
        if ((rootId + ":").equals(docId)) {
            name = ROOT_DATA.equals(rootId) ? "root（个人数据）" : "rootfs（运行环境）";
        }
        result.newRow()
                .add(Document.COLUMN_DOCUMENT_ID, docId)
                .add(Document.COLUMN_DISPLAY_NAME, name)
                .add(Document.COLUMN_SIZE, file.isDirectory() ? 0L : file.length())
                .add(Document.COLUMN_MIME_TYPE, mimeTypeOf(file))
                .add(Document.COLUMN_LAST_MODIFIED, file.lastModified())
                .add(Document.COLUMN_FLAGS, flags);
    }

    private static String mimeTypeOf(File f) {
        if (f.isDirectory()) return Document.MIME_TYPE_DIR;
        String name = f.getName();
        int dot = name.lastIndexOf('.');
        if (dot >= 0 && dot + 1 < name.length()) {
            String ext = name.substring(dot + 1).toLowerCase(Locale.ROOT);
            if ("yaml".equals(ext) || "yml".equals(ext) || "json".equals(ext)
                    || "md".equals(ext) || "log".equals(ext) || "cjs".equals(ext)
                    || "mjs".equals(ext) || "js".equals(ext) || "sh".equals(ext)
                    || "conf".equals(ext) || "txt".equals(ext)) {
                return "text/plain";
            }
            String mime = MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext);
            if (mime != null) return mime;
        }
        return "application/octet-stream";
    }

    private static boolean deleteRecursive(File f) {
        if (f == null || !f.exists()) return true;
        if (f.isDirectory()) {
            File[] list = f.listFiles();
            if (list != null) {
                for (File c : list) {
                    if (!deleteRecursive(c)) {
                        Log.w(TAG, "Failed deleting child: " + c);
                    }
                }
            }
        }
        return f.delete();
    }
}
