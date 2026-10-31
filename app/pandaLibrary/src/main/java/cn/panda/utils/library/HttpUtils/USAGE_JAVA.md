# HttpUtils Java 使用文档

基于 OkHttp 4.x 的 HTTP 客户端库 — Java 调用指南。

所有 Java API 由 `cn.panda.utils.library.HttpUtils.java` 包下的 `*Java` 类提供。

---

## 目录

- [1. 依赖与导入](#1-依赖与导入)
- [2. 创建 HttpClientJava](#2-创建-httpclientjava)
  - [2.1 默认配置](#21-默认配置)
  - [2.2 Builder 配置](#22-builder-配置)
  - [2.3 HttpClientConfig Lambda 配置](#23-httpclientconfig-lambda-配置)
  - [2.4 HttpClientJava.Builder 方法详解](#24-httpclientjavabuilder-方法详解)
  - [2.5 SSL/TLS 配置](#25-ssltls-配置)
  - [2.6 缓存配置](#26-缓存配置)
  - [2.7 代理配置](#27-代理配置)
  - [2.8 拦截器配置](#28-拦截器配置)
  - [2.9 关闭客户端](#29-关闭客户端)
- [3. 请求通用功能](#3-请求通用功能)
  - [3.1 请求头](#31-请求头)
  - [3.2 查询参数](#32-查询参数)
  - [3.3 Tag 标签](#33-tag-标签)
  - [3.4 回调监听器](#34-回调监听器)
  - [3.5 请求取消](#35-请求取消)
  - [3.6 Java 请求通用方法详解](#36-java-请求通用方法详解)
- [4. GET 请求 (GetRequestJava)](#4-get-请求-getrequestjava)
  - [4.1 基本 GET](#41-基本-get)
  - [4.2 流式响应](#42-流式响应)
  - [4.3 转换为 SSE](#43-转换为-sse)
  - [4.4 完整示例](#44-完整示例)
- [5. POST 请求 (PostRequestJava)](#5-post-请求-postrequestjava)
  - [5.1 表单提交](#51-表单提交)
  - [5.2 JSON 提交](#52-json-提交)
  - [5.3 文件上传](#53-文件上传)
  - [5.4 字节数组上传](#54-字节数组上传)
  - [5.5 自定义 MultipartBody](#55-自定义-multipartbody)
  - [5.6 上传进度监听](#56-上传进度监听)
  - [5.7 完整示例](#57-完整示例)
  - [5.8 PostRequestJava 方法详解](#58-postrequestjava-方法详解)
- [6. PUT 请求 (PutRequestJava)](#6-put-请求-putrequestjava)
  - [6.1 JSON 请求体](#61-json-请求体)
  - [6.2 表单请求体](#62-表单请求体)
  - [6.3 完整示例](#63-完整示例)
- [7. DELETE 请求 (DeleteRequestJava)](#7-delete-请求-deleterequestjava)
  - [7.1 无请求体](#71-无请求体)
  - [7.2 带 JSON 请求体](#72-带-json-请求体)
- [8. 文件下载 (DownloadRequestJava)](#8-文件下载-downloadrequestjava)
  - [8.1 基本下载](#81-基本下载)
  - [8.2 断点续传](#82-断点续传)
  - [8.3 多线程下载](#83-多线程下载)
  - [8.4 速度限制](#84-速度限制)
  - [8.5 MD5 校验](#85-md5-校验)
  - [8.6 覆盖策略](#86-覆盖策略)
  - [8.7 完整示例](#87-完整示例)
  - [8.8 DownloadRequestJava 方法详解](#88-downloadrequestjava-方法详解)
- [9. SSE (SseRequestJava)](#9-sse-sserequestjava)
  - [9.1 基本使用](#91-基本使用)
  - [9.2 自动重连](#92-自动重连)
  - [9.3 从 GET 转换](#93-从-get-转换)
- [10. WebSocket (WebSocketRequestJava)](#10-websocket-websocketrequestjava)
  - [10.1 基本连接](#101-基本连接)
  - [10.2 发送消息](#102-发送消息)
  - [10.3 自动重连](#103-自动重连)
  - [10.4 关闭连接](#104-关闭连接)
  - [10.5 完整示例](#105-完整示例)
  - [10.6 WebSocketRequestJava 方法详解](#106-websocketrequestjava-方法详解)
- [11. Java 监听器接口](#11-java-监听器接口)
  - [11.1 HTTP 回调监听器](#111-http-回调监听器)
    - [StartListener](#startlistener)
    - [SuccessListener](#successlistener)
    - [SuccessWithContextListener](#successwithcontextlistener)
    - [FailureListener](#failurelistener)
    - [FailureWithContextListener](#failurewithcontextlistener)
    - [CompleteListener](#completelistener)
    - [CancelListener](#cancellistener)
    - [DataChunkListener](#datachunklistener)
    - [HttpCallback](#httpcallback)
    - [CallbackContext](#callbackcontext)
  - [11.2 进度监听器](#112-进度监听器)
    - [ProgressListener](#progresslistener)
  - [11.3 SSE 监听器](#113-sse-监听器)
    - [SseEventListener](#sseeventlistener)
    - [ClosedListener](#closedlistener)
  - [11.4 WebSocket 监听器](#114-websocket-监听器)
    - [WebSocketOpenListener](#websocketopenlistener)
    - [WebSocketMessageListener](#websocketmessagelistener)
    - [WebSocketMessageBytesListener](#websocketmessagebyteslistener)
    - [WebSocketClosingListener](#websocketclosinglistener)
    - [WebSocketClosedListener](#websocketclosedlistener)
    - [WebSocketFailureListener](#websocketfailurelistener)
- [12. 独立下载任务 (DownloadTaskJava)](#12-独立下载任务-downloadtaskjava)
  - [12.1 快速开始](#121-快速开始)
  - [12.2 配置与状态](#122-配置与状态)
- [13. SSE 客户端 (SseClientJava)](#13-sse-客户端-sseclientjava)
  - [13.1 事件与连接](#131-事件与连接)
  - [13.2 配置](#132-配置)
- [14. WebSocket 会话 (WebSocketSessionJava)](#14-websocket-会话-websocketsessionjava)
  - [14.1 连接与收发](#141-连接与收发)
  - [14.2 配置与状态](#142-配置与状态)
- [15. 上传进度](#15-上传进度)

---

## 1. 依赖与导入

```java
import cn.panda.utils.library.HttpUtils.java.*;
import cn.panda.utils.library.HttpUtils.response.*;
import cn.panda.utils.library.HttpUtils.utils.HttpUtils;
import cn.panda.utils.library.HttpUtils.interceptor.LogCat;

import okhttp3.MediaType;
import okhttp3.MultipartBody;
import okhttp3.RequestBody;
import okhttp3.Response;
import okio.ByteString;
```

---

## 2. 创建 HttpClientJava

### 2.1 默认配置

```java
HttpClientJava client = HttpClientJava.create();
```

### 2.2 Builder 配置

```java
HttpClientJava client = HttpClientJava.builder()
    .connectTimeout(30)
    .readTimeout(30)
    .writeTimeout(60)
    .followRedirects(true)
    .retryOnConnectionFailure(true)
    .keepAliveDuration(10)
    .maxIdleConnections(20)
    .build();
```

### 2.3 HttpClientConfig Lambda 配置

```java
HttpClientJava client = HttpClientJava.create(config -> {
    config.apply(HttpClient.create(builder -> {
        builder.connectTimeout(30);
        builder.readTimeout(60);
        builder.trustAllCertificates();
    }).let(client -> { return client; }) /* 此写法不直观，推荐直接用 builder */);
});

// 推荐：Kotlin 中定义配置函数供 Java 调用
// 或者直接在 Java 中用 Builder:
HttpClientJava client = HttpClientJava.builder()
    .connectTimeout(30)
    .build();
```

### 2.4 HttpClientJava.Builder 方法详解

以下为 `HttpClientJava.Builder` 的全部方法（与 `HttpClient.Builder` 一一对应），所有方法返回 `Builder` 自身。

#### 超时

**`Builder connectTimeout(long seconds)`** — 设置连接超时（秒），默认 10，0 为无限

**`Builder readTimeout(long seconds)`** — 设置读取超时（秒），默认 10，0 为无限

**`Builder writeTimeout(long seconds)`** — 设置写入超时（秒），默认 10，0 为无限

#### 连接池

**`Builder keepAliveDuration(long seconds)`** — 设置空闲连接存活时间（分钟），默认 5

**`Builder maxIdleConnections(int count)`** — 设置最大空闲连接数，默认 5

#### 请求行为

**`Builder followRedirects(boolean enabled)`** — 是否自动跟随重定向，默认 true

**`Builder retryOnConnectionFailure(boolean enabled)`** — 连接失败是否重试，默认 true

#### 拦截器

**`Builder addInterceptor(Interceptor interceptor)`** — 添加 OkHttp 拦截器，可多次调用

#### SSL/TLS

**`Builder sslSocketFactory(SSLSocketFactory factory, X509TrustManager trustManager)`** — 自定义 SSLSocketFactory

**`Builder hostnameVerifier(HostnameVerifier verifier)`** — 自定义主机名验证器

**`Builder connectionSpecs(List<ConnectionSpec> specs)`** — 设置 TLS 版本和密码套件

**`Builder certificatePinner(CertificatePinner pinner)`** — 设置证书锁定

**`Builder trustAllCertificates()`** — 信任所有证书。**仅限开发调试 / 自签名测试服务器**；禁止在 release 构建中启用（会让 HTTPS 失去意义），建议用 `BuildConfig.DEBUG` 包裹。

#### 缓存

**`Builder cache(Cache cache)`** — 通过 Cache 对象设置缓存

**`Builder cache(File cacheDir, long maxSize)`** — 通过目录和大小设置缓存

**`Builder noCache()`** — 禁用缓存

#### 代理

**`Builder proxy(Proxy proxy)`** — 设置代理服务器

**`Builder proxyAuthenticator(Authenticator authenticator)`** — 设置代理认证器

#### 事件监听

**`Builder eventListener(EventListener listener)`** — 设置请求生命周期事件监听器

#### 构建

**`HttpClientJava build()`** — 应用所有配置，构建客户端实例

#### 参数说明

| 参数 | 类型 | 说明 |
|------|------|------|
| `seconds` | `long` | 超时时间，单位秒。0 为无限等待 |
| `count` | `int` | 连接数或重试次数 |
| `enabled` | `boolean` | 开关 |
| `interceptor` | `okhttp3.Interceptor` | OkHttp 拦截器 |
| `factory` | `javax.net.ssl.SSLSocketFactory` | SSL 套接字工厂 |
| `trustManager` | `javax.net.ssl.X509TrustManager` | 信任管理器 |
| `verifier` | `javax.net.ssl.HostnameVerifier` | 主机名验证器 |
| `specs` | `List<ConnectionSpec>` | TLS 连接规格 |
| `pinner` | `okhttp3.CertificatePinner` | 证书锁定器 |
| `cache` | `okhttp3.Cache` | 响应缓存 |
| `cacheDir` | `java.io.File` | 缓存目录 |
| `maxSize` | `long` | 最大缓存字节数 |
| `proxy` | `java.net.Proxy` | 代理 |
| `authenticator` | `okhttp3.Authenticator` | 认证器 |
| `listener` | `okhttp3.EventListener` | 事件监听器 |

### 2.5 SSL/TLS 配置

```java
HttpClientJava client = HttpClientJava.builder()
    // 信任所有证书（自签名证书调试）
    .trustAllCertificates()

    // 自定义 SSLSocketFactory
    .sslSocketFactory(mySslSocketFactory, myTrustManager)

    // 自定义主机名验证
    .hostnameVerifier((hostname, session) -> hostname.equals("api.example.com"))

    // 指定 TLS 版本
    .connectionSpecs(Arrays.asList(
        ConnectionSpec.MODERN_TLS,
        ConnectionSpec.CLEARTEXT
    ))

    // 证书锁定
    .certificatePinner(new CertificatePinner.Builder()
        .add("example.com", "sha256/AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA=")
        .build())
    .build();
```

### 2.6 缓存配置

```java
// 方式一：指定目录和大小
HttpClientJava client = HttpClientJava.builder()
    .cache(new File(getCacheDir(), "http_cache"), 50 * 1024 * 1024)
    .build();

// 方式二：直接传入 Cache 对象
HttpClientJava client = HttpClientJava.builder()
    .cache(new Cache(new File(getCacheDir(), "http_cache"), 50 * 1024 * 1024))
    .build();

// 禁用缓存
HttpClientJava client = HttpClientJava.builder()
    .noCache()
    .build();
```

### 2.7 代理配置

```java
// HTTP 代理
HttpClientJava client = HttpClientJava.builder()
    .proxy(new Proxy(Proxy.Type.HTTP,
        new InetSocketAddress("proxy.example.com", 8080)))
    .build();

// 代理认证
HttpClientJava client = HttpClientJava.builder()
    .proxyAuthenticator((route, response) ->
        response.request().newBuilder()
            .header("Proxy-Authorization",
                Credentials.basic("user", "password"))
            .build())
    .build();
```

### 2.8 拦截器配置

```java
// 应用拦截器
Interceptor myInterceptor = chain -> {
    Request request = chain.request().newBuilder()
        .addHeader("X-App-Version", "1.0")
        .build();
    return chain.proceed(request);
};

// 日志拦截器（详见 LogCat 文档）
LogCat logCat = LogCat.builder()
    .logLevel(LogCat.LogLevel.DEBUG)
    .formatJson(true)
    .build();
Interceptor logInterceptor = logCat.getInterceptor(LogCat.InterceptorType.DETAILED);

HttpClientJava client = HttpClientJava.builder()
    .addInterceptor(myInterceptor)
    .addInterceptor(logInterceptor)
    .build();
```

### 2.9 关闭客户端

```java
// 优雅关闭
client.shutdown(true);

// 立即关闭
client.shutdown(false);
```

---

## 3. 请求通用功能

以下方法适用于 `GetRequestJava`、`PostRequestJava`、`PutRequestJava`、`DeleteRequestJava`、`DownloadRequestJava`、`SseRequestJava`。

### 3.1 请求头

```java
// 单个请求头
GetRequestJava req = client.get(url)
    .header("Authorization", "Bearer token123");

// 批量请求头
Map<String, String> headers = new HashMap<>();
headers.put("Authorization", "Bearer token123");
headers.put("Accept-Language", "zh-CN");
client.get(url).headers(headers);
```

### 3.2 查询参数

```java
client.get(url).query("page", "1").query("limit", "20");

// 批量参数
Map<String, String> params = new HashMap<>();
params.put("page", "1");
params.put("sort", "name");
client.get(url).queries(params);
```

### 3.3 Tag 标签

```java
client.get(url).tag("user_api");
client.get(url).tag(MyActivity.class);
```

### 3.4 回调监听器

所有 Java 请求类型都提供以下监听器：

```java
client.get("https://api.example.com/users")
    .onStart(() -> showLoading())
    .onSuccess((code, body) -> {
        System.out.println("成功: " + code);
        handleResponse(body);
    })
    .onFailure((code, error) -> {
        System.out.println("失败: " + error);
        showError(error);
    })
    .onComplete(() -> hideLoading())
    .execute();
```

需要 `CallbackContext`（在回调内转发 / 取消）时，用三参重载：

```java
client.get(url)
    .onSuccess((code, body, context) -> {
        if (body == null || body.isEmpty()) {
            context.failure(-2, "empty body");   // 排队触发 onFailure，不会递归
        }
    })
    .onFailure((code, error, context) -> {
        if (code == 401) context.success(200, "{}"); // 也允许反向
    })
    .onComplete(() -> hideLoading())
    .execute();
```

> 2 参、3 参、4 参（`FailureWithBodyListener`）按参数个数区分，不会歧义。

### 3.5 请求取消

默认取消只触发 `onCancel`，不进入 `onFailure`：

```java
GetRequestJava request = client.get("https://api.example.com/slow")
    .onCancel(context -> System.out.println("请求已取消"))
    .onComplete(() -> System.out.println("结束"));

request.execute();

// 取消请求（支持 Get/Post/Put/Delete/Download/Sse/WebSocket）
request.cancel();
```

需要「取消也当失败」时：

```java
client.get(url)
    .cancelAsFailure()
    .onCancel(context -> { })
    .onFailure((code, error) -> System.out.println("取消：" + error))
    .execute();
```

### 3.6 Java 请求通用方法详解

所有 Java 请求类（`GetRequestJava`、`PostRequestJava`、`PutRequestJava`、`DeleteRequestJava`、`DownloadRequestJava`、`SseRequestJava`）都提供以下方法。

#### 请求头

**`GetRequestJava header(String name, String value)`** — 添加单个请求头。返回自身用于链式调用。示例：`.header("Authorization", "Bearer xxx")`

**`GetRequestJava headers(Map<String, String> headers)`** — 批量添加请求头。返回自身。

#### 查询参数

**`GetRequestJava query(String name, String value)`** — 添加单个 URL 查询参数。返回自身。执行时自动拼接到 URL。

**`GetRequestJava queries(Map<String, String> params)`** — 批量添加查询参数。返回自身。

#### 标签

**`GetRequestJava tag(Object tag)`** — 设置请求标签，随请求带到 OkHttp `Call`，用于拦截器识别。参数可以是 `String` 或 `Class<?>`。

#### 回调监听（全部返回自身用于链式调用）

**`GetRequestJava onStart(StartListener listener)`** — 请求开始前触发。`StartListener` 为 `() -> void`。

**`GetRequestJava onSuccess(SuccessListener listener)`** — 请求成功（默认 `200..299`，可用 `successCodes` / `successWhen` / `strictSuccess` 调整）时触发。`SuccessListener` 为 `(int code, String body) -> void`。

**`GetRequestJava onFailure(FailureListener listener)`** — 请求失败时触发。`FailureListener` 为 `(int code, String error) -> void`。

**`GetRequestJava onComplete(CompleteListener listener)`** — 请求完成（无论成功/失败）时触发。`CompleteListener` 为 `() -> void`。

**`GetRequestJava callback(HttpCallback callback)`** — 使用 `HttpCallback` 统一处理成功/失败。

#### 执行与取消

**`void execute()`** — 执行 HTTP 请求（异步，结果通过回调通知）。

**`void cancel()`** — 取消正在执行的请求，触发 `onCancel`（默认不进入 `onFailure`；可用 `cancelAsFailure()` 改语义）。

---

## 4. GET 请求 (GetRequestJava)

### 4.1 基本 GET

```java
client.get("https://api.example.com/users")
    .header("Authorization", "Bearer xxx")
    .query("page", "1")
    .query("limit", "20")
    .onSuccess((code, body) -> {
        System.out.println("状态码: " + code);
        System.out.println("响应: " + body);
    })
    .onFailure((code, error) -> {
        System.err.println("错误: " + error);
    })
    .execute();
```

### 4.2 流式响应

大文件场景下使用流式读取避免 OOM：

```java
client.get("https://example.com/large-file.zip")
    .stream(true)
    .onDataChunk((bytes, isLast) -> {
        // bytes: byte[] — 当前数据块（约 8KB）
        // isLast: boolean — 是否最后一帧
        try {
            fileOutputStream.write(bytes);
            if (isLast) {
                fileOutputStream.close();
                System.out.println("下载完成");
            }
        } catch (IOException e) {
            e.printStackTrace();
        }
    })
    .onSuccess((code, body) -> {
        // 流式模式下 body 为空字符串
        System.out.println("状态码: " + code);
    })
    .onFailure((code, error) -> {
        System.err.println("下载失败: " + error);
    })
    .execute();
```

### 4.3 转换为 SSE

```java
// 通过 GET 请求的 asSse() 获取 SseRequestJava
SseRequestJava sse = client.get("https://api.example.com/events")
    .asSse();

sse.onEvent(data -> System.out.println("SSE: " + data))
    .onClosed(() -> System.out.println("连接关闭"))
    .execute();
```

### 4.4 完整示例

```java
public void fetchUsers(int page, String token) {
    client.get("https://api.example.com/users")
        .header("Authorization", "Bearer " + token)
        .query("page", String.valueOf(page))
        .query("limit", "50")
        .tag("fetch_users")
        .onStart(() -> showLoading())
        .onSuccess((code, body) -> {
            // 解析 JSON
            try {
                JSONArray users = new JSONArray(body);
                updateUserList(users);
            } catch (JSONException e) {
                showError("数据解析失败");
            }
        })
        .onFailure((code, error) -> {
            switch (code) {
                case 401: navigateToLogin(); break;
                case 403: showPermissionDenied(); break;
                case 404: showEmptyState(); break;
                default: showError("请求失败: " + error);
            }
        })
        .onComplete(() -> hideLoading())
        .execute();
}
```

---

## 5. POST 请求 (PostRequestJava)

### 5.1 表单提交

```java
client.post("https://api.example.com/login")
    .field("username", "admin")
    .field("password", "123456")
    .field("remember", "true")
    .onSuccess((code, body) -> System.out.println("登录成功"))
    .execute();

// 批量字段
Map<String, String> fields = new HashMap<>();
fields.put("username", "alice");
fields.put("email", "alice@example.com");
client.post("https://api.example.com/register")
    .fields(fields)
    .execute();
```

### 5.2 JSON 提交

```java
// 原始 JSON 字符串
client.post("https://api.example.com/data")
    .json("{\"name\": \"Alice\", \"age\": 30}")
    .execute();

// Map 自动转 JSON
Map<String, Object> data = new HashMap<>();
data.put("name", "Alice");
data.put("age", 30);
data.put("active", true);
client.post("https://api.example.com/data")
    .json(data)
    .execute();

// 自定义 Java 对象（通过反射读取字段）
public class CreateUserRequest {
    public String name;
    public String email;
    public String role;
}

CreateUserRequest req = new CreateUserRequest();
req.name = "Alice";
req.email = "alice@example.com";

client.post("https://api.example.com/users")
    .json(req)
    .execute();
```

### 5.3 文件上传

```java
// 单文件（上传文件名 = 本地文件名）
client.post("https://api.example.com/upload")
    .field("description", "My photo")
    .file("image", new File("/DCIM/photo.jpg"), null) // null = 自动 MIME
    .execute();

// 指定 MIME 类型
client.post("https://api.example.com/upload")
    .file("image", new File("/path/photo.jpg"),
        MediaType.parse("image/jpeg"))
    .execute();

// 指定上传文件名（不同于本地文件名）
client.post("https://api.example.com/upload")
    .file("avatar", "profile_pic.jpg",
        new File("/tmp/cached_avatar"), null)
    .execute();

// 指定文件名 + MIME 类型
client.post("https://api.example.com/upload")
    .file("document", "report.pdf",
        new File("/tmp/report_v2.pdf"),
        MediaType.parse("application/pdf"))
    .execute();

// 多文件上传
client.post("https://api.example.com/upload")
    .file("file1", new File("/path/a.txt"), null)
    .file("file2", new File("/path/b.png"),
        MediaType.parse("image/png"))
    .field("note", "Batch upload")
    .execute();

// 带进度监听的单文件上传
client.post("https://api.example.com/upload")
    .file("video", new File("/path/video.mp4"),
        new ProgressListener() {
            @Override
            public void onProgress(long current, long total, boolean done) {
                int percent = total > 0 ? (int)(current * 100 / total) : 0;
                updateProgress(percent);
            }
        })
    .execute();
```

新提供的两个重载签名：

```java
// 不指定文件名（使用 file.getName()）
PostRequestJava file(String name, File file, MediaType mediaType)
PostRequestJava file(String name, File file, ProgressListener listener)

// 指定上传文件名
PostRequestJava file(String name, String filename, File file, MediaType mediaType)
PostRequestJava file(String name, String filename, File file, ProgressListener listener)
```

### 5.4 字节数组上传

```java
client.post("https://api.example.com/upload")
    .bytes("file", "data.bin", new byte[]{0x00, 0x01, 0x02})
    .execute();
```

### 5.5 自定义 MultipartBody

```java
RequestBody fileBody = RequestBody.create(
    MediaType.parse("image/jpeg"),
    new File("/path/photo.jpg")
);

MultipartBody multipartBody = new MultipartBody.Builder()
    .setType(MultipartBody.FORM)
    .addFormDataPart("name", "test")
    .addFormDataPart("file", "photo.jpg", fileBody)
    .build();

client.post("https://api.example.com/upload")
    .multipart(multipartBody)
    .execute();
```

### 5.6 上传进度监听

```java
// 全局进度监听
client.post("https://api.example.com/upload")
    .file("file1", new File("/path/a.txt"), null)
    .file("file2", new File("/path/b.png"),
        MediaType.parse("image/png"))
    .uploadProgress(new ProgressListener() {
        @Override
        public void onProgress(long current, long total, boolean done) {
            int percent = total > 0 ? (int)(current * 100 / total) : 0;
            runOnUiThread(() -> progressBar.setProgress(percent));
        }

        @Override
        public void onSpeed(long bytesPerSecond) {
            String speed = HttpUtils.INSTANCE.formatFileSize(bytesPerSecond);
            runOnUiThread(() -> textSpeed.setText(speed + "/s"));
        }

        @Override
        public void onRemainingTime(long remainingSeconds) {
            runOnUiThread(() -> textEta.setText("剩余 " + remainingSeconds + " 秒"));
        }
    })
    .execute();
```

### 5.7 完整示例

```java
public void createArticle(String title, String content,
                          List<String> tags, File imageFile) {
    PostRequestJava request = client
        .post("https://api.example.com/articles")
        .header("Authorization", "Bearer " + token)
        .tag("create_article")
        .onStart(() -> showLoading("发布中..."))
        .onSuccess((code, body) -> {
            try {
                JSONObject resp = new JSONObject(body);
                int id = resp.getInt("id");
                showSuccess("文章已发布，ID: " + id);
            } catch (JSONException e) {
                showError("响应解析失败");
            }
        })
        .onFailure((code, error) -> {
            switch (code) {
                case 401: redirectLogin(); break;
                case 422: showValidationError(error); break;
                default: showError("发布失败: " + error);
            }
        })
        .onComplete(() -> hideLoading());

    if (imageFile != null) {
        request.field("title", title)
            .field("content", content)
            .file("image", imageFile,
                MediaType.parse("image/jpeg"));
    } else {
        Map<String, Object> json = new HashMap<>();
        json.put("title", title);
        json.put("content", content);
        json.put("tags", tags);
        request.json(json);
    }

    request.execute();
}
```

### 5.8 PostRequestJava 方法详解

`PostRequestJava` 继承所有通用方法（`header`、`query`、`onSuccess` 等），以下是 POST 专用方法。

#### 表单

**`PostRequestJava field(String name, String value)`** — 添加表单字段。可多次调用。返回自身。

**`PostRequestJava fields(Map<String, String> fields)`** — 批量添加表单字段。返回自身。

#### JSON

**`PostRequestJava json(String json)`** — 设置 JSON 请求体（字符串形式）。自动清除之前的 multipart 设置。返回自身。

**`PostRequestJava json(Object body)`** — 设置 JSON 请求体（对象形式）。支持 `String`、`Map`、普通 Java 对象（反射读取字段）。返回自身。

#### 文件上传

**`PostRequestJava file(String name, File file, MediaType mediaType)`** — 添加上传文件（上传文件名 = `file.getName()`）。`mediaType` 可为 `null`。返回自身。

**`PostRequestJava file(String name, File file, ProgressListener listener)`** — 添加上传文件并监听该文件进度。返回自身。

**`PostRequestJava file(String name, String filename, File file, MediaType mediaType)`** — 添加上传文件并**指定上传文件名**（可不同于本地文件名）。返回自身。

**`PostRequestJava file(String name, String filename, File file, ProgressListener listener)`** — 指定上传文件名 + 进度监听。返回自身。

#### 字节数组

**`PostRequestJava bytes(String name, String filename, byte[] bytes)`** — 上传字节数组。返回自身。

#### MultipartBody

**`PostRequestJava multipart(MultipartBody body)`** — 直接设置自定义 `MultipartBody`。优先级最高。返回自身。

#### 全局进度

**`PostRequestJava uploadProgress(ProgressListener listener)`** — 设置全局上传进度监听。返回自身。

#### 请求体优先级

自定义 `MultipartBody` > `file()` 列表 > `json()` > `field()`

---

## 6. PUT 请求 (PutRequestJava)

### 6.1 JSON 请求体

```java
// 原始 JSON
client.put("https://api.example.com/users/1")
    .json("{\"name\": \"Bob\", \"email\": \"bob@example.com\"}")
    .execute();

// Map 自动转 JSON
Map<String, String> data = new HashMap<>();
data.put("name", "Bob");
data.put("email", "bob@example.com");
client.put("https://api.example.com/users/1")
    .json(data)
    .execute();
```

### 6.2 表单请求体

```java
client.put("https://api.example.com/users/1")
    .field("name", "Bob")
    .field("email", "bob@example.com")
    .execute();
```

### 6.3 完整示例

```java
public void updateProfile(int userId, String name, String bio) {
    Map<String, String> data = new HashMap<>();
    data.put("name", name);
    data.put("bio", bio);

    client.put("https://api.example.com/users/" + userId)
        .header("Authorization", "Bearer " + token)
        .json(data)
        .onSuccess((code, body) ->
            showSnackbar("个人信息更新成功"))
        .onFailure((code, error) -> {
            if (code == 404) showError("用户不存在");
            else if (code == 409) showError("数据冲突，请刷新后重试");
            else showError("更新失败: " + error);
        })
        .execute();
}
```

---

## 7. DELETE 请求 (DeleteRequestJava)

### 7.1 无请求体

```java
client.delete("https://api.example.com/users/1")
    .header("Authorization", "Bearer " + token)
    .execute();
```

### 7.2 带 JSON 请求体

```java
client.delete("https://api.example.com/users/1")
    .json("{\"reason\": \"User requested deletion\", \"confirmed\": true}")
    .execute();

// 使用 Map
Map<String, Object> body = new HashMap<>();
body.put("reason", "inactive");
body.put("confirmed", true);
client.delete("https://api.example.com/users/1")
    .json(body)
    .execute();
```

---

## 8. 文件下载 (DownloadRequestJava)

### 8.1 基本下载

```java
client.download("https://example.com/file.zip")
    .to(new File(getExternalFilesDir(null), "downloads/file.zip"))
    .onStart(() -> showDownloadNotification())
    .progress(new ProgressListener() {
        @Override
        public void onProgress(long current, long total, boolean done) {
            int percent = total > 0 ? (int) (current * 100 / total) : 0;
            updateNotificationProgress(percent);

            if (done) {
                showNotification("下载完成");
            }
        }

        @Override
        public void onSpeed(long bytesPerSecond) {
            String speed = HttpUtils.INSTANCE.formatFileSize(bytesPerSecond);
            updateNotificationText(speed + "/s");
        }

        @Override
        public void onRemainingTime(long seconds) {
            updateNotificationEta("剩余 " + seconds + " 秒");
        }
    })
    .onSuccess((code, body) -> {
        System.out.println("下载成功");
    })
    .execute();
```

### 8.2 断点续传

```java
// 需要服务端支持 Range 请求头
client.download("https://example.com/large.zip")
    .to(new File("/downloads/large.zip"))
    .resume(true)
    .execute();
```

### 8.3 多线程下载

```java
// 4 线程下载
client.download("https://example.com/large.zip")
    .to(new File("/downloads/large.zip"))
    .multiThread(4)
    .execute();

// 使用所有可用核心
client.download("https://example.com/large.zip")
    .to(new File("/downloads/large.zip"))
    .multiThread(Runtime.getRuntime().availableProcessors())
    .execute();
```

### 8.4 速度限制

```java
// 限制 1 MB/s
client.download("https://example.com/file.zip")
    .to(new File("/downloads/file.zip"))
    .speedLimit(1024 * 1024)
    .execute();
```

### 8.5 MD5 校验

```java
client.download("https://example.com/file.zip")
    .to(new File("/downloads/file.zip"))
    .verifyMd5("a1b2c3d4e5f6a7b8c9d0e1f2a3b4c5d6")
    .onSuccess((code, body) ->
        System.out.println("下载完成，MD5 校验通过"))
    .onFailure((code, error) -> {
        if (error.contains("MD5 mismatch")) {
            showError("文件校验失败，请重新下载");
        }
    })
    .execute();
```

### 8.6 覆盖策略

```java
// 覆盖已存在文件（默认 true）
client.download("https://example.com/file.zip")
    .to(new File("/downloads/file.zip"))
    .overwrite(true)
    .execute();

// 文件存在时跳过
client.download("https://example.com/file.zip")
    .to(new File("/downloads/file.zip"))
    .overwrite(false)
    .execute();
```

### 8.7 完整示例

```java
public void downloadVideo(String url, String fileName) {
    File targetFile = new File(
        getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS),
        fileName);

    client.download(url)
        .to(targetFile)
        .resume(true)
        .multiThread(4)
        .speedLimit(5 * 1024 * 1024) // 5 MB/s
        .overwrite(false)
        .onStart(() -> {
            downloadId = showForegroundNotification("准备下载...");
        })
        .progress(new ProgressListener() {
            @Override
            public void onProgress(long current, long total, boolean done) {
                int percent = total > 0
                    ? (int) (current * 100 / total) : 0;
                updateNotificationProgress(downloadId, percent);

                if (done) {
                    cancelNotification(downloadId);
                    showToast("下载完成");
                }
            }

            @Override
            public void onSpeed(long bps) {
                String speed = HttpUtils.INSTANCE.formatFileSize(bps);
                updateNotificationText(downloadId, speed + "/s");
            }

            @Override
            public void onRemainingTime(long seconds) {
                long min = seconds / 60;
                long sec = seconds % 60;
                updateNotificationEta(downloadId,
                    "剩余 " + min + "分" + sec + "秒");
            }
        })
        .onSuccess((code, body) -> {
            notifyDownloadComplete(targetFile);
        })
        .onFailure((code, error) -> {
            if (code == 0 && "Canceled".equals(error)) {
                targetFile.delete();
            } else {
                showError("下载失败: " + error);
            }
        })
        .execute();
}
```

### 8.8 DownloadRequestJava 方法详解

`DownloadRequestJava` 继承通用方法，以下是下载专用方法。

**`DownloadRequestJava to(File file)`** — 设置下载目标文件。父目录不存在时自动创建。返回自身。

**`DownloadRequestJava to(String path)`** — 通过字符串路径设置下载目标文件。返回自身。

**`DownloadRequestJava resume(boolean enabled)`** — 设置是否启用断点续传（默认关闭；`resume()` 零参等价于 `resume(true)`）。需要服务端支持 `Range` 且必须返回 `206`。

**`DownloadRequestJava multiThread(int threadCount)`** — 设置多线程下载的线程数（不调用时默认 1 个连接；`multiThread()` 零参使用 CPU 核心数）。建议 4-8。

**`DownloadRequestJava progress(ProgressListener listener)`** — 设置下载进度监听器。返回自身。

**`DownloadRequestJava speedLimit(long bytesPerSecond)`** — 设置下载速度限制（字节/秒）。返回自身。示例：`speedLimit(1024 * 1024)` 限制 1MB/s。

**`DownloadRequestJava verifyMd5(String md5)`** — 设置期望的 MD5 值，下载完成后自动校验。返回自身。

**`DownloadRequestJava overwrite(boolean overwrite)`** — 设置是否覆盖已存在文件（默认不覆盖；`overwrite()` 零参等价于 `overwrite(true)`）。返回自身。

---

## 9. SSE (SseRequestJava)

### 9.1 基本使用

```java
client.sse("https://api.example.com/events")
    .header("Authorization", "Bearer " + token)
    .onEvent(data -> {
        System.out.println("收到事件: " + data);
    })
    .onClosed(() -> {
        System.out.println("SSE 连接关闭");
    })
    .execute();
```

### 9.2 自动重连

```java
client.sse("https://api.example.com/events")
    .onEvent(data -> handleEvent(data))
    .reconnect(5, 2000) // 最多 5 次，间隔 2 秒
    .execute();

// 默认 3 次，间隔 3 秒
client.sse("https://api.example.com/events")
    .onEvent(data -> handleEvent(data))
    .reconnect()
    .execute();
```

### 9.3 从 GET 转换

```java
SseRequestJava sse = client.get("https://api.example.com/events")
    .asSse();

sse.onEvent(data -> System.out.println(data))
    .onClosed(() -> System.out.println("连接关闭"))
    .execute();
```

---

## 10. WebSocket (WebSocketRequestJava)

### 10.1 基本连接

```java
WebSocketRequestJava ws = client
    .webSocket("wss://echo.example.com")
    .header("Origin", "https://example.com")
    .onOpen(webSocket -> {
        System.out.println("WebSocket 连接已建立");
        webSocket.send("Hello!");
    })
    .onMessage(data -> {
        System.out.println("收到消息: " + data);
    })
    .onFailure((error, response) -> {
        System.err.println("错误: " + error.getMessage());
    })
    .connect();
```

### 10.2 发送消息

```java
WebSocketRequestJava ws = client
    .webSocket("wss://chat.example.com")
    .onOpen(webSocket -> {
        // 连接成功后发送
        webSocket.send("Hello!");
    })
    .connect();

// 连接后的任意时刻发送（连接前发送会自动缓冲）
boolean sent = ws.send("How are you?");
ws.send(ByteString.encodeUtf8("binary data"));
```

### 10.3 自动重连

```java
// 无限重试（默认 maxRetries=-1, retryInterval=5000ms）
client.webSocket("wss://example.com")
    .reconnect(-1, 5000)
    .connect();

// 最多 10 次，间隔 3 秒
client.webSocket("wss://example.com")
    .reconnect(10, 3000)
    .connect();

// 不重连
client.webSocket("wss://example.com")
    .reconnect(0, 5000)
    .connect();
```

### 10.4 关闭连接

```java
// 正常关闭
ws.close(1000, "Goodbye");
ws.close(1001, "Going away");

// 检查连接状态
boolean connected = ws.isConnected();

// 取消（不再重连）
ws.cancel();
```

### 10.5 完整示例

```java
public WebSocketRequestJava connectChatRoom(String roomId, String token) {
    WebSocketRequestJava ws = client
        .webSocket("wss://chat.example.com/ws")
        .header("Authorization", "Bearer " + token)
        .query("room", roomId)
        .tag("chat_ws_" + roomId)
        .reconnect(-1, 3000)
        .onOpen(webSocket -> {
            System.out.println("聊天室连接成功");
            webSocket.send("{\"type\": \"join\", \"room\": \""
                + roomId + "\"}");
        })
        .onMessage(data -> {
            try {
                JSONObject msg = new JSONObject(data);
                String type = msg.getString("type");
                switch (type) {
                    case "message":
                        displayMessage(msg);
                        break;
                    case "system":
                        showSystemNotice(msg.getString("content"));
                        break;
                    case "typing":
                        showTypingIndicator(msg.getString("user"));
                        break;
                }
            } catch (JSONException e) {
                Log.e("WS", "消息解析失败", e);
            }
        })
        .onMessageBytes(bytes -> {
            handleAudioChunk(bytes);
        })
        .onClosing((code, reason) -> {
            System.out.println("服务器准备关闭: " + code + " " + reason);
        })
        .onClosed((code, reason) -> {
            System.out.println("连接已关闭: " + code + " " + reason);
            showDisconnected();
        })
        .onFailure((error, response) -> {
            Log.e("WS", "WebSocket 错误", error);
            if (error.getMessage() != null
                && error.getMessage().contains("401")) {
                refreshToken();
            }
        })
        .connect();

    return ws;
}

public void sendChatMessage(WebSocketRequestJava ws, String text) {
    String json = "{\"type\": \"message\", \"content\": \""
        + text.replace("\"", "\\\"") + "\"}";
    if (!ws.send(json)) {
        showError("消息发送失败");
    }
}

public void leaveRoom(WebSocketRequestJava ws) {
    ws.close(1000, "Leaving room");
}
```

### 10.6 WebSocketRequestJava 方法详解

`WebSocketRequestJava` 是独立的 WebSocket 封装，以下是全部方法。

#### 配置（返回 `WebSocketRequestJava` 自身）

**`WebSocketRequestJava header(String name, String value)`** — 添加握手请求头

**`WebSocketRequestJava headers(Map<String, String> headers)`** — 批量添加握手请求头

**`WebSocketRequestJava query(String name, String value)`** — 添加 URL 查询参数

**`WebSocketRequestJava queries(Map<String, String> params)`** — 批量添加查询参数

**`WebSocketRequestJava tag(Object tag)`** — 设置标签

#### 事件监听（返回自身）

**`WebSocketRequestJava onOpen(WebSocketOpenListener listener)`** — 连接建立成功。`listener` 参数为 `(WebSocket webSocket) -> void`

**`WebSocketRequestJava onMessage(WebSocketMessageListener listener)`** — 收到文本消息。`listener` 参数为 `(String data) -> void`

**`WebSocketRequestJava onMessageBytes(WebSocketMessageBytesListener listener)`** — 收到二进制消息。`listener` 参数为 `(ByteString bytes) -> void`

**`WebSocketRequestJava onClosing(WebSocketClosingListener listener)`** — 收到服务器关闭帧。`listener` 参数为 `(int code, String reason) -> void`

**`WebSocketRequestJava onClosed(WebSocketClosedListener listener)`** — 连接已关闭。`listener` 参数为 `(int code, String reason) -> void`

**`WebSocketRequestJava onFailure(WebSocketFailureListener listener)`** — 连接失败。`listener` 参数为 `(Throwable error, Response response) -> void`

#### 重连

**`WebSocketRequestJava reconnect(int maxRetries, long retryInterval)`** — 配置自动重连。`maxRetries`：-1 无限重试，0 不重试。`retryInterval`：重连间隔毫秒。返回自身。

#### 连接控制

**`WebSocketRequestJava connect()`** — 发起连接。返回自身。连接前 `send()` 的消息会自动缓冲。

**`boolean send(String text)`** — 发送文本消息。返回是否成功入队。

**`boolean send(ByteString bytes)`** — 发送二进制消息。返回是否成功入队。

**`boolean close(int code, String reason)`** — 优雅关闭连接。主动关闭不触发重连。

**`void cancel()`** — 强制取消连接。

**`boolean isConnected()`** — 检查当前是否已连接。

---

## 11. Java 监听器接口

所有监听器位于 `cn.panda.utils.library.HttpUtils.java` 包。

### 11.1 HTTP 回调监听器

#### `StartListener`

`void onStart()` — 请求开始前回调。多用于显示 Loading 状态。

| 项目 | 说明 |
|------|------|
| 功能 | HTTP 请求即将执行时触发 |
| 参数 | 无 |
| 返回值 | `void` |
| 对应方法 | `.onStart(() -> showLoading())` |

#### `SuccessListener`

`void onSuccess(int code, String body)` — 请求成功回调。

| 项目 | 说明 |
|------|------|
| 功能 | HTTP 状态码为 `200..299`（默认策略）时触发 |
| 参数 | `code` — HTTP 状态码（如 200、201、302）；`body` — 完整响应体字符串 |
| 返回值 | `void` |
| 对应方法 | `.onSuccess((code, body) -> handleData(code, body))` |

#### `FailureListener`

`void onFailure(int code, String error)` — 请求失败回调。

| 项目 | 说明 |
|------|------|
| 功能 | 非 2xx、网络异常、服务器错误时触发；默认取消只走 `onCancel`（除非开启 `cancelAsFailure()`） |
| 参数 | `code` — 状态码（请求未发出时为 0）；`error` — 错误描述 |
| 返回值 | `void` |
| 对应方法 | `.onFailure((code, error) -> handleError(error))` |

#### `SuccessWithContextListener`

`void onSuccess(int code, String body, CallbackContext context)` — 带上下文的成功回调（H4-1）。

| 项目 | 说明 |
|------|------|
| 功能 | 成功回调，额外拿到 [`CallbackContext`](#callbackcontext)，可在回调内转发到失败 / 取消 |
| 参数 | `code` — HTTP 状态码；`body` — 响应体；`context` — 回调上下文 |
| 返回值 | `void` |
| 对应方法 | `.onSuccess((code, body, ctx) -> ctx.failure(-2, "invalid"))` |

#### `FailureWithContextListener`

`void onFailure(int code, String error, CallbackContext context)` — 带上下文的失败回调（H4-1）。

| 项目 | 说明 |
|------|------|
| 功能 | 失败回调，额外拿到 `CallbackContext`，可手动转发到成功 / 完成 |
| 参数 | `code` — 状态码（请求未发出时为 0）；`error` — 错误描述；`context` — 回调上下文 |
| 返回值 | `void` |
| 对应方法 | `.onFailure((code, error, ctx) -> ctx.success(200, "{}"))` |

> 需要错误响应体时用 4 参的 `FailureWithBodyListener (code, error, body, context)`。

#### `CompleteListener`

`void onComplete()` — 请求完成回调（无论成功/失败）。

| 项目 | 说明 |
|------|------|
| 功能 | 在 `onSuccess` 或 `onFailure` 之后触发 |
| 参数 | 无 |
| 返回值 | `void` |
| 对应方法 | `.onComplete(() -> hideLoading())` |

#### `DataChunkListener`

`void onDataChunk(byte[] bytes, boolean isLast)` — 流式响应数据块回调。

| 项目 | 说明 |
|------|------|
| 功能 | 流式 GET 请求中每次读取到数据块时触发。需先调用 `.stream(true)` |
| 参数 | `bytes` — 当前数据块（约 8KB）；`isLast` — 是否为最后一帧 |
| 返回值 | `void` |
| 对应方法 | `.onDataChunk((bytes, isLast) -> fileOutputStream.write(bytes))` |

#### `HttpCallback`

`void onSuccess(int code, String body)` + `void onFailure(int code, String error)` — 统一回调接口，同时处理成功和失败。

| 项目 | 说明 |
|------|------|
| 功能 | 一个对象同时处理成功和失败，替代分别设置 `onSuccess` + `onFailure` |
| 对应方法 | `.callback(new HttpCallback() { ... })` |

#### `CancelListener`

`void onCancel(CallbackContext context)` — 请求被取消时触发（H2-6）。

| 项目 | 说明 |
|------|------|
| 功能 | 独立于成功 / 失败；默认取消**不会**进入 `onFailure` |
| 参数 | `context` — 回调上下文，可 `context.failure(-1, "Canceled")` 手动转失败 |
| 对应方法 | `.onCancel(ctx -> hideLoading())` |

#### `CallbackContext`

回调上下文（Kotlin / Java 通用），不是监听器，而是回调的第三个参数：

| 方法 | 说明 |
|------|------|
| `success(int code, String body)` / `success(String body)` | 排队触发一次成功回调 |
| `failure(int code, String error)` / `failure(int code, String error, String body)` | 排队触发一次失败回调 |
| `complete()` | 结束本次请求的回调序列（`onComplete` 只再触发一次） |
| `cancel()` | 取消本次请求（等价于 `request.cancel()`） |
| `isCanceled()` | 是否已取消 |

> 事件串行排队、非递归；单个请求最多 64 条，超过会丢弃并打 warning（防止 `onSuccess ↔ onFailure` 死循环）。

### 11.2 进度监听器

#### `ProgressListener`

`void onProgress(long current, long total, boolean done)` — 传输进度回调。

| 项目 | 说明 |
|------|------|
| 功能 | 上传或下载过程中持续回调，报告当前进度 |
| 参数 | `current` — 已传输字节数；`total` — 总字节数（未知为 0）；`done` — 是否传输完成 |

`void onSpeed(long bytesPerSecond)` — 传输速度回调（可选，每秒回调一次）。

| 项目 | 说明 |
|------|------|
| 功能 | 报告当前传输速度 |
| 参数 | `bytesPerSecond` — 每秒字节数 |
| 默认实现 | 空方法（不强制实现） |

`void onRemainingTime(long remainingSeconds)` — 剩余时间回调（可选，每秒回调一次）。

| 项目 | 说明 |
|------|------|
| 功能 | 估计剩余时间 |
| 参数 | `remainingSeconds` — 剩余秒数 |
| 默认实现 | 空方法（不强制实现） |

### 11.3 SSE 监听器

#### `SseEventListener`

`void onEvent(String data)` — 收到 SSE 事件的回调。

| 项目 | 说明 |
|------|------|
| 功能 | 每次解析到 `data:` 开头的行时触发 |
| 参数 | `data` — SSE 事件数据内容 |
| 对应方法 | `.onEvent(data -> System.out.println(data))` |

#### `ClosedListener`

`void onClosed()` — SSE 连接关闭回调。

| 项目 | 说明 |
|------|------|
| 功能 | 服务器关闭 SSE 连接时触发 |
| 参数 | 无 |
| 对应方法 | `.onClosed(() -> System.out.println("closed"))` |

### 11.4 WebSocket 监听器

#### `WebSocketOpenListener`

`void onOpen(WebSocket webSocket)` — WebSocket 连接建立成功回调。

| 项目 | 说明 |
|------|------|
| 功能 | 握手完成后触发，此时可安全发送消息 |
| 参数 | `webSocket` — OkHttp `WebSocket` 对象，可直接调用 `send()` |
| 对应方法 | `.onOpen(ws -> ws.send("Hello"))` |

#### `WebSocketMessageListener`

`void onMessage(String data)` — 收到文本消息回调。

| 项目 | 说明 |
|------|------|
| 功能 | 收到 UTF-8 文本帧时触发 |
| 参数 | `data` — 文本消息内容 |
| 对应方法 | `.onMessage(data -> System.out.println(data))` |

#### `WebSocketMessageBytesListener`

`void onMessageBytes(ByteString bytes)` — 收到二进制消息回调。

| 项目 | 说明 |
|------|------|
| 功能 | 收到二进制帧时触发 |
| 参数 | `bytes` — 二进制数据 |
| 对应方法 | `.onMessageBytes(bytes -> handleBinary(bytes))` |

#### `WebSocketClosingListener`

`void onClosing(int code, String reason)` — 服务器准备关闭连接回调。

| 项目 | 说明 |
|------|------|
| 功能 | 收到服务器发送的关闭帧时触发（连接尚未完全关闭） |
| 参数 | `code` — 关闭状态码；`reason` — 关闭原因 |
| 对应方法 | `.onClosing((code, reason) -> logger.w("Closing: " + code))` |

#### `WebSocketClosedListener`

`void onClosed(int code, String reason)` — 连接已关闭回调。

| 项目 | 说明 |
|------|------|
| 功能 | WebSocket 连接完全关闭时触发 |
| 参数 | `code` — 关闭状态码；`reason` — 关闭原因 |
| 对应方法 | `.onClosed((code, reason) -> logger.i("Closed: " + code))` |

#### `WebSocketFailureListener`

`void onFailure(Throwable error, Response response)` — 连接失败回调。

| 项目 | 说明 |
|------|------|
| 功能 | 连接异常断开或握手失败时触发 |
| 参数 | `error` — 异常对象；`response` — 可能为 null 的 HTTP 响应 |
| 对应方法 | `.onFailure((error, response) -> error.printStackTrace())` |

---

## 12. 独立下载任务 (DownloadTaskJava)

`DownloadTaskJava` 是 `DownloadTask` 的 Java Builder 封装（H3-5），配置后调用 `start()` / `execute()`。
与 `DownloadRequestJava` 的区别：配置固定、状态可查、断点续传元数据落盘、单/多连接统一。

### 12.1 快速开始

```java
DownloadTaskJava task = client
    .downloadTask("https://example.com/app.apk", new File(dir, "app.apk"))
    .threadCount(4)
    .resume(true)
    .progress(new DownloadProgressListener() {
        @Override
        public void onProgress(long downloaded, long total, boolean done) {
            // Java 里也可以用 lambda：(downloaded, total, done) -> { }
        }
    })
    .onStateChange((oldState, newState) ->
        System.out.println(oldState + " -> " + newState))
    .onFinished((state, error) -> {
        if (state == DownloadState.COMPLETED) {
            System.out.println("下载完成");
        } else {
            System.out.println("失败/取消：" + error);
        }
    });

task.start();                 // 异步
// 或 boolean ok = task.execute(); // 当前线程同步

task.await(10 * 60 * 1000L);  // 等待终态
task.cancel();                // 取消
task.shutdown();              // 释放线程资源
```

### 12.2 配置与状态

| 方法 | 说明 |
|------|------|
| `threadCount(int)` | 连接数，默认 1（单连接） |
| `resume()` / `resume(boolean)` | 断点续传（服务端必须支持 `206`） |
| `overwrite()` / `overwrite(boolean)` | 覆盖已存在文件；`resume=true` 时续传优先 |
| `speedLimit(long)` | 限速（字节/秒），0 不限 |
| `expectedFileSize(long)` | 期望文件大小 |
| `expectedMd5(String)` | 期望 MD5 |
| `progress(DownloadProgressListener)` | 进度 / 速度 / 剩余时间 |
| `onStateChange(DownloadStateListener)` | 状态变更 |
| `onFinished(DownloadFinishListener)` | 完成 / 失败 / 取消，恰好一次 |
| `getState()` / `getLastError()` | 当前状态 / 失败原因 |

状态枚举：`DownloadState.IDLE / RUNNING / COMPLETED / FAILED / CANCELED`。

> `DownloadProgressListener` 是单抽象方法接口，Java 可直接用 lambda；`onSpeed` / `onRemainingTime` 有默认实现。

---

## 13. SSE 客户端 (SseClientJava)

`SseClientJava` 是 `SseClient` 的 Java 封装（H3-5），支持事件对象、心跳超时和 `Last-Event-ID` 续传。

### 13.1 事件与连接

```java
SseClientJava sse = client.sseClient("https://api.example.com/events")
    .maxRetries(3)
    .retryInterval(3000L)
    .heartbeatTimeout(30000L)
    .onEvent(event -> {
        // event 为 SseEvent，不再是裸 String
        System.out.println(event.getData() + " / " + event.getEvent());
        if (event.isDone()) {
            System.out.println("流结束");
        }
    })
    .onStateChange((oldState, newState) ->
        System.out.println(oldState + " -> " + newState))
    .onError((error, attempt) ->
        System.out.println("第 " + attempt + " 次失败：" + error.getMessage()))
    .onClosed(() -> System.out.println("已关闭"));

sse.connect();

// 结束时
sse.cancel();
sse.close();
```

行为：正常 EOF / `[DONE]` / 主动取消不重连；只有连接错误才重连，并自动携带 `Last-Event-ID`。

### 13.2 配置

| 方法 | 说明 |
|------|------|
| `maxRetries(int)` | 最大重连次数；-1 无限 |
| `retryInterval(long)` | 首次重连间隔（毫秒） |
| `maxRetryInterval(long)` | 重连间隔上限 |
| `heartbeatTimeout(long)` | 心跳超时；0 关闭 |
| `lastEventId(String)` | 初始 `Last-Event-ID` |
| `onEvent(SseEventReceivedListener)` | 事件回调 |
| `onStateChange(SseStateListener)` | 状态变更 |
| `onError(SseErrorListener)` | 连接错误（异常 + 第几次） |
| `onClosed(SseClosedListener)` | 关闭，恰好一次 |
| `getState()` / `getLastEventIdValue()` | 当前状态 / 最近事件 ID |

状态枚举：`SseState.IDLE / CONNECTING / CONNECTED / RECONNECTING / CLOSED / FAILED`。

---

## 14. WebSocket 会话 (WebSocketSessionJava)

`WebSocketSessionJava` 是 `WebSocketSession` 的 Java 封装（H3-5），提供状态机、有界发送队列、指数退避重连和应用层心跳。

### 14.1 连接与收发

```java
WebSocketSessionJava ws = client.webSocketSession("wss://example.com/socket")
    .header("Authorization", "Bearer " + token)
    .pingInterval(30000L)
    .onOpen(webSocket -> System.out.println("已连接"))
    .onMessage(text -> System.out.println("收到：" + text))
    .onMessageBytes(bytes -> { })
    .onClosing((code, reason) -> System.out.println("closing " + code))
    .onClosed((code, reason) -> System.out.println("closed " + code))
    .onFailure((error, response) -> error.printStackTrace())
    .onStateChange((oldState, newState) ->
        System.out.println(oldState + " -> " + newState));

ws.connect();

boolean queued = ws.send("hello");          // 队列满 / 已关闭返回 false
ws.send(ByteString.encodeUtf8("binary"));

ws.close();                                  // 正常关闭，不重连
ws.shutdown();                               // 立即释放资源，幂等
```

### 14.2 配置与状态

| 方法 | 说明 |
|------|------|
| `header(String, String)` | 握手请求头 |
| `maxRetries(int)` | 最大重连次数；-1 无限 |
| `retryInterval(long)` / `maxRetryInterval(long)` | 退避起始 / 上限（毫秒） |
| `pingInterval(long)` | 应用层文本心跳间隔；0 关闭 |
| `queueCapacity(int)` | 发送队列容量，默认 1024 |
| `onOpen` / `onMessage` / `onMessageBytes` | 连接与消息 |
| `onClosing` / `onClosed` / `onFailure` | 关闭与失败 |
| `onStateChange(WebSocketStateListener)` | 状态变更 |
| `getState()` / `isConnected()` | 当前状态 / 是否已连接 |

状态枚举：`WsState.IDLE / CONNECTING / CONNECTED / RECONNECTING / CLOSING / CLOSED / FAILED`。

> 服务端正常关闭（1000/1001）不会重连；连接失败按 `retryInterval × 2^n` 退避。
> 协议层 ping/pong 由 OkHttp 负责，可用 `HttpClientJava.builder().pingInterval(...)` 配置。

---

## 15. 上传进度

Java 侧的上传进度仍使用 `ProgressListener`（H3-4 的 okio 实现）：

```java
// 整个请求体进度（JSON / 表单 / multipart）
client.post("https://api.example.com/upload")
    .json("{\"name\":\"panda\"}")
    .uploadProgress(new ProgressListener() {
        @Override
        public void onProgress(long current, long total, boolean done) {
            System.out.println(current + " / " + total);
        }
    })
    .execute();

// 单个文件进度
client.post("https://api.example.com/upload")
    .file("file", file, new ProgressListener() {
        @Override
        public void onProgress(long current, long total, boolean done) { }
    })
    .execute();
```

说明：

- `uploadProgress` 包装整个请求体；设置后文件级监听不再重复回调；
- `ProgressListener` 的 `onSpeed` / `onRemainingTime` 有默认实现，可只实现 `onProgress`；
- 上传 `bytes(...)` 生成的 multipart 类型为 `multipart/form-data`（已修复 `multipart/mixed`）。
