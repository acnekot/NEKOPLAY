package cc.catsuki.nekoplay

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Density
import org.jetbrains.skia.Bitmap
import org.jetbrains.skia.EncodedImageFormat
import org.jetbrains.skia.Image
import org.jetbrains.skia.Paint
import org.jetbrains.skia.Surface
import kotlin.test.Test
import kotlin.test.assertTrue

/** 桌面歌词入场：打开时从透明淡入，换句时翻译一起淡入；动效关闭时第一帧就完整显示 */
class DeskLyricEnterTest {
    private val bg = 0x606060
    private val lines = listOf(
        LyricLine(0L, "风吹过的街道 还留着你的味道", "The street the wind blew through still smells of you"),
        LyricLine(4000L, "我把月光折成纸飞机", "I fold the moonlight into a paper plane"),
    )

    /** 按毫秒时间点渲染，[at] 里每个时间点拍一帧；[change] 在 [changeAt] 毫秒时调用 */
    private fun frames(w: Int, h: Int, compact: Boolean, at: List<Int>, changeAt: Int = -1, change: () -> Unit = {}): List<Image> {
        val track = Track("dl_enter", "歌名", "歌手", "", 200_000, null)
        Engine.state.value = PlayState(queue = listOf(track), index = 0, playing = false)
        Engine.position.value = 1000L
        val pl = PlayerLyrics(track.id, mutableStateOf(lines), mutableStateOf(true))
        val scene = ImageComposeScene(w, h, Density(1f)) {
            CompositionLocalProvider(LocalPal provides Dark, LocalPlayerLyrics provides pl) {
                Box(Modifier.fillMaxSize().background(Color(0xFF000000 or bg.toLong()))) {
                    DeskLyricView(hover = false, compact = compact) {}
                }
            }
        }
        try {
            val out = mutableListOf<Image>()
            var changed = false
            for (ms in 0..at.max() step 8) {
                if (!changed && changeAt in 0..ms) { change(); changed = true }
                val img = scene.render(ms * 1_000_000L)
                if (ms in at) out += img
            }
            return out
        } finally { scene.close(); Engine.state.value = PlayState(); Engine.position.value = 0L }
    }

    /** 不是底色的像素有多少（字的多少） */
    private fun ink(img: Image): Int {
        val bmp = Bitmap.makeFromImage(img)
        var n = 0
        for (y in 0 until bmp.height) for (x in 0 until bmp.width) if ((bmp.getColor(x, y) and 0xFFFFFF) != bg) n++
        return n
    }

    /** 把几帧竖着拼成一张，帧之间留一道深色缝 */
    private fun sheet(name: String, imgs: List<Image>) {
        val dir = System.getenv("DESK_LYRIC_ENTER_SHOTS") ?: return
        val gap = 4
        val w = imgs.maxOf { it.width }; val h = imgs.sumOf { it.height } + gap * (imgs.size - 1)
        val s = Surface.makeRasterN32Premul(w, h)
        s.canvas.clear(0xFF202020.toInt())
        var y = 0f
        for (im in imgs) { s.canvas.drawImage(im, 0f, y, Paint()); y += im.height + gap }
        java.io.File(dir).mkdirs()
        java.io.File(dir, "$name.png").writeBytes(s.makeImageSnapshot().encodeToData(EncodedImageFormat.PNG)!!.bytes)
    }

    private val openAt = listOf(0, 40, 80, 120, 160, 200, 260, 600)

    @Test fun fadesInWhenOpened() {
        TestEnv.init()
        val keep = AnimStyle.style
        try {
            AnimStyle.style = 1
            DeskLyric.lineMode = 1; DeskLyric.locked = false; DeskLyric.bgAlpha = 0f
            val f = frames(860, 140, false, openAt)
            val inks = f.map(::ink)
            sheet("desktop-open", f)
            assertTrue(inks.first() < inks.last() / 20, "第一帧应当几乎透明：$inks")
            assertTrue(inks[2] in (inks.first() + 1) until inks.last(), "中间帧应当正在淡入：$inks")
            val phone = frames(360, 140, true, openAt)
            sheet("phone-open", phone)
            val pi = phone.map(::ink)
            assertTrue(pi.first() < pi.last() / 20, "手机第一帧应当几乎透明：$pi")
        } finally { AnimStyle.style = keep }
    }

    @Test fun showsAtOnceWhenMotionOff() {
        TestEnv.init()
        val keep = AnimStyle.style
        try {
            AnimStyle.style = 3
            DeskLyric.lineMode = 1
            val f = frames(860, 140, false, listOf(0, 600))
            val (a, b) = f.map(::ink)
            assertTrue(a > b * 9 / 10, "动效关闭时第一帧就该显示完整：$a / $b")
        } finally { AnimStyle.style = keep }
    }

    @Test fun translationFadesWithLineChange() {
        TestEnv.init()
        val keep = AnimStyle.style
        try {
            AnimStyle.style = 1
            DeskLyric.lineMode = 1; DeskLyric.locked = false; DeskLyric.bgAlpha = 0f
            val at = listOf(990, 1000, 1040, 1080, 1120, 1160, 1220, 1600)
            val f = frames(860, 140, false, at, changeAt = 1000) { Engine.position.value = 5000L }
            sheet("desktop-change", f)
            val phone = frames(360, 140, true, at, changeAt = 1000) { Engine.position.value = 5000L }
            sheet("phone-change", phone)
            // 换句后最终画面和换句前不一样（新句子和新翻译都出来了）
            assertTrue(ink(f.first()) != ink(f.last()))
        } finally { AnimStyle.style = keep }
    }
}
