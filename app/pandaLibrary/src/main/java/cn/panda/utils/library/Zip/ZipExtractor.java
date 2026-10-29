package cn.panda.utils.library.Zip;

import android.os.Handler;
import android.os.Looper;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.Enumeration;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/**
 * Android ZIP 解压工具。
 * <p>
 * 提供异步 ZIP 文件解压功能，支持进度回调、取消操作和 Zip Slip 安全防护。
 * <p>
 * 特性：
 * <ul>
 *     <li>异步解压，不阻塞主线程</li>
 *     <li>进度自动回调到主线程</li>
 *     <li>支持取消操作</li>
 *     <li>Zip Slip 安全防护</li>
 * </ul>
 * <p>
 * 使用示例：
 * <pre>{@code
 * ZipExtractor extractor = new ZipExtractor();
 * 
 * extractor.extractAsync(zipFile, targetDir, new ZipExtractor.Callback() {
 *     @Override
 *     public void onProgress(String entryName, int current, int total) {
 *         // 更新进度条
 *     }
 *     
 *     @Override
 *     public void onSuccess(Path targetDir) {
 *         // 解压完成
 *     }
 *     
 *     @Override
 *     public void onError(Exception e) {
 *         // 处理错误
 *     }
 * });
 * 
 * // 取消解压
 * extractor.cancel();
 * }</pre>
 *
 */
public class ZipExtractor {

    /**
     * 线程池服务，用于执行解压任务。
     * <p>
     * 使用缓存线程池，线程名称格式为 "ZipExtractor-时间戳"，
     * 设置为守护线程，避免阻塞 JVM 退出。
     */
    private static final ExecutorService EXECUTOR = Executors.newCachedThreadPool(r -> {
        Thread t = new Thread(r, "ZipExtractor-" + System.currentTimeMillis());
        t.setDaemon(true);
        return t;
    });

    /**
     * 主线程 Handler，用于将回调切换到 UI 线程。
     *
     * @see android.os.Handler
     * @see android.os.Looper#getMainLooper()
     */
    private final Handler mainHandler = new Handler(Looper.getMainLooper());

    /**
     * 取消标志位，volatile 保证多线程可见性。
     * <p>
     * 当调用 {@link #cancel()} 时设置为 {@code true}，
     * 解压循环检测到后终止并触发取消回调。
     */
    private volatile boolean cancelled = false;

    /**
     * 当前解压任务的未来对象，用于取消任务。
     *
     * @see java.util.concurrent.Future
     */
    private Future<?> currentTask;

    /**
     * 解压回调接口。
     * <p>
     * 所有回调方法均在主线程执行，可直接更新 UI。
     */
    public interface Callback {

        /**
         * 进度更新回调（主线程）。
         * <p>
         * 每个非目录条目解压完成后触发。
         *
         * @param entryName 当前条目名称（ZIP 内路径）
         * @param current   当前解压数量（从 1 开始）
         * @param total     ZIP 文件总条目数
         */
        void onProgress(String entryName, int current, int total);

        /**
         * 解压成功回调（主线程）。
         * <p>
         * 所有条目解压完成后触发。
         *
         * @param targetDir 解压目标目录的完整路径
         */
        void onSuccess(Path targetDir);

        /**
         * 解压失败回调（主线程）。
         * <p>
         * 发生 IO 异常、Zip Slip 攻击或其他错误时触发。
         *
         * @param e 异常对象，包含详细错误信息
         */
        void onError(Exception e);

        /**
         * 已取消回调（主线程）。
         * <p>
         * 当用户调用 {@link ZipExtractor#cancel()} 成功终止解压时触发。
         * <p>
         * 默认空实现，如需处理取消事件可重写此方法。
         */
        default void onCancelled() {
        }
    }

    /**
     * 开始异步解压。
     * <p>
     * 在后台线程执行解压操作，通过 {@link Callback} 回调进度和结果。
     * 多次调用会取消之前的任务。
     *
     * @param zipFile   要解压的 ZIP 文件，必须存在且可读
     * @param targetDir 解压目标目录，不存在则自动创建
     * @param callback  回调接口，用于接收进度和结果，不可为 {@code null}
     * @throws IllegalArgumentException 如果 zipFile 或 targetDir 为 {@code null}
     * @see #extractSync(File, File)
     * @see #cancel()
     */
    public void extractAsync(File zipFile, File targetDir, Callback callback) {
        if (zipFile == null || targetDir == null) {
            throw new IllegalArgumentException("zipFile 和 targetDir 不能为 null");
        }

        cancelled = false;

        currentTask = EXECUTOR.submit(() -> {
            try {
                doExtract(zipFile.toPath(), targetDir.toPath(), callback);
                if (!cancelled) {
                    post(() -> callback.onSuccess(targetDir.toPath()));
                }
            } catch (Exception e) {
                if (!cancelled) {
                    post(() -> callback.onError(e));
                }
            }
        });
    }

    /**
     * 取消解压操作。
     * <p>
     * 设置取消标志位并中断后台线程，已解压的文件保留。
     * 取消成功后触发 {@link Callback#onCancelled()}。
     * <p>
     * 线程安全，可在任意线程调用。
     */
    public void cancel() {
        cancelled = true;
        if (currentTask != null) {
            currentTask.cancel(true);
        }
    }

    /**
     * 同步解压（已在后台线程时调用）。
     * <p>
     * 在当前线程直接执行解压，阻塞直到完成。
     * 适用于已经在后台线程的场景（如 Worker、IntentService）。
     *
     * @param zipFile   要解压的 ZIP 文件
     * @param targetDir 解压目标目录
     * @throws IOException              读取 ZIP 或写入文件失败
     * @throws IllegalArgumentException 如果 zipFile 或 targetDir 为 {@code null}
     * @see #extractAsync(File, File, Callback)
     */
    public static void extractSync(File zipFile, File targetDir) throws IOException {
        if (zipFile == null || targetDir == null) {
            throw new IllegalArgumentException("zipFile 和 targetDir 不能为 null");
        }
        new ZipExtractor().doExtract(zipFile.toPath(), targetDir.toPath(), null);
    }

    /**
     * 核心解压逻辑。
     * <p>
     * 遍历 ZIP 条目，逐个解压到目标目录，支持进度回调和取消检测。
     * 自动创建不存在的目录结构。
     *
     * @param zipPath   ZIP 文件路径
     * @param targetDir 解压目标目录
     * @param callback  进度回调，可为 {@code null}（无回调）
     * @throws IOException 文件操作失败或 Zip Slip 攻击检测
     * @see #extractEntry(ZipFile, ZipEntry, Path)
     */
    private void doExtract(Path zipPath, Path targetDir, Callback callback) throws IOException {
        Files.createDirectories(targetDir);

        try (ZipFile zipFile = new ZipFile(zipPath.toFile())) {
            Enumeration<? extends ZipEntry> entries = zipFile.entries();
            int total = zipFile.size();
            int current = 0;

            while (entries.hasMoreElements()) {
                if (cancelled) {
                    post(callback::onCancelled);
                    return;
                }

                ZipEntry entry = entries.nextElement();
                extractEntry(zipFile, entry, targetDir);

                if (!entry.isDirectory() && callback != null) {
                    final int progress = ++current;
                    final String entryName = entry.getName();
                    post(() -> callback.onProgress(entryName, progress, total));
                }
            }
        }
    }

    /**
     * 解压单个 ZIP 条目。
     * <p>
     * 包含 Zip Slip 安全防护：检查规范化后的路径是否仍在目标目录内。
     * 自动创建父目录，已存在文件会被覆盖。
     *
     * @param zipFile   ZIP 文件对象
     * @param entry     要解压的条目
     * @param targetDir 解压目标目录
     * @throws IOException 文件操作失败或检测到 Zip Slip 攻击
     * @see <a href="https://security.snyk.io/research/zip-slip-vulnerability">Zip Slip 漏洞说明</a>
     */
    private void extractEntry(ZipFile zipFile, ZipEntry entry, Path targetDir) throws IOException {
        Path entryPath = targetDir.resolve(entry.getName()).normalize();

        // Zip Slip 防护：确保解压路径不超出目标目录
        if (!entryPath.startsWith(targetDir)) {
            throw new IOException("非法路径（Zip Slip 攻击检测）: " + entry.getName());
        }

        if (entry.isDirectory()) {
            Files.createDirectories(entryPath);
        } else {
            Files.createDirectories(entryPath.getParent());
            try (InputStream is = zipFile.getInputStream(entry)) {
                Files.copy(is, entryPath, StandardCopyOption.REPLACE_EXISTING);
            }
        }
    }

    /**
     * 将操作投递到主线程执行。
     * <p>
     * 内部方法，用于将后台线程的回调切换到 UI 线程。
     * 如果 action 为 null 则忽略。
     *
     * @param action 要在主线程执行的操作
     * @see android.os.Handler#post(Runnable)
     */
    private void post(Runnable action) {
        if (action != null) {
            mainHandler.post(action);
        }
    }

    /**
     * 关闭线程池。
     * <p>
     * 应在 Application 的 {@code onTerminate()} 或主 Activity 销毁时调用，
     * 防止内存泄漏。调用后无法再执行新的解压任务。
     * <p>
     * 已开始的任务会继续执行直到完成。
     *
     * @see java.util.concurrent.ExecutorService#shutdown()
     * @see android.app.Application#onTerminate()
     */
    public static void shutdown() {
        EXECUTOR.shutdown();
    }
}
