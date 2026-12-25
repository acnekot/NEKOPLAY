package cc.catsuki.nekoplay

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.runBlocking
import org.jetbrains.skia.Bitmap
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
        Store.init()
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
    /** 封面状态下点封面要能切到歌词（歌词层不能挡住封面的点击），再点空白回到封面 */
    @Test fun tapCoverOpensLyrics() {
        TestEnv.init()
        val t = Track("1", "Make Me Feel", "nuphory / Chikaya", "A", 161_000, null)
        val st = PlayState(queue = listOf(t), index = 0, playing = false, format = "mp3", kbps = 192)
        val pal = coverPal(coverBg(0xFF2F4A1E.toInt()))
        val nav = Nav()
        val scene = ImageComposeScene(412, 860, Density(1f)) {
            CompositionLocalProvider(LocalPal provides pal, LocalNav provides nav) {
                Box(Modifier.fillMaxSize().background(pal.page)) { CoverPlayerBody(t, st, false, { if (nav.lyrics) 1f else 0f }) {} }
            }
        }
        try {
            scene.render(0)
            fun tap(x: Float, y: Float, at: Long) {
                scene.sendPointerEvent(PointerEventType.Press, Offset(x, y), timeMillis = at)
                scene.sendPointerEvent(PointerEventType.Release, Offset(x, y), timeMillis = at + 60)
                scene.render((at + 100) * 1_000_000L)
            }
            tap(206f, 260f, 100)
            assertTrue(nav.lyrics, "点封面应当切到歌词")
        } finally { scene.close() }
    }

    /** 电脑的标题栏一直露在播放页上面：用封面主色当背景的三种样式跟着染，字按底色深浅取白或深；经典和唱片不染 */
    @Test fun titleBarTakesCoverTint() {
        TestEnv.init()
        val keepPhone = UiPref.desktopPhoneLayout
        /** 染完之后标题栏的底色和里面的字色 */
        fun look(style: Int, tint: Color, width: Int = 1200, open: Boolean = true): Pair<Color, Color> {
            PlayerLayout.setStyle(style); CoverTint.bg = tint
            var ink = Color.Unspecified
            val scene = ImageComposeScene(width, 60, Density(1f)) {
                CompositionLocalProvider(LocalPal provides Dark, LocalNav provides Nav().apply { player = open }) {
                    Box(Modifier.fillMaxSize().background(Dark.page)) { ChromeTint { ink = c.k; Box(Modifier.fillMaxWidth().height(60.dp)) } }
                }
            }
            try {
                scene.render(0); repeat(12) { scene.render((it + 1) * 50_000_000L) }
                return scene.render(700_000_000L).use { img -> Bitmap.makeFromImage(img).use { b -> Color(b.getColor(width / 2, 30)) } } to ink
            } finally { scene.close() }
        }
        val dark = Color(0xFF2F4A1E); val light = Color(0xFFDDE8F0)
        try {
            for (style in listOf(1, 3, 4)) {
                assertEquals(dark to Color.White, look(style, dark), PlayerLayout.STYLES[style])
                assertEquals(light to Color(0xFF121212), look(style, light), "${PlayerLayout.STYLES[style]}：浅色背景上字要变深")
                assertEquals(Dark.page to Dark.k, look(style, dark, open = false), "没开播放页时保持原样")
            }
            for (style in listOf(0, 2)) assertEquals(Dark.page to Dark.k, look(style, dark), PlayerLayout.STYLES[style])
            // 「始终使用手机布局」：窗口比中间那一条宽就不染，免得标题栏单独横着一条颜色
            UiPref.desktopPhoneLayout = true
            assertEquals(Dark.page to Dark.k, look(1, dark))
            assertEquals(dark to Color.White, look(1, dark, width = 480))
        } finally { UiPref.desktopPhoneLayout = keepPhone; PlayerLayout.setStyle(0); CoverTint.bg = null }
    }

    /** 开合播放页前后是同一条标题栏：重新建一条的话，搜索按钮的收起动画会断掉，头像会闪一下 */
    @Test fun titleBarIsNotRebuiltByTheTint() {
        TestEnv.init()
        PlayerLayout.setStyle(1); CoverTint.bg = Color(0xFF2F4A1E)
        val nav = Nav()
        var made = 0
        var ink = Color.Unspecified
        val scene = ImageComposeScene(1200, 60, Density(1f)) {
            CompositionLocalProvider(LocalPal provides Dark, LocalNav provides nav) {
                ChromeTint { remember { made++ }; ink = c.k; Box(Modifier.fillMaxWidth().height(60.dp)) }
            }
        }
        var ms = 0L
        fun play() = repeat(12) { scene.render(ms * 1_000_000).close(); ms += 50 }
        try {
            play(); assertEquals(Dark.k, ink)
            nav.player = true; play(); assertEquals(Color.White, ink)
            nav.player = false; play(); assertEquals(Dark.k, ink)
            assertEquals(1, made)
        } finally { scene.close(); PlayerLayout.setStyle(0); CoverTint.bg = null }
    }

    /** 播放页是封面沉浸时，主界面顶栏跟着变成封面主色；关掉播放页又回到原色 */
    @Test fun topBarTakesCoverTint() {
        TestEnv.init()
        val keep = PlayerLayout.cover
        PlayerLayout.useCover(true); CoverTint.bg = Color(0xFF2F4A1E)
        val nav = Nav().apply { player = true }
        var seen: Color? = null
        val scene = ImageComposeScene(400, 80, Density(1f)) {
            CompositionLocalProvider(LocalPal provides Dark, LocalNav provides nav) { CoverBarTint { seen = it } }
        }
        try {
            scene.render(0); repeat(12) { scene.render((it + 1) * 50_000_000L) }
            assertEquals(Color(0xFF2F4A1E), seen, "播放页开着时顶栏是封面主色")
            nav.player = false
            repeat(12) { scene.render((it + 13) * 50_000_000L) }
            assertTrue(seen != Color(0xFF2F4A1E), "关掉播放页回到原色")
        } finally { scene.close(); PlayerLayout.useCover(keep); CoverTint.bg = null }
    }

    /** 顶栏里有搜索按钮和头像：开合播放页只换颜色，不能整条重建 */
    @Test fun topBarIsNotRebuiltByTheTint() {
        TestEnv.init(); Screen.wide = false
        val keep = PlayerLayout.style
        PlayerLayout.setStyle(1); CoverTint.bg = Color(0xFF2F4A1E)
        val nav = Nav()
        var made = 0
        var ink = Color.Unspecified; var bg = Color.Unspecified
        val scene = ImageComposeScene(400, 80, Density(1f)) {
            CompositionLocalProvider(LocalPal provides Dark, LocalNav provides nav) { CoverBarTint { remember { made++ }; ink = c.k; bg = it } }
        }
        var ms = 0L
        fun play() = repeat(12) { scene.render(ms * 1_000_000).close(); ms += 50 }
        try {
            play(); assertEquals(Dark.k, ink); val plain = bg
            nav.player = true; play(); assertEquals(Color.White, ink); assertEquals(Color(0xFF2F4A1E), bg)
            nav.player = false; play(); assertEquals(Dark.k, ink); assertEquals(plain, bg)
            assertEquals(1, made)
        } finally { scene.close(); PlayerLayout.setStyle(keep); CoverTint.bg = null }
    }
}
