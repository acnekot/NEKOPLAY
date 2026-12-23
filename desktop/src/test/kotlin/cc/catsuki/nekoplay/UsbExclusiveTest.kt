package cc.catsuki.nekoplay

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Density
import cc.catsuki.nekoplay.mix.MixPlanner
import org.jetbrains.skia.EncodedImageFormat
import java.io.File
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/** 独占 USB 通道：开关交给平台、状态照平台报的显示；播放页「更多」里排在音质后面；独占时不做混音过渡 */
class UsbExclusiveTest {
    private val applied = mutableListOf<Boolean>()
    private val host = object : UsbExclusive.Host { override fun apply(on: Boolean) { applied += on } }
    private val t = Track("123", "跟着我一辈子", "杜德伟", "滚石香港黄金十年", 240_000, null, artists = listOf("a1" to "杜德伟"), albumId = "77")

    private var keepLang = I18n.AUTO

    @BeforeTest fun setUp() {
        TestEnv.init(); UsbExclusive.set(false); applied.clear()
        keepLang = Plat.prefs("ui").getString("lang", I18n.AUTO) ?: I18n.AUTO
        I18n.set(I18n.ZH_CN)
    }
    @AfterTest fun tearDown() { UsbExclusive.host = null; UsbExclusive.set(false); UsbExclusive.report(UsbExclusive.Status()); I18n.set(keepLang) }

    @Test fun formats() {
        assertEquals("44.1 kHz · 16 bit", UsbExclusive.fmt(44_100, 16))
        assertEquals("96 kHz · 24 bit", UsbExclusive.fmt(96_000, 24))
        assertEquals("48 kHz", UsbExclusive.fmt(48_000, 0))
        assertEquals("44.1–384 kHz", UsbExclusive.rangeOf(listOf(48_000, 384_000, 44_100, 96_000)))
        assertEquals("48 kHz", UsbExclusive.rangeOf(listOf(48_000, 48_000)))
        assertEquals("", UsbExclusive.rangeOf(emptyList()))
    }

    @Test fun switchGoesToPlatformAndIsSaved() {
        assertFalse(UsbExclusive.available, "没接平台时没有这个功能")
        UsbExclusive.host = host
        assertTrue(UsbExclusive.available)
        assertEquals(listOf(false), applied, "接上时按现在的开关同步一次")
        UsbExclusive.set(true)
        UsbExclusive.set(true)
        assertEquals(listOf(false, true), applied, "同样的值不重复下发")
        assertTrue(Plat.prefs("play").getBoolean("usbExclusive", false))
    }

    @Test fun noMixWhileEngaged() {
        UsbExclusive.host = host
        UsbExclusive.set(true)
        UsbExclusive.report(UsbExclusive.Status(UsbExclusive.State.NO_DEVICE))
        assertFalse(UsbExclusive.engaged, "没接声卡不算占着")
        UsbExclusive.report(UsbExclusive.Status(UsbExclusive.State.BIT_PERFECT, "FiiO KA17", "44.1 kHz · 16 bit"))
        assertTrue(UsbExclusive.engaged)
        assertFalse(MixPlanner.active, "独占时不做混音过渡")
        UsbExclusive.set(false)
        assertFalse(UsbExclusive.engaged)
    }

    @Test fun playerMoreItem() {
        val nav = Nav()
        playerMore(nav, t)
        assertFalse(nav.sheet!!.items.any { it.label.startsWith("独占 USB 通道") }, "没有平台支持时不显示")
        UsbExclusive.host = host
        playerMore(nav, t)
        val labels = assertNotNull(nav.sheet).items.map { it.label }
        val q = labels.indexOfFirst { it.startsWith("音质：") }
        assertEquals("独占 USB 通道", labels[q + 1])
        UsbExclusive.set(true)
        UsbExclusive.report(UsbExclusive.Status(UsbExclusive.State.BIT_PERFECT, "FiiO KA17", "44.1 kHz · 16 bit"))
        playerMore(nav, t)
        assertTrue(nav.sheet!!.items.any { it.label == "独占 USB 通道 · 原样直通" })
        nav.sheet!!.items.first { it.label.startsWith("独占 USB 通道") }.run()
        assertEquals("独占 USB 通道", nav.sheet?.title, "点了打开独占面板")
        assertNotNull(nav.sheet?.body)
    }

    /** 几种状态各渲染一张（深浅色）；设了 SHOT_DIR 时存图 */
    @Test fun renders() {
        UsbExclusive.host = host
        fun shot(name: String, pal: Pal, more: Boolean = false) {
            val nav = Nav()
            if (more) playerMore(nav, t) else usbExclusiveSheet(nav)
            val scene = ImageComposeScene(412 * 2, 860 * 2, Density(2f)) {
                CompositionLocalProvider(LocalPal provides pal, LocalNav provides nav) {
                    Box(Modifier.fillMaxSize().background(pal.page)) { ActionSheet() }
                }
            }
            try {
                var img = scene.render(0)
                repeat(30) { img = scene.render((it + 1) * 50_000_000L) }
                System.getenv("SHOT_DIR")?.let { File(it).apply { mkdirs() }.resolve("usb-$name.png").writeBytes(img.encodeToData(EncodedImageFormat.PNG)!!.bytes) }
            } finally { scene.close() }
        }
        val dac = "FiiO KA17"
        val rates = "44.1–384 kHz"
        try {
            for ((pal, mode) in listOf(Dark to "dark", Light to "light")) {
                UsbExclusive.set(false); UsbExclusive.report(UsbExclusive.Status(UsbExclusive.State.NO_DEVICE))
                shot("no-device-$mode", pal)
                UsbExclusive.report(UsbExclusive.Status(UsbExclusive.State.OFF, dac))
                shot("off-$mode", pal)
                UsbExclusive.set(true); UsbExclusive.report(UsbExclusive.Status(UsbExclusive.State.BIT_PERFECT, dac, "44.1 kHz · 16 bit", rates))
                shot("bit-perfect-$mode", pal)
                shot("player-more-$mode", pal, more = true)
            }
            UsbExclusive.report(UsbExclusive.Status(UsbExclusive.State.RATE_ONLY, dac, "96 kHz · 32 bit", rates))
            shot("rate-only-dark", Dark)
            UsbExclusive.report(UsbExclusive.Status(UsbExclusive.State.NO_MATCH, dac, "22.05 kHz · 16 bit", rates))
            shot("no-match-dark", Dark)
            UsbExclusive.report(UsbExclusive.Status(UsbExclusive.State.OLD_SYSTEM, dac))
            shot("old-system-dark", Dark)
        } finally { UsbExclusive.set(false) }
    }
}
