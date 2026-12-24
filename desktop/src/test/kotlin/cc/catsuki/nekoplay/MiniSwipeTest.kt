package cc.catsuki.nekoplay

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.unit.Density
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.jetbrains.skia.EncodedImageFormat
import java.io.File
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** 迷你播放条手势、点正在放的歌、播放页轻点歌名、不喜欢能撤销：几种样式做的事一样 */
class MiniSwipeTest {
    private val keep = Engine.state.value
    private val q = listOf(
        Track("ms1", "风停在海边", "南岸乐队", "海", 222_000, null),
        Track("ms2", "雨后的街角", "林间", "雨季", 198_000, null),
        Track("ms3", "夜航船", "白鹭", "船", 180_000, null),
    )

    @AfterTest fun tearDown() {
        TestEnv.init()
        FmTrash.pending.value = null
        onMain { Engine.pause() }
        AppTheme.set(0); PlayerLayout.setStyle(0); LayoutTheme.set(0); Screen.wide = false
        SharedHero.resetForTest()
        Engine.state.value = keep
    }

    /** 引擎和界面平时都在主线程上改状态；测试线程直接动会和引擎里的加载协程抢着写 */
    private fun onMain(run: () -> Unit) = runBlocking(Dispatchers.Main) { run() }

    /** 412×200 的一块，迷你播放条贴底 */
    private class Bar(val nav: Nav, val scene: ImageComposeScene) {
        private var time = 0L
        fun frame(n: Int = 1) = repeat(n) { scene.render(time * 1_000_000).close(); time += 16 }
        fun drag(from: Offset, by: Offset) {
            fun send(type: PointerEventType, at: Offset) { scene.sendPointerEvent(type, at, timeMillis = time, type = PointerType.Touch); frame() }
            send(PointerEventType.Press, from)
            for (i in 1..10) send(PointerEventType.Move, from + by * (i / 10f))
            send(PointerEventType.Release, from + by)
            frame(3)
        }
    }

    private fun bar(theme: Int, fm: Boolean = false, index: Int = 1, run: Bar.() -> Unit) = onMain {
        TestEnv.init()
        Screen.wide = false
        AppTheme.set(theme)
        Engine.state.value = PlayState(q, index, fm = fm)
        SharedHero.resetForTest()
        val nav = Nav()
        val s = ImageComposeScene(412, 200, Density(1f)) {
            CompositionLocalProvider(LocalPal provides Dark, LocalNav provides nav) {
                Box(Modifier.fillMaxSize()) { Box(Modifier.align(Alignment.BottomCenter).fillMaxWidth()) { MiniBar() } }
            }
        }
        try { Bar(nav, s).apply { frame(6); run() } } finally { s.close() }
    }

    @Test fun everyThemeSwipesTheSameWay() {
        val at = Offset(150f, 172f)
        for (theme in AppThemeIds) {
            bar(theme) { drag(at, Offset(-120f, 0f)); assertEquals(2, Engine.state.value.index, "主题 $theme 左滑应切到下一首"); assertFalse(nav.player) }
            bar(theme) { drag(at, Offset(120f, 0f)); assertEquals(0, Engine.state.value.index, "主题 $theme 右滑应回上一首"); assertFalse(nav.player) }
            bar(theme) { drag(at, Offset(8f, -70f)); assertTrue(nav.player, "主题 $theme 上滑应打开播放页"); assertEquals(1, Engine.state.value.index) }
            bar(theme) { drag(at, Offset(-40f, 0f)); assertEquals(1, Engine.state.value.index, "主题 $theme 没滑够不切歌"); assertFalse(nav.player, "滑过一段不算点击") }
            bar(theme) { drag(at, Offset(0f, 20f)); assertFalse(nav.player, "往下划不打开"); assertEquals(1, Engine.state.value.index) }
            bar(theme) { drag(at, Offset.Zero); assertTrue(nav.player, "主题 $theme 轻点照旧打开播放页") }
            bar(theme, fm = true) { drag(at, Offset(120f, 0f)); assertEquals(1, Engine.state.value.index, "私人 FM 没有上一首") }
        }
    }

    @Test fun draggingTheProgressBarNeverSkips() = bar(0) {
        // 进度条压在迷你条顶边上：从它起手横着拖是拖进度，往上带一点也不打开播放页
        drag(Offset(120f, 140f), Offset(160f, 0f))
        assertEquals(1, Engine.state.value.index)
        assertFalse(nav.player)
        assertTrue(Engine.position.value > 100_000L, "应该拖到了后半段：${Engine.position.value}")
        drag(Offset(280f, 140f), Offset(-160f, -60f))
        assertEquals(1, Engine.state.value.index)
        assertFalse(nav.player)
    }

    @Test fun tappingTheCurrentTrackTogglesInsteadOfRestarting() = onMain {
        TestEnv.init()
        Engine.state.value = PlayState(q, 1, playing = true, loading = true, want = true)
        Engine.position.value = 90_000L
        val gen = Engine.state.value.queueGen
        Ctl.tapList(q.drop(1), 0)
        assertEquals(gen, Engine.state.value.queueGen, "点正在放的歌不换队列")
        assertEquals(1, Engine.state.value.index)
        assertEquals(90_000L, Engine.position.value, "不从头放")
        assertFalse(Engine.state.value.want, "正在放时点一下是暂停")
        Engine.state.value = PlayState(q, 1, loading = true, want = true)
        Ctl.tapAt(1)
        assertFalse(Engine.state.value.want)
        Ctl.tapAt(2)
        assertEquals(2, Engine.state.value.index)
        Ctl.tapList(q.take(1), 0)
        assertEquals(1, Engine.state.value.queue.size, "点别的歌照常换成这个列表")
    }

    @Test fun dislikeOutsideTheFmPageCanBeUndone() = onMain {
        TestEnv.init()
        Engine.state.value = PlayState(q, 1, fm = true)
        FmTrash.trashCurrent()
        assertEquals("ms2", assertNotNull(FmTrash.pending.value).id)
        assertEquals(2, Engine.state.value.index)
        FmTrash.undo()
        assertNull(FmTrash.pending.value)
        assertEquals(1, Engine.state.value.index)
    }

    @Test fun tappingTheTitleOpensMoreOnEveryPlayer() = onMain {
        TestEnv.init()
        for (style in listOf(0, 2)) {
            Screen.wide = false
            PlayerLayout.setStyle(style)
            Engine.state.value = PlayState(q, 1)
            val nav = Nav().apply { player = true }
            val s = ImageComposeScene(412, 860, Density(1f)) {
                CompositionLocalProvider(LocalPal provides Dark, LocalNav provides nav) { PlayerOverlay() }
            }
            try {
                val b = Bar(nav, s)
                b.frame(30)
                // 歌名在封面下面、控制区上面：从下往上找，点到歌名为止
                var y = 700f
                while (nav.sheet?.head == null && y > 420f) {
                    nav.sheet = null // 先碰到的是音质那一行
                    b.drag(Offset(60f, y), Offset.Zero)
                    if (nav.lyrics) break
                    y -= 12f
                }
                assertEquals(q[1].title, assertNotNull(nav.sheet?.head, "样式 $style 轻点歌名应打开「更多」").title)
            } finally { s.close() }
        }
    }

    /** 出图：不喜欢后的撤销条（播放页 / 迷你条 / 宽屏）、Spotify 样式的评论按钮和列表循环图标 */
    @Test fun shots() {
        val dir = System.getenv("SHOT_DIR") ?: return
        TestEnv.init()
        Boot.initFast()
        val out = File(dir).apply { mkdirs() }
        val real = Plat.impl
        val phone = object : PlatImpl by real { override val name = "android" }
        I18n.set(I18n.ZH_CN)
        class Shot(val name: String, val style: Int, val player: Boolean, val fm: Boolean, val wide: Boolean = false, val theme: Int = 0, val more: Boolean = false)
        val list = listOf(
            Shot("undo-classic", 0, true, true), Shot("undo-cover", 1, true, true), Shot("undo-spotify", 4, true, true), Shot("undo-mini", 0, false, true),
            Shot("undo-wide", 0, false, true, wide = true), Shot("undo-wide-player", 0, true, true, wide = true),
            Shot("spotify-buttons", 4, true, false), Shot("title-more-classic", 0, true, false, more = true),
        )
        try {
            for (sh in list) {
                Plat.impl = if (sh.wide) real else phone
                Screen.wide = sh.wide
                ThemePref.set(2); AppTheme.set(sh.theme); PlayerLayout.setStyle(sh.style); PlayerLayout.setCtrl(-1)
                Engine.state.value = PlayState(q, 1, fm = sh.fm)
                Engine.position.value = 71_000L
                PlayerBus.openSeq.value = 0
                FmTrash.pending.value = null
                val w = if (sh.wide) 1280 else 412; val h = if (sh.wide) 800 else 892; val dens = if (sh.wide) 1f else 2f
                val s = ImageComposeScene((w * dens).toInt(), (h * dens).toInt(), Density(dens)) { NekoTheme { Root() } }
                try {
                    var t = 0L
                    fun pump(n: Int) = repeat(n) { s.render(t * 1_000_000).close(); Thread.sleep(8); t += 16 }
                    pump(12)
                    if (Onboard.showing) Onboard.finish()
                    val nav = assertNotNull(Keys.nav)
                    nav.stack.clear(); nav.tab = 0; nav.player = sh.player
                    pump(90)
                    if (sh.fm) FmTrash.pending.value = q[0]
                    if (sh.more) playerMore(nav, q[1])
                    pump(60)
                    File(out, "mini-${sh.name}.png").writeBytes(s.render(t * 1_000_000).encodeToData(EncodedImageFormat.PNG)!!.bytes)
                } finally { s.close() }
            }
        } finally { Plat.impl = real; Screen.wide = false; ThemePref.set(0); PlayerBus.openSeq.value = 0 }
    }

    private companion object { val AppThemeIds = 0..3 }
}
