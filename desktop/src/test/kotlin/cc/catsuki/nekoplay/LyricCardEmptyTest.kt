package cc.catsuki.nekoplay

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import org.jetbrains.skia.EncodedImageFormat
import java.io.File
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertTrue

/** 歌词卡片：没勾歌词（或这首歌没歌词）时不再显示「（还没选歌词）」，歌词区整块收起；设了 SHOT_DIR 时存三种配色的图 */
class LyricCardEmptyTest {
    @AfterTest fun tearDown() { TestEnv.init(); ThemePref.set(0) }

    private val track = Track("lc1", "Falling Down into Dreamland", "塞壬唱片-MSR / MossyStone / 留声音乐", "星星不愿入睡OST", 222_000, null)
    private val lines = listOf(LyricLine(0, "风停在海边的时候", "When the wind stops by the sea"), LyricLine(4000, "我们都还没睡", null))

    /** 渲染一张卡片，返回高度（px），可选存图 */
    private fun face(picked: List<LyricLine>, style: Int, out: File?): Int {
        var h = 0
        val s = ImageComposeScene(360 * 2, 420 * 2, Density(2f)) {
            NekoTheme { Box(Modifier.width(340.dp).onSizeChanged { h = it.height }) { LyricCardFace(track, picked, style, true) } }
        }
        var t = 0L
        repeat(6) { s.render(t); t += 50_000_000L }
        val img = s.render(t)
        out?.writeBytes(img.encodeToData(EncodedImageFormat.PNG)!!.bytes)
        s.close()
        return h
    }

    @Test fun emptyCardCollapsesLyricArea() {
        TestEnv.init()
        for (style in 0..2) {
            val empty = face(emptyList(), style, null)
            val one = face(lines.take(1), style, null)
            assertTrue(empty > 0 && one - empty > 2 * 40, "配色 $style：没选歌词的卡片要比带一句歌词的矮一截（$empty vs $one）")
        }
        val src = File(TestEnv.repo, "shared/src/cc/catsuki/nekoplay/ui/LyricCard.kt")
        if (src.exists()) assertTrue("还没选歌词" !in src.readText(), "占位文字已去掉")
    }

    @Test fun shots() {
        val dir = System.getenv("SHOT_DIR") ?: return
        TestEnv.init()
        val out = File(dir).apply { mkdirs() }
        val names = listOf("light", "dark", "accent")
        for (dark in listOf(false, true)) {
            ThemePref.set(if (dark) 2 else 1)
            val ui = if (dark) "ui-dark" else "ui-light"
            for (style in 0..2) {
                face(emptyList(), style, File(out, "empty-${names[style]}-$ui.png"))
                face(lines, style, File(out, "lyrics-${names[style]}-$ui.png"))
            }
        }
    }
}
