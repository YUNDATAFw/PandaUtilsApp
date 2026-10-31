package cn.panda.utils.library.HttpUtils.request

import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.LifecycleOwner

/**
 * H2-5：轻量级生命周期绑定。
 *
 * 用法：
 * ```kotlin
 * http.get(url)
 *     .bindToLifecycle(this)  // this: LifecycleOwner (Activity/Fragment)
 *     .execute()
 * ```
 *
 * 不再需要 `RequestManager`，直接把取消逻辑绑定到生命周期的 `ON_DESTROY`。
 */
fun <T : RequestBuilder<T>> T.bindToLifecycle(owner: LifecycleOwner): T {
    owner.lifecycle.addObserver(LifecycleEventObserver { _, event ->
        if (event == Lifecycle.Event.ON_DESTROY) {
            this.cancel()
        }
    })
    return this
}

/** 兼容旧式：直接传 Lifecycle 对象。 */
fun <T : RequestBuilder<T>> T.bindToLifecycle(lifecycle: Lifecycle): T {
    lifecycle.addObserver(LifecycleEventObserver { _, event ->
        if (event == Lifecycle.Event.ON_DESTROY) {
            this.cancel()
        }
    })
    return this
}