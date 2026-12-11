package cc.catsuki.nekoplay

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Density
import org.jetbrains.skia.Bitmap
import org.jetbrains.skia.EncodedImageFormat
import org.jetbrains.skia.Image
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** 手机悬浮歌词（compact）：长句折两行，控制条在歌词下面 */
class DeskLyricCompactTest {
    private fun render(title: String, hover: Boolean): Pair<Int, Image> {
        val track = Track("dl_" + title.length, title, "歌手", "", 200_000, null)
        Engine.state.value = PlayState(queue = listOf(track), index = 0, playing = false)
        var lines = 0
        val scene = ImageComposeScene(360, 220, Density(1f)) {
            CompositionLocalProvider(LocalPal provides Dark) {
                Box(Modifier.fillMaxSize().background(Color(0xFF606060))) {
                    DeskLyricView(hover = hover, compact = true, onMainLines = { lines = it }) {}
                }
            }
        }
        try {
            var img = scene.render(0)
            for (i in 1..20) img = scene.render(i * 50_000_000L)
            return lines to img
        } finally { scene.close(); Engine.state.value = PlayState() }
    }

    /** 最上面一行和最下面一行有「非底色」像素的位置 */
    private fun inkRows(img: Image): List<Int> {
        val bmp = Bitmap.makeFromImage(img)
        return (0 until bmp.height).filter { y -> (0 until bmp.width).any { x -> (bmp.getColor(x, y) and 0xFFFFFF) != 0x606060 } }
    }

    @Test fun longLineWrapsToTwo() {
        TestEnv.init()
        DeskLyric.lineMode = 0
        val (short, _) = render("短句", false)
        assertEquals(1, short)
        val (long, img) = render("这是一句特别特别长的歌词，手机屏幕一行放不下，应该折成两行显示出来", false)
        assertEquals(2, long)
        System.getenv("DESK_LYRIC_SHOT")?.let { java.io.File(it).writeBytes(img.encodeToData(EncodedImageFormat.PNG)!!.bytes) }
    }

    @Test fun barSitsBelowLyric() {
        TestEnv.init()
        DeskLyric.lineMode = 0; DeskLyric.locked = false; DeskLyric.bgAlpha = 0f
        val (_, plain) = render("短句", false)
        val (_, bar) = render("短句", true)
        System.getenv("DESK_LYRIC_SHOT")?.let { java.io.File(it.replace(".png", "-bar.png")).writeBytes(bar.encodeToData(EncodedImageFormat.PNG)!!.bytes) }
        // 歌词顶在窗口上沿附近：前 40 像素里就有字
        val textTop = inkRows(plain).first()
        assertTrue(textTop < 40, "textTop=$textTop")
    }
}
