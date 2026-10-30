package cn.panda.utils.library.HttpUtils.client

import okhttp3.Cookie
import okhttp3.CookieJar
import okhttp3.HttpUrl

/**
 * 内存 Cookie 容器（H2-2）。
 *
 * OkHttp 默认使用 [CookieJar.NO_COOKIES]，也就是**不保存任何 cookie**，
 * 登录后拿到的 `Set-Cookie` 在下一次请求就丢了。
 *
 * 用法：
 * ```kotlin
 * val http = HttpClient.Builder()
 *     .cookieJar(MemoryCookieJar())
 *     .build()
 * ```
 *
 * 线程安全（内部加锁），过期 cookie 在读取时清理。
 */
class MemoryCookieJar : CookieJar {

    private val lock = Any()
    private val store = HashMap<String, MutableList<Cookie>>()

    override fun saveFromResponse(url: HttpUrl, cookies: List<Cookie>) {
        if (cookies.isEmpty()) return
        synchronized(lock) {
            val hostCookies = store.getOrPut(url.host) { mutableListOf() }
            cookies.forEach { cookie ->
                // 同名 + 同 path 的 cookie 视为被覆盖
                hostCookies.removeAll { it.name == cookie.name && it.path == cookie.path }
                if (cookie.expiresAt > System.currentTimeMillis()) {
                    hostCookies.add(cookie)
                }
            }
        }
    }

    override fun loadForRequest(url: HttpUrl): List<Cookie> {
        synchronized(lock) {
            val hostCookies = store[url.host] ?: return emptyList()
            val now = System.currentTimeMillis()
            hostCookies.removeAll { it.expiresAt <= now }
            return hostCookies.filter { it.matches(url) }
        }
    }

    /** 当前保存的 cookie 数量（调试 / 测试用）。 */
    fun size(): Int {
        synchronized(lock) {
            return store.values.sumOf { it.size }
        }
    }

    /** 清空所有 cookie。 */
    fun clear() {
        synchronized(lock) {
            store.clear()
        }
    }
}
