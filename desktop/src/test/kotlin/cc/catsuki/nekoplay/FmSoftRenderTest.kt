package cc.catsuki.nekoplay

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.PixelMap
import androidx.compose.ui.graphics.toComposeImageBitmap
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.unit.Density
import java.awt.image.BufferedImage
import java.io.File
import javax.imageio.ImageIO
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.test.Test
import kotlin.test.assertTrue

/** 软件渲染时底色、光晕存成图，被盖住的封面不画：画出来要和有显卡时一样，拖开卡片时后面的也要完整 */
class FmSoftRenderTest {
    private fun ImageComposeScene.pump(from: Long, to: Long) { var t = from; while (t <= to) { render(t * 1_000_000).close(); Thread.sleep(8); t += 16 } }

    private fun ImageComposeScene.shot(ms: Long): PixelMap = render(ms * 1_000_000).let { i -> i.toComposeImageBitmap().toPixelMap().also { i.close() } }

    /** 停稳时、拖到一半时各一张 */
    private fun shots(soft: Boolean, pal: Pal, w: Int, h: Int, dens: Float): List<PixelMap> {
        val scene = ImageComposeScene(w, h, Density(dens)) {
            CompositionLocalProvider(LocalPal provides pal, LocalNav provides Nav(), LocalSoftwareRendering provides soft) { Box(Modifier.fillMaxSize().backdrop()) { FmPage() } }
        }
        try {
            scene.pump(0, 3_200)
            val still = scene.shot(3_216)
            val from = Offset(w * .3f, h * .45f)
            var t = 3_232L
            scene.sendPointerEvent(PointerEventType.Press, from, timeMillis = t, type = PointerType.Touch); scene.pump(t, t + 16); t += 32
            for (i in 1..6) { scene.sendPointerEvent(PointerEventType.Move, from + Offset(-14f * dens * i, 0f), timeMillis = t, type = PointerType.Touch); scene.pump(t, t); t += 16 }
            scene.pump(t, t + 100)
            return listOf(still, scene.shot(t + 116))
        } finally { scene.close() }
    }

    @Test fun looksTheSame() {
        TestEnv.init()
        val covers = List(3) { i ->
            val img = BufferedImage(600, 600, BufferedImage.TYPE_INT_RGB)
            for (y in 0 until 600) for (x in 0 until 600) img.setRGB(x, y, java.awt.Color.HSBtoRGB(i * .3f + x / 3000f, .6f, .4f + y / 1200f))
            File.createTempFile("fm-soft-$i", ".png").apply { deleteOnExit(); ImageIO.write(img, "png", this) }.toURI().toString()
        }
        val keep = Engine.state.value; val keepPos = Engine.position.value
        try {
            Engine.position.value = 71_000L
            Engine.state.value = PlayState(List(4) { Track("soft$it", "雨后的街角 $it", "林间", "雨季", 216_000, covers[it % 3]) }, 0, playing = false, fm = true)
            data class Case(val name: String, val pal: Pal, val w: Int, val h: Int, val dens: Float)
            for (k in listOf(Case("宽屏浅色", Light, 1050, 720, 1f), Case("手机布局深色", Dark, 618, 1338, 1.5f))) {
                val hard = shots(false, k.pal, k.w, k.h, k.dens); val soft = shots(true, k.pal, k.w, k.h, k.dens)
                for ((n, what) in listOf("停稳", "拖到一半").withIndex()) {
                    var worst = 0; var at = "" to 0
                    for (y in 0 until k.h) for (x in 0 until k.w) {
                        val a = hard[n][x, y]; val b = soft[n][x, y]
                        val d = (maxOf(abs(a.red - b.red), abs(a.green - b.green), abs(a.blue - b.blue)) * 255).roundToInt()
                        if (d > worst) { worst = d; at = "$x" to y }
                    }
                    assertTrue(worst <= 2, "${k.name} $what：(${at.first}, ${at.second}) 差 $worst 级")
                }
                // 拖开以后和停稳时确实不一样，说明真拖动了
                assertTrue((0 until k.w).any { hard[0][it, k.h * 45 / 100] != hard[1][it, k.h * 45 / 100] }, "${k.name} 没拖动")
            }
        } finally { Engine.state.value = keep; Engine.position.value = keepPos }
    }
}
