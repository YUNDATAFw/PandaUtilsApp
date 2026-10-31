package cn.panda.utils.library.HttpUtils;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import cn.panda.utils.library.HttpUtils.client.MemoryCookieJar;
import cn.panda.utils.library.HttpUtils.download.DownloadState;
import cn.panda.utils.library.HttpUtils.java.CompleteListener;
import cn.panda.utils.library.HttpUtils.java.DownloadProgressListener;
import cn.panda.utils.library.HttpUtils.java.DownloadTaskJava;
import cn.panda.utils.library.HttpUtils.java.FailureListener;
import cn.panda.utils.library.HttpUtils.java.FailureWithBodyListener;
import cn.panda.utils.library.HttpUtils.java.HttpClientConfig;
import cn.panda.utils.library.HttpUtils.java.HttpClientJava;
import cn.panda.utils.library.HttpUtils.java.ResponseListener;
import cn.panda.utils.library.HttpUtils.java.SseClientJava;
import cn.panda.utils.library.HttpUtils.java.SuccessListener;
import cn.panda.utils.library.HttpUtils.java.SuccessPredicate;
import cn.panda.utils.library.HttpUtils.java.WebSocketSessionJava;
import cn.panda.utils.library.HttpUtils.response.HttpCallback;
import cn.panda.utils.library.HttpUtils.response.HttpResponse;
import cn.panda.utils.library.HttpUtils.response.ProgressListener;
import cn.panda.utils.library.HttpUtils.sse.SseState;
import cn.panda.utils.library.HttpUtils.websocket.WsState;
import okhttp3.Dispatcher;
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
 * <p>H1-7 之后 Java 侧的写法已经收敛：
 * <ul>
 *   <li>{@code HttpCallback.create(...)} / {@code ProgressListener.create(...)} 均为 {@code @JvmStatic}，
 *       可以直接静态调用，不需要 {@code Companion}；</li>
 *   <li>Kotlin 默认参数全部补了零参 / 少参重载（J1），Java 不需要传全参。</li>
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
        // J1：zero-arg shutdown() 等价于 shutdown(true)
        http.shutdown();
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

    @Test(timeout = 30_000)
    public void javaCanUseStaticCallbackFactory() throws Exception {
        server.enqueue(new MockResponse().setResponseCode(200).setBody("via-factory"));

        final CountDownLatch done = new CountDownLatch(1);
        final AtomicReference<String> body = new AtomicReference<>();
        final AtomicInteger errors = new AtomicInteger(0);

        // J2：@JvmStatic + @JvmOverloads → 静态 create(...)，无需 Companion / $default
        HttpCallback callback = HttpCallback.create(
                (code, responseBody) -> {
                    body.set(responseBody);
                    return kotlin.Unit.INSTANCE;
                },
                (code, error) -> {
                    errors.incrementAndGet();
                    return kotlin.Unit.INSTANCE;
                }
        );

        http.get(server.url("/factory").toString())
                .callback(callback)
                .onComplete(done::countDown)
                .execute();

        assertTrue(done.await(10, TimeUnit.SECONDS));
        assertEquals(0, errors.get());
        assertEquals("via-factory", body.get());

        // 零参重载（@JvmOverloads）也能用：空实现回调
        assertNotNull(HttpCallback.create());
    }

    @Test(timeout = 30_000)
    public void javaCanUseResponseListenerAndSuccessPredicate() throws Exception {
        server.enqueue(new MockResponse().setResponseCode(404).setBody("{\"error\":\"missing\"}"));

        final CountDownLatch done = new CountDownLatch(1);
        final AtomicReference<HttpResponse> response = new AtomicReference<>();
        final AtomicReference<String> errorBody = new AtomicReference<>();
        final AtomicInteger failures = new AtomicInteger(0);

        ResponseListener onResponse = resp -> response.set(resp);
        FailureWithBodyListener onFailure = (code, error, body, context) -> {
            failures.incrementAndGet();
            errorBody.set(body);
        };
        SuccessPredicate only404 = code -> code == 404;

        http.get(server.url("/missing").toString())
                .onResponse(onResponse)
                .onFailure(onFailure)
                .successWhen(only404)
                .onComplete(done::countDown)
                .execute();

        assertTrue(done.await(10, TimeUnit.SECONDS));
        assertNotNull("onResponse 必须触发", response.get());
        assertEquals(404, response.get().getCode());
        assertTrue(response.get().isSuccessful());
        assertEquals("404 被 successWhen 判为成功，不应进 onFailure", 0, failures.get());
        assertNull(errorBody.get());
    }

    @Test(timeout = 30_000)
    public void javaCanReadErrorBodyOnFailure() throws Exception {
        server.enqueue(new MockResponse().setResponseCode(500).setBody("{\"error\":\"boom\"}"));

        final CountDownLatch done = new CountDownLatch(1);
        final AtomicReference<String> errorBody = new AtomicReference<>();

        http.get(server.url("/boom").toString())
                .onFailure((code, error, body, context) -> errorBody.set(body))
                .onComplete(done::countDown)
                .execute();

        assertTrue(done.await(10, TimeUnit.SECONDS));
        assertNotNull("错误体必须可读", errorBody.get());
        assertTrue(errorBody.get().contains("boom"));
    }

    // ------------------------------------------------------------ 编译契约

    /** H4-1：带 `CallbackContext` 的回调在 Java 侧可用，且能在回调内转发事件。 */
    @Test(timeout = 30_000)
    public void javaContextCallbacksCanForward() throws Exception {
        server.enqueue(new MockResponse().setResponseCode(200).setBody("raw"));

        final CountDownLatch done = new CountDownLatch(1);
        final AtomicInteger successes = new AtomicInteger(0);
        final AtomicInteger failures = new AtomicInteger(0);
        final AtomicReference<Integer> forwardedCode = new AtomicReference<>();

        http.get(server.url("/ctx").toString())
                .onSuccess((code, body, ctx) -> {
                    successes.incrementAndGet();
                    // D11：回调内转发只是入队，不会递归
                    ctx.failure(499, "converted");
                })
                .onFailure((code, error, ctx) -> {
                    failures.incrementAndGet();
                    forwardedCode.set(code);
                    ctx.complete();
                })
                .onComplete(done::countDown)
                .execute();

        assertTrue("上下文回调未在 10s 内完成", done.await(10, TimeUnit.SECONDS));
        assertEquals(1, successes.get());
        assertEquals("转发应恰好触发一次 onFailure", 1, failures.get());
        assertEquals(Integer.valueOf(499), forwardedCode.get());
    }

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
                .closeConnection()
                .stream()
                .onDataChunk((bytes, isLast) -> { })
                .onStart(() -> { })
                .onSuccess((c, b) -> { })
                .onSuccess((c, b, ctx) -> { })
                .onFailure((c, e) -> { })
                .onFailure((c, e, ctx) -> { })
                .onFailure((c, e, b, ctx) -> { })
                .onResponse(resp -> { })
                .strictSuccess()
                .successCodes(200, 204)
                .successWhen(code -> true)
                .onComplete(() -> { })
                .callback(HttpCallback.create());

        // J1：带参重载同样保留
        http.get("https://example.com/get").closeConnection(false).stream(false);

        // ---- GET → SSE
        http.get("https://example.com/get").asSse();

        // ---- POST
        http.post("https://example.com/post")
                .header("a", "b")
                .headers(map)
                .query("q", "1")
                .queries(map)
                .tag("tag")
                .closeConnection()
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
                .onSuccess((c, b, ctx) -> { })
                .onFailure((c, e) -> { })
                .onFailure((c, e, ctx) -> { })
                .onFailure((c, e, b, ctx) -> { })
                .onResponse(resp -> { })
                .strictSuccess()
                .successCodes(200, 204)
                .successWhen(code -> true)
                .onComplete(() -> { })
                .callback(HttpCallback.create());

        // ---- PUT
        http.put("https://example.com/put")
                .header("a", "b")
                .headers(map)
                .query("q", "1")
                .queries(map)
                .tag("tag")
                .closeConnection()
                .json("{}")
                .json(Collections.singletonMap("k", "v"))
                .field("k", "v")
                .fields(map)
                .onStart(() -> { })
                .onSuccess((c, b) -> { })
                .onSuccess((c, b, ctx) -> { })
                .onFailure((c, e) -> { })
                .onFailure((c, e, ctx) -> { })
                .onFailure((c, e, b, ctx) -> { })
                .onResponse(resp -> { })
                .strictSuccess()
                .successCodes(200, 204)
                .successWhen(code -> true)
                .onComplete(() -> { })
                .callback(HttpCallback.create());

        // ---- DELETE
        http.delete("https://example.com/delete")
                .header("a", "b")
                .headers(map)
                .query("q", "1")
                .queries(map)
                .tag("tag")
                .closeConnection()
                .json("{}")
                .json(Collections.singletonMap("k", "v"))
                .onStart(() -> { })
                .onSuccess((c, b) -> { })
                .onSuccess((c, b, ctx) -> { })
                .onFailure((c, e) -> { })
                .onFailure((c, e, ctx) -> { })
                .onFailure((c, e, b, ctx) -> { })
                .onResponse(resp -> { })
                .strictSuccess()
                .successCodes(200, 204)
                .successWhen(code -> true)
                .onComplete(() -> { })
                .callback(HttpCallback.create());

        // ---- DOWNLOAD
        http.download("https://example.com/file")
                .header("a", "b")
                .headers(map)
                .query("q", "1")
                .queries(map)
                .tag("tag")
                .closeConnection()
                .to(tmp)
                .to(tmp.getAbsolutePath())
                .resume()
                .multiThread(2)
                .progress(progress)
                .onProgress(progress)
                .speedLimit(1024L)
                .verifyMd5("d41d8cd98f00b204e9800998ecf8427e")
                .overwrite()
                .onStart(() -> { })
                .onSuccess((c, b) -> { })
                .onSuccess((c, b, ctx) -> { })
                .onFailure((c, e) -> { })
                .onFailure((c, e, ctx) -> { })
                .onFailure((c, e, b, ctx) -> { })
                .onResponse(resp -> { })
                .strictSuccess()
                .successCodes(200, 204)
                .successWhen(code -> true)
                .onComplete(() -> { })
                .callback(HttpCallback.create());

        // J1：带参重载 + 默认分片数
        http.download("https://example.com/file")
                .resume(false)
                .multiThread()
                .overwrite(false);

        // ---- SSE
        http.sse("https://example.com/sse")
                .header("a", "b")
                .headers(map)
                .query("q", "1")
                .queries(map)
                .tag("tag")
                .closeConnection()
                .onEvent(data -> { })
                .onClosed(() -> { })
                .reconnect()
                .onStart(() -> { })
                .onSuccess((c, b) -> { })
                .onSuccess((c, b, ctx) -> { })
                .onFailure((c, e) -> { })
                .onFailure((c, e, ctx) -> { })
                .onFailure((c, e, b, ctx) -> { })
                .onResponse(resp -> { })
                .strictSuccess()
                .successCodes(200, 204)
                .successWhen(code -> true)
                .onComplete(() -> { })
                .callback(HttpCallback.create());

        // J1：只改重试次数 / 全参重载
        http.sse("https://example.com/sse").reconnect(5);
        http.sse("https://example.com/sse").reconnect(3, 1000L);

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
                .reconnect()
                .close();

        // J1：全参重载
        http.webSocket("wss://example.com/socket").reconnect(3, 1000L).close(1000, "Normal closure");

        ByteString empty = ByteString.EMPTY;
        http.webSocket("wss://example.com/socket").send(empty);
        http.webSocket("wss://example.com/socket").isConnected();

        // ---- PATCH / HEAD / OPTIONS（H4-1：带上下文的回调同样可用）
        http.patch("https://example.com/patch")
                .header("a", "b")
                .json("{}")
                .field("k", "v")
                .onStart(() -> { })
                .onSuccess((c, b) -> { })
                .onSuccess((c, b, ctx) -> { })
                .onFailure((c, e) -> { })
                .onFailure((c, e, ctx) -> { })
                .onFailure((c, e, b, ctx) -> { })
                .onCancel(ctx -> { })
                .cancelAsFailure()
                .onComplete(() -> { });

        http.head("https://example.com/head")
                .header("a", "b")
                .query("q", "1")
                .tag("tag")
                .closeConnection()
                .onSuccess((c, b) -> { })
                .onSuccess((c, b, ctx) -> { })
                .onFailure((c, e) -> { })
                .onFailure((c, e, ctx) -> { })
                .onCancel(ctx -> { })
                .onComplete(() -> { });

        http.options("https://example.com/options")
                .header("a", "b")
                .query("q", "1")
                .tag("tag")
                .closeConnection()
                .onSuccess((c, b) -> { })
                .onSuccess((c, b, ctx) -> { })
                .onFailure((c, e) -> { })
                .onFailure((c, e, ctx) -> { })
                .onCancel(ctx -> { })
                .onComplete(() -> { });

        // ---- Java 门面的其它入口
        HttpClientJava.create();
        HttpClientJava.create((HttpClientConfig) builder -> builder.connectTimeout(3));

        // ---- H2-2 客户端级配置（J6：签名一断就编译失败）
        HttpClientJava configured = HttpClientJava.builder()
                .connectTimeout(5)
                .readTimeout(5)
                .writeTimeout(5)
                .cookieJar(new MemoryCookieJar())
                .authenticator((route, response) -> null)
                .callTimeout(30)
                .pingInterval(15)
                .addNetworkInterceptor(chain -> chain.proceed(chain.request()))
                .dispatcher(new Dispatcher())
                .maxRequests(32)
                .maxRequestsPerHost(4)
                .baseUrl("https://example.com")
                .defaultHeader("X-App", "demo")
                .defaultHeaders(map)
                .build();
        configured.shutdown();
    }

    @Test(timeout = 30_000)
    public void javaDownloadTaskWorks() throws Exception {
        server.enqueue(new MockResponse().setResponseCode(200).setBody("java-download"));

        File target = new File("build/tmp/http-java-download-" + System.nanoTime() + ".bin");
        target.deleteOnExit();

        DownloadProgressListener progress = (downloaded, total, done) -> { };
        DownloadTaskJava task = http.downloadTask(server.url("/java-download").toString(), target)
                .progress(progress);

        assertTrue("Java 下载任务应成功", task.execute());
        assertEquals(DownloadState.COMPLETED, task.getState());
        assertEquals("java-download", new String(java.nio.file.Files.readAllBytes(target.toPath()), "UTF-8"));
        task.shutdown();
    }

    /** H3-5：流式模块 Java 门面编译契约（只构建，不启动网络）。 */
    @Test
    public void streamApiSurfaceCompiles() {
        File tmp = new File("build/tmp/http-java-stream.bin");

        DownloadTaskJava download = http.downloadTask("https://example.com/file", tmp)
                .threadCount(2)
                .resume()
                .resume(false)
                .overwrite()
                .overwrite(false)
                .speedLimit(1024L)
                .expectedFileSize(100L)
                .expectedMd5("d41d8cd98f00b204e9800998ecf8427e")
                .progress((downloaded, total, done) -> { })
                .onStateChange((oldState, newState) -> { })
                .onFinished((state, error) -> { });
        DownloadState downloadState = download.getState();
        Throwable downloadError = download.getLastError();
        download.cancel();
        download.shutdown();

        SseClientJava sse = http.sseClient("https://example.com/sse")
                .maxRetries(3)
                .retryInterval(100L)
                .maxRetryInterval(1000L)
                .heartbeatTimeout(500L)
                .lastEventId("42")
                .onEvent(event -> { })
                .onStateChange((oldState, newState) -> { })
                .onError((error, attempt) -> { })
                .onClosed(() -> { });
        SseState sseState = sse.getState();
        String lastEventId = sse.getLastEventIdValue();
        sse.cancel();
        sse.close();

        WebSocketSessionJava ws = http.webSocketSession("wss://example.com/socket")
                .header("a", "b")
                .maxRetries(3)
                .retryInterval(100L)
                .maxRetryInterval(1000L)
                .pingInterval(5000L)
                .queueCapacity(16)
                .onOpen(webSocket -> { })
                .onMessage(text -> { })
                .onMessageBytes(bytes -> { })
                .onClosing((code, reason) -> { })
                .onClosed((code, reason) -> { })
                .onFailure((error, response) -> { })
                .onStateChange((oldState, newState) -> { });
        WsState wsState = ws.getState();
        ws.send("hello");
        ws.send(ByteString.EMPTY);
        ws.cancel();
        ws.shutdown();

        assertNotNull(downloadState);
        assertNotNull(sseState);
        assertNotNull(wsState);
    }
}
