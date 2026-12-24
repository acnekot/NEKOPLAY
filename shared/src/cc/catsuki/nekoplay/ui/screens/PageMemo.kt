package cc.catsuki.nekoplay

import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import kotlinx.coroutines.CancellationException

/**
 * 子页面数据的内存缓存（最近 [MAX] 份）。
 *
 * 子页面层同一时间只留栈顶那一页，从「粉丝」「歌单」「专辑」这些页返回时上一页是重新建出来的：
 * 以前它的数据全丢了，整页先回到 00 / LOADING，背景图、头像要等接口回来才一张张重新冒出来。
 * 现在先拿上次的结果直接画出来（图片走 Coil 内存缓存，当帧就有），再到后台悄悄刷新。
 *
 * 曲库是常驻的，不会重建：别的页（「我的主页」、个人资料背景设置页）拿到同一份数据的新结果时，
 * 用 [watch] 读的地方会跟着换，不会一直停在启动时那份（比如在官方 App 里换了主页背景图）。
 */
internal object PageMemo {
    private class Entry(val v: Any, val at: Long)

    const val MAX = 64

    private val map = LinkedHashMap<String, Entry>()

    /** 和 [map] 同步的可观察副本：放进新结果时，正在显示这份数据的页面跟着重组 */
    private val live = mutableStateMapOf<String, Any>()

    /** 取时间（测试里换掉） */
    internal var now: () -> Long = { System.currentTimeMillis() }

    /** 读一次就挪到末尾，超出时丢掉最前面的（类型不做检查：每种数据的 key 前缀各不相同） */
    @Suppress("UNCHECKED_CAST")
    fun <T : Any> peek(key: String): T? = synchronized(this) { map.remove(key)?.also { map[key] = it } }?.v as T?

    /** 读最新的一份并跟着它变（不挪动先后顺序） */
    @Suppress("UNCHECKED_CAST")
    fun <T : Any> watch(key: String): T? = live[key] as T?

    /** 这份缓存放了多久（毫秒），没有就是 null */
    fun age(key: String): Long? = synchronized(this) { map[key]?.let { now() - it.at } }

    fun put(key: String, v: Any) = synchronized(this) {
        map.remove(key); map[key] = Entry(v, now())
        if (live[key] != v) live[key] = v
        while (map.size > MAX) map.keys.first().let { map.remove(it); live.remove(it) }
    }

    fun drop(key: String) { synchronized(this) { map.remove(key); live.remove(key) } }

    fun clear() { synchronized(this) { map.clear(); live.clear() } }
}

/**
 * 页面数据：有缓存先显示缓存，同时到后台刷新一次，刷新到了再替换。
 * [onError] 处理加载失败（第二个参数：这时已经在显示缓存了）：返回非 null 就显示它（不进缓存），返回 null 就留着现在显示的。
 * 别的页刷新到同一个 [key] 的新结果时，这里也换成新的（常驻的曲库靠这个跟上）。
 */
@Composable internal fun <T : Any> rememberPageData(
    key: String,
    onError: (Exception, Boolean) -> T? = { _, _ -> null },
    refresh: Any? = null,
    load: suspend () -> T,
): State<T?> {
    val own = produceState(PageMemo.peek<T>(key), key, refresh) {
        try {
            val fresh = load()
            PageMemo.put(key, fresh)
            if (fresh != value) value = fresh
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            onError(e, value != null)?.let { value = it }
        }
    }
    return remember(key, own) { derivedStateOf { PageMemo.watch<T>(key) ?: own.value } }
}
