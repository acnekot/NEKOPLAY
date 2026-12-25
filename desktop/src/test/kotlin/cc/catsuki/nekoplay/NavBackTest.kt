package cc.catsuki.nekoplay

import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.unit.Density
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.jetbrains.skia.Bitmap
import kotlin.coroutines.CoroutineContext
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** 返回键、Esc、边缘滑返：一次只退一层。前半只验顺序，后半把整个界面跑起来，在真的页面上点、滑、按返回 */
class NavBackTest {
    private val keepState = Engine.state.value
    private val song = Track("back1", "Lament Rain", "Ashrount", "A", 165_000, null)

    @BeforeTest fun setUp() {
        TestEnv.init()
        Screen.wide = false
        PlayerLayout.setStyle(0); YtmPanel.open = false; SpPanel.dismiss()
        Engine.state.value = PlayState(queue = listOf(song), index = 0)
    }

    @AfterTest fun tearDown() {
        Screen.wide = false
        PlayerLayout.setStyle(0); YtmPanel.open = false; SpPanel.dismiss()
        Engine.state.value = keepState
        HostAsk.queue.toList().forEach { HostAsk.cancel(it) }
        PluginConsent.req = null
    }

    // ---------- 顺序 ----------

    private fun open(n: Nav) = buildSet {
        if (PluginConsent.req != null) add("插件授权")
        if (n.input != null) add("输入框")
        if (n.devices) add("播放设备")
        if (n.sheet != null) add("菜单")
        if (n.menu) add("账号菜单")
        if (n.comments != null) add("评论")
        if (n.queue) add("队列面板")
        if (n.lyrics) add("歌词")
        if (n.share != null) add("分享面板")
        if (SpPanel.queue || YtmPanel.open) add("播放页队列")
        if (n.side != 0) add("侧栏")
        if (n.player) add("播放页")
        if (n.layers.isNotEmpty()) add("多选")
        if (n.pageFilterOn) add("页内搜索")
        n.stack.indices.forEach { add("第 ${it + 1} 页") }
        if (n.tab != 0) add("曲库")
    }

    /** 一直按返回到退无可退，记下每次退掉的是哪一层；一次退掉两层直接红 */
    private fun closing(n: Nav): List<String> = buildList {
        while (true) {
            val before = open(n)
            val moved = n.back()
            val gone = before - open(n)
            if (!moved) { assertEquals(emptySet(), gone, "说没有可退的，却动了 $gone"); break }
            assertEquals(1, gone.size, "按一次返回应该只退一层，退掉了 $gone")
            add(gone.single())
        }
    }

    private fun Nav.fill() = apply {
        tab = 1
        push(Page.Settings); push(Page.Detail("pl", "1", "歌单"))
        togglePageFilter()
        layers += NavLayer(stack.last(), true) { layers.clear() }
        player = true
        sheet = SheetSpec("菜单", null, emptyList()); input = InputSpec("输入", "") { }
        devices = true; share = song; menu = true; comments = song
    }

    @Test fun phoneClosesOneLayerAtATime() {
        val nav = Nav().fill().apply { queue = true; lyrics = true }
        assertEquals(listOf("输入框", "播放设备", "菜单", "分享面板", "账号菜单", "评论", "队列面板", "歌词", "播放页", "多选", "页内搜索", "第 2 页", "第 1 页", "曲库"), closing(nav))
    }

    @Test fun wideClosesOneLayerAtATime() {
        Screen.wide = true
        val nav = Nav().fill().apply { side = 1 }
        assertEquals(listOf("输入框", "播放设备", "菜单", "分享面板", "账号菜单", "评论", "播放页", "侧栏", "多选", "页内搜索", "第 2 页", "第 1 页", "曲库"), closing(nav))
        // 播放页里的队列是单独一栏，先关它；之后回到底下时侧栏也已经关了
        nav.player = true; nav.side = 2
        assertEquals(listOf("侧栏", "播放页"), closing(nav))
    }

    @Test fun everyPlayerStyleClosesItsOwnPanelFirst() {
        for ((style, open) in listOf<Pair<Int, () -> Unit>>(3 to { YtmPanel.level = 2 }, 4 to { SpPanel.queue = true })) {
            PlayerLayout.setStyle(style); open()
            assertEquals(listOf("歌词", "播放页队列", "播放页"), closing(Nav().apply { player = true; lyrics = true }), PlayerLayout.STYLES[style])
        }
    }

    /** 宽屏的五种样式：右边那一块里评论盖着队列，队列盖着展开的歌词，哪种样式打开的分享面板都盖住整页 */
    @Test fun everyWideStyleClosesThePaneFirst() {
        Screen.wide = true
        for (style in PlayerLayout.STYLES.indices) {
            PlayerLayout.setStyle(style)
            val nav = Nav().apply { player = true; side = 2; comments = song }
            assertEquals(listOf("评论", "侧栏", "播放页"), closing(nav), PlayerLayout.STYLES[style])
        }
        PlayerLayout.setStyle(4)
        val nav = Nav().apply { player = true; side = 2; comments = song; lyrics = true; share = song }
        assertEquals(listOf("分享面板", "评论", "侧栏", "歌词", "播放页"), closing(nav))
    }

    /** 没有歌时侧栏和播放页里的歌词都不显示，状态留着也不能白吃掉一次返回 */
    @Test fun hiddenLayersDontSwallowBack() {
        Engine.state.value = PlayState()
        assertEquals(listOf("播放页"), closing(Nav().apply { player = true; lyrics = true }))
        Screen.wide = true
        PlayerLayout.setStyle(4); assertEquals(listOf("播放页"), closing(Nav().apply { player = true; lyrics = true }))
        val nav = Nav().apply { side = 1 }
        assertFalse(nav.back())
        // 手机上打开的歌词，窗口拉宽后除了 Spotify 样式都没有「展开」这回事
        Engine.state.value = PlayState(queue = listOf(song), index = 0)
        for (style in 0..3) { PlayerLayout.setStyle(style); assertEquals(listOf("播放页"), closing(Nav().apply { player = true; lyrics = true }), PlayerLayout.STYLES[style]) }
        nav.side = 0
        // 侧边栏切标签页会清空页面栈，页内搜索的开关可能还开着：主页上没有它的位置，跳过
        nav.push(Page.Detail("pl", "1", "歌单")); nav.togglePageFilter(); nav.stack.clear()
        assertFalse(nav.back())
    }

    @Test fun leavingAPageForgetsItsSearch() {
        val nav = Nav().apply { push(Page.Detail("pl", "1", "歌单")); push(Page.Artist("a", "歌手")); togglePageFilter(); pageFilterQuery = "雨" }
        assertFalse(nav.leavesPage(), "还开着页内搜索，下一次返回先收搜索")
        nav.pop()
        assertEquals(1, nav.stack.size)
        assertTrue(!nav.pageFilterOn && nav.pageFilterQuery.isEmpty(), "搜索词不带到上一页")
    }

    /** 插件弹窗开着时返回等于「取消」：等着回答的那一边要收到结果，后面的页面不动 */
    @Test fun backAnswersPluginDialogsWithCancel() = runBlocking {
        val nav = Nav().apply { push(Page.PluginMgr) }
        val ask = async(Dispatchers.Default) { HostAsk.confirm("_back", org.json.JSONObject().put("title", "允许吗")) }
        withTimeout(5000) { while (HostAsk.queue.isEmpty()) kotlinx.coroutines.delay(5) }
        assertTrue(nav.back())
        assertFalse(withTimeout(5000) { ask.await() })
        assertTrue(HostAsk.queue.isEmpty())

        var cancelled = 0
        PluginConsent.req = PluginConsent.Req(PluginPerms.inspect("// @id _back\n// @permissions network"), "本地文件", { _, _ -> error("不能当成同意") }) { cancelled++ }
        assertTrue(nav.back())
        assertEquals(1, cancelled); assertNull(PluginConsent.req)
        assertEquals(1, nav.stack.size, "弹窗后面的页面不动")
    }

    // ---------- 整个界面 ----------

    /** 和真窗口一样，界面协程都回到同一条线程上跑。默认的 Unconfined 会让网络线程直接改界面状态，和绘制抢 */
    private class UiThread : CoroutineDispatcher() {
        private val tasks = java.util.concurrent.ConcurrentLinkedQueue<Runnable>()
        override fun dispatch(context: CoroutineContext, block: Runnable) { tasks += block }
        fun drain() { while (true) (tasks.poll() ?: return).run() }
    }

    private inner class Ui(val scene: ImageComposeScene, val nav: Nav, val thread: UiThread) {
        var now = 0L
        /** 往后走 [ms] 毫秒画面时间，两帧并一帧画 */
        fun run(ms: Long) { val end = now + ms; while (now < end) { thread.drain(); scene.render(now * 1_000_000); now += 32 } }
        fun until(what: String, ok: () -> Boolean) { val end = System.currentTimeMillis() + 8_000; while (!ok()) { check(System.currentTimeMillis() < end) { "等不到：$what" }; run(48); Thread.sleep(8) } }
        fun send(type: PointerEventType, at: Offset) { scene.sendPointerEvent(type, at, timeMillis = now, type = PointerType.Touch); run(16) }
        fun tap(x: Float, y: Float) { send(PointerEventType.Press, Offset(x, y)); run(48); send(PointerEventType.Release, Offset(x, y)); run(500) }
        /** 长按按真实时间计时，不看画面时间 */
        fun hold(x: Float, y: Float) { val t = System.currentTimeMillis(); send(PointerEventType.Press, Offset(x, y)); until("长按") { System.currentTimeMillis() - t > 700 }; send(PointerEventType.Release, Offset(x, y)); run(300) }
        fun swipe(from: Offset, to: Offset, steps: Int = 12) {
            send(PointerEventType.Press, from)
            for (i in 1..steps) send(PointerEventType.Move, from + (to - from) * (i / steps.toFloat()))
            run(120) // 停一下再松手，按距离判定，不算甩
            send(PointerEventType.Release, to); run(700)
        }
        fun shot(name: String) { System.getenv("SHOT_DIR")?.let { d -> java.io.File(d).mkdirs(); java.io.File(d, "back-$name.png").writeBytes(scene.render(now * 1_000_000).encodeToData()!!.bytes) } }
        /** 按一次 Esc（桌面和 iOS 用同一套返回栈，安卓的系统返回键走同一个 Nav.back） */
        fun esc(): Boolean = DesktopPlat.back().also { run(700) }
    }

    /** 这一块里有没有画出东西（底色之外的像素） */
    private fun Ui.inked(x: IntRange, y: IntRange): Boolean = scene.render(now * 1_000_000).use { img ->
        Bitmap.makeFromImage(img).use { b -> val bg = b.getColor(x.first, y.first); y.any { yy -> x.any { b.getColor(it, yy) != bg } } }
    }

    /** 应用顶栏（56dp）下面那条 48dp 返回栏还在不在：看它下沿的细线，一整行同色并且和上面不同 */
    private fun Ui.pageBarShown(): Boolean = scene.render(now * 1_000_000).use { img ->
        Bitmap.makeFromImage(img).use { b -> (96..106).any { y -> val c = b.getColor(8, y); c != b.getColor(8, y - 2) && (8 until 404).all { b.getColor(it, y) == c } } }
    }

    private fun app(wide: Boolean = false, body: Ui.() -> Unit) {
        val w = if (wide) 1280 else 412; val h = if (wide) 800 else 892
        val lang = Plat.prefs("ui").getString("lang", I18n.AUTO) ?: I18n.AUTO
        I18n.set(I18n.ZH_CN)
        val thread = UiThread()
        val scene = ImageComposeScene(w, h, Density(1f), thread) { NekoTheme { Root(); FolderPickHost() } }
        try {
            thread.drain(); scene.render(0); thread.drain()
            if (Onboard.showing) Onboard.finish()
            val nav = assertNotNull(Keys.nav)
            nav.stack.clear(); nav.tab = 0
            Ui(scene, nav, thread).apply { now = 16; run(600); body() }
        } finally { scene.close(); I18n.set(lang) }
    }

    @Test fun escWalksBackThroughTheWholeWindow() = app(wide = true) {
        nav.push(Page.Settings); nav.side = 1; nav.player = true
        run(600)
        assertTrue(esc()); assertTrue(!nav.player && nav.side == 1)
        assertTrue(esc()); assertTrue(nav.side == 0 && nav.stack.size == 1)
        assertTrue(esc()); assertTrue(nav.stack.isEmpty())
        assertFalse(esc(), "退到主页后没有可退的")
        // 没有歌时侧栏不显示，也就没有可退的；放起歌来侧栏出现，又能退了
        Engine.state.value = PlayState(); nav.side = 2; run(300)
        assertFalse(esc()); assertEquals(2, nav.side)
        Engine.state.value = PlayState(queue = listOf(song), index = 0); run(300)
        assertTrue(esc()); assertEquals(0, nav.side)
    }

    @Test fun multiSelectReturnsToTheList() {
        Store.init()
        val before = LocalLib.dump()
        val keepLook = Look.style
        try {
            val l = LocalLib.create("雨天专属"); LocalLib.add(l.id, (1..12).map { Track("m$it", "歌 $it", "歌手", "专辑", 180_000, null) })
            Look.style = 0
            app {
                nav.push(Page.Detail("lpl", l.id, l.name)); run(900); shot("list")
                assertTrue(pageBarShown())
                hold(200f, 560f); shot("menu")
                val menu = assertNotNull(nav.sheet, "长按歌曲应弹出菜单")
                nav.sheet = null; menu.items.first { it.label == "排序与多选" }.run(); run(500); shot("multi")
                assertTrue(nav.topLayer()!!.ownBar)
                assertFalse(pageBarShown(), "多选自己有返回栏，外面那条要收起来")
                assertTrue(esc()); assertNull(nav.topLayer(), "先退出多选")
                assertTrue(pageBarShown(), "退出多选后返回栏回来")
                assertEquals(1, nav.stack.size, "歌单页还在")
                assertTrue(esc()); assertTrue(nav.stack.isEmpty())
            }
        } finally { LocalLib.restore(before); Look.style = keepLook }
    }

    @Test fun edgeSwipeFollowsTheSameOrder() = app {
        nav.push(Page.Album("al", "专辑")); nav.push(Page.Artist("a1", "歌手")); nav.togglePageFilter(); nav.pageFilterQuery = "雨"
        run(900)
        swipe(Offset(6f, 500f), Offset(300f, 500f))
        assertTrue(!nav.pageFilterOn && nav.pageFilterQuery.isEmpty(), "先收起页内搜索")
        assertEquals(2, nav.stack.size, "页面不动")
        swipe(Offset(6f, 500f), Offset(300f, 500f)); assertEquals(1, nav.stack.size)
        swipe(Offset(6f, 500f), Offset(40f, 500f)); assertEquals(1, nav.stack.size, "拖得不够，弹回原位")
        swipe(Offset(6f, 500f), Offset(300f, 500f)); assertTrue(nav.stack.isEmpty())
    }

    /** 服务器给的路径是编码过的，设置里填的是中文：两种写法对不上，也要能一级一级退回起始文件夹 */
    @Test fun webdavGoesUpOneFolderAtATime() {
        fun entry(href: String, dir: Boolean) = "<D:response><D:href>$href</D:href><D:propstat><D:prop><D:resourcetype>${if (dir) "<D:collection/>" else ""}</D:resourcetype></D:prop></D:propstat></D:response>"
        val music = "/%E9%9F%B3%E4%B9%90/"
        val asked = java.util.concurrent.CopyOnWriteArrayList<String>()
        val server = MockWebServer().apply {
            dispatcher = object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse {
                    val path = request.path!!; asked += path
                    val body = if (path == music) entry("${music}live/", true) else if (path == "${music}live/") entry("${music}live/2020/", true) else entry("${path}a%20-%20b.flac", false)
                    return MockResponse().setResponseCode(207).setBody("<D:multistatus xmlns:D=\"DAV:\">${entry(path, true)}$body</D:multistatus>")
                }
            }
            start()
        }
        try {
            DavMusic.save(server.url("/").toString() + "音乐", "", "")
            app {
                // 等第一行画出来才算列好了（先让页面滑到位，免得把推入动画当成列表）
                fun listed(n: Int) { run(600); until("第 $n 次列目录") { asked.size == n && inked(20..70, 250..300) } }
                fun enter() { run(200); tap(200f, 275f) }
                nav.push(Page.Dav); listed(1); shot("dav")
                enter(); listed(2)
                enter(); listed(3); shot("dav2")
                assertTrue(esc()); listed(4)
                assertTrue(esc()); listed(5)
                assertEquals(listOf(music, "${music}live/", "${music}live/2020/", "${music}live/", music), asked.toList())
                assertEquals(Page.Dav, nav.stack.single(), "一直在这一页里退")
                assertTrue(esc()); assertTrue(nav.stack.isEmpty(), "已经在起始文件夹，离开这一页")
            }
        } finally { server.shutdown(); DavMusic.save("", "", "") }
    }

    @Test fun coverFlowClosesTheCaseBeforeLeaving() {
        Store.init()
        val before = LocalLib.dump()
        try {
            val l = LocalLib.create("雨天专属"); LocalLib.add(l.id, listOf(song))
            app(wide = true) {
                nav.push(Page.CoverFlow); run(1500); shot("flow")
                tap(700f, 380f); shot("flow-open")
                assertNotNull(nav.topLayer(), "点中间的封面翻开 CD 盒")
                assertTrue(esc()); assertNull(nav.topLayer()); assertEquals(Page.CoverFlow, nav.stack.single())
                assertTrue(esc()); assertTrue(nav.stack.isEmpty())
            }
        } finally { LocalLib.restore(before) }
    }

    @Test fun fmDialClosesBeforeLeaving() = app {
        nav.push(Page.Fm); run(600)
        val dial = assertNotNull(fmDialLast)
        fmDialNoIdleHide = true
        try {
            dial.show(0); run(300)
            assertTrue(esc()); assertFalse(dial.open); assertEquals(Page.Fm, nav.stack.single())
            assertTrue(esc()); assertTrue(nav.stack.isEmpty())
        } finally { fmDialNoIdleHide = false }
    }

    @Test fun playerChevronGoesBackToTheCover() = app {
        nav.player = true; run(900)
        nav.lyrics = true; run(700); shot("lyrics")
        tap(30f, 82f)
        assertTrue(nav.player && !nav.lyrics, "先回封面")
        tap(30f, 82f)
        assertFalse(nav.player, "再按一次才收起播放页")
    }

    @Test fun ytmQueueSlidesDownOnBack() {
        PlayerLayout.setStyle(3)
        app {
            nav.player = true; run(900)
            YtmPanel.open = true; run(900); shot("ytm-queue")
            assertTrue(esc()); assertTrue(nav.player && !YtmPanel.open, "先收队列")
            shot("ytm-closed")
            // 抽屉真的跟着收下去了：这时在封面上往下拉收起的是播放页
            swipe(Offset(206f, 200f), Offset(206f, 600f))
            assertFalse(nav.player)
        }
    }

    /** 选文件夹的弹层：窗口先收到 Esc，要关的是弹层，后面的页面不动 */
    @Test fun escClosesTheFilePickerFirst() = app(wide = true) {
        nav.push(Page.Settings); run(300)
        var answered = 0
        FolderPick.req = null to { r -> assertNull(r); answered++ }; run(400)
        assertTrue(esc()); assertEquals(1, answered); assertNull(FolderPick.req)
        assertEquals(1, nav.stack.size)
    }
}
