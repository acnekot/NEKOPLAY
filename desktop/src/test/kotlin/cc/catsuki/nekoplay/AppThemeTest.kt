package cc.catsuki.nekoplay

import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** 外观主题：选主题带上配套播放页和布局、老设置迁移、主题配色；自定义字体的文件判断和名字读取 */
class AppThemeTest {
    @AfterTest fun tearDown() { AppTheme.set(0); PlayerLayout.setStyle(0); LayoutTheme.set(0); SkinStore.select(""); Plat.prefs("ui").edit().remove("app_theme").apply() }

    @Test fun themeBringsMatchingPlayerAndLayout() {
        TestEnv.init()
        AppTheme.set(2)
        assertTrue(AppTheme.spotify && AppTheme.custom && PlayerLayout.spotify)
        assertFalse(LayoutTheme.disc)
        AppTheme.set(3)
        assertTrue(AppTheme.ytm && PlayerLayout.ytm)
        AppTheme.set(1)
        assertTrue(AppTheme.disc && LayoutTheme.disc && PlayerLayout.disc)
        // NEKOPLAY 主题下选过封面沉浸的，换回来时保留
        AppTheme.set(0); PlayerLayout.setStyle(1); AppTheme.set(0)
        assertTrue(PlayerLayout.cover)
        assertTrue(AppTheme.playerFollows)
        PlayerLayout.setStyle(4)
        assertFalse(AppTheme.playerFollows)
    }

    /** 像素主题是 NEKOPLAY 的底子：不换底栏顶栏和配色，来回切也不动选好的播放页 */
    @Test fun pixelKeepsNekoplayBase() {
        TestEnv.init()
        PlayerLayout.setStyle(1)
        AppTheme.set(4)
        assertTrue(AppTheme.pixel); assertFalse(AppTheme.custom || AppTheme.thirdTab || AppTheme.disc)
        assertNull(AppTheme.palOf(4, true)); assertTrue(PlayerLayout.cover && AppTheme.playerFollows)
        AppTheme.set(0)
        assertTrue(PlayerLayout.cover)
        AppTheme.set(2); AppTheme.set(4)
        assertEquals(0, PlayerLayout.style)
    }

    @Test fun savedThemeLoads() {
        TestEnv.init()
        AppTheme.set(3)
        AppTheme.id = 0
        AppTheme.load()
        assertEquals(3, AppTheme.id)
        Plat.prefs("ui").edit().putInt("app_theme", 9).apply()
        LayoutTheme.set(0)
        AppTheme.load()
        assertEquals(0, AppTheme.id, "存了坏值按旧设置重新推断")
    }

    @Test fun oldSettingsMigrate() {
        TestEnv.init()
        val k = Plat.prefs("ui")
        k.edit().remove("app_theme").apply()
        SkinStore.select("skin_ytmusic"); LayoutTheme.set(0)
        AppTheme.load()
        assertEquals(3, AppTheme.id, "用 YT Music 皮肤的进 YT Music 主题")
        assertEquals("", SkinStore.activeId, "皮肤卸掉，配色由主题给")
        k.edit().remove("app_theme").apply()
        LayoutTheme.set(1)
        AppTheme.load()
        assertEquals(1, AppTheme.id, "唱片布局进唱片主题")
        k.edit().remove("app_theme").apply()
        LayoutTheme.set(0); PlayerLayout.setStyle(4)
        AppTheme.load()
        assertEquals(0, AppTheme.id)
        assertEquals(4, PlayerLayout.style, "迁移不动原来选的播放页")
    }

    @Test fun themePalettes() {
        assertNull(AppTheme.palOf(0, true))
        assertNull(AppTheme.palOf(1, false))
        val sp = assertNotNull(AppTheme.palOf(2, true))
        assertTrue(sp.dark)
        assertEquals(androidx.compose.ui.graphics.Color(0xFF121212), sp.page)
        val yt = assertNotNull(AppTheme.palOf(3, false))
        assertFalse(yt.dark)
        assertEquals(androidx.compose.ui.graphics.Color.White, yt.page)
    }

    @Test fun bareBenchLabSettingFallsBackToFlat() {
        TestEnv.init()
        Plat.prefs("ui").edit().putInt("look", 0).apply()
        Look.load()
        assertTrue(Look.flat)
        assertEquals(1, Plat.prefs("ui").getInt("look", 0))
    }

    @Test fun customBgSwitchKeepsValues() {
        TestEnv.init()
        BgColor.set(true, 0xFF101820.toInt())
        try {
            CustomBg.set(false)
            assertNull(BgColor.active(true), "关掉总开关不用自定义底色")
            assertEquals(Dark, BgColor.apply(Dark))
            assertEquals(0xFF101820.toInt(), BgColor.of(true), "设过的值还在")
            CustomBg.set(true)
            assertEquals(0xFF101820.toInt(), BgColor.active(true))
            CustomBg.on = false; CustomBg.load()
            assertTrue(CustomBg.on)
        } finally { CustomBg.set(true); BgColor.reset() }
    }

    @Test fun fontFileChecks() {
        assertFalse(CustomFont.looksLikeFont(ByteArray(200)))
        assertFalse(CustomFont.looksLikeFont("hello world, this is not a font at all, really not one".repeat(3).toByteArray()))
        assertTrue(CustomFont.looksLikeFont(byteArrayOf(0, 1, 0, 0) + ByteArray(100)))
        assertTrue(CustomFont.looksLikeFont("OTTO".toByteArray() + ByteArray(100)))
        assertEquals("Test Sans Regular", CustomFont.fontName(fakeFont("Test Sans Regular")))
    }

    /** 只带一张 name 表的最小 sfnt：够测名字读取 */
    private fun fakeFont(full: String): ByteArray {
        val str = full.toByteArray(Charsets.UTF_16BE)
        val nameOff = 12 + 16
        val out = java.io.ByteArrayOutputStream()
        fun u16(v: Int) { out.write(v shr 8 and 255); out.write(v and 255) }
        fun u32(v: Int) { u16(v ushr 16); u16(v and 0xFFFF) }
        u32(0x00010000); u16(1); u16(16); u16(0); u16(0)
        out.write("name".toByteArray()); u32(0); u32(nameOff); u32(6 + 12 + str.size)
        u16(0); u16(1); u16(6 + 12)
        u16(3); u16(1); u16(0x409); u16(4); u16(str.size); u16(0)
        out.write(str)
        repeat(64) { out.write(0) }
        return out.toByteArray()
    }
}
