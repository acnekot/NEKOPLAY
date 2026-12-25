package cc.catsuki.nekoplay

import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.awt.ComposeWindow
import androidx.compose.ui.unit.Density
import androidx.compose.ui.window.FrameWindowScope
import androidx.compose.ui.window.WindowState
import coil3.ImageLoader
import coil3.SingletonImageLoader
import coil3.network.okhttp.OkHttpNetworkFetcherFactory
import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.runBlocking
import org.jetbrains.skia.EncodedImageFormat
import org.jetbrains.skia.Paint
import org.jetbrains.skia.PaintMode
import org.jetbrains.skia.Rect
import org.jetbrains.skia.Surface
import java.io.File
import java.net.InetSocketAddress
import kotlin.random.Random
import kotlin.test.Test

/** 临时：电脑版几档留白出图，不进正式代码 */
class RoomShotTest {
    private val pals = listOf(
        listOf(0x22304F, 0xE8A87C, 0xF6E7CB), listOf(0x0F4C5C, 0xE36414, 0xFBE8D3), listOf(0x3D2C5E, 0xC06C84, 0xF8D7DA), listOf(0x1B4332, 0x95D5B2, 0xF1FAEE),
        listOf(0x9B2226, 0xEE9B00, 0xE9D8A6), listOf(0x264653, 0x2A9D8F, 0xE9C46A), listOf(0x1D3557, 0x457B9D, 0xF1FAEE), listOf(0x5F0F40, 0xFB8B24, 0xF5E6E8),
        listOf(0x2B2D42, 0x8D99AE, 0xEDF2F4), listOf(0x606C38, 0xDDA15E, 0xFEFAE0), listOf(0x355070, 0xEAAC8B, 0xE56B6F), listOf(0x073B4C, 0x118AB2, 0xFFD166),
    )

    /** 自己画的抽象封面，每张形状和配色不一样 */
    private fun cover(i: Int): ByteArray = Surface.makeRasterN32Premul(400, 400).run {
        val r = Random(i * 7919 + 3)
        val (a, b, c) = pals[i % pals.size].map { 0xFF000000.toInt() or it }
        for (y in 0 until 400 step 2) {
            val f = (y / 400f) * .7f
            fun ch(sh: Int) = (((a shr sh) and 255) + (((b shr sh) and 255) - ((a shr sh) and 255)) * f).toInt()
            canvas.drawRect(Rect.makeXYWH(0f, y.toFloat(), 400f, 2f), Paint().apply { color = (0xFF shl 24) or (ch(16) shl 16) or (ch(8) shl 8) or ch(0) })
        }
        when (i % 5) {
            0 -> { canvas.drawCircle(120f + r.nextInt(160), 150f, 90f, Paint().apply { color = c }); for (k in 0..6) canvas.drawRect(Rect.makeXYWH(0f, 260f + k * 22, 400f, 8f), Paint().apply { color = a }) }
            1 -> for (k in 0..7) canvas.drawCircle(200f, 400f, 380f - k * 46, Paint().apply { color = if (k % 2 == 0) b else c; mode = PaintMode.STROKE; strokeWidth = 18f })
            2 -> for (k in 0..11) canvas.drawRect(Rect.makeXYWH(30f + k * 29, 340f - r.nextInt(240), 16f, 400f), Paint().apply { color = if (k % 3 == 0) c else b })
            3 -> { canvas.drawRect(Rect.makeXYWH(60f, 60f, 200f, 280f), Paint().apply { color = b }); canvas.drawCircle(260f, 220f, 100f, Paint().apply { color = c }) }
            else -> for (x in 0..5) for (y in 0..5) if (r.nextInt(3) > 0) canvas.drawCircle(50f + x * 60, 50f + y * 60, 10f + r.nextInt(16), Paint().apply { color = if (r.nextBoolean()) b else c })
        }
        makeImageSnapshot().encodeToData(EncodedImageFormat.PNG)!!.bytes
    }

    private val names = listOf("风停在海边", "雨后的街角", "夜航船", "月台", "晚风信箱", "海盐汽水", "长夏", "旧唱片", "凌晨四点的便利店", "雾里", "归途", "Paper Lanterns", "城市夜晚", "慢车",
        "山的那一边", "玻璃晴朗", "Afterglow", "橘子灯", "一万次日落", "回声", "Slow Tide", "小镇邮差", "云端漫步", "候鸟")
    private val arts = listOf("南岸乐队", "林间", "白鹭", "木马街", "陈小树", "七月", "Mellow Harbor", "霓虹", "阿梨", "北站")

    private class UiThread : kotlinx.coroutines.CoroutineDispatcher() {
        private val tasks = java.util.concurrent.ConcurrentLinkedQueue<Runnable>()
        override fun dispatch(context: kotlin.coroutines.CoroutineContext, block: Runnable) { tasks += block }
        fun drain() { while (true) (tasks.poll() ?: return).run() }
    }

    @Test fun shots() {
        val out = File(System.getenv("SHOT_DIR") ?: return).apply { mkdirs() }
        TestEnv.init(); Boot.initFast()
        val pngs = List(24) { cover(it) }
        val srv = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
            createContext("/") { ex ->
                val i = ex.requestURI.path.filter { it.isDigit() }.toIntOrNull()?.let { it % pngs.size } ?: 0
                ex.responseHeaders.add("Content-Type", "image/png"); ex.sendResponseHeaders(200, pngs[i].size.toLong()); ex.responseBody.use { it.write(pngs[i]) }
            }
            start()
        }
        SingletonImageLoader.setUnsafe { ctx -> ImageLoader.Builder(ctx).components { add(OkHttpNetworkFetcherFactory()) }.build() }
        val base = "http://127.0.0.1:${srv.address.port}"
        I18n.set(I18n.ZH_CN)
        val src = runBlocking {
            Plugins.importAll("""
                // @id roomshot
                // @name 示例音源
                // @type source
                // @version 1.0.0
                // @api 4
                const B = '$base', N = ${org.json.JSONArray(names)}, A = ${org.json.JSONArray(arts)};
                const t = i => ({ id: 's' + i, title: N[i % N.length], artist: A[(i * 3) % A.length], album: '专辑', duration: (176 + (i * 37) % 130) * 1000, cover: B + '/c' + i + '.png' });
                const l = (n, o) => Array.from({ length: n }, (_, i) => t(i + (o || 0)));
                const p = (id, name, count, c, x) => Object.assign({ id, name, count, cover: B + '/c' + c + '.png', mine: true }, x || {});
                const mine = [p('p0', '我喜欢的音乐', 881, 3, { liked: true }), p('p1', '通勤路上', 48, 5), p('p2', '雨天专属', 36, 8), p('p3', '夜里写代码', 127, 11), p('p4', '周末慢慢听', 52, 14), p('p5', '老歌回放', 93, 17), p('p6', '跑步歌单', 40, 20), p('p7', '安静的早晨', 28, 23),
                  p('p8', '城市漫游', 64, 1, { mine: false, creator: '阿屿' }), p('p9', '器乐合集', 210, 6, { mine: false, creator: '木星来信' })];
                nk.register({
                  search(q, type) { return type === 'track' ? l(12, 3) : type === 'artist' ? A.slice(0, 3).map((n, i) => ({ id: 'a' + i, name: n, cover: B + '/c' + i + '.png', songs: 40, albums: 5 })) : []; }, stream() { return null; }, loginQr() { return null; }, loginCheck() { return null; },
                  account() { return { uid: '1', name: '示例用户', avatar: B + '/c7.png' }; },
                  user(id) { return { uid: id, name: '示例用户', avatar: B + '/c7.png', signature: '听歌的人', level: 8, follows: 42, fans: 17, listened: 23651, createDays: 2742 }; },
                  myPlaylists() { return mine; }, createPlaylist() { return 'x'; }, signin() { return { done: true, message: '' }; },
                  daily() { return l(24, 6); }, fm() { return l(3, 2); }, playlist(id) { return l(48, 1); },
                  artist(id) { return { name: '南岸乐队', cover: B + '/c4.png', desc: '四个人的乐队，写海边和夜晚。', songs: 64, albums: 9, tracks: l(20, 5) }; },
                  artistAlbums(id) { return { items: Array.from({ length: 9 }, (_, i) => ({ id: 'al' + i, name: N[(i * 5) % N.length], cover: B + '/c' + (i + 8) + '.png', count: 10, year: String(2015 + i) })), more: false }; },
                  toplists() { return [p('t1', '热歌榜', 100, 2), p('t2', '新歌榜', 100, 9), p('t3', '飙升榜', 100, 12), p('t4', '原创榜', 100, 16), p('t5', '电子榜', 50, 19), p('t6', '民谣榜', 50, 22), p('t7', '说唱榜', 50, 0)]; },
                  recPlaylists() { return [p('r1', '傍晚的海风', 60, 4), p('r2', '一个人的房间', 45, 10), p('r3', '公路旅行', 72, 13), p('r4', '雨声与钢琴', 38, 15), p('r5', '清晨六点', 31, 18), p('r6', '午后咖啡馆', 55, 21), p('r7', '夏夜电台', 66, 7)]; },
                  square() { return { items: [], more: false }; }, newAlbums() { return []; }, newSongs() { return l(10); },
                });
            """.trimIndent()).also { it.start() }
        }
        val pid = src.id
        val pls = runBlocking { Plugins.myPlaylists(pid) }
        val daily = runBlocking { SourceApi.daily() }
        val list = runBlocking { Plugins.playlistTracks(pls[1].id) }
        val scope = object : FrameWindowScope { override val window: ComposeWindow get() = error("出图时没有窗口") }
        val win = WindowState()
        val layout = HomeLayout.items.toList()
        fun data() {
            Store.profile.value = Profile(Plugins.wrap(pid, "1"), "示例用户", "$base/c7.png")
            PluginStore.accounts.value = mapOf(pid to "示例用户"); PluginStore.playlists.value = mapOf(pid to pls)
            Store.daily.value = daily; Store.recents.value = list.drop(9).take(20); Store.playlists.value = pls
            Engine.state.value = PlayState(list, 2, playing = true); Engine.position.value = 71_000L
        }
        val lv = System.getenv("SHOT_LV")!!.toInt()
        val shots = buildList {
            add(Triple("settings", 1280, 800))
        }
        try {
            for ((pg, w, h) in shots) {
                ThemePref.set(2); AppTheme.set(when (pg) { "spotify" -> 2; "ytm" -> 3; else -> 0 }); data(); UiPref.room = lv
                HomeLayout.items.clear()
                HomeLayout.items += if (pg == "home2") layout.map { it.first to (it.first in setOf("discover", "foryou", "collections", "charts")) } else layout
                val d = if (w == 1920) 1f else 1.5f
                val th = UiThread()
                val s = ImageComposeScene((w * d).toInt(), (h * d).toInt(), Density(d), th) { NekoTheme { Root(chrome = { scope.TitleBar(win) {} }) } }
                try {
                    var t = 0L
                    fun pump(ms: Long) { val end = t + ms; while (t < end) { th.drain(); s.render(t * 1_000_000).close(); Thread.sleep(10); t += 32 } }
                    pump(300)
                    if (Onboard.showing) Onboard.finish()
                    val nav = Keys.nav!!
                    nav.stack.clear(); nav.tab = if (pg == "library") 1 else 0
                    when (pg) {
                        "detail" -> nav.push(Page.Detail("pl", pls[1].id, pls[1].name, pls[1].cover))
                        "artist" -> nav.push(Page.Artist(Plugins.wrap(pid, "a1"), "南岸乐队"))
                        "search" -> { nav.push(Page.Search); pump(300); SearchBus.query = "风" }
                        "user" -> nav.push(Page.User(Plugins.wrap(pid, "1"), "示例用户"))
                        "settings" -> { nav.push(Page.Settings); nav.push(Page.SetSub("look")) }
                    }
                    data(); pump(2_500)
                    val at = androidx.compose.ui.geometry.Offset(700f * d, 500f * d)
                    repeat(27) { s.sendPointerEvent(androidx.compose.ui.input.pointer.PointerEventType.Scroll, at, scrollDelta = androidx.compose.ui.geometry.Offset(0f, 1f), timeMillis = t); pump(100) }
                    pump(500); nav.toast = null; pump(900)
                    val name = "$pg-$w-$lv"
                    s.render(t * 1_000_000).use { img -> File(out, "$name.webp").writeBytes(img.encodeToData(EncodedImageFormat.WEBP, 94)!!.bytes) }
                } finally { s.close() }
            }
        } finally { srv.stop(0); AppTheme.set(0) }
    }
}
