package cc.catsuki.nekoplay

import androidx.compose.runtime.*
import cc.catsuki.nekoplay.mix.BeatGrid
import cc.catsuki.nekoplay.mix.MixAnalysis
import kotlinx.coroutines.delay

// 私人 FM 页 ON AIR 左边红点的亮度：测出节拍的歌跟着拍子闪，没测出（或还在测）的慢慢呼吸，不拿猜的 BPM 充数。

/** 最暗时的亮度 */
private const val DIM = .25f
/** 拍点前这么久开始亮，正好在拍点上最亮 */
private const val RISE_MS = 40f
/** 亮了以后最多这么久暗下去；快歌按一拍的四分之三算，两拍之间总有一段暗的 */
private const val FALL_MS = 450f
/**
 * 呼吸和暗下去的时候隔这么久再画下一帧：变得慢，一秒画 20 / 30 次看不出差别，不用每帧都重画整个窗口。往上亮的那一下照旧逐帧。
 * 比 3 帧 / 2 帧（60Hz 的 50 / 33 毫秒）略短：60Hz 上正好隔这么多帧，要帧马上就给的时候（软件渲染、高刷屏）也不会画得更勤
 */
private const val BREATH_GAP_MS = 45L
private const val BREATH_CYCLE_MS = 1_800L
private const val FALL_GAP_MS = 28L
/** 一首歌放稳这么久才去测节拍：连着跳歌时不白费流量和电 */
private const val SETTLE_MS = 1_200L

/** 红点对拍子用的播放位置；没有声音设备的性能测试会换成模拟的 */
internal var onAirPosition: () -> Long? = Engine::livePosition

private fun fallMs(beatMs: Float) = minOf(beatMs * .75f, FALL_MS)

/** 离上一拍 [since] 毫秒时的亮度 */
internal fun beatGlow(since: Float, beatMs: Float): Float {
    val left = beatMs - since
    val k = if (left < RISE_MS) 1f - left / RISE_MS else (1f - since / fallMs(beatMs)).coerceAtLeast(0f).let { it * it }
    return DIM + (1f - DIM) * k
}

/** 没有节拍可跟时的呼吸：0.9 秒暗下去、0.9 秒亮回来 */
internal fun breathGlow(ms: Long, dim: Float = DIM): Float {
    val k = ms % BREATH_CYCLE_MS / (BREATH_CYCLE_MS / 2f)
    return 1f - (1f - dim) * if (k < 1f) k else 2f - k
}

/**
 * 红点现在的亮度，只在绘制时读。暂停、关了动效或系统把动画调成 0 时一直亮着不闪；
 * 播放页盖在上面时停下来，不白画。遥控别的设备时进度不准，只呼吸。
 */
@Composable internal fun rememberOnAirGlow(track: Track?, live: Boolean): FloatState {
    val nav = LocalNav.current
    val glow = remember { mutableFloatStateOf(1f) }
    val run = live && track != null && !AnimStyle.off && !nav.player
    val remote = Remote.active.collectAsState().value != null
    var grid by remember(track?.id) { mutableStateOf<BeatGrid?>(null) }
    LaunchedEffect(track?.id, run, remote) {
        if (!run || remote || grid != null || lyricInstant()) return@LaunchedEffect
        delay(SETTLE_MS)
        grid = MixAnalysis.beat(track)
    }
    val beat = grid.takeIf { !remote }
    LaunchedEffect(track?.id, run, beat) {
        glow.floatValue = 1f
        if (!run || lyricInstant()) return@LaunchedEffect
        if (beat == null) breathe(glow) else followBeat(glow, beat)
    }
    return glow
}

/** 呼吸动效（约 20fps，隔 [BREATH_GAP_MS] 再画下一帧）：[cycles] > 0 时呼吸这么多次后停在全亮，否则一直呼吸 */
internal suspend fun breathe(glow: MutableFloatState, cycles: Int = 0, dim: Float = DIM) {
    var t0 = -1L
    val limit = if (cycles > 0) cycles * BREATH_CYCLE_MS else Long.MAX_VALUE
    while (true) {
        var elapsed = 0L
        withFrameMillis { f ->
            if (t0 < 0) t0 = f
            elapsed = (f - t0).coerceAtLeast(0L)
            glow.floatValue = if (elapsed >= limit) 1f else breathGlow(elapsed, dim)
        }
        if (elapsed >= limit) return
        delay(BREATH_GAP_MS)
    }
}

/** 每一拍重新对一次播放器的实际位置（拖进度、变速后下一拍就对上），画完这一下就睡到下一拍 */
internal suspend fun followBeat(glow: MutableFloatState, g: BeatGrid, position: () -> Long? = onAirPosition): Nothing {
    var last = -1L
    while (true) {
        var pos = -1L; var t0 = 0L
        withFrameMillis { f -> pos = position() ?: -1L; t0 = f }
        // 缓冲、还没出声时位置不走：不闪，等它走起来
        if (pos < 0 || pos == last) { glow.floatValue = DIM; delay(60); continue }
        last = pos
        var since = g.since(pos.toFloat())
        while (true) {
            glow.floatValue = beatGlow(since, g.beatMs)
            if (since >= fallMs(g.beatMs) && g.beatMs - since > RISE_MS) break
            if (g.beatMs - since > RISE_MS + FALL_GAP_MS + 17) delay(FALL_GAP_MS)
            withFrameMillis { f -> since = g.since(pos + (f - t0).toFloat()) }
        }
        delay((g.beatMs - since - RISE_MS).toLong().coerceAtLeast(16))
    }
}
