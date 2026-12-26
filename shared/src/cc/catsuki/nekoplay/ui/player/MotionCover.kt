package cc.catsuki.nekoplay

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import java.io.File

/** 停在一首歌上这么久才去取动态封面：打开播放页的动画先走完，连着切歌也不白下 */
private const val MOTION_WAIT_MS = 700L

/**
 * 播放页封面上盖一层动态封面（尝鲜功能，默认关）。放在封面那个 Box 里、静态封面后面。
 * 只在播放页开着、露着大封面时有；收起、切歌词时马上拿掉，飞回去的始终是静态封面。
 */
@Composable internal fun BoxScope.MotionCover(id: String) {
    if (!Labs.on(MotionCovers.LAB) || UiPref.lowMem || LocalStill.current != null) return
    val nav = LocalNav.current
    if (!nav.player || nav.comments != null || (nav.lyrics && !Screen.wide)) return
    var file by remember(id) { mutableStateOf<File?>(null) }
    LaunchedEffect(id) {
        delay(MOTION_WAIT_MS)
        try { file = MotionCovers.file(id) } catch (e: CancellationException) { throw e } catch (_: Exception) { /* 取不到就一直用静态封面 */ }
    }
    val f = file ?: return
    val front by AppLife.foreground.collectAsState()
    val st by Now.state.collectAsState()
    var ready by remember(f) { mutableStateOf(false) }
    val a by animateFloatAsState(if (ready) 1f else 0f, tween(Motion.crossfadeMs), label = "motionCover")
    Box(Modifier.matchParentSize().graphicsLayer { alpha = a }) {
        Plat.impl.LoopVideo(f, Modifier.matchParentSize(), front && st.playing) { ready = true }
    }
}
