package cc.catsuki.nekoplay

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PixelMap
import androidx.compose.ui.graphics.toComposeImageBitmap
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.unit.Density
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertTrue

/** 拖动进度条：方块立刻跟手，进度线 150ms 匀速追上（拖尾），不能一按就跳到位 */
class ScrubTrailTest {
    @Test fun fillTrailsFingerOnPress() {
        TestEnv.init()
        val keepStyle = AnimStyle.style
        AnimStyle.style = 0
        assertTrue(!AnimStyle.off, "测试要在动画开着时跑")
        val w = 400; val h = 16
        val scene = ImageComposeScene(w, h, Density(1f)) {
            CompositionLocalProvider(LocalPal provides Dark) { Box(Modifier.fillMaxSize().background(Dark.page)) { ScrubBar(100_000L) } }
        }
        fun near(a: Color, b: Color) = abs(a.red - b.red) + abs(a.green - b.green) + abs(a.blue - b.blue) < .12f
        // 进度线最右端：沿中线从左往右数连续的主色像素，避开手指处的方块
        fun fillEnd(px: PixelMap): Int { var x = 0; while (x < 280 && near(px[x, h / 2], Dark.p)) x++; return x }
        fun at(ms: Long): PixelMap { Thread.sleep(15); return scene.render(ms * 1_000_000L).toComposeImageBitmap().toPixelMap() }
        try {
            at(0); at(16)
            val before = fillEnd(at(32))
            assertTrue(before < 8, "还没按下时进度应当在开头，实际 $before")
            scene.sendPointerEvent(PointerEventType.Press, Offset(w * .75f, h / 2f))
            at(48)                                        // 动画在这一帧拿到起点
            val mid = fillEnd(at(48 + SCRUB_TRAIL_MS / 2L))
            assertTrue(mid in 90..230, "按下 ${SCRUB_TRAIL_MS / 2}ms 时进度线应当在半路（约 150px），实际 $mid")
            at(48 + SCRUB_TRAIL_MS.toLong())
            val done = fillEnd(at(48 + 2L * SCRUB_TRAIL_MS))
            assertTrue(done >= 280, "按下 ${2 * SCRUB_TRAIL_MS}ms 后进度线应当追到手指（300px 附近），实际 $done")
        } finally { scene.close(); AnimStyle.style = keepStyle }
    }
}
