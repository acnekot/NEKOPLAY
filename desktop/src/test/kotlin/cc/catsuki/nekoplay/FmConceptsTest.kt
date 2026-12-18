package cc.catsuki.nekoplay

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import coil3.ImageLoader
import coil3.SingletonImageLoader
import coil3.network.okhttp.OkHttpNetworkFetcherFactory
import com.sun.net.httpserver.HttpServer
import org.jetbrains.skia.EncodedImageFormat
import org.jetbrains.skia.Paint
import org.jetbrains.skia.Surface
import java.io.File
import java.net.InetSocketAddress
import kotlin.test.Test

/** 临时：私人 FM 三个设计方向的示意图，只为出图给用户挑，挑定后删掉 */
class FmConceptsTest {
    private lateinit var base: String
    private fun cv(i: Int) = "$base/c$i.png"
    private val glow = Color(0xFF6A4128)

    private fun coverPng(a: Int, b: Int): ByteArray = Surface.makeRasterN32Premul(600, 600).run {
        for (k in 0 until 1200 step 6) {
            val f = k / 1200f
            fun ch(sh: Int) = (((a shr sh) and 255) + (((b shr sh) and 255) - ((a shr sh) and 255)) * f).toInt()
            canvas.drawLine(k.toFloat(), 0f, 0f, k.toFloat(), Paint().apply { color = (0xFF shl 24) or (ch(16) shl 16) or (ch(8) shl 8) or ch(0); strokeWidth = 8f })
        }
        canvas.drawCircle(420f, 200f, 120f, Paint().apply { color = 0x55FFFFFF })
        canvas.drawCircle(160f, 430f, 90f, Paint().apply { color = 0x33000000 })
        makeImageSnapshot().encodeToData(EncodedImageFormat.PNG)!!.bytes
    }

    private class Fr(val title: String, val note: String, val body: @Composable BoxScope.() -> Unit)
    private fun fr(title: String, note: String, body: @Composable BoxScope.() -> Unit) = Fr(title, note, body)

    // ---------- 通用零件 ----------
    @Composable private fun Board(name: String, sub: String, frames: List<Fr>) {
        val p = c
        Column(Modifier.fillMaxSize().background(p.page).padding(28.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) { Tag("FM 方向"); Spacer(Modifier.width(12.dp)); T(name, 26, w = 800) }
            Spacer(Modifier.height(6.dp)); T(sub, 14, p.s, lines = 2)
            Spacer(Modifier.height(20.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(28.dp)) {
                for (f in frames) Column(Modifier.width(300.dp)) {
                    Box(Modifier.size(300.dp, 650.dp).border(1.dp, p.l3).clipToBounds().background(Brush.verticalGradient(0f to glow, .6f to p.page)), content = f.body)
                    Spacer(Modifier.height(12.dp)); T(f.title, 15, w = 800); Spacer(Modifier.height(4.dp)); T(f.note, 12, p.s, lines = 3, lh = 1.4f)
                }
            }
        }
    }

    @Composable private fun Head(mod: Modifier = Modifier) = Row(mod.padding(18.dp), verticalAlignment = Alignment.CenterVertically) {
        Tag("PERSONAL FM"); Spacer(Modifier.width(8.dp)); Box(Modifier.size(6.dp).background(c.bad)); Spacer(Modifier.width(5.dp)); T("ON AIR", 10, c.bad, 700, mono = true)
    }

    @Composable private fun Info(title: String = "雨后的街角", artist: String = "林间", liked: Boolean = false, heart: Boolean = true) = Row(Modifier.fillMaxWidth().padding(horizontal = 18.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) { T(title, 22, w = 800); T(artist, 13, c.s) }
        if (heart) Box(Modifier.size(46.dp).background(if (liked) c.p.copy(.3f) else c.l1), contentAlignment = Alignment.Center) { NIcon(if (liked) NIcons.heart else NIcons.heartLine, 22.dp, if (liked) c.p else c.k) }
    }

    @Composable private fun Bar(frac: Float = .35f, thin: Boolean = false) = Column(Modifier.fillMaxWidth().padding(horizontal = 18.dp)) {
        Box(Modifier.fillMaxWidth().height(if (thin) 2.dp else 4.dp).background(c.l2)) { Box(Modifier.fillMaxWidth(frac).fillMaxHeight().background(c.p)) }
        if (!thin) Row(Modifier.fillMaxWidth().padding(top = 4.dp)) { T("01:11", 10, c.p, mono = true); Spacer(Modifier.weight(1f)); T("03:23", 10, c.s, mono = true) }
    }

    @Composable private fun RowScope.Btn(icon: String, label: String?, w: Float = 1f, main: Boolean = false) =
        Box(Modifier.weight(w).fillMaxHeight().background(if (main) c.p else c.l1), contentAlignment = Alignment.Center) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                NIcon(icon, 20.dp, if (main) Color.White else c.k)
                if (label != null) { Spacer(Modifier.width(6.dp)); T(label, 12, if (main) Color.White else c.s, 700) }
            }
        }

    @Composable private fun BoxScope.Stamp(icon: String, label: String, bg: Color, at: Alignment) =
        Row(Modifier.align(at).padding(14.dp).background(bg).padding(horizontal = 10.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            NIcon(icon, 16.dp, Color.White); Spacer(Modifier.width(6.dp)); T(label, 14, Color.White, 800)
        }

    @Composable private fun Hint(text: String, mod: Modifier = Modifier) = T(text, 10, c.s, 600, mono = true, modifier = mod)

    // ---------- 方向一：卡叠 Plus ----------
    @Composable private fun Deck(dx: Dp = 0.dp, rot: Float = 0f, top: Int = 1, stamp: (@Composable BoxScope.() -> Unit)? = null) = Box(Modifier.fillMaxWidth().height(250.dp).padding(horizontal = 18.dp)) {
        for (d in 2 downTo 1) Box(Modifier.offset(x = 14.dp * d, y = 0.dp).graphicsLayer { val s = 1f - .08f * d; scaleX = s; scaleY = s }) {
            Cover(cv((top + d) % 5), 236.dp); Box(Modifier.size(236.dp).background(c.page.copy(.25f * d)))
        }
        Box(Modifier.offset(x = dx).graphicsLayer { rotationZ = rot }) { Cover(cv(top), 236.dp); if (stamp != null) Box(Modifier.size(236.dp), content = stamp) }
    }

    @Composable private fun DeckDock() = Row(Modifier.fillMaxWidth().height(58.dp).padding(horizontal = 18.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Btn(NIcons.trash, null); Btn(NIcons.pause, "暂停", 1.6f, main = true); Btn(NIcons.next, null)
    }

    private fun deckFrames(): List<Fr> = listOf(
        fr("一张卡、三个方向", "左甩跳过，右甩喜欢，下拉不喜欢；上一首只留在按钮里，免得和系统返回手势打架。", {
            Column(Modifier.fillMaxSize()) {
                Head(); Spacer(Modifier.height(10.dp)); Deck()
                Row(Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 6.dp)) { Hint("← 跳过"); Spacer(Modifier.weight(1f)); Hint("↓ 不喜欢"); Spacer(Modifier.weight(1f)); Hint("喜欢 →") }
                Spacer(Modifier.height(12.dp)); Info(); Spacer(Modifier.height(10.dp)); Bar(); Spacer(Modifier.weight(1f)); DeckDock(); Spacer(Modifier.height(18.dp))
            }
        }),
        fr("拖动中就知道结果", "过线前卡片只跟手，过线一刻震一下、盖章；后面那张同步放大顶上来，松手不会有空档。", {
            Column(Modifier.fillMaxSize()) {
                Head(); Spacer(Modifier.height(10.dp))
                Deck(dx = 64.dp, rot = 7f) { Stamp(NIcons.heart, "喜欢", c.p, Alignment.TopStart) }
                Spacer(Modifier.height(30.dp)); Info(liked = true); Spacer(Modifier.height(10.dp)); Bar(); Spacer(Modifier.weight(1f)); DeckDock(); Spacer(Modifier.height(18.dp))
            }
        }),
        fr("不喜欢可以撤销，出页面封面落进迷你条", "不喜欢后底部出 5 秒「撤销」；FM 页里不再叠一条迷你播放条，离开时卡片缩进迷你条，回来再展开。", {
            Column(Modifier.fillMaxSize()) {
                Head(); Spacer(Modifier.height(10.dp)); Deck(top = 2); Spacer(Modifier.height(30.dp)); Info("风停在海边", "南岸乐队"); Spacer(Modifier.height(10.dp)); Bar(.05f)
                Spacer(Modifier.weight(1f))
                Row(Modifier.fillMaxWidth().padding(horizontal = 18.dp).background(c.k).padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                    T("已不喜欢「雨后的街角」", 12, c.page, 600); Spacer(Modifier.weight(1f)); T("撤销", 12, c.p, 800)
                }
                Spacer(Modifier.height(8.dp)); DeckDock(); Spacer(Modifier.height(18.dp))
            }
        }),
    )

    // ---------- 方向二：调频刻度 ----------
    @Composable private fun Dial(shift: Dp = 0.dp, label: String = "NEKO 92.4") = Box(Modifier.fillMaxWidth().height(96.dp).background(c.l1).clipToBounds()) {
        val tick = c.s; val red = c.bad
        Canvas(Modifier.fillMaxSize().offset(x = shift)) {
            val step = 9.dp.toPx(); var x = -step * 4; var i = 0
            while (x < size.width + step * 4) {
                val tall = i % 5 == 0
                drawLine(tick.copy(if (tall) .9f else .45f), Offset(x, size.height - (if (tall) 26.dp else 14.dp).toPx()), Offset(x, size.height), 1.5f)
                x += step; i++
            }
        }
        Row(Modifier.align(Alignment.TopCenter).offset(x = shift).padding(top = 10.dp), horizontalArrangement = Arrangement.spacedBy(30.dp), verticalAlignment = Alignment.CenterVertically) {
            for (k in 0..4) if (k == 2) Spacer(Modifier.size(34.dp)) else Box(Modifier.graphicsLayer { alpha = .55f }) { Cover(cv(k), 34.dp) }
        }
        Box(Modifier.align(Alignment.Center).width(2.dp).fillMaxHeight().background(red))
        Box(Modifier.align(Alignment.TopCenter).padding(top = 6.dp).background(red).padding(horizontal = 6.dp, vertical = 2.dp)) { T(label, 10, Color.White, 700, mono = true) }
    }

    @Composable private fun DialDock() = Row(Modifier.fillMaxWidth().height(58.dp).padding(horizontal = 18.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Btn(NIcons.trash, "不喜欢"); Btn(NIcons.pause, null, .9f, main = true); Btn(NIcons.heartLine, "喜欢")
    }

    private fun dialFrames(): List<Fr> = listOf(
        fr("像拧收音机一样换歌", "底部刻度条左右拖就是上一首、下一首，拖过一格吸附一格；红针下是正在放的，左边是听过的，右边是接下来的。", {
            Column(Modifier.fillMaxSize()) {
                Head(); Box(Modifier.fillMaxWidth().padding(horizontal = 30.dp)) { Cover(cv(1), 240.dp) }
                Spacer(Modifier.height(14.dp)); Info(heart = false); Spacer(Modifier.height(8.dp)); Bar(thin = true)
                Spacer(Modifier.weight(1f)); Dial(); Spacer(Modifier.height(12.dp)); DialDock(); Spacer(Modifier.height(18.dp))
            }
        }),
        fr("拖刻度时封面跟着滑", "刻度和封面绑在一起移动，手松在哪一格就放哪首；刻度在拇指正下方，喜欢和不喜欢分在播放键两侧。", {
            Column(Modifier.fillMaxSize()) {
                Head()
                Box(Modifier.fillMaxWidth().height(240.dp).clipToBounds()) {
                    Box(Modifier.offset(x = (-70).dp)) { Cover(cv(1), 240.dp) }
                    Box(Modifier.offset(x = 200.dp)) { Cover(cv(2), 240.dp) }
                }
                Spacer(Modifier.height(14.dp)); Info("风停在海边", "南岸乐队", heart = false); Spacer(Modifier.height(8.dp)); Bar(0f, thin = true)
                Spacer(Modifier.weight(1f)); Dial(shift = (-26).dp, label = "→ 93.1"); Spacer(Modifier.height(12.dp)); DialDock(); Spacer(Modifier.height(18.dp))
            }
        }),
        fr("离开 FM，迷你条也是一小段刻度", "别的页面底部迷你条背后带一条细刻度和红针，一眼看出现在是电台；点它回到 FM 页，封面放大回原位。", {
            Column(Modifier.fillMaxSize().background(c.page)) {
                Column(Modifier.padding(18.dp)) {
                    T("曲库", 24, w = 800); Spacer(Modifier.height(16.dp))
                    repeat(7) { k -> Row(Modifier.padding(vertical = 7.dp), verticalAlignment = Alignment.CenterVertically) { Cover(cv((k + 3) % 5), 40.dp); Spacer(Modifier.width(10.dp)); Column { Box(Modifier.size(120.dp, 10.dp).background(c.l2)); Spacer(Modifier.height(6.dp)); Box(Modifier.size(70.dp, 8.dp).background(c.l1)) } } }
                }
                Spacer(Modifier.weight(1f))
                val tk = c.s
                Box(Modifier.fillMaxWidth().height(62.dp).background(c.bar)) {
                    Canvas(Modifier.fillMaxSize()) { var x = 0f; var i = 0; while (x < size.width) { drawLine(tk.copy(if (i % 5 == 0) .5f else .22f), Offset(x, size.height - (if (i % 5 == 0) 12 else 7).dp.toPx()), Offset(x, size.height), 1.2f); x += 7.dp.toPx(); i++ } }
                    Row(Modifier.fillMaxSize().padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                        Cover(cv(1), 40.dp); Spacer(Modifier.width(10.dp))
                        Column(Modifier.weight(1f)) { T("雨后的街角", 13, w = 700); T("FM 92.4 · 林间", 10, c.bad, 700, mono = true) }
                        NIcon(NIcons.pause, 22.dp); Spacer(Modifier.width(14.dp)); NIcon(NIcons.next, 22.dp)
                    }
                    Box(Modifier.align(Alignment.Center).offset(x = 40.dp).width(2.dp).fillMaxHeight().background(c.bad))
                }
                Spacer(Modifier.height(10.dp))
            }
        }),
    )

    // ---------- 方向三：沉浸竖流 ----------
    @Composable private fun BoxScope.Bleed(i: Int, y: Dp = 0.dp) = Box(Modifier.fillMaxSize().offset(y = y).clipToBounds()) {
        Box(Modifier.align(Alignment.Center)) { Cover(cv(i), 650.dp, border = false) }
        Box(Modifier.fillMaxSize().background(Brush.verticalGradient(0f to Color.Black.copy(.25f), .45f to Color.Transparent, 1f to Color.Black.copy(.82f))))
    }

    @Composable private fun BoxScope.Rail() = Column(Modifier.align(Alignment.BottomEnd).padding(end = 12.dp, bottom = 120.dp), verticalArrangement = Arrangement.spacedBy(14.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        for ((ic, lb) in listOf(NIcons.heartLine to "喜欢", NIcons.trash to "不喜欢", NIcons.lyric to "歌词", NIcons.queue to "接下来")) Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Box(Modifier.size(46.dp).background(Color.Black.copy(.35f)), contentAlignment = Alignment.Center) { NIcon(ic, 22.dp, Color.White) }
            Spacer(Modifier.height(3.dp)); T(lb, 10, Color.White, 700)
        }
    }

    @Composable private fun BoxScope.Caption(title: String, artist: String) = Column(Modifier.align(Alignment.BottomStart).padding(start = 18.dp, end = 80.dp, bottom = 40.dp)) {
        T(title, 24, Color.White, 800); T(artist, 13, Color.White.copy(.8f)); Spacer(Modifier.height(10.dp))
        Box(Modifier.width(200.dp).height(2.dp).background(Color.White.copy(.3f))) { Box(Modifier.fillMaxWidth(.35f).fillMaxHeight().background(Color.White)) }
    }

    private fun feedFrames(): List<Fr> = listOf(
        fr("封面铺满，一页一首", "上滑下一首、下滑上一首，双击喜欢；右侧竖排按钮都在拇指弧线上，单手不用挪。", {
            Bleed(1); Box(Modifier.align(Alignment.TopStart)) { Head() }; Rail(); Caption("雨后的街角", "林间")
            Hint("上滑下一首 ↑", Modifier.align(Alignment.BottomCenter).padding(bottom = 12.dp))
        }),
        fr("上滑时两首首尾相接", "当前页被推上去、下一首从底下顶上来，像翻页不像跳转；滑一半松手会弹回，不会误切。", {
            Box(Modifier.fillMaxSize()) { Bleed(1, (-330).dp); Bleed(2, 320.dp) }
            Box(Modifier.align(Alignment.Center).fillMaxWidth().height(2.dp).background(Color.White.copy(.6f)))
            Box(Modifier.align(Alignment.BottomStart).padding(18.dp)) { T("风停在海边", 22, Color.White, 800) }
        }),
        fr("FM 页本身就是播放页", "点一下画面直接叠出歌词，同一张封面不换页；迷你条在 FM 页隐藏，从别处进来封面直接铺开。", {
            Bleed(1); Box(Modifier.fillMaxSize().background(Color.Black.copy(.45f)))
            Column(Modifier.align(Alignment.CenterStart).padding(start = 22.dp, end = 70.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                T("街灯一盏一盏亮", 16, Color.White.copy(.45f), 700); T("雨停在你的肩上", 22, Color.White, 800, lines = 2); T("我们没说话", 16, Color.White.copy(.45f), 700); T("就这样走到转角", 16, Color.White.copy(.3f), 700)
            }
            Rail(); Box(Modifier.align(Alignment.TopStart)) { Head() }
        }),
    )

    @Test fun conceptsRender() {
        TestEnv.init()
        val dir = System.getenv("SHOT_DIR")?.let { File(it).apply { mkdirs() } } ?: return
        val pngs = listOf(0xE2556B to 0x1E8FD8, 0xF2A541 to 0xC2412D, 0x2BB673 to 0x1D4E89, 0x8E5BD8 to 0xE05AA0, 0x3A3F58 to 0x9CC5D8).map { (a, b) -> coverPng(a, b) }
        val srv = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
            createContext("/") { ex ->
                val i = ex.requestURI.path.filter { it.isDigit() }.toIntOrNull()?.coerceIn(0, pngs.lastIndex) ?: 0
                ex.responseHeaders.add("Content-Type", "image/png"); ex.sendResponseHeaders(200, pngs[i].size.toLong()); ex.responseBody.use { it.write(pngs[i]) }
            }
            start()
        }
        SingletonImageLoader.setUnsafe { ctx -> ImageLoader.Builder(ctx).components { add(OkHttpNetworkFetcherFactory()) }.build() }
        base = "http://127.0.0.1:${srv.address.port}"
        val keepLang = Plat.prefs("ui").getString("lang", I18n.AUTO) ?: I18n.AUTO
        I18n.set(I18n.ZH_CN)
        val boards = listOf(
            Triple("concept-a-deck", "一 · 卡叠 Plus（在现在这版上改）", "保留卡片叠，把手势改成一个方向一件事，补上撤销和迷你条衔接。") to deckFrames(),
            Triple("concept-b-dial", "二 · 调频刻度", "把「电台」做成看得见的刻度条：拖刻度换歌，听过的和接下来的都排在一条线上。") to dialFrames(),
            Triple("concept-c-feed", "三 · 沉浸竖流", "封面铺满整屏，上下滑换歌，FM 页和播放页合成一页。") to feedFrames(),
        )
        try {
            for ((meta, frames) in boards) {
                val d = 2f
                val s = ImageComposeScene((1012 * d).toInt(), (860 * d).toInt(), Density(d)) {
                    CompositionLocalProvider(LocalPal provides Dark, LocalNav provides Nav()) { Board(meta.second, meta.third, frames) }
                }
                try {
                    var t = 0L
                    while (t <= 1_600) { s.render(t * 1_000_000); Thread.sleep(16); t += 16 }
                    File(dir, "${meta.first}.png").writeBytes(s.render(t * 1_000_000).encodeToData(EncodedImageFormat.PNG)!!.bytes)
                } finally { s.close() }
            }
        } finally { srv.stop(0); TestEnv.init(); I18n.set(keepLang) }
    }
}
