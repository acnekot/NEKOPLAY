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
        val real = Plat.impl
        val phone = object : PlatImpl by real { override val name = "android"; override val notifyButtons = true; override val supportsTaskbarLyric = false }
        val t = Track("1", "Song", "Artist", "Album", 168_000, null)
        Engine.state.value = PlayState(listOf(t), 0)
        try {
            for (wide in listOf(false, true)) for (dark in listOf(false, true)) for (sec in listOf("", "look", "home", "layout", "lyric", "play", "storage", "desktop", "data", "more")) {
                if (!wide && sec == "desktop" || wide && sec in listOf("data", "more")) continue
                if (dark && (wide || sec !in listOf("", "home", "layout"))) continue
                val d = if (wide) 1.4f else 1.7f
                Plat.impl = if (wide) real else phone
                Screen.wide = wide
                ThemePref.set(if (dark) 2 else 1); AppTheme.set(0); PlayerBus.openSeq.value = 0
                val w = if (wide) 1280 else 412
                val h = if (sec == "more") 892 else if (sec == "" || sec == "storage" || sec == "data" || sec == "desktop") 1300 else 1900
                val s = ImageComposeScene((w * d).toInt(), (h * d).toInt(), Density(d)) { NekoTheme { Root() } }
                var ms = 0L
                fun pump(d: Long) { val e = ms + d; while (ms < e) { s.render(ms * 1_000_000); Thread.sleep(8); ms += 16 } }
                try {
                    pump(200)
                    if (Onboard.showing) Onboard.finish()
                    Keys.nav?.let { n ->
                        n.stack.clear(); n.sheet = null
                        if (sec == "more") playerMore(n, t) else { n.push(Page.Settings); if (sec != "") n.push(Page.SetSub(sec)) }
                    }
                    pump(900)
                    val name = "${if (wide) "pc" else "phone"}-${sec.ifEmpty { "index" }}-${if (dark) "dark" else "light"}"
                    File(out, "$name.png").writeBytes(s.render(ms * 1_000_000).encodeToData(EncodedImageFormat.PNG)!!.bytes)
                } finally { s.close() }
            }
        } finally { Plat.impl = real; Screen.wide = false; ThemePref.set(0) }
    }
}
