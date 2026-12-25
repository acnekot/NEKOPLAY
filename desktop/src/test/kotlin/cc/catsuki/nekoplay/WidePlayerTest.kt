package cc.catsuki.nekoplay

import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CoroutineDispatcher
import org.jetbrains.skia.Bitmap
import kotlin.coroutines.CoroutineContext
import kotlin.math.abs
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** 宽屏播放页的五种样式：各种窗口大小都放得下；歌名、队列、评论、歌词点得动，盖在一起时一层一层退 */
class WidePlayerTest {
    private val keepState = Engine.state.value
    private val keepLiked = Store.likedIds.value
    private var keepLang = I18n.AUTO
    private val songs = listOf("雨天专属" to "猫月乐队", "晚风经过天台" to "林间", "Lament Rain" to "Ashrount").mapIndexed { i, (n, a) -> Track("wide$i", n, a, "雨后", 180_000, null) }

    @BeforeTest fun setUp() {
        TestEnv.boot(PlayState(queue = songs, index = 0))
        keepLang = Plat.prefs("ui").getString("lang", I18n.AUTO) ?: I18n.AUTO
        I18n.set(I18n.ZH_CN); SpPanel.dismiss(); YtmPanel.open = false
        val lines = listOf("街灯一盏一盏亮起来", "雨停在你走过的转角", "海风吹过旧码头").mapIndexed { i, s -> LyricLine(i * 5_000L, s, null) }
        LyricCache::class.java.getDeclaredMethod("put", String::class.java, List::class.java).apply { isAccessible = true }.invoke(LyricCache, songs[0].id, lines)
    }

    @AfterTest fun tearDown() {
        Screen.wide = false; PlayerLayout.setStyle(0); SpPanel.dismiss(); YtmPanel.open = false
        Engine.state.value = keepState; I18n.set(keepLang)
        Store.likedIds.value = keepLiked; Downloads.active.value = emptyMap(); Downloads.downloadedIds.value = emptySet(); Sleep.cancel()
    }

    /** 和真窗口一样，界面协程都回到同一条线程上跑 */
    private class UiThread : CoroutineDispatcher() {
        private val tasks = java.util.concurrent.ConcurrentLinkedQueue<Runnable>()
        override fun dispatch(context: CoroutineContext, block: Runnable) { tasks += block }
        fun drain() { while (true) (tasks.poll() ?: return).run() }
    }

    private class Ui(val scene: ImageComposeScene, val thread: UiThread) {
        val nav get() = Keys.nav!!
        private var now = 0L
        fun run(ms: Long) { val end = now + ms; while (now < end) { thread.drain(); scene.render(now * 1_000_000); now += 32 } }
        fun click(x: Int, y: Int) {
            val at = Offset(x.toFloat(), y.toFloat())
            scene.sendPointerEvent(PointerEventType.Move, at, timeMillis = now); run(32)
            scene.sendPointerEvent(PointerEventType.Press, at, timeMillis = now); run(64)
            scene.sendPointerEvent(PointerEventType.Release, at, timeMillis = now); run(700)
        }
        /** 按一次 Esc */
        fun esc() = DesktopPlat.back().also { run(500) }
        fun <T> pixels(body: (Bitmap) -> T): T = scene.render(now * 1_000_000).use { img -> Bitmap.makeFromImage(img).use(body) }
        fun shot(name: String) { System.getenv("SHOT_DIR")?.let { d -> java.io.File(d).mkdirs(); java.io.File(d, "wide-$name.png").writeBytes(scene.render(now * 1_000_000).encodeToData()!!.bytes) } }
    }

    /** 整个界面跑起来并打开播放页；顶上留 60dp 标题栏，和真窗口一样 */
    private fun player(style: Int, w: Int = 1280, h: Int = 740, body: Ui.() -> Unit) {
        Screen.wide = w >= 900; PlayerLayout.setStyle(style)
        val thread = UiThread()
        val scene = ImageComposeScene(w, h, Density(1f), thread) { NekoTheme { Root(chrome = { Spacer(Modifier.height(60.dp)) }) } }
        try {
            Ui(scene, thread).apply {
                run(64); if (Onboard.showing) Onboard.finish()
                nav.stack.clear(); nav.tab = 0; nav.player = true
                run(900); body()
            }
        } finally { scene.close() }
    }

    // ---------- 尺寸 ----------

    @Test fun leftHalfFitsAnyWindow() {
        for (h in 430..1400 step 10) for (w in 450..1300 step 25) for (pct in listOf(50, 80, 100)) {
            val tag = "${w}x$h $pct%"
            for ((at, side) in listOf(ytmLeft(w.dp, h.dp, pct) to 52.dp, spLeft(w.dp, h.dp, pct) to 32.dp)) {
                assertTrue(at.cover <= at.col && at.col <= w.dp - side * 2, "$tag 两边要留出 $side：封面 ${at.cover}，控制键 ${at.col}")
                assertTrue(at.cover >= if (at.beside) 96.dp else 200.dp, "$tag 封面 ${at.cover} 太小")
            }
            val c = wideCoverSide((w * 2).dp, h.dp, pct)
            assertTrue(c <= h.dp && c <= (w * 2).dp * .62f, "$tag 沉浸封面 $c 太大")
        }
        // 默认大小时封面沉浸在常见窗口里顶到上下边；三种样式都跟着「封面大小」变
        assertEquals(680.dp, wideCoverSide(1280.dp, 680.dp, 80))
        assertEquals(340.dp, wideCoverSide(1280.dp, 680.dp, 40))
        assertTrue(ytmLeft(960.dp, 920.dp, 100).cover > ytmLeft(960.dp, 920.dp, 60).cover)
    }

    /** 从很矮的小窗口到最大化，控制键最下面一行都完整地露在窗口里 */
    @Test fun controlsAreNeverCutOff() {
        // 932×490 去掉标题栏剩 430，是大屏手机横过来的高度
        for ((w, h) in listOf(1280 to 740, 900 to 560, 932 to 490, 1920 to 1000, 1024 to 1366)) for (style in PlayerLayout.STYLES.indices) {
            player(style, w, h) {
                val name = PlayerLayout.STYLES[style]; shot("$style-${w}x$h")
                // 控制键在哪一块：沉浸在封面右边，其余在左边
                controlsWhole("$name $w×$h", w, h, if (style == 1) wideCoverSide(w.dp, (h - 60).dp, UiPref.coverPct).value.toInt() + 8 until w - 8 else 8 until minOf(w / 2 - 8, 460))
            }
        }
    }

    private fun Ui.controlsWhole(tag: String, w: Int, h: Int, area: IntRange = 8 until minOf(w / 2 - 8, 460)) = pixels { b ->
        val flat = 6 // 这几条像素里不能有东西；底色是渐变，所以只比同一行里的颜色
        for (y in h - flat until h) assertTrue(uniform(b, y, area), "$tag：第 $y 行有东西贴着窗口底边，控制键被切掉了")
        // 大窗口里封面有上限、整块居中，离底边远；矮窗口才拿这一条确认真的画到了
        if (h < 800) assertTrue((h - 110 until h - flat).any { !uniform(b, it, area) }, "$tag：底下没画出控制键")
    }

    /** YT Music 的胶囊按钮排几行要看语言和有几个：点过喜欢、开着心动模式，播放键也完整露着 */
    @Test fun ytmChipsLeaveRoomForTheControls() {
        Store.likedIds.value = setOf(songs[0].id); Downloads.downloadedIds.value = setOf(songs[0].id)
        Engine.state.value = PlayState(queue = songs, index = 0, mode = Mode.HEARTBEAT)
        for (lang in listOf(I18n.ZH_CN, I18n.EN, I18n.JA)) for ((w, h) in listOf(1280 to 740, 1000 to 640, 932 to 490)) {
            I18n.set(lang)
            player(3, w, h) { shot("chips-$lang-${w}x$h"); controlsWhole("YT Music $lang $w×$h", w, h) }
        }
    }

    /** YT Music：点喜欢、下载、开定时，按钮上的字会变长变短，版面一点不动，只有那一个按钮变样 */
    @Test fun ytmChipsNeverShiftTheLayout() {
        val id = songs[0].id
        for (lang in listOf(I18n.ZH_CN, I18n.EN, I18n.JA)) {
            I18n.set(lang)
            Store.likedIds.value = emptySet(); Downloads.active.value = emptyMap(); Downloads.downloadedIds.value = emptySet(); Sleep.cancel()
            player(3, 1000, 640) {
                assertNull(nav.toast, "播放页上盖着提示条，没法比画面")
                var last = pixels { it.readPixels()!! }
                fun onlyOneChip(what: String, change: () -> Unit) {
                    change(); run(400)
                    val now = pixels { it.readPixels()!! }
                    val moved = now.indices.filter { now[it] != last[it] }.map { it / 4 }
                    assertTrue(moved.isNotEmpty(), "$lang $what：按钮没变样")
                    val w = moved.maxOf { it % 1000 } - moved.minOf { it % 1000 } + 1; val h = moved.max() / 1000 - moved.min() / 1000 + 1
                    assertTrue(w <= 180 && h <= 36, "$lang $what：动了 $w×$h 这么大一块，不止一个按钮")
                    last = now
                }
                onlyOneChip("喜欢") { Store.likedIds.value = setOf(id) }
                onlyOneChip("下载中") { Downloads.active.value = mapOf(id to .37f) }
                onlyOneChip("下载完") { Downloads.downloadedIds.value = setOf(id); Downloads.active.value = emptyMap() }
                onlyOneChip("定时") { Sleep.startAfterSong() }
            }
        }
    }

    private fun uniform(b: Bitmap, y: Int, xs: IntRange): Boolean {
        val c = b.getColor(xs.first, y)
        return xs.all { x -> val v = b.getColor(x, y); (0..16 step 8).all { sh -> abs(((v shr sh) and 255) - ((c shr sh) and 255)) <= 3 } }
    }

    // ---------- 操作 ----------

    /** 轻点歌名打开「更多」，和手机上这三种样式一样 */
    @Test fun titleOpensMore() {
        for ((style, at) in listOf(1 to (735 to 499), 3 to (195 to 424), 4 to (200 to 486))) player(style) {
            click(at.first, at.second)
            assertNotNull(nav.sheet, PlayerLayout.STYLES[style])
            assertTrue(esc()); assertNull(nav.sheet); assertTrue(nav.player)
        }
    }

    /** 封面沉浸：歌名右边的评论、播放键右边的队列盖在歌词上，先关上面的 */
    @Test fun coverPaneStacksCommentsOverQueue() = player(1) {
        click(1216, 644); assertEquals(WideView.QUEUE, nav.wideView()); shot("cover-queue")
        click(1228, 513); assertEquals(WideView.COMMENTS, nav.wideView())
        assertTrue(esc()); assertEquals(WideView.QUEUE, nav.wideView(), "关掉评论露出队列")
        click(1228, 84); assertEquals(WideView.MAIN, nav.wideView(), "队列右上角的 ×")
        assertTrue(esc()); assertTrue(!nav.player, "右边只剩歌词，再退就收起播放页")
    }

    /** YT Music：右边的标签和左边的评论胶囊互相让开 */
    @Test fun ytmTabsSwitchThePane() = player(3) {
        nav.side = 1 // 主界面本来开着歌词栏
        click(793, 85); assertEquals(1, nav.side, "已经在看歌词，点「歌词」不动主界面的歌词栏")
        click(1102, 85); assertEquals(WideView.QUEUE, nav.wideView()); shot("ytm-queue")
        click(286, 503); assertEquals(WideView.COMMENTS, nav.wideView()); shot("ytm-comments")
        click(1102, 85); assertEquals(WideView.QUEUE, nav.wideView(), "评论让开，露出队列")
        click(793, 85); assertEquals(WideView.MAIN, nav.wideView()); assertEquals(0, nav.side)
        click(286, 503); click(286, 503); assertNull(nav.comments, "再点一次评论胶囊关掉")
    }

    /** Spotify：歌词卡展开成整块歌词，队列、评论、分享都能开，按 Esc 一层一层退 */
    @Test fun spotifyPanelsCloseOneAtATime() = player(4) {
        click(1228, 104); assertEquals(WideView.LYRICS, nav.wideView()); shot("spotify-lyrics")
        click(464, 684); assertEquals(WideView.QUEUE, nav.wideView()); shot("spotify-queue")
        click(376, 684); assertEquals(WideView.COMMENTS, nav.wideView()); shot("spotify-comments")
        click(420, 684); assertNotNull(nav.share); shot("spotify-share")
        assertTrue(esc()); assertTrue(nav.share == null && nav.comments != null, "分享面板盖在最上面，先关它")
        val seen = mutableListOf<WideView>()
        while (nav.player) { seen += nav.wideView(); assertTrue(esc()) }
        assertEquals(listOf(WideView.COMMENTS, WideView.QUEUE, WideView.LYRICS, WideView.MAIN), seen)
    }

    /** 播放页开着时换样式、把窗口拖窄再拖宽：两套布局来回换都不出错，歌还是那首 */
    @Test fun switchingStyleAndWidthKeepsPlaying() = player(0) {
        for (style in listOf(1, 3, 4, 2, 0)) {
            PlayerLayout.setStyle(style); run(300)
            nav.side = 2; run(200); nav.comments = songs[0]; run(200)
            scene.constraints = Constraints.fixed(760, 740); run(300)
            assertTrue(!Screen.wide && nav.player, PlayerLayout.STYLES[style])
            nav.comments = null; nav.side = 0
            scene.constraints = Constraints.fixed(1280, 740); run(300)
            assertTrue(Screen.wide && nav.player, PlayerLayout.STYLES[style])
        }
        assertEquals(songs[0], Now.state.value.current)
    }

    /** 歌词页自动隐藏控件：右边露着歌词才计时 */
    @Test fun autoHideOnlyCountsWhileLyricsShow() {
        fun shown(style: Int, set: Nav.() -> Unit = {}): Boolean { PlayerLayout.setStyle(style); return Nav().apply { player = true; set() }.wideLyrics() }
        for (style in 0..3) assertTrue(shown(style), PlayerLayout.STYLES[style])
        for (style in listOf(0, 2)) assertTrue(shown(style) { side = 2 }, "经典和唱片的队列另有一栏，歌词还在")
        for (style in listOf(1, 3)) assertTrue(!shown(style) { side = 2 }, "队列盖住了歌词")
        assertTrue(!shown(4), "Spotify 平时放的是卡片")
        assertTrue(shown(4) { lyrics = true }); assertTrue(!shown(4) { lyrics = true; side = 2 })
    }
}
