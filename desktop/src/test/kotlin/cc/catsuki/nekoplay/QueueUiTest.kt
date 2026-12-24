package cc.catsuki.nekoplay

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.runComposeUiTest
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import org.jetbrains.skia.Bitmap
import org.jetbrains.skia.EncodedImageFormat
import org.jetbrains.skia.Image
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/** 四种队列都能移除、清空、存为歌单、拖动排序、定位、长按出菜单；设了 SHOT_DIR 时存图 */
@OptIn(ExperimentalTestApi::class)
class QueueUiTest {
    private val nav = Nav()
    private var lang = ""
    private var keep = PlayState()
    private var wide = false
    private val names = listOf("夜航船" to "白鹭", "雨后的街角" to "林间", "风停在海边" to "南岸乐队", "晚风信箱" to "陈小树", "海盐汽水" to "七月", "长夏" to "白鹭", "旧唱片" to "林间",
        "凌晨四点的便利店" to "陈小树", "雾里" to "南岸乐队", "归途" to "七月")
    private fun songs(n: Int = names.size) = (0 until n).map { i -> names[i % names.size].let { (a, b) -> Track("qu$i", if (i < names.size) a else "$a $i", b, "专辑", (186 + i * 7) * 1000L, null) } }
    private fun titles() = Engine.state.value.queue.map { it.title }

    @BeforeTest fun setUp() {
        TestEnv.init(); Store.init(); Undo.settle(); Remote.reset()
        keep = Engine.state.value; wide = Screen.wide; Screen.wide = false
        lang = Plat.prefs("ui").getString("lang", I18n.AUTO) ?: I18n.AUTO
        I18n.set(I18n.ZH_CN)
    }

    @AfterTest fun tearDown() { Undo.settle(); Plugins.delete("_q4"); Remote.reset(); SpPanel.dismiss(); Engine.state.value = keep; Screen.wide = wide; I18n.set(lang) }

    /** 四种队列，各自在自己的底色上 */
    private enum class Kind(val label: String) { PHONE("手机队列"), YTM("YT Music"), SPOTIFY("Spotify"), SIDE("电脑侧栏") }

    @Composable private fun Queue(kind: Kind, panel: Boolean = false) {
        val st by Now.state.collectAsState()
        when (kind) {
            Kind.PHONE -> QueueSheet()
            Kind.YTM -> CompositionLocalProvider(LocalPal provides ytmPal(Dark.copy(page = androidx.compose.ui.graphics.Color(0xFF1E2A2C), sheet = androidx.compose.ui.graphics.Color(0xFF1E2A2C)))) {
                Box(Modifier.fillMaxSize().background(c.page)) { YtmQueue(st) }
            }
            // 弹出面板在测试窗口里只露三行，操作用铺满的那种（宽屏右边那块就是它），截图用面板
            Kind.SPOTIFY -> if (panel) SpQueuePanel(st, 40.dp, 0.dp) else Column(Modifier.fillMaxSize()) {
                val ls = rememberLazyListState()
                SpQueueBody(st, ls, rememberQueueKit(st, ls, st.index + 1))
            }
            Kind.SIDE -> QueueList(st)
        }
    }

    @Composable private fun Stage(body: @Composable () -> Unit) {
        CompositionLocalProvider(LocalPal provides Dark, LocalNav provides nav) {
            Box(Modifier.fillMaxSize().background(Dark.page)) {
                // Spotify 的面板自己带 zIndex，在应用里也是包在播放页那一层里
                Box(Modifier.fillMaxSize()) { body() }
                ActionSheet()
                UndoBar(Modifier.align(Alignment.BottomCenter).padding(bottom = 90.dp, start = 18.dp, end = 18.dp))
            }
        }
    }

    private fun open(kind: Kind, q: List<Track>, index: Int) {
        Engine.state.value = PlayState(q, index, playing = true, queueGen = -4)
        nav.sheet = null; nav.queue = kind == Kind.PHONE; SpPanel.queue = kind == Kind.SPOTIFY
    }

    private fun ComposeUiTest.handles() = onAllNodesWithContentDescription("拖动排序", useUnmergedTree = true)

    private fun every(q: List<Track>, index: Int, run: ComposeUiTest.(Kind) -> Unit) {
        for (k in Kind.entries) runComposeUiTest {
            open(k, q, index)
            setContent { Stage { Queue(k) } }
            waitForIdle(); mainClock.advanceTimeBy(800); waitForIdle()
            run(k)
        }
    }

    @Test fun dragTheHandleToReorder() = every(songs(6), 0) { k ->
        // Spotify 把正在放的单独放在上面，那行没有手柄
        val first = if (k == Kind.SPOTIFY) 0 else 1
        handles()[first].performTouchInput {
            down(center)
            repeat(22) { moveBy(Offset(0f, 8f)) }
            up()
        }
        mainClock.advanceTimeBy(600); waitForIdle()
        val rows = if (k == Kind.YTM) 2 else 3
        val want = PlaylistOrder.move(songs(6), 1, 1 + rows).map { it.title }
        assertEquals(want, titles(), k.label)
        assertEquals("夜航船", Engine.state.value.current?.title)
        // 再往回拖：上一次的拖动已经收尾，能接着拖
        handles()[first + rows].performTouchInput {
            down(center)
            repeat(20) { moveBy(Offset(0f, -9f)) }
            up()
        }
        mainClock.advanceTimeBy(600); waitForIdle()
        assertEquals(songs(6).map { it.title }, titles(), "${k.label} 拖回去")
    }

    @Test fun removeClearAndUndo() = every(songs(6), 1) { k ->
        runOnIdle { removeFromQueue(3, songs(6)[3]) }
        waitForIdle()
        onAllNodesWithText("晚风信箱").assertCountEquals(0, k.label)
        onNodeWithText("撤销").performClick(); waitForIdle()
        assertEquals(songs(6).map { it.title }, titles(), k.label)
        onAllNodesWithText("晚风信箱").assertCountEquals(1, k.label)
    }

    @Test fun longPressOpensTheSongMenuWithRemove() = every(songs(6), 1) { k ->
        onNodeWithText("晚风信箱").performTouchInput { longClick() }
        waitForIdle(); mainClock.advanceTimeBy(600); waitForIdle()
        val sheet = assertNotNull(nav.sheet, k.label)
        val out = assertNotNull(sheet.items.firstOrNull { it.label == "移出队列" }, k.label)
        assertTrue(sheet.items.any { it.label.startsWith("下一首播放") }, "${k.label} 平常的歌曲菜单也在")
        runOnIdle { nav.sheet = null; out.run() }
        waitForIdle()
        assertEquals(5, titles().size, k.label); assertTrue("晚风信箱" !in titles())
        // 正在放的那首没有「移出队列」
        onAllNodesWithText("雨后的街角").onFirst().performTouchInput { longClick() }
        waitForIdle()
        assertTrue(assertNotNull(nav.sheet, k.label).items.none { it.label == "移出队列" }, k.label)
    }

    /** 拖到底边停住：列表自己往下滚，歌跟着走到很后面 */
    @Test fun scrollsByItselfNearTheEdge() = every(songs(60), 0) { k ->
        val first = if (k == Kind.SPOTIFY) 0 else 1
        mainClock.autoAdvance = false // 拖着的时候每帧都在算要不要滚，等不到空闲
        handles()[first].performTouchInput { down(center); moveBy(Offset(0f, 40f)); moveBy(Offset(0f, 3000f)) }
        mainClock.advanceTimeBy(2_500)
        handles()[0].performTouchInput { up() }
        mainClock.advanceTimeBy(600); mainClock.autoAdvance = true; waitForIdle()
        val at = titles().indexOf("雨后的街角")
        assertTrue(at > 20, "${k.label}：2.5 秒只到第 $at 首")
        assertEquals(songs(60).map { it.id }.toSet(), Engine.state.value.queue.map { it.id }.toSet())
    }

    /** 控制别的设备：支持的操作照常发过去，不支持的不显示 */
    @Test fun remoteShowsOnlyWhatTheDeviceSupports() {
        val js = """
            // @id _q4
            // @name q4
            // @type feature
            // @version 1.0.0
            // @api 4
            // @permissions player.remote
            nk.registerFeature({ onRemoteCommand(c) { nk.store.set('last', c); return { ok: true }; } });
        """.trimIndent()
        val s = kotlinx.coroutines.runBlocking { Plugins.importAll(js) }
        fun snap() = JSONObject().put("queue", JSONArray().also { a -> songs(4).forEach { a.put(JSONObject().put("title", it.title).put("artist", it.artist).put("duration", 1000)) } })
            .put("items", JSONArray(listOf("i1", "i2", "i3", "i4"))).put("itemId", "i1").put("playing", true)
        for ((ops, sortable) in listOf(listOf("play", "remove", "move", "clearUpcoming") to true, listOf("play") to false)) {
            Remote.reset()
            Remote.register(s, JSONObject().put("name", "音箱").put("ops", JSONArray(ops)).put("snapshot", snap()))
            Remote.select(Remote.sessions.value.single().key)
            every(songs(4), 0) { k ->
                val n = handles().fetchSemanticsNodes().size
                assertEquals(if (sortable) (if (k == Kind.SPOTIFY) 3 else 4) else 0, n, "${k.label} $ops")
                if (sortable && k == Kind.PHONE) {
                    handles()[1].performTouchInput { down(center); repeat(10) { moveBy(Offset(0f, 8f)) }; up() }
                    mainClock.advanceTimeBy(300)
                    waitUntil(timeoutMillis = 5_000) { s.storeRaw("last") != null }
                    val c = JSONObject(s.storeRaw("last")!!)
                    assertEquals("move", c.getString("op")); assertEquals("i2", c.getString("item")); assertEquals(2, c.getInt("to"))
                }
            }
        }
    }

    private fun ImageComposeScene.pump(from: Long, to: Long): Image { var t = from; var img = render(t * 1_000_000); while (t < to) { t += 16; img = render(t * 1_000_000); Thread.sleep(4) }; return img }

    /** 换位的那一帧，拿着的那行不能跳：按行尾三横线在画面上的位置逐帧量 */
    @Test fun heldRowFollowsTheFingerEveryFrame() {
        open(Kind.SIDE, songs(10), 0)
        val s = ImageComposeScene(380, 800, Density(1f)) { Stage { Queue(Kind.SIDE) } }
        try {
            s.pump(0, 800)
            // 侧栏：标题一行 + 每行 64；手柄在最右边（右边距 6，宽 40）
            val x = 380f - 6 - 20
            val top = firstRow(s.render(816_000_000L))
            var y = top + 64f + 32f
            var t = 832L
            s.sendPointerEvent(PointerEventType.Press, Offset(x, y), timeMillis = t, type = PointerType.Touch)
            s.render(t * 1_000_000)
            repeat(60) {
                t += 16; y += 5f
                s.sendPointerEvent(PointerEventType.Move, Offset(x, y), timeMillis = t, type = PointerType.Touch)
                val img = s.render(t * 1_000_000)
                assertTrue(handleAt(img, x, y), "第 $it 帧：手指在 $y，手柄没跟上")
            }
            s.sendPointerEvent(PointerEventType.Release, Offset(x, y), timeMillis = t + 16, type = PointerType.Touch)
            s.pump(t + 16, t + 600)
            assertEquals(6, titles().indexOf("雨后的街角"))
        } finally { s.close() }
    }

    private fun Image.bmp() = Bitmap.makeFromImage(this)
    private fun lit(b: Bitmap, x: Int, y: Int): Boolean { val v = b.getColor(x, y); return (v shr 16 and 255) > 110 && (v shr 8 and 255) > 110 }

    /** (x, y) 处是不是三横线的中间那条：上下 3px 内有一条亮线，隔 5px 上下各还有一条 */
    private fun handleAt(img: Image, x: Float, y: Float): Boolean {
        val b = img.bmp()
        fun line(at: Int) = (at - 3..at + 3).any { it in 0 until b.height && lit(b, x.toInt(), it) }
        return line(y.toInt()) && line(y.toInt() - 5) && line(y.toInt() + 5) && !lit(b, x.toInt(), y.toInt() + 14)
    }

    /** 第一行的顶边：从手柄那一列往下找第一组三横线，中线往上 32 */
    private fun firstRow(img: Image): Float {
        val b = img.bmp()
        val ys = (40 until b.height).filter { lit(b, 354, it) }
        val a = ys.first()
        val group = ys.filter { it - a < 20 }
        return (group.first() + group.last()) / 2f - 32f
    }

    @Test fun shots() {
        val dir = System.getenv("SHOT_DIR")?.let { File(it).apply { mkdirs() } } ?: return
        fun save(name: String, img: Image) = File(dir, "$name.png").writeBytes(img.encodeToData(EncodedImageFormat.PNG)!!.bytes)
        fun scene(w: Int, body: @Composable () -> Unit) = ImageComposeScene(w * 2, 760 * 2, Density(2f)) { Stage(body) }
        for (k in Kind.entries) {
            open(k, songs(), 1)
            val s = scene(380) { Queue(k, panel = true) }
            try {
                save("queue-${k.name.lowercase()}", s.pump(0, 1_200))
                // 找一个手柄按住往下拖一行半
                val x = 760f - (if (k == Kind.PHONE || k == Kind.SIDE) 26 else if (k == Kind.YTM) 28 else 26) * 2
                val y0 = 2 * when (k) { Kind.PHONE -> 480f; Kind.YTM -> 300f; Kind.SPOTIFY -> 590f; Kind.SIDE -> 260f }
                var t = 1_216L
                s.sendPointerEvent(PointerEventType.Press, Offset(x, y0), timeMillis = t, type = PointerType.Touch)
                for (i in 1..20) { t += 16; s.sendPointerEvent(PointerEventType.Move, Offset(x, y0 + i * 9f), timeMillis = t, type = PointerType.Touch); s.render(t * 1_000_000) }
                save("drag-${k.name.lowercase()}", s.pump(t, t + 500))
                s.sendPointerEvent(PointerEventType.Release, Offset(x, y0 + 180f), timeMillis = t + 520, type = PointerType.Touch)
                s.pump(t + 520, t + 1_000)
                queueTrackMenu(nav, 4, Engine.state.value.queue[4], false, QueueKit(emptyList(), DragSort(androidx.compose.foundation.lazy.LazyListState()), true, true))
                save("menu-${k.name.lowercase()}", s.pump(t + 1_020, t + 1_900))
            } finally { s.close(); nav.sheet = null }
        }
        open(Kind.SIDE, songs(), 1)
        HomeLayout.reset()
        for ((name, body) in listOf<Pair<String, @Composable () -> Unit>>(
            "home" to { HomeLayoutPage() }, "mix" to { cc.catsuki.nekoplay.ui.screens.MixSetPage() },
            "notify" to { Box(Modifier.padding(18.dp)) { NotifyButtonsSetting() } },
        )) {
            NotifyButtons.ALL.forEach { NotifyButtons.setOn(it, true) }
            val s = scene(400, body)
            try { save("page-$name", s.pump(0, 1_200)) } finally { s.close() }
        }
        NotifyButtons.ALL.forEach { NotifyButtons.setOn(it, false) }
    }

    /** 首页布局和通知栏按钮换成同一套拖动 */
    @Test fun settingsListsUseTheSameDrag() = runComposeUiTest {
        NotifyButtons.ALL.forEach { NotifyButtons.setOn(it, false) }; NotifyButtons.ALL.forEach { NotifyButtons.setOn(it, true) }
        val before = NotifyButtons.chosen.value
        val undo = HomeLayout.reset()
        try {
            var page by androidx.compose.runtime.mutableIntStateOf(0)
            setContent { Stage { if (page == 0) NotifyButtonsSetting() else HomeLayoutPage() } }
            waitForIdle()
            handles()[0].performTouchInput { down(center); repeat(30) { moveBy(Offset(0f, 8f)) }; up() }
            mainClock.advanceTimeBy(500); waitForIdle()
            assertEquals(before.drop(1) + before.first(), NotifyButtons.chosen.value)

            runOnIdle { page = 1 }; waitForIdle()
            val ids = HomeLayout.items.map { it.first }
            handles()[2].performTouchInput { down(center); repeat(20) { moveBy(Offset(0f, -8f)) }; up() }
            mainClock.advanceTimeBy(500); waitForIdle()
            assertEquals(PlaylistOrder.move(ids.map { Track(it, it, "", "", 0, null) }, 2, 0).map { it.id }, HomeLayout.items.map { it.first })
        } finally { undo(); before.forEach { NotifyButtons.setOn(it, false) } }
    }

    private fun androidx.compose.ui.test.SemanticsNodeInteractionCollection.assertCountEquals(n: Int, msg: String) = assertEquals(n, fetchSemanticsNodes().size, msg)
}
