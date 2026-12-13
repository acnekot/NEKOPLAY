package cc.catsuki.nekoplay

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.ui.Alignment
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import org.jetbrains.skia.Bitmap
import org.jetbrains.skia.EncodedImageFormat
import java.io.File
import kotlin.math.cos
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * 侧栏账号行右边的设置按钮：以前画的是圆心加八条短线，测试者以为是亮度 / 深浅色开关。
 * 现在是一圈齿轮外轮廓：齿和齿之间的齿根也要有线，八条放射短线画不出这一点
 */
class GearIconTest {
    private fun render(spec: String, px: Int = 96): Bitmap {
        val s = ImageComposeScene(px, px, Density(1f)) {
            Box(Modifier.fillMaxSize().background(Color.White)) { NIcon(spec, px.dp, Color.Black) }
        }
        try { return Bitmap.makeFromImage(s.render(0)) } finally { s.close() }
    }
    private fun inked(b: Bitmap, x: Int, y: Int): Boolean {
        // 看 3x3 邻域，避开抗锯齿边缘的偶然
        for (dx in -1..1) for (dy in -1..1) if (Color(b.getColor(x + dx, y + dy)).red < .5f) return true
        return false
    }
    /** 24 格坐标里半径 r、角度 deg（0 在正上方，顺时针）那一点有没有墨 */
    private fun inkedAt(b: Bitmap, r: Double, deg: Double): Boolean {
        val k = b.width / 24.0; val a = Math.toRadians(deg - 90)
        return inked(b, ((12 + r * cos(a)) * k).toInt(), ((12 + r * sin(a)) * k).toInt())
    }

    @Test fun gearHasClosedRimBetweenTeeth() {
        TestEnv.init()
        val g = render(NIcons.gear)
        // 齿根（两齿之间）一圈都有线
        for (i in 0 until 8) assertTrue(inkedAt(g, 6.8, 22.5 + 45 * i), "齿根 $i 应该有轮廓线")
        // 齿顶也有线
        for (i in 0 until 8) assertTrue(inkedAt(g, 9.3, 45.0 * i), "齿顶 $i 应该有轮廓线")
        // 中间圆孔留空、孔边有线
        assertTrue(!inkedAt(g, 0.0, 0.0), "齿轮中心应该是空的")
        assertTrue(inkedAt(g, 3.0, 0.0))

        // 旧的小太阳在齿根位置什么都没有，说明这条测试能分辨两种画法
        val sun = render("s|M9 12a3 3 0 1 0 6 0a3 3 0 1 0 -6 0M12 2v3M12 19v3M2 12h3M19 12h3M4.9 4.9l2.1 2.1M17 17l2.1 2.1M4.9 19.1L7 17M17 7l2.1-2.1")
        assertTrue((0 until 8).none { inkedAt(sun, 6.8, 22.5 + 45 * it) })
    }

    @Test fun rendersNextToSidebarIcons() {
        TestEnv.init()
        // 侧栏里那几枚线性图标并排放大 3 倍，人工比对线条粗细
        val icons = listOf(NIcons.home, NIcons.library, NIcons.search, NIcons.clock, NIcons.disc, NIcons.download, NIcons.gear)
        val s = ImageComposeScene(460, 80, Density(3f)) {
            Row(Modifier.fillMaxSize().background(Color(0xFFE8EEF2)).padding(4.dp), horizontalArrangement = Arrangement.spacedBy(2.dp),
                verticalAlignment = Alignment.CenterVertically) {
                icons.forEach { NIcon(it, 18.dp, Color(0xFF55606A)) }
            }
        }
        try {
            val png = s.render(0).encodeToData(EncodedImageFormat.PNG)!!.bytes
            File("build/gear-icon").apply { mkdirs() }.resolve("sidebar-icons.png").writeBytes(png)
            assertTrue(png.size > 500)
        } finally { s.close() }
    }
}
