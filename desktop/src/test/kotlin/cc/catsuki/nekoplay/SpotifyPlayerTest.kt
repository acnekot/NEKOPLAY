package cc.catsuki.nekoplay

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.unit.Density
import coil3.ImageLoader
import coil3.SingletonImageLoader
import coil3.network.okhttp.OkHttpNetworkFetcherFactory
import com.sun.net.httpserver.HttpServer
import org.jetbrains.skia.EncodedImageFormat
import org.jetbrains.skia.Paint
import org.jetbrains.skia.Surface
import java.io.File
import java.net.InetSocketAddress
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Spotify 样式播放页：样式存得住、演职人员解析对、整页在最上面时下拉收起；几个画面能画出来（设了 SHOT_DIR 时存图） */
class SpotifyPlayerTest {
    private val keepFetch = spArtistFetch

    @AfterTest fun tearDown() { TestEnv.init(); PlayerLayout.setStyle(0); SpPanel.dismiss(); SpPanel.startScroll = 0; spArtistFetch = keepFetch }

    private fun ImageComposeScene.pump(fromMs: Long, toMs: Long) {
        var t = fromMs
        while (t <= toMs) { render(t * 1_000_000); Thread.sleep(16); t += 16 }
    }

    private fun ImageComposeScene.swipe(from: Offset, step: Offset, n: Int, t0: Long) {
        sendPointerEvent(PointerEventType.Press, from, timeMillis = t0, type = PointerType.Touch)
        pump(t0, t0 + 16)
        for (i in 1..n) { val t = t0 + 16 + i * 16L; sendPointerEvent(PointerEventType.Move, from + step * i.toFloat(), timeMillis = t, type = PointerType.Touch); pump(t, t) }
        val te = t0 + 32 + n * 16L
        sendPointerEvent(PointerEventType.Release, from + step * n.toFloat(), timeMillis = te, type = PointerType.Touch)
        pump(te, te + 32)
    }

    @Test fun sourceCaptionsKeepCustomNamesAndDistinguishDailyMix() {
        TestEnv.init()
        val previous = I18n.code
        try {
            I18n.set(I18n.EN)
            assertEquals(tr("正在播放") to tr("每日推荐"), sourceCaption(QueueSrc.DAILY, "Album"))
            assertEquals(tr("播放自歌单") to "每日推荐", sourceCaption(QueueSrc("d", "1", "每日推荐", sub = "pl"), "Album"))
            assertEquals(tr("正在播放") to "Album", sourceCaption(null, "Album"))
        } finally { I18n.set(previous) }
    }

    @Test fun shareOnlySungLinesAndCloseSheetBeforePlayer() {
        val lines = spSungLines(listOf("作曲：A", " ", "春", "夏", "秋", "冬").mapIndexed { i, s -> LyricLine(i * 1000L, s, null) })
        assertEquals("春\n夏\n秋", spExcerpt(lines, -1))
        assertEquals("秋\n冬", spExcerpt(lines, 2))
        assertEquals("", spExcerpt(emptyList(), 0))
        val nav = Nav().apply { player = true }
        SpPanel.share = true
        assertTrue(nav.back() && nav.player && !SpPanel.share)
        SpPanel.queue = true
        assertTrue(nav.back() && nav.player && !SpPanel.queue)
    }

    @Test fun reorderPreservesShuffleHistory() {
        EngineHistory.clear()
        try {
            listOf(1, 2, 3, 4).forEach { EngineHistory.push(it) }
            EngineHistory.onMove(1, 3)
            EngineHistory.onMove(4, 2)
            assertEquals(listOf(2, 3, 1, 4), List(4) { EngineHistory.popValid(5, 0) })
        } finally { EngineHistory.clear() }
    }

    @Test fun styleSavesAndLoads() {
        TestEnv.init()
        PlayerLayout.setStyle(4)
        assertTrue(PlayerLayout.spotify && PlayerLayout.tinted && YtmPanel.hidesTop())
        assertFalse(PlayerLayout.cover || PlayerLayout.disc || PlayerLayout.ytm)
        PlayerLayout.load()
        assertEquals(4, PlayerLayout.style)
        assertEquals("Spotify", PlayerLayout.STYLES[4])
        PlayerLayout.setStyle(0)
        assertFalse(PlayerLayout.tinted || PlayerLayout.spotify)
    }

    @Test fun creditsFromTrackAndLyrics() {
        assertEquals("作词" to listOf("林夕"), spCreditOf("作词：林夕"))
        assertEquals("作曲" to listOf("A", "B"), spCreditOf("作曲 : A / B"))
        assertEquals("作词" to listOf("某人"), spCreditOf("词：某人"))
        assertNull(spCreditOf("街灯一盏一盏亮起来"))
        val t = Track("c1", "歌", "林间/南岸", "专辑", 1000, null, artists = listOf("@p:1" to "林间", "@p:2" to "南岸"))
        val ls = listOf(LyricLine(0, "作词：林间", null), LyricLine(500, "编曲：白鹭", null), LyricLine(1000, "第一句", null))
        val cr = spCredits(t, ls)
        assertEquals(listOf("林间", "南岸", "白鹭"), cr.map { it.name })
        assertEquals(listOf("主要艺人", "作词"), cr[0].roles)
        assertEquals("@p:1", cr[0].id)
        assertNull(cr[2].id)
        // 没有歌手 id 时按歌手名拆开
        assertEquals(listOf("甲", "乙"), spCredits(Track("c2", "歌", "甲/乙", "", 1, null), null).map { it.name })
    }

    @Test fun spotifyCloseTracksDistanceAndReleaseSpeed() {
        TestEnv.init()
        val keep = Engine.state.value
        val oldWide = Screen.wide
        val oldStyle = PlayerLayout.style
        try {
            Screen.wide = false
            PlayerLayout.setStyle(4)
            SpPanel.dismiss()
            Engine.state.value = PlayState(queue = listOf(Track("sp-pull", "月亮", "林间", "雨季", 180_000, null)), index = 0)
            fun openAfterPull(
                moves: Int, distance: Float, start: Offset = Offset(206f, 180f),
                step: Float = 8f, ms: Long = 40, hold: Long = 0,
            ): Boolean {
                val nav = Nav().apply { player = true }
                val s = ImageComposeScene(412, 860, Density(1f)) {
                    CompositionLocalProvider(LocalPal provides Dark, LocalNav provides nav) { PlayerOverlay() }
                }
                try {
                    var time = 0L
                    fun frame() { s.render(time * 1_000_000L).close(); time += ms }
                    fun finger(type: PointerEventType, dy: Float) {
                        s.sendPointerEvent(type, start + Offset(0f, dy), timeMillis = time, type = PointerType.Touch)
                        frame()
                    }
                    repeat(12) { frame() }
                    finger(PointerEventType.Press, 0f)
                    for (i in 1..moves) finger(PointerEventType.Move, i * step)
                    time += hold
                    finger(PointerEventType.Release, distance)
                    repeat(3) { frame() }
                    return nav.player
                } finally { s.close() }
            }
            assertFalse(openAfterPull(0, 0f, Offset(28f, 28f)), "轻点顶栏箭头应收起")
            assertFalse(openAfterPull(3, 96f, step = 32f, ms = 16), "短距离快速下甩应收起")
            assertTrue(openAfterPull(3, 96f, step = 32f, ms = 16, hold = 300), "拖住后松手不应沿用之前的甩动速度")
            // 860px 高度的收起阈值是 154.8px。小步慢拖不触发速度甩关。
            assertTrue(openAfterPull(18, 144f))
            assertFalse(openAfterPull(20, 160f), "识别方向前的位移也应计入")
            assertFalse(openAfterPull(16, 160f), "最后一段位移可能与抬指一起送达")
        } finally {
            Engine.state.value = keep
            Screen.wide = oldWide
            PlayerLayout.setStyle(oldStyle)
        }
    }

    @Test fun pullDownClosesAtTop() {
        TestEnv.init()
        val keep = Engine.state.value
        val q = listOf(Track("s1", "Lament Rain", "Ashrount", "A", 165_000, null), Track("s2", "雨后的街角", "林间", "雨季", 198_000, null))
        Engine.state.value = PlayState(queue = q, index = 0, playing = true, format = "mp3", kbps = 192)
        PlayerLayout.setStyle(4)
        try {
            val nav = Nav().apply { player = true }
            val s = ImageComposeScene(412, 860, Density(1f)) {
                CompositionLocalProvider(LocalPal provides Dark, LocalNav provides nav) {
                    Box(Modifier.fillMaxSize().background(Dark.page)) { PlayerOverlay() }
                }
            }
            try {
                s.pump(0, 400)
                // 队列面板开着时往下拉不收起播放页
                SpPanel.queue = true
                s.pump(420, 900)
                s.swipe(Offset(206f, 500f), Offset(0f, 30f), 10, 920)
                s.pump(1300, 1800)
                assertTrue(nav.player, "队列开着时下拉不该收起播放页")
                SpPanel.queue = false
                s.pump(1820, 2300)
                // 往上拉是滚动页面，不收起
                s.swipe(Offset(206f, 600f), Offset(0f, -25f), 10, 2320)
                s.pump(2700, 3200)
                assertTrue(nav.player && nav.comments == null, "上拉应滚动页面")
                // 滚回最上面后往下拉封面：收起播放页
                s.swipe(Offset(206f, 200f), Offset(0f, 40f), 12, 3220)
                s.pump(3700, 4200)
                s.swipe(Offset(206f, 200f), Offset(0f, 40f), 12, 4220)
                s.pump(4700, 5400)
                assertFalse(nav.player, "在最上面下拉应收起播放页")
            } finally { s.close() }
        } finally { Engine.state.value = keep }
    }

    /** 一张渐变色块当封面（本机起个小 HTTP 服务给 Coil 和取色用），歌词塞进缓存，按手机尺寸 2 倍图画几种画面 */
    @Test fun spotifyScreensRender() {
        TestEnv.init()
        val dir = System.getenv("SHOT_DIR")?.let { File(it).apply { mkdirs() } }
        val png = Surface.makeRasterN32Premul(600, 600).run {
            // 从左上的青绿渐变到右下的深蓝：一条条斜着画
            for (k in 0 until 1200 step 6) {
                val f = k / 1200f
                val r = (40 + (24 - 40) * f).toInt(); val g = (170 + (52 - 170) * f).toInt(); val b = (160 + (150 - 160) * f).toInt()
                canvas.drawLine(k.toFloat(), 0f, 0f, k.toFloat(), Paint().apply { color = (0xFF shl 24) or (r shl 16) or (g shl 8) or b; strokeWidth = 8f })
            }
            canvas.drawCircle(400f, 220f, 130f, Paint().apply { color = 0x55FFFFFF })
            canvas.drawCircle(170f, 420f, 100f, Paint().apply { color = 0x33000000 })
            makeImageSnapshot().encodeToData(EncodedImageFormat.PNG)!!.bytes
        }
        val srv = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
            createContext("/") { ex -> ex.responseHeaders.add("Content-Type", "image/png"); ex.sendResponseHeaders(200, png.size.toLong()); ex.responseBody.use { it.write(png) } }
            start()
        }
        SingletonImageLoader.setUnsafe { ctx -> ImageLoader.Builder(ctx).components { add(OkHttpNetworkFetcherFactory()) }.build() }
        val cover = "http://127.0.0.1:${srv.address.port}/cover.png"
        spArtistFetch = { id ->
            Artist(id, "林间", cover, "林间是一支来自南方海边小城的独立乐队，歌里常写雨、街灯和慢慢变暗的傍晚。2019 年发行第一张专辑《雨季》，之后每年夏天都会出一张新的录音室专辑。", 42, 5, emptyList())
        }
        val q = listOf("雨后的街角" to "林间", "风停在海边" to "南岸乐队", "Lament Rain" to "Ashrount", "夜航船" to "白鹭", "晚风信箱" to "陈小树", "旧唱片" to "林间")
            .mapIndexed { i, (n, a) -> Track("ss$i", n, a, "雨季", (180 + i * 17) * 1000L, cover, artists = listOf("@test:$i" to a)) }
            .let { it.take(1).map { t -> t.copy(artist = "林间/南岸乐队", artists = listOf("@test:0" to "林间", "@test:9" to "南岸乐队")) } + it.drop(1) }
        val lines = listOf("作词：林间" to null, "作曲：林间/白鹭" to null, "编曲：陈小树" to null,
            "街灯一盏一盏亮起来" to "One by one the street lights come on", "雨停在你走过的转角" to "The rain stops at the corner you passed",
            "我把伞留在了门口" to "I left the umbrella by the door", "等风把云吹散" to "Waiting for the wind to clear the clouds",
            "就能看见你说的那片海" to "Then I'll see the sea you told me about", "潮水一遍遍退回去" to "The tide keeps going back", "把脚印也带走" to "Taking the footprints too")
            .mapIndexed { i, (a, b) -> LyricLine(i * 5_000L, a, b) }
        LyricCache::class.java.getDeclaredMethod("put", String::class.java, List::class.java).apply { isAccessible = true }.invoke(LyricCache, "ss0", lines)
        val keep = Engine.state.value; val keepPos = Engine.position.value
        val keepLang = Plat.prefs("ui").getString("lang", I18n.AUTO) ?: I18n.AUTO
        I18n.set(I18n.ZH_CN)
        // 截图使用独立的模拟队列，避免沿用其他测试留下的播放来源。
        Engine.state.value = PlayState(queue = q, index = 0, playing = true, format = "flac", queueGen = -1)
        Engine.position.value = 26_000L
        PlayerLayout.setStyle(4)
        data class Shot(val tag: String, val pal: Pal, val scroll: Int = 0, val queue: Boolean = false, val lyrics: Boolean = false)
        try {
            for (sh in listOf(Shot("dark", Dark), Shot("light", Light), Shot("scrolled", Dark, 1500), Shot("cards", Dark, 99_999),
                Shot("cards-light", Light, 99_999), Shot("queue", Dark, queue = true),
                Shot("timer", Dark), Shot("share", Dark), Shot("connect", Dark), Shot("sing", Dark, 960), Shot("lyrics", Dark, lyrics = true))) {
                SpPanel.startScroll = sh.scroll; SpPanel.queue = sh.queue; SpPanel.share = sh.tag == "share"
                val nav = Nav().apply { player = true; lyrics = sh.lyrics; devices = sh.tag == "connect" }
                if (sh.tag == "timer") {
                    cc.catsuki.nekoplay.ui.player.sleepSheet(nav)
                    val labels = nav.sheet!!.items.map { it.label }
                    assertTrue(labels.containsAll(listOf("5 分钟", "10 分钟", "播完这首")))
                }
                val s = ImageComposeScene(412 * 2, 892 * 2, Density(2f)) {
                    CompositionLocalProvider(LocalPal provides sh.pal, LocalNav provides nav) {
                        Box(Modifier.fillMaxSize().background(sh.pal.page)) {
                            PlayerOverlay()
                            if (sh.tag == "connect") DevicePanel(false)
                            if (sh.tag == "timer") ActionSheet()
                        }
                    }
                }
                try {
                    s.pump(0, 2_000)
                    if (sh.tag == "share") {
                        assertTrue(SpPanel.share)
                        dir?.let { File(it, "spotify2x-song.png").writeBytes(s.render(2_016_000_000).encodeToData(EncodedImageFormat.PNG)!!.bytes) }
                        s.swipe(Offset(600f, 850f), Offset(-32f, 0f), 15, 2020L)
                        s.pump(2350, 2950)
                        assertTrue(SpPanel.share && nav.player)
                    }
                    val img = s.render(3_000_000_000)
                    dir?.let { File(it, "spotify2x-${sh.tag}.png").writeBytes(img.encodeToData(EncodedImageFormat.PNG)!!.bytes) }
                } finally { s.close() }
            }
        } finally { srv.stop(0); I18n.set(keepLang); Engine.state.value = keep; Engine.position.value = keepPos }
    }
}
