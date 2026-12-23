package cc.catsuki.nekoplay

import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.unit.Density
import cc.catsuki.nekoplay.ui.player.sleepSheet
import org.jetbrains.skia.EncodedImageFormat
import java.io.File
import kotlin.test.Test

/** 临时出图：定时关闭（没开 / 开着）和流量音质面板（设了 SHOT_DIR 才跑） */
class QualitySheetShotTest {
    private fun ImageComposeScene.pump(fromMs: Long, toMs: Long) {
        var t = fromMs
        while (t <= toMs) { render(t * 1_000_000); Thread.sleep(16); t += 16 }
    }

    @Test fun shots() {
        val dir = System.getenv("SHOT_DIR") ?: return
        TestEnv.init()
        Boot.initFast()
        val out = File(dir).apply { mkdirs() }
        val tracks = listOf(Track("q0", "Lament Rain", "Ashrount", "专辑", 214_000L, ""))
        val real = Plat.impl
        val phone = object : PlatImpl by real { override val name = "android" }
        I18n.set(I18n.ZH_CN)
        try {
            for (name in listOf("sleep-off", "sleep-on", "cell-quality")) {
                Plat.impl = phone
                ThemePref.set(2)
                Sleep.cancel()
                Engine.state.value = PlayState(tracks, 0)
                PlayerBus.openSeq.value = 0
                val s = ImageComposeScene(824, 1784, Density(2f)) { NekoTheme { Root() } }
                try {
                    s.pump(0, 200)
                    if (Onboard.showing) Onboard.finish()
                    if (name != "cell-quality") PlayerBus.openSeq.value = 1
                    s.pump(216, 1_200)
                    if (name == "sleep-on") Sleep.start(30)
                    Keys.nav?.let { if (name == "cell-quality") cellQualitySheet(it) else sleepSheet(it) }
                    s.pump(1_216, 2_400)
                    File(out, "$name.png").writeBytes(s.render(2_416L * 1_000_000).encodeToData(EncodedImageFormat.PNG)!!.bytes)
                } finally { s.close() }
            }
        } finally { Plat.impl = real; ThemePref.set(0); PlayerBus.openSeq.value = 0; Sleep.cancel() }
    }
}
