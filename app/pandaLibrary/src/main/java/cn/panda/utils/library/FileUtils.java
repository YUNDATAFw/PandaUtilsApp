package cn.panda.utils.library;

import android.content.Context;
import android.net.Uri;
import android.os.Build;
import android.os.Environment;
import android.os.StatFs;
import android.webkit.MimeTypeMap;

import java.io.*;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.text.SimpleDateFormat;
import java.util.*;
import java.util.concurrent.*;
import java.util.function.BiConsumer;
import java.util.function.Predicate;
import java.util.zip.*;

/**
 * 文件操作工具类（API 26 兼容版）
 * 所有弃用接口已替换或添加版本判断
 */
public final class FileUtils {
    
    private static final int DEFAULT_BUFFER_SIZE = 8192;
    private static final int LARGE_FILE_THRESHOLD = 100 * 1024 * 1024; // 100MB
    
    private FileUtils() {
        throw new UnsupportedOperationException("工具类不允许实例化");
    }

    // ==================== 基础路径获取（API 26 兼容） ====================

    /**
     * 获取应用私有目录（/data/data/包名/files）
     */
    public static File getInternalFilesDir(Context context) {
        return context.getFilesDir();
    }

    /**
     * 获取应用私有缓存目录（/data/data/包名/cache）
     */
    public static File getInternalCacheDir(Context context) {
        return context.getCacheDir();
    }

    /**
     * 获取应用外部私有目录（/sdcard/Android/data/包名/files）
     */
    public static File getExternalFilesDir(Context context, String type) {
        return context.getExternalFilesDir(type);
    }

    /**
     * 获取应用外部缓存目录（/sdcard/Android/data/包名/cache）
     */
    public static File getExternalCacheDir(Context context) {
        return context.getExternalCacheDir();
    }

    /**
     * 获取所有外部存储目录（包括SD卡）- API 19+
     */
    public static File[] getExternalFilesDirs(Context context, String type) {
        return context.getExternalFilesDirs(type);
    }

    /**
     * 获取数据库目录
     */
    public static File getDatabasePath(Context context, String name) {
        return context.getDatabasePath(name);
    }

    /**
     * 获取公共下载目录
     * 
     * ⚠️ API 29+ 已弃用，但在 API 26 仍可用
     * API 29+ 应使用 MediaStore 或 Storage Access Framework
     */
    public static File getPublicDownloadsDir() {
        // API 26 直接使用，API 29+ 会触发弃用警告但功能正常
        return Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS);
    }

    /**
     * 获取公共图片目录
     * 
     * ⚠️ API 29+ 已弃用，但在 API 26 仍可用
     */
    public static File getPublicPicturesDir() {
        return Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_PICTURES);
    }

    /**
     * 获取存储状态
     */
    public static String getExternalStorageState() {
        return Environment.getExternalStorageState();
    }

    /**
     * 检查外部存储是否可写
     */
    public static boolean isExternalStorageWritable() {
        return Environment.MEDIA_MOUNTED.equals(getExternalStorageState());
    }

    /**
     * 检查外部存储是否可读
     */
    public static boolean isExternalStorageReadable() {
        String state = getExternalStorageState();
        return Environment.MEDIA_MOUNTED.equals(state) || 
               Environment.MEDIA_MOUNTED_READ_ONLY.equals(state);
    }

    // ==================== 存储空间信息（API 26 兼容） ====================

    /**
     * 获取目录可用空间（字节）
     * 
     * API 18+ 使用 getAvailableBytes()，低版本使用 getAvailableBlocks() * getBlockSize()
     */
    public static long getAvailableSpace(File path) {
        if (!path.exists()) return 0;
        StatFs stat = new StatFs(path.getAbsolutePath());
        // API 18+
        return stat.getAvailableBytes();
    }

    /**
     * 获取目录总空间（字节）
     * 
     * API 18+ 使用 getTotalBytes()
     */
    public static long getTotalSpace(File path) {
        if (!path.exists()) return 0;
        StatFs stat = new StatFs(path.getAbsolutePath());
        // API 18+
        return stat.getTotalBytes();
    }

    /**
     * 检查是否有足够空间
     */
    public static boolean hasEnoughSpace(File path, long requiredBytes) {
        return getAvailableSpace(path) > requiredBytes;
    }

    /**
     * 格式化存储空间信息
     */
    public static String formatSpaceInfo(File path) {
        long total = getTotalSpace(path);
        long available = getAvailableSpace(path);
        long used = total - available;
        return String.format(Locale.getDefault(),
            "总空间: %s, 已用: %s, 可用: %s",
            formatSize(total), formatSize(used), formatSize(available));
    }

    // ==================== 路径操作 ====================

    /**
     * 安全拼接路径
     */
    public static File join(File base, String... segments) {
        if (base == null) throw new IllegalArgumentException("Base path cannot be null");
        File result = base;
        for (String segment : segments) {
            if (segment != null && !segment.isEmpty()) {
                result = new File(result, segment.replaceAll("^/+", ""));
            }
        }
        return result;
    }

    /**
     * 字符串路径拼接
     */
    public static String joinPath(String... paths) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < paths.length; i++) {
            String path = paths[i];
            if (path == null || path.isEmpty()) continue;
            
            path = path.replaceAll("/+$", "");
            if (i > 0) path = path.replaceAll("^/+", "");
            
            if (sb.length() > 0 && !path.startsWith("/")) {
                sb.append("/");
            }
            sb.append(path);
        }
        return sb.toString();
    }

    /**
     * 获取文件名（不含扩展名）
     */
    public static String getBaseName(File file) {
        String name = file.getName();
        int lastDot = name.lastIndexOf('.');
        return lastDot > 0 ? name.substring(0, lastDot) : name;
    }

    /**
     * 获取完整文件名
     */
    public static String getFullName(File file) {
        return file.getName();
    }

    /**
     * 切换文件扩展名
     */
    public static File changeExtension(File file, String newExt) {
        String baseName = getBaseName(file);
        String ext = newExt.startsWith(".") ? newExt.substring(1) : newExt;
        return new File(file.getParent(), baseName + "." + ext);
    }

    /**
     * 确保有扩展名
     */
    public static File ensureExtension(File file, String ext) {
        if (getExtension(file).isEmpty()) {
            return changeExtension(file, ext);
        }
        return file;
    }

    /**
     * 移除扩展名
     */
    public static File removeExtension(File file) {
        return new File(file.getParent(), getBaseName(file));
    }

    /**
     * 获取相对路径
     */
    public static String getRelativePath(File base, File target) {
        String basePath = getCanonicalPath(base);
        String targetPath = getCanonicalPath(target);
        if (!targetPath.startsWith(basePath)) {
            return targetPath;
        }
        String relative = targetPath.substring(basePath.length());
        return relative.replaceAll("^/+", "");
    }

    /**
     * 获取规范路径（解析符号链接）
     */
    public static String getCanonicalPath(File file) {
        try {
            return file.getCanonicalPath();
        } catch (IOException e) {
            return file.getAbsolutePath();
        }
    }

    /**
     * 获取绝对路径
     */
    public static String getAbsolutePath(File file) {
        return file.getAbsolutePath();
    }

    /**
     * 从路径创建 File
     */
    public static File fromPath(String path) {
        return new File(path);
    }

    /**
     * 清理文件名中的非法字符
     */
    public static String sanitizeFileName(String name) {
        return name.replaceAll("[\\\\/:*?\"<>|]", "_");
    }

    // ==================== 目录操作 ====================

    /**
     * 确保目录存在（递归创建）
     */
    public static boolean ensureDir(File dir) {
        if (dir == null) return false;
        if (dir.exists()) return dir.isDirectory();
        return dir.mkdirs();
    }

    /**
     * 确保父目录存在
     */
    public static boolean ensureParentDir(File file) {
        if (file == null) return false;
        File parent = file.getParentFile();
        return parent == null || ensureDir(parent);
    }

    /**
     * 创建临时目录
     */
    public static File createTempDir(String prefix, String suffix, File parent) throws IOException {
        File tempDir = File.createTempFile(prefix, suffix, parent);
        tempDir.delete();
        tempDir.mkdirs();
        return tempDir;
    }

    public static File createTempDir() throws IOException {
        return createTempDir("temp", "", null);
    }

    /**
     * 创建临时文件
     */
    public static File createTempFile(String prefix, String suffix, File directory) throws IOException {
        return File.createTempFile(prefix, suffix, directory);
    }

    /**
     * 清空目录（保留目录本身）
     */
    public static boolean cleanDir(File dir) {
        if (!isDirExists(dir)) return false;
        
        File[] files = dir.listFiles();
        if (files == null) return true;
        
        boolean success = true;
        for (File file : files) {
            if (!deleteRecursively(file)) {
                success = false;
            }
        }
        return success;
    }

    /**
     * 递归删除文件或目录
     */
    public static boolean deleteRecursively(File file) {
        if (file == null || !file.exists()) return true;
        
        if (file.isDirectory()) {
            File[] children = file.listFiles();
            if (children != null) {
                for (File child : children) {
                    deleteRecursively(child);
                }
            }
        }
        return file.delete();
    }

    /**
     * 安全删除（捕获异常）
     */
    public static boolean safeDelete(File file) {
        try {
            return deleteRecursively(file);
        } catch (Exception e) {
            return false;
        }
    }

    /**
     * 延迟删除（JVM退出时）
     */
    public static void deleteOnExit(File file) {
        if (file != null && file.exists()) {
            file.deleteOnExit();
        }
    }

    /**
     * 重命名文件
     */
    public static boolean rename(File src, String newName) {
        if (!src.exists()) return false;
        File dst = new File(src.getParent(), newName);
        return src.renameTo(dst);
    }

    /**
     * 移动文件/目录
     */
    public static boolean move(File src, File dst, boolean overwrite) {
        if (!src.exists()) return false;
        if (dst.exists() && !overwrite) return false;
        
        ensureParentDir(dst);
        
        // 尝试快速重命名（同分区）
        if (src.renameTo(dst)) return true;
        
        // 跨分区：复制后删除
        return copy(src, dst, overwrite) && deleteRecursively(src);
    }

    public static boolean move(File src, File dst) {
        return move(src, dst, false);
    }

    // ==================== 文件信息 ====================

    /**
     * 计算文件/目录大小
     */
    public static long calculateSize(File file) {
        if (!exists(file)) return 0;
        if (file.isFile()) return file.length();
        
        long size = 0;
        File[] files = file.listFiles();
        if (files != null) {
            for (File f : files) {
                size += calculateSize(f);
            }
        }
        return size;
    }

    /**
     * 格式化文件大小
     */
    public static String formatSize(long size) {
        if (size <= 0) return "0 B";
        String[] units = {"B", "KB", "MB", "GB", "TB", "PB"};
        int digitGroups = (int) (Math.log10(size) / Math.log10(1024));
        digitGroups = Math.min(digitGroups, units.length - 1);
        return String.format(Locale.getDefault(), "%.2f %s", 
            size / Math.pow(1024, digitGroups), units[digitGroups]);
    }

    /**
     * 获取文件行数
     */
    public static long countLines(File file) {
        if (!isFileExists(file)) return 0;
        long lines = 0;
        try (BufferedReader reader = new BufferedReader(new FileReader(file))) {
            while (reader.readLine() != null) lines++;
        } catch (IOException e) {
            return -1;
        }
        return lines;
    }

    /**
     * 获取文件扩展名（小写）
     */
    public static String getExtension(File file) {
        String name = file.getName();
        int lastDot = name.lastIndexOf('.');
        return lastDot > 0 ? name.substring(lastDot + 1).toLowerCase(Locale.ROOT) : "";
    }

    /**
     * 获取 MIME 类型
     */
    public static String getMimeType(File file) {
        String ext = getExtension(file);
        String mime = MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext);
        return mime != null ? mime : "application/octet-stream";
    }

    /**
     * 根据扩展名获取 MIME 类型
     */
    public static String getMimeTypeByExtension(String ext) {
        String e = ext.toLowerCase(Locale.ROOT).replaceAll("^\\.", "");
        switch (e) {
            case "jpg":
            case "jpeg": return "image/jpeg";
            case "png": return "image/png";
            case "gif": return "image/gif";
            case "webp": return "image/webp";
            case "mp4": return "video/mp4";
            case "mp3": return "audio/mpeg";
            case "pdf": return "application/pdf";
            case "txt": return "text/plain";
            case "json": return "application/json";
            case "xml": return "application/xml";
            case "html":
            case "htm": return "text/html";
            case "zip": return "application/zip";
            default: return "application/octet-stream";
        }
    }

    /**
     * 计算 MD5
     */
    public static String getMD5(File file) {
        return hashFile(file, "MD5");
    }

    /**
     * 计算 SHA-1
     */
    public static String getSHA1(File file) {
        return hashFile(file, "SHA-1");
    }

    /**
     * 计算 SHA-256
     */
    public static String getSHA256(File file) {
        return hashFile(file, "SHA-256");
    }

    private static String hashFile(File file, String algorithm) {
        try (FileInputStream fis = new FileInputStream(file)) {
            MessageDigest md = MessageDigest.getInstance(algorithm);
            byte[] buffer = new byte[DEFAULT_BUFFER_SIZE];
            int read;
            while ((read = fis.read(buffer)) > 0) {
                md.update(buffer, 0, read);
            }
            byte[] digest = md.digest();
            StringBuilder sb = new StringBuilder();
            for (byte b : digest) {
                sb.append(String.format("%02x", b));
            }
            return sb.toString();
        } catch (Exception e) {
            return null;
        }
    }

    /**
     * 获取文件修改时间
     */
    public static String getLastModified(File file, String pattern) {
        SimpleDateFormat sdf = new SimpleDateFormat(pattern, Locale.getDefault());
        return sdf.format(new Date(file.lastModified()));
    }

    public static String getLastModified(File file) {
        return getLastModified(file, "yyyy-MM-dd HH:mm:ss");
    }

    /**
     * 设置文件修改时间
     */
    public static boolean setLastModified(File file, long time) {
        return file.setLastModified(time);
    }

    /**
     * 比较文件修改时间
     */
    public static boolean isNewerThan(File file, File reference) {
        return file.lastModified() > reference.lastModified();
    }

    public static boolean isNewerThan(File file, long timeMillis) {
        return file.lastModified() > timeMillis;
    }

    // ==================== 存在性检查 ====================

    public static boolean exists(File file) {
        return file != null && file.exists();
    }

    public static boolean isFileExists(File file) {
        return exists(file) && file.isFile();
    }

    public static boolean isDirExists(File file) {
        return exists(file) && file.isDirectory();
    }

    public static boolean isEmptyDir(File dir) {
        if (!isDirExists(dir)) return false;
        File[] files = dir.listFiles();
        return files == null || files.length == 0;
    }

    public static boolean isHidden(File file) {
        return file.isHidden() || file.getName().startsWith(".");
    }

    /**
     * 获取文件权限（简化版）
     */
    public static String getPermissions(File file) {
        StringBuilder sb = new StringBuilder();
        sb.append(file.canRead() ? "r" : "-");
        sb.append(file.canWrite() ? "w" : "-");
        sb.append(file.canExecute() ? "x" : "-");
        return sb.toString();
    }

    // ==================== 文件读写 ====================

    /**
     * 读取文本文件
     */
    public static String readText(File file, Charset charset) {
        StringBuilder sb = new StringBuilder();
        try (BufferedReader reader = new BufferedReader(
                new InputStreamReader(new FileInputStream(file), charset))) {
            char[] buffer = new char[DEFAULT_BUFFER_SIZE];
            int read;
            while ((read = reader.read(buffer)) > 0) {
                sb.append(buffer, 0, read);
            }
        } catch (IOException e) {
            return null;
        }
        return sb.toString();
    }

    public static String readText(File file) {
        return readText(file, StandardCharsets.UTF_8);
    }

    /**
     * 按行读取
     */
    public static List<String> readLines(File file, Charset charset) {
        List<String> lines = new ArrayList<>();
        try (BufferedReader reader = new BufferedReader(
                new InputStreamReader(new FileInputStream(file), charset))) {
            String line;
            while ((line = reader.readLine()) != null) {
                lines.add(line);
            }
        } catch (IOException e) {
            return null;
        }
        return lines;
    }

    public static List<String> readLines(File file) {
        return readLines(file, StandardCharsets.UTF_8);
    }

    /**
     * 写入文本（覆盖）
     */
    public static boolean writeText(File file, String text, Charset charset) {
        try {
            ensureParentDir(file);
            try (BufferedWriter writer = new BufferedWriter(
                    new OutputStreamWriter(new FileOutputStream(file), charset))) {
                writer.write(text);
            }
            return true;
        } catch (IOException e) {
            return false;
        }
    }

    public static boolean writeText(File file, String text) {
        return writeText(file, text, StandardCharsets.UTF_8);
    }

    /**
     * 追加文本
     */
    public static boolean appendText(File file, String text, Charset charset) {
        try {
            ensureParentDir(file);
            try (BufferedWriter writer = new BufferedWriter(
                    new OutputStreamWriter(new FileOutputStream(file, true), charset))) {
                writer.write(text);
            }
            return true;
        } catch (IOException e) {
            return false;
        }
    }

    public static boolean appendText(File file, String text) {
        return appendText(file, text, StandardCharsets.UTF_8);
    }

    /**
     * 写入多行
     */
    public static boolean writeLines(File file, List<String> lines, Charset charset) {
        try {
            ensureParentDir(file);
            try (BufferedWriter writer = new BufferedWriter(
                    new OutputStreamWriter(new FileOutputStream(file), charset))) {
                for (int i = 0; i < lines.size(); i++) {
                    writer.write(lines.get(i));
                    if (i < lines.size() - 1) {
                        writer.newLine();
                    }
                }
            }
            return true;
        } catch (IOException e) {
            return false;
        }
    }

    public static boolean writeLines(File file, List<String> lines) {
        return writeLines(file, lines, StandardCharsets.UTF_8);
    }

    /**
     * 读取字节数组
     */
    public static byte[] readBytes(File file) {
        try (FileInputStream fis = new FileInputStream(file);
             ByteArrayOutputStream bos = new ByteArrayOutputStream()) {
            byte[] buffer = new byte[DEFAULT_BUFFER_SIZE];
            int read;
            while ((read = fis.read(buffer)) > 0) {
                bos.write(buffer, 0, read);
            }
            return bos.toByteArray();
        } catch (IOException e) {
            return null;
        }
    }

    /**
     * 写入字节数组
     */
    public static boolean writeBytes(File file, byte[] data) {
        try {
            ensureParentDir(file);
            try (FileOutputStream fos = new FileOutputStream(file)) {
                fos.write(data);
            }
            return true;
        } catch (IOException e) {
            return false;
        }
    }

    /**
     * 复制流到文件
     */
    public static boolean copyFromStream(InputStream input, File target) {
        try {
            ensureParentDir(target);
            try (FileOutputStream fos = new FileOutputStream(target)) {
                copyStream(input, fos);
            }
            return true;
        } catch (IOException e) {
            return false;
        }
    }

    /**
     * 流对拷
     */
    public static long copyStream(InputStream input, OutputStream output) throws IOException {
        byte[] buffer = new byte[DEFAULT_BUFFER_SIZE];
        long count = 0;
        int read;
        while ((read = input.read(buffer)) > 0) {
            output.write(buffer, 0, read);
            count += read;
        }
        return count;
    }

    /**
     * NIO 快速复制（大文件推荐）
     */
    public static boolean copyFileNIO(File src, File dst) {
        try {
            ensureParentDir(dst);
            try (FileChannel srcChannel = new FileInputStream(src).getChannel();
                 FileChannel dstChannel = new FileOutputStream(dst).getChannel()) {
                long size = srcChannel.size();
                long position = 0;
                while (position < size) {
                    position += srcChannel.transferTo(position, size - position, dstChannel);
                }
            }
            dst.setLastModified(src.lastModified());
            return true;
        } catch (IOException e) {
            return false;
        }
    }

    /**
     * 内存映射文件（超大文件）
     */
    public static ByteBuffer mapFile(File file) {
        try (FileChannel channel = new FileInputStream(file).getChannel()) {
            return channel.map(FileChannel.MapMode.READ_ONLY, 0, channel.size());
        } catch (IOException e) {
            return null;
        }
    }

    // ==================== 文件移动（增强版） ====================

    /**
     * 智能复制（自动选择最优方式）
     */
    public static boolean copy(File src, File dst, boolean overwrite) {
        if (!exists(src)) return false;
        if (exists(dst) && !overwrite) return false;

        // 大文件使用 NIO
        if (src.isFile() && src.length() > LARGE_FILE_THRESHOLD) {
            return copyFileNIO(src, dst);
        }
        
        return copyStandard(src, dst, overwrite);
    }

    public static boolean copy(File src, File dst) {
        return copy(src, dst, false);
    }

    private static boolean copyStandard(File src, File dst, boolean overwrite) {
        try {
            if (src.isFile()) {
                return copyFileStandard(src, dst, overwrite);
            } else {
                return copyDirectory(src, dst, overwrite);
            }
        } catch (IOException e) {
            return false;
        }
    }

    private static boolean copyFileStandard(File src, File dst, boolean overwrite) throws IOException {
        if (exists(dst) && !overwrite) return false;
        ensureParentDir(dst);
        
        try (FileInputStream fis = new FileInputStream(src);
             FileOutputStream fos = new FileOutputStream(dst)) {
            copyStream(fis, fos);
        }
        dst.setLastModified(src.lastModified());
        return true;
    }

    private static boolean copyDirectory(File src, File dst, boolean overwrite) {
        if (!ensureDir(dst)) return false;
        
        File[] children = src.listFiles();
        if (children == null) return true;
        
        for (File child : children) {
            File dstChild = new File(dst, child.getName());
            if (!copy(child, dstChild, overwrite)) {
                return false;
            }
        }
        return true;
    }

    /**
     * 带进度回调的复制
     */
    public static boolean copyWithProgress(File src, File dst, boolean overwrite, 
                                          BiConsumer<Long, Long> progressCallback) {
        if (!exists(src)) return false;
        if (exists(dst) && !overwrite) return false;
        
        long totalSize = src.length();
        long copied = 0;
        
        try {
            ensureParentDir(dst);
            try (FileInputStream fis = new FileInputStream(src);
                 FileOutputStream fos = new FileOutputStream(dst)) {
                byte[] buffer = new byte[DEFAULT_BUFFER_SIZE];
                int read;
                while ((read = fis.read(buffer)) > 0) {
                    fos.write(buffer, 0, read);
                    copied += read;
                    progressCallback.accept(copied, totalSize);
                }
            }
            dst.setLastModified(src.lastModified());
            return true;
        } catch (IOException e) {
            return false;
        }
    }

    // ==================== 搜索与过滤 ====================

    /**
     * 递归搜索文件
     */
    public static List<File> searchFiles(File dir, Predicate<File> filter) {
        List<File> result = new ArrayList<>();
        if (!isDirExists(dir)) return result;
        
        searchRecursive(dir, filter, result);
        return result;
    }

    private static void searchRecursive(File dir, Predicate<File> filter, List<File> result) {
        File[] files = dir.listFiles();
        if (files == null) return;
        
        for (File file : files) {
            if (file.isFile() && filter.test(file)) {
                result.add(file);
            } else if (file.isDirectory()) {
                searchRecursive(file, filter, result);
            }
        }
    }

    /**
     * 按扩展名搜索
     */
    public static List<File> searchByExtension(File dir, String... extensions) {
        Set<String> extSet = new HashSet<>();
        for (String ext : extensions) {
            extSet.add(ext.toLowerCase(Locale.ROOT).replaceAll("^\\.", ""));
        }
        return searchFiles(dir, f -> extSet.contains(getExtension(f)));
    }

    /**
     * 按名称模式搜索（通配符 * ?）
     */
    public static List<File> searchByName(File dir, String pattern) {
        String regex = pattern
            .replace(".", "\\.")
            .replace("*", ".*")
            .replace("?", ".");
        return searchFiles(dir, f -> f.getName().matches(regex));
    }

    /**
     * 按大小范围搜索
     */
    public static List<File> searchBySize(File dir, long minSize, long maxSize) {
        return searchFiles(dir, f -> {
            long size = f.length();
            return size >= minSize && size <= maxSize;
        });
    }

    /**
     * 按修改时间搜索
     */
    public static List<File> searchByTime(File dir, long after, long before) {
        return searchFiles(dir, f -> {
            long modified = f.lastModified();
            return modified >= after && modified <= before;
        });
    }

    /**
     * 列出子目录
     */
    public static List<File> listDirs(File dir) {
        File[] files = dir.listFiles(File::isDirectory);
        return files != null ? Arrays.asList(files) : new ArrayList<>();
    }

    /**
     * 列出文件
     */
    public static List<File> listFiles(File dir) {
        File[] files = dir.listFiles(File::isFile);
        return files != null ? Arrays.asList(files) : new ArrayList<>();
    }

    /**
     * 列出所有
     */
    public static List<File> listAll(File dir) {
        File[] files = dir.listFiles();
        return files != null ? Arrays.asList(files) : new ArrayList<>();
    }

    // ==================== 压缩解压 ====================

    /**
     * 压缩为 ZIP
     */
    public static boolean zip(File src, File zipFile) {
        try {
            ensureParentDir(zipFile);
            try (ZipOutputStream zos = new ZipOutputStream(new FileOutputStream(zipFile))) {
                zos.setLevel(Deflater.DEFAULT_COMPRESSION);
                if (src.isFile()) {
                    zipEntry(src, src.getName(), zos);
                } else {
                    zipDir(src, src.getName(), zos);
                }
            }
            return true;
        } catch (IOException e) {
            return false;
        }
    }

    private static void zipEntry(File file, String entryName, ZipOutputStream zos) throws IOException {
        try (FileInputStream fis = new FileInputStream(file)) {
            ZipEntry entry = new ZipEntry(entryName);
            entry.setTime(file.lastModified());
            zos.putNextEntry(entry);
            copyStream(fis, zos);
            zos.closeEntry();
        }
    }

    private static void zipDir(File dir, String basePath, ZipOutputStream zos) throws IOException {
        File[] files = dir.listFiles();
        if (files == null) return;
        
        if (files.length == 0) {
            zos.putNextEntry(new ZipEntry(basePath + "/"));
            zos.closeEntry();
            return;
        }
        
        for (File file : files) {
            String entryName = basePath + "/" + file.getName();
            if (file.isFile()) {
                zipEntry(file, entryName, zos);
            } else {
                zipDir(file, entryName, zos);
            }
        }
    }

    /**
     * 解压 ZIP（带 Zip Slip 防护）
     */
    public static boolean unzip(File zipFile, File destDir) {
        if (!ensureDir(destDir)) return false;
        
        try (ZipInputStream zis = new ZipInputStream(new FileInputStream(zipFile))) {
            ZipEntry entry;
            byte[] buffer = new byte[DEFAULT_BUFFER_SIZE];
            
            while ((entry = zis.getNextEntry()) != null) {
                File newFile = new File(destDir, entry.getName());
                
                // Zip Slip 防护
                String canonicalDest = getCanonicalPath(destDir);
                String canonicalEntry = getCanonicalPath(newFile);
                if (!canonicalEntry.startsWith(canonicalDest)) {
                    throw new SecurityException("Zip Slip detected: " + entry.getName());
                }
                
                if (entry.isDirectory()) {
                    ensureDir(newFile);
                } else {
                    ensureParentDir(newFile);
                    try (FileOutputStream fos = new FileOutputStream(newFile)) {
                        int read;
                        while ((read = zis.read(buffer)) > 0) {
                            fos.write(buffer, 0, read);
                        }
                    }
                    newFile.setLastModified(entry.getTime());
                }
                zis.closeEntry();
            }
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    // ==================== 文件比较 ====================

    /**
     * 内容比较
     */
    public static boolean contentEquals(File file1, File file2) {
        if (file1.length() != file2.length()) return false;
        
        try (FileInputStream fis1 = new FileInputStream(file1);
             FileInputStream fis2 = new FileInputStream(file2)) {
            byte[] buf1 = new byte[DEFAULT_BUFFER_SIZE];
            byte[] buf2 = new byte[DEFAULT_BUFFER_SIZE];
            int read1, read2;
            
            while (true) {
                read1 = fis1.read(buf1);
                read2 = fis2.read(buf2);
                if (read1 != read2) return false;
                if (read1 == -1) break;
                if (!Arrays.equals(buf1, buf2)) return false;
            }
            return true;
        } catch (IOException e) {
            return false;
        }
    }

    /**
     * 快速比较（大小+修改时间）
     */
    public static boolean quickEquals(File file1, File file2) {
        return file1.length() == file2.length() && 
               file1.lastModified() == file2.lastModified();
    }

    // ==================== 并发操作 ====================

    /**
     * 异步删除
     */
    public static Future<Boolean> deleteAsync(File file, ExecutorService executor) {
        return executor.submit(() -> deleteRecursively(file));
    }

    /**
     * 异步复制
     */
    public static Future<Boolean> copyAsync(File src, File dst, boolean overwrite, 
                                            ExecutorService executor) {
        return executor.submit(() -> copy(src, dst, overwrite));
    }

    // ==================== 文件监听 ====================

    public static FileWatcher watchFile(File file, long intervalMs, FileChangeListener listener) {
        FileWatcher watcher = new FileWatcher(file, intervalMs, listener);
        watcher.start();
        return watcher;
    }

    public interface FileChangeListener {
        void onChanged(File file);
    }

    public static class FileWatcher {
        private final File file;
        private final long intervalMs;
        private final FileChangeListener listener;
        private volatile boolean running = false;
        private Thread watchThread;
        private long lastModified;

        public FileWatcher(File file, long intervalMs, FileChangeListener listener) {
            this.file = file;
            this.intervalMs = intervalMs;
            this.listener = listener;
            this.lastModified = file.lastModified();
        }

        public void start() {
            if (running) return;
            running = true;
            watchThread = new Thread(() -> {
                while (running) {
                    try {
                        Thread.sleep(intervalMs);
                        long current = file.lastModified();
                        if (current != lastModified) {
                            lastModified = current;
                            listener.onChanged(file);
                        }
                    } catch (InterruptedException e) {
                        break;
                    }
                }
            });
            watchThread.setDaemon(true);
            watchThread.start();
        }

        public void stop() {
            running = false;
            if (watchThread != null) {
                watchThread.interrupt();
            }
        }
    }

    // ==================== 工具方法 ====================

    /**
     * 生成唯一文件名
     */
    public static String generateUniqueName(String prefix, String ext) {
        String timestamp = new SimpleDateFormat("yyyyMMdd_HHmmss_SSS", Locale.getDefault())
            .format(new Date());
        return prefix + "_" + timestamp + "." + ext.replaceAll("^\\.", "");
    }

    /**
     * 生成临时文件
     */
    public static File generateTempFile(File dir, String prefix, String ext) {
        return new File(dir, generateUniqueName(prefix, ext));
    }

    /**
     * 获取文件指纹
     */
    public static String getFingerprint(File file) {
        if (!isFileExists(file)) return null;
        
        try (FileInputStream fis = new FileInputStream(file)) {
            MessageDigest md = MessageDigest.getInstance("MD5");
            byte[] header = new byte[(int) Math.min(1024, file.length())];
            fis.read(header);
            md.update(header);
            md.update(String.valueOf(file.length()).getBytes());
            md.update(String.valueOf(file.lastModified()).getBytes());
            
            byte[] digest = md.digest();
            StringBuilder sb = new StringBuilder();
            for (byte b : digest) {
                sb.append(String.format("%02x", b));
            }
            return sb.toString();
        } catch (Exception e) {
            return null;
        }
    }
}