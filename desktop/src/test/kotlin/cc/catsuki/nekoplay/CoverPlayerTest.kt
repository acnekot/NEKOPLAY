package cc.catsuki.nekoplay

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Density
import kotlinx.coroutines.runBlocking
import org.jetbrains.skia.EncodedImageFormat
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** 心动模式进播放模式 + 封面沉浸播放页 */
class CoverPlayerTest {
    @Test fun modeCycleSkipsHeartbeatWhenUnavailable() {
        assertEquals(Mode.HEARTBEAT, nextMode(Mode.SHUFFLE, true))
        assertEquals(Mode.LOOP_ALL, nextMode(Mode.SHUFFLE, false))
        assertEquals(Mode.LOOP_ALL, nextMode(Mode.HEARTBEAT, true))
        assertEquals(Mode.LOOP_ONE, nextMode(Mode.LOOP_ALL, false))
        assertEquals(Mode.entries.size, Mode.entries.map { it.icon() }.toSet().size, "每种模式一个图标")
    }

    @Test fun coverSlotsSplitButtons() {
        val s = coverSlots(listOf("like"), listOf("mode", "sleep"), listOf("more", "comment", "queue"))
        assertEquals(listOf("like", "comment"), s.info, "评论挪到歌名旁边")
        assertTrue(s.mode && s.queue)
        assertEquals(listOf("sleep", "more"), s.extra)
        val hidden = coverSlots(emptyList(), listOf("sleep"), emptyList())
        assertTrue(!hidden.mode && !hidden.queue && hidden.info.isEmpty(), "藏起来的按钮不出现")
    }

    @Test fun heartbeatMarksRecommended(): Unit = runBlocking {
        TestEnv.init()
        val s = Plugins.importAll("""
            // @id _hbrec
            // @name HB Rec
            // @type source
            // @version 1.0.0
            // @api 4
            const t = (id, rec) => ({ id: String(id), title: 'S' + id, artist: 'A', duration: 1000, rec });
            nk.register({ search() { return []; }, stream() { return null; }, heartbeat(id) { return [t(id, false), t(8, true), t(9)]; } });
        """.trimIndent())
        try {
            val (l, rec) = SourceApi.heartbeatWithRec(Plugins.wrap(s.id, "1"), Plugins.wrap(s.id, "77"))
            assertEquals(3, l.size)
            assertEquals(setOf(Plugins.wrap(s.id, "8")), rec)
        } finally { Plugins.delete(s.id) }
    }

    /** 封面沉浸播放页能画出来（设 COVER_SHOT 时存一张图） */
    @Test fun coverBodyRenders() {
        TestEnv.init()
        val t = Track("1", "More than a Happy ending", "月名莉子/大瀬良あい", "A", 162_000, null)
        val st = PlayState(queue = listOf(t), index = 0, playing = true, format = "flac", kbps = 0)
        val pal = coverPal(coverBg(0xFF1A1AE6.toInt()))
        val scene = ImageComposeScene(412, 860, Density(1f)) {
            CompositionLocalProvider(LocalPal provides pal) { Box(Modifier.fillMaxSize().background(pal.page)) { CoverPlayerBody(t, st, true, { 0f }) {} } }
        }
        try {
            var img = scene.render(0)
            repeat(10) { Thread.sleep(20); img = scene.render((it + 1) * 50_000_000L) }
            assertTrue(pal.page != Color.Unspecified)
            System.getenv("COVER_SHOT")?.let { java.io.File(it).writeBytes(img.encodeToData(EncodedImageFormat.PNG)!!.bytes) }
        } finally { scene.close() }
    }

    /** 顶栏标题跟着进度交叉淡入：两头各只显示一个，中间两个都半透明 */
    @Test fun topTitleCrossfades() {
        TestEnv.init()
        fun shot(v: Float): ByteArray {
            val scene = ImageComposeScene(240, 40, Density(1f)) {
                CompositionLocalProvider(LocalPal provides Dark) { Box(Modifier.fillMaxSize().background(Dark.page)) { TopTitle("NOW PLAYING", true) { v } } }
            }
            try { scene.render(0); return scene.render(50_000_000L).encodeToData(EncodedImageFormat.PNG)!!.bytes } finally { scene.close() }
        }
        val a = shot(0f); val m = shot(.5f); val b = shot(1f)
        assertTrue(!a.contentEquals(b) && !a.contentEquals(m) && !m.contentEquals(b), "三个进度应当画得不一样")
    }
    /** 封面沉浸切歌词：两头只显示一边，中间封面缩小上收、歌词从下面上来；顶栏标题也跟着换 */
    @Test fun coverLyricsSwitchAnimates() {
        coverFx(0f).let { assertEquals(1f, it.alpha); assertEquals(1f, it.scale); assertEquals(0f, it.dy, 1e-6f) }
        assertEquals(0f, coverFx(1f).alpha); assertTrue(coverFx(1f).scale < 1f && coverFx(1f).dy < 0f)
        assertEquals(0f to 1f, lyricsFx(0f)); assertEquals(1f to 0f, lyricsFx(1f))
        val mid = lyricsFx(.6f); assertTrue(mid.first in .01f..<1f, "中途歌词半透明")
        assertTrue(coverFx(.2f).alpha > lyricsFx(.2f).first, "前半段封面还在、歌词没出来")
        TestEnv.init()
        val pal = coverPal(coverBg(0xFF1A1AE6.toInt()))
        fun shot(v: Float): ByteArray {
            val scene = ImageComposeScene(240, 40, Density(1f)) {
                CompositionLocalProvider(LocalPal provides pal) { Box(Modifier.fillMaxSize().background(pal.page)) { CoverTopTitle("正在播放") { v } } }
            }
            try { scene.render(0); return scene.render(50_000_000L).encodeToData(EncodedImageFormat.PNG)!!.bytes } finally { scene.close() }
        }
        val a = shot(0f); val m = shot(.5f); val b = shot(1f)
        assertTrue(!a.contentEquals(b) && !a.contentEquals(m) && !m.contentEquals(b), "三个进度应当画得不一样")
    }
}
