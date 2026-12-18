package cc.catsuki.nekoplay

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Density
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * 手机播放页点收起时，大封面飞回底部播放条（连贯封面切换）。
 * 抽屉式开合（播放页跟手下滑，手机默认开）上线时把这段关掉了，收起时封面只跟着页面滑走；这里三种播放页样式都要飞回去。
 */
@OptIn(ExperimentalComposeUiApi::class)
class PlayerCoverFlyBackTest {
    private fun flyBackOn(style: Int) {
        TestEnv.init()
        AnimStyle.applyPlugin(null)
        val keepState = Engine.state.value
        val keepStyle = PlayerLayout.style
        PlayerLayout.setStyle(style)
        Engine.state.value = PlayState(queue = listOf(Track("1", "Lament Rain", "Ashrount", "A", 165_000, null)), index = 0, format = "mp3", kbps = 192)
        SharedHero.resetForTest()
        val nav = Nav()
        val s = ImageComposeScene(412, 860, Density(1f)) {
            CompositionLocalProvider(LocalPal provides Dark, LocalNav provides nav) {
                Box(Modifier.fillMaxSize().background(Color.White)) {
                    Box(Modifier.align(Alignment.BottomCenter)) { MiniBar() }
                    PlayerOverlay()
                }
            }
        }
        try {
            assertTrue(PlayerSheet.on, "手机上默认是抽屉式开合")
            var t = 0L
            fun pump(ms: Long) { val end = t + ms; while (t < end) { s.render(t * 1_000_000); t += 16 } }
            pump(200)
            nav.lyrics = false; nav.player = true
            pump(1500)
            SharedHero.finish(SharedHero.flight?.seq ?: -1)
            nav.player = false
            pump(48)
            val f = assertNotNull(SharedHero.flight, "样式 $style：点收起时封面应当飞回播放条")
            assertEquals("now:1", f.key)
            assertTrue(f.lastTo.top > 700f, "样式 $style：飞向底部的播放条，落点 ${f.lastTo}")
            assertTrue(f.from.width > 150f, "样式 $style：从播放页的大封面起飞，起点 ${f.from}")
        } finally {
            s.close(); Engine.state.value = keepState; PlayerLayout.setStyle(keepStyle); SharedHero.resetForTest()
        }
    }

    @Test fun classicFliesBack() = flyBackOn(0)
    @Test fun coverImmersiveFliesBack() = flyBackOn(1)
    @Test fun discFliesBack() = flyBackOn(2)
}
