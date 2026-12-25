package cc.catsuki.nekoplay

import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.unit.Density
import org.jetbrains.skia.EncodedImageFormat
import java.io.File
import kotlin.test.Test

/** 临时：设置各页出图 */
class RegroupShotsTmpTest {
    @Test fun shots() {
        val out = File(System.getenv("SHOT_DIR") ?: return).apply { mkdirs() }
        TestEnv.init(); Boot.initFast(); I18n.set(I18n.ZH_CN)
        updAutoCheckOnOpen = false
        val real = Plat.impl
        val phone = object : PlatImpl by real { override val name = "android"; override val notifyButtons = true; override val supportsTaskbarLyric = false }
        val pages = listOf("home" to Page.SetSub("home"), "homelayout" to Page.HomeLayout, "cover" to Page.ProfileBg, "update" to Page.SetSub("update"))
        try {
            for (wide in listOf(false, true)) for ((sec, page) in pages) {
                if (wide && sec != "home") continue
                val d = if (wide) 1.4f else 1.7f
                Plat.impl = if (wide) real else phone
                Screen.wide = wide
                ThemePref.set(1); AppTheme.set(0)
                val s = ImageComposeScene(((if (wide) 1280 else 412) * d).toInt(), (1500 * d).toInt(), Density(d)) { NekoTheme { Root() } }
                var ms = 0L
                fun pump(t: Long) { val e = ms + t; while (ms < e) { s.render(ms * 1_000_000); Thread.sleep(8); ms += 16 } }
                try {
                    pump(200)
                    if (Onboard.showing) Onboard.finish()
                    Keys.nav?.let { n -> n.stack.clear(); n.sheet = null; n.push(Page.Settings); n.push(page) }
                    pump(1200)
                    File(out, "${if (wide) "pc" else "phone"}-$sec-light.png").writeBytes(s.render(ms * 1_000_000).encodeToData(EncodedImageFormat.PNG)!!.bytes)
                } finally { s.close() }
            }
        } finally { Plat.impl = real; Screen.wide = false; ThemePref.set(0); updAutoCheckOnOpen = true }
    }
}
