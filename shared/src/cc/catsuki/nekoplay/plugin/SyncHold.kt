package cc.catsuki.nekoplay

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.transformLatest

/**
 * 后台保持联网：有插件队列报了 live（[QueueSlots.Status]），或者正在下载、上传云盘时，应用在后台也要能联网、计时。
 * 要不要保持由这里定，怎么保持看平台：安卓开前台服务并拿唤醒锁（SyncHoldService）；桌面本来就一直在跑；
 * iOS 只有正在出声时系统才让应用在后台运行，没有别的办法，停着时会断，回到前台再连。
 *
 * 插件队列：在前台或正在放歌时一直保持；在后台又没在放歌，最多再保持 [idleMs]，免得忘了关一直耗电。
 * 下载、上传：做完就放开。
 */
object SyncHold {
    @kotlin.concurrent.Volatile var idleMs = 30 * 60_000L

    /** 要保持的那份队列的名字和状态，通知上用；null 是不用保持 */
    data class Hold(val title: String, val text: String, val transfer: Boolean = false)

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    private fun live(s: QueueSlots.Slots): Hold? {
        val (key, info) = s.info.entries.firstOrNull { it.value.status?.live == true } ?: return null
        val title = Plugins.get(key.substringBefore('/'))?.let { p -> PluginQueues.of(p).firstOrNull { it.key == key }?.title }
        return Hold(title.orEmpty(), info.status?.text.orEmpty())
    }

    private val hold = QueueSlots.state.map(::live).distinctUntilChanged()

    @OptIn(ExperimentalCoroutinesApi::class)
    private val allowed = combine(hold.map { it != null }, AppLife.foreground, Engine.state.map { it.playing || it.loading }) { on, front, play -> on to (front || play) }
        .distinctUntilChanged()
        .transformLatest { (on, busy) ->
            emit(on)
            if (on && !busy) { delay(idleMs); emit(false) }
        }

    /** 插件队列要不要保持 */
    val queue: StateFlow<Hold?> by lazy { combine(hold, allowed) { h, ok -> h.takeIf { ok } }.stateIn(scope, SharingStarted.Eagerly, null) }

    private val work = combine(Downloads.jobs.map { it.size }, CloudUpload.items.map { m -> m.values.count { it.busy } }) { down, up ->
        when {
            down > 0 -> Hold(tr("正在下载"), tr("还剩 %d 首").replace("%d", "$down"), transfer = true)
            up > 0 -> Hold(tr("正在上传到云盘"), tr("还剩 %d 首").replace("%d", "$up"), transfer = true)
            else -> null
        }
    }.distinctUntilChanged()

    val state: StateFlow<Hold?> by lazy { combine(queue, work) { q, w -> q ?: w }.stateIn(scope, SharingStarted.Eagerly, null) }
}
