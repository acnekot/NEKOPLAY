package cc.catsuki.nekoplay

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/** 首页「继续播放」封面与播放页（含封面沉浸模式）之间的共享封面直飞与回飞连贯性 */
@OptIn(ExperimentalComposeUiApi::class)
class PlayerHeroContinuityTest {
    private fun ImageComposeScene.pump(fromMs: Long, toMs: Long) {
        var t = fromMs
        while (t <= toMs) { render(t * 1_000_000); Thread.sleep(16); t += 16 }
    }

    @Test fun coverImmersiveOpenAndBackTriggerSharedHero() {
        TestEnv.init()
        AnimStyle.applyPlugin(null)
        val keepStyle = PlayerLayout.style
        val keepSlide = MotionEffects.playerSlide
        val keepState = Engine.state.value
        val track = Track("hero-1", "Lament Rain", "Ashrount", "A", 165_000, null)
        Engine.state.value = PlayState(queue = listOf(track), index = 0, playing = true, format = "mp3", kbps = 192)
        PlayerLayout.setStyle(1) // 封面沉浸模式
        MotionEffects.playerSlide = true
        SharedHero.resetForTest()
        val nav = Nav()
        val scene = ImageComposeScene(412, 860, Density(1f)) {
            CompositionLocalProvider(LocalPal provides Dark, LocalNav provides nav) {
                Box(Modifier.fillMaxSize().background(Color.White)) {
                    // 模拟首页「继续播放」卡片里的 128dp 封面锚点
                    Box(
                        Modifier.align(Alignment.TopStart).padding(start = 20.dp, top = 80.dp)
                            .size(128.dp)
                            .heroAnchor("now:${track.id}", track.cover, track.title, tag = "home", priority = 1),
                    )
                    PlayerOverlay()
                    SharedHeroHost()
                }
            }
        }
        try {
            scene.pump(0, 80)
            SharedHero.capture("now:${track.id}", track.cover, track.title, tag = "home")
            assertTrue(SharedHero.hasPendingOrFlight("now:"), "点击封面后应武装直飞")
            nav.player = true
            scene.pump(80, 140)
            val openFlight = SharedHero.flight
            assertNotNull(openFlight, "封面沉浸播放页打开时应当触发 SharedHero 直飞")
            assertEquals("now:${track.id}", openFlight.key)

            // 等开场直飞落位完成
            scene.pump(150, 900)
            assertTrue(SharedHero.canFlyBack("now:${track.id}"), "封面沉浸页展开后应具备回飞条件")

            // 非手势关闭（点返回/收起按钮）：即使开着播放页跟手下滑，也应触发封面原路回飞
            nav.player = false
            scene.pump(900, 960)
            val backFlight = SharedHero.flight
            assertNotNull(backFlight, "点返回收起播放页时应当触发 SharedHero 回飞")
            assertEquals("now:${track.id}", backFlight.key)
        } finally {
            scene.close()
            SharedHero.resetForTest()
            PlayerLayout.setStyle(keepStyle)
            MotionEffects.playerSlide = keepSlide
            Engine.state.value = keepState
        }
    }
}
