package cc.catsuki.nekoplay

import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull

/**
 * 断网重试的节奏，播放和下载共用（只算该怎么办，不碰网络）。
 *
 * - 设备明确没网：一直等到网络回来；
 * - 说是有网但连不上：同一件事试 [PER_ITEM] 次，再不行跳过它试一次别的；别的也不行就是网络的问题，留在原地等；
 * - 从第一次失败算起最多 [maxMs]。安卓的播放服务停下来十分钟后就不是前台服务了，之后系统会断网，再等也没用。
 */
internal class NetRetry(private val maxMs: Long = MAX_MS) {
    sealed interface Step {
        /** [first]：这一轮的第一次，该告诉用户 */
        data class Wait(val ms: Long, val first: Boolean) : Step
        data object Skip : Step
        data object GiveUp : Step
    }

    private var since = 0L
    private var item = ""
    private var at = 0L
    private var tries = 0
    private var skipped = false
    private var skipping = false

    /** [pos] 是出错时放到哪：比上次又往前走了一截，说明中间好过，重新算 */
    fun next(id: String, pos: Long, offline: Boolean, now: Long, canSkip: Boolean = true): Step {
        val went = if (id == item) pos - at > PROGRESS_MS else !skipping
        val first = since == 0L || went
        if (first) { reset(); since = now }
        skipping = false; item = id; at = pos
        return when {
            now - since >= maxMs -> Step.GiveUp
            canSkip && !offline && !skipped && tries >= PER_ITEM -> { skipped = true; skipping = true; tries = 0; Step.Skip }
            else -> Step.Wait(minOf(MAX_WAIT_MS, 1000L shl minOf(tries++, 5)), first)
        }
    }

    /** 网络刚回来：等待时间从头算，但总时长照旧 */
    fun kicked() { tries = 0 }
    fun reset() { since = 0L; item = ""; at = 0L; tries = 0; skipped = false; skipping = false }

    companion object {
        const val MAX_MS = 9 * 60_000L
        const val PER_ITEM = 4
        const val MAX_WAIT_MS = 30_000L
        private const val PROGRESS_MS = 5_000L
    }
}

/** 网络情况：等它回来，以及分清「连不上」和「歌本身放不了」 */
internal object NetWait {
    /** 每个插件最近一次请求是不是连不上：错误经过脚本以后只剩文字，插件还可能换了说法，靠文字认不出来 */
    private val failedAt = HashMap<String, Long>()
    fun note(pid: String, ok: Boolean) = synchronized(failedAt) { if (ok) failedAt.remove(pid) else failedAt[pid] = System.currentTimeMillis() }

    /** 这个插件（不给就是随便哪个）最后一次请求没连上，之后也没有连上过 */
    fun down(pid: String? = null): Boolean = synchronized(failedAt) {
        val from = System.currentTimeMillis() - NetRetry.MAX_MS
        if (pid != null) (failedAt[pid] ?: 0L) > from else failedAt.values.any { it > from }
    }

    val offline: Boolean get() = !PluginLife.network.value.online

    /** 等 [ms]；网络恢复、换了网络或者回到前台就提前结束，返回 true */
    suspend fun pause(ms: Long): Boolean {
        val net = PluginLife.network.value
        var back = AppLife.foreground.value
        return withTimeoutOrNull(ms) {
            combine(PluginLife.network, AppLife.foreground) { n, f -> n to f }.first { (n, f) ->
                val opened = f && !back
                back = f
                opened || (n.online && (!net.online || n.id != net.id))
            }
        } != null
    }

    /** 音频地址是不是要经过外面的网络（本机文件和本机转发的不算） */
    fun remote(url: String?): Boolean = url != null && url.startsWith("http", ignoreCase = true) && NetAddr.host(url)?.let { it != "localhost" && it != "::1" && !it.startsWith("127.") } == true
}
