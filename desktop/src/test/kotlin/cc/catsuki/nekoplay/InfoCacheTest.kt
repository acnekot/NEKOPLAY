package cc.catsuki.nekoplay

import androidx.compose.ui.ImageComposeScene
import coil3.ImageLoader
import coil3.PlatformContext
import coil3.network.okhttp.OkHttpNetworkFetcherFactory
import coil3.request.ErrorResult
import coil3.request.ImageRequest
import coil3.request.SuccessResult
import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.jetbrains.skia.EncodedImageFormat
import org.jetbrains.skia.Surface
import java.io.File
import java.net.InetSocketAddress
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** 资料缓存：断网、网慢时照样显示上次的内容；换账号、退出登录后不留给下一个人看 */
class InfoCacheTest {
    private val pid = "_infocache"
    private lateinit var src: JsSource
    private val root get() = File(Plat.impl.filesDir, "cache/info/$pid")
    private val keepRetry = netRetryDelay
    private val keepNet = PluginLife.network.value

    @BeforeTest fun setUp() = runBlocking {
        TestEnv.init(); Store.init()
        src = Plugins.importAll(
            """
            // @id $pid
            // @name 测试音源
            // @version 1.0.0
            // @permissions storage
            let uid = '1', mode = 'ok', empty = false, calls = 0;
            const net = async (v) => { calls++; if (mode === 'bad') throw new Error('网络错误'); if (mode === 'slow') await new Promise(() => {}); return v; };
            const song = (id) => ({ id, title: '歌' + id + '-' + uid, artist: '甲', album: '专辑', duration: 1000 });
            nk.register({
              set(k, v) { if (k === 'uid') uid = v; if (k === 'mode') mode = v; if (k === 'empty') empty = v; },
              calls() { return calls; },
              search() { return net([song('s')]); }, stream() { return net({ url: 'https://x.test/a.mp3' }); }, logout() {},
              setCookie() { return net({ token: 'secret' }); }, loginQr() { return net({ key: 'secret' }); },
              messageThreads() { return net({ items: [{ uid: '9', name: '乙', text: '私信内容' }] }); },
              account() { return uid === '' ? null : net({ uid, name: '用户' + uid, avatar: '' }); },
              user(id) { return net({ uid: id, name: '用户' + id, signature: '签名', level: 7, follows: 3, fans: 4 }); },
              myPlaylists() { return net([{ id: 'L' + uid, name: '我喜欢', count: 2, liked: true, mine: true }, { id: 'P' + uid, name: '歌单' + uid, count: 1, mine: true }]); },
              playlist(id) { return net([song('1'), song('2')]); },
              daily() { return net([song('d1'), song('d2')]); },
              subAlbums() { return net(empty ? [] : [{ id: 'a1', name: '收藏的专辑', count: 9 }]); },
              square(cat, offset) { return net({ items: Array.from({ length: 3 }, (_, i) => ({ id: 'q' + (offset + i), name: '广场' + (offset + i) })), more: offset < 6 }); },
            });
            """.trimIndent(),
        )
        Plugins.preferredHomeId = { pid }
        Plugins.awaitRefresh(); PluginStore.refresh().join()
        InfoCache.wipe(pid); settle()
        PluginStore.refresh().join(); Store.refreshAll().join(); settle()
    }

    @AfterTest fun tearDown() {
        netRetryDelay = keepRetry
        PluginLife.network.value = keepNet
        runBlocking { PluginStore.drop(pid).join(); Plugins.delete(pid); Plugins.awaitRefresh(); settle() }
        Plugins.preferredHomeId = { "" }
        PageMemo.clear()
    }

    private suspend fun settle() { InfoCache.awaitWrites(); Store.awaitWrites() }
    private suspend fun set(k: String, v: Any) { src.call("set", k, v) }

    /** 当作关掉应用再打开：内存里的都没了，只剩存在本机的 */
    private suspend fun restart() {
        // 关闭在后台做，要等它关完：不等的话可能晚于后面的 start 和 set，脚本又从头跑一遍，刚设的账号和断网都没了
        PageMemo.clear(); src.close().join()
        Store.profile.value = null; Store.playlists.value = emptyList(); Store.daily.value = emptyList()
        Store.init()
    }

    private fun files() = root.listFiles().orEmpty().map { it.name.substringBeforeLast('_') }.toSet()

    @Test fun offlineRestartShowsEverythingSeenBefore() = runBlocking<Unit> {
        val uid = "@$pid:1"
        val me = SourceApi.user(uid)
        val albums = SourceApi.subAlbums()
        settle()
        restart()
        // 断网：脚本没跑起来，也不联网，直接有内容
        assertEquals(me, InfoCache.saved { SourceApi.user(uid) })
        assertEquals(albums, InfoCache.saved { SourceApi.subAlbums() })
        assertTrue(!src.isRunning, "看存下的内容不该启动脚本")
        src.start(); set("mode", "bad")
        Store.refreshAll().join()
        assertEquals("用户1", Store.profile.value?.name)
        assertEquals(listOf("@$pid:L1", "@$pid:P1"), Store.playlists.value.map { it.id })
        assertEquals(listOf("歌d1-1", "歌d2-1"), Store.daily.value.map { it.title })
        assertEquals(listOf("歌1-1", "歌2-1"), Store.cachedTracks("@$pid:L1")?.map { it.title }, "歌单里的歌（文件名里有冒号，Windows 上以前存不下来）")
        // 没看过的不编造
        assertNull(InfoCache.saved { SourceApi.user("@$pid:404") })
        // 要一次结果的操作：联网拿不到就用存下的
        assertEquals(me, InfoCache.orSaved { SourceApi.user(uid) })
    }

    /** 网很慢（一直没回来）和断网：重开后的页面都马上有内容，刷新失败不换成空的 */
    @Test fun pagesShowSavedContentOnBadNetwork() = runBlocking<Unit> {
        SourceApi.subAlbums(); settle()
        for (mode in listOf("slow", "bad")) {
            restart(); src.start(); set("mode", mode)
            var seen: List<Album>? = null
            var failed = 0
            val s = ImageComposeScene(100, 100) {
                val v = rememberPageData<List<Album>>(srcKey("subAlbums"), { _, had -> failed++; assertTrue(had, "已经有存下的内容了"); null }) { SourceApi.subAlbums() }.value
                seen = v
            }
            try {
                withTimeout(10_000) { while (seen == null || (mode == "bad" && failed == 0)) { s.render(System.nanoTime()); delay(16) } }
                repeat(5) { s.render(System.nanoTime()); delay(16) }
                assertEquals(listOf("收藏的专辑"), seen?.map { it.name }, mode)
            } finally { s.close() }
        }
    }

    @Test fun refreshesByItselfWhenTheNetworkComesBack() = runBlocking<Unit> {
        netRetryDelay = { 60_000L }
        PluginLife.network.value = PluginLife.Net(false, "none")
        set("mode", "bad")
        val got = ArrayList<Pair<Int, Boolean>>()
        val job = launch { keepFresh({ got.isNotEmpty() }, { SourceApi.subAlbums() }, {}) { v, fresh -> got += v.size to fresh } }
        delay(300)
        assertTrue(got.none { it.second }, "还断着网")
        set("mode", "ok")
        PluginLife.network.value = PluginLife.Net(true, "wifi", "w1")
        withTimeout(5_000) { job.join() }
        assertEquals(1 to true, got.last())
        // 连着网但很差：按时间再试
        netRetryDelay = { 50L }
        set("mode", "bad"); got.clear(); got += 0 to false
        val again = launch { keepFresh({ true }, { SourceApi.subAlbums() }, {}) { v, fresh -> got += v.size to fresh } }
        delay(200); set("mode", "ok")
        withTimeout(5_000) { again.join() }
        assertEquals(1 to true, got.last())
    }

    @Test fun pagedListReplacesSavedFirstPageThenGoesOn() = runBlocking<Unit> {
        val load = { PagedList<Playlist>({ it.id }) { SourceApi.square("全部", it) } }
        load().open(); settle()
        set("mode", "bad")
        val p = load()
        netRetryDelay = { 50L }
        val job = launch { p.open() }
        withTimeout(5_000) { while (p.err == null) delay(5) }
        assertEquals(listOf("广场0", "广场1", "广场2"), p.list.map { it.name })
        set("mode", "ok")
        withTimeout(5_000) { job.join() }
        assertNull(p.err); assertTrue(p.more)
        p.next(); p.next(); p.next()
        assertEquals((0..8).map { "广场$it" }, p.list.map { it.name })
        assertTrue(!p.more)
        assertEquals(1, root.listFiles()!!.count { it.name.startsWith("square_") }, "翻页的只存第一页")
    }

    @Test fun anotherAccountNeverSeesTheOldOne() = runBlocking<Unit> {
        SourceApi.subAlbums(); Store.tracksOf("@$pid:P1"); settle()
        val gen = InfoCache.gen
        PageMemo.put("x", "旧账号")
        set("uid", "2"); set("mode", "ok")
        PluginStore.refresh().join()
        assertTrue(InfoCache.gen > gen)
        assertNull(PageMemo.peek<String>("x"), "内存里的也作废")
        assertNull(InfoCache.saved { SourceApi.subAlbums() })
        assertNull(Store.cachedTracks("@$pid:P1"))
        assertTrue(Store.playlists.value.isEmpty() && Store.daily.value.isEmpty() && Store.likedIds.value.none { it.startsWith("@$pid") })
        Store.refreshAll().join(); settle()
        assertEquals("用户2", Store.profile.value?.name)
        restart(); src.start(); set("mode", "bad"); Store.refreshAll().join()
        assertEquals(listOf("@$pid:L2", "@$pid:P2"), Store.playlists.value.map { it.id })
    }

    /** 换账号那一刻还没回来的请求：结果不能存到新账号名下 */
    @Test fun lateResultsOfTheOldAccountAreDropped() = runBlocking<Unit> {
        val before = InfoCache.epoch(pid)
        InfoCache.wipe(pid)
        InfoCache.note(pid, before, "subAlbums", org.json.JSONArray(), """[{"id":"old","name":"旧账号的"}]"""); settle()
        assertNull(InfoCache.saved { SourceApi.subAlbums() })
    }

    @Test fun signingOutClearsAndExpiryHides() = runBlocking<Unit> {
        SourceApi.subAlbums(); SourceApi.user("@$pid:1"); settle()
        // 登录过期：账号自己的内容不显示，但先留着，同一个人登回来还在
        set("uid", ""); PluginStore.refresh().join()
        assertNull(InfoCache.saved { SourceApi.subAlbums() })
        set("uid", "1"); PluginStore.refresh().join()
        assertEquals(1, InfoCache.saved { SourceApi.subAlbums() }?.size)
        // 主动退出：全清
        set("uid", ""); Store.logout().join(); settle()
        assertNull(Store.profile.value); assertTrue(Store.playlists.value.isEmpty() && Store.daily.value.isEmpty())
        assertNull(InfoCache.saved { SourceApi.user("@$pid:1") })
        assertEquals(emptySet(), files() - "owner")
        assertTrue(File(Plat.impl.filesDir, "cache").listFiles().orEmpty().none { it.name.startsWith("pl_") && pid in it.name })
    }

    @Test fun onlyListedContentIsStored() = runBlocking<Unit> {
        src.call("setCookie", "MUSIC_U=secret"); src.call("loginQr"); src.call("messageThreads", 0, 30); src.call("search", "词", "track", 1); src.call("stream", "1", 0)
        settle()
        assertTrue(files().none { it in setOf("setCookie", "loginQr", "messageThreads", "search", "stream") }, "${files()}")
        assertTrue(root.listFiles()!!.none { "secret" in it.readText() || "私信" in it.readText() })
    }

    @Test fun oneSuspiciousEmptyResultDoesNotWipeTheSavedOne() = runBlocking<Unit> {
        SourceApi.subAlbums(); settle()
        set("empty", true)
        SourceApi.subAlbums(); settle()
        assertEquals(1, InfoCache.saved { SourceApi.subAlbums() }?.size, "有的插件没连上网时给空列表")
        SourceApi.subAlbums(); settle()
        assertEquals(0, InfoCache.saved { SourceApi.subAlbums() }?.size, "再问一次还是空的就是真的空了")
    }

    @Test fun oldestGoesFirstOverTheLimit() {
        val dir = File(Plat.impl.filesDir, "trim-test").apply { deleteRecursively(); mkdirs() }
        try {
            val fs = (0 until 10).map { i -> File(dir, "$i").apply { writeText("x".repeat(100)); setLastModified(1_000_000L + i * 10_000) } }
            InfoCache.trimOldest(fs, 1000, 10); assertEquals(10, dir.list()!!.size)
            InfoCache.trimOldest(fs, 750, 10); assertEquals((3..9).map { "$it" }, dir.list()!!.sorted())
            InfoCache.trimOldest(fs.filter { it.exists() }, 750, 2); assertEquals(listOf("8", "9"), dir.list()!!.sorted())
        } finally { dir.deleteRecursively() }
    }

    /** 播放页的大图存过，断网后别处要小图：用大图顶上；反过来也行 */
    @Test fun coverOfAnotherSizeStandsInWhenOffline() = runBlocking<Unit> {
        val png = Surface.makeRasterN32Premul(32, 32).run { canvas.clear(0xFFE0402A.toInt()); makeImageSnapshot().encodeToData(EncodedImageFormat.PNG)!!.bytes }
        val srv = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
            createContext("/") { ex -> ex.sendResponseHeaders(200, png.size.toLong()); ex.responseBody.use { it.write(png) } }
            start()
        }
        val dir = File(Plat.impl.filesDir, "cover-test").apply { deleteRecursively() }
        val keepDisk = Covers.disk
        // 域名规则不收本机地址，测试里直接造一条
        MediaHeaders.override = listOf(MediaHeaders.Rule(listOf("127.0.0.1"), emptyMap(), MediaHeaders.Image(null, null, "param={s}y{s}", null, listOf(160, 768), true)))
        val loader = ImageLoader.Builder(PlatformContext.INSTANCE).diskCache { Covers.diskCache(dir, songs = false) }
            .components { add(Covers.fallback); add(OkHttpNetworkFetcherFactory()) }.build()
        suspend fun get(url: String) = loader.execute(ImageRequest.Builder(PlatformContext.INSTANCE).data(url).build())
        try {
            val base = "http://127.0.0.1:${srv.address.port}"
            assertIs<SuccessResult>(get(img("$base/a.png", 768)!!))
            assertIs<SuccessResult>(get(img("$base/b.png", 100)!!))
            srv.stop(0)
            loader.memoryCache?.clear()
            assertIs<SuccessResult>(get(img("$base/a.png", 100)!!), "小图没存过，用存过的大图")
            assertIs<SuccessResult>(get(img("$base/b.png", 768)!!), "大图没存过，用存过的小图")
            assertIs<ErrorResult>(get(img("$base/c.png", 768)!!))
            assertTrue(Covers.bytes("$base/a.png", 64)!!.isNotEmpty(), "取色也用存下的")
            assertNull(Covers.bytes("$base/c.png", 64))
        } finally {
            srv.stop(0); MediaHeaders.override = null; loader.shutdown(); Covers.disk = keepDisk; dir.deleteRecursively()
        }
    }

    @Test fun cacheAddsUpToTwoGigabytes() {
        assertEquals(2L shl 30, Covers.TOTAL)
        assertTrue(Covers.limit(songs = true) in (800L shl 20)..(1L shl 30) && Covers.limit(songs = true) + Covers.SONGS <= Covers.TOTAL)
        assertTrue(Covers.limit(songs = false) in (1800L shl 20)..Covers.TOTAL)
    }
}
