package cc.catsuki.nekoplay

import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged

/** 各样式的歌词摘要、翻译按钮和整页歌词共用一次加载和一次译文更新订阅。 */
internal class PlayerLyrics(
    val id: String?,
    val lines: State<List<LyricLine>?>,
    val showing: State<Boolean>,
)

internal val LocalPlayerLyrics = compositionLocalOf<PlayerLyrics?> { null }

@Composable internal fun rememberPlayerLyrics(id: String?, progress: State<Float>): PlayerLyrics {
    val lines = rememberLyricLines(id)
    return remember(id, lines, progress) { PlayerLyrics(id, lines, derivedStateOf { progress.value > .001f }) }
}

/** 切歌或更新译文时先按新列表取当前句。用进度流作键，避免对整首歌词求哈希。 */
@Composable internal fun rememberLyricIndex(lines: List<LyricLine>, offset: Long): State<Int> {
    if (lines.isEmpty()) return remember { mutableIntStateOf(-1) }
    if (LocalStill.current != null) return remember { mutableIntStateOf(STILL_LINE) }
    val progress = remember(lines, offset) {
        combine(Now.position, Now.posKnown) { pos, known -> if (known) Lrc.indexAt(lines, pos + offset) else -1 }.distinctUntilChanged()
    }
    return key(progress) {
        progress.collectAsState(if (Now.posKnown.value) Lrc.indexAt(lines, Now.position.value + offset) else -1)
    }
}
