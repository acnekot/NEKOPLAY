package cc.catsuki.nekoplay

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.unit.IntSize
import kotlinx.coroutines.runBlocking
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** 新主题系统：整套颜色够不够清楚、画压到多淡、关掉能不能回到原来的样子、底栏怎么改都进得了设置 */
class OutfitTest {
    @BeforeTest fun setUp() { TestEnv.init(); reset() }
    @AfterTest fun reset() {
        Labs.set(Labs.OUTFIT, false); Outfit.baked = null
        Plat.prefs("ui").edit().remove("outfit").remove("outfitBlur").remove("outfitCover").remove("outfitSeed").remove("nav_items").apply()
        Outfit.load(); NavItems.load(); AppTheme.set(0); SkinStore.select(""); UiPref.showTopBar = true
    }

    private fun atLeast(min: Double, a: Color, b: Color, what: String) = OutfitTone.contrast(a, b).let { assertTrue(it >= min, "$what 只有 ${"%.2f".format(it)}:1") }

    @Test fun palettesAreReadable() {
        // 自带的四套，再加几张极端照片会取到的颜色：很艳的红、黄、蓝，和纯灰
        val seeds = Outfit.KITS.flatMap { listOf(it.id to it.dark, it.id to it.light) } +
            listOf("红" to OutfitSeed(.6, .25, 25.0), "黄" to OutfitSeed(.9, .19, 105.0), "蓝" to OutfitSeed(.4, .3, 265.0), "灰" to OutfitSeed(.5, .0, 0.0))
        for ((n, s) in seeds) for (dark in listOf(true, false)) {
            val p = OutfitTone.pal(s, dark); val at = "$n ${if (dark) "深" else "浅"}"
            for ((bg, name) in listOf(p.page to "页面", p.sheet to "弹窗", p.bar to "栏位", p.pop to "浮层")) {
                atLeast(7.0, p.k, bg, "$at 正文在$name"); atLeast(4.5, p.s, bg, "$at 次要文字在$name")
            }
            atLeast(4.5, p.p, p.page, "$at 重点色当文字"); atLeast(3.0, Color.White, p.p, "$at 按钮上的白字")
            assertEquals(dark, p.dark)
        }
    }

    /** 页面那张图上随便哪一小块（6×6，大约一个笔画的范围）放次要文字都看得清；留一点出图取整的误差 */
    private fun worst(img: ImageBitmap, pal: Pal, rows: ClosedFloatingPointRange<Float> = 0f..1f): Double {
        val px = Plat.impl.pixels(img); val text = OutfitTone.lum(pal.s.toArgb()); var low = 99.0; val n = 6
        for (y in (img.height * rows.start).toInt() until (img.height * rows.endInclusive).toInt() - n step n) for (x in 0 until img.width - n step n) {
            var l = 0.0
            for (dy in 0 until n) for (dx in 0 until n) l += OutfitTone.lum(px[(y + dy) * img.width + x + dx])
            low = minOf(low, OutfitTone.contrast(l / (n * n), text))
        }
        return low
    }

    @Test fun textStaysReadableOverEveryPicture() {
        for (kit in Outfit.KITS) for (dark in listOf(true, false)) for (size in listOf(IntSize(412, 892), IntSize(1280, 800))) for (cover in listOf(0f, .4f)) {
            val pal = Outfit.palOf(kit.id, dark)
            val b = Outfit.render(Outfit.Key(kit.id, dark, size.width, size.height, 0f, cover, 0), null, pal)
            val at = "${kit.name} ${if (dark) "深" else "浅"} ${size.width}x${size.height} 压底 $cover"
            assertEquals(size.width to size.height, b.page.width to b.page.height)
            worst(b.page, pal).let { assertTrue(it >= 4.3, "$at 页面最差 ${"%.2f".format(it)}:1") }
            // 手机播放页中间是封面，只看顶栏和歌名往下
            if (size.width < size.height) listOf(0f..0.08f, .60f..1f).forEach { r -> worst(b.player, pal, r).let { assertTrue(it >= 4.3, "$at 播放页 $r 最差 ${"%.2f".format(it)}:1") } }
            else worst(b.player, pal).let { assertTrue(it >= 4.3, "$at 宽屏播放页最差 ${"%.2f".format(it)}:1") }
        }
    }

    @Test fun brightPhotoWorksInDarkMode() = runBlocking {
        // 上半白、下半亮黄，深色模式最难办的一种
        val w = 300; val h = 600
        val img = Plat.impl.fromPixels(IntArray(w * h) { if (it / w < h / 2) 0xFFFFFFFF.toInt() else 0xFFFFE27A.toInt() }, w, h)
        val f = java.io.File.createTempFile("outfit", ".jpg").apply { deleteOnExit() }
        Plat.impl.saveJpeg(img, f)
        Outfit.setPhoto(f.readBytes())
        assertEquals(Outfit.PHOTO, Outfit.id)
        for (dark in listOf(true, false)) {
            val pal = Outfit.pal(dark)
            val b = Outfit.render(Outfit.Key(Outfit.PHOTO, dark, 412, 892, .35f, 0f, 1), Outfit.photo, pal)
            worst(b.page, pal).let { assertTrue(it >= 4.3, "照片 $dark 最差 ${"%.2f".format(it)}:1") }
        }
        Outfit.load()
        assertEquals(Outfit.PHOTO, Outfit.id, "重启后还是自己的照片")
    }

    @Test fun turningItOffRestoresTheOldLook() {
        val skin = SkinStore.BUILTINS.first { !it.paletteOnly }
        SkinStore.select(skin.id); BgColor.set(true, 0xFF101010.toInt())
        try {
            assertNotNull(SkinStore.active())
            Labs.set(Labs.OUTFIT, true)
            assertNull(SkinStore.active(), "开着时旧皮肤不画"); assertNull(SkinStore.activePal()); assertFalse(Bg.on)
            Outfit.pick("pine")
            Labs.set(Labs.OUTFIT, false)
            assertEquals(skin.id, SkinStore.active()?.id, "关掉就回来"); assertEquals(0xFF101010.toInt(), BgColor.dark)
        } finally { BgColor.reset() }
    }

    @Test fun choiceIsRemembered() {
        assertEquals("night", Outfit.id)
        Outfit.pick("sunset"); Outfit.tune(blur = .8f, cover = .2f); Outfit.saveTune()
        Outfit.load()
        assertEquals("sunset", Outfit.id); assertEquals(.8f, Outfit.blur); assertEquals(.2f, Outfit.cover)
        Plat.prefs("ui").edit().putString("outfit", "没有这一套").apply(); Outfit.load()
        assertEquals("night", Outfit.id, "认不得的退回默认")
    }

    // ---------- 底栏 ----------
    private fun ids() = NavItems.shown.map { it.id }

    @Test fun tabBarKeepsItsLimits() {
        assertEquals(listOf("home", "library"), ids(), "没改过时和原来一样")
        assertEquals(NavItems.Refuse.HOME, NavItems.toggle("home"))
        assertEquals(NavItems.Refuse.MIN, NavItems.toggle("library"))
        assertNull(NavItems.toggle("search")); assertNull(NavItems.toggle("recent")); assertNull(NavItems.toggle("stats"))
        assertEquals(NavItems.Refuse.MAX, NavItems.toggle("local"), "最多 5 个")
        assertEquals(5, ids().size)
        val from = NavItems.listed.indexOfFirst { it.first == "stats" }
        NavItems.move(from, 0)
        assertEquals("stats", ids().first())
        NavItems.load()
        assertEquals("stats", ids().first(), "重启后顺序还在")
        val undo = NavItems.reset()
        assertEquals(listOf("home", "library"), ids()); undo(); assertEquals("stats", ids().first())
    }

    @Test fun settingsIsAlwaysReachable() {
        NavItems.toggle("search"); NavItems.toggle("library")
        assertEquals(listOf("home", "search"), ids(), "有顶栏时头像能进设置")
        UiPref.showTopBar = false
        assertEquals(listOf("home", "search", "settings"), ids(), "顶栏关着、曲库也没放，留一个设置")
        listOf("recent", "stats", "local").forEach { NavItems.toggle(it) }
        assertEquals(5, ids().size); assertTrue("settings" in ids() && "home" in ids())
        Plat.prefs("ui").edit().putString("nav_items", "乱七八糟,search:1,search:1").apply(); NavItems.load()
        assertTrue("home" in ids() && "settings" in ids(), "存坏了也进得了主页和设置")
    }

    @Test fun tabsSlideInBarOrder() {
        NavItems.toggle("search")
        NavItems.move(NavItems.listed.indexOfFirst { it.first == "library" }, 0)
        assertEquals(0, NavItems.tabPos(1)); assertEquals(1, NavItems.tabPos(0))
        NavItems.reset(); AppTheme.set(2)
        assertEquals(listOf("home", "search", "library"), ids(), "Spotify 主题默认带搜索")
        assertEquals(listOf(0, 1, 2), listOf(0, 2, 1).map { NavItems.tabPos(it) })
    }

    @Test fun everyIconParses() {
        for (kit in Outfit.KITS) for (e in NavItems.ALL) {
            val d = NavItems.icon(e.id, kit.id).substringAfter('|')
            assertTrue(androidx.compose.ui.graphics.vector.PathParser().parsePathString(d).toNodes().size > 1, "${kit.id} ${e.id}")
        }
    }
}
