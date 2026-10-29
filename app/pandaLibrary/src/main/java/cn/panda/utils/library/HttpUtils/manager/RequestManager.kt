package cn.panda.utils.library.HttpUtils.manager

import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import okhttp3.Call
import java.util.concurrent.ConcurrentHashMap

class RequestManager {
    private val tagToCalls = ConcurrentHashMap<Any, MutableList<Call>>()
    private val allCalls = ConcurrentHashMap<Call, Any?>()
    private var paused = false

    // 生命周期绑定
    fun bindToLifecycle(lifecycle: Lifecycle): RequestManager {
        lifecycle.addObserver(LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_DESTROY) {
                cancelAll()
            }
        })
        return this
    }

    // 取消指定标签的请求
    fun cancel(tag: Any) {
        tagToCalls[tag]?.forEach { it.cancel() }
        tagToCalls.remove(tag)
    }

    // 取消所有请求
    fun cancelAll() {
        allCalls.keys.forEach { it.cancel() }
        allCalls.clear()
        tagToCalls.clear()
    }

    // 暂停请求队列
    fun pause() {
        paused = true
    }

    // 恢复请求队列
    fun resume() {
        paused = false
    }

    // 获取活跃请求数
    fun activeCount(): Int {
        return allCalls.count { !it.key.isCanceled() && it.key.isExecuted() }
    }

    // 获取排队请求数
    fun queuedCount(): Int {
        return allCalls.count { !it.key.isExecuted() && !it.key.isCanceled() }
    }

    // 注册请求（供 HttpUtils 内部使用，不自动执行，由调用方自行 enqueue/execute）
    internal fun registerCall(call: Call, tag: Any? = null) {
        if (paused) return

        allCalls[call] = tag
        tag?.let {
            tagToCalls.computeIfAbsent(it) { mutableListOf() }.add(call)
        }
    }

    // 请求完成后移除（供请求实现方在 finally 块中调用）
    internal fun unregisterCall(call: Call, tag: Any? = null) {
        allCalls.remove(call)
        tag?.let { tagToCalls[it]?.remove(call) }
    }
}