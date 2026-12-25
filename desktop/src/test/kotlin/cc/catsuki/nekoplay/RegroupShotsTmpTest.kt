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
        TestEnv.init()
        Boot.initFast()
        I18n.set(I18n.ZH_CN)
        val real = Plat.impl
        val phone = object : PlatImpl by real {
            override val name = "android"
            override val notifyButtons = true
            override val supportsTaskbarLyric = false
        }
        val list = listOf("p-index", "p-look", "p-storage", "p-play", "p-bgcolor", "p-monet", "p-notify", "d-look", "p-studio", "w-index", "w-look")
        try {
            for (id in list) {
                val wide = id.startsWith("w")
                val sec = id.drop(2)
                val d = if (wide) 1.4f else 1.7f
                Plat.impl = if (wide) real else phone
                Screen.wide = wide
                ThemePref.set(if (id.startsWith("d")) 2 else 1)
                AppTheme.set(0)
                val h = if (sec == "look") 1800 else 1300
                val s = ImageComposeScene(((if (wide) 1280 else 412) * d).toInt(), (h * d).toInt(), Density(d)) { NekoTheme { Root() } }
                var ms = 0L
                fun pump(t: Long) {
                    val e = ms + t
                    while (ms < e) {
                        s.render(ms * 1_000_000)
                        Thread.sleep(8)
                        ms += 16
                    }
                }
                try {
                    pump(200)
                    if (Onboard.showing) Onboard.finish()
                    Keys.nav?.let { n ->
                        n.stack.clear()
                        n.sheet = null
                        n.push(Page.Settings)
                        if (sec == "studio") n.push(Page.SkinStudio) else if (sec != "index") n.push(Page.SetSub(sec))
                    }
                    pump(900)
                    File(out, "$id.png").writeBytes(s.render(ms * 1_000_000).encodeToData(EncodedImageFormat.PNG)!!.bytes)
                } finally {
                    s.close()
                }
            }
        } finally {
            Plat.impl = real
            Screen.wide = false
            ThemePref.set(0)
        }
    }
}
