package cc.catsuki.nekoplay

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.MonotonicFrameClock
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toComposeImageBitmap
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runTest
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** 播放时画面没变就不重画：进度线走满一个像素才动，桌面歌词不扫光时不等帧。电脑和 iOS 上重画一次就是整个窗口 */
@OptIn(ExperimentalCoroutinesApi::class)
class PlaybackIdleTest {
    private val songs = List(4) { Track("idle$it", "雨后的街角 $it", "林间", "雨季", 216_000, null) }

    /** 按真实时间跑 [ms] 毫秒，界面要求重画才画，返回画了几次；播放进度和平时一样每 250 毫秒报一次 */
    private fun ImageComposeScene.play(ms: Long, posMs: Long): Int {
        var drawn = 0
        val t0 = System.nanoTime()
        while (true) {
            val now = (System.nanoTime() - t0) / 1_000_000
            if (now >= ms) return drawn
            Engine.position.value = posMs + now / 250 * 250
            // 真窗口里有专门的协程转发状态变化，离屏场景要自己来
            Snapshot.sendApplyNotifications()
            if (hasInvalidations()) { render(System.nanoTime()).close(); drawn++ }
            Thread.sleep(10)
        }
    }

    private fun <R> playing(block: () -> R): R {
        TestEnv.init()
        val keep = Engine.state.value; val keepPos = Engine.position.value; val keepAnim = AnimStyle.style
        AnimStyle.style = 0
        assertTrue(!AnimStyle.off, "测试要在动画开着时跑")
        Engine.state.value = PlayState(songs, 0, playing = true)
        try { return block() } finally { Engine.state.value = keep; Engine.position.value = keepPos; AnimStyle.style = keepAnim }
    }

    @Test fun homeRedrawsAFewTimesASecond() = playing {
        Boot.initFast()
        Engine.state.value = PlayState(songs, 0, playing = true)
        val scene = ImageComposeScene(1280, 800, Density(1f)) { NekoTheme { Root() } }
        try {
            scene.play(500, 60_000)
            if (Onboard.showing) Onboard.finish()
            scene.play(3_500, 60_500)
            val perSec = scene.play(5_000, 64_000) / 5f
            assertTrue(perSec <= 5f, "主页播放时每秒重画 $perSec 次")
            assertTrue(perSec >= .8f, "进度条和时间还要走，每秒只画了 $perSec 次")
        } finally { scene.close() }
    }

    /** 每种进度线：走得慢时一秒画几次，画出来的位置差不到一个像素 */
    @Test fun linesStepByWholePixels() = playing {
        Engine.position.value = 50_000
        val scene = ImageComposeScene(400, 40, Density(1f)) {
            CompositionLocalProvider(LocalPal provides Dark) {
                Column { ScrubBar(200_000L); Spacer(Modifier.height(4.dp)); SpThinBar(200_000L) }
            }
        }
        try {
            scene.play(600, 50_000)
            val drawn = scene.play(4_000, 50_500)
            assertTrue(drawn in 4..14, "4 秒走 8 个像素，画了 $drawn 次")
            val img = scene.render(System.nanoTime())
            val map = img.toComposeImageBitmap().toPixelMap(); img.close()
            val at = Engine.position.value / 200_000f * 400
            // 从左往右第一处变色就是进度线的头
            for (y in listOf(8, 21)) {
                val end = (1 until 400).first { x -> map[x, y] != map[0, y] }
                assertTrue(abs(end - at) <= 1.5f, "第 $y 行进度线到 $end，应该在 $at")
            }
        } finally { scene.close() }
    }

    @Test fun nextLineWaitsForAPixel() {
        assertEquals(.5f, nextLine(.5f, .5009f, 1000), "不到一个像素不动")
        assertEquals(.501f, nextLine(.5f, .5016f, 1000), "满了就停在整像素上")
        assertEquals(.5f, nextLine(.5f, .4995f, 1000), "往回抖不到一个像素不动")
        assertEquals(.3f, nextLine(.5f, .3f, 1000), 1e-3f, "往回跳照样过去")
        assertEquals(1f, nextLine(.9995f, 1f, 1000), "放完要走到头")
        assertEquals(0f, nextLine(.0005f, 0f, 1000), "回到开头要归零")
        assertEquals(.1234f, nextLine(0f, .1234f, 0), "还没排版时原样")
    }

    @Test fun miniDiscTurnsHalfAPixelAtATime() {
        assertEquals(108, discStepMs(14.7f), "电脑上的小唱片一秒转 9 格左右")
        assertTrue(discStepMs(150f) < 16, "大唱片每帧都要转")
    }

    private val timed = LyricLine(1_000, "一二", null, listOf(Word(1_000, 400, "一"), Word(1_400, 600, "二")))

    @Test fun deskSweepRests() {
        val words = listOf(timed, LyricLine(9_000, "三", null, listOf(Word(9_200, 300, "三"))))
        fun word(at: Long, on: Boolean = true) = DeskSweep.restMs(words, at, on, 100f)
        assertEquals(800, word(200), "第一句还没唱")
        assertEquals(0, word(1_500), "正在唱")
        assertEquals(6_000, word(3_000), "唱完等下一句")
        assertEquals(100, word(9_100), "换了句还没开口")
        assertEquals(DeskSweep.NEVER, word(9_500), "最后一句唱完")
        assertEquals(7_500, word(1_500, on = false), "关了逐字高亮只等换句")
        val plain = listOf(LyricLine(0, "慢", null), LyricLine(20_000, "快快快", null))
        assertEquals(200, DeskSweep.restMs(plain, 5_000, true, 100f), "20 秒扫 100 个像素，200 毫秒走一个")
        assertEquals(10, DeskSweep.restMs(plain, 21_000, true, 500f), "最后一句按 5 秒扫")
        assertEquals(DeskSweep.NEVER, DeskSweep.restMs(emptyList(), 0, true, 100f), "没歌词")
    }

    /** 虚拟时间里 60 帧一秒，数一共要了几帧 */
    private class Frames(val scope: TestScope) : MonotonicFrameClock {
        var asked = 0
        override suspend fun <R> withFrameNanos(onFrame: (Long) -> R): R {
            asked++; delay(16 - scope.currentTime % 16); return onFrame(scope.currentTime * 1_000_000)
        }
    }

    @Test fun lyricClockSleepsBetweenLines() = playing {
        val lines = listOf(timed, LyricLine(9_000, "三", null, listOf(Word(9_000, 500, "三"))))
        Engine.position.value = 0
        runTest {
            val clock = Frames(this)
            val now = mutableLongStateOf(0)
            val job = launch(clock) { runLyricClock(now, 0) { DeskSweep.restMs(lines, it, true, 100f) } }
            suspend fun play(from: Long, to: Long) { var t = from; while (t < to) { delay(50); t += 50; Engine.position.value = t } }
            play(0, 2_200)
            val sung = clock.asked
            assertTrue(sung in 55..90, "唱的 1 秒多每帧都画：$sung")
            play(2_200, 8_800)
            assertTrue(clock.asked - sung <= 2, "等下一句的 6 秒多不要帧：${clock.asked - sung}")
            play(8_800, 9_250)
            assertTrue(abs(now.longValue - 9_250) < 120, "下一句准时开始：${now.longValue}")
            play(9_250, 10_000)
            val end = clock.asked
            play(1_200, 1_500)
            assertTrue(clock.asked > end + 10 && abs(now.longValue - 1_500) < 120, "往回拖马上接着扫：${now.longValue}")
            job.cancel()
        }
    }
}
