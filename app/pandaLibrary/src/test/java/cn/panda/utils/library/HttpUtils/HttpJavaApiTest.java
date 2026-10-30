package cn.panda.utils.library.HttpUtils;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

import cn.panda.utils.library.HttpUtils.java.CompleteListener;
import cn.panda.utils.library.HttpUtils.java.FailureListener;
import cn.panda.utils.library.HttpUtils.java.HttpClientConfig;
import cn.panda.utils.library.HttpUtils.java.HttpClientJava;
import cn.panda.utils.library.HttpUtils.java.SuccessListener;
import cn.panda.utils.library.HttpUtils.response.HttpCallback;
import cn.panda.utils.library.HttpUtils.response.ProgressListener;
import okhttp3.MediaType;
import okhttp3.MultipartBody;
import okhttp3.mockwebserver.MockResponse;
import okhttp3.mockwebserver.MockWebServer;
import okhttp3.mockwebserver.RecordedRequest;
import okio.ByteString;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import java.io.File;
import java.util.Collections;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

/**
 * H0-4 / J6：Java 编译契约测试。
 *
 * <p>这个文件是**用 Java 写的**，所以它对 `HttpClientJava` 的每一次调用都是编译期检查：
 * Kotlin 侧一旦改了签名、删了方法、加了必填参数，这里立刻编译失败，
 * 而不是等 Java 使用方升级后才发现。
 *
 * <p>两条职责：
 * <ul>
 *   <li>{@link #javaCanDriveRealRequestThroughFacade()}：真实跑一次请求，验证 lambda → {@code *Listener} 桥接可用；</li>
 *   <li>{@link #requestApiSurfaceCompiles()}：把全部公开 API 走一遍（只构建、不执行），保证没有 Java 不可达的方法。</li>
 * </ul>
 *
 * <p>已知的 Java 不友好点（H1-7 修复后应改为更简洁的写法）：
 * <ul>
 *   <li>{@code HttpCallback.create(...)} 缺少 {@code @JvmStatic}，Java 目前只能用匿名类实现；</li>
 *   <li>Kotlin 默认参数（{@code stream()} / {@code resume()} / {@code close()}）Java 不可见，必须传全参。</li>
 * </ul>
 */
public class HttpJavaApiTest {

    private MockWebServer server;
    private HttpClientJava http;

    @Before
    public void setUp() throws Exception {
        server = new MockWebServer();
        server.start();
        http = HttpClientJava.builder()
                .connectTimeout(5)
                .readTimeout(5)
                .writeTimeout(5)
                .followRedirects(true)
                .build();
    }

    @After
    public void tearDown() throws Exception {
        http.shutdown(true);
        server.shutdown();
    }

    // ------------------------------------------------------------------ 运行时

    @Test(timeout = 30_000)
    public void javaCanDriveRealRequestThroughFacade() throws Exception {
        server.enqueue(new MockResponse().setResponseCode(200).setBody("hello-java"));

        final CountDownLatch done = new CountDownLatch(1);
        final AtomicInteger code = new AtomicInteger(-1);
        final AtomicReference<String> body = new AtomicReference<>();
        final AtomicInteger errors = new AtomicInteger(0);

        SuccessListener onSuccess = (c, b) -> {
            code.set(c);
            body.set(b);
        };
        FailureListener onFailure = (c, e) -> errors.incrementAndGet();
        CompleteListener onComplete = done::countDown;

        http.get(server.url("/java").toString())
                .header("X-Java", "1")
                .query("q", "2")
                .onSuccess(onSuccess)
                .onFailure(onFailure)
                .onComplete(onComplete)
                .execute();

        assertTrue("Java 回调未在 10s 内完成", done.await(10, TimeUnit.SECONDS));
        assertEquals(0, errors.get());
        assertEquals(200, code.get());
        assertEquals("hello-java", body.get());

        RecordedRequest recorded = server.takeRequest(5, TimeUnit.SECONDS);
        assertNotNull(recorded);
        assertEquals("GET", recorded.getMethod());
        assertEquals("/java?q=2", recorded.getPath());
        assertEquals("1", recorded.getHeader("X-Java"));
    }

    @Test(timeout = 30_000)
    public void javaCallbackAnonymousClassWorks() throws Exception {
        server.enqueue(new MockResponse().setResponseCode(200).setBody("via-callback"));

        final CountDownLatch done = new CountDownLatch(1);
        final AtomicReference<String> body = new AtomicReference<>();

        HttpCallback callback = new HttpCallback() {
            @Override
            public void onSuccess(int code, String responseBody) {
                body.set(responseBody);
            }

            @Override
            public void onFailure(int code, String error) {
                // 期望不走到这里
            }
        };

        http.get(server.url("/cb").toString())
                .callback(callback)
                .onComplete(done::countDown)
                .execute();

        assertTrue(done.await(10, TimeUnit.SECONDS));
        assertEquals("via-callback", body.get());
    }

    // ------------------------------------------------------------ 编译契约

    /**
     * 只构建请求，不执行。任何方法被改签名/删除，本方法立即编译失败。
     */
    @Test
    public void requestApiSurfaceCompiles() {
        File tmp = new File("build/tmp/http-java-contract.bin");
        MediaType text = MediaType.parse("text/plain");
        ProgressListener progress = (done, total, finished) -> { };
        Map<String, String> map = new HashMap<>();
        map.put("k", "v");

        // ---- GET
        http.get("https://example.com/get")
                .header("a", "b")
                .headers(map)
                .query("q", "1")
                .queries(map)
                .tag("tag")
                .closeConnection(true)
                .stream(false)
                .onDataChunk((bytes, isLast) -> { })
                .onStart(() -> { })
                .onSuccess((c, b) -> { })
                .onFailure((c, e) -> { })
                .onComplete(() -> { })
                .callback(new NoopCallback());

        // ---- GET → SSE
        http.get("https://example.com/get").asSse();

        // ---- POST
        http.post("https://example.com/post")
                .header("a", "b")
                .headers(map)
                .query("q", "1")
                .queries(map)
                .tag("tag")
                .closeConnection(true)
                .field("k", "v")
                .fields(map)
                .json("{}")
                .json(Collections.singletonMap("k", "v"))
                .file("f", tmp, text)
                .file("f", "n.txt", tmp, text)
                .file("f", tmp, progress)
                .file("f", "n.txt", tmp, progress)
                .bytes("f", "n.bin", new byte[]{1, 2, 3})
                .multipart(new MultipartBody.Builder()
                        .setType(MultipartBody.FORM)
                        .addFormDataPart("a", "b")
                        .build())
                .uploadProgress(progress)
                .onStart(() -> { })
                .onSuccess((c, b) -> { })
                .onFailure((c, e) -> { })
                .onComplete(() -> { })
                .callback(new NoopCallback());

        // ---- PUT
        http.put("https://example.com/put")
                .header("a", "b")
                .headers(map)
                .query("q", "1")
                .queries(map)
                .tag("tag")
                .closeConnection(true)
                .json("{}")
                .json(Collections.singletonMap("k", "v"))
                .field("k", "v")
                .fields(map)
                .onStart(() -> { })
                .onSuccess((c, b) -> { })
                .onFailure((c, e) -> { })
                .onComplete(() -> { })
                .callback(new NoopCallback());

        // ---- DELETE
        http.delete("https://example.com/delete")
                .header("a", "b")
                .headers(map)
                .query("q", "1")
                .queries(map)
                .tag("tag")
                .closeConnection(true)
                .json("{}")
                .json(Collections.singletonMap("k", "v"))
                .onStart(() -> { })
                .onSuccess((c, b) -> { })
                .onFailure((c, e) -> { })
                .onComplete(() -> { })
                .callback(new NoopCallback());

        // ---- DOWNLOAD
        http.download("https://example.com/file")
                .header("a", "b")
                .headers(map)
                .query("q", "1")
                .queries(map)
                .tag("tag")
                .closeConnection(true)
                .to(tmp)
                .to(tmp.getAbsolutePath())
                .resume(true)
                .multiThread(2)
                .progress(progress)
                .onProgress(progress)
                .speedLimit(1024L)
                .verifyMd5("d41d8cd98f00b204e9800998ecf8427e")
                .overwrite(true)
                .onStart(() -> { })
                .onSuccess((c, b) -> { })
                .onFailure((c, e) -> { })
                .onComplete(() -> { })
                .callback(new NoopCallback());

        // ---- SSE
        http.sse("https://example.com/sse")
                .header("a", "b")
                .headers(map)
                .query("q", "1")
                .queries(map)
                .tag("tag")
                .closeConnection(true)
                .onEvent(data -> { })
                .onClosed(() -> { })
                .reconnect(3, 1000L)
                .onStart(() -> { })
                .onSuccess((c, b) -> { })
                .onFailure((c, e) -> { })
                .onComplete(() -> { })
                .callback(new NoopCallback());

        // ---- WebSocket
        http.webSocket("wss://example.com/socket")
                .header("a", "b")
                .headers(map)
                .query("q", "1")
                .queries(map)
                .tag("tag")
                .onOpen(ws -> { })
                .onMessage(text1 -> { })
                .onMessageBytes(bytes -> { })
                .onClosing((c, r) -> { })
                .onClosed((c, r) -> { })
                .onFailure((t, response) -> { })
                .reconnect(3, 1000L)
                .close(1000, "Normal closure");

        ByteString empty = ByteString.EMPTY;
        http.webSocket("wss://example.com/socket").send(empty);
        http.webSocket("wss://example.com/socket").isConnected();

        // ---- 配置入口
        HttpClientJava.create();
        HttpClientJava.create((HttpClientConfig) builder -> builder.connectTimeout(3));
    }

    /** 供 Java 侧实现 HttpCallback 用（当前没有 @JvmStatic 工厂）。 */
    private static final class NoopCallback implements HttpCallback {
        @Override
        public void onSuccess(int code, String body) {
        }

        @Override
        public void onFailure(int code, String error) {
        }
    }
}
