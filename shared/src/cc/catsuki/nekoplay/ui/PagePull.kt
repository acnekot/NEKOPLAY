package cc.catsuki.nekoplay

import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

/** 子页面顶部返回栏的高度（见 PageContent） */
internal val PAGE_BAR = 48.dp

/** 哪些页面能从返回栏往下拉退出。私人 FM 整页就是一块播放控制，和播放页一样收 */
internal fun Page?.pullable(): Boolean = this == Page.Fm

/**
 * 按住子页面顶上的返回栏往下拉：整页跟着手指走，露出底下的主页，松手时按播放页同一套门槛
 * （[PlayerSheet.shouldClose]）决定退出还是弹回。滑到底才真的离开这一页，离开后调 [onClosed]。
 */
@Stable internal class PagePull(private val scope: CoroutineScope, private val nav: Nav, private val onClosed: suspend PagePull.() -> Unit) {
    private val motion = PlayerMotion(scope, open = true, push = true)
    /** 页面被拉开了一截，底下要露出来 */
    val active: Boolean get() = !motion.atTop
    val closed: Boolean get() = motion.closed
    /** 0 = 原位，1 = 全拉下去了 */
    val progress: Float get() = motion.dragPx / motion.height
    fun topPx(h: Float): Float = motion.topPx(h)
    fun resize(h: Int) { motion.height = h.toFloat().coerceAtLeast(1f) }
    fun moveBy(dy: Float) = motion.moveBy(dy)
    fun reset() = motion.reset()

    fun release(vy: Float) {
        if (!PlayerSheet.shouldClose(motion.dragPx, motion.height, vy)) { motion.rebound(); return }
        scope.launch {
            motion.slideOut()
            // 半路上按了返回、又开了别的页面时 reset 会把它叫停，这时不能再退一页
            if (!motion.closed || !nav.stack.lastOrNull().pullable()) return@launch
            nav.clearPageFilter(); nav.stack.removeAt(nav.stack.lastIndex)
            onClosed()
        }
    }
}

@Composable internal fun rememberPagePull(onClosed: suspend PagePull.() -> Unit = {}): PagePull {
    val nav = LocalNav.current
    val scope = rememberCoroutineScope()
    return remember(nav) { PagePull(scope, nav, onClosed) }
}

/** 手势挂在不动的外层，只认按在返回栏里的手指；里面整页平移 */
internal fun Modifier.pagePull(pull: PagePull, on: Boolean): Modifier = this
    .onSizeChanged { pull.resize(it.height) }
    .pullToClose(on, pull::moveBy, pull::release, within = PAGE_BAR)
    .graphicsLayer { translationY = pull.topPx(size.height) }
