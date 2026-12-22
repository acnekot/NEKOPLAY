package cc.catsuki.nekoplay

import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.unit.Density
import org.jetbrains.skia.EncodedImageFormat
import java.io.File
import kotlin.test.Test

/** 临时：设置页和曲库「听歌识曲」一行的出图（设了 SHOT_DIR 才跑） */
class SettingsShotTest {
    @Test fun shots() {
        val dir = System.getenv("SHOT_DIR") ?: return
        val tag = System.getenv("SHOT_TAG") ?: "after"
        TestEnv.init()
        Boot.initFast()
        val out = File(dir).apply { mkdirs() }
        val real = Plat.impl
        Plat.impl = object : PlatImpl by real { override val name = "android" }
        val keepLang = Plat.prefs("ui").getString("lang", I18n.AUTO) ?: I18n.AUTO
        I18n.set(I18n.ZH_CN)
        val now = System.currentTimeMillis()
        listOf("雨后的街角" to "林间", "风停在海边" to "南岸乐队", "夜航船" to "白鹭").forEachIndexed { i, (n, a) ->
            RecognizeHistory.add(AudioMatch.Hit(Track("rc$i", n, a, "雨季", 200_000, null), 0, null), now - (3 - i) * 3_600_000L)
        }
        try {
            for (dark in listOf(false, true)) {
                ThemePref.set(if (dark) 2 else 1)
                for (view in listOf("home", "look", "layout", "lyric", "play", "storage", "adv", "about", "library")) {
                    val s = ImageComposeScene(412 * 2, 1000 * 2, Density(2f)) { NekoTheme { Root() } }
                    var t = 0L
                    repeat(4) { s.render(t); t += 50_000_000L }
                    if (Onboard.showing) Onboard.finish()
                    Keys.nav?.let { nav ->
                        nav.stack.clear(); nav.tab = 0
                        when (view) {
                            "home" -> nav.push(Page.Settings)
                            "library" -> nav.tab = 1
                            else -> nav.push(Page.SetSub(view))
                        }
                    }
                    repeat(40) { s.render(t); t += 50_000_000L }
                    val name = "$tag-${if (dark) "dark" else "light"}-$view.png"
                    File(out, name).writeBytes(s.render(t).encodeToData(EncodedImageFormat.PNG)!!.bytes)
                    s.close()
                }
            }
        } finally {
            Plat.impl = real; I18n.set(keepLang)
        }
    }
}
