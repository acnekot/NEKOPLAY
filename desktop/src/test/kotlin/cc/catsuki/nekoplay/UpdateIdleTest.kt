package cc.catsuki.nekoplay

import androidx.compose.runtime.MonotonicFrameClock
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.unit.Density
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/** 更新弹窗开着静止时不再一直重画：发现新版本的圆点呼吸 3 次后停在全亮，不再每帧拉起整个窗口重画 */
@OptIn(ExperimentalCoroutinesApi::class)
class UpdateIdleTest {
    private val songs = List(4) { Track("upd$it", "雨后的街角 $it", "林间", "雨季", 216_000, null) }
    private val found = Updater.Info(
        true,
        "v99.0.0",
        "## 改进\n- 更新弹窗不再一直重画",
        null,
        "https://example.invalid",
        null,
        "4d344bba0ebfd2d25b36d27057d017440c82d65f",
    )

    /** 按真实时间跑 [ms] 毫秒，暂停播放且无操作，界面要求重画才画，返回画了几次 */
    private fun ImageComposeScene.idle(ms: Long): Int {
        var drawn = 0
        val t0 = System.nanoTime()
        while (true) {
            val now = (System.nanoTime() - t0) / 1_000_000
            if (now >= ms) return drawn
            Snapshot.sendApplyNotifications()
            if (hasInvalidations()) {
                render(System.nanoTime()).close()
                drawn++
            }
            Thread.sleep(10)
        }
    }

    private fun assertDialogIdle(w: Int, h: Int) {
        TestEnv.init()
        Boot.initFast()
        val keepState = Engine.state.value
        val keepPos = Engine.position.value
        val keepAnim = AnimStyle.style
        val keepAuto = Updater.autoOn
        val keepOpen = updAutoCheckOnOpen
        val keepWide = Screen.wide
        AnimStyle.style = 0
        assertTrue(!AnimStyle.off, "测试要在动画开着时跑")
        Updater.setAuto(false)
        updAutoCheckOnOpen = false
        Engine.state.value = PlayState(songs, 0, playing = false)
        Engine.position.value = 60_000L
        val scene = ImageComposeScene(w, h, Density(1f)) { NekoTheme { Root() } }
        try {
            scene.idle(500)
            if (Onboard.showing) Onboard.finish()
            Updater.preview(found, at = System.currentTimeMillis())
            Updater.dialog = found
            assertNotNull(Updater.dialog)
            scene.idle(8_000)
            val perSec = scene.idle(5_000) / 5f
            println("UpdateIdleTest ${w}x$h after-intro redraws/sec = $perSec")
            assertTrue(perSec <= 1f, "发现新版本弹窗（$w×$h）静止后每秒重画 $perSec 次")
        } finally {
            scene.close()
            Updater.dialog = null
            Updater.preview(null, null, busy = false, beta = false, at = 0L)
            UpdateDownload.preview(null)
            Updater.setAuto(keepAuto)
            updAutoCheckOnOpen = keepOpen
            Screen.wide = keepWide
            Engine.state.value = keepState
            Engine.position.value = keepPos
            AnimStyle.style = keepAnim
        }
    }

    @Test fun wideUpdateDialogRestsAfterIntro() = assertDialogIdle(1280, 800)

    @Test fun phoneUpdateDialogRestsAfterIntro() = assertDialogIdle(412, 892)

    private class Frames(val scope: TestScope) : MonotonicFrameClock {
        var asked = 0
        override suspend fun <R> withFrameNanos(onFrame: (Long) -> R): R {
            asked++
            delay(16 - scope.currentTime % 16)
            return onFrame(scope.currentTime * 1_000_000)
        }
    }

    @Test fun foundDotStopsAfterThreeBreaths() = runTest {
        val clock = Frames(this)
        val glow = mutableFloatStateOf(1f)
        val job = launch(clock) { breathe(glow, cycles = 3, dim = .35f) }
        delay(6_000)
        assertTrue(job.isCompleted, "呼吸 3 次（5.4 秒）后协程应结束")
        assertEquals(1f, glow.floatValue, "结束后停在全亮")
        val after = clock.asked
        delay(5_000)
        assertEquals(after, clock.asked, "结束后不再请求新帧")
    }

    @Test fun activeDotBreathesAroundTwentyFps() = runTest {
        val clock = Frames(this)
        val glow = mutableFloatStateOf(1f)
        val job = launch(clock) { breathe(glow, cycles = 0, dim = .35f) }
        delay(5_000)
        val fps = clock.asked / 5f
        assertTrue(fps in 15f..25f, "进行中状态应降到约 20fps，实际 $fps")
        job.cancel()
    }
}
