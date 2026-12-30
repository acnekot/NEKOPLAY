package cc.catsuki.nekoplay

import androidx.compose.ui.unit.Density
import org.jetbrains.skia.Bitmap
import kotlin.math.abs
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * 默认弹簧动效：整页横推和切标签要自己走到位，不能差着一小截就一帧跳到终点。
 * 以前弹簧离终点不到 1% 就算走完，这时页面正好冲过头六七个像素，下一帧弹回来，看着像顿了一下。
 */
class PageSlideSettleTest {
    private var lang = ""
    private var look = 0
    private var before = "{}"
    private val w = 1080
    private val h = 2340

    @BeforeTest fun setUp() {
        TestEnv.init(); Store.init()
        lang = Plat.prefs("ui").getString("lang", I18n.AUTO) ?: I18n.AUTO
        look = Look.style; before = LocalLib.dump()
        I18n.set(I18n.ZH_CN); AnimStyle.applyPlugin(null); AnimStyle.reset()
    }

    @AfterTest fun tearDown() { LocalLib.restore(before); Look.style = look; I18n.set(lang) }

    /** 列表区域里几十行像素的亮度，[off] 是整页比终点偏右多少像素 */
    private fun UiScene.rows(ms: Long): Array<IntArray> = render(ms).use { img ->
        Bitmap.makeFromImage(img).use { b -> Array(ROWS) { r -> val y = 420 + r * 13; IntArray(w) { x -> b.getColor(x, y).let { (it shr 16 and 255) + (it shr 8 and 255) + (it and 255) } } } }
    }

    private fun offset(now: Array<IntArray>, end: Array<IntArray>): Int {
        var best = Long.MAX_VALUE; var at = 0
        for (s in -40..w * 9 / 10) {
            val n = w - abs(s); if (n < 40) continue
            var sum = 0L
            for (r in 0 until ROWS) { val a = now[r]; val b = end[r]; var i = 0; while (i < n) { sum += abs(if (s >= 0) a[i + s] - b[i] else a[i] - b[i - s]); i++ } }
            val e = sum * 1000 / n
            if (e < best) { best = e; at = s }
        }
        return at
    }

    /** 从 [go] 起每 8 毫秒一帧，量整页离终点的像素 */
    private fun track(name: String, prepare: (Nav) -> Unit = {}, go: (Nav) -> Unit): List<Int> {
        val scene = UiScene(w, h, Density(w / 412f)) { NekoTheme { Root() } }
        try {
            scene.render(0).close(); scene.drain()
            if (Onboard.showing) Onboard.finish()
            val nav = assertNotNull(Keys.nav)
            nav.stack.clear(); nav.tab = 0; prepare(nav)
            var t = 16L
            repeat(80) { scene.render(t).close(); t += 16 }
            go(nav)
            val frames = (0 until 90).map { scene.rows(t).also { t += 8 } }
            repeat(20) { scene.render(t).close(); t += 16 }
            val end = scene.rows(t)
            return frames.map { offset(it, end) }.also { println("SLIDE $name ${it.joinToString(" ")}") }
        } finally { scene.close() }
    }

    /** 停下前最后一次移动走了多少像素 */
    private fun lastStep(off: List<Int>): Int = off.zipWithNext { a, b -> abs(b - a) }.last { it > 0 }

    @Test fun subPageStopsWhereItLands() {
        val l = LocalLib.create("雨天专属"); LocalLib.add(l.id, (1..14).map { Track("ps$it", "第 $it 首歌的名字", "歌手 ${it * 7}", "专辑", 180_000L + it * 3_000, null) })
        val off = track("open") { it.push(Page.Detail("lpl", l.id, l.name)) }
        assertTrue(off.any { it > 200 }, "页面从右边推进来：$off")
        assertTrue(off.none { it < 0 }, "页面不能冲过头再弹回来：$off")
        assertTrue(lastStep(off) <= 4, "停下前不能一帧跳一大截：$off")
        assertEquals(0, off.last())
    }

    @Test fun tabSwitchSettlesSmoothly() {
        val off = track("tab", { it.tab = 1; it.tab = 0 }) { it.tab = 1 }
        assertTrue(off.any { it > 200 }, "曲库从右边滑进来：$off")
        assertTrue(lastStep(off) <= 2, "停下前不能一帧跳一大截：$off")
        assertEquals(0, off.last())
    }

    private companion object { const val ROWS = 60 }
}
