package cc.catsuki.nekoplay

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned

/** 悬浮窗在歌词区域外面多留的边（dp）：描边和字形会稍微超出排版框，留边也让手指好点中 */
const val DESK_HIT_PAD_DP = 8

/** 手机悬浮歌词的点击区域：主歌词和副歌词（翻译 / 下一句）各自的位置，合起来就是悬浮窗该占的地方 */
internal class DeskHit {
    var main by mutableStateOf<Rect?>(null)
    var sub by mutableStateOf<Rect?>(null)
    /** [full] 时（控制条或解锁提示正在显示）返回 null，表示整条都要能点 */
    fun rect(full: Boolean, hasSub: Boolean): Rect? = if (full) null else main?.let { m -> sub?.takeIf { hasSub }?.let { hitUnion(m, it) } ?: m }
}

internal fun hitUnion(a: Rect, b: Rect) = Rect(minOf(a.left, b.left), minOf(a.top, b.top), maxOf(a.right, b.right), maxOf(a.bottom, b.bottom))

/** [on] 时记下这一块在整个界面里的位置 */
internal fun Modifier.hitTrack(on: Boolean, set: (Rect) -> Unit) = if (on) onGloballyPositioned { set(it.boundsInRoot()) } else this
