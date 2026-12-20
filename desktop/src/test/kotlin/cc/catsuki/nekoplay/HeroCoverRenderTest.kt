package cc.catsuki.nekoplay

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toComposeImageBitmap
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.unit.Density
import kotlin.test.Test
import kotlin.test.assertTrue

class HeroCoverRenderTest {
    @Test fun gradientAppearsBeforeLanding() {
        TestEnv.init()
        val oldStyle = AnimStyle.style
        val oldTint = CoverTint.bg
        AnimStyle.style = 0
        CoverTint.bg = Color.Red
        SharedHero.resetForTest()
        val from = Rect(0f, 0f, 40f, 40f)
        val to = Rect(0f, 0f, 180f, 180f)
        val src = SharedHero.allocToken()
        SharedHero.register(HeroAnchorEntry(src, "now:test", null, "", false, false, "mini", 2) { from })
        SharedHero.capture("now:test", tag = "mini")
        SharedHero.onAnchorFirstPlaced(SharedHero.allocToken(), "now:test", null, "", false, true, to, HeroCoverStyle.Immersive)
        val scene = ImageComposeScene(200, 200, Density(1f)) {
            CompositionLocalProvider(LocalPal provides Dark.copy(ph = Color.White)) {
                Box(Modifier.fillMaxSize().background(Color.Black)) { SharedHeroHost() }
            }
        }
        try {
            var seen = false
            for (ms in 0..800 step 16) {
                val pixels = scene.render(ms * 1_000_000L).toComposeImageBitmap().toPixelMap()
                val edge = pixels[5, 1]
                if (edge.red > .9f && edge.green in 0.1f..0.85f && pixels[5, 14].green > .95f && pixels[179, 1].red < .1f) {
                    seen = true
                    break
                }
            }
            assertTrue(seen, "封面仍在放大时应已画出渐隐，中央保持原色")
        } finally {
            scene.close()
            SharedHero.resetForTest()
            CoverTint.bg = oldTint
            AnimStyle.style = oldStyle
        }
    }
}
