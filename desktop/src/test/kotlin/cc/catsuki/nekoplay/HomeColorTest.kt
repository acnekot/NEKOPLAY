package cc.catsuki.nekoplay

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Density
import org.jetbrains.skia.Bitmap
import kotlin.test.Test
import kotlin.test.assertTrue

class HomeColorTest {
    @Test fun pairedCardsKeepTheirFillsAfterEntrance() = kotlinx.coroutines.runBlocking {
        TestEnv.init()
        val script = """
            // @id _test_home_color
            // @name Home Color
            // @type motion
            // @permissions motion.profile, storage
            // @version 1.0.0
            // @api 2
            nk.registerMotion({ profile() { return { name: 'Cascade', page: { easing: 'linear', ms: 180 },
              effects: { listStaggerMs: 20, listSlideDp: 30, listKeepRatio: 0.65, listMinAlpha: 0 } }; } });
        """.trimIndent()
        val src = Plugins.importAll(script)
        try {
            AnimStyle.applyPlugin(Plugins.activeMotionProfile())
            assertTrue(MotionEffects.listKeepRatio > 0f && !AnimStyle.off)
            val s = ImageComposeScene(940, 320, Density(1f)) {
                CompositionLocalProvider(LocalPal provides Dark) {
                    // 两侧复用无需登录的卡片，覆盖左右位置，避免测试依赖每日推荐音源。
                    Box(Modifier.fillMaxSize().background(Color.Black)) { HomePair("continue", "continue", false) }
                }
            }
            try {
                repeat(36) { s.render(it * 16_000_000L).close(); Thread.sleep(10) }
                val frame = s.render(600_000_000L)
                frame.use {
                    Bitmap.makeFromImage(it).use { bmp ->
                        for (x in listOf(0, 475)) {
                            val blue = (0 until 320).count { y -> (bmp.getColor(x + 300, y) and 255) > 160 }
                            assertTrue(blue >= 46, "播放按钮底色高度 $blue")
                            assertTrue((bmp.getColor(x + 14, 14) and 255) > 160, "标签底色应保留")
                        }
                    }
                }
            } finally { s.close() }
        } finally { AnimStyle.applyPlugin(null); Plugins.delete(src.id) }
    }
}
