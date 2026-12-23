package cc.catsuki.nekoplay

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Density
import coil3.ImageLoader
import coil3.SingletonImageLoader
import coil3.network.okhttp.OkHttpNetworkFetcherFactory
import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.runBlocking
import org.jetbrains.skia.EncodedImageFormat
import org.jetbrains.skia.Paint
import org.jetbrains.skia.Surface
import java.io.File
import java.net.InetSocketAddress
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** 搜索综合页：不选类型时几类一起搜、分区列出（设了 SHOT_DIR 时存图） */
class SearchAggTest {
    private val keepKey = SearchSource.key

    @AfterTest fun tearDown() { SearchSource.key = keepKey; SearchBus.query = null; Plugins.delete("searchagg") }

    private fun script(base: String) = """
        // @id searchagg
        // @name 测试音源
        // @version 1.0.0
        // @api 4
        // @search track,artist,album,playlist,user,lyric
        const asked = [];
        const pic = (i) => '$base/c' + i + '.png';
        const data = {
          track: [['夏夜晚风', '南岸乐队', '海边的夏天'], ['夏夜的信', '林间', '慢慢写'], ['夏夜·Live', '南岸乐队', '巡演现场'],
                  ['夏夜漫游', '七月', '城市夜行'], ['那个夏夜', '陈小树', '旧时光'], ['夏夜繁星', '夜航船', '星图']]
                 .map(([t, a, al], i) => ({ id: 't' + i, title: t, artist: a, album: al, duration: 200000 + i * 7000, cover: pic(i) })),
          artist: [['南岸乐队', 86, 7], ['夏夜', 12, 2], ['夏夜电台', 40, 3], ['夏至', 9, 1]].map(([n, s, a], i) => ({ id: 'r' + i, name: n, songs: s, albums: a, cover: pic(i + 2) })),
          album: [['夏夜', '南岸乐队', '2024'], ['夏夜漫游', '七月', '2023'], ['夏夜 EP', '林间', '2021'], ['仲夏']].map(([n, a, y], i) => ({ id: 'a' + i, name: n, artist: a || '', year: y || '', cover: pic(i + 4) })),
          playlist: [['夏夜里听的歌', 48], ['夏夜骑行', 32], ['夏夜 · 助眠', 25], ['夏天的尾巴', 60]].map(([n, c], i) => ({ id: 'p' + i, name: n, count: c, cover: pic(i + 1) })),
          user: [['夏夜不睡', '晚风信箱主理人'], ['夏夜晚风吹', '']].map(([n, s], i) => ({ uid: 'u' + i, name: n, signature: s, avatar: pic(i + 6) })),
        };
        nk.register({
          search(q, type, page) { asked.push(type); return { items: page > 1 ? [] : (data[type] || []) }; },
          asked() { return asked.slice().sort(); },
        });
    """.trimIndent()

    private fun png(a: Int): ByteArray = Surface.makeRasterN32Premul(200, 200).run {
        canvas.clear((0xFF shl 24) or a)
        canvas.drawCircle(100f, 100f, 56f, Paint().apply { color = 0x55FFFFFF })
        makeImageSnapshot().encodeToData(EncodedImageFormat.PNG)!!.bytes
    }

    @Test fun allKindsAreSearchedTogether() {
        TestEnv.init()
        val dir = System.getenv("SHOT_DIR")?.let { File(it).apply { mkdirs() } }
        val pngs = listOf(0xE2556B, 0x1E8FD8, 0xF2A541, 0x2BB673, 0x8E5BD8, 0x3A3F58, 0xC2412D, 0x1D4E89).map(::png)
        val srv = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
            createContext("/") { ex ->
                val i = ex.requestURI.path.filter { it.isDigit() }.toIntOrNull()?.coerceIn(0, pngs.lastIndex) ?: 0
                ex.responseHeaders.add("Content-Type", "image/png"); ex.sendResponseHeaders(200, pngs[i].size.toLong()); ex.responseBody.use { it.write(pngs[i]) }
            }
            start()
        }
        SingletonImageLoader.setUnsafe { ctx -> ImageLoader.Builder(ctx).components { add(OkHttpNetworkFetcherFactory()) }.build() }
        val src = runBlocking { Plugins.importAll(script("http://127.0.0.1:${srv.address.port}")) }
        assertTrue("artist" in src.searchTypes && "user" in src.searchTypes)
        val keepLang = Plat.prefs("ui").getString("lang", I18n.AUTO) ?: I18n.AUTO
        I18n.set(I18n.ZH_CN)
        try {
            for ((tag, pal) in listOf("search-all-dark" to Dark, "search-all-light" to Light)) {
                SearchSource.key = "searchagg"
                SearchBus.query = "夏夜"
                val nav = Nav()
                val dens = 2f
                val s = ImageComposeScene((412 * dens).toInt(), (892 * dens).toInt(), Density(dens)) {
                    CompositionLocalProvider(LocalPal provides pal, LocalNav provides nav) {
                        Box(Modifier.fillMaxSize().background(pal.page)) { SearchPage() }
                    }
                }
                try {
                    var t = 0L
                    while (t <= 2_400) { s.render(t * 1_000_000); Thread.sleep(16); t += 16 }
                    val img = s.render(t * 1_000_000)
                    dir?.let { File(it, "$tag.png").writeBytes(img.encodeToData(EncodedImageFormat.PNG)!!.bytes) }
                } finally { s.close() }
            }
            // 综合页把声明的几类都搜了一遍（歌词不算在综合里），没有翻页
            val asked = runBlocking { src.call("asked") }.toString()
            assertEquals("""["album","album","artist","artist","playlist","playlist","track","track","user","user"]""", asked.replace(" ", ""))
        } finally { srv.stop(0); I18n.set(keepLang) }
    }
}
