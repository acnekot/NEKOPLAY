package cc.catsuki.nekoplay

import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/**
 * 子页面数据的内存缓存（最近 [MAX] 份）。重开应用后内存里没有，再去 [InfoCache] 拿上次存在本机的。
 *
 * 子页面层同一时间只留栈顶那一页，从「粉丝」「歌单」「专辑」这些页返回时上一页是重新建出来的：
 * 以前它的数据全丢了，整页先回到 00 / LOADING，背景图、头像要等接口回来才一张张重新冒出来。
 * 现在先拿上次的结果直接画出来（图片走 Coil 内存缓存，当帧就有），再到后台悄悄刷新。
 *
 * 曲库是常驻的，不会重建：别的页（「我的主页」、个人封面设置页）拿到同一份数据的新结果时，
 * 用 [watch] 读的地方会跟着换，不会一直停在启动时那份（比如在官方 App 里换了主页背景图）。
 */
internal object PageMemo {
    /** [gen] 是放进来时的 [InfoCache.gen]：退出登录、换账号会让它变，之前账号的页面数据一起作废 */
    private class Entry(val v: Any, val at: Long, val gen: Int = InfoCache.gen) { val ok get() = gen == InfoCache.gen }

    const val MAX = 64

    private val map = LinkedHashMap<String, Entry>()

    /** 和 [map] 同步的可观察副本：放进新结果时，正在显示这份数据的页面跟着重组 */
    private val live = mutableStateMapOf<String, Entry>()

    /** 取时间（测试里换掉） */
    internal var now: () -> Long = { System.currentTimeMillis() }

    /** 读一次就挪到末尾，超出时丢掉最前面的（类型不做检查：每种数据的 key 前缀各不相同） */
    @Suppress("UNCHECKED_CAST")
    fun <T : Any> peek(key: String): T? = synchronized(this) { map.remove(key)?.takeIf { it.ok }?.also { map[key] = it } }?.v as T?

    /** 读最新的一份并跟着它变（不挪动先后顺序） */
    @Suppress("UNCHECKED_CAST")
    fun <T : Any> watch(key: String): T? = live[key]?.takeIf { it.ok }?.v as T?

    /** 这份缓存放了多久（毫秒），没有就是 null */
    fun age(key: String): Long? = synchronized(this) { map[key]?.takeIf { it.ok }?.let { now() - it.at } }

    /** [at] 是拿到的时间，存在本机的旧内容传 0 */
    fun put(key: String, v: Any, at: Long = now()) = synchronized(this) {
        val e = Entry(v, at)
        map.remove(key); map[key] = e
        if (live[key]?.takeIf { it.ok }?.v != v) live[key] = e
        while (map.size > MAX) map.keys.first().let { map.remove(it); live.remove(it) }
    }

    fun drop(key: String) { synchronized(this) { map.remove(key); live.remove(key) } }

    fun clear() { synchronized(this) { map.clear(); live.clear() } }
}

/** 刷新失败后自动再试的次数上限（网络断了又回来的不算） */
private const val MAX_RETRY = 6

/**
 * 刷新没成之后等到什么时候再试：网络一回来（或换了一个网络）就试；[timed] 时另外按 30 秒起翻倍的间隔再试几次，
 * 应付「连着网但很差」。应用在后台时等回到前台。
 */
internal suspend fun waitForNet(n: Int, timed: Boolean) {
    val from = PluginLife.network.value
    val back: suspend () -> Unit = { PluginLife.network.first { it.online && it != from }; delay(NET_SETTLE_MS) }
    if (timed && n < MAX_RETRY) withTimeoutOrNull(netRetryDelay(n)) { back() } else back()
    AppLife.foreground.first { it }
}
/** 刚连上时往往还解析不了域名，等一下再发请求 */
private const val NET_SETTLE_MS = 800L
/** 测试里换成短的 */
internal var netRetryDelay: (Int) -> Long = ::retryDelay

/** 再试也一样的：内容不存在、音源不支持、要登录 */
private fun hopeless(e: Exception) = (e as? SourceError)?.code in setOf(ErrCode.NOT_FOUND, ErrCode.UNSUPPORTED, ErrCode.LOGIN)

/**
 * 先显示存在本机的（[had] 说现在还没东西显示时），再联网刷新；失败了留着现在的，等网络好了自动再来，直到刷新成功。
 * [load] 里只读音源插件：先用存下的内容跑一遍（[InfoCache.saved]），再联网跑一遍。
 * [quiet]：失败时页面上不写「加载失败、重试」，这时就算没东西显示也按时间自己重来。
 */
internal suspend fun <T : Any> keepFresh(
    had: () -> Boolean, load: suspend () -> T, onError: (Exception) -> Unit, quiet: Boolean = false, show: (v: T, fresh: Boolean) -> Unit,
) {
    if (!had()) InfoCache.saved(load)?.let { show(it, false) }
    var n = 0
    while (true) {
        try {
            show(load(), true)
            return
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            onError(e)
            if (hopeless(e)) return
        }
        waitForNet(n++, timed = quiet || had())
    }
}

/**
 * 页面数据：有缓存先显示缓存（内存里的当帧就有，没有就读存在本机的），同时到后台刷新，刷新到了再替换，见 [keepFresh]。
 * [onError] 处理加载失败（第二个参数：这时已经在显示缓存了）：返回非 null 就显示它（不进缓存），返回 null 就留着现在显示的。
 * 不带歌单、歌手这类 id 的数据，[key] 里要带上音源（见 [srcKey]）。[keepFor] 毫秒内刷新过的不再请求（首页来回滚动时用）。
 * 别的页刷新到同一个 [key] 的新结果时，这里也换成新的（常驻的曲库靠这个跟上）。
 */
@Composable internal fun <T : Any> rememberPageData(
    key: String,
    onError: ((Exception, Boolean) -> T?)? = null,
    refresh: Any? = null,
    keepFor: Long = 0,
    load: suspend () -> T,
): State<T?> {
    val own = produceState(PageMemo.peek<T>(key), key, refresh, InfoCache.gen) {
        value = PageMemo.peek<T>(key)
        if (value != null && (PageMemo.age(key) ?: Long.MAX_VALUE) < keepFor) return@produceState
        // 有没有真内容：[onError] 给的替代品不算
        var real = value != null
        keepFresh({ real }, load, { e -> onError?.invoke(e, real)?.let { value = it } }, quiet = onError == null) { v, fresh ->
            real = true
            // 读存下的内容时别的页可能已经联网拿到了，不拿旧的盖它
            val now = if (fresh) null else PageMemo.peek<T>(key)
            if (now == null) PageMemo.put(key, v, if (fresh) PageMemo.now() else 0L)
            if ((now ?: v) != value) value = now ?: v
        }
    }
    return remember(key, own) { derivedStateOf { PageMemo.watch<T>(key) ?: own.value } }
}

/** 首页的榜单、新碟、推荐歌单多久刷新一次 */
internal const val HOME_KEEP_MS = 30 * 60_000L

/** 日推、收藏、排行榜这类没有 id 的数据在缓存里的位置：按现在的首页来源分开 */
internal fun srcKey(name: String): String = name + "@" + Plugins.main()?.id.orEmpty()

/** 发现页（支持多音源胶囊切换）数据的缓存键：按当前选中的发现音源分开 */
internal fun browseKey(name: String, cap: String): String = name + "@" + (BrowseSource.plugin(cap) ?: Plugins.main()?.id.orEmpty())

/**
 * 一页页往下翻的列表：第一页先显示上次存在本机的，联网拿到新的整页换掉，再接着往下翻。
 * [fetch] 按已有条数取下一页，返回（这一页，还有没有更多）。
 */
@Stable internal class PagedList<T : Any>(private val id: (T) -> String, private val fetch: suspend (offset: Int) -> Pair<List<T>, Boolean>) {
    val list = mutableStateListOf<T>()
    var more by mutableStateOf(true); private set
    var busy by mutableStateOf(false); private set
    var err by mutableStateOf<String?>(null); private set

    /** 现在显示的是存下的第一页，还没换成新的 */
    private var saved = false
    private var giveUp = false

    /** 打开页面时调用：加载第一页，没成就等网络好了自动再来 */
    suspend fun open() {
        next()
        var n = 0
        while (err != null && !giveUp) { waitForNet(n++, timed = saved); if (err != null) retry() }
    }

    suspend fun retry() { err = null; more = true; next() }

    suspend fun next() {
        if (busy || !more) return
        busy = true
        try {
            if (list.isEmpty()) InfoCache.saved { fetch(0) }?.first?.let { l -> list += l.distinctBy(id); saved = list.isNotEmpty() }
            val (l, m) = fetch(if (saved) 0 else list.size)
            if (saved) { saved = false; Snapshot.withMutableSnapshot { list.clear(); list += l.distinctBy(id) }; more = m && l.isNotEmpty() }
            else { val add = l.distinctBy(id).filter { x -> list.none { id(it) == id(x) } }; list += add; more = m && add.isNotEmpty() }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            err = e.message ?: e.toString(); more = false; giveUp = hopeless(e)
        } finally { busy = false }
    }
}

/** 打开时加载第一页，快滚到底时接着翻 */
@Composable internal fun <T : Any> PagedLoad(pages: PagedList<T>, ls: LazyListState) = PagedLoad(pages, ls.nearEnd())

@Composable internal fun <T : Any> PagedLoad(pages: PagedList<T>, end: Boolean) {
    LaunchedEffect(pages) { pages.open() }
    // 翻页放在页面自己的协程里跑：下面几个值一变这个效果就重启，直接在里面加载会把自己取消掉
    val scope = rememberCoroutineScope()
    LaunchedEffect(pages, end, pages.list.size, pages.busy) { if (end && !pages.busy && pages.list.isNotEmpty()) scope.launch { pages.next() } }
}

/** 列表最后一行：加载中、失败（带重试）、到底 */
@Composable internal fun PagedTail(pages: PagedList<*>, modifier: Modifier = Modifier.padding(vertical = 20.dp)) {
    val scope = rememberCoroutineScope()
    ListTail(pages.err, pages.busy, pages.list.isEmpty(), pages.more, modifier) { scope.launch { pages.retry() } }
}
