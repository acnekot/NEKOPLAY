package cc.catsuki.nekoplay

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import cc.catsuki.nekoplay.ui.settings.LocalMusicPage
import coil3.ImageLoader
import coil3.SingletonImageLoader
import coil3.network.okhttp.OkHttpNetworkFetcherFactory
import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.jetbrains.skia.EncodedImageFormat
import org.jetbrains.skia.Paint
import org.jetbrains.skia.Surface
import org.json.JSONObject
import java.io.File
import java.net.InetSocketAddress
import kotlin.io.encoding.Base64
import kotlin.io.encoding.ExperimentalEncodingApi
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** 编辑自建歌单：本机歌单的名称 / 简介 / 封面、曲库副信息、nk.http 二进制请求体；设了 SHOT_DIR 时把几个画面存图 */
class PlaylistEditTest {
    private fun png(a: Int, b: Int, size: Int = 400): ByteArray = Surface.makeRasterN32Premul(size, size).run {
        for (k in 0 until size * 2 step 6) {
            val f = k / (size * 2f)
            fun ch(sh: Int) = (((a shr sh) and 255) + (((b shr sh) and 255) - ((a shr sh) and 255)) * f).toInt()
            canvas.drawLine(k.toFloat(), 0f, 0f, k.toFloat(), Paint().apply { color = (0xFF shl 24) or (ch(16) shl 16) or (ch(8) shl 8) or ch(0); strokeWidth = 8f })
        }
        canvas.drawCircle(size * .7f, size * .3f, size * .2f, Paint().apply { color = 0x55FFFFFF })
        makeImageSnapshot().encodeToData(EncodedImageFormat.PNG)!!.bytes
    }

    @Test fun localPlaylistEditKeepsNameDescAndCover() {
        TestEnv.init(); Store.init()
        val before = LocalLib.dump()
        try {
            val l = LocalLib.create("周末")
            LocalLib.add(l.id, listOf(Track("t1", "歌一", "歌手", "专辑", 180_000, "https://example.com/c1.jpg")))
            LocalLib.update(l.id, "周末晚上", "开车听的")
            assertEquals("周末晚上", LocalLib.get(l.id)!!.name)
            assertEquals("开车听的", LocalLib.get(l.id)!!.desc)
            assertEquals("https://example.com/c1.jpg", LocalLib.get(l.id)!!.shownCover, "没选封面时用第一首歌的封面")

            LocalLib.setCover(l.id, png(0xE2556B, 0x1E8FD8))
            val cover = assertNotNull(LocalLib.get(l.id)!!.cover)
            val file = File(java.net.URI(cover))
            assertTrue(file.exists(), "自选封面存成本机文件")
            assertEquals(cover, LocalLib.get(l.id)!!.shownCover)
            assertEquals(cover, LocalLib.asPlaylists().first { it.id == l.id }.cover, "曲库卡片也用自选封面")

            // 换第二张：旧文件删掉，地址换新（图片缓存不会还显示旧图）
            LocalLib.setCover(l.id, png(0x2BB673, 0x1D4E89))
            val cover2 = assertNotNull(LocalLib.get(l.id)!!.cover)
            assertFalse(cover2 == cover); assertFalse(file.exists(), "旧封面文件删掉")

            // 存盘再读回来：名称、简介、封面都在（存盘在后台协程里，等它写完）
            // Windows 上后台写文件时读会被占用，读不到就过一会儿再读
            val until = System.currentTimeMillis() + 5_000
            while (runCatching { cover2 !in LocalLib.dump() }.getOrDefault(true) && System.currentTimeMillis() < until) Thread.sleep(20)
            do { LocalLib.load(); if (LocalLib.get(l.id)?.cover == cover2) break; Thread.sleep(20) } while (System.currentTimeMillis() < until)
            assertEquals("开车听的", LocalLib.get(l.id)!!.desc)
            assertEquals(cover2, LocalLib.get(l.id)!!.cover)

            LocalLib.setCover(l.id, null)
            assertNull(LocalLib.get(l.id)!!.cover, "恢复默认封面")
            assertFalse(File(java.net.URI(cover2)).exists())

            LocalLib.setCover(l.id, png(0xF2A541, 0xC2412D))
            val cover3 = File(java.net.URI(LocalLib.get(l.id)!!.cover!!))
            LocalLib.delete(l.id)
            assertNull(LocalLib.get(l.id)); assertFalse(cover3.exists(), "删除歌单连封面文件一起删")
        } finally { LocalLib.restore(before) }
    }

    @Test fun missingCoverFileFallsBackToFirstTrack() {
        val l = LocalLib.LocalList("lpl:x", "x", listOf(Track("t1", "a", "b", "c", 1, "https://example.com/1.jpg")), 1, cover = File("/nope/none.jpg").toURI().toString())
        assertEquals("https://example.com/1.jpg", l.shownCover, "备份恢复到别的设备、封面文件不在时退回第一首歌的封面")
    }

    @Test fun libraryRowMetaAddsCreator() {
        assertEquals("05 首 · 好奇猫a", playlistMeta(Playlist("p1", "a", 5, null, mine = true), "好奇猫a"), "自建歌单没给创建者时用账号昵称")
        assertEquals("72 首 · 别人", playlistMeta(Playlist("p1", "a", 72, null, mine = true, creator = "别人"), "好奇猫a"))
        assertEquals("歌单 · 72 首 · 遼猫猫", playlistMeta(Playlist("p2", "b", 72, null, mine = false, creator = "遼猫猫"), "好奇猫a"))
        assertEquals("歌单 · 03 首", playlistMeta(Playlist("p3", "c", 3, null, mine = false)), "收藏的歌单没有创建者就不加")
    }

    @Test fun pluginPlaylistCarriesCreator() {
        val pl = Plugins.playlist("x", JSONObject().put("id", "9").put("name", "n").put("creator", "某人").put("creatorAvatar", "https://example.com/a.jpg"))
        assertEquals("某人", pl.creator); assertEquals("https://example.com/a.jpg", pl.creatorAvatar)
    }

    @OptIn(ExperimentalEncodingApi::class)
    @Test fun httpSendsBinaryBody() = runBlocking<Unit> {
        TestEnv.init()
        val server = MockWebServer().apply { enqueue(MockResponse().setBody("ok")); start() }
        val s = Plugins.importAll(
            """
            // @id _pl_edit_http
            // @name _pl_edit_http
            // @type feature
            // @version 1.0.0
            // @api 3
            // @permissions lan
            nk.registerFeature({});
            """.trimIndent(),
        )
        try {
            val bytes = png(0x8E5BD8, 0xE05AA0, 64)
            val o = JSONObject().put("url", server.url("/up").toString()).put("headers", JSONObject().put("Content-Type", "image/jpeg"))
                .put("bodyBase64", Base64.encode(bytes))
            assertEquals(200, PluginNet.http(s, o).getInt("status"))
            val got = server.takeRequest()
            assertEquals("POST", got.method, "带 bodyBase64 默认是 POST")
            assertEquals("image/jpeg", got.getHeader("Content-Type"))
            assertContentEquals(bytes, got.body.readByteArray(), "请求体按原样的二进制发出")
        } finally { Plugins.delete(s.id); server.shutdown() }
    }

    private fun ImageComposeScene.pump(fromMs: Long, toMs: Long) {
        var t = fromMs
        while (t <= toMs) { render(t * 1_000_000); Thread.sleep(16); t += 16 }
    }

    /** 删账号歌单要等服务器：这时按了返回、开了别的页，删完只关掉这个歌单自己的页面 */
    @Test fun deletingClosesOnlyItsOwnPage() = runBlocking(Dispatchers.Main) {
        TestEnv.init(); Store.init()
        val s = Plugins.importAll("""
            // @id _pldel
            // @name 测试音源
            // @version 1.0.0
            nk.register({
              async account() { return { uid: '9', name: 'me' }; },
              async myPlaylists() { return [{ id: 'M', name: '自己建的', count: 3, mine: true }]; },
              async deletePlaylist(id) { if (id === 'bad') throw new Error('不让删'); },
              async playlist(id) { return []; },
            });
        """.trimIndent()); Plugins.awaitRefresh(); PluginStore.refresh().join()
        val before = LocalLib.dump()
        val a = Page.Settings; val b = Page.Stats; val pl = Page.Detail("pl", "@${s.id}:M", "自己建的")
        /** 从 [from] 开始删 [page]，点了删除马上做 [then]，返回删完以后剩下哪些页 */
        suspend fun delete(page: Page.Detail, vararg from: Page, then: Nav.() -> Unit = {}): Nav {
            val nav = Nav().apply { stack.addAll(from) }
            confirmDeletePlaylist(nav, page.kind, page.id, page.title)
            val go = nav.sheet!!.items.single(); nav.sheet = null
            go.run(); nav.then()
            withTimeout(10_000) { while (nav.toast == null) delay(20) }
            return nav
        }
        try {
            assertEquals(listOf<Page>(a, b), delete(pl, a, b, pl).stack.toList(), "没动过：退回上一页")
            assertEquals(listOf<Page>(a, b), delete(pl, a, b, pl) { back() }.stack.toList(), "已经按了返回：不再多退一层")
            val over = delete(pl, a, pl) { push(b); togglePageFilter() }
            assertEquals(listOf<Page>(a, b), over.stack.toList(), "上面开了别的页：留着它，从中间抽走歌单")
            assertTrue(over.pageFilterOn, "别的页里正在搜的不清掉")
            assertEquals(listOf<Page>(a, b), delete(pl, a, b).stack.toList(), "从侧栏、曲库的菜单里删")
            val bad = Page.Detail("pl", "@${s.id}:bad", "删不掉的")
            val kept = delete(bad, a, bad)
            assertEquals(listOf<Page>(a, bad), kept.stack.toList(), "没删成，页面留着"); assertTrue(kept.toast!!.startsWith("删除失败"), kept.toast)
            val local = LocalLib.create("本机歌单").let { Page.Detail("lpl", it.id, "本机歌单") }
            assertEquals(listOf<Page>(a), delete(local, a, local).stack.toList()); assertNull(LocalLib.get(local.id))
        } finally { LocalLib.restore(before); Plugins.delete(s.id) }
    }

    @Test fun screensRender() {
        TestEnv.init(); Store.init()
        val dir = System.getenv("SHOT_DIR")?.let { File(it).apply { mkdirs() } }
        val pngs = listOf(0xE2556B to 0x1E8FD8, 0xF2A541 to 0xC2412D, 0x2BB673 to 0x1D4E89, 0x8E5BD8 to 0xE05AA0, 0x3A3F58 to 0x9CC5D8, 0xF7D9C4 to 0x6B4E71)
            .map { (a, b) -> png(a, b) }
        val srv = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
            createContext("/") { ex ->
                val i = ex.requestURI.path.filter { it.isDigit() }.toIntOrNull()?.coerceIn(0, pngs.lastIndex) ?: 0
                ex.responseHeaders.add("Content-Type", "image/png"); ex.sendResponseHeaders(200, pngs[i].size.toLong()); ex.responseBody.use { it.write(pngs[i]) }
            }
            start()
        }
        SingletonImageLoader.setUnsafe { ctx -> ImageLoader.Builder(ctx).components { add(OkHttpNetworkFetcherFactory()) }.build() }
        val base = "http://127.0.0.1:${srv.address.port}"
        val keepLang = Plat.prefs("ui").getString("lang", I18n.AUTO) ?: I18n.AUTO
        val keepLook = Look.style
        val before = LocalLib.dump()
        I18n.set(I18n.ZH_CN)
        try {
            val tracks = listOf("夜航船" to "白鹭", "雨后的街角" to "林间", "风停在海边" to "南岸乐队", "Lament Rain" to "Ashrount", "晚风信箱" to "陈小树", "海盐汽水" to "七月")
                .mapIndexed { i, (n, a) -> Track("pe$i", n, a, "专辑", (186 + i * 17) * 1000L, "$base/c${i % 5}.png") }
            val l = LocalLib.create("周末晚上")
            LocalLib.add(l.id, tracks)
            LocalLib.update(l.id, "周末晚上", "开车回家路上听的，几首轻一点的歌。")
            LocalLib.setCover(l.id, pngs[5])
            val page = Page.Detail("lpl", l.id, "周末晚上")
            val rows = listOf(
                Playlist("r1", "SONG", 29, "$base/c0.png", mine = true, creator = "好奇猫a", creatorAvatar = "$base/c5.png"),
                Playlist("r2", "高能量的电子音乐", 26, "$base/c3.png", mine = true, creatorAvatar = "$base/c5.png"),
                Playlist("r3", "super iyowa time!", 72, "$base/c1.png", mine = false, creator = "遼猫猫", creatorAvatar = "$base/c2.png"),
            )
            data class Shot(val tag: String, val pal: Pal, val look: Int, val body: @androidx.compose.runtime.Composable () -> Unit)
            val shots = listOf(
                Shot("detail-dark", Dark, 1) { DetailPage(page) },
                Shot("detail-light", Light, 1) { DetailPage(page) },
                Shot("edit-dark", Dark, 1) { PlaylistEditView(page, onManage = {}) {} },
                Shot("edit-light", Light, 1) { PlaylistEditView(page, onManage = {}) {} },
                Shot("local-dark", Dark, 1) { LocalMusicPage() },
                Shot("local-light", Light, 1) { LocalMusicPage() },
                Shot("rows-dark", Dark, 1) {
                    Column(Modifier.padding(18.dp)) {
                        LikedCover(null, 56.dp)
                        rows.forEach { p -> ListRow({ PlaylistCover(p.cover, 56.dp, p.name, p.creatorAvatar) }, p.name, playlistMeta(p, "好奇猫a")) {} }
                        ListRow({ LocalMusicCover(56.dp) }, "本地音乐", "06 首") {}
                        ListRow({ IconCover(NIcons.localPhone, 56.dp, filled = true, iconSize = 28.dp) }, "本地音乐（手机）", "06 首") {}
                    }
                },
                Shot("rows-light", Light, 1) {
                    Column(Modifier.padding(18.dp)) {
                        rows.forEach { p -> ListRow({ PlaylistCover(p.cover, 56.dp, p.name, p.creatorAvatar) }, p.name, playlistMeta(p, "好奇猫a")) {} }
                        ListRow({ LocalMusicCover(56.dp) }, "本地音乐", "06 首") {}
                        ListRow({ IconCover(NIcons.localPhone, 56.dp, filled = true, iconSize = 28.dp) }, "本地音乐（手机）", "06 首") {}
                    }
                },
            )
            for (sh in shots) {
                Look.style = sh.look
                val nav = Nav()
                val dens = 2f
                val s = ImageComposeScene((412 * dens).toInt(), (892 * dens).toInt(), Density(dens)) {
                    CompositionLocalProvider(LocalPal provides sh.pal, LocalNav provides nav) {
                        Box(Modifier.fillMaxSize().background(sh.pal.page)) { sh.body() }
                    }
                }
                try {
                    s.pump(0, 1_600)
                    val img = s.render(1_616L * 1_000_000)
                    dir?.let { File(it, "pl-${sh.tag}.png").writeBytes(img.encodeToData(EncodedImageFormat.PNG)!!.bytes) }
                } finally { s.close() }
            }
        } finally {
            srv.stop(0); LocalLib.restore(before); I18n.set(keepLang); Look.style = keepLook
        }
    }
}
