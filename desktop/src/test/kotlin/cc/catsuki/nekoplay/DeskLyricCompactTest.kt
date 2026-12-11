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
    private var lastHit: androidx.compose.ui.geometry.Rect? = null
    private var hitCalls = 0

    private fun render(title: String, hover: Boolean): Pair<Int, Image> {
        val track = Track("dl_" + title.length, title, "歌手", "", 200_000, null)
        Engine.state.value = PlayState(queue = listOf(track), index = 0, playing = false)
        var lines = 0
        val scene = ImageComposeScene(360, 220, Density(1f)) {
            CompositionLocalProvider(LocalPal provides Dark) {
                Box(Modifier.fillMaxSize().background(Color(0xFF606060))) {
                    DeskLyricView(hover = hover, compact = true, onMainLines = { lines = it }, onHitRect = { lastHit = it; hitCalls++ }) {}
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

    /** 平时只有歌词那块接收点击：报的区域比整条窄，并且包住了歌词的字；控制条出来时报 null（整条） */
    @Test fun hitRectHugsLyric() {
        TestEnv.init()
        DeskLyric.lineMode = 0; DeskLyric.locked = false; DeskLyric.bgAlpha = 0f
        lastHit = null; hitCalls = 0
        val (_, img) = render("短句", false)
        val r = lastHit
        assertTrue(r != null, "没报区域（调用 $hitCalls 次）")
        assertTrue(r.width < 200f && r.height < 120f, "区域太大：$r")
        val rows = inkRows(img)
        // 窗口在区域外多留 DESK_HIT_PAD_DP（测试密度 1，1dp = 1px），描边超出排版框的部分要落在这圈里
        val pad = DESK_HIT_PAD_DP.toFloat()
        assertTrue(rows.first() >= r.top - pad && rows.last() <= r.bottom + pad, "字跑出窗口：$r（外留 $pad）字在 ${rows.first()}..${rows.last()}")
        render("短句", true)
        assertEquals(null, lastHit, "控制条显示时应当整条可点")
        // 两块合并
        val u = hitUnion(androidx.compose.ui.geometry.Rect(10f, 0f, 50f, 20f), androidx.compose.ui.geometry.Rect(20f, 22f, 80f, 30f))
        assertEquals(androidx.compose.ui.geometry.Rect(10f, 0f, 80f, 30f), u)
        assertEquals(null, DeskHit().apply { main = u }.rect(full = true, hasSub = false))
    }
}
