package cn.panda.utils.library.Registry;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;

public class LocalFileAccess implements FileAccess {

    private final File baseDir;

    public LocalFileAccess(File baseDir) {
        this.baseDir = baseDir;
        if (!baseDir.exists()) {
            baseDir.mkdirs();
        }
    }

    @Override
    public InputStream openRead(String fileName) throws IOException {
        return new FileInputStream(new File(baseDir, fileName));
    }

    @Override
    public OutputStream openWrite(String fileName) throws IOException {
        return new FileOutputStream(new File(baseDir, fileName));
    }

    @Override
    public OutputStream openAppend(String fileName) throws IOException {
        return new FileOutputStream(new File(baseDir, fileName), true);
    }

    @Override
    public boolean exists(String fileName) {
        return new File(baseDir, fileName).exists();
    }

    @Override
    public boolean delete(String fileName) {
        return new File(baseDir, fileName).delete();
    }

    @Override
    public long length(String fileName) {
        return new File(baseDir, fileName).length();
    }

    /**
     * P2-5: 先尝试直接 rename（Android/Linux 上映射到 {@code rename(2)}，同一目录内是原子替换），
     * 失败时退化为「copy + fsync + delete」，覆盖跨文件系统挂载点与目标已存在的平台。
     * <p>这里刻意不用 {@code java.nio.file.Files}：那是 API 26+，而本模块 {@code minSdk = 24}。
     * 调用方 {@link FileBackend#renameWithFallback} 还会再兜一层，因此这里的实现可以保持简单。
     */
    @Override
    public void rename(String from, String to) throws IOException {
        File fromFile = new File(baseDir, from);
        File toFile = new File(baseDir, to);

        if (fromFile.renameTo(toFile)) {
            return;
        }
        // Windows 等平台：目标存在时 renameTo 会失败，先移除目标再试一次
        if (toFile.exists() && toFile.delete() && fromFile.renameTo(toFile)) {
            return;
        }
        copyAndDelete(fromFile, toFile, from, to);
    }

    private static void copyAndDelete(File fromFile, File toFile, String from, String to)
            throws IOException {
        if (!fromFile.isFile()) {
            throw new IOException("Failed to rename " + from + " to " + to
                    + ": source is missing");
        }
        FileOutputStream out = new FileOutputStream(toFile);
        try {
            FileInputStream in = new FileInputStream(fromFile);
            try {
                byte[] buf = new byte[8192];
                int n;
                while ((n = in.read(buf)) != -1) {
                    out.write(buf, 0, n);
                }
            } finally {
                in.close();
            }
            out.flush();
            out.getFD().sync();
        } finally {
            out.close();
        }
        if (!fromFile.delete()) {
            throw new IOException("Failed to rename " + from + " to " + to
                    + ": copy succeeded but source could not be deleted");
        }
    }

    @Override
    public String[] listFiles() {
        File[] files = baseDir.listFiles();
        if (files == null) {
            return new String[0];
        }
        String[] names = new String[files.length];
        for (int i = 0; i < files.length; i++) {
            names[i] = files[i].getName();
        }
        return names;
    }
}
