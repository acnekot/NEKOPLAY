package cc.catsuki.nekoplay

import androidx.compose.ui.unit.Density
import kotlinx.coroutines.runBlocking
import org.jetbrains.skia.EncodedImageFormat
import java.io.File
import kotlin.test.Test

class SearchShotsTmpTest {
    private fun src(id: String, name: String, types: String) = runBlocking {
        Plugins.importAll("// @id $id\n// @name $name\n// @version 1.0.0\n// @api 4\n// @search $types\nnk.register({ search() { return { items: [] }; } });")
    }

    @Test fun shots() {
        val dir = File(System.getenv("SHOT_DIR") ?: return).apply { mkdirs() }
        TestEnv.boot(PlayState())
        I18n.set(I18n.ZH_CN); ThemePref.set(2)
        Plugins.enabledSources.forEach { Plugins.set(it.id, false) }
        Plat.prefs("ui").edit().putString("history", "夏夜晚风\n雨后的街角\n海盐汽水\n长夏").apply()
        val real = Plat.impl
        fun shot(name: String, wide: Boolean) {
            SearchSource.key = ""
            Plat.impl = if (wide) real else object : PlatImpl by real { override val name = "android" }
            val d = if (wide) 1.5f else 2f
            val s = UiScene(((if (wide) 1280 else 412) * d).toInt(), ((if (wide) 720 else 760) * d).toInt(), Density(d)) { NekoTheme { Root() } }
            try {
                var t = 0L
                fun run(ms: Int) { repeat(ms / 16) { s.render(t).close(); Thread.sleep(4); t += 16 } }
                run(300); if (Onboard.showing) Onboard.finish()
                val nav = Keys.nav!!
                nav.stack.clear(); nav.tab = 0; nav.push(Page.Search)
                run(1500)
                File(dir, "$name.png").writeBytes(s.render(t).encodeToData(EncodedImageFormat.PNG)!!.bytes)
            } finally { s.close(); Plat.impl = real }
        }
        shot("none-phone", false); shot("none-wide", true)
        src("netease", "网易云音乐", "track,album,artist,playlist,user,lyric")
        shot("one-phone", false); shot("one-wide", true)
        src("kugou", "酷狗音乐", "track,album,artist,playlist")
        shot("two-phone", false); shot("two-wide", true)
    }
}
