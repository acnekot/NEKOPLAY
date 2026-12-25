package cc.catsuki.nekoplay

import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.unit.Density
import org.jetbrains.skia.EncodedImageFormat
import java.io.File
import kotlin.test.Test

/** 临时出图，开 PR 前删 */
class AlphaShotsTmpTest {
    @Test fun shots() {
        val out = File(System.getenv("SHOT_DIR") ?: return).apply { mkdirs() }
        TestEnv.init()
        Boot.initFast()
        val real = Plat.impl
        val phone = object : PlatImpl by real { override val name = "android" }
        class Shot(val name: String, val wide: Boolean, val dark: Boolean, val lang: String = I18n.ZH_CN)
        val shots = listOf(
            Shot("phone-light", false, false), Shot("phone-dark", false, true), Shot("wide-light", true, false), Shot("wide-dark", true, true),
            Shot("phone-en", false, false, I18n.EN), Shot("phone-ja", false, false, I18n.JA), Shot("phone-tw", false, false, I18n.ZH_TW),
        )
        try {
            for (sh in shots) {
                Plat.impl = if (sh.wide) real else phone
                I18n.set(sh.lang); ThemePref.set(if (sh.dark) 2 else 1)
                val dens = if (sh.wide) 1.5f else 2f
                val s = ImageComposeScene(((if (sh.wide) 1280 else 412) * dens).toInt(), ((if (sh.wide) 800 else 892) * dens).toInt(), Density(dens)) { NekoTheme { Root() } }
                var t = 0L
                repeat(4) { s.render(t); t += 50_000_000L }
                if (Onboard.showing) Onboard.finish()
                Keys.nav?.let { it.stack.clear(); it.tab = 0; it.push(Page.SetSub("about")) }
                repeat(60) { s.render(t); t += 50_000_000L; Thread.sleep(5) }
                File(out, "${sh.name}.png").writeBytes(s.render(t).encodeToData(EncodedImageFormat.PNG)!!.bytes)
                s.close()
            }
        } finally { Plat.impl = real; I18n.set(I18n.AUTO); ThemePref.set(0) }
    }
}
