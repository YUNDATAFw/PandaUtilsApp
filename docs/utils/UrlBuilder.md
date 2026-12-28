# UrlBuilder URL 构建器

> 源码：`app/pandaLibrary/src/main/java/cn/panda/utils/library/UrlBuilder.java`
> 包名：`cn.panda.utils.library`
> 形态：纯 Java 单例类（`private` 构造器 + 懒加载双重检查锁），内部类 `DomainConfig`、`Builder`
> 关联文档：[StringUtils.md](StringUtils.md) · [Utils 文档索引](README.md) · [文档索引](../README.md)

---

## 1. 概览

`UrlBuilder` 是一个进程内全局单例，用于配置默认域名、域名别名，并通过链式 `Builder` 拼装路径和查询参数。**源码只有纯 Java 原生实现（`java.util.*`、`java.util.stream.Collectors`），没有做任何 URL 编码或协议校验。**

核心调用流程：

```mermaid
flowchart LR
    G["UrlBuilder.getInstance()"] --> I["init(baseDomain)"]
    I --> A["alias(alias).domain(domain)"]
    A --> R["返回 UrlBuilder 自身"]
    R --> E["path / paths / longPath / using(alias)"]
    I --> E
    E --> B["Builder 链<br/>path / paths / longPath<br/>removePath / clearPaths<br/>param / params / removeParam / ..."]
    B --> X["build()"]
    X --> S["String 结果"]
```

域名别名解析：

```mermaid
flowchart TD
    Q["using(alias) / path(alias, ...)<br/>/ paths(alias, ...) / longPath(alias, ...)<br/>或直接 getDomain(alias)"] --> L{"domainMap.get(alias)"}
    L -- "null 或空串" --> E["抛出 IllegalArgumentException<br/>域名别名不存在: alias"]
    L -- "非空" --> OK["返回域名（入表时已 trimSlash）"]
    OK --> B["new Builder(domain)<br/>baseUrl 立即快照"]
    B --> N["后续 init/domain 修改<br/>不影响已创建的 Builder"]
```

### ⚠️ 使用前必读

1. **不是线程安全的**：`getInstance()` 本身线程安全，但单例的 `defaultDomain`、`domainMap` 以及每个 `Builder` 的 `pathList`、`paramMap` 都是可变且无同步的。详见[线程安全](#3-线程安全与并发注意)。
2. **不会做 URL 编码**：路径、查询参数的 key/value 都按原样拼接，空格、中文、`&`、`=`、`?`、`#`、`%` 等不会转义，必须由调用方自行编码。
3. **`trimSlash` 会破坏协议头 `://`**：`init("https://api.example.com")` 会被处理成 `https:/api.example.com`，`build()` 输出 `https:/api.example.com/...`（缺少一个 `/`）。见 [trimSlash 行为](#5-domain-trailing-slash-与-trimslash-规则)。
4. **别名映射为空或未初始化时**：`build()` 抛 `IllegalStateException("域名为空，请先调用 init() 初始化")`；未知别名在解析阶段就抛 `IllegalArgumentException("域名别名不存在: " + alias)`。
5. **`paths` 重载二义性**：`UrlBuilder.paths(String...)` 与 `UrlBuilder.paths(String, String...)` 在直接传入 String 实参时，**Java 和 Kotlin 都会重载解析二义**（1 个、2 个、3 个参数均已实测编译报错）。Java 请改用显式数组 `paths(new String[]{"v1", "users"})` / `paths("cdn", new String[]{"img", "avatar"})`；Kotlin 请用 `using(alias).paths(...)`、`longPath(alias, ...)` 或逐个 `path(...)`（默认域名可用 `paths(*arrayOf(...))`）。详见 [重载与二义性](#61-重载与二义性)。
6. **`params(Map)` 与 `param(k, v)` 行为不一致**：`params` 直接 `putAll`，不过滤空 key / null value，未编码时 `null` 会拼成字符串 `"null"`；`param` 会忽略空 key 并把 null value 转成 `""`。详见 [查询参数](#72-查询参数方法)。

---

## 2. 单例与生命周期

```java
public class UrlBuilder {
    private static volatile UrlBuilder INSTANCE;
    private String defaultDomain;
    private final Map<String, String> domainMap = new HashMap<>();

    private UrlBuilder() {}

    public static UrlBuilder getInstance() {
        if (INSTANCE == null) {
            synchronized (UrlBuilder.class) {
                if (INSTANCE == null) {
                    INSTANCE = new UrlBuilder();
                }
            }
        }
        return INSTANCE;
    }
}
```

| 成员 | 说明 |
|------|------|
| `getInstance()` | 懒加载单例，`INSTANCE` 为 `volatile`，双重检查锁保证**实例创建与发布**线程安全；首次调用时创建，之后返回同一实例。 |
| `defaultDomain` | 默认域名，`init` 时写入；**`null` 初始值，非 `volatile`、非 `final`**。 |
| `domainMap` | 别名 → 域名映射，`final HashMap` 引用；**HashMap 本身不线程安全**。 |
| 生命周期 | 进程级单例，**没有 reset/clear 方法**；配置（默认域名、别名）会一直保留到进程结束。 |
| 实例状态 | 单例无自动重载机制；如果测试或多个模块共用同一进程，会相互影响默认域名与别名。 |

---

## 3. 线程安全与并发注意

### 3.1 结论

| 对象/操作 | 是否线程安全 | 说明 |
|-----------|--------------|------|
| `UrlBuilder.getInstance()` | 是（仅实例创建） | `volatile` + 同步块 + 双重检查；只保证拿到同一个初始化完成的实例。 |
| `init(...)`、`alias(...)`、`DomainConfig.domain(...)`、`getDefaultDomain()`、`getDomain(...)` | **否** | `defaultDomain` 是普通字段，`domainMap` 是普通 `HashMap`；并发读写没有同步，既无可见性保证，也可能出现 `HashMap` 并发写入导致的状态错乱/数据丢失。 |
| `using(...)`、`path(...)`、`paths(...)`、`longPath(...)` 入口方法 | **否**（涉及读取别名/默认域名时） | 读取 `defaultDomain`/`domainMap` 没有同步；并发配置域名时可能读到旧值或中间状态。 |
| `Builder` 的 `path/paths/longPath/removePath/removeLastPath/clearPaths/param/params/removeParam/removeAllParam/clearAll/build` | **否** | 每个 `Builder` 内部持有可变的 `ArrayList<String> pathList` 与 `LinkedHashMap<String, String> paramMap`，所有修改无同步；不要跨线程共享同一个 `Builder` 实例。 |
| `DomainConfig` | 否（与 `UrlBuilder` 绑定） | 内部只有 `final String alias`，但 `domain(...)` 写入共享 `HashMap`，并发配置别名会互相覆盖。 |

### 3.2 具体风险

- **可见性**：在一个线程 `init("a.com")` 后，另一个线程通过 `getInstance()` 读取 `defaultDomain`，没有 happens-before 关系，不保证立即看到新值。
- **`HashMap` 并发**：线程 A `alias("x").domain(...)` 写入，线程 B 同时 `getDomain("x")` 或写入其他别名，可能读到 `null`、旧值或触发内部结构异常。`HashMap` 不是 `ConcurrentHashMap`，没有并发安全保证。
- **Builder 快照与配置修改**：入口方法会立刻把解析到的域名字符串传入 `new Builder(baseUrl)`，`baseUrl` 是 `final String`。因此**已经创建的 `Builder` 不受之后 `init`/`domain` 修改影响**（实测：先创建 `Builder b = u.path("v1")`，再 `u.init("other.com")`，`b.build()` 仍使用旧域名）。但 `Builder` 自身不是不可变的，重复/跨线程调用其链式方法仍不安全。
- **数据竞争示例**：两个线程同时对同一 `Builder` 调 `param("a","1")` / `param("b","2")`，`LinkedHashMap` 结构可能损坏或丢参数；两个线程同时 `alias("cdn").domain(...)` 配置同一别名，最终值不确定。
- **推荐做法**：
  1. 在 `Application.onCreate()` 或模块初始化阶段，由**单线程**完成 `init` 和所有 `alias(...).domain(...)` 配置，之后不再修改域名映射。
  2. 每个线程/每次请求创建自己的 `Builder` 链（`using(alias).path(...)...build()`），不要把同一个 `Builder` 传给其他线程。
  3. 如果确实需要运行时动态改域名，请在外层对 `init`/`alias().domain(...)`/`getDefaultDomain`/`getDomain` 及入口方法统一加锁，或改用不可变配置重新构建 URL（当前类未提供无锁并发保证）。

---

## 4. 域名配置方法

| 方法签名 | 返回值 | 说明 |
|----------|--------|------|
| `UrlBuilder init(String baseDomain)` | `UrlBuilder`（`this`） | 设置默认域名：`this.defaultDomain = trimSlash(baseDomain)`，返回自身以便继续链式设置别名。`baseDomain` 为 `null` 或空串时 `trimSlash` 返回 `""`，**不抛异常**，但之后用默认域名 `build()` 会抛 `IllegalStateException`。不做 `trim()`（首尾空格会保留）。 |
| `DomainConfig alias(String alias)` | `DomainConfig` | 开始配置域名别名。`alias == null` 或 `alias.isEmpty()` 抛 `IllegalArgumentException("域名别名不能为空")`；仅含空格的别名（如 `" "`）**能通过校验**。返回内部类 `DomainConfig`，必须继续调用 `.domain(...)` 才会写入映射；单独调用 `alias("x")` 不产生任何条目。 |
| `UrlBuilder DomainConfig.domain(String domain)` | `UrlBuilder`（外层 `UrlBuilder.this`） | 设置 `alias` 对应的域名：`domain == null` 或 `domain.isEmpty()` 抛 `IllegalArgumentException("域名不能为空")`；否则 `domainMap.put(alias, trimSlash(domain))` 并返回外层 `UrlBuilder`，可继续 `.alias(...)` 或 `.using(...)`。重复配置同一别名会覆盖旧值。仅含空格的域名可通过此校验，但使用它 `build()` 会因 `hasText` 判定为空白而抛 `IllegalStateException`。 |
| `String getDefaultDomain()` | `String` | 返回当前 `defaultDomain`（可能为 `null`，尚未 `init` 时）；返回的是不可变 `String`，无需防御性拷贝。 |
| `String getDomain(String alias)` | `String` | 从 `domainMap` 读取别名对应域名；`null`、不存在或映射值为空串时抛 `IllegalArgumentException("域名别名不存在: " + alias)`（`alias == null` 时消息为 `域名别名不存在: null`）。返回入表时经 `trimSlash` 处理过的值。 |

### 4.1 `DomainConfig` 内部类

```java
public class DomainConfig {
    private final String alias;

    DomainConfig(String alias) {
        this.alias = alias;
    }

    public UrlBuilder domain(String domain) {
        if (domain == null || domain.isEmpty()) {
            throw new IllegalArgumentException("域名不能为空");
        }
        domainMap.put(alias, trimSlash(domain));
        return UrlBuilder.this;
    }
}
```

- `DomainConfig` 是 `public` 非静态内部类，构造器包级私有；业务代码应通过 `UrlBuilder.alias(alias)` 获取，不要自行 `new DomainConfig(...)`（跨包也无法直接调用构造器）。
- `alias(...).domain(...)` 返回外层 `UrlBuilder`，所以可以链式设置多个别名：

```java
UrlBuilder u = UrlBuilder.getInstance()
        .init("api.example.com")
        .alias("cdn").domain("cdn.example.com/")
        .alias("pay").domain("pay.example.com//v2/");
```

### 4.2 示例（Kotlin / Java）

```kotlin
import cn.panda.utils.library.UrlBuilder

val urlBuilder = UrlBuilder.getInstance()
    .init("api.example.com/")
    .alias("cdn").domain("cdn.example.com/")
    .alias("pay").domain("pay.example.com")

urlBuilder.getDefaultDomain()      // "api.example.com"
urlBuilder.getDomain("cdn")        // "cdn.example.com"
urlBuilder.getDomain("missing")    // 抛 IllegalArgumentException: 域名别名不存在: missing
```

```java
import cn.panda.utils.library.UrlBuilder;

UrlBuilder urlBuilder = UrlBuilder.getInstance()
        .init("api.example.com/")
        .alias("cdn").domain("cdn.example.com/");

String defaultDomain = urlBuilder.getDefaultDomain(); // "api.example.com"
String cdn = urlBuilder.getDomain("cdn");             // "cdn.example.com"
```

> `alias("a")` 只创建配置器，不会把 `"a"` 写入 `domainMap`；未调用 `domain(...)` 就 `using("a")` 仍会抛 `域名别名不存在: a`。

---

## 5. Domain trailing slash 与 `trimSlash` 规则

### 5.1 源码实现

```java
private static String trimSlash(String str) {
    if (str == null || str.isEmpty()) return "";
    String temp = str.replaceAll("/+", "/");
    if (temp.startsWith("/")) temp = temp.substring(1);
    if (temp.endsWith("/")) temp = temp.substring(0, temp.length() - 1);
    return temp;
}
```

处理步骤（用于 `init(baseDomain)`、`DomainConfig.domain(domain)`、`Builder.path(segment)`、`Builder.longPath(fullPath)`）：

1. `null` 或 `""` → 返回 `""`；
2. 用 `replaceAll("/+", "/")` 把**任意位置**的连续 `/` 折叠成一个 `/`；
3. 若结果以 `/` 开头，删除开头这 1 个 `/`；
4. 若结果以 `/` 结尾，删除末尾这 1 个 `/`；
5. 不处理其他字符（不 `trim()` 空格、不删除 `?query`、`#fragment`、不在路径中解析 `.`/`..`）。

### 5.2 重要后果

| 输入 | `trimSlash` 结果 | 说明 |
|------|------------------|------|
| `null` / `""` | `""` | `init(null)` 不抛异常，后续 `build()` 抛 `IllegalStateException` |
| `"api.example.com/"` | `"api.example.com"` | 去掉末尾斜杠 |
| `"///api.example.com///v1///"` | `"api.example.com/v1"` | 所有连续 `/` 折叠成单个，再去掉首尾各一个 `/`；中间保留单个 `/` |
| `"/"` / `"///"` | `""` | 仅由斜杠组成的字符串最终为空串 |
| `"https://api.example.com/"` | `"https:/api.example.com"` | **协议头 `://` 被折叠成 `:/`，URL 失效** |
| `"http://cdn.example.com"` | `"http:/cdn.example.com"` | 同上，`http://` 被破坏 |
| `" https://a.com "` | `" https:/a.com "` | 不裁剪空格，且协议头被破坏 |
| `"  "` | `"  "`（未变） | 非空所以不返回 `""`；但 `Builder.build()`/`hasText` 判定为空白，会抛 `IllegalStateException` |

> **强烈提醒**：由于 `trimSlash` 会折叠所有 `//`，**当前源码无法通过 `init` 或 `domain` 传入带 `http://`/`https://` 的域名并得到合法 URL**：`init("https://api.example.com")` 后 `build()` 返回 `https:/api.example.com/...`（已实测）。同时 `build()` 也不会自动补协议。文档按源码如实记录该缺陷，使用前请确认项目版本是否修复；在当前实现下只能传入不含协议的主机/前缀（如 `api.example.com`），并在调用方自行处理协议，或对源码修复后再使用协议域名。
>
> 另：如果 `baseUrl` 带有首尾空格或只有空格，虽然 `init`/`domain` 不会报错，但 `build()` 中 `baseUrl` 为 `null` 或 `hasText(baseUrl)` 为 `false` 时会抛 `IllegalStateException("域名为空，请先调用 init() 初始化")`；含前后空格的域名会原样带入结果，产生非法字符串，因此请传入无空白的纯主机/域名。

---

## 6. 链式入口方法

以下方法每次调用都会**新建一个 `Builder`**（并立即把默认域名或别名解析得到的域名字符串快照到 `Builder.baseUrl`），返回 `Builder` 供继续链式拼装。`Builder` 是 `public` 非静态内部类，构造器包级私有，外部只能通过下列入口获取。

| 方法签名 | 返回值 | 说明 |
|----------|--------|------|
| `Builder path(String segment)` | `Builder` | 使用**默认域名**（`defaultDomain`）新建 Builder 并追加一个路径片段；未初始化时仍会创建（`baseUrl == null`），直到 `build()` 才抛 `IllegalStateException`。 |
| `Builder paths(String... segments)` | `Builder` | 使用默认域名新建 Builder 并依次追加多个路径片段（每个交给 `Builder.path`）。⚠️ 直接传 String 实参调用与下一重载二义，见 [6.1](#61-重载与二义性)。 |
| `Builder longPath(String fullPath)` | `Builder` | 使用默认域名新建 Builder，将 `fullPath` 按 `/` 拆成多个路径片段追加。 |
| `Builder path(String domainAlias, String segment)` | `Builder` | 先解析 `getDomain(domainAlias)`（未知/空别名立刻抛 `IllegalArgumentException`），再用该域名新建 Builder 并追加一个路径片段。 |
| `Builder paths(String domainAlias, String... segments)` | `Builder` | 同上，指定别名并追加多个路径片段。⚠️ 直接传 String 实参与 `paths(String...)` 二义，见 [6.1](#61-重载与二义性)。 |
| `Builder longPath(String domainAlias, String fullPath)` | `Builder` | 同上，指定别名并把 `fullPath` 拆分为多个路径片段。 |
| `Builder using(String domainAlias)` | `Builder` | 解析别名对应的域名并新建 Builder，返回空 Builder 供后续 `.path(...)`、`.paths(...)`、`.longPath(...)`、`.param(...)` 等复用；别名不存在时立刻抛 `IllegalArgumentException`。 |

### 6.1 重载与二义性

- `path(String)` 与 `path(String, String)` 参数个数不同，`longPath(String)` 与 `longPath(String, String)` 同理，没有歧义。
- **`UrlBuilder.paths(String...)` 与 `UrlBuilder.paths(String, String...)` 直接传 String 实参时存在二义性**。已实测：
  - Java：`u.paths("v1")`、`u.paths("v1", "users")`、`u.paths("v1", "users", "active")`、`u.paths("cdn", "img", "avatar")` 都报 `reference to paths is ambiguous`（`paths(String...)` 与 `paths(String, String...)` 均匹配）。
  - Kotlin：`u.paths("v1")`、`u.paths("a", "b")`、`u.paths("cdn", "img", "avatar")` 同样报 `overload resolution ambiguity`。
- 无歧义的调用方式：

```java
// Java：用显式数组匹配单个重载
UrlBuilder.Builder b1 = UrlBuilder.getInstance().paths(new String[]{"v1", "users"});
// 指定别名：第二个参数用数组，编译器可确定匹配 paths(String, String...)
UrlBuilder.Builder b2 = UrlBuilder.getInstance().paths("cdn", new String[]{"img", "avatar"});
// 或者用 using(alias) 返回 Builder，再调用 Builder.paths（Builder 只有一个 paths 方法）
UrlBuilder.Builder b3 = UrlBuilder.getInstance().using("cdn").paths("img", "avatar");
```

```kotlin
// Kotlin：默认域名可以用展开运算符传入数组
val b1 = UrlBuilder.getInstance().paths(*arrayOf("v1", "users"))
// 指定别名建议用 using(alias) 后的 Builder.paths，或 path/longPath
val b2 = UrlBuilder.getInstance().using("cdn").paths("img", "avatar")
val b3 = UrlBuilder.getInstance().path("cdn", "img").path("avatar")
val b4 = UrlBuilder.getInstance().longPath("cdn", "img/avatar")
```

> Kotlin 中 `u.paths(arrayOf("v1", "users"))`（不展开）也不可行（vararg 需要展开运算符 `*`）；`u.paths("cdn", *arrayOf(...))` 仍会二义。最稳妥的跨语言写法是 `using(alias).paths(...)` 或逐个 `path(...)`。`Builder.paths(String...)` 没有重载，不存在该问题。

### 6.2 链式入口示例

```kotlin
val u = UrlBuilder.getInstance()
    .init("api.example.com")
    .alias("cdn").domain("cdn.example.com/")

val api = u.path("v1").path("users").param("page", "2").build()
// "api.example.com/v1/users?page=2"

val cdn1 = u.path("cdn", "img").path("a.png").build()
// "cdn.example.com/img/a.png"
val cdn2 = u.using("cdn").paths("img", "avatar").build()
// "cdn.example.com/img/avatar"
val cdn3 = u.longPath("cdn", "/img//avatar/").build()
// "cdn.example.com/img/avatar"
val cdn4 = u.using("cdn").path("img").param("size", "100").build()
// "cdn.example.com/img?size=100"
```

```java
UrlBuilder u = UrlBuilder.getInstance()
        .init("api.example.com")
        .alias("cdn").domain("cdn.example.com/");

String api = u.path("v1").path("users").param("page", "2").build();
String cdn = u.path("cdn", "img").path("a.png").build();
String viaUsing = u.using("cdn").longPath("/img//avatar/").build();
```

> `using(alias)` 和 `path(alias, ...)` 都在调用时立即解析别名；之后再覆盖别名（`alias("cdn").domain("new.com")`）不会改变已经创建的 `Builder.baseUrl`，但会影响后续新创建的 Builder。

---

## 7. `Builder` 路径与参数方法

`Builder` 是 `UrlBuilder` 的 `public` 非静态内部类，字段：

```java
private final String baseUrl;                              // 创建 Builder 时确定的域名/前缀快照
private final List<String> pathList = new ArrayList<>();   // 路径片段列表（可含空串条目，build 时过滤）
private final Map<String, String> paramMap = new LinkedHashMap<>(); // 查询参数（保持插入顺序，同 key 覆盖）
```

所有链式方法都返回 `this`（同一个 `Builder` 实例），`build()` 返回结果字符串且不修改 `Builder` 状态（可重复调用，或在后续修改后再次 `build()`）。

### 7.1 路径方法

| 方法签名 | 返回值 | 说明 |
|----------|--------|------|
| `Builder path(String segment)` | `Builder` | 若 `hasText(segment)`（非 `null` 且 `trim()` 后非空）为真，则把 `trimSlash(segment)` 追加到 `pathList`；否则忽略（`null`、空白直接 no-op）。`trimSlash` 会去掉首尾 `/` 并把内部连续 `/` 折叠为一个，所以 `"a/b"` 作为**一个**条目保存；`"/"`、`"///"` 会通过 `hasText` 但 `trimSlash` 得到 `""`，该空串**会被加入 `pathList`**（占用 `removePath` 下标，但在 `build()` 时被过滤掉）。 |
| `Builder paths(String... segments)` | `Builder` | `segments` 为 `null` 或长度为 0 时 no-op；否则对每个元素调用 `path(s)`（`null`/空白元素忽略）。 |
| `Builder longPath(String fullPath)` | `Builder` | `fullPath` 为 `null` 或空白时 no-op；否则 `trimSlash(fullPath).replaceAll("/+", "/")` 后按 `/` 拆开，每个非空白片段分别加入 `pathList`。与 `path` 的区别：`path("a/b")` 只加 **1 个**条目 `"a/b"`，`longPath("a/b")` 拆成 **2 个**条目 `"a"`、`"b"`（影响 `removePath`/`removeLastPath` 的下标）。不处理 `.`、`..`、`?`、`#`，不做编码。 |
| `Builder removePath(int index)` | `Builder` | 0 起始下标；仅当 `0 <= index < pathList.size()` 时删除对应条目，**越界不抛异常，直接 no-op**；返回 `this`。注意 `path("/")` 产生的空串条目、`longPath` 拆出的条目都计入下标。 |
| `Builder removeLastPath()` | `Builder` | `pathList` 非空时删除最后一个条目，否则 no-op；返回 `this`。 |
| `Builder clearPaths()` | `Builder` | 清空 `pathList`；`baseUrl` 与参数不受影响。 |

路径行为示例：

```java
UrlBuilder u = UrlBuilder.getInstance().init("api.example.com");

u.path("v1").path("/users/").path("  ").build();
// "api.example.com/v1/users"（空白片段被忽略，斜杠被 trimSlash 去掉）

u.path("/").path("a").removePath(0).build();
// "api.example.com/a"：path("/") 虽然最终不输出，但确实占用了 pathList[0]
u.path("/").path("a").removePath(1).build();
// "api.example.com"：删掉的是 "a"，空串条目在 build 时被过滤

u.path("a/b").removePath(0).build();
// "api.example.com"：path("a/b") 只有 1 个条目，一次删除整个 "a/b"
u.longPath("a/b").removePath(0).build();
// "api.example.com/b"：longPath 拆成 ["a","b"]，只删掉 "a"
u.longPath("/a//b/c/").removePath(1).build();
// "api.example.com/a/c"
u.longPath("a/b/c").removeLastPath().build();
// "api.example.com/a/b"
u.path("a").path("b").clearPaths().path("c").build();
// "api.example.com/c"
```

### 7.2 查询参数方法

| 方法签名 | 返回值 | 说明 |
|----------|--------|------|
| `Builder param(String key, String value)` | `Builder` | 仅当 `hasText(key)`（非 `null` 且 `trim()` 后非空）时写入：`paramMap.put(key, value == null ? "" : value)`；否则忽略。**key 不会被 trim 或修改**（`" a "` 会以包含空格的原 key 写入）；`value == null` 转为 `""`；同 key 再次写入会覆盖旧值，但在 `LinkedHashMap` 中保留**首次插入的位置**；使用 `LinkedHashMap` 保持插入顺序。 |
| `Builder params(Map<String, String> params)` | `Builder` | `params` 为 `null` 或空 Map 时 no-op；否则直接 `paramMap.putAll(params)`。**与 `param` 不同，不做任何过滤**：`null` key、空串 key、纯空格 key、`null` value 都会写入；在 `build()` 中 null key/value 会因字符串拼接变成文本 `"null"`，空 key 会生成 `=value` 这样的参数。新 key 按传入 Map 的迭代顺序追加，已有 key 覆盖值但保留原位置。 |
| `Builder removeParam(String key)` | `Builder` | `paramMap.remove(key)`；key 不存在时 no-op；`key == null` 可删除通过 `params` 写入的 null key；返回 `this`。 |
| `Builder removeAllParam()` | `Builder` | 清空 `paramMap`；返回 `this`。 |
| `Builder clearAll()` | `Builder` | 同时清空 `pathList` 和 `paramMap`；`baseUrl` 不变；返回 `this`。 |
| `String build()` | `String` | 生成最终字符串；若 `baseUrl` 为 `null` 或空白（`!hasText(baseUrl)`）抛 `IllegalStateException("域名为空，请先调用 init() 初始化")`。否则见 [拼接规则](#8-build-拼接规则)。不修改 `Builder`，可多次调用。 |

参数行为与陷阱示例：

```java
UrlBuilder u = UrlBuilder.getInstance()
        .init("api.example.com")
        .alias("cdn").domain("cdn.example.com");

// 1) param：null value 变空串，空 key 被忽略
u.using("cdn")
 .param("a", null)     // -> a=
 .param(" ", "x")      // 空白 key 被忽略
 .param(null, "y")     // null key 被忽略
 .build();

// 2) params(Map)：null value / 空 key 原样进入，build 后出现 "null" 与空 key
Map<String, String> m = new LinkedHashMap<>();
m.put("a", null);
m.put("", "x");
m.put("ok", "1");
u.param("a", "0").params(m).build();
// "...?a=null&=x&ok=1"（a 被覆盖为 null，空 key 生成 "=x"）

// 3) 重复 key：后者覆盖前者，保留首次位置
u.param("a", "1").param("b", "2").param("a", "3").build();
// "...?a=3&b=2"

// 4) removeParam / removeAllParam / clearAll
u.param("a", "1").param("b", "2").removeParam("a").build(); // "...?b=2"
u.path("v1").param("a", "1").clearAll().build();            // ".../api.example.com"（无路径、无参数）
```

```kotlin
val u = UrlBuilder.getInstance()
    .init("api.example.com")
    .also { it.alias("cdn").domain("cdn.example.com") }

u.using("cdn")
    .path("img").path("avatar.png")
    .param("w", "100").param("h", null)
    .build()
// "cdn.example.com/img/avatar.png?w=100&h="
```

> Kotlin 中用 `also` 是因为 `alias(alias)` 返回 `DomainConfig` 而不是 `UrlBuilder`；`alias("cdn").domain("cdn.example.com")` 返回 `UrlBuilder`，所以也可以直接串在 `init(...)` 后面（`init(...).alias(...).domain(...)`）。

---

## 8. `build()` 拼接规则

源码：

```java
public String build() {
    if (!hasText(baseUrl)) {
        throw new IllegalStateException("域名为空，请先调用 init() 初始化");
    }

    String pathStr = pathList.stream()
            .filter(this::hasText)
            .collect(Collectors.joining("/"));

    StringBuilder url = new StringBuilder(baseUrl);
    if (hasText(pathStr)) url.append("/").append(pathStr);

    if (!paramMap.isEmpty()) {
        url.append("?");
        String query = paramMap.entrySet().stream()
                .map(e -> e.getKey() + "=" + e.getValue())
                .collect(Collectors.joining("&"));
        url.append(query);
    }
    return url.toString();
}

private boolean hasText(String s) {
    return s != null && !s.trim().isEmpty();
}
```

### 8.1 拼接步骤与规则

1. **校验 baseUrl**：`!hasText(baseUrl)`（`null` 或 `trim()` 后为空）抛 `IllegalStateException("域名为空，请先调用 init() 初始化")`。注意：用别名 `using("cdn")` 时，如果别名域名配置成空白字符串（例如 `domain(" ")`，仅绕过非空校验），这里也会抛同样的异常；消息统一提示调用 `init()`，即使实际是别名问题。
2. **拼接路径**：过滤 `pathList` 中 `hasText` 为假的条目（含 `path("/")` 产生的空串、通过反射/内部方式加入的空条目），剩余条目用单个 `/` 连接成 `pathStr`；若 `pathStr` 非空，追加 `"/" + pathStr`。**不会对 baseUrl 或路径片段做 URL 编码**；路径片段中的 `?`、`#`、`&`、空格、中文等直接进入结果，可能改变 URL 语义。
3. **拼接查询参数**：`paramMap` 非空时追加 `"?"`，然后把每个条目拼成 `key + "=" + value`，条目间用 `"&"` 连接；空 `paramMap` 不追加 `?`。**完全不做 URL 编码，也不做 HTML/JSON 转义**；key/value 中的 `&`、`=`、`#`、`?`、空格、中文、`%` 等原样输出，例如 `param("q", "hello world").param("cn", "中文")` 得到 `?q=hello world&cn=中文`（已实测）。
4. **顺序**：查询参数按 `LinkedHashMap` 插入顺序输出；覆盖已有 key 不改变位置；通过 `params(Map)` 新加入的 key 按传入 Map 的迭代顺序追加。
5. **值处理**：`param` 把 null value 存为 `""`，输出 `?k=`；`params` 允许 null value，字符串拼接后输出 `?k=null`（文本 `null`）；null key 同理输出 `null=value`。
6. **不添加末尾 `/`**：没有路径和参数时直接返回 `baseUrl`；不会自动补 `?`、`&` 或 `/`；已有 baseUrl 中的 `?`/`#` 不会被特殊处理（例如 `init("a.com?x=1")` 后再加 path 会得到 `a.com?x=1/path` 这类错误结构，应避免把 query/fragment 放进域名）。
7. **重复调用**：`build()` 是纯读取，不消费也不清空 `Builder`；修改后再次 `build()` 反映最新内容。

### 8.2 URL 编码缺失提醒

- 源码没有调用 `URLEncoder`、`Uri.encode` 或任何转义逻辑。
- 路径片段、参数 key/value 需要调用方自行编码；例如 Java 标准 `URLEncoder.encode("a b&c", StandardCharsets.UTF_8)` 得到 `a+b%26c`（空格变 `+`，属于表单编码；路径片段通常需要 `%20` 而不是 `+`，可用 `java.net.URI` 或替换处理，Android 可用 `Uri.encode`）。
- 工具的 `StringUtils.urlEncode` 也只是 `URLEncoder.encode`，不会自动应用在 `UrlBuilder` 中。
- 示例：

```java
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;

UrlBuilder u = UrlBuilder.getInstance().init("api.example.com");

String raw = u.path("search").param("q", "hello world&x=1").build();
// "api.example.com/search?q=hello world&x=1"（未编码，语义错误）

String encoded = u.path("search")
        .param("q", URLEncoder.encode("hello world&x=1", StandardCharsets.UTF_8))
        .build();
// "api.example.com/search?q=hello+world%26x%3D1"
```

```kotlin
val u = UrlBuilder.getInstance().init("api.example.com")
val encoded = u.path("search")
    .param("q", StringUtils.urlEncode("hello world&x=1")!!)
    .build()
// "api.example.com/search?q=hello+world%26x%3D1"
```

---

## 9. 完整 Java / Kotlin 示例

```java
import cn.panda.utils.library.UrlBuilder;

public class UrlExample {
    public static void main(String[] args) {
        UrlBuilder u = UrlBuilder.getInstance()
                .init("api.example.com/")
                .alias("cdn").domain("cdn.example.com/")
                .alias("pay").domain("pay.example.com");

        // 使用默认域名
        String users = u.path("v1").path("users")
                .param("page", "1")
                .param("size", "20")
                .build();
        // "api.example.com/v1/users?page=1&size=20"

        // 单次指定别名
        String img = u.path("cdn", "img").path("avatar.png").build();
        // "cdn.example.com/img/avatar.png"

        // 选择别名后复用 Builder
        String pay = u.using("pay")
                .longPath("/v2//orders/")
                .removePath(1)                 // 删除 "orders"
                .param("amount", "100")
                .build();
        // "pay.example.com/v2?amount=100"

        // 修改/读取配置
        String defaultDomain = u.getDefaultDomain(); // "api.example.com"
        String cdn = u.getDomain("cdn");             // "cdn.example.com"
    }
}
```

```kotlin
import cn.panda.utils.library.UrlBuilder

fun main() {
    val u = UrlBuilder.getInstance()
        .init("api.example.com/")
        .alias("cdn").domain("cdn.example.com/")

    val image = u.using("cdn")
        .path("img")
        .path("avatar.png")
        .param("w", "200")
        .param("h", "200")
        .build()
    // "cdn.example.com/img/avatar.png?w=200&h=200"

    val list = u.path("v1")
        .paths("users", "active")
        .param("page", "2")
        .build()
    // "api.example.com/v1/users/active?page=2"

    println(image)
    println(list)
}
```

> 以上示例得到的都是**不带协议头**的字符串（如 `api.example.com/v1/...`），因为当前 `trimSlash` 会把 `https://` 折叠为 `https:/`。如果业务需要 `https://` 完整 URL，在当前实现下不要直接把协议头传给 `init`/`domain`，应在调用方另行处理协议，或先修复 `trimSlash` 后重新评估。

---

## 10. 异常与边界汇总

| 场景 | 行为 |
|------|------|
| `alias(null)` / `alias("")` | `IllegalArgumentException("域名别名不能为空")` |
| `alias(" ").domain(...)` 或 `alias("a").domain(null)` / `domain("")` | `alias(" ")` 不报错；`domain(null)`/`domain("")` 抛 `IllegalArgumentException("域名不能为空")`；`domain(" ")` 写入 `" "`，后续 `build()` 抛 `IllegalStateException` |
| 直接向 `UrlBuilder.paths(...)` 传 String 实参 | Java 与 Kotlin 均重载二义（编译期错误）；用显式数组 / `using(alias).paths(...)` / 逐个 `path(...)` |
| `getDomain(unknown)` / `getDomain(null)` | `IllegalArgumentException("域名别名不存在: " + alias)` |
| `using(unknown)` / `path(alias, ...)` / `paths(alias, ...)` / `longPath(alias, ...)` 使用未知别名 | 立即抛 `IllegalArgumentException("域名别名不存在: " + alias)` |
| 未 `init`（`defaultDomain == null`）就 `path("x").build()` | `path` 不报错；`build()` 抛 `IllegalStateException("域名为空，请先调用 init() 初始化")` |
| `init(null)` / `init("")` / `init("   ")` 后 `build()` | `init` 不报错；`build()` 因 `hasText(baseUrl)` 为假抛 `IllegalStateException` |
| `init("https://api.example.com")` 后 `build()` | 不抛异常，但输出 `https:/api.example.com/...`（协议头被 `trimSlash` 破坏） |
| `path(null)` / `path("   ")` / `paths(null)` / `paths(new String[0])` / `longPath(null)` | no-op，不抛异常 |
| `path("/")` | 添加一个空串条目，`build()` 时被过滤不输出，但占用 `removePath` 下标 |
| `removePath(-1)` / `removePath(size)` / `removeLastPath()` 空列表 | no-op，不抛异常 |
| `param(null, "v")` / `param("   ", "v")` | 忽略，不抛异常 |
| `param("k", null)` | 存入 `""`，输出 `k=` |
| `params(null)` / `params(emptyMap)` | no-op |
| `params` 含 null key / null value / 空 key | 直接存入，`build()` 输出 `null` 文本或 `=value` |
| `removeParam(不存在的 key)` | no-op |
| `build()` 无路径、无参数 | 返回 `baseUrl` 本身 |
| `build()` 无路径、有参数 | `baseUrl + "?" + query` |
| `build()` 有路径、无参数 | `baseUrl + "/" + path` |
| `build()` 有路径、有参数 | `baseUrl + "/" + path + "?" + query` |
| 路径/参数含空格、中文、`&`、`=`、`?`、`#`、`%` | 原样拼接，不编码、不转义，由调用方负责 |
| `DomainConfig` 直接实例化 | 构造器包级私有，外部（跨包）无法 `new`；通过 `alias(alias)` 获取 |
| `Builder` 直接实例化 | 构造器包级私有，外部（跨包）无法 `new`；通过 `path/paths/longPath/using` 获取 |
