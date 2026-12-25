package cc.catsuki.nekoplay

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CoroutineDispatcher
import org.jetbrains.skia.EncodedImageFormat
import java.io.File
import java.util.concurrent.ConcurrentLinkedQueue
import kotlin.coroutines.CoroutineContext
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** 收起播放页的那一小会儿：触摸归底下的页面，封面只飞去看得见的地方（设了 SHOT_DIR 时存图） */
class PlayerExitTest {
    private val engine = Engine.state.value
    private val style = PlayerLayout.style
    private val cover = MotionEffects.coverTransition
    private val slide = MotionEffects.playerSlide
    private val anim = AnimStyle.style
    private val tint = CoverTint.bg
    private val swipe = UiPref.swipeComments
    private val look = Look.style

    @BeforeTest fun setUp() {
        TestEnv.init()
        AnimStyle.applyPlugin(null)
        SharedHero.resetForTest()
        CrashLog.markSeen(); PlayerBus.openSeq.value = 0
        Screen.wide = false; Look.style = 1
        MotionEffects.coverTransition = CoverTransition.ZOOM
        MotionEffects.playerSlide = true
        AnimStyle.style = 2
        UiPref.swipeComments = true
        Engine.state.value = PlayState(queue = (1..3).map { Track("exit$it", "Rain $it", "Artist", "Album", 165_000, null) }, index = 0)
    }

    @AfterTest fun tearDown() {
        SharedHero.resetForTest()
        Engine.state.value = engine
        PlayerLayout.setStyle(style)
        MotionEffects.coverTransition = cover; MotionEffects.playerSlide = slide
        AnimStyle.style = anim; CoverTint.bg = tint; UiPref.swipeComments = swipe; Look.style = look
        Screen.wide = false
    }

    /** 和真窗口一样，界面协程都回到画面这条线程上跑 */
    private class UiThread : CoroutineDispatcher() {
        private val tasks = ConcurrentLinkedQueue<Runnable>()
        override fun dispatch(context: CoroutineContext, block: Runnable) { tasks += block }
        fun drain() { while (true) (tasks.poll() ?: return).run() }
    }

    private class Ui(val scene: ImageComposeScene, val thread: UiThread) {
        lateinit var nav: Nav
        var ms = 0L
        fun advance(n: Int) = repeat(n) { thread.drain(); scene.render(ms * 1_000_000).close(); ms += 16 }
        fun send(type: PointerEventType, x: Float, y: Float) {
            scene.sendPointerEvent(type, Offset(x, y), timeMillis = ms, type = PointerType.Touch)
            advance(1)
        }
        fun tap(x: Float, y: Float) { send(PointerEventType.Press, x, y); send(PointerEventType.Release, x, y) }
        fun drag(x: Float, from: Float, to: Float, steps: Int = 8) {
            send(PointerEventType.Press, x, from)
            for (i in 1..steps) send(PointerEventType.Move, x, from + (to - from) * i / steps)
            send(PointerEventType.Release, x, to)
        }
        fun shot(name: String) {
            val dir = System.getenv("SHOT_DIR") ?: return
            thread.drain()
            scene.render(ms * 1_000_000).use { img -> File(dir).mkdirs(); img.encodeToData(EncodedImageFormat.PNG)!!.use { File(dir, "exit-$name.png").writeBytes(it.bytes) } }
        }
    }

    private class Rows(val scroll: ScrollState, val clicks: IntArray)

    /** 一页长列表，底下是迷你条，上面盖着播放页 */
    private fun list(style: Int, body: Ui.(Rows) -> Unit) {
        SharedHero.resetForTest()
        PlayerLayout.setStyle(style)
        val nav = Nav().apply { player = true }
        val clicks = IntArray(1)
        val scroll = ScrollState(0)
        val thread = UiThread()
        val scene = ImageComposeScene(412, 860, Density(1f), thread) {
            CompositionLocalProvider(LocalPal provides Dark, LocalNav provides nav) {
                Box(Modifier.fillMaxSize().background(Color.White)) {
                    PhonePlayerFrame(nav, appBar = false) {
                        Column(Modifier.fillMaxSize()) {
                            Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(scroll)) {
                                repeat(40) { Box(Modifier.fillMaxWidth().height(60.dp).background(if (it % 2 == 0) Color.White else Color.Cyan).clickable { clicks[0]++ }) }
                            }
                            MiniBar()
                        }
                    }
                    SharedHeroHost()
                }
            }
        }
        try { Ui(scene, thread).apply { this.nav = nav; advance(40); body(Rows(scroll, clicks)) } } finally { scene.close() }
    }

    private val modes = listOf(CoverTransition.ZOOM, CoverTransition.FADE, CoverTransition.PUSH, CoverTransition.CUT)

    @Test fun listScrollsRightAfterPullingThePlayerDown() {
        val bad = mutableListOf<String>()
        for (mode in modes) for (style in 0..4) {
            MotionEffects.coverTransition = mode
            list(style) { page ->
                drag(206f, 180f, 440f)
                val tag = "$mode 样式 $style"
                assertFalse(nav.player, "$tag 应已收起")
                advance(2)
                if (mode == CoverTransition.ZOOM && style == 1) shot("list-$style")
                // 推拉时底下的页面还在往下滑，列表只在上半屏
                val y = if (mode == CoverTransition.PUSH) 230f else 560f
                drag(206f, y, y - 200f)
                advance(20)
                if (nav.comments != null) bad += "$tag 弹出了评论区"
                if (page.scroll.value < 100) bad += "$tag 列表没有滚动（${page.scroll.value}）"
                if (nav.player || nav.lyrics || nav.sheet != null || nav.queue || page.clicks[0] != 0) bad += "$tag 触发了别的操作"
            }
        }
        assertEquals(emptyList(), bad.toList())
    }

    @Test fun rowsTakeTapsWhileThePlayerIsStillLeaving() {
        val bad = mutableListOf<String>()
        for (slide in listOf(true, false)) for (style in 0..4) {
            MotionEffects.playerSlide = slide
            list(style) { page ->
                nav.player = false
                advance(3)
                tap(206f, 300f)
                advance(20)
                if (page.clicks[0] != 1 || nav.lyrics || nav.player) bad += "跟手 $slide 样式 $style：点了 ${page.clicks[0]} 次，歌词 ${nav.lyrics}"
            }
        }
        assertEquals(emptyList(), bad.toList())
    }

    /** 收起途中点底栏重新打开：封面从半路折返，播放页回到原位，照样点得到 */
    @Test fun tappingTheMiniBarWhileLeavingReopensThePlayer() {
        for (style in 0..4) list(style) {
            nav.player = false
            advance(4)
            val closing = assertNotNull(SharedHero.flight, "样式 $style 应飞回底栏")
            assertTrue(closing.returning)
            assertTrue(closing.from.left in 0f..412f, "起点应是看得见的封面：${closing.from}")
            tap(206f, 830f)
            assertTrue(nav.player, "样式 $style 点底栏应重新打开")
            advance(3)
            val opening = assertNotNull(SharedHero.flight)
            assertFalse(opening.returning)
            assertTrue(opening.lastTo.left in 0f..412f, "终点应在屏幕里：${opening.lastTo}")
            advance(60)
            assertNull(SharedHero.flight)
            tap(26f, 24f)
            assertFalse(nav.player, "样式 $style 重新打开后箭头仍点得到")
        }
    }

    /** 手指按着的时候播放页被别的途径收起（系统返回、快捷键），这次触摸不再算上划 */
    @Test fun heldFingerDoesNotOpenCommentsAfterClosing() {
        for (style in listOf(0, 1)) for (x in listOf(206f, 8f)) list(style) {
            send(PointerEventType.Press, x, 500f)
            for (i in 1..3) send(PointerEventType.Move, x, 500f - i * 30f)
            nav.player = false
            for (i in 4..7) send(PointerEventType.Move, x, 500f - i * 30f)
            send(PointerEventType.Release, x, 290f)
            advance(10)
            assertNull(nav.comments, "样式 $style x=$x")
        }
    }

    private fun app(w: Int = 412, h: Int = 892, body: Ui.() -> Unit) {
        val lang = Plat.prefs("ui").getString("lang", I18n.AUTO) ?: I18n.AUTO
        I18n.set(I18n.ZH_CN)
        SharedHero.resetForTest()
        HomeLayout.init()
        val thread = UiThread()
        val scene = ImageComposeScene(w, h, Density(1f), thread) { NekoTheme { Root() } }
        try {
            Ui(scene, thread).apply {
                advance(1)
                if (Onboard.showing) Onboard.finish()
                nav = assertNotNull(Keys.nav)
                nav.stack.clear(); nav.tab = 0
                advance(50)
                body()
            }
        } finally { scene.close(); I18n.set(lang) }
    }

    /** 从系统通知打开播放页，再收起；返回途中出现过的每一段飞行 */
    private fun Ui.openAndClose(name: String? = null, pull: Boolean = false, also: () -> Unit = {}): List<HeroFlight> {
        nav.player = true
        advance(60)
        if (pull) drag(206f, 220f, 480f) else nav.player = false
        assertFalse(nav.player)
        also()
        val seen = LinkedHashMap<Int, HeroFlight>()
        for (i in 0 until 45) {
            advance(1)
            SharedHero.flight?.let { seen[it.seq] = it }
            if (name != null && i in listOf(3, 8, 14)) shot("$name-$i")
        }
        return seen.values.toList()
    }

    @Test fun noCoverFlightWhenThePageHasNoMiniBar() {
        val bad = mutableListOf<String>()
        for (style in 0..4) {
            PlayerLayout.setStyle(style)
            app {
                nav.push(Page.Settings); nav.push(Page.SetSub("update"))
                advance(60)
                openAndClose(if (style == 1) "settings" else null, pull = true).forEach { bad += "样式 $style 封面飞去 ${it.lastTo}" }
                nav.pop(); nav.pop()
                advance(60)
                val home = openAndClose()
                assertEquals(1, home.size, "回到主页后照常飞回迷你条")
                assertEquals(40f, home.single().lastTo.width, 1f)
            }
        }
        assertEquals(emptyList(), bad.toList())
    }

    @Test fun wideSettingsDoNotReceiveTheCover() {
        app(1280, 800) {
            assertTrue(Screen.wide)
            assertEquals(56f, openAndClose().single().lastTo.width, 1f)
            nav.push(Page.Settings); nav.push(Page.SetSub("update"))
            advance(60)
            assertEquals(emptyList(), openAndClose("wide").map { it.lastTo }, "宽屏设置页没有播放条，封面不该飞")
        }
    }

    @Test fun coverReturnsToTheFmCard() = app {
        Engine.state.value = Engine.state.value.copy(fm = true)
        nav.push(Page.Fm)
        advance(60)
        val f = openAndClose("fm").single()
        assertTrue(f.lastTo.width > 150f && f.lastTo.left >= 0f, "应飞回私人 FM 的封面卡：${f.lastTo}")
    }

    /** 收起的同时回到主页（点顶栏 NEKOPLAY）：主页还在往回滑，封面跟着落到主页的迷你条 */
    @Test fun closingStraightToHomeLandsOnItsMiniBar() = app {
        nav.push(Page.Settings); nav.push(Page.SetSub("update"))
        advance(60)
        val f = openAndClose { nav.stack.clear() }.single()
        assertEquals(40f, f.lastTo.width, 1f)
        assertTrue(f.lastTo.left in 0f..60f, "应落在主页迷你条：${f.lastTo}")
    }

    /** 从主页打开播放页再点歌手：主页被新页面盖住，封面改飞新页面的迷你条 */
    @Test fun closingIntoANewPageLandsOnThatMiniBar() = app {
        val f = openAndClose { nav.push(Page.History) }.single()
        assertEquals(40f, f.lastTo.width, 1f)
        assertTrue(f.lastTo.left in 0f..60f, "应落在新页面迷你条：${f.lastTo}")
    }
}
