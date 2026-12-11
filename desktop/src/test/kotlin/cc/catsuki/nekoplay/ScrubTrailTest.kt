package cc.catsuki.nekoplay

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import org.jetbrains.skia.Bitmap
import org.jetbrains.skia.Image
import kotlin.test.Test
import kotlin.test.assertTrue

class ScrubTrailTest {
    /** 按下进度条时线用 150ms 匀速追上手指，中途停在半路，之后到达手指位置 */
    @Test fun pressTrailsToFinger() {
        TestEnv.init()
        Engine.position.value = 0L
        val pal = Dark
        val scene = ImageComposeScene(400, 16, Density(1f)) {
            CompositionLocalProvider(LocalPal provides pal) { ScrubBar(100_000L, 16.dp) }
        }
        fun filledTo(img: Image): Int {
            val bmp = Bitmap.makeFromImage(img); val want = pal.p.toArgb()
            var x = 0
            while (x < 400 && bmp.getColor(x, 8) == want) x++
            return x
        }
        try {
            scene.render(0)
            scene.sendPointerEvent(PointerEventType.Press, Offset(320f, 8f), timeMillis = 0)
            val mid = filledTo(scene.render(75 * 1_000_000L))
            val end = filledTo(scene.render(300 * 1_000_000L))
            assertTrue(mid in 40..280, "按下 75ms 时线应当在半路，实际到 $mid")
            assertTrue(end >= 314, "150ms 后线应当追上手指，实际到 $end")
            scene.sendPointerEvent(PointerEventType.Release, Offset(320f, 8f), timeMillis = 320)
        } finally { scene.close(); Engine.position.value = 0L }
    }
}
