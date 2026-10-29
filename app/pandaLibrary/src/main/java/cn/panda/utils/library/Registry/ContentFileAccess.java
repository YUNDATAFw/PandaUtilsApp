package cn.panda.utils.library.Registry;

import android.content.Context;
import android.database.Cursor;
import android.net.Uri;
import android.provider.OpenableColumns;

import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;

public class ContentFileAccess implements FileAccess {

    private final Context context;
    private final Uri baseUri;

    public ContentFileAccess(Context context, Uri baseUri) {
        this.context = context;
        this.baseUri = baseUri;
    }

    private Uri buildUri(String fileName) {
        String base = baseUri.toString();
        if (!base.endsWith("/")) {
            base += "/";
        }
        return Uri.parse(base + Uri.encode(fileName));
    }

    @Override
    public InputStream openRead(String fileName) throws IOException {
        InputStream is = context.getContentResolver().openInputStream(buildUri(fileName));
        if (is == null) {
            throw new IOException("Failed to open input stream for " + fileName);
        }
        return is;
    }

    @Override
    public OutputStream openWrite(String fileName) throws IOException {
        OutputStream os = context.getContentResolver().openOutputStream(buildUri(fileName));
        if (os == null) {
            throw new IOException("Failed to open output stream for " + fileName);
        }
        return os;
    }

    @Override
    public OutputStream openAppend(String fileName) throws IOException {
        // SAF 的 "wa" 模式：追加写（不存在时创建）
        OutputStream os = context.getContentResolver()
                .openOutputStream(buildUri(fileName), "wa");
        if (os == null) {
            throw new IOException("Failed to open append stream for " + fileName);
        }
        return os;
    }

    @Override
    public boolean exists(String fileName) {
        try {
            InputStream is = context.getContentResolver().openInputStream(buildUri(fileName));
            if (is != null) {
                is.close();
                return true;
            }
            return false;
        } catch (IOException e) {
            return false;
        }
    }

    @Override
    public boolean delete(String fileName) {
        try {
            return context.getContentResolver().delete(buildUri(fileName), null, null) > 0;
        } catch (Exception e) {
            return false;
        }
    }

    @Override
    public long length(String fileName) {
        try (Cursor cursor = context.getContentResolver().query(
                buildUri(fileName), null, null, null, null)) {
            if (cursor != null && cursor.moveToFirst()) {
                int sizeIndex = cursor.getColumnIndex(OpenableColumns.SIZE);
                if (sizeIndex >= 0) {
                    return cursor.getLong(sizeIndex);
                }
            }
        } catch (Exception e) {
            // fall through
        }

        try (InputStream is = openRead(fileName)) {
            long count = 0;
            byte[] buf = new byte[8192];
            int read;
            while ((read = is.read(buf)) != -1) {
                count += read;
            }
            return count;
        } catch (IOException e) {
            return -1;
        }
    }

    @Override
    public void rename(String from, String to) throws IOException {
        Uri fromUri = buildUri(from);
        Uri toUri = buildUri(to);

        try {
            android.content.ContentValues values = new android.content.ContentValues();
            values.put(android.provider.DocumentsContract.Document.COLUMN_DISPLAY_NAME, to);
            int updated = context.getContentResolver().update(fromUri, values, null, null);
            if (updated > 0) {
                return;
            }
        } catch (Exception e) {
            // provider may not support rename, fall through to copy+delete
        }

        try {
            InputStream is = openRead(from);
            OutputStream os = context.getContentResolver().openOutputStream(toUri);
            if (os == null) {
                is.close();
                throw new IOException("Failed to open output for rename destination " + to);
            }
            byte[] buf = new byte[8192];
            int read;
            while ((read = is.read(buf)) != -1) {
                os.write(buf, 0, read);
            }
            is.close();
            os.flush();
            // 尽力 fsync，避免 rename 退化为 copy 后源文件先被删除、目标却未落盘
            sync(os);
            os.close();
            if (!delete(from)) {
                throw new IOException("Rename copied " + from + " but could not delete source");
            }
        } catch (IOException e) {
            throw new IOException("Rename from " + from + " to " + to + " failed: " + e.getMessage(), e);
        }
    }

    @Override
    public String[] listFiles() {
        try {
            Uri childrenUri = Uri.withAppendedPath(baseUri, "children");
            try (Cursor cursor = context.getContentResolver().query(
                    childrenUri, null, null, null, null)) {
                if (cursor == null) {
                    return new String[0];
                }
                String[] names = new String[cursor.getCount()];
                int nameIndex = cursor.getColumnIndex(android.provider.DocumentsContract.Document.COLUMN_DISPLAY_NAME);
                int i = 0;
                while (cursor.moveToNext()) {
                    if (nameIndex >= 0) {
                        names[i++] = cursor.getString(nameIndex);
                    }
                }
                if (i < names.length) {
                    String[] trimmed = new String[i];
                    System.arraycopy(names, 0, trimmed, 0, i);
                    return trimmed;
                }
                return names;
            }
        } catch (Exception e) {
            return new String[0];
        }
    }
}
