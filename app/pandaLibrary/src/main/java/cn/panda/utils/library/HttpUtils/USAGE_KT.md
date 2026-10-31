# HttpUtils Kotlin 使用文档

基于 OkHttp 4.x 的 Kotlin HTTP 客户端库。

---

## 目录

- [1. 依赖与导入](#1-依赖与导入)
- [2. 创建 HttpClient](#2-创建-httpclient)
  - [2.1 默认配置](#21-默认配置)
  - [2.2 自定义配置](#22-自定义配置)
  - [2.3 HttpClient.Builder 方法详解](#23-httpclientbuilder-方法详解)
  - [2.4 超时配置](#24-超时配置)
  - [2.5 连接池配置](#25-连接池配置)
  - [2.6 SSL/TLS 配置](#26-ssltls-配置)
  - [2.7 缓存配置](#27-缓存配置)
  - [2.8 代理配置](#28-代理配置)
  - [2.9 EventListener 配置](#29-eventlistener-配置)
  - [2.10 拦截器配置](#210-拦截器配置)
  - [2.11 关闭客户端](#211-关闭客户端)
  - [2.12 完整配置示例](#212-完整配置示例)
- [3. 请求通用功能](#3-请求通用功能)
  - [3.1 请求头](#31-请求头)
  - [3.2 查询参数](#32-查询参数)
  - [3.3 Tag 标签](#33-tag-标签)
  - [3.4 回调监听器](#34-回调监听器)
  - [3.5 请求取消](#35-请求取消)
  - [3.6 关闭连接](#36-关闭连接)
  - [3.7 RequestBuilder 通用方法详解](#37-requestbuilder-通用方法详解)
    - [header / headers](#请求头)
    - [query / queries](#查询参数)
    - [tag](#标签)
    - [onStart / onSuccess / onFailure / onComplete / callback](#回调监听)
    - [execute / cancel](#执行与取消)
- [4. GET 请求](#4-get-请求)
  - [4.1 基本 GET](#41-基本-get)
  - [4.2 流式响应](#42-流式响应)
  - [4.3 转换为 SSE](#43-转换为-sse)
  - [4.4 完整示例](#44-完整示例)
- [5. POST 请求](#5-post-请求)
  - [5.1 表单提交](#51-表单提交)
  - [5.2 JSON 提交](#52-json-提交)
  - [5.3 文件上传](#53-文件上传)
  - [5.4 字节数组上传](#54-字节数组上传)
  - [5.5 自定义 MultipartBody](#55-自定义-multipartbody)
  - [5.6 DSL 构建 Multipart](#56-dsl-构建-multipart)
  - [5.7 上传进度监听](#57-上传进度监听)
  - [5.8 完整示例](#58-完整示例)
  - [5.9 PostRequest 方法详解](#59-postrequest-方法详解)
- [6. PUT 请求](#6-put-请求)
  - [6.1 JSON 请求体](#61-json-请求体)
  - [6.2 表单请求体](#62-表单请求体)
  - [6.3 完整示例](#63-完整示例)
- [7. DELETE 请求](#7-delete-请求)
  - [7.1 无请求体](#71-无请求体)
  - [7.2 带 JSON 请求体](#72-带-json-请求体)
  - [7.3 完整示例](#73-完整示例)
- [8. 文件下载](#8-文件下载)
  - [8.1 基本下载](#81-基本下载)
  - [8.2 断点续传](#82-断点续传)
  - [8.3 多线程下载](#83-多线程下载)
  - [8.4 速度限制](#84-速度限制)
  - [8.5 MD5 校验](#85-md5-校验)
  - [8.6 覆盖策略](#86-覆盖策略)
  - [8.7 完整示例](#87-完整示例)
  - [8.8 DownloadRequest 方法详解](#88-downloadrequest-方法详解)
- [9. SSE (Server-Sent Events)](#9-sse-server-sent-events)
  - [9.1 基本使用](#91-基本使用)
  - [9.2 自动重连](#92-自动重连)
  - [9.3 从 GET 转换](#93-从-get-转换)
  - [9.4 完整示例](#94-完整示例)
- [10. WebSocket](#10-websocket)
  - [10.1 基本连接](#101-基本连接)
  - [10.2 发送消息](#102-发送消息)
  - [10.3 接收消息](#103-接收消息)
  - [10.4 自动重连](#104-自动重连)
  - [10.5 连接前消息缓冲](#105-连接前消息缓冲)
  - [10.6 关闭连接](#106-关闭连接)
  - [10.7 完整示例](#107-完整示例)
  - [10.8 WebSocketRequest 方法详解](#108-websocketrequest-方法详解)
- [11. 日志拦截器 LogCat](#11-日志拦截器-logcat)
  - [11.1 基本使用](#111-基本使用)
  - [11.2 日志级别](#112-日志级别)
  - [11.3 拦截器类型](#113-拦截器类型)
  - [11.4 JSON 格式化](#114-json-格式化)
  - [11.5 敏感数据屏蔽](#115-敏感数据屏蔽)
  - [11.6 URL 过滤](#116-url-过滤)
  - [11.7 状态码过滤](#117-状态码过滤)
  - [11.8 自定义日志回调](#118-自定义日志回调)
  - [11.9 完整示例](#119-完整示例)
- [12. 请求取消与生命周期](#12-请求取消与生命周期)
  - [12.1 取消单个请求](#121-取消单个请求)
  - [12.2 绑定生命周期](#122-绑定生命周期)
  - [12.3 取消回调 onCancel](#123-取消回调-oncancel)
  - [12.4 关闭客户端](#124-关闭客户端)
  - [12.5 完整示例](#125-完整示例)
- [13. 工具方法 HttpUtils](#13-工具方法-httputils)
  - [13.1 formatFileSize](#131-formatfilesize)
  - [13.2 getFileNameFromUrl](#132-getfilenamefromurl)
  - [13.3 guessMimeType](#133-guessmimetype)
  - [13.4 createJsonBody](#134-createjsonbody)
  - [13.5 createFormPart](#135-createformpart)
  - [13.6 createFilePart](#136-createfilepart)
  - [13.7 完整示例](#137-完整示例)
- [14. 回调与监听器](#14-回调与监听器)
  - [14.1 HttpCallback](#141-httpcallback)
  - [14.2 ProgressListener](#142-progresslistener)
  - [14.3 回调执行顺序](#143-回调执行顺序)
- [15. 独立下载任务 DownloadTask](#15-独立下载任务-downloadtask)
  - [15.1 快速开始](#151-快速开始)
  - [15.2 断点续传与多连接](#152-断点续传与多连接)
  - [15.3 限速、校验与状态](#153-限速校验与状态)
  - [15.4 DownloadConfig 参数](#154-downloadconfig-参数)
- [16. SSE 客户端 SseClient](#16-sse-客户端-sseclient)
  - [16.1 事件模型与解析](#161-事件模型与解析)
  - [16.2 连接、心跳与重连](#162-连接心跳与重连)
  - [16.3 SseConfig 参数](#163-sseconfig-参数)
- [17. WebSocket 会话 WebSocketSession](#17-websocket-会话-websocketsession)
  - [17.1 连接与收发](#171-连接与收发)
  - [17.2 状态机与重连](#172-状态机与重连)
  - [17.3 WebSocketConfig 参数](#173-websocketconfig-参数)
- [18. 上传进度](#18-上传进度)
  - [18.1 ProgressRequestBody](#181-progressrequestbody)
  - [18.2 SegmentedRequestBody](#182-segmentedrequestbody)
  - [18.3 PostRequest 全局上传进度](#183-postrequest-全局上传进度)

---

## 1. 依赖与导入

```kotlin
import cn.panda.utils.library.HttpUtils.client.HttpClient
import cn.panda.utils.library.HttpUtils.request.*
import cn.panda.utils.library.HttpUtils.response.*
import cn.panda.utils.library.HttpUtils.utils.HttpUtils
import cn.panda.utils.library.HttpUtils.interceptor.LogCat
import cn.panda.utils.library.HttpUtils.download.DownloadConfig
import cn.panda.utils.library.HttpUtils.download.DownloadState
import cn.panda.utils.library.HttpUtils.download.DownloadTask
import cn.panda.utils.library.HttpUtils.sse.SseConfig
import cn.panda.utils.library.HttpUtils.sse.SseEvent
import cn.panda.utils.library.HttpUtils.sse.SseState
import cn.panda.utils.library.HttpUtils.upload.ProgressRequestBody
import cn.panda.utils.library.HttpUtils.upload.SegmentedRequestBody
import cn.panda.utils.library.HttpUtils.websocket.WebSocketConfig
import cn.panda.utils.library.HttpUtils.websocket.WsState
```

---

## 2. 创建 HttpClient

`HttpClient` 是 OkHttpClient 的轻量封装，所有请求都通过它创建。

### 2.1 默认配置

```kotlin
val client = HttpClient.create()
```

`HttpClient.create()` 使用 OkHttpClient 默认配置：
- 连接超时：10 秒
- 读取超时：10 秒
- 写入超时：10 秒
- 最大空闲连接数：5
- keep-alive 时长：5 分钟
- 自动跟随重定向：true
- 连接失败重试：true

### 2.2 自定义配置

方式一：Lambda 构建

```kotlin
val client = HttpClient.create {
    connectTimeout(30)
    readTimeout(60)
    writeTimeout(30)
    keepAliveDuration(10)
    maxIdleConnections(10)
    followRedirects(true)
    retryOnConnectionFailure(true)
}
```

方式二：Builder 链式调用

```kotlin
val builder = HttpClient.Builder()
builder.connectTimeout(30)
builder.readTimeout(60)

val client = builder.build()
// 或通过 create 传入
// HttpClient.create { builder }
```

### 2.3 HttpClient.Builder 方法详解

以下为 `HttpClient.Builder` 的全部方法，所有方法返回 `Builder` 自身以支持链式调用。

#### 超时相关

**`connectTimeout(seconds: Long): Builder`**  

| 项目 | 说明 |
|------|------|
| 功能 | 设置与服务器建立 TCP 连接的超时时间。如果在指定秒数内无法完成 TCP 三次握手，抛出 `SocketTimeoutException` |
| 参数 | `seconds: Long` — 超时秒数。值必须 ≥ 0，0 表示无限等待 |
| 默认值 | 10 秒 |
| 抛出 | `IllegalArgumentException` — 如果 seconds < 0 |

**`readTimeout(seconds: Long): Builder`**  

| 项目 | 说明 |
|------|------|
| 功能 | 设置从服务器读取数据的超时时间。如果在指定秒数内没有收到任何数据包，抛出 `SocketTimeoutException` |
| 参数 | `seconds: Long` — 超时秒数。0 表示无限等待 |
| 默认值 | 10 秒 |
| 使用场景 | 大文件下载或慢速网络时可适当增大 |

**`writeTimeout(seconds: Long): Builder`**  

| 项目 | 说明 |
|------|------|
| 功能 | 设置向服务器发送数据的超时时间。如果在指定秒数内无法完成数据写入，抛出 `SocketTimeoutException` |
| 参数 | `seconds: Long` — 超时秒数。0 表示无限等待 |
| 默认值 | 10 秒 |
| 使用场景 | 大文件上传时建议增大 |

#### 连接池相关

**`keepAliveDuration(seconds: Long): Builder`**  

| 项目 | 说明 |
|------|------|
| 功能 | 设置空闲连接的最长存活时间。超过此时间的空闲连接将被关闭回收 |
| 参数 | `seconds: Long` — 分钟数（注意单位是分钟不是秒） |
| 默认值 | 5 分钟 |
| 使用场景 | 频繁请求同一服务器时可增大以减少连接建立开销 |

**`maxIdleConnections(count: Int): Builder`**  

| 项目 | 说明 |
|------|------|
| 功能 | 设置连接池中最多保持的空闲连接数。超过此数量的空闲连接会被关闭 |
| 参数 | `count: Int` — 最大空闲连接数 |
| 默认值 | 5 |
| 使用场景 | 并发请求量大时可增大 |

#### 请求行为

**`followRedirects(enabled: Boolean): Builder`**  

| 项目 | 说明 |
|------|------|
| 功能 | 设置是否自动跟随 HTTP 重定向（301、302、307、308） |
| 参数 | `enabled: Boolean` — `true` 自动跟随，`false` 不跟随（返回重定向响应） |
| 默认值 | `true` |

**`retryOnConnectionFailure(enabled: Boolean): Builder`**  

| 项目 | 说明 |
|------|------|
| 功能 | 设置连接失败时是否自动重试（对幂等方法如 GET 有效） |
| 参数 | `enabled: Boolean` — `true` 自动重试，`false` 不重试 |
| 默认值 | `true` |

#### 拦截器

**`addInterceptor(interceptor: Interceptor): Builder`**  

| 项目 | 说明 |
|------|------|
| 功能 | 添加 OkHttp 拦截器。可多次调用添加多个拦截器，按添加顺序执行 |
| 参数 | `interceptor: Interceptor` — OkHttp 拦截器实例 |
| 使用场景 | 日志记录、请求头注入、重试逻辑、缓存策略等 |
| 示例 | `addInterceptor(LogCat.builder().build().getInterceptor(LogCat.InterceptorType.DETAILED))` |

#### SSL/TLS

**`sslSocketFactory(factory: SSLSocketFactory, trustManager: X509TrustManager): Builder`**  

| 项目 | 说明 |
|------|------|
| 功能 | 设置自定义的 SSLSocketFactory 和信任管理器，用于自定义 TLS 握手和证书验证 |
| 参数 | `factory: SSLSocketFactory` — SSL 套接字工厂；`trustManager: X509TrustManager` — 信任管理器 |
| 使用场景 | 使用自签名证书、客户端证书认证、自定义 CA |

**`hostnameVerifier(verifier: HostnameVerifier): Builder`**  

| 项目 | 说明 |
|------|------|
| 功能 | 设置自定义的主机名验证器。OkHttp 默认验证主机名是否匹配证书 CN/SAN |
| 参数 | `verifier: HostnameVerifier` — 主机名验证器 |
| 使用场景 | 开发环境跳过验证、证书与域名不匹配时 |
| 安全提示 | 生产环境请勿使用 `{ _, _ -> true }` |

**`connectionSpecs(specs: List<ConnectionSpec>): Builder`**  

| 项目 | 说明 |
|------|------|
| 功能 | 设置允许的 TLS 版本和密码套件 |
| 参数 | `specs: List<ConnectionSpec>` — 连接规格列表 |
| 默认值 | OkHttp 默认启用的 TLS 配置 |
| 示例 | `listOf(ConnectionSpec.MODERN_TLS, ConnectionSpec.CLEARTEXT)` |

**`certificatePinner(pinner: CertificatePinner): Builder`**  

| 项目 | 说明 |
|------|------|
| 功能 | 设置证书锁定（Certificate Pinning），限制只信任特定公钥的证书，防止中间人攻击 |
| 参数 | `pinner: CertificatePinner` — 证书锁定器 |
| 安全提示 | 锁定错误会导致应用无法访问服务器，请确保有备用证书 |

**`trustAllCertificates(): Builder`**  

| 项目 | 说明 |
|------|------|
| 功能 | **信任所有 SSL 证书**（包括自签名、过期、无效证书）。内部创建信任所有证书的 SSLSocketFactory 和信任管理器 |
| 安全提示 | **仅限开发调试使用！** 生产环境使用此方法会使 HTTPS 失去安全意义 |
| 使用场景 | 使用自签名证书的测试服务器 |

#### 缓存

**`cache(cache: Cache): Builder`** — 通过 OkHttp Cache 对象设置缓存

| 项目 | 说明 |
|------|------|
| 功能 | 设置 HTTP 响应缓存，可缓存 GET 请求的响应以减少网络请求 |
| 参数 | `cache: Cache` — OkHttp Cache 实例 |

**`cache(cacheDir: File, maxSize: Long): Builder`** — 通过目录和大小设置缓存

| 项目 | 说明 |
|------|------|
| 功能 | 简化创建缓存的方式，内部创建 Cache 实例 |
| 参数 | `cacheDir: File` — 缓存目录；`maxSize: Long` — 最大缓存字节数 |
| 示例 | `cache(File(cacheDir, "http_cache"), 50 * 1024 * 1024)` |

**`noCache(): Builder`**  

| 项目 | 说明 |
|------|------|
| 功能 | 禁用 HTTP 缓存。确保每次请求都从网络获取最新数据 |
| 使用场景 | 实时数据场景，不使用缓存 |

#### 代理

**`proxy(proxy: Proxy): Builder`**  

| 项目 | 说明 |
|------|------|
| 功能 | 设置 HTTP/SOCKS 代理服务器 |
| 参数 | `proxy: Proxy` — Java Proxy 对象，支持 HTTP、SOCKS 等类型 |
| 示例 | `proxy(Proxy(Proxy.Type.HTTP, InetSocketAddress("proxy.example.com", 8080)))` |

**`proxyAuthenticator(authenticator: Authenticator): Builder`**  

| 项目 | 说明 |
|------|------|
| 功能 | 设置代理认证器，在代理服务器要求认证时提供凭据 |
| 参数 | `authenticator: Authenticator` — OkHttp 认证器 |
| 示例 | `proxyAuthenticator { _, _ -> Request.Builder().header("Proxy-Authorization", Credentials.basic("user", "pass")).build() }` |

#### 事件监听

**`eventListener(listener: EventListener): Builder`**  

| 项目 | 说明 |
|------|------|
| 功能 | 设置 OkHttp 事件监听器，监听请求的生命周期事件（DNS、连接、TLS、请求、响应等） |
| 参数 | `listener: EventListener` — OkHttp EventListener 实例 |
| 使用场景 | 性能监控、请求链路追踪、自定义日志 |

#### 构建

**`build(): HttpClient`**  

| 项目 | 说明 |
|------|------|
| 功能 | 应用所有配置，构建 HttpClient 实例 |
| 返回值 | `HttpClient` — 配置完成的客户端实例 |

### 2.4 超时配置

```kotlin
val client = HttpClient.create {
    // 连接超时（秒），默认 10
    connectTimeout(30)
    // 读取超时（秒），默认 10，0 为无限等待
    readTimeout(0)
    // 写入超时（秒），默认 10
    writeTimeout(60)
}
```

### 2.5 连接池配置

```kotlin
val client = HttpClient.create {
    // 保持空闲连接的最长时间（分钟），默认 5
    keepAliveDuration(10)
    // 最大空闲连接数，默认 5
    maxIdleConnections(20)
}
```

### 2.6 SSL/TLS 配置

```kotlin
val client = HttpClient.create {
    // 信任所有证书（自签名证书调试用）
    trustAllCertificates()

    // 自定义 SSLSocketFactory
    sslSocketFactory(mySslSocketFactory, myTrustManager)

    // 自定义主机名验证
    hostnameVerifier(HostnameVerifier { hostname, session ->
        hostname == "api.example.com"
    })

    // 指定 TLS 版本
    connectionSpecs(listOf(
        ConnectionSpec.MODERN_TLS,
        ConnectionSpec.CLEARTEXT
    ))

    // 证书锁定
    certificatePinner(CertificatePinner.Builder()
        .add("example.com", "sha256/AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA=")
        .build())
}
```

### 2.7 缓存配置

```kotlin
val client = HttpClient.create {
    // 方式一：通过 File 对象
    cache(cacheDir = File(cacheDir, "http_cache"), maxSize = 50 * 1024 * 1024)

    // 方式二：直接传入 Cache 对象
    cache(Cache(File(cacheDir, "http_cache"), 50 * 1024 * 1024))

    // 禁用缓存
    noCache()
}
```

### 2.8 代理配置

```kotlin
val client = HttpClient.create {
    // HTTP 代理
    proxy(Proxy(Proxy.Type.HTTP, InetSocketAddress("proxy.example.com", 8080)))

    // SOCKS 代理
    proxy(Proxy(Proxy.Type.SOCKS, InetSocketAddress("socks.example.com", 1080)))

    // 代理认证
    proxyAuthenticator { route, response ->
        // 返回凭据
        Request.Builder()
            .header("Proxy-Authorization", Credentials.basic("user", "password"))
            .build()
    }
}
```

### 2.9 EventListener 配置

```kotlin
val client = HttpClient.create {
    eventListener(object : EventListener() {
        override fun callStart(call: Call) {
            println("Call started: ${call.request().url}")
        }

        override fun callEnd(call: Call) {
            println("Call ended: ${call.request().url}")
        }

        override fun callFailed(call: Call, ioe: IOException) {
            println("Call failed: ${ioe.message}")
        }
    })
}
```

### 2.10 拦截器配置

```kotlin
val client = HttpClient.create {
    // 应用拦截器（处理业务逻辑）
    addInterceptor(Interceptor { chain ->
        val request = chain.request().newBuilder()
            .addHeader("X-App-Version", "1.0")
            .build()
        chain.proceed(request)
    })

    // 网络拦截器（处理重定向、重试等）
    addInterceptor(Interceptor { chain ->
        val response = chain.proceed(chain.request())
        if (!response.isSuccessful) {
            // 错误处理
            throw IOException("Unexpected code ${response.code}")
        }
        response
    })

    // 日志拦截器（详见第 11 节）
    addInterceptor(LogCat.builder().build().getInterceptor(LogCat.InterceptorType.DETAILED))
}
```

### 2.11 关闭客户端

```kotlin
// 优雅关闭：等待已有请求完成后关闭连接池和线程池
client.shutdown() // graceful = true

// 立即关闭：不等待已有请求
client.shutdown(graceful = false)
```

### 2.12 完整配置示例

```kotlin
val client = HttpClient.create {
    // 超时
    connectTimeout(30)
    readTimeout(30)
    writeTimeout(60)

    // 连接池
    keepAliveDuration(10)
    maxIdleConnections(20)

    // SSL
    trustAllCertificates()

    // 缓存
    cache(File(cacheDir, "http_cache"), 50 * 1024 * 1024)

    // 代理
    proxy(Proxy(Proxy.Type.HTTP, InetSocketAddress("proxy.example.com", 8080)))

    // 拦截器
    addInterceptor(LogCat.builder()
        .logLevel(LogCat.LogLevel.DEBUG)
        .formatJson(true)
        .build()
        .getInterceptor(LogCat.InterceptorType.DETAILED))

    // 事件监听
    eventListener(object : EventListener() {
        override fun dnsStart(call: Call, domainName: String) {
            println("DNS lookup: $domainName")
        }

        override fun connectStart(call: Call, inetSocketAddress: InetSocketAddress, proxy: Proxy) {
            println("Connecting to: $inetSocketAddress")
        }
    })
}
```

---

## 3. 请求通用功能

以下方法适用于所有请求类型（Get、Post、Put、Delete、Download、Sse）。

### 3.1 请求头

```kotlin
// 单个请求头
client.get(url).header("Authorization", "Bearer token123")

// 批量请求头
client.get(url).headers(mapOf(
    "Authorization" to "Bearer token123",
    "Accept-Language" to "zh-CN"
))
```

### 3.2 查询参数

```kotlin
// 单个参数
client.get(url).query("page", "1")

// 批量参数
client.get(url).queries(mapOf(
    "page" to "1",
    "limit" to "20",
    "sort" to "name"
))
```

### 3.3 Tag 标签

标签会随请求带到 OkHttp `Call`，可用于在拦截器中识别 / 分组请求：

```kotlin
client.get(url).tag("user_api")
client.get(url).tag(MyActivity::class)
```

### 3.4 回调监听器

```kotlin
client.get(url)
    .onStart {
        println("请求开始")
        showLoading()
    }
    .onSuccess { code, body ->
        println("请求成功: $code")
        handleResponse(body)
    }
    .onFailure { code, error ->
        println("请求失败: $code $error")
        showError(error)
    }
    .onComplete {
        println("请求结束")
        hideLoading()
    }
```

也可使用 `HttpCallback` 统一处理：

```kotlin
client.get(url)
    .callback(HttpCallback.create(
        onSuccess = { code, body -> handleSuccess(body) },
        onFailure = { code, error -> handleError(error) }
    ))
    .execute()
```

### 3.5 请求取消

```kotlin
val request = client.get("https://api.example.com/slow")
    .onFailure { code, error ->
        // 取消后会触发 onFailure，code=0, error="Canceled"
        if (code == 0 && error == "Canceled") {
            println("请求已被取消")
        }
    }

request.execute()

// 取消请求
request.cancel()
```

支持所有请求类型：Get、Post、Put、Delete、Download、Sse、WebSocket。

### 3.6 关闭连接

```kotlin
// 启用 keep-alive 时，标记响应完成后关闭连接
client.get(url).closeConnection(true)
```

### 3.7 RequestBuilder 通用方法详解

以下为 `RequestBuilder<T>` 接口的全部方法，适用于 GetRequest、PostRequest、PutRequest、DeleteRequest、DownloadRequest、SseRequest。

#### 请求头

**`header(name: String, value: String): T`**  

| 项目 | 说明 |
|------|------|
| 功能 | 添加单个 HTTP 请求头。相同 name 的请求头会追加（不会覆盖已有值） |
| 参数 | `name: String` — 请求头名称，如 `"Authorization"`；`value: String` — 请求头值，如 `"Bearer token123"` |
| 返回值 | `T` — 当前请求实例，用于链式调用 |
| 使用场景 | 设置认证令牌、Content-Type、Accept 等 |

**`headers(headers: Map<String, String>): T`**  

| 项目 | 说明 |
|------|------|
| 功能 | 批量添加 HTTP 请求头 |
| 参数 | `headers: Map<String, String>` — 请求头键值对集合 |
| 返回值 | `T` — 当前请求实例，用于链式调用 |

#### 查询参数

**`query(name: String, value: String): T`**  

| 项目 | 说明 |
|------|------|
| 功能 | 添加单个 URL 查询参数。所有 `query()` 设置的参数会在执行时拼接到 URL 末尾 |
| 参数 | `name: String` — 参数名；`value: String` — 参数值 |
| 返回值 | `T` — 当前请求实例，用于链式调用 |
| 注意 | 不会修改 `buildRequest()` 中的原始 URL，而是在构建 Request 时通过 `HttpUrl.Builder` 添加 |

**`queries(params: Map<String, String>): T`**  

| 项目 | 说明 |
|------|------|
| 功能 | 批量添加 URL 查询参数 |
| 参数 | `params: Map<String, String>` — 参数键值对集合 |
| 返回值 | `T` — 当前请求实例，用于链式调用 |

#### 标签

**`tag(tag: Any): T`**  

| 项目 | 说明 |
|------|------|
| 功能 | 为当前请求设置标签。标签会被带到 OkHttp 的 `Call` 上，可在拦截器 / 日志中识别请求；单个请求自身的取消用 `cancel()` |
| 参数 | `tag: Any` — 任意对象，通常用字符串（如 `"user_api"`）或 Class 对象（如 `MyActivity::class`） |
| 返回值 | `T` — 当前请求实例，用于链式调用 |
| 使用场景 | 批量取消、请求分组、请求标识 |

#### 连接控制

**`closeConnection(close: Boolean = true): T`**  

| 项目 | 说明 |
|------|------|
| 功能 | 设置响应完成后是否关闭 TCP 连接（仅对 keep-alive 连接有效） |
| 参数 | `close: Boolean` — `true` 在响应完成后添加 `Connection: close` 头 |
| 默认值 | `false`（使用 keep-alive） |
| 返回值 | `T` — 当前请求实例，用于链式调用 |

#### 回调监听

**`onStart(block: () -> Unit): T`**  

| 项目 | 说明 |
|------|------|
| 功能 | 设置请求开始前的回调。在请求执行前立即触发 |
| 参数 | `block: () -> Unit` — 无参回调 |
| 返回值 | `T` — 当前请求实例，用于链式调用 |
| 使用场景 | 显示 Loading 动画、打点统计 |

**`onSuccess(block: (Int, String) -> Unit): T`**  

| 项目 | 说明 |
|------|------|
| 功能 | 设置请求成功的回调。默认 HTTP 状态码为 `200..299` 时触发（可用 `successCodes` / `successWhen` / `strictSuccess` 调整） |
| 参数 | `block: (Int, String) -> Unit` — 两个参数：`code`（HTTP 状态码）、`body`（完整响应体字符串） |
| 返回值 | `T` — 当前请求实例，用于链式调用 |

**`onFailure(block: (Int, String) -> Unit): T`**  

| 项目 | 说明 |
|------|------|
| 功能 | 设置请求失败的回调。在网络异常、服务器错误（5xx）、请求被取消时触发 |
| 参数 | `block: (Int, String) -> Unit` — 两个参数：`code`（状态码，请求未发出时为 0）、`error`（错误描述） |
| 返回值 | `T` — 当前请求实例，用于链式调用 |

**`onComplete(block: () -> Unit): T`**  

| 项目 | 说明 |
|------|------|
| 功能 | 设置请求完成的回调。无论成功或失败，在 `onSuccess`/`onFailure` 之后触发 |
| 参数 | `block: () -> Unit` — 无参回调 |
| 返回值 | `T` — 当前请求实例，用于链式调用 |
| 使用场景 | 隐藏 Loading、释放资源 |

**`callback(callback: HttpCallback): T`**  

| 项目 | 说明 |
|------|------|
| 功能 | 使用 `HttpCallback` 对象统一处理成功/失败回调 |
| 参数 | `callback: HttpCallback` — 包含 `onSuccess` 和 `onFailure` 的接口 |
| 返回值 | `T` — 当前请求实例，用于链式调用 |
| 注意 | 与 `onSuccess`/`onFailure` 同时使用时，回调先执行，再执行 `callback` |

#### 执行与取消

**`execute(): Unit`**  

| 项目 | 说明 |
|------|------|
| 功能 | **执行 HTTP 请求**。在共享线程池中异步执行，通过回调通知结果 |
| 参数 | 无 |
| 返回值 | `Unit`（无） |
| 注意 | 同一请求实例只能调用一次 `execute()`。如需重试请创建新请求 |
| 调用后 | 自动创建 OkHttp `Call` 并放入 `currentCall`，可通过 `cancel()` 取消 |

**`cancel(): Unit`**  

| 项目 | 说明 |
|------|------|
| 功能 | **取消正在执行的请求**。如果请求已执行（`execute()` 已调用），取消 OkHttp Call；如果还未执行，标记为已取消 |
| 参数 | 无 |
| 返回值 | `Unit`（无） |
| 注意 | 取消后会触发 `onFailure(code=0, error="Canceled")`。取消后不可恢复，需创建新请求 |

---

## 4. GET 请求

### 4.1 基本 GET

```kotlin
client.get("https://api.example.com/users")
    .header("Authorization", "Bearer xxx")
    .query("page", "1")
    .query("limit", "20")
    .onSuccess { code, body ->
        println("状态码: $code")
        println("响应体: $body")
    }
    .onFailure { code, error ->
        println("错误: $error")
    }
    .execute()
```

### 4.2 流式响应

对大文件响应使用流式读取，避免一次性加载到内存：

```kotlin
client.get("https://example.com/large-file.zip")
    .stream(true)
    .onDataChunk { bytes, isLast ->
        // bytes: ByteArray — 当前数据块（8KB）
        // isLast: Boolean — 是否为最后一帧
        fileOutputStream.write(bytes)
        if (isLast) {
            fileOutputStream.close()
            println("下载完成")
        }
    }
    .onSuccess { code, body ->
        // 流式模式下 body 为空字符串
        println("状态码: $code")
    }
    .execute()
```

### 4.3 转换为 SSE

```kotlin
// 将 GET 请求转为 SSE 连接
client.get("https://api.example.com/events")
    .asSse()
    .onEvent { data ->
        println("SSE 数据: $data")
    }
    .onClosed {
        println("SSE 连接关闭")
    }
    .execute()
```

### 4.4 完整示例

```kotlin
data class User(val id: Int, val name: String, val email: String)

fun fetchUsers(page: Int, token: String) {
    client.get("https://api.example.com/users")
        .header("Authorization", "Bearer $token")
        .query("page", page.toString())
        .query("limit", "50")
        .tag("fetch_users")
        .onStart {
            showLoading()
        }
        .onSuccess { code, body ->
            val users = Gson().fromJson(body, Array<User>::class.java)
            updateUserList(users)
        }
        .onFailure { code, error ->
            when (code) {
                401 -> navigateToLogin()
                403 -> showPermissionDenied()
                404 -> showEmptyState()
                else -> showError("请求失败: $error")
            }
        }
        .onComplete {
            hideLoading()
        }
        .execute()
}
```

---

## 5. POST 请求

POST 请求体优先级：自定义 MultipartBody > DSL MultipartBuilder > 文件列表 > JSON > 表单。

设置 JSON 时自动清除 multipart 状态；设置文件/multipart 时自动清除 JSON body。

### 5.1 表单提交

```kotlin
client.post("https://api.example.com/login")
    .field("username", "admin")
    .field("password", "123456")
    .field("remember", "true")
    .onSuccess { code, body ->
        println("登录成功")
    }
    .execute()

// 批量表单字段
client.post("https://api.example.com/register")
    .fields(mapOf(
        "username" to "alice",
        "email" to "alice@example.com",
        "password" to "secure123"
    ))
    .execute()
```

### 5.2 JSON 提交

四种方式：

```kotlin
// 方式一：原始 JSON 字符串（需合法 JSON）
client.post("https://api.example.com/data")
    .json("""{"name": "Alice", "age": 30, "active": true}""")
    .execute()

// 方式二：Map 自动转 JSON
client.post("https://api.example.com/data")
    .json(mapOf(
        "name" to "Alice",
        "age" to 30,
        "tags" to listOf("dev", "admin")
    ))
    .execute()

// 方式三：data class（反射读取字段）
data class CreateUserRequest(
    val name: String,
    val email: String,
    val role: String
)

client.post("https://api.example.com/users")
    .json(CreateUserRequest(
        name = "Alice",
        email = "alice@example.com",
        role = "admin"
    ))
    .execute()

// 方式四：任意对象（反射所有 declaredFields）
client.post("https://api.example.com/users")
    .json(userObject)
    .execute()
```

### 5.3 文件上传

```kotlin
// 单文件（上传文件名 = 本地文件名）
client.post("https://api.example.com/upload")
    .field("description", "My vacation photo")
    .file("image", File("/DCIM/photo.jpg"))
    .execute()

// 指定 MIME 类型
client.post("https://api.example.com/upload")
    .file("image", File("/path/photo.jpg"), "image/jpeg".toMediaType())
    .execute()

// 指定上传文件名（不同于本地文件名）
client.post("https://api.example.com/upload")
    .file("avatar", "profile_pic.jpg", File("/tmp/cached_avatar"))
    .execute()

// 指定文件名 + MIME 类型
client.post("https://api.example.com/upload")
    .file("document", "report.pdf", File("/tmp/report_v2.pdf"), "application/pdf".toMediaType())
    .execute()

// 多文件上传
client.post("https://api.example.com/upload")
    .file("file1", File("/path/a.txt"))
    .file("file2", File("/path/b.png"), "image/png".toMediaType())
    .file("file3", "custom_name.doc", File("/path/c.doc"), "application/msword".toMediaType())
    .field("note", "Batch upload")
    .execute()
```

### 5.4 字节数组上传

```kotlin
client.post("https://api.example.com/upload")
    .bytes("file", "data.bin", byteArrayOf(0x00, 0x01, 0x02))
    .execute()
```

### 5.5 自定义 MultipartBody

```kotlin
val multipartBody = MultipartBody.Builder()
    .setType(MultipartBody.FORM)
    .addFormDataPart("name", "test")
    .addFormDataPart("file", "photo.jpg",
        File("/path/photo.jpg").asRequestBody("image/jpeg".toMediaType()))
    .build()

client.post("https://api.example.com/upload")
    .multipart(multipartBody)
    .execute()
```

### 5.6 DSL 构建 Multipart

```kotlin
client.post("https://api.example.com/upload")
    .multipart {
        field("name", "test")
        field("category", "photo")

        // 文件（自动 MIME 类型）
        file("avatar", "photo.jpg", File("/path/photo.jpg"))

        // 文件（指定 MIME 类型）
        file("document", "report.pdf", File("/path/report.pdf"), "application/pdf".toMediaType())

        // 文件（上传进度监听）
        file("video", "clip.mp4", File("/path/video.mp4"), uploadProgressListener)

        // 字节数组
        bytes("metadata", "info.json", """{"key":"value"}""".toByteArray(), "application/json".toMediaType())
    }
    .uploadProgress(globalProgressListener) // 全局进度监听
    .execute()
```

DSL 可用的 `MultipartBuilder` 方法：

```kotlin
interface MultipartBuilder {
    fun field(name: String, value: String)
    fun file(name: String, filename: String, file: File, mediaType: MediaType? = null)
    fun file(name: String, filename: String, file: File, listener: ProgressListener)
    fun bytes(name: String, filename: String, bytes: ByteArray, mediaType: MediaType? = null)
}
```

### 5.7 上传进度监听

```kotlin
// 单个文件进度
client.post("https://api.example.com/upload")
    .file("video", File("/path/video.mp4"), object : ProgressListener {
        override fun onProgress(current: Long, total: Long, done: Boolean) {
            val percent = if (total > 0) current * 100 / total else 0
            runOnUiThread { progressBar.progress = percent.toInt() }
        }

        override fun onSpeed(bytesPerSecond: Long) {
            val speedStr = HttpUtils.formatFileSize(bytesPerSecond)
            runOnUiThread { textSpeed.text = "$speedStr/s" }
        }

        override fun onRemainingTime(remainingSeconds: Long) {
            runOnUiThread { textEta.text = "剩余 ${remainingSeconds} 秒" }
        }
    })
    .execute()

// 全局进度监听（所有文件共享同一个监听器，需注意回调中的 current/total 是累计值）
client.post("https://api.example.com/upload")
    .file("file1", File("/path/a.txt"))
    .file("file2", File("/path/b.png"), progressListener)
    .uploadProgress(object : ProgressListener {
        override fun onProgress(current: Long, total: Long, done: Boolean) {
            // 所有文件的总上传进度
        }
    })
    .execute()

// 使用工厂方法创建
val listener = ProgressListener.create { current, total, done ->
    println("$current / $total ${if (done) "完成" else ""}")
}
```

### 5.8 完整示例

```kotlin
data class PostArticleRequest(
    val title: String,
    val content: String,
    val tags: List<String>
)

data class ArticleResponse(
    val id: Int,
    val title: String,
    val createdAt: String
)

fun createArticle(title: String, content: String, tags: List<String>, imageFile: File?) {
    val request = client.post("https://api.example.com/articles")
        .header("Authorization", "Bearer $token")
        .tag("create_article")
        .onStart {
            showLoading("发布中...")
        }
        .onSuccess { code, body ->
            val response = Gson().fromJson(body, ArticleResponse::class.java)
            showSuccess("文章已发布，ID: ${response.id}")
        }
        .onFailure { code, error ->
            when (code) {
                401 -> redirectLogin()
                422 -> showValidationError(error)
                else -> showError("发布失败: $error")
            }
        }
        .onComplete {
            hideLoading()
        }

    if (imageFile != null) {
        // 带图片上传
        request.field("title", title)
            .field("content", content)
            .file("image", imageFile, "image/jpeg".toMediaType())
    } else {
        // 纯 JSON
        request.json(PostArticleRequest(title, content, tags))
    }

    request.execute()
}
```

### 5.9 PostRequest 方法详解

`PostRequest` 继承 `RequestBuilder<PostRequest>`，因此也支持所有通用方法。以下是 POST 专用方法。

**`field(name: String, value: String): PostRequest`**  

| 项目 | 说明 |
|------|------|
| 功能 | 添加表单字段。当请求体为 `application/x-www-form-urlencoded` 或 multipart 时使用 |
| 参数 | `name: String` — 字段名；`value: String` — 字段值 |
| 返回值 | `PostRequest` — 当前请求实例，用于链式调用 |

**`fields(fields: Map<String, String>): PostRequest`**  

| 项目 | 说明 |
|------|------|
| 功能 | 批量添加表单字段 |
| 参数 | `fields: Map<String, String>` — 字段键值对集合 |
| 返回值 | `PostRequest` — 当前请求实例，用于链式调用 |

**`json(json: String): PostRequest`**  

| 项目 | 说明 |
|------|------|
| 功能 | 设置 JSON 请求体（字符串形式）。内部验证 JSON 合法性，非法时抛出 `IllegalArgumentException`。设置 JSON 时会自动清除 multipart 状态 |
| 参数 | `json: String` — 合法 JSON 字符串 |
| 返回值 | `PostRequest` — 当前请求实例，用于链式调用 |
| 抛出 | `IllegalArgumentException` — 如果 JSON 不合法 |

**`json(body: Any): PostRequest`**  

| 项目 | 说明 |
|------|------|
| 功能 | 设置 JSON 请求体（对象形式）。自动将对象转为 JSON 字符串。支持：`String`（直接验证）、`Map<*,*>`（转 JSONObject）、任意对象（反射读取 declaredFields） |
| 参数 | `body: Any` — 任意对象 |
| 返回值 | `PostRequest` — 当前请求实例，用于链式调用 |
| 抛出 | `IllegalArgumentException` — 如果 String 类型的 JSON 不合法 |

**`file(name: String, file: File, mediaType: MediaType? = null): PostRequest`**  

| 项目 | 说明 |
|------|------|
| 功能 | 添加上传文件（上传文件名 = `file.name`）。设置文件会自动清除 JSON body。多个文件可多次调用 |
| 参数 | `name: String` — 表单字段名；`file: File` — 文件对象；`mediaType: MediaType?` — MIME 类型，`null` 时使用 `application/octet-stream` |
| 返回值 | `PostRequest` — 当前请求实例，用于链式调用 |

**`file(name: String, file: File, listener: ProgressListener): PostRequest`**  

| 项目 | 说明 |
|------|------|
| 功能 | 添加上传文件并监听该文件的上传进度。上传文件名 = `file.name` |
| 参数 | `name: String` — 表单字段名；`file: File` — 文件对象；`listener: ProgressListener` — 进度监听器 |
| 返回值 | `PostRequest` — 当前请求实例，用于链式调用 |

**`file(name: String, filename: String, file: File, mediaType: MediaType? = null): PostRequest`**  

| 项目 | 说明 |
|------|------|
| 功能 | 添加上传文件并**指定上传文件名**（可不同于本地文件名） |
| 参数 | `name: String` — 表单字段名；`filename: String` — 服务端看到的文件名；`file: File` — 本地文件对象；`mediaType: MediaType?` — MIME 类型，`null` 时使用 `application/octet-stream` |
| 返回值 | `PostRequest` — 当前请求实例，用于链式调用 |

**`file(name: String, filename: String, file: File, listener: ProgressListener): PostRequest`**  

| 项目 | 说明 |
|------|------|
| 功能 | 指定上传文件名并监听上传进度 |
| 参数 | `name: String` — 表单字段名；`filename: String` — 服务端看到的文件名；`file: File` — 本地文件对象；`listener: ProgressListener` — 进度监听器 |
| 返回值 | `PostRequest` — 当前请求实例，用于链式调用 |

**`bytes(name: String, filename: String, bytes: ByteArray): PostRequest`**  

| 项目 | 说明 |
|------|------|
| 功能 | 上传字节数组作为文件。设置 bytes 会自动清除 JSON body |
| 参数 | `name: String` — 表单字段名；`filename: String` — 文件名；`bytes: ByteArray` — 字节数组 |
| 返回值 | `PostRequest` — 当前请求实例，用于链式调用 |

**`multipart(body: MultipartBody): PostRequest`**  

| 项目 | 说明 |
|------|------|
| 功能 | 直接设置自定义的 `MultipartBody` 作为请求体。优先级最高 |
| 参数 | `body: MultipartBody` — 已构建好的 MultipartBody 实例 |
| 返回值 | `PostRequest` — 当前请求实例，用于链式调用 |

**`multipart(block: MultipartBuilder.() -> Unit): PostRequest`**  

| 项目 | 说明 |
|------|------|
| 功能 | 通过 DSL 构建 Multipart 请求体。在 lambda 中使用 `MultipartBuilder` 的方法构建 multipart 数据 |
| 参数 | `block: MultipartBuilder.() -> Unit` — DSL 构建块 |
| 返回值 | `PostRequest` — 当前请求实例，用于链式调用 |
| 示例 | `multipart { field("name", "test"); file("file", "a.txt", File("/a.txt")) }` |

**`uploadProgress(listener: ProgressListener): PostRequest`**  

| 项目 | 说明 |
|------|------|
| 功能 | 设置全局上传进度监听器（用于所有文件的总进度）。每个文件如果单独设置了 `file(..., listener)`，则该文件的进度监听优先 |
| 参数 | `listener: ProgressListener` — 全局进度监听器 |
| 返回值 | `PostRequest` — 当前请求实例，用于链式调用 |

**请求体优先级（从高到低）：**
1. `multipart(body: MultipartBody)` — 自定义 MultipartBody
2. `multipart { ... }` — DSL 构建的 MultipartBuilder
3. `file(...)` — 文件列表（自动构建 MultipartBody）
4. `json(...)` — JSON 请求体
5. `field(...)` / `fields(...)` — 表单请求体（`application/x-www-form-urlencoded`）

---

## 6. PUT 请求

### 6.1 JSON 请求体

```kotlin
// 原始 JSON
client.put("https://api.example.com/users/1")
    .json("""{"name": "Bob", "email": "bob@example.com"}""")
    .execute()

// Map 自动转 JSON
client.put("https://api.example.com/users/1")
    .json(mapOf("name" to "Bob", "email" to "bob@example.com"))
    .execute()

// 任意对象
data class UpdateUser(val name: String, val email: String?)
client.put("https://api.example.com/users/1")
    .json(UpdateUser("Bob", null))
    .execute()
```

### 6.2 表单请求体

```kotlin
client.put("https://api.example.com/users/1")
    .field("name", "Bob")
    .field("email", "bob@example.com")
    .execute()
```

### 6.3 完整示例

```kotlin
fun updateUserProfile(userId: Int, name: String, bio: String) {
    client.put("https://api.example.com/users/$userId")
        .header("Authorization", "Bearer $token")
        .json(mapOf(
            "name" to name,
            "bio" to bio
        ))
        .onSuccess { code, body ->
            println("个人信息更新成功")
        }
        .onFailure { code, error ->
            when (code) {
                404 -> showError("用户不存在")
                409 -> showError("数据冲突，请刷新后重试")
                else -> showError("更新失败: $error")
            }
        }
        .execute()
}
```

---

## 7. DELETE 请求

### 7.1 无请求体

```kotlin
client.delete("https://api.example.com/users/1")
    .header("Authorization", "Bearer $token")
    .execute()
```

### 7.2 带 JSON 请求体

```kotlin
client.delete("https://api.example.com/users/1")
    .json("""{"reason": "User requested deletion", "confirmed": true}""")
    .execute()

// 使用 Map
client.delete("https://api.example.com/users/1")
    .json(mapOf(
        "reason" to "inactive",
        "confirmed" to true
    ))
    .execute()
```

### 7.3 完整示例

```kotlin
fun deleteArticle(articleId: Int) {
    client.delete("https://api.example.com/articles/$articleId")
        .header("Authorization", "Bearer $token")
        .tag("delete_article")
        .onSuccess { code, body ->
            showSnackbar("文章已删除")
            refreshList()
        }
        .onFailure { code, error ->
            when (code) {
                404 -> showError("文章不存在")
                403 -> showError("无权删除")
                else -> showError("删除失败: $error")
            }
        }
        .execute()
}
```

---

## 8. 文件下载

### 8.1 基本下载

```kotlin
client.download("https://example.com/file.zip")
    .to(File(getExternalFilesDir(null), "downloads/file.zip"))
    .onStart {
        showDownloadNotification()
    }
    .progress(object : ProgressListener {
        override fun onProgress(current: Long, total: Long, done: Boolean) {
            val percent = if (total > 0) current * 100 / total else 0
            updateNotificationProgress(percent.toInt())
        }

        override fun onSpeed(bytesPerSecond: Long) {
            val speed = HttpUtils.formatFileSize(bytesPerSecond)
            updateNotificationText("$speed/s")
        }

        override fun onRemainingTime(seconds: Long) {
            updateNotificationEta("${seconds}秒")
        }
    })
    .onSuccess { code, body ->
        showNotification("下载完成")
    }
    .execute()

// 简化进度
client.download("https://example.com/file.zip")
    .to("/downloads/file.zip")
    .onProgress { current, total, done ->
        val percent = current * 100 / total
        progressBar.progress = percent.toInt()
    }
    .execute()
```

### 8.2 断点续传

```kotlin
client.download("https://example.com/large.zip")
    .to("/downloads/large.zip")
    .resume(true)  // 启用断点续传（默认关闭）

// 注意：需要服务端支持 Range 请求头；服务器必须返回 206，
// 若忽略 Range 返回 200，请求会失败并保留原文件。
```

### 8.3 多线程下载

```kotlin
// 4 线程下载
client.download("https://example.com/large.zip")
    .to("/downloads/large.zip")
    .multiThread(4)
    .execute()

// 使用 CPU 核心数（显式开启多连接）
client.download("https://example.com/large.zip")
    .to("/downloads/large.zip")
    .multiThread() // 零参重载 = Runtime.getRuntime().availableProcessors()
    .execute()
```

> 不调用 `multiThread(...)` 时默认是**单连接**（D4）；`multiThread()` 零参才会按 CPU 核心数开启多分片。

### 8.4 速度限制

```kotlin
// 限制下载速度为 1 MB/s
client.download("https://example.com/file.zip")
    .to("/downloads/file.zip")
    .speedLimit(1024 * 1024) // 1024 KB/s
    .execute()
```

### 8.5 MD5 校验

下载完成后自动校验文件 MD5，不匹配时抛出异常：

```kotlin
client.download("https://example.com/file.zip")
    .to("/downloads/file.zip")
    .verifyMd5("a1b2c3d4e5f6a7b8c9d0e1f2a3b4c5d6")
    .onSuccess { code, body ->
        println("下载完成，MD5 校验通过")
    }
    .onFailure { code, error ->
        if (error.contains("MD5 mismatch")) {
            showError("文件校验失败，请重新下载")
        }
    }
    .execute()
```

### 8.6 覆盖策略

```kotlin
// 覆盖已存在文件（默认不覆盖；overwrite() 零参等价于 overwrite(true)）
client.download("https://example.com/file.zip")
    .to("/downloads/file.zip")
    .overwrite(true)
    .execute()

// 不覆盖，文件存在时跳过
client.download("https://example.com/file.zip")
    .to("/downloads/file.zip")
    .overwrite(false)
    .execute()
```

### 8.7 完整示例

```kotlin
fun downloadVideo(url: String, fileName: String) {
    val targetFile = File(getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS), fileName)

    client.download(url)
        .to(targetFile)
        .resume(true)
        .multiThread(4)
        .speedLimit(5 * 1024 * 1024) // 5 MB/s
        .overwrite(false)
        .onStart {
            downloadId = showForegroundNotification("准备下载...")
        }
        .progress(object : ProgressListener {
            override fun onProgress(current: Long, total: Long, done: Boolean) {
                val percent = if (total > 0) (current * 100 / total).toInt() else 0
                updateNotificationProgress(downloadId, percent)

                if (done) {
                    cancelNotification(downloadId)
                    showToast("下载完成")
                }
            }

            override fun onSpeed(bps: Long) {
                updateNotificationText(downloadId, "${HttpUtils.formatFileSize(bps)}/s")
            }

            override fun onRemainingTime(seconds: Long) {
                val min = seconds / 60
                val sec = seconds % 60
                updateNotificationEta(downloadId, "剩余 ${min}分${sec}秒")
            }
        })
        .onSuccess { code, body ->
            // 下载成功，文件已在 targetFile
            notifyDownloadComplete(targetFile)
        }
        .onFailure { code, error ->
            if (code == 0 && error == "Canceled") {
                // 用户取消，删除临时文件
                targetFile.delete()
            } else {
                showError("下载失败: $error")
            }
        }
        .execute()
}
```

### 8.8 DownloadRequest 方法详解

`DownloadRequest` 继承 `RequestBuilder<DownloadRequest>`，因此也支持所有通用方法（`header`、`query`、`tag`、`onSuccess` 等）。以下是下载专用方法。

**`to(file: File): DownloadRequest`**  

| 项目 | 说明 |
|------|------|
| 功能 | 设置下载文件的保存位置 |
| 参数 | `file: File` — 目标文件对象。如果父目录不存在，会自动创建 |
| 返回值 | `DownloadRequest` — 当前请求实例 |
| 使用场景 | `to(File(getExternalFilesDir(null), "downloads/file.zip"))` |

**`to(path: String): DownloadRequest`**  

| 项目 | 说明 |
|------|------|
| 功能 | 通过字符串路径设置下载文件的保存位置，内部创建 `File(path)` |
| 参数 | `path: String` — 目标文件路径 |
| 返回值 | `DownloadRequest` — 当前请求实例 |
| 示例 | `to("/downloads/file.zip")` |

**`resume(enabled: Boolean = true): DownloadRequest`**  

| 项目 | 说明 |
|------|------|
| 功能 | 设置是否启用断点续传。启用后如果目标文件已存在部分内容，自动发送 `Range` 请求头从断点处继续下载 |
| 参数 | `enabled: Boolean` — `true` 启用，`false` 禁用 |
| 默认值 | `false`（不调用 `resume()` 时不启用；`resume()` 零参等价于 `resume(true)`） |
| 返回值 | `DownloadRequest` — 当前请求实例 |
| 注意 | 需要服务端支持 `Accept-Ranges` 和 `Range` 请求头；必须返回 `206` |

**`multiThread(threadCount: Int = Runtime.getRuntime().availableProcessors()): DownloadRequest`**  

| 项目 | 说明 |
|------|------|
| 功能 | 设置多线程下载的线程数。将文件分成多个块并行下载，提高下载速度 |
| 参数 | `threadCount: Int` — 线程数；零参重载使用 CPU 核心数，不调用 `multiThread(...)` 时默认 1（单连接） |
| 返回值 | `DownloadRequest` — 当前请求实例 |
| 注意 | 多线程下载需要服务端支持 Range 请求。线程数并非越大越好，建议 4-8 之间 |

**`progress(listener: ProgressListener): DownloadRequest`**  

| 项目 | 说明 |
|------|------|
| 功能 | 设置下载进度监听器。回调中包含已下载字节数、总字节数、是否完成、速度、剩余时间 |
| 参数 | `listener: ProgressListener` — 进度监听器接口 |
| 返回值 | `DownloadRequest` — 当前请求实例 |

**`onProgress(block: (Long, Long, Boolean) -> Unit): DownloadRequest`**  

| 项目 | 说明 |
|------|------|
| 功能 | 简化版的进度回调，仅关注 `current`、`total`、`done` 三个核心值 |
| 参数 | `block: (Long, Long, Boolean) -> Unit` — `current`（已下载）、`total`（总大小）、`done`（是否完成） |
| 返回值 | `DownloadRequest` — 当前请求实例 |
| 使用场景 | 只需要进度百分比时使用 |

**`speedLimit(bytesPerSecond: Long): DownloadRequest`**  

| 项目 | 说明 |
|------|------|
| 功能 | 设置下载速度限制，避免占用全部带宽影响其他应用 |
| 参数 | `bytesPerSecond: Long` — 每秒最大字节数 |
| 返回值 | `DownloadRequest` — 当前请求实例 |
| 示例 | `speedLimit(1024 * 1024)` — 限制为 1 MB/s |

**`verifyMd5(md5: String): DownloadRequest`**  

| 项目 | 说明 |
|------|------|
| 功能 | 设置期望的 MD5 值。下载完成后自动计算文件 MD5 并与期望值比对，不匹配时调用 `onFailure` |
| 参数 | `md5: String` — 32 位十六进制 MD5 字符串 |
| 返回值 | `DownloadRequest` — 当前请求实例 |
| 注意 | MD5 校验会增加文件读取开销 |

**`overwrite(overwrite: Boolean = true): DownloadRequest`**  

| 项目 | 说明 |
|------|------|
| 功能 | 设置是否覆盖已存在的文件 |
| 参数 | `overwrite: Boolean` — `true` 覆盖，`false` 跳过 |
| 默认值 | `false`（不调用 `overwrite()` 时不覆盖；`overwrite()` 零参等价于 `overwrite(true)`） |
| 返回值 | `DownloadRequest` — 当前请求实例 |
| 注意 | `resume=true` 时续传优先，不会先删除已有文件 |

---

## 9. SSE (Server-Sent Events)

### 9.1 基本使用

```kotlin
client.sse("https://api.example.com/events")
    .header("Authorization", "Bearer $token")
    .onEvent { data ->
        // 每次收到 data: 开头的行时触发
        println("收到事件: $data")
    }
    .onClosed {
        // 连接关闭时触发
        println("SSE 连接关闭")
    }
    .execute()
```

SSE 解析规则：
- 以 `data:` 开头的行提取内容
- 空行表示事件结束
- `[DONE]` 标记表示流结束
- 非 data 行（如 `event:`、`id:`、`retry:`）默认忽略，仅通知 data 内容

### 9.2 自动重连

```kotlin
client.sse("https://api.example.com/events")
    .onEvent { data ->
        parseAndHandleEvent(data)
    }
    // 最多重试 5 次，每次间隔 2 秒
    .reconnect(maxRetries = 5, retryInterval = 2000)
    // .reconnect() // 默认 maxRetries=3, retryInterval=3000
    .execute()
```

### 9.3 从 GET 转换

```kotlin
// 通过 GET 请求的 asSse() 转换为 SSE
client.get("https://api.example.com/events")
    .asSse()
    .onEvent { data -> handleEvent(data) }
    .onClosed { println("closed") }
    .execute()
```

### 9.4 完整示例

```kotlin
fun connectNotificationStream() {
    client.sse("https://api.example.com/notifications/stream")
        .header("Authorization", "Bearer $token")
        .query("since", lastEventId.toString())
        .tag("notification_stream")
        .reconnect(maxRetries = -1, retryInterval = 3000) // -1 无限重试
        .onEvent { data ->
            try {
                val notification = JSONObject(data)
                when (notification.getString("type")) {
                    "message" -> showNewMessage(notification)
                    "like" -> showLikeNotification(notification)
                    "follow" -> showFollowNotification(notification)
                }
            } catch (e: Exception) {
                Log.e("SSE", "解析失败: ${e.message}")
            }
        }
        .onClosed {
            // 服务器关闭连接时触发重连
            println("SSE 连接被服务器关闭，将自动重连")
        }
        .onSuccess { code, _ ->
            println("SSE 连接建立成功，状态码: $code")
        }
        .onFailure { code, error ->
            if (code == 401) {
                refreshToken()
            }
        }
        .execute()
}
```

---

## 10. WebSocket

### 10.1 基本连接

```kotlin
val ws = client.webSocket("wss://echo.example.com")
    .header("Origin", "https://example.com")
    .onOpen { webSocket ->
        println("WebSocket 连接已建立")
    }
    .onMessage { data ->
        println("收到文本消息: $data")
    }
    .onFailure { error, response ->
        println("WebSocket 错误: ${error.message}")
    }
    .connect()
```

### 10.2 发送消息

```kotlin
val ws = client.webSocket("wss://chat.example.com")
    .onOpen { socket ->
        // 连接成功时发送消息
        socket.send("Hello!")
    }
    .connect()

// 连接后的任意时刻发送
ws.send("How are you?")
ws.send(ByteString.encodeUtf8("binary data"))

// 返回值 Boolean 表示消息是否入队成功
val sent: Boolean = ws.send("ping")
```

### 10.3 接收消息

```kotlin
client.webSocket("wss://echo.example.com")
    .onMessage { data ->
        // String 文本消息
        println("文本: $data")
    }
    .onMessageBytes { bytes ->
        // ByteString 二进制消息
        println("二进制: ${bytes.size} bytes")
    }
    .connect()
```

### 10.4 自动重连

```kotlin
// 无限重试（默认 maxRetries=-1，retryInterval=5000ms）
client.webSocket("wss://example.com")
    .reconnect(maxRetries = -1, retryInterval = 5000)
    .connect()

// 最多重试 10 次，每次间隔 3 秒
client.webSocket("wss://example.com")
    .reconnect(maxRetries = 10, retryInterval = 3000)
    .connect()

// 不重试
client.webSocket("wss://example.com")
    .reconnect(maxRetries = 0, retryInterval = 5000)
    .connect()
```

重连策略：
- 连接意外断开（`onClosed` 或 `onFailure`）时触发
- 主动调用 `close()` 不会触发重连
- 重连间隔固定为 `retryInterval` 毫秒
- `maxRetries = -1` 时无限重试

### 10.5 连接前消息缓冲

连接尚未建立时的 `send()` 调用不会丢失——消息会被缓存，连接建立后按序发送：

```kotlin
val ws = client.webSocket("wss://example.com")
    .connect()

// 连接可能尚未建立，消息会自动缓冲
ws.send("message 1") // true
ws.send("message 2") // true

// 连接建立后，缓冲中的消息按序发送
```

### 10.6 关闭连接

```kotlin
// 默认 code=1000, reason="Normal closure"
ws.close()

// 指定状态码和原因
ws.close(1000, "Goodbye")
ws.close(1001, "Going away")

// 关闭后不再重连
```

### 10.7 完整示例

```kotlin
fun connectChatWebSocket(roomId: String, token: String): WebSocketRequest {
    val ws = client.webSocket("wss://chat.example.com/ws")
        .header("Authorization", "Bearer $token")
        .query("room", roomId)
        .tag("chat_ws_$roomId")
        .reconnect(maxRetries = -1, retryInterval = 3000)
        .onOpen { webSocket ->
            println("聊天室连接成功")
            // 发送上线消息
            webSocket.send("""{"type": "join", "room": "$roomId"}""")
        }
        .onMessage { data ->
            try {
                val msg = JSONObject(data)
                when (msg.getString("type")) {
                    "message" -> displayMessage(msg)
                    "system" -> showSystemNotice(msg.getString("content"))
                    "typing" -> showTypingIndicator(msg.getString("user"))
                }
            } catch (e: Exception) {
                Log.e("WS", "消息解析失败: ${e.message}")
            }
        }
        .onMessageBytes { bytes ->
            // 二进制消息（如语音片段）
            handleAudioChunk(bytes)
        }
        .onClosing { code, reason ->
            println("服务器准备关闭连接: $code $reason")
        }
        .onClosed { code, reason ->
            println("连接已关闭: $code $reason")
            showDisconnected()
        }
        .onFailure { error, response ->
            Log.e("WS", "WebSocket 错误", error)
            if (error.message?.contains("401") == true) {
                refreshToken()
            }
        }
        .connect()

    return ws
}

fun sendChatMessage(ws: WebSocketRequest, text: String) {
    val msgJson = """{"type": "message", "content": "$text"}"""
    if (!ws.send(msgJson)) {
        showError("消息发送失败")
    }
}

fun leaveRoom(ws: WebSocketRequest) {
    ws.close(1000, "Leaving room")
}
```

### 10.8 WebSocketRequest 方法详解

`WebSocketRequest` 是独立的接口（不继承 `RequestBuilder`），以下是全部方法。

`WebSocketRequest` 返回自身的方法（返回 `WebSocketRequest`）支持链式调用，但部分方法返回 `Boolean` 或 `Unit`。

#### 配置方法

**`header(name: String, value: String): WebSocketRequest`**  

| 项目 | 说明 |
|------|------|
| 功能 | 添加 WebSocket 握手时的 HTTP 请求头 |
| 参数 | `name: String` — 请求头名称；`value: String` — 请求头值 |
| 返回值 | `WebSocketRequest` — 当前实例，用于链式调用 |

**`headers(headers: Map<String, String>): WebSocketRequest`**  

| 项目 | 说明 |
|------|------|
| 功能 | 批量添加 WebSocket 握手请求头 |
| 参数 | `headers: Map<String, String>` — 请求头键值对集合 |
| 返回值 | `WebSocketRequest` — 当前实例，用于链式调用 |

**`query(name: String, value: String): WebSocketRequest`**  

| 项目 | 说明 |
|------|------|
| 功能 | 添加 WebSocket URL 的查询参数 |
| 参数 | `name: String` — 参数名；`value: String` — 参数值 |
| 返回值 | `WebSocketRequest` — 当前实例，用于链式调用 |

**`queries(params: Map<String, String>): WebSocketRequest`**  

| 项目 | 说明 |
|------|------|
| 功能 | 批量添加查询参数 |
| 参数 | `params: Map<String, String>` — 参数键值对 |
| 返回值 | `WebSocketRequest` — 当前实例，用于链式调用 |

**`tag(tag: Any): WebSocketRequest`**  

| 项目 | 说明 |
|------|------|
| 功能 | 设置标签，随请求带到 OkHttp `Call`，用于拦截器识别 |
| 参数 | `tag: Any` — 任意标签对象 |
| 返回值 | `WebSocketRequest` — 当前实例，用于链式调用 |

#### 事件监听

**`onOpen(block: (WebSocket) -> Unit): WebSocketRequest`**  

| 项目 | 说明 |
|------|------|
| 功能 | 设置 WebSocket 连接建立成功的回调。**此时才可安全发送消息** |
| 参数 | `block: (WebSocket) -> Unit` — OkHttp `WebSocket` 对象 |
| 返回值 | `WebSocketRequest` — 当前实例，用于链式调用 |

**`onMessage(block: (String) -> Unit): WebSocketRequest`**  

| 项目 | 说明 |
|------|------|
| 功能 | 设置收到文本消息的回调 |
| 参数 | `block: (String) -> Unit` — 收到的文本内容 |
| 返回值 | `WebSocketRequest` — 当前实例，用于链式调用 |

**`onMessageBytes(block: (ByteString) -> Unit): WebSocketRequest`**  

| 项目 | 说明 |
|------|------|
| 功能 | 设置收到二进制消息的回调 |
| 参数 | `block: (ByteString) -> Unit` — 收到的二进制数据 |
| 返回值 | `WebSocketRequest` — 当前实例，用于链式调用 |

**`onClosing(block: (Int, String) -> Unit): WebSocketRequest`**  

| 项目 | 说明 |
|------|------|
| 功能 | 设置收到服务器关闭帧的回调（正在关闭，尚未完全关闭） |
| 参数 | `block: (Int, String) -> Unit` — `code`（状态码）、`reason`（原因） |
| 返回值 | `WebSocketRequest` — 当前实例，用于链式调用 |

**`onClosed(block: (Int, String) -> Unit): WebSocketRequest`**  

| 项目 | 说明 |
|------|------|
| 功能 | 设置连接已关闭的回调 |
| 参数 | `block: (Int, String) -> Unit` — `code`（状态码）、`reason`（原因） |
| 返回值 | `WebSocketRequest` — 当前实例，用于链式调用 |

**`onFailure(block: (Throwable, Response?) -> Unit): WebSocketRequest`**  

| 项目 | 说明 |
|------|------|
| 功能 | 设置连接失败或异常断开的回调 |
| 参数 | `block: (Throwable, Response?) -> Unit` — `error`（异常）、`response`（可能为 null 的响应） |
| 返回值 | `WebSocketRequest` — 当前实例，用于链式调用 |

#### 重连

**`reconnect(maxRetries: Int = -1, retryInterval: Long = 5000): WebSocketRequest`**  

| 项目 | 说明 |
|------|------|
| 功能 | 配置断线自动重连。主动调用 `close()` 不会触发重连 |
| 参数 | `maxRetries: Int` — 最大重试次数，-1 为无限重试，0 为不重试；`retryInterval: Long` — 重连间隔（毫秒） |
| 默认值 | `maxRetries = -1`（无限重试），`retryInterval = 5000`（5 秒） |
| 返回值 | `WebSocketRequest` — 当前实例，用于链式调用 |

#### 连接控制

**`connect(): WebSocketRequest`**  

| 项目 | 说明 |
|------|------|
| 功能 | **发起 WebSocket 连接**。调用此方法后才开始握手。返回自身用于后续操作 |
| 参数 | 无 |
| 返回值 | `WebSocketRequest` — 当前实例（连接后仍可调用 `send()` 等方法） |
| 注意 | `connect()` 前调用 `send()` 会缓冲消息，连接建立后自动发送 |

**`send(text: String): Boolean`**  

| 项目 | 说明 |
|------|------|
| 功能 | 发送文本消息。如果连接尚未建立，消息会缓冲直到连接成功 |
| 参数 | `text: String` — 文本内容 |
| 返回值 | `Boolean` — 消息是否成功入队。如果连接已关闭或正在关闭，返回 `false` |

**`send(bytes: ByteString): Boolean`**  

| 项目 | 说明 |
|------|------|
| 功能 | 发送二进制消息 |
| 参数 | `bytes: ByteString` — 二进制数据 |
| 返回值 | `Boolean` — 消息是否成功入队 |

**`close(code: Int = 1000, reason: String = "Normal closure"): Boolean`**  

| 项目 | 说明 |
|------|------|
| 功能 | 主动关闭 WebSocket 连接。关闭后不再自动重连 |
| 参数 | `code: Int` — 关闭状态码（标准码：1000 正常关闭、1001 离开）；`reason: String` — 关闭原因 |
| 默认值 | `code = 1000`，`reason = "Normal closure"` |
| 返回值 | `Boolean` — 关闭消息是否成功发送 |

**`cancel(): Unit`**  

| 项目 | 说明 |
|------|------|
| 功能 | 取消 WebSocket 连接（强制断开），不再重连 |
| 参数 | 无 |
| 返回值 | `Unit`（无） |
| 与 `close()` 区别 | `close()` 发送关闭帧（优雅关闭），`cancel()` 直接断开 |

**`isConnected(): Boolean`**  

| 项目 | 说明 |
|------|------|
| 功能 | 检查当前 WebSocket 是否处于已连接状态 |
| 参数 | 无 |
| 返回值 | `Boolean` — `true` 已连接，`false` 未连接或已断开 |

---

## 11. 日志拦截器 LogCat

### 11.1 基本使用

```kotlin
val logCat = LogCat.builder()
    .logLevel(LogCat.LogLevel.DEBUG)
    .logTag("HttpUtils")
    .build()

// 添加到 HttpClient
val client = HttpClient.create {
    addInterceptor(logCat.getInterceptor(LogCat.InterceptorType.DETAILED))
}
```

### 11.2 日志级别

| 级别 | 说明 |
|------|------|
| `VERBOSE` | 全部输出 |
| `DEBUG` | 调试日志 |
| `INFO` | 信息日志 |
| `WARN` | 警告日志 |
| `ERROR` | 错误日志 |
| `ASSERT` | 断言日志 |
| `NONE` | 关闭日志 |

```kotlin
LogCat.builder()
    .logLevel(LogCat.LogLevel.INFO) // 仅打印 INFO 及以上级别
    .build()
```

### 11.3 拦截器类型

| 类型 | 输出内容 | 适用场景 |
|------|----------|----------|
| `BASIC` | URL、HTTP 方法、状态码、耗时 | 生产环境基础监控 |
| `DETAILED` | 头、body、耗时、请求/响应详情 | 开发调试 |
| `FILE_TRANSFER` | 文件大小、传输速度、进度 | 文件上传/下载场景 |

```kotlin
val basicLog = logCat.getInterceptor(LogCat.InterceptorType.BASIC)
val detailedLog = logCat.getInterceptor(LogCat.InterceptorType.DETAILED)
val fileLog = logCat.getInterceptor(LogCat.InterceptorType.FILE_TRANSFER)

val client = HttpClient.create {
    addInterceptor(detailedLog) // 开发时
    // addInterceptor(basicLog) // 发布时
}
```

### 11.4 JSON 格式化

```kotlin
LogCat.builder()
    .formatJson(true) // 自动缩进格式化 JSON body
    .build()
```

格式化效果：`{"name":"Alice","age":30}` → 带缩进的多行输出。

### 11.5 敏感数据屏蔽

```kotlin
LogCat.builder()
    .maskSensitiveData(true) // 屏蔽密码、token、secret 等敏感字段
    .build()
```

### 11.6 URL 过滤

```kotlin
// 白名单：仅打印匹配 URL 的日志
LogCat.builder()
    .urlWhitelist("api.example.com", "example.org")
    .build()

// 黑名单：屏蔽匹配 URL 的日志
LogCat.builder()
    .urlBlacklist("analytics.example.com")
    .build()
```

### 11.7 状态码过滤

```kotlin
// 仅打印指定状态码的日志
LogCat.builder()
    .statusCodeFilter(200, 201, 301, 302) // 仅打印这些状态码
    .build()
```

### 11.8 自定义日志回调

```kotlin
LogCat.builder()
    .logCallback { level, tag, message ->
        // 写入自定义日志文件
        logWriter.write("[$level] [$tag] $message")
    }
    .build()
```

### 11.9 完整示例

```kotlin
// 开发环境详细日志
val debugLogCat = LogCat.builder()
    .logLevel(LogCat.LogLevel.VERBOSE)
    .logTag("AppHTTP")
    .formatJson(true)
    .showThreadInfo(true)
    .maskSensitiveData(true)
    .urlWhitelist("api.example.com")
    .build()

// 生产环境简易日志
val releaseLogCat = LogCat.builder()
    .logLevel(LogCat.LogLevel.INFO)
    .logTag("AppHTTP")
    .build()

// 手动日志
val logger = LogCat.builder()
    .logTag("MyApp")
    .build()

logger.d("这是一个调试消息")
logger.i("服务器返回: $response")
logger.e("发生错误", exception)

// 在 Debug 构建中使用详细日志，Release 中使用基本日志
val interceptor = if (BuildConfig.DEBUG) {
    debugLogCat.getInterceptor(LogCat.InterceptorType.DETAILED)
} else {
    releaseLogCat.getInterceptor(LogCat.InterceptorType.BASIC)
}

val client = HttpClient.create {
    addInterceptor(interceptor)
}
```

---

## 12. 请求取消与生命周期

> `RequestManager` 已在 H2-5 移除。原「统一管理 + 暂停/恢复」的职责，现在由**请求自身 + 生命周期扩展**承担，二者可组合使用。

### 12.1 取消单个请求

```kotlin
val request = client.get("https://api.example.com/data")
    .onSuccess { code, body -> handle(body) }
    .onCancel {
        // 取消成功（默认不会进入 onFailure）
        hideLoading()
    }
    .onComplete { hideLoading() }

request.execute()

// 在任意时机取消
request.cancel()
```

在回调内部也可以取消：

```kotlin
client.get(url)
    .onSuccess { code, body, ctx ->   // 三参重载，拿到 CallbackContext
        if (body.isBlank()) ctx.cancel()
    }
    .execute()
```

### 12.2 绑定生命周期

```kotlin
class MyActivity : AppCompatActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        client.get("https://api.example.com/users")
            .bindToLifecycle(this) // Activity / Fragment 均可（LifecycleOwner）
            .onSuccess { code, body -> updateUI(body) }
            .execute()
    }
}
```

`bindToLifecycle` 会在 `ON_DESTROY` 时自动 `cancel()`，等价于：

```kotlin
lifecycle.addObserver(LifecycleEventObserver { _, event ->
    if (event == Lifecycle.Event.ON_DESTROY) request.cancel()
})
```

### 12.3 取消回调 onCancel

- 默认：取消只触发 `onCancel`，**不会**进入 `onFailure` / `onSuccess`。
- 需要「取消也当失败处理」时：

```kotlin
client.get(url)
    .cancelAsFailure()      // 取消时额外触发一次 onFailure
    .onCancel { /* 仍会触发 */ }
    .onFailure { code, error -> /* code 为 -1，error 含「取消」 */ }
    .execute()
```

- `onComplete` 无论成功、失败、取消都恰好触发一次。
- 回调被串行排队执行（D11），在回调里调用 `ctx.success/failure/cancel/complete` 不会递归。

### 12.4 关闭客户端

```kotlin
// 取消所有在途请求 + 关闭连接池（优雅关闭）
client.shutdown()

// 立即中断线程池
client.shutdown(graceful = false)
```

关闭后不要再复用该 `HttpClient` 实例。

### 12.5 完整示例

```kotlin
class MyActivity : AppCompatActivity() {
    private lateinit var current: GetRequest

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        loadData()
    }

    fun loadData() {
        current = client.get("https://api.example.com/users")
            .bindToLifecycle(this)
            .onStart { showLoading() }
            .onSuccess { code, body -> updateUI(body) }
            .onFailure { code, error -> showError(error) }
            .onCancel { /* 页面销毁导致取消，无需提示 */ }
            .onComplete { hideLoading() }
        current.execute()
    }

    fun refresh() {
        current.cancel()
        loadData()
    }
}
```

> 如果需要「按 tag 批量取消」，可以把请求对象集中保存（例如 `MutableList<RequestBuilder<*>>`），在生命周期结束时逐个 `cancel()`；`tag(...)` 仍然会带到 OkHttp `Call` 上，供拦截器识别。

---

## 13. 工具方法 HttpUtils

### 13.1 formatFileSize

将字节数转为人类可读的字符串：

```kotlin
HttpUtils.formatFileSize(0)             // "0 B"
HttpUtils.formatFileSize(500)           // "500 B"
HttpUtils.formatFileSize(1024)          // "1.00 KB"
HttpUtils.formatFileSize(1536)          // "1.50 KB"
HttpUtils.formatFileSize(1048576)       // "1.00 MB"
HttpUtils.formatFileSize(1073741824)    // "1.00 GB"
HttpUtils.formatFileSize(-1)            // "Unknown"
```

签名：`fun formatFileSize(bytes: Long): String`

返回值：
- `< 0` → `"Unknown"`
- `< 1024` → `"$bytes B"`
- `< 1024*1024` → `"%.2f KB"`
- `< 1024*1024*1024` → `"%.2f MB"`
- 其他 → `"%.2f GB"`

### 13.2 getFileNameFromUrl

从 URL 提取文件名：

```kotlin
HttpUtils.getFileNameFromUrl("https://example.com/files/photo.jpg?w=800&q=90")
// "photo.jpg"

HttpUtils.getFileNameFromUrl("https://example.com/download/file.zip#section")
// "file.zip"

HttpUtils.getFileNameFromUrl("https://example.com/api/data")
// "data"

HttpUtils.getFileNameFromUrl("https://example.com/")
// "download"
```

签名：`fun getFileNameFromUrl(url: String): String`

逻辑：去掉 query 和 fragment → 取最后一段路径 → 非空则返回，否则返回 `"download"`。

### 13.3 guessMimeType

```kotlin
HttpUtils.guessMimeType("photo.jpg")        // image/jpeg
HttpUtils.guessMimeType("image.png")         // image/png
HttpUtils.guessMimeType("animation.gif")     // image/gif
HttpUtils.guessMimeType("video.mp4")         // video/mp4
HttpUtils.guessMimeType("document.pdf")      // application/pdf
HttpUtils.guessMimeType("data.json")         // application/json
HttpUtils.guessMimeType("style.css")         // text/css
HttpUtils.guessMimeType("script.js")         // application/javascript
HttpUtils.guessMimeType("archive.zip")       // application/zip
HttpUtils.guessMimeType("song.mp3")          // audio/mpeg
HttpUtils.guessMimeType("font.ttf")          // font/ttf
HttpUtils.guessMimeType("unknown.xyz")       // application/octet-stream
HttpUtils.guessMimeType("noextension")       // application/octet-stream
```

签名：`fun guessMimeType(fileName: String): MediaType`

返回值：`okhttp3.MediaType` 对象

支持的全部扩展名：

| 类别 | 扩展名 |
|------|--------|
| 图片 | jpg, jpeg, png, gif, webp, bmp, svg, ico |
| 视频 | mp4, avi, mkv, mov, webm |
| 音频 | mp3, wav, aac, flac, ogg |
| 文档 | pdf, doc, docx, xls, xlsx, ppt, pptx |
| 网页 | html, htm, css, js, json, xml, txt, csv |
| 压缩 | zip, rar, 7z, tar, gz |
| 字体 | ttf, woff, woff2 |
| 其他 | apk |
| 未知 | application/octet-stream |

### 13.4 createJsonBody

创建 JSON 请求体：

```kotlin
val body: RequestBody = HttpUtils.createJsonBody("""{"key": "value"}""")
```

签名：`fun createJsonBody(json: String): RequestBody`

等同于 `json.toRequestBody("application/json; charset=utf-8".toMediaType())`。

### 13.5 createFormPart

创建表单字段的 `MultipartBody.Part`：

```kotlin
val part: MultipartBody.Part = HttpUtils.createFormPart("username", "john")
```

签名：`fun createFormPart(name: String, value: String): MultipartBody.Part`

等同于 `MultipartBody.Part.createFormData(name, value)`。

### 13.6 createFilePart

创建文件上传的 `MultipartBody.Part`，自动猜测 MIME 类型：

```kotlin
// 基本用法（自动 MIME）
val part = HttpUtils.createFilePart("image", File("/path/photo.jpg"))

// 指定 MIME
val part = HttpUtils.createFilePart("image", File("/path/photo.jpg"), "image/png".toMediaType())

// 指定上传文件名
val part = HttpUtils.createFilePart("avatar", "profile.jpg", File("/tmp/cached_image"))

// 指定上传文件名 + MIME
val part = HttpUtils.createFilePart("document", "report.pdf", File("/tmp/temp"), "application/pdf".toMediaType())
```

签名：

```kotlin
fun createFilePart(name: String, file: File, mediaType: MediaType? = null): MultipartBody.Part
fun createFilePart(name: String, filename: String, file: File, mediaType: MediaType? = null): MultipartBody.Part
```

当 `mediaType` 为 `null` 时，自动调用 `guessMimeType(file.name)` 推断类型。

### 13.7 完整示例

```kotlin
// 组合使用所有工具方法
val body = MultipartBody.Builder()
    .setType(MultipartBody.FORM)
    .addPart(HttpUtils.createFormPart("user_id", "123"))
    .addPart(HttpUtils.createFormPart("description", "Profile photo"))
    .addPart(HttpUtils.createFilePart("avatar", File("/temp/avatar.jpg")))
    .addPart(HttpUtils.createFilePart("cover", "banner.png", File("/temp/banner"), "image/png".toMediaType()))
    .build()

client.post("https://api.example.com/upload")
    .multipart(body)
    .execute()

// 获取文件大小显示
val file = File("/path/file.zip")
val sizeStr = HttpUtils.formatFileSize(file.length())
val mime = HttpUtils.guessMimeType(file.name)
val fileName = HttpUtils.getFileNameFromUrl("https://example.com/downloads/${file.name}")

println("文件名: $fileName")
println("大小: $sizeStr")
println("类型: $mime")
```

---

## 14. 回调与监听器

### 14.1 HttpCallback

```kotlin
interface HttpCallback {
    fun onSuccess(code: Int, body: String)
    fun onFailure(code: Int, error: String)

    companion object {
        fun create(
            onSuccess: (Int, String) -> Unit = { _, _ -> },
            onFailure: (Int, String) -> Unit = { _, _ -> }
        ): HttpCallback
    }
}
```

使用：

```kotlin
// 匿名内部类
client.get(url)
    .callback(object : HttpCallback {
        override fun onSuccess(code: Int, body: String) {
            handleData(body)
        }

        override fun onFailure(code: Int, error: String) {
            showError(error)
        }
    })
    .execute()

// 工厂方法
val callback = HttpCallback.create(
    onSuccess = { code, body -> handleData(body) },
    onFailure = { code, error -> showError(error) }
)

client.get(url).callback(callback).execute()
```

参数说明：
- `onSuccess(code: Int, body: String)`:
  - `code`: HTTP 状态码（200、201 等）
  - `body`: 完整响应体字符串
- `onFailure(code: Int, error: String)`:
  - `code`: 异常时的状态码（请求未发出时为 0）
  - `error`: 错误描述消息

### 14.2 ProgressListener

用于文件上传和下载的进度监听：

```kotlin
interface ProgressListener {
    fun onProgress(current: Long, total: Long, done: Boolean)
    fun onSpeed(bytesPerSecond: Long) {}          // 可选，默认空实现
    fun onRemainingTime(remainingSeconds: Long) {} // 可选，默认空实现

    companion object {
        fun create(
            block: (current: Long, total: Long, done: Boolean) -> Unit
        ): ProgressListener
    }
}
```

参数说明：
- `onProgress(current, total, done)`:
  - `current`: 已传输字节数
  - `total`: 总字节数（未知时为 0）
  - `done`: 是否传输完成
- `onSpeed(bytesPerSecond)`:
  - 每 1 秒回调一次
  - 传输速率（字节/秒）
- `onRemainingTime(remainingSeconds)`:
  - 每 1 秒回调一次
  - 估计剩余时间（秒）

使用：

```kotlin
// 完整实现
client.download(url)
    .to(file)
    .progress(object : ProgressListener {
        override fun onProgress(current: Long, total: Long, done: Boolean) {
            val percent = if (total > 0) current * 100 / total else 0
            runOnUiThread { progressBar.progress = percent.toInt() }
        }

        override fun onSpeed(bps: Long) {
            val speed = HttpUtils.formatFileSize(bps)
            runOnUiThread { textSpeed.text = "$speed/s" }
        }

        override fun onRemainingTime(seconds: Long) {
            runOnUiThread { textEta.text = formatTime(seconds) }
        }
    })
    .execute()

// 工厂方法（仅需进度回调）
client.download(url)
    .to(file)
    .progress(ProgressListener.create { current, total, done ->
        println("$current / $total")
    })
    .execute()

// 下载专用简化回调
client.download(url)
    .to(file)
    .onProgress { current, total, done ->
        // 等同于 ProgressListener.onProgress
        updateProgress(current, total, done)
    }
    .execute()
```

### 14.3 回调执行顺序

```kotlin
client.get(url)
    .onStart {
        // 1. 请求开始前（可用于显示 loading）
        showLoading()
    }
    .onSuccess { code, body ->
        // 2a. 请求成功时（默认 HTTP 200..299）
        handleSuccess(body)
    }
    .onFailure { code, error ->
        // 2b. 请求失败时（网络异常、服务器错误等）
        handleError(error)
    }
    .onComplete {
        // 3. 无论成功/失败都会执行
        hideLoading()
    }
    .execute()
```

注意：
- `onSuccess` 和 `onFailure` 互斥，只会触发其中一个
- `onCancel` 独立于成功/失败；除非调用 `cancelAsFailure()`
- `onComplete` 紧随其后，保证执行
- 回调默认在 OkHttp 后台线程执行；可用 `callbackExecutor(...)` 切换，例如 `callbackExecutor(ContextCompat.getMainExecutor(context))` 切到主线程
- 不要在回调中直接更新 UI（需要 `runOnUiThread` 或 `Handler.post`）

---

## 15. 独立下载任务 DownloadTask

`DownloadTask`（H3-1）是比 `DownloadRequest` 更「可排队、可重试、可观察」的下载单元：
配置在创建时固定，状态可随时查询，断点续传元数据落盘。

### 15.1 快速开始

```kotlin
val task = client.downloadTask(
    "https://example.com/app.apk",
    File(context.getExternalFilesDir(null), "app.apk")
)
    .onProgress { downloaded, total, done ->
        val percent = if (total > 0) downloaded * 100 / total else 0
        runOnUiThread { progressBar.progress = percent.toInt() }
    }
    .onStateChange { old, new -> println("$old -> $new") }
    .onFinished { state, error ->
        if (state == DownloadState.COMPLETED) install() else showError(error)
    }
    .start()   // 异步；同步用 execute()

// 随时查询
println(task.state)        // DownloadState
println(task.downloadedSize)
println(task.totalSize)
```

`onFinished` 在完成 / 失败 / 取消时都会触发一次；`execute()` 返回 `Boolean` 表示是否完成。

### 15.2 断点续传与多连接

```kotlin
val config = DownloadConfig(
    threadCount = 4,   // 默认 1（单连接）；>1 才走分片
    resume = true,     // 开启续传：已有文件作为起点，元数据写到 *.downloadmeta
    overwrite = false  // resume=true 时优先续传，不会先删文件
)

client.downloadTask(url, target, config).execute()
```

语义要点：

- `resume = true` 且目标文件已存在时，会发 `Range: bytes=<已有长度>-`；
- **服务器必须返回 `206`**；如果忽略 Range 返回 `200`，任务失败且**保留原文件**；
- 分片下载会校验 `Content-Range` 起点与分片长度，合并前 `setLength(0)`；
- 只有本任务真正写过目标文件时才清理失败产物，不会误删用户原有文件；
- 元数据文件默认是 `目标文件名 + ".downloadmeta"`，可用 `task.metadataFile()` 查看；
- 完成 / MD5 校验通过后会删除分片与元数据。

### 15.3 限速、校验与状态

```kotlin
val task = client.downloadTask(
    url,
    target,
    DownloadConfig(
        speedLimitBytesPerSecond = 2L * 1024 * 1024, // 2 MB/s 平滑限速
        expectedFileSize = 100L * 1024 * 1024,
        expectedMd5 = "d41d8cd98f00b204e9800998ecf8427e"
    )
)

// 速度 / 剩余时间
task.progress(object : ProgressListener {
    override fun onProgress(current: Long, total: Long, done: Boolean) { }
    override fun onSpeed(bytesPerSecond: Long) { }
    override fun onRemainingTime(remainingSeconds: Long) { }
})

task.start()
task.await(10, TimeUnit.MINUTES) // 等待终态
task.cancel()                    // 取消；终态后为 no-op
task.shutdown()                  // 释放线程资源
```

状态机：`IDLE → RUNNING → COMPLETED / FAILED / CANCELED`，`state.isTerminal` 可判断终态。

### 15.4 DownloadConfig 参数

| 参数 | 默认值 | 说明 |
|------|--------|------|
| `threadCount` | `1` | 连接数；`1` 为单连接，`>1` 时先探测总大小再分片 |
| `resume` | `false` | 断点续传（依赖 `206` + `Content-Range`） |
| `overwrite` | `false` | 目标已存在时覆盖；`resume=true` 时续传优先 |
| `speedLimitBytesPerSecond` | `0` | 限速（字节/秒），`0` 不限速 |
| `expectedFileSize` | `-1` | 期望大小，`>0` 时校验 |
| `expectedMd5` | `null` | 期望 MD5（大小写不敏感） |
| `bufferSize` | `8192` | 读写缓冲 |
| `progressThrottleMs` | `100` | 进度回调节流 |
| `timeoutMinutes` | `10` | `await()` 默认超时 |

---

## 16. SSE 客户端 SseClient

`SseClient`（H3-2）按 WHATWG 规范解析事件，并负责心跳与断线重连。

### 16.1 事件模型与解析

```kotlin
val event: SseEvent = ...
event.data          // 多行 data 用 "\n" 连接
event.event         // event: 字段，默认 "message"
event.id            // id: 字段（用于 Last-Event-ID）
event.retryMillis   // retry: 字段
event.isDone()      // 是否为 OpenAI 风格的 [DONE]
```

单独使用解析器（适合非流式文本 / 测试）：

```kotlin
val events = SseParser.parseAll(
    """
    id: 1
    event: greeting
    data: hello
    data: world

    data: second

    """.trimIndent()
)
```

解析规则：空行分发、`:` 开头为注释/心跳、没有 `data` 的块不产生事件、流结束时会分发最后一条未以空行结尾的事件。

### 16.2 连接、心跳与重连

```kotlin
val sse = client.sseClient(
    "https://example.com/events",
    SseConfig(
        maxRetries = 3,
        retryIntervalMs = 3000L,
        heartbeatTimeoutMs = 30_000L,
        lastEventId = null
    )
)
    .onEvent { event ->
        if (!event.isDone()) handle(event.data)
    }
    .onStateChange { old, new -> println("$old -> $new") }
    .onError { error, attempt -> log("第 $attempt 次连接失败：${error.message}") }
    .onClosed { /* 正常结束 / 失败 / 取消，恰好一次 */ }
    .connect()

// 结束时
sse.cancel()
sse.close() // cancel + 回收内部执行器
```

行为约定：

- **只有连接错误才重连**；正常 EOF、收到 `[DONE]`、主动 `cancel()` 都不重连；
- 重连自动携带 `Last-Event-ID`（最近一次收到的事件 id）；
- 服务端 `retry:` 会覆盖下一次重连间隔（不超过 `maxRetryIntervalMs`）；
- `heartbeatTimeoutMs > 0` 时，超过该时间没有收到任何数据会主动断开并按连接错误重连；
- 回调异常被隔离，不会打断事件流；`onClosed` 恰好一次。

### 16.3 SseConfig 参数

| 参数 | 默认值 | 说明 |
|------|--------|------|
| `maxRetries` | `3` | 最大重连次数；`-1` 无限 |
| `retryIntervalMs` | `3000` | 首次重连间隔 |
| `maxRetryIntervalMs` | `60000` | 重连间隔上限 |
| `heartbeatTimeoutMs` | `0` | 心跳超时；`0` 关闭 |
| `lastEventId` | `null` | 初始 `Last-Event-ID` |
| `executor` | `null` | 自定义执行器；`null` 时内部自建并回收 |

---

## 17. WebSocket 会话 WebSocketSession

`WebSocketSession`（H3-3）补上了状态机、有界发送队列、指数退避重连和应用层心跳。

### 17.1 连接与收发

```kotlin
val ws = client.webSocketSession(
    "wss://example.com/socket",
    WebSocketConfig(pingIntervalMs = 30_000L)
)
    .header("Authorization", "Bearer $token")
    .onOpen { webSocket ->
        println("已连接")
    }
    .onMessage { text -> handleText(text) }
    .onMessageBytes { bytes -> handleBinary(bytes) }
    .onClosing { code, reason -> println("closing $code $reason") }
    .onClosed { code, reason -> println("closed $code $reason") }
    .onFailure { error, response -> log(error.message) }
    .onStateChange { old, new -> println("$old -> $new") }
    .connect()

// 发送：未连接时进入有界队列，队列满返回 false
if (!ws.send("hello")) {
    // 队列已满或已关闭
}

ws.send(ByteString.of(1, 2, 3))

ws.close()     // 正常关闭（不重连）
ws.cancel()    // 等价于 close(1000, "Cancelled")
ws.shutdown()  // 立即释放资源，幂等
```

> `send` 只是入队，真正的写入由内部发送线程完成；不要在 `onOpen` 之前假设消息已经到达。

### 17.2 状态机与重连

状态：`IDLE → CONNECTING → CONNECTED → CLOSING → CLOSED / FAILED`，重连期间会进入 `RECONNECTING`。

- 连接失败 / 异常断线：按 `retryIntervalMs × 2^n` 退避重连，直到 `maxRetries`；
- 服务端正常关闭（`1000` / `1001`）：**不重连**；
- 本地 `close()` / `cancel()` / `shutdown()`：不重连；
- `queueCapacity` 限制离线消息数量，避免无限堆积；
- `shutdown()` 幂等，回收发送线程、调度线程与连接执行器。

### 17.3 WebSocketConfig 参数

| 参数 | 默认值 | 说明 |
|------|--------|------|
| `maxRetries` | `-1` | 最大重连次数；`-1` 无限 |
| `retryIntervalMs` | `2000` | 首次重连间隔 |
| `maxRetryIntervalMs` | `30000` | 重连间隔上限 |
| `pingIntervalMs` | `0` | 应用层文本心跳间隔；`0` 关闭 |
| `pingPayload` | `"ping"` | 心跳帧内容 |
| `queueCapacity` | `1024` | 发送队列容量 |
| `executor` | `null` | 自定义连接执行器 |

> 协议层 ping/pong 由 OkHttp 负责，可在 `HttpClient.Builder.pingInterval(...)` 中配置。

---

## 18. 上传进度

### 18.1 ProgressRequestBody

`ProgressRequestBody`（H3-4）可以包装**任意** `RequestBody`，在 okio `Sink` 层统计字节，覆盖 `writeUtf8` / `writeAll` 等所有写入方式：

```kotlin
val body = ProgressRequestBody(
    originalBody,
    ProgressListener.create { current, total, done ->
        // current / total 为字节数，total 未知时为 -1
    }
)

client.post(url).multipart(
    MultipartBody.Builder()
        .setType(MultipartBody.FORM)
        .addFormDataPart("file", "a.bin", body)
        .build()
).execute()
```

特性：

- 进度回调节流（默认 100ms），并回调速度 / 剩余时间；
- `cancel()` 后下一次写块抛 `IOException`，OkHttp 会把请求标记为失败；
- 完成回调恰好一次；用户回调异常不影响上传。

### 18.2 SegmentedRequestBody

适合大文件：按固定段读取，避免一次性大缓冲，每段可检查取消。

```kotlin
val body = SegmentedRequestBody(
    file = File("/path/big.zip"),
    mediaType = "application/zip".toMediaType(),
    listener = ProgressListener.create { current, total, done -> },
    segmentSize = 1024 * 1024
)
```

### 18.3 PostRequest 全局上传进度

```kotlin
// 整个请求体（JSON / 表单 / multipart）统一进度
client.post(url)
    .json("""{"name":"panda"}""")
    .uploadProgress(ProgressListener.create { current, total, done -> })
    .execute()

// 单个文件进度
client.post(url)
    .fileWithProgress("file", file, ProgressListener.create { current, total, done -> })
    .execute()
```

约定：

- `uploadProgress` 包装整个请求体；此时文件级 listener 不再重复回调；
- 未设置全局监听时，`fileWithProgress` 的 listener 才生效；
- `bytes(...)` 生成的 multipart 使用 `multipart/form-data`（修复了旧版 `multipart/mixed`）。
