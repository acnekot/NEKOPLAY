package cc.catsuki.nekoplay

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
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import kotlin.random.Random
import kotlin.test.Test

class RecapShotsTmpTest {
    private fun coverPng(a: Int, b: Int, n: Int): ByteArray = Surface.makeRasterN32Premul(400, 400).run {
        for (k in 0 until 800 step 6) {
            val f = k / 800f
            fun ch(sh: Int) = (((a shr sh) and 255) + (((b shr sh) and 255) - ((a shr sh) and 255)) * f).toInt()
            canvas.drawLine(k.toFloat(), 0f, 0f, k.toFloat(), Paint().apply { color = (0xFF shl 24) or (ch(16) shl 16) or (ch(8) shl 8) or ch(0); strokeWidth = 8f })
        }
        canvas.drawCircle(120f + n * 37 % 200, 130f + n * 53 % 160, 60f + n * 11 % 50, Paint().apply { color = 0x55FFFFFF })
        makeImageSnapshot().encodeToData(EncodedImageFormat.PNG)!!.bytes
    }

    @Test fun shots() {
        val dir = File(System.getenv("SHOT_DIR") ?: return).apply { mkdirs() }
        TestEnv.boot(PlayState())
        val pngs = listOf(0xE2556B to 0x1E8FD8, 0xF2A541 to 0xC2412D, 0x2BB673 to 0x1D4E89, 0x8E5BD8 to 0xE05AA0, 0x3A3F58 to 0x9CC5D8, 0x14B8A6 to 0x0F3D3E, 0xF4D35E to 0xEE964B, 0x0D3B66 to 0xFAF0CA)
            .mapIndexed { i, (a, b) -> coverPng(a, b, i) }
        val srv = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
            createContext("/") { ex ->
                val i = ex.requestURI.path.filter { it.isDigit() }.toIntOrNull()?.coerceIn(0, pngs.lastIndex) ?: 0
                ex.responseHeaders.add("Content-Type", "image/png"); ex.sendResponseHeaders(200, pngs[i].size.toLong()); ex.responseBody.use { it.write(pngs[i]) }
            }
            start()
        }
        SingletonImageLoader.setUnsafe { ctx -> ImageLoader.Builder(ctx).components { add(OkHttpNetworkFetcherFactory()) }.build() }
        val base = "http://127.0.0.1:${srv.address.port}"
        val songs = listOf("风停在海边" to "南岸乐队", "雨后的街角" to "林间", "夜航船" to "白鹭", "凌晨四点的便利店" to "陈小树", "晚风信箱" to "陈小树", "海盐汽水" to "七月",
            "Lament Rain" to "Ashrount", "城市夜晚" to "霓虹", "旧照片" to "阿梨", "慢车" to "北站", "长夏" to "白鹭", "雾里" to "南岸乐队", "归途" to "南岸乐队 / 七月", "月台" to "木马")
            .mapIndexed { i, (n, a) -> Track("rs$i", n, a, "专辑", (186 + i * 7) * 1000L, "$base/c${i % pngs.size}.png") }
        val zone = ZoneId.systemDefault()
        fun fill(from: LocalDate, to: LocalDate, rate: Float) {
            Stats.clear()
            val rnd = Random(7); val log = ArrayList<RecentEntry>(); val days = LinkedHashMap<String, Long>(); val per = HashMap<Track, Pair<Int, Long>>()
            var d = from
            while (d <= to) {
                if (rnd.nextFloat() < rate) repeat(1 + (rnd.nextInt(6) * rnd.nextInt(6)) / 2) {
                    val s = songs[minOf(rnd.nextInt(songs.size), rnd.nextInt(songs.size))]
                    val hour = listOf(8, 12, 18, 20, 21, 21, 22, 22, 22, 23, 23, 0, 1)[rnd.nextInt(13)]
                    val ms = LocalDateTime.of(d, java.time.LocalTime.of(hour, rnd.nextInt(60))).atZone(zone).toInstant().toEpochMilli()
                    val sec = s.durationMs / 1000 * (1 + rnd.nextInt(3))
                    days.merge("$d", sec, Long::plus); per[s] = (per[s] ?: (0 to 0L)).let { it.first + 1 to it.second + sec }
                    log += RecentEntry(s, ms, "$d")
                }
                d = d.plusDays(1)
            }
            Stats.restore(JSONObject().put("songs", JSONObject().apply { per.forEach { (t, v) -> put(t.id, JSONObject().put("t", t.toJson()).put("n", v.first).put("s", v.second)) } })
                .put("days", JSONObject().apply { days.forEach { (k, v) -> put(k, v) } }).toString())
            Store.restoreRecentEntries(log.sortedByDescending { it.playedAt })
        }
        val real = Plat.impl
        val part = System.getenv("SHOT_SET").orEmpty()
        fun run(set: String, name: String, wide: Boolean, dark: Boolean, theme: Int = 0, size: Pair<Int, Int>? = null, only: List<Int>? = null, pages: List<Page> = listOf(Page.Recap(2026)), lib: Boolean = false) {
            if (set !in part) return
            Plat.impl = if (wide) real else object : PlatImpl by real { override val name = "android"; override val canSharePicture = true }
            ThemePref.set(if (dark) 2 else 1); AppTheme.set(theme)
            val (w, h) = size ?: if (wide) 1280 to 760 else 412 to 880
            val d = if (wide) 1.25f else 2f
            val s = UiScene((w * d).toInt(), (h * d).toInt(), Density(d)) { NekoTheme { Root() } }
            try {
                var t = 0L
                fun pump(ms: Int) { repeat(ms / 16) { s.render(t).close(); Thread.sleep(3); t += 16 } }
                fun save(n: String) = File(dir, "$name-$n.png").writeBytes(s.render(t).use { it.encodeToData(EncodedImageFormat.PNG)!!.bytes })
                pump(300); if (Onboard.showing) Onboard.finish()
                val nav = Keys.nav!!
                nav.stack.clear(); nav.tab = if (lib) 1 else 0
                if (lib) { pump(1500); save("lib"); return }
                pages.forEach { nav.push(it) }
                pump(1800)
                if (pages.last() !is Page.Recap) { save("page"); return }
                val slides = recapSlides(Recap.build(2026, Stats.songs.value.values, Stats.days.value, Stats.hours.value, Stats.since, Store.recentEntries.value)!!)
                slides.forEachIndexed { i, sl ->
                    if (only == null || i in only) save("$i-${sl.name.lowercase()}")
                    if (i < slides.lastIndex) {
                        val y = h * .5f * d; val type = androidx.compose.ui.input.pointer.PointerType.Touch
                        fun at(x: Float) = androidx.compose.ui.geometry.Offset(w * d * x, y)
                        s.send(androidx.compose.ui.input.pointer.PointerEventType.Press, at(.85f), t, type)
                        for (k in 1..12) { pump(16); s.send(androidx.compose.ui.input.pointer.PointerEventType.Move, at(.85f - .05f * k), t, type) }
                        s.send(androidx.compose.ui.input.pointer.PointerEventType.Release, at(.25f), t, type); pump(1900)
                    }
                }
            } finally { s.close(); Plat.impl = real; AppTheme.set(0) }
        }
        I18n.set(I18n.ZH_CN)
        fill(LocalDate.of(2026, 11, 22), LocalDate.of(2026, 12, 28), .85f)
        run("A", "phone-dark", false, true)
        run("A", "phone-light", false, false, only = listOf(0, 1, 3, 5, 7))
        run("B", "wide-dark", true, true); run("B", "wide-light", true, false, only = listOf(0, 3, 7))
        run("C", "small", false, true, size = 320 to 568, only = listOf(0, 1, 3, 4, 7))
        run("B", "land", false, true, size = 860 to 400, only = listOf(0, 1, 3, 7))
        run("C", "lib", false, true, lib = true); run("C", "stats", false, true, pages = listOf(Page.Stats)); run("C", "stats-wide", true, true, pages = listOf(Page.Stats))
        run("C", "sp", false, true, theme = 2, only = listOf(0, 1, 7))
        I18n.set(I18n.EN); run("A", "en", false, true)
        I18n.set(I18n.JA); run("C", "ja", false, true, only = listOf(0, 1, 4, 5, 7))
        I18n.set(I18n.ZH_CN)
        fill(LocalDate.of(2026, 1, 1), LocalDate.of(2026, 12, 28), .7f); run("B", "full", false, true); run("B", "full-wide", true, true, only = listOf(0, 1, 7))
        fill(LocalDate.of(2026, 12, 28), LocalDate.of(2026, 12, 28), 1f); run("A", "tiny", false, true)
        srv.stop(0)
    }
}
