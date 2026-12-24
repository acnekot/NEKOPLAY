package cc.catsuki.nekoplay

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch

/**
 * 私人 FM 的「不喜欢」：先切到下一首，留 [WINDOW_MS] 毫秒可以撤销，过了才真的告诉音源别再推。
 * 撤销就把那首切回来。控制别的设备时没法撤销，直接走 [Ctl.fmTrash]。
 */
object FmTrash {
    const val WINDOW_MS = Undo.WINDOW_MS
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var job: Job? = null

    /** 正在等撤销的那首；界面上据此显示撤销条 */
    val pending = MutableStateFlow<Track?>(null)

    fun trash(t: Track) {
        if (Remote.active.value != null) { Ctl.fmTrash(); return }
        commit()
        pending.value = t
        Ctl.next()
        job = scope.launch {
            delay(WINDOW_MS)
            if (pending.value?.id == t.id) commit()
        }
    }

    /** 不喜欢正在放的这首（播放页、迷你播放条、电脑底栏的按钮） */
    fun trashCurrent() { Now.state.value.current?.let { trash(it) } }

    /** 撤销：不发给音源，切回那首 */
    fun undo() {
        val t = pending.value ?: return
        job?.cancel(); job = null; pending.value = null
        val i = Now.state.value.queue.indexOfFirst { it.id == t.id }
        if (i >= 0) Ctl.playAt(i)
    }

    /** 把等着的那首真正标成不喜欢（换下一个不喜欢、或时间到时调用） */
    private fun commit() {
        val t = pending.value ?: return
        job?.cancel(); job = null; pending.value = null
        scope.launch { runCatching { SourceApi.fmTrash(t.id) } }
    }
}
