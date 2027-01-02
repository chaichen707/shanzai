package com.qwen.ghdownloader;

import android.content.ContentProvider;
import android.content.ContentValues;
import android.database.Cursor;
import android.database.MatrixCursor;
import android.net.Uri;
import android.os.Environment;
import android.os.ParcelFileDescriptor;
import android.provider.OpenableColumns;

import java.io.File;
import java.io.FileNotFoundException;

/**
 * 仅用于把已下载到公共「下载」目录的安装包以 content:// 形式交给系统安装器。
 * Android 10+ 走 MediaStore 的 content URI，无需本 Provider；Android 9 及以下没有 MediaStore.Downloads，
 * 又不能用 file://（Android 7+ 会抛 FileUriExposedException），因此提供最小只读 Provider。
 */
public class UpdateFileProvider extends ContentProvider {

    public static final String AUTHORITY = "com.qwen.ghdownloader.updatefile";

    /** P1-2：支持 Download 下的相对子路径（如 ShanzaiAutoUpdate/xxx.apk），兼容 Android 9 及以下 */
    public static Uri uriFor(File file) {
        try {
            File root = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS);
            String rootPath = root.getCanonicalPath();
            String filePath = file.getCanonicalPath();
            if (filePath.startsWith(rootPath + File.separator)) {
                String rel = filePath.substring(rootPath.length() + 1).replace(File.separatorChar, '/');
                return Uri.parse("content://" + AUTHORITY + "/" + Uri.encode(rel));
            }
        } catch (Exception ignored) {}
        // BUG-035：非 Downloads 目录下的文件不得回退映射为 Downloads/<basename>（会指向错误文件）
        return null;
    }

    private File fileFor(Uri uri) {
        if (uri == null) return null;
        String path = uri.getPath();   // 已由 Uri 解码一次，勿再次 decode
        if (path == null) return null;
        while (path.startsWith("/")) path = path.substring(1);
        if (path.isEmpty()) return null;
        String[] parts = path.split("/", -1);
        File root = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS);
        File cur = root;
        for (String seg : parts) {
            if (seg.isEmpty() || ".".equals(seg) || "..".equals(seg)
                    || seg.contains("/") || seg.contains("\\")) return null;
            cur = new File(cur, seg);
        }
        try {
            String rootCanon = root.getCanonicalPath();
            String curCanon = cur.getCanonicalPath();
            if (!curCanon.startsWith(rootCanon + File.separator)) return null;
        } catch (Exception e) {
            return null;
        }
        return cur;
    }

    @Override public boolean onCreate() { return true; }

    @Override public Cursor query(Uri uri, String[] projection, String selection,
                                  String[] selectionArgs, String sortOrder) {
        File f = fileFor(uri);
        // BUG-034：query 应返回空 Cursor 而非 null（部分调用方直接访问返回值会 NPE）
        if (f == null || !f.exists()) return new MatrixCursor(
                projection != null && projection.length > 0 ? projection
                        : new String[]{OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE}, 0);
        String[] cols = projection != null && projection.length > 0
                ? projection
                : new String[]{OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE};
        MatrixCursor c = new MatrixCursor(cols, 1);
        Object[] row = new Object[cols.length];
        for (int i = 0; i < cols.length; i++) {
            if (OpenableColumns.DISPLAY_NAME.equals(cols[i])) row[i] = f.getName();
            else if (OpenableColumns.SIZE.equals(cols[i])) row[i] = f.length();
        }
        c.addRow(row);
        return c;
    }

    @Override public String getType(Uri uri) {
        return "application/vnd.android.package-archive";
    }

    @Override public Uri insert(Uri uri, ContentValues values) { return null; }

    @Override public int delete(Uri uri, String selection, String[] selectionArgs) { return 0; }

    @Override public int update(Uri uri, ContentValues values, String selection, String[] selectionArgs) { return 0; }

    @Override public ParcelFileDescriptor openFile(Uri uri, String mode) throws FileNotFoundException {
        File f = fileFor(uri);
        if (f == null || !f.exists()) throw new FileNotFoundException(String.valueOf(uri));
        return ParcelFileDescriptor.open(f, ParcelFileDescriptor.MODE_READ_ONLY);
    }
}
