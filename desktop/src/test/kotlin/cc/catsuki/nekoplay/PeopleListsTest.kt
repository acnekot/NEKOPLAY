package cc.catsuki.nekoplay

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Density
import coil3.ImageLoader
import coil3.SingletonImageLoader
import coil3.network.okhttp.OkHttpNetworkFetcherFactory
import com.sun.net.httpserver.HttpServer
import org.jetbrains.skia.EncodedImageFormat
import org.jetbrains.skia.Paint
import org.jetbrains.skia.Surface
import org.json.JSONObject
import java.io.File
import java.net.InetSocketAddress
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** 用户主页的关注 / 粉丝 / 歌单列表和歌手 404 页：判定、解析、几种画面能画出来（设了 SHOT_DIR 时存图） */
class PeopleListsTest {
    private val keepArtist = artistPageFetch
    private val keepUser = userPageFetch
    private val keepPls = userPlsFetch
    private val keepFollows = followsFetch
    private val keepCaps = followListCaps

    @AfterTest fun tearDown() {
        artistPageFetch = keepArtist; userPageFetch = keepUser; userPlsFetch = keepPls; followsFetch = keepFollows; followListCaps = keepCaps
        PageMemo.clear()
    }

    @Test fun goneOnlyWhenTheArtistIsMissing() {
        assertTrue(artistGone(GoneError("没有这位歌手")), "插件返回 null")
        assertTrue(artistGone(SourceError("接口错误（404）")), "老版本网易云插件：接口返回 404")
        assertTrue(artistGone(SourceError("没有找到这位歌手")))
        assertTrue(artistGone(SourceError("Artist not found")))
        assertFalse(artistGone(SourceError("被网易云风控拦截（-460），稍后再试")), "风控是这次没查成")
        assertFalse(artistGone(SourceError("网易云服务返回 502")))
        assertFalse(artistGone(SourceError("需要「网易云音乐」插件：到 设置 → 插件 导入或打开", ErrCode.NOT_FOUND)), "插件没装不是歌手不存在")
        assertFalse(artistGone(java.io.IOException("timeout 404ms")))
        assertFalse(artistGone(SourceError("第 1404 行出错")), "数字里带 404 不算")
    }

    @Test fun parsesFollowItems() {
        val u = Plugins.followOf("netease", JSONObject("""{"uid":"43745724","name":"华晨宇yu","avatar":"https://p1.music.126.net/a.jpg","signature":""}"""))
        assertEquals(FollowItem("43745724", "华晨宇yu", "https://p1.music.126.net/a.jpg", "", false), u)
        val a = Plugins.followOf("soundcloud", JSONObject("""{"kind":"artist","id":12,"name":"Ashrount","cover":"https://x/y.jpg"}"""))
        assertEquals(FollowItem("@soundcloud:12", "Ashrount", "https://x/y.jpg", "", true), a)
        val fallback = Plugins.followOf("netease", JSONObject("""{"id":"7","name":"只写了 id"}"""))
        assertEquals("7", fallback.id, "没有 uid 时用 id")
    }

    @Test fun peopleCountIsTranslated() {
        TestEnv.init()
        val keep = Plat.prefs("ui").getString("lang", I18n.AUTO) ?: I18n.AUTO
        try {
            I18n.set(I18n.EN); assertEquals("12 people", tr("12 位")); assertEquals("Following", tr("正在关注"))
            I18n.set(I18n.JA); assertEquals("12 人", tr("12 位"))
        } finally { I18n.set(keep) }
    }

    private fun avatarPng(a: Int): ByteArray = Surface.makeRasterN32Premul(200, 200).run {
        canvas.clear((0xFF shl 24) or a)
        canvas.drawCircle(100f, 80f, 42f, Paint().apply { color = 0x66FFFFFF })
        canvas.drawCircle(100f, 210f, 80f, Paint().apply { color = 0x55FFFFFF })
        makeImageSnapshot().encodeToData(EncodedImageFormat.PNG)!!.bytes
    }

    @Test fun screensRender() {
        TestEnv.init()
        val dir = System.getenv("SHOT_DIR")?.let { File(it).apply { mkdirs() } }
        val pngs = listOf(0xE2556B, 0x1E8FD8, 0xF2A541, 0x2BB673, 0x8E5BD8, 0x3A3F58, 0xC2412D, 0x1D4E89).map(::avatarPng)
        val srv = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
            createContext("/") { ex ->
                val i = ex.requestURI.path.filter { it.isDigit() }.toIntOrNull()?.coerceIn(0, pngs.lastIndex) ?: 0
                ex.responseHeaders.add("Content-Type", "image/png"); ex.sendResponseHeaders(200, pngs[i].size.toLong()); ex.responseBody.use { it.write(pngs[i]) }
            }
            start()
        }
        SingletonImageLoader.setUnsafe { ctx -> ImageLoader.Builder(ctx).components { add(OkHttpNetworkFetcherFactory()) }.build() }
        val base = "http://127.0.0.1:${srv.address.port}"
        val names = listOf("白鹭" to "今天也在听歌", "南岸乐队" to "", "林间" to "写歌的人", "Ashrount" to "", "陈小树" to "晚风信箱主理人", "七月" to "海盐汽水", "雨后的街角" to "", "夜航船" to "")
        val people = names.mapIndexed { i, (n, s) -> FollowItem("${1000 + i}", n, "$base/a$i.png", s, artist = i == 1) }
        followsFetch = { pg, offset, _ -> FollowChunk(if (offset == 0) (if (pg.fans) people.reversed() else people) else emptyList(), false) }
        followListCaps = { true to true }
        userPageFetch = { uid -> User(uid, "好奇猫a", "$base/a4.png", null, "听歌、写代码", 9, 12034, 86, 342) }
        val pls = listOf(Playlist("p0", "好奇猫a喜欢的音乐", 812, "$base/a0.png", liked = true),
            Playlist("p1", "写代码时听", 64, "$base/a1.png"), Playlist("p2", "通勤路上", 37, "$base/a2.png"), Playlist("p3", "深夜电台", 21, "$base/a3.png"),
            Playlist("p4", "华语金曲 100 首", 100, "$base/a5.png", mine = false), Playlist("p5", "城市流行精选", 58, "$base/a6.png", mine = false))
        userPlsFetch = { pls }
        artistPageFetch = { throw GoneError("没有这位歌手") }
        val keepLang = Plat.prefs("ui").getString("lang", I18n.AUTO) ?: I18n.AUTO
        I18n.set(I18n.ZH_CN)
        data class Shot(val tag: String, val pal: Pal, val page: @Composable () -> Unit)
        val shots = listOf(
            Shot("user-dark", Dark) { UserPage(Page.User("42", "好奇猫a")) },
            Shot("follows-dark", Dark) { FollowsPage(Page.Follows("42", "好奇猫a", false, 86)) },
            Shot("fans-light", Light) { FollowsPage(Page.Follows("42", "好奇猫a", true, 342)) },
            Shot("playlists-dark", Dark) { UserPlaylistsPage(Page.Playlists("user", "42", "TA 的歌单")) },
            Shot("playlists-light", Light) { UserPlaylistsPage(Page.Playlists("user", "42", "TA 的歌单")) },
            Shot("artist404-dark", Dark) { ArtistPage(Page.Artist("999999999", "不存在的歌手")) },
            Shot("artist404-light", Light) { ArtistPage(Page.Artist("999999999", "不存在的歌手")) },
        )
        try {
            for (sh in shots) {
                val nav = Nav()
                val dens = 2f
                val s = ImageComposeScene((412 * dens).toInt(), (892 * dens).toInt(), Density(dens)) {
                    CompositionLocalProvider(LocalPal provides sh.pal, LocalNav provides nav) {
                        Box(Modifier.fillMaxSize().background(sh.pal.page)) { sh.page() }
                    }
                }
                try {
                    var t = 0L
                    while (t <= 1_600) { s.render(t * 1_000_000); Thread.sleep(16); t += 16 }
                    val img = s.render(t * 1_000_000)
                    dir?.let { File(it, "${sh.tag}.png").writeBytes(img.encodeToData(EncodedImageFormat.PNG)!!.bytes) }
                } finally { s.close() }
            }
        } finally { srv.stop(0); I18n.set(keepLang) }
    }
}
