package cc.catsuki.nekoplay

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

enum class HeadsetAction { TOGGLE, NEXT, PREV }

/** 纯多击识别器：在时间窗内累计按键次数（1=播放/暂停，2=下一首，3=上一首） */
class HeadsetClickTracker(
    private val scope: CoroutineScope,
    private val windowMs: Long = 400L,
    private val onAction: (HeadsetAction) -> Unit,
) {
    private var clicks = 0
    private var pending: Job? = null

    fun press() {
        pending?.cancel()
        clicks++
        if (clicks >= 3) {
            clicks = 0
            onAction(HeadsetAction.PREV)
            return
        }
        pending = scope.launch {
            delay(windowMs)
            val count = clicks
            clicks = 0
            when (count) {
                1 -> onAction(HeadsetAction.TOGGLE)
                2 -> onAction(HeadsetAction.NEXT)
                else -> if (count >= 3) onAction(HeadsetAction.PREV)
            }
        }
    }

    fun reset() {
        pending?.cancel()
        pending = null
        clicks = 0
    }
}

/**
 * 耳机线控切歌设置与全局多击分发器：
 * 单击播放/暂停、双击下一首、三击上一首；关闭后停止响应线控切歌。
 */
object HeadsetControl {
    private val kv by lazy { Plat.prefs("ui") }
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var loaded = false

    var enabled by mutableStateOf(true)
        private set

    val isEnabled: Boolean
        get() {
            ensureLoaded()
            return enabled
        }

    private val tracker = HeadsetClickTracker(scope) { action ->
        when (action) {
            HeadsetAction.TOGGLE -> Ctl.toggle()
            HeadsetAction.NEXT -> Ctl.next()
            HeadsetAction.PREV -> Ctl.prev()
        }
    }

    fun ensureLoaded() {
        if (loaded) return
        loaded = true
        enabled = kv.getBoolean("headset_ctrl", true)
    }

    fun updateEnabled(on: Boolean) {
        ensureLoaded()
        enabled = on
        if (!on) tracker.reset()
        kv.edit().putBoolean("headset_ctrl", on).apply()
    }

    /** 处理耳机单键（HEADSETHOOK / PLAY_PAUSE）：返回 true 表示已拦截并走多击切歌逻辑 */
    fun handleButtonPress(): Boolean {
        if (!isEnabled) return false
        tracker.press()
        return true
    }
}
