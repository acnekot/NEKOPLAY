package cc.catsuki.nekoplay

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toComposeImageBitmap
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.unit.Density
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertTrue

/** 逐字浮光 + 顶部停靠：当前句要落在顶部渐隐之下，不能看着像被切掉 */
class LyricTopAnchorTest {
    @Test fun topAnchorClearsFadeMask() {
        TestEnv.init()
        val keepStyle = LyricPref.style; val keepAnchor = LyricPref.anchor
        LyricPref.style = 3; LyricPref.anchor = 0
        val l = (0 until 12).map { LyricLine(it * 4000L, "Line $it lyric text", null) }
        val w = 400; val h = 600
        val scene = ImageComposeScene(w, h, Density(1f)) {
            CompositionLocalProvider(LocalPal provides Dark) {
                Box(Modifier.fillMaxSize().background(Dark.page)) { AmllLyricsFlow(l, 0, false, 0L) }
            }
        }
        try {
            var img = scene.render(0)
            repeat(20) { Thread.sleep(15); img = scene.render((it + 1) * 50_000_000L) }
            val px = img.toComposeImageBitmap().toPixelMap()
            val bg = px[w - 2, h / 2]
            fun ink(y: Int) = (0 until w).any { x -> val p = px[x, y]; abs(p.red - bg.red) + abs(p.green - bg.green) + abs(p.blue - bg.blue) > .3f }
            val firstInk = (0 until h).firstOrNull { ink(it) } ?: -1
            assertTrue(firstInk >= 0, "当前句应当画出来")
            // 顶部渐隐占高度 9%：第一行字的上沿要在它下面
            assertTrue(firstInk >= (h * .09f).toInt(), "当前句上沿 $firstInk 落进了顶部渐隐 ${(h * .09f).toInt()}")
        } finally { scene.close(); LyricPref.style = keepStyle; LyricPref.anchor = keepAnchor }
    }
}
