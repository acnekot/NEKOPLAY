package cc.catsuki.nekoplay

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalHapticFeedback
import kotlin.math.abs

// ======================= 迷你播放条的手势 =======================
// 几个主题的迷你播放条共用：左右滑切歌（左滑下一首、右滑上一首），上滑打开播放页。

internal enum class MiniAct { NONE, PREV, NEXT, OPEN }

/** 左右滑到哪了；内容跟着手指挪一点，松手弹回 */
@Stable internal class MiniSwipe {
    var dx by mutableFloatStateOf(0f)

    companion object {
        /** 横着滑过这么远（dp）松手才切歌 */
        const val SKIP_DP = 64f
        /** 往上滑过这么远（dp）松手才打开播放页 */
        const val OPEN_DP = 36f

        /** 松手时做什么；私人 FM 没有上一首，右滑不算 */
        fun act(dx: Float, dy: Float, side: Boolean, density: Float, fm: Boolean): MiniAct = when {
            !side -> if (-dy > OPEN_DP * density) MiniAct.OPEN else MiniAct.NONE
            dx < -SKIP_DP * density -> MiniAct.NEXT
            dx > SKIP_DP * density && !fm -> MiniAct.PREV
            else -> MiniAct.NONE
        }
    }
}

@Composable internal fun rememberMiniSwipe(): MiniSwipe = remember { MiniSwipe() }

/**
 * 挂在迷你播放条最外层。手指动过一小段后按方向定下是横滑还是上滑，之后不再变。
 * 子控件自己接走的移动不算：进度条碰到就拖，从它上面起手永远是拖进度；按住上一首 / 下一首快进时手指挪一点也不算。
 */
@Composable internal fun Modifier.miniSwipe(state: MiniSwipe, fm: Boolean, onOpen: () -> Unit): Modifier {
    val haptic = LocalHapticFeedback.current
    val open by rememberUpdatedState(onOpen)
    return pointerInput(fm) {
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false)
            var side = false
            while (true) {
                val ch = awaitPointerEvent().changes.firstOrNull { it.id == down.id } ?: return@awaitEachGesture
                if (!ch.pressed) return@awaitEachGesture
                val d = ch.position - down.position
                if (d.getDistance() <= viewConfiguration.touchSlop) continue
                side = abs(d.x) > abs(d.y)
                if (ch.isConsumed || ScrubController.dir != 0 || (!side && d.y > 0f)) return@awaitEachGesture
                ch.consume()
                break
            }
            var armed = false
            try {
                while (true) {
                    val ch = awaitPointerEvent().changes.firstOrNull { it.id == down.id } ?: break
                    val d = ch.position - down.position
                    val act = MiniSwipe.act(d.x, d.y, side, density, fm)
                    ch.consume()
                    if (!ch.pressed) {
                        when (act) {
                            MiniAct.NEXT -> Ctl.next()
                            MiniAct.PREV -> Ctl.prev()
                            MiniAct.OPEN -> open()
                            MiniAct.NONE -> {}
                        }
                        break
                    }
                    if (side) state.dx = d.x
                    // 过线时震一下，告诉手指可以松手了
                    if ((act != MiniAct.NONE) != armed) {
                        armed = !armed
                        if (armed) runCatching { haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove) }
                    }
                }
            } finally { state.dx = 0f }
        }
    }
}

/** 迷你播放条里的内容跟着横滑挪一点、淡一点 */
@Composable internal fun Modifier.miniSwipeShift(state: MiniSwipe): Modifier {
    val x = animateFloatAsState(state.dx, if (state.dx != 0f || AnimStyle.off) snap() else Motion.quick(), label = "miniSwipe")
    return graphicsLayer {
        translationX = x.value * .35f
        alpha = 1f - (abs(x.value) / (200f * density)).coerceAtMost(.5f)
    }
}
