package cn.panda.utils.library.Registry;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;

public interface FileAccess {
    InputStream openRead(String fileName) throws IOException;
    OutputStream openWrite(String fileName) throws IOException;

    /**
     * 以追加模式打开文件（不存在时创建）。
     * <p>P2-1: redo log 需要逐条追加并 fsync；默认实现明确失败，
     * 避免在只支持截断写的实现上悄悄覆盖已有内容。
     */
    default OutputStream openAppend(String fileName) throws IOException {
        throw new IOException("Append mode is not supported: " + fileName);
    }

    boolean exists(String fileName);
    boolean delete(String fileName);
    long length(String fileName);
    void rename(String from, String to) throws IOException;
    String[] listFiles();

    /**
     * 尽力把已写入的数据刷到物理存储。
     * <p>默认实现仅对本地文件流生效（{@link java.io.FileOutputStream}）；
     * ContentProvider 等无法 fsync 的实现在这里静默降级。
     */
    default void sync(OutputStream os) throws IOException {
        if (os instanceof java.io.FileOutputStream) {
            ((java.io.FileOutputStream) os).getFD().sync();
        }
    }
}
