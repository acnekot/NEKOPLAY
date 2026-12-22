package cc.catsuki.nekoplay

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import org.jetbrains.skia.Bitmap
import org.jetbrains.skia.EncodedImageFormat
import org.jetbrains.skia.Image
import java.io.File
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** 关于页长按猫头：猫头在原地变成随音乐跳动的挂件；再长按变回来 */
@OptIn(ExperimentalComposeUiApi::class)
class CatWidgetTest {
    @Test fun bandsFollowLogFrequency() {
        val sr = 48000; val n = 2048
        val spec = FloatArray(n) { -120f }
        val hzPerBin = sr / 2f / n
        spec[(60f / hzPerBin).toInt()] = -6f // 60Hz 很响
        val out = FloatArray(CatWidget.BARS)
        CatWidget.bands(spec, sr, out)
        assertTrue(out[0] > 0.8f || out[1] > 0.8f || out[2] > 0.8f, "低频那几根条应该顶满：${out.take(4)}")
        assertTrue(out.drop(8).all { it == 0f }, "高频没有声音的条是 0")
        assertTrue(CatWidget.bass(spec, sr) > 0.9f)
        assertEquals(0f, CatWidget.bass(FloatArray(n) { -120f }, sr))
    }

    private fun ImageComposeScene.pump(fromMs: Long, toMs: Long): Image {
        var t = fromMs; var img = render(t * 1_000_000)
        while (t < toMs) { t += 16; img = render(t * 1_000_000); Thread.sleep(16) }
        return img
    }

    private fun Image.px(x: Int, y: Int): Int = Bitmap.makeFromImage(this).getColor(x, y)
    private fun near(a: Int, b: Int) = abs((a shr 16 and 255) - (b shr 16 and 255)) + abs((a shr 8 and 255) - (b shr 8 and 255)) + abs((a and 255) - (b and 255)) < 30
    private fun argb(c: androidx.compose.ui.graphics.Color) = (((c.red * 255).toInt()) shl 16) or (((c.green * 255).toInt()) shl 8) or (c.blue * 255).toInt()

    @Test fun longPressTurnsCatIntoWidgetInPlace() {
        TestEnv.init()
        CatWidget.load(); CatWidget.set(false)
        val keep = Engine.state.value
        val t = Track("1", "Wounds Will H.eal", "Blksmiith", "A", 168_000, null)
        Engine.state.value = PlayState(queue = listOf(t), index = 0, playing = true)
        var n = 0L
        MeterEngine.testSource = { buf, frames, sr ->
            for (i in 0 until frames) {
                val k = n + i
                val beat = if ((k % (sr / 2)) < sr / 10) 1.0 else 0.15
                val v = (0.6 * beat * sin(2 * PI * 60.0 * k / sr) + 0.15 * sin(2 * PI * 900.0 * k / sr) + 0.08 * sin(2 * PI * 5000.0 * k / sr)).toFloat()
                buf[i * 2] = v; buf[i * 2 + 1] = v
            }
            n += frames
        }
        val out = File("build/cat-widget").apply { mkdirs() }
        val pal = Dark
        // 和关于页顶部一样：上边距 20、猫头 96、间隔 12、字标
        val s = ImageComposeScene(412, 400, Density(1f)) {
            CompositionLocalProvider(LocalPal provides pal) {
                Box(Modifier.fillMaxSize().background(pal.page)) {
                    androidx.compose.foundation.layout.Column(
                        Modifier.align(Alignment.TopCenter).padding(top = 60.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        AboutCat(96.dp)
                        androidx.compose.foundation.layout.Spacer(Modifier.padding(top = 12.dp))
                        T("NEKOPLAY", 22, pal.k, 900)
                    }
                }
            }
        }
        // 猫头方格 (158..254, 60..156)，中心 (206, 108)
        val cx = 206; val cy = 108
        try {
            val before = s.pump(0, 100)
            File(out, "0-cat.png").writeBytes(before.encodeToData(EncodedImageFormat.PNG)!!.bytes)
            assertTrue(near(before.px(cx, cy + 25), argb(pal.k)), "关于页是猫头")
            val icon = Offset(cx.toFloat(), cy.toFloat())
            s.sendPointerEvent(PointerEventType.Press, icon, timeMillis = 120, type = PointerType.Touch)
            var t0 = 120L
            while (!CatWidget.on && t0 < 1200) { s.pump(t0, t0 + 16); t0 += 16 }
            assertTrue(CatWidget.on, "长按后变成挂件")
            val mid = s.pump(t0, t0 + 96)
            File(out, "1-morphing.png").writeBytes(mid.encodeToData(EncodedImageFormat.PNG)!!.bytes)
            s.sendPointerEvent(PointerEventType.Release, icon, timeMillis = t0 + 110, type = PointerType.Touch)
            val end = s.pump(t0 + 110, 3500)
            File(out, "2-widget.png").writeBytes(end.encodeToData(EncodedImageFormat.PNG)!!.bytes)
            // 圆盘就在原来猫头的位置：圆盘半径约 96*0.32 ≈ 31，中心偏左 24 处是主题色
            assertTrue(near(end.px(cx - 24, cy), argb(pal.p)), "原地是主题色圆盘")
            // 右下角没有东西跑过去
            assertTrue(near(end.px(380, 380), argb(pal.page)), "右下角是空的")
            // 频谱条从圆盘外面长出来
            val img = Bitmap.makeFromImage(end)
            var bright = 0
            for (a in 0 until 360 step 3) {
                val r = 31 * 1.25
                val x = (cx + r * kotlin.math.cos(a * PI / 180)).toInt(); val y = (cy + r * sin(a * PI / 180)).toInt()
                if (!near(img.getColor(x, y), argb(pal.page))) bright++
            }
            assertTrue(bright > 10, "圆盘外一圈有频谱条：$bright")

            // 再长按一次变回猫头
            s.sendPointerEvent(PointerEventType.Press, icon, timeMillis = 3600, type = PointerType.Touch)
            s.pump(3600, 4300)
            s.sendPointerEvent(PointerEventType.Release, icon, timeMillis = 4300, type = PointerType.Touch)
            val back = s.pump(4300, 6500)
            File(out, "3-back.png").writeBytes(back.encodeToData(EncodedImageFormat.PNG)!!.bytes)
            assertFalse(CatWidget.on, "再长按变回猫头")
            assertTrue(near(back.px(cx, cy + 25), argb(pal.k)), "猫头回来了")
            assertTrue(near(back.px(cx - 24, cy), argb(pal.k)), "圆盘没了，那里又是猫头")
        } finally {
            s.close(); MeterEngine.testSource = null; Engine.state.value = keep
            CatWidget.set(false)
        }
    }
}
