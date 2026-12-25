package cc.catsuki.nekoplay

import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.unit.Density
import org.jetbrains.skia.EncodedImageFormat
import java.io.File
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** 设置 → 首页与曲库 →「显示顶栏」：开关存得住；手机上关掉后曲库最底下有设置入口（设了 SHOT_DIR 时存开 / 关两张预览图） */
class TopBarToggleTest {
    @AfterTest fun tearDown() { UiPref.showTopBar = true; UiPref.save() }

    @Test fun switchSavesAndLoads() {
        TestEnv.init()
        UiPref.showTopBar = false; UiPref.save()
        UiPref.showTopBar = true
        UiPref.load()
        assertFalse(UiPref.showTopBar)
        UiPref.showTopBar = true; UiPref.save()
        UiPref.load()
        assertTrue(UiPref.showTopBar)
    }

    @Test fun phoneLibraryRendersWithAndWithoutTopBar() {
        TestEnv.init()
        Boot.initFast()
        val real = Plat.impl
        val dir = System.getenv("SHOT_DIR")?.let { File(it).apply { mkdirs() } }
        // 顶栏只在手机（安卓 / iOS）竖屏出现：借桌面实现，把平台名换成 android
        Plat.impl = object : PlatImpl by real { override val name = "android" }
        try {
            for (on in listOf(true, false)) {
                UiPref.showTopBar = on
                for (tab in listOf(0, 1)) {
                    val s = ImageComposeScene(412 * 2, 1100 * 2, Density(2f)) { NekoTheme { Root() } }
                    var t = 0L
                    repeat(4) { s.render(t); t += 50_000_000L }
                    Keys.nav?.let { it.stack.clear(); it.tab = tab }
                    repeat(40) { s.render(t); t += 50_000_000L }
                    val img = s.render(t)
                    dir?.let { File(it, "topbar-${if (on) "on" else "off"}-${if (tab == 0) "home" else "library"}.png").writeBytes(img.encodeToData(EncodedImageFormat.PNG)!!.bytes) }
                    s.close()
                }
            }
        } finally { Plat.impl = real }
    }
}
