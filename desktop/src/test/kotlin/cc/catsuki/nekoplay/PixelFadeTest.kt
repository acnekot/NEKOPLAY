package cc.catsuki.nekoplay

import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.unit.Density
import kotlinx.coroutines.CoroutineDispatcher
import org.jetbrains.skia.Bitmap
import java.util.concurrent.ConcurrentLinkedQueue
import kotlin.coroutines.CoroutineContext
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** 图片边缘的像素半虚化消失：图的那头不动、另一头只剩底色、中间越来越稀；以及更新弹窗不打扰更新页 */
class PixelFadeTest {
    @BeforeTest fun setUp() { TestEnv.init(); CrashLog.markSeen(); PlayerBus.openSeq.value = 0; updAutoCheckOnOpen = false }

    @AfterTest fun tearDown() {
        Screen.wide = false; updAutoCheckOnOpen = true
        Updater.preview(null, null, busy = false, beta = false, at = 0L); Updater.dialog = null; UpdateDownload.preview(null)
    }

    private val base = 0xFF2B3137.toInt()
    private val orange = 0xE08040

    /** 还看得出图的格子：原图留着，或者点还不太淡 */
    private fun PixelFade.Plate.shown(i: Int) = keep[i] != 0 || dots[i] ushr 24 > 110

    @Test fun fadesDownToNothing() {
        val c = 80; val r = 100
        val p = PixelFade.plate(320f, 400f, 4, c, r, PixelFade.Edges(down = .6f), base) { _, _ -> orange }
        fun row(y: Int) = (0 until c).map { y * c + it }
        assertTrue((0 until 40).all { y -> row(y).all { p.keep[it] == -1 && p.dots[it] == 0 } }, "消失区以外的图一点没动")
        assertTrue(row(r - 1).all { p.keep[it] == 0 } && row(r - 1).count { p.shown(it) } == 0, "最边上什么都不剩")
        val dens = (40 until r step 4).map { y -> (y until y + 4).map { k -> row(k).count { p.shown(it) } / c.toFloat() }.average() }
        assertTrue(dens.zipWithNext().all { (a, b) -> b <= a + .13 }, "越往外越稀：$dens")
        assertTrue(p.dots.any { it ushr 24 in 60..200 }, "中间有半透明的点")
        assertTrue(p.keep.indices.all { (p.keep[it] == 0) || p.dots[it] == 0 }, "一格只属于原图或点，不叠两层")
    }

    @Test fun fadesLeftAndCorner() {
        val c = 100; val r = 60
        val p = PixelFade.plate(400f, 240f, 4, c, r, PixelFade.Edges(left = .5f), base) { _, _ -> orange }
        assertTrue((0 until r).all { y -> (52 until c).all { p.keep[y * c + it] == -1 } }); assertTrue((0 until r).none { p.shown(it * c) })
        val e = PixelFade.Edges(down = .3f, left = .5f)
        assertEquals(1f, PixelFade.depth(0f, .1f, e)); assertEquals(1f, PixelFade.depth(.9f, 1f, e)); assertEquals(0f, PixelFade.depth(.9f, .1f, e))
    }

    /** 点的颜色取自图的同一处：左红右绿的图，左边只出偏红、右边只出偏绿 */
    @Test fun samplesTheSamePlace() {
        val n = 64; val c = 60
        val src = FadeSrc(IntArray(n * n) { if (it % n < n / 2) 0xE04030 else 0x30C050 }, n, n)
        val p = PixelFade.plate(240f, 240f, 4, c, c, PixelFade.Edges(down = 1f), base) { u, v -> src.at(u * n, v * n, 1f) }
        for (y in 0 until c) for (x in 0 until c) { val d = p.dots[y * c + x]; if (d ushr 24 == 0 || x in 26..33) continue; assertEquals(x < 30, (d shr 16 and 255) > (d shr 8 and 255), "$x,$y") }
    }

    /** 首页大图单独选；曲库横幅（主页图、自定义图都算）和个人主页横幅是同一个选项，默认都是原来的样子，重启后还在 */
    @Test fun bannersShareOneChoice() {
        HomeLayout.init(); UiPref.load()
        assertEquals(0 to 0, HomeLayout.cont to UiPref.bannerEdge); assertTrue(!BannerLook.cover.pixel)
        try {
            UiPref.bannerEdge = 1; UiPref.save(); assertTrue(BannerLook.cover.pixel, "曲库横幅跟着变")
            UiPref.bannerEdge = 0; UiPref.load(); assertEquals(1 to 0, UiPref.bannerEdge to HomeLayout.cont)
        } finally { UiPref.bannerEdge = 0; UiPref.save() }
    }

    /** 以前曲库横幅另存一份：哪边选过像素就沿用像素，只搬一次，之后改回渐变不会又变回来 */
    @Test fun oldCoverEdgeMovesOver() {
        val k = Plat.prefs("ui")
        try {
            for ((user, cover, want) in listOf(Triple(1, 0, 1), Triple(0, 1, 1), Triple(0, 0, 0))) {
                k.edit().putInt("userEdge", user).putInt("libProfileEdge", cover).apply()
                UiPref.load(); assertEquals(want, UiPref.bannerEdge, "个人主页 $user、曲库 $cover")
                assertTrue("libProfileEdge" !in k.all())
            }
            k.edit().putInt("userEdge", 0).putInt("libProfileEdge", 1).apply(); UiPref.load()
            UiPref.bannerEdge = 0; UiPref.save(); UiPref.load(); assertEquals(0, UiPref.bannerEdge)
        } finally { k.edit().remove("libProfileEdge").apply(); UiPref.bannerEdge = 0; UiPref.save() }
    }

    /** 两张画面差得明显的像素占多少（小标上的呼吸点一直在动，不能要求逐个相同） */
    private fun changed(a: IntArray, b: IntArray) = a.indices.count { a[it] != b[it] } / a.size.toFloat()
    private fun same(a: IntArray, b: IntArray, why: String) = assertTrue(changed(a, b) < .002f, "$why：${changed(a, b)}")

    /** 更新弹窗：在更新页里不弹，弹着时进更新页就收起，离开后不补弹；别的页面照常弹，播放页盖着更新页时也算别的页面 */
    private fun Ui.dialogStaysOffUpdatePage() {
        val auto = Updater.autoOn; Updater.setAuto(false) // 启动时的自动检查会联网，改掉这里摆的结果
        val found = Updater.Info(true, "v99.0.0", "## 改进\n- 一条说明", null, "https://example.invalid", null, "4d344bba0ebfd2d25b36d27057d017440c82d65f")
        fun pop() { Updater.dialog = found; run(900) }
        try {
            Updater.preview(found, at = System.currentTimeMillis())
            val home = pixels()
            nav.push(Page.SetSub("update")); run(3_000); val page = pixels()
            pop(); assertNull(Updater.dialog); same(page, pixels(), "更新页里没有弹窗")
            nav.back(); run(900); assertNull(Updater.dialog); same(home, pixels(), "离开后没有补弹")
            pop(); assertNotNull(Updater.dialog); assertTrue(changed(home, pixels()) > .2f, "主页照常弹")
            nav.push(Page.SetSub("update")); run(3_000); assertNull(Updater.dialog); same(page, pixels(), "进更新页就收起")
            nav.player = true; run(900); pop(); assertNotNull(Updater.dialog, "播放页盖着时照常弹")
            nav.player = false; run(900); assertNull(Updater.dialog)
        } finally { Updater.setAuto(auto) }
    }

    @Test fun phoneDialogStaysOffUpdatePage() = app(412, 892) { dialogStaysOffUpdatePage() }
    @Test fun wideDialogStaysOffUpdatePage() = app(1280, 800) { dialogStaysOffUpdatePage() }

    private class UiThread : CoroutineDispatcher() {
        private val tasks = ConcurrentLinkedQueue<Runnable>()
        override fun dispatch(context: CoroutineContext, block: Runnable) { tasks += block }
        fun drain() { while (true) (tasks.poll() ?: return).run() }
    }

    private class Ui(val scene: ImageComposeScene, val nav: Nav, val thread: UiThread) {
        var now = 0L
        fun run(ms: Long, nap: Long = 0) {
            val end = now + ms
            while (now < end) { thread.drain(); scene.render(now * 1_000_000).close(); now += STEP; if (nap > 0) Thread.sleep(nap) }
        }
        fun pixels(): IntArray = scene.render(now * 1_000_000).use { img -> Bitmap.makeFromImage(img).use { b -> IntArray(b.width * b.height) { b.getColor(it % b.width, it / b.width) } } }
    }

    private fun app(w: Int, h: Int, dens: Float = 1f, body: Ui.() -> Unit) {
        val lang = Plat.prefs("ui").getString("lang", I18n.AUTO) ?: I18n.AUTO
        I18n.set(I18n.ZH_CN)
        val thread = UiThread()
        val scene = ImageComposeScene((w * dens).toInt(), (h * dens).toInt(), Density(dens), thread) { NekoTheme { Root() } }
        try {
            thread.drain(); scene.render(0); thread.drain()
            if (Onboard.showing) Onboard.finish()
            val nav = assertNotNull(Keys.nav)
            nav.stack.clear(); nav.tab = 0
            Ui(scene, nav, thread).apply { now = STEP; run(800); body() }
        } finally { scene.close(); I18n.set(lang) }
    }

    private companion object { const val STEP = 16L }
}
