package cc.catsuki.nekoplay

import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.unit.Density
import org.jetbrains.skia.EncodedImageFormat
import java.io.File
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

/** 设置 → 外观 →「背景色」：深色、浅色各存一个底色，配色层次按默认来；设了 SHOT_DIR 时存设置页、首页、播放页的图 */
class BgColorTest {
    @AfterTest fun tearDown() { TestEnv.init(); BgColor.reset(); ThemePref.set(0) }

    private fun lum(c: Color) = ColorPick.lch(c.toArgb()).first

    @Test fun savesAndLoadsPerMode() {
        TestEnv.init()
        BgColor.set(false, BgColor.parse("#F3EFE6"))
        BgColor.set(true, BgColor.parse("11141c"))
        BgColor.light = null; BgColor.dark = null
        BgColor.load()
        assertEquals("#F3EFE6", BgColor.light?.let(BgColor::hex))
        assertEquals("#11141C", BgColor.dark?.let(BgColor::hex))
        BgColor.set(true, null)
        BgColor.load()
        assertNull(BgColor.dark, "恢复默认后存的是空")
        assertEquals("#F3EFE6", BgColor.light?.let(BgColor::hex), "只动了深色，浅色不受影响")
    }

    @Test fun parseIgnoresAlphaAndJunk() {
        assertEquals(0xFF112233.toInt(), BgColor.parse("#80112233"))
        assertNull(BgColor.parse("#12345"))
        assertNull(BgColor.parse("zzzzzz"))
    }

    @Test fun defaultPaletteUntouchedWhenUnset() {
        BgColor.reset()
        assertSame(Light, BgColor.apply(Light))
        assertSame(Dark, BgColor.apply(Dark))
    }

    @Test fun lightLayersFollowDefaultOrder() {
        val v = BgColor.parse("#F3EFE6")!!
        BgColor.light = v
        val p = BgColor.apply(Light)
        assertEquals(Color(v), p.page)
        assertTrue(lum(p.bar) < lum(p.page) && lum(p.sheet) > lum(p.page) && lum(p.pop) > lum(p.page) && lum(p.ph) < lum(p.bar), "浅色层次：占位 < 栏位 < 页面 < 卡片、弹窗")
        assertEquals(Light.k, p.k, "文字颜色不动")
        assertEquals(Light.p, p.p, "主色不动")
        assertSame(Dark, BgColor.apply(Dark), "浅色的设置不影响深色")
        // 接近纯白时卡片改暗一档，和页面分得开
        BgColor.light = BgColor.parse("#FFFFFF")
        val w = BgColor.apply(Light)
        assertTrue(lum(w.sheet) < lum(w.page) - .02, "纯白底的卡片要比页面暗一点")
    }

    @Test fun darkLayersAndPureBlack() {
        val v = BgColor.parse("#11141C")!!
        BgColor.dark = v
        val p = BgColor.apply(Dark)
        assertEquals(Color(v), p.page)
        assertEquals(p.page, p.bar); assertEquals(p.page, p.sheet); assertEquals(p.page, p.tagFg)
        assertTrue(lum(p.pop) > lum(p.page) && lum(p.ph) < lum(p.page))
        BgColor.dark = BgColor.parse("#000000")
        val b = BgColor.apply(Dark)
        assertNotEquals(b.page, b.ph, "纯黑底的占位块要看得出来")
        assertTrue((b.pop.toArgb() shr 16 and 255) >= 20, "纯黑底的弹窗要在屏幕上看得出来：${BgColor.hex(b.pop.toArgb())}")
        assertTrue((b.ph.toArgb() shr 16 and 255) >= 20, "纯黑底的占位块要在屏幕上看得出来：${BgColor.hex(b.ph.toArgb())}")
    }

    @Test fun skinLayersKept() {
        // YT Music 皮肤卡片比页面亮：换底色后卡片仍然比页面亮，差不多亮那么多
        val yt = SkinBuiltins.ALL.first { it.id == "skin_ytmusic" }.palette!!.toPal()
        BgColor.dark = BgColor.parse("#11141C")
        val p = BgColor.apply(yt)
        assertEquals(Color(BgColor.dark!!), p.page)
        val before = lum(yt.sheet) - lum(yt.page)
        val after = lum(p.sheet) - lum(p.page)
        assertTrue(before > .05 && kotlin.math.abs(after - before) < .02, "卡片亮度差 $before → $after")
    }

    @Test fun readabilityHint() {
        assertTrue(BgColor.readable(false, BgColor.parse("#F3EFE6")!!))
        assertFalse(BgColor.readable(false, BgColor.parse("#333333")!!))
        assertTrue(BgColor.readable(true, BgColor.parse("#11141C")!!))
        assertFalse(BgColor.readable(true, BgColor.parse("#E0E0E0")!!))
    }

    @Test fun hslRoundTrip() {
        for (hx in listOf("#F3EFE6", "#11141C", "#7A3FB0")) {
            val v = BgColor.parse(hx)!!
            val (h, s, l) = BgColor.hsl(v)
            val back = BgColor.fromHsl(h, s, l)
            for (sh in listOf(16, 8, 0)) assertTrue(kotlin.math.abs((v shr sh and 255) - (back shr sh and 255)) <= 1, "$hx → ${BgColor.hex(back)}")
        }
    }

    @Test fun shots() {
        val dir = System.getenv("SHOT_DIR") ?: return
        TestEnv.init()
        Boot.initFast()
        val out = File(dir).apply { mkdirs() }
        val real = Plat.impl
        // 手机竖屏布局：借桌面实现，平台名换成 android
        Plat.impl = object : PlatImpl by real { override val name = "android" }
        val q = listOf(
            Track("b1", "风停在海边", "南岸乐队", "海", 222_000, null),
            Track("b2", "雨后的街角", "林间", "雨季", 198_000, null),
        )
        val saved = Engine.state.value
        try {
            Engine.state.value = PlayState(q, 0)
            for (dark in listOf(false, true)) {
                ThemePref.set(if (dark) 2 else 1)
                for (custom in listOf(false, true)) {
                    BgColor.set(dark, if (!custom) null else BgColor.parse(if (dark) "#11141C" else "#F3EFE6"))
                    for (view in listOf("settings", "home", "player")) {
                        PlayerBus.openSeq.value = 0
                        val s = ImageComposeScene(412 * 2, 1000 * 2, Density(2f)) { NekoTheme { Root() } }
                        var t = 0L
                        repeat(4) { s.render(t); t += 50_000_000L }
                        Keys.nav?.let { nav ->
                            nav.stack.clear(); nav.tab = 0
                            if (view == "settings") nav.push(Page.SetSub("look"))
                        }
                        if (view == "player") PlayerBus.openSeq.value = 1
                        repeat(40) { s.render(t); t += 50_000_000L }
                        val name = "${if (dark) "dark" else "light"}-${if (custom) "custom" else "default"}-$view.png"
                        File(out, name).writeBytes(s.render(t).encodeToData(EncodedImageFormat.PNG)!!.bytes)
                        s.close()
                    }
                }
            }
        } finally {
            Plat.impl = real; Engine.state.value = saved; PlayerBus.openSeq.value = 0
        }
    }
}
