package cc.catsuki.nekoplay

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch

/**
 * 全局的「撤销」：删歌、清空待播、恢复默认这类能恢复的操作先做，底部留 [WINDOW_MS] 毫秒的撤销条（ui/components/UndoBar.kt）。
 * 同时只留一条：又做了一件能撤销的事，前一件就当确定了。恢复不了的操作不走这里，先弹确认。
 */
object Undo {
    const val WINDOW_MS = 5_000L

    /** [text] 做了什么；[name] 对谁做的（歌名、歌单名），没有就留空；[commit] 等撤销时间过了才做的那一步 */
    class Item internal constructor(val text: String, val name: String, internal val commit: (() -> Unit)?, internal val undo: () -> Unit)

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var job: Job? = null

    /** 正在等撤销的那件事；界面据此显示撤销条 */
    val pending = MutableStateFlow<Item?>(null)

    fun offer(text: String, name: String = "", commit: (() -> Unit)? = null, undo: () -> Unit) {
        settle()
        val item = Item(text, name, commit, undo)
        synchronized(this) {
            pending.value = item
            job = scope.launch { delay(WINDOW_MS); take(item)?.commit?.invoke() }
        }
    }

    /** 点了「撤销」 */
    fun undo() { take()?.undo?.invoke() }

    /** 不等了，马上算数（又来一件新的、同步顺序之前要先删完） */
    fun settle() { take()?.commit?.invoke() }

    /** 取走等着的那件：撤销和到时间只会有一个拿到，不会既撤销又生效 */
    private fun take(only: Item? = null): Item? = synchronized(this) {
        val item = pending.value ?: return null
        if (only != null && item !== only) return null
        // 到时间的那次是计时协程自己来取，不能把自己取消掉
        if (only == null) job?.cancel()
        job = null; pending.value = null
        item
    }
}
