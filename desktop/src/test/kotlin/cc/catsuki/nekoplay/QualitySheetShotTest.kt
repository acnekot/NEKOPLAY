package cc.catsuki.nekoplay

import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.unit.Density
import cc.catsuki.nekoplay.ui.screens.qualitySheet
import org.jetbrains.skia.EncodedImageFormat
import java.io.File
import kotlin.test.Test

/** 临时出图：播放页上打开「选择音质」面板（设了 SHOT_DIR 才跑） */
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
            for ((name, wide, dark) in listOf(Triple("phone-dark", false, true), Triple("phone-light", false, false), Triple("desktop-dark", true, true))) {
                Plat.impl = if (wide) real else phone
                ThemePref.set(if (dark) 2 else 1)
                Engine.state.value = PlayState(tracks, 0)
                PlayerBus.openSeq.value = 0
                val w = if (wide) 1280 else 412; val h = if (wide) 800 else 892; val dens = if (wide) 1.5f else 2f
                val s = ImageComposeScene((w * dens).toInt(), (h * dens).toInt(), Density(dens)) { NekoTheme { Root() } }
                try {
                    s.pump(0, 200)
                    if (Onboard.showing) Onboard.finish()
                    PlayerBus.openSeq.value = 1
                    s.pump(216, 1_200)
                    Keys.nav?.let { qualitySheet(it) }
                    s.pump(1_216, 2_400)
                    File(out, "$name.png").writeBytes(s.render(2_416L * 1_000_000).encodeToData(EncodedImageFormat.PNG)!!.bytes)
                } finally { s.close() }
            }
        } finally { Plat.impl = real; ThemePref.set(0); PlayerBus.openSeq.value = 0 }
    }
}
