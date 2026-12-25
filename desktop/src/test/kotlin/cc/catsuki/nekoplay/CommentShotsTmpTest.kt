package cc.catsuki.nekoplay

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.toComposeImageBitmap
import androidx.compose.ui.unit.Density
import coil3.ImageLoader
import coil3.SingletonImageLoader
import coil3.network.okhttp.OkHttpNetworkFetcherFactory
import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.runBlocking
import org.jetbrains.skia.Canvas
import org.jetbrains.skia.EncodedImageFormat
import org.jetbrains.skia.GradientStyle
import org.jetbrains.skia.Paint
import org.jetbrains.skia.Shader
import org.jetbrains.skia.Surface
import java.io.File
import java.net.InetSocketAddress
import kotlin.test.Test

class CommentShotsTmpTest {
    private val dir = System.getenv("SHOT_DIR")?.let { File(it).apply { mkdirs() } }
    private var clock = 0L
    private fun ImageComposeScene.pump(ms: Long) { val to = clock + ms; while (clock <= to) { render(clock * 1_000_000).close(); Thread.sleep(10); clock += 16 } }
    private fun ImageComposeScene.save(n: String) = render(clock * 1_000_000).use { File(dir, "$n.png").writeBytes(it.encodeToData(EncodedImageFormat.PNG)!!.bytes) }
    private fun make(w: Int, h: Int, draw: (Canvas) -> Unit) = Surface.makeRasterN32Premul(w, h).run { draw(canvas); makeImageSnapshot() }
    private fun fill(c: Int) = Paint().apply { color = c; isAntiAlias = true }
    private fun grad(y0: Float, y1: Float, vararg c: Int) = Paint().apply { shader = Shader.makeLinearGradient(0f, y0, 0f, y1, c, null, GradientStyle.DEFAULT) }

    /** 偏亮的海边 */
    private fun beach() = make(900, 1600) { k ->
        k.drawRect(org.jetbrains.skia.Rect.makeWH(900f, 900f), grad(0f, 900f, 0xFF9FD8F5.toInt(), 0xFFFFF4DC.toInt()))
        k.drawCircle(660f, 330f, 110f, fill(0xFFFFFFFF.toInt()))
        for ((x, y, r) in listOf(Triple(150f, 300f, 70f), Triple(230f, 270f, 90f), Triple(320f, 310f, 66f), Triple(520f, 560f, 60f), Triple(600f, 540f, 76f))) k.drawCircle(x, y, r, fill(0xE6FFFFFF.toInt()))
        k.drawRect(org.jetbrains.skia.Rect.makeXYWH(0f, 900f, 900f, 330f), grad(900f, 1230f, 0xFF4FC3D9.toInt(), 0xFFBDEFEA.toInt()))
        k.drawRect(org.jetbrains.skia.Rect.makeXYWH(0f, 1230f, 900f, 370f), grad(1230f, 1600f, 0xFFFFF1CF.toInt(), 0xFFF3D9A4.toInt()))
    }.toComposeImageBitmap()
    private fun night() = make(900, 1600) { k ->
        k.drawRect(org.jetbrains.skia.Rect.makeWH(900f, 1600f), grad(0f, 1600f, 0xFF05070F.toInt(), 0xFF1B2140.toInt()))
        for (i in 0 until 160) k.drawCircle((i * 137 % 900).toFloat(), (i * 223 % 1100).toFloat(), 2f + i % 3, fill(0xFFFFFFFF.toInt()))
    }.toComposeImageBitmap()

    private val server by lazy {
        val av = listOf(0xE2556B, 0x1E8FD8, 0xF2A541, 0x2BB673, 0x8E5BD8, 0x14B8A6).map { rgb ->
            make(96, 96) { it.clear((0xFF shl 24) or rgb); it.drawCircle(48f, 38f, 18f, fill(0x99FFFFFF.toInt())); it.drawCircle(48f, 92f, 32f, fill(0x99FFFFFF.toInt())) }.encodeToData(EncodedImageFormat.PNG)!!.bytes
        }
        val cover = make(300, 300) { it.clear(0xFFFFC83D.toInt()); it.drawCircle(150f, 150f, 90f, fill(0xFFFFE9A8.toInt())) }.encodeToData(EncodedImageFormat.PNG)!!.bytes
        SingletonImageLoader.setUnsafe { ctx -> ImageLoader.Builder(ctx).components { add(OkHttpNetworkFetcherFactory()) }.build() }
        HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
            createContext("/") { ex ->
                val p = ex.requestURI.path
                val b = if ("cover" in p) cover else av[(p.filter { it.isDigit() }.toIntOrNull() ?: 0) % av.size]
                ex.responseHeaders.add("Content-Type", "image/png"); ex.sendResponseHeaders(200, b.size.toLong()); ex.responseBody.use { it.write(b) }
            }
            start()
        }
    }
    private val base get() = "http://127.0.0.1:${server.address.port}/"
    private fun script() = """
        // @id cshots
        // @name 测试音源
        // @version 1.0.0
        // @api 4
        const now = Date.now(), min = 60000;
        const c = (id, user, content, liked, ago, replies, reply) => ({ id, user, uid: 'u' + id, avatar: '$base' + id + '.png', content, liked, time: now - ago * min, replies: replies || 0, reply: reply || null, likedByMe: id === 103 });
        const top = [
          c(101, '晚风不等人', '前奏一出来就想起那年夏天的海边，整个假期都在循环这首。', 1286, 60 * 26, 26),
          c(102, '阿屿', '副歌那句转音听了好多遍，现场版比录音室版还好听。', 734, 60 * 50, 3),
          c(103, '木星来信', '下班路上单曲循环，公交车窗外正好下雨 🌧️', 310, 60 * 80, 0),
          c(104, '名字特别特别特别特别特别特别特别特别长的一位听众', '第一次听是在朋友车里，后来就一直留在歌单里了。', 12960, 60 * 24 * 400, 1),
          c(105, 'Satais', '同意，开头那段鼓点太抓人了', 25, 60 * 24 * 420, 0, '@阿屿：副歌那句转音听了好多遍，现场版比录音室版还好听。'),
          c(106, '七号月台', '这首歌陪我走过了整个备考的冬天。那时候每天晚上十点半从图书馆出来，路灯很暗，耳机里就放着它，走到宿舍楼下刚好放完一遍。现在再听到，还是会想起那条路。', 96, 60 * 24 * 500, 0),
          c(107, '橘子汽水', '好听！', 18, 60 * 24 * 510, 0),
          c(108, '南窗', '循环一整天了，停不下来。', 12, 60 * 24 * 520, 2),
          c(109, '小满', '封面也好看', 9, 60 * 24 * 530, 0),
          c(110, '慢半拍', '求现场版', 7, 60 * 24 * 540, 0),
          c(111, '云上的猫', '每年夏天都会回来听一次。', 5, 60 * 24 * 550, 0),
        ];
        const w = ['同感，一听就回到暑假了。', '那片海现在还去吗？', '去年又去了一次，日落还是一样好看。', '求问是哪里的海边。'];
        nk.register({
          account() { return null; },
          comments(id, hot, offset) { return { items: offset > 0 ? [] : top, total: 11 }; },
          commentFloor(id, parent, cursor) { return { items: w.map((x, i) => c(201 + i, ['橘子汽水', '南窗', '小满', '慢半拍'][i], x, 88 - i * 7, 60 * (20 - i), 0, i === 2 ? '@南窗：那片海现在还去吗？' : '@晚风不等人：前奏')), next: -1 }; },
        });
    """.trimIndent()

    @Test fun shots() {
        if (dir == null) return
        TestEnv.init(); Boot.initFast(); I18n.set(I18n.ZH_CN)
        runBlocking { Plugins.importAll(script()) }
        val track = Track("@cshots:t1", "风停在海边", "南岸乐队", "海", 222_000, base + "cover.png")
        val real = Plat.impl
        val phone = object : PlatImpl by real { override val name = "android" }
        fun bg(img: ImageBitmap?) { Bg.image = img; Bg.alpha = .6f; CommentBg.mode = if (img != null) 1 else 0 }
        // 单独一块评论区：before = 没有压暗（评论区状态没开），after = 压暗后
        fun solo(n: String, dark: Boolean, dim: Boolean, font: Float = 1f, w: Int = 412, h: Int = 892) {
            Plat.impl = phone; Screen.wide = false; ThemePref.set(if (dark) 2 else 1); clock = 0
            val nav = Nav(); if (dim) nav.comments = track
            val s = ImageComposeScene(w * 2, h * 2, Density(2f, font)) { NekoTheme { CompositionLocalProvider(LocalNav provides nav) { Box(Modifier.fillMaxSize()) { CommentsBody(track, grip = true) { } } } } }
            try { s.pump(2500); s.save(n) } finally { s.close() }
        }
        try {
            CommentBg.saveLayout(0); bg(null)
            solo("phone-standard", true, true); solo("default-before", true, false)
            CommentBg.saveLayout(1)
            solo("phone-compact", true, true); solo("phone-compact-light", false, true)
            solo("phone-compact-font2", true, true, 2f)
            CommentBg.saveLayout(0)
            bg(beach()); solo("bright-before", true, false); solo("bright-after", true, true); solo("bright-light-before", false, false); solo("bright-light-after", false, true)
            bg(night()); solo("night-before", true, false); solo("night-after", true, true); solo("night-light-before", false, false); solo("night-light-after", false, true)
            bg(null); CommentBg.mode = 2
            solo("cover-before", true, false); solo("cover-after", true, true); solo("cover-light", false, true)
            // 整个应用
            data class Case(val n: String, val wide: Boolean, val player: Boolean, val floor: Boolean = false, val img: Boolean = false)
            for (k in listOf(Case("wide-compact-side", true, false), Case("wide-compact-player", true, true), Case("wide-compact-floor", true, true, floor = true), Case("phone-compact-floor", false, false, floor = true), Case("wide-compact-bright", true, true, img = true))) {
                bg(if (k.img) beach() else null); CommentBg.saveLayout(1); CommentBg.saveReply(0)
                Plat.impl = if (k.wide) real else phone; Screen.wide = k.wide; ThemePref.set(2)
                Engine.state.value = PlayState(listOf(track), 0); PlayerBus.openSeq.value = 0; clock = 0
                val w = if (k.wide) 1280 else 412; val h = if (k.wide) 800 else 892; val d = if (k.wide) 1.5f else 2f
                val s = ImageComposeScene((w * d).toInt(), (h * d).toInt(), Density(d)) { NekoTheme { Root() } }
                try {
                    s.pump(200); if (Onboard.showing) Onboard.finish()
                    val nav = Keys.nav!!; nav.stack.clear(); nav.floor = null
                    if (k.player) { PlayerBus.openSeq.value = 1; s.pump(900) }
                    nav.comments = track; s.pump(4000)
                    if (k.floor) { val x = runBlocking { SourceApi.comments(track.id, true, 0, 0) }.first.first(); nav.floor = CommentFloor(track, x, androidx.compose.runtime.mutableStateOf(false)); s.pump(2500) }
                    s.save(k.n)
                    if (k.n == "wide-compact-side") { nav.comments = null; nav.stack.clear() }
                } finally { s.close() }
            }
            // 设置
            Plat.impl = phone; Screen.wide = false; ThemePref.set(2); bg(null); clock = 0; Engine.state.value = PlayState(); PlayerBus.openSeq.value = 0
            val s = ImageComposeScene(824, 4400, Density(2f)) { NekoTheme { Root() } }
            try { s.pump(200); Keys.nav!!.let { it.stack.clear(); it.push(Page.Settings); it.push(Page.SetSub("layout")) }; s.pump(1500); s.save("settings") } finally { s.close() }
        } finally { Plat.impl = real; ThemePref.set(0); CommentBg.saveLayout(0); bg(null); server.stop(0); Plugins.delete("cshots") }
    }
}
