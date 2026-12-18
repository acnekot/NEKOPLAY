package cc.catsuki.nekoplay

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import java.awt.Font
import java.awt.RenderingHints
import java.awt.image.BufferedImage
import java.io.File
import javax.imageio.ImageIO
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/** 取色算法：莫奈（HSL 分桶）和均衡（OKLCH） */
class ColorPickTest {
    private fun argb(r: Int, g: Int, b: Int) = (0xFF shl 24) or (r shl 16) or (g shl 8) or b

    @Test fun oklchRoundTrip() {
        for (c in listOf(argb(30, 40, 60), argb(245, 200, 40), argb(20, 180, 190), argb(250, 140, 200), argb(128, 128, 128))) {
            val (l, ch, h) = ColorPick.lch(c)
            val back = ColorPick.fromLch(l, ch, h)
            for (s in listOf(16, 8, 0)) assertTrue(abs((c shr s and 255) - (back shr s and 255)) <= 1, "往返误差太大：${c.toString(16)} → ${back.toString(16)}")
        }
    }

    @Test fun grayCoverWithSmallAccentStaysNeutral() {
        // 灰色封面上一小块红：莫奈会挑红色，均衡应该给接近中性的灰
        val px = IntArray(48 * 48) { i -> if (i % 48 > 40 && i / 48 < 6) argb(220, 30, 40) else argb(110 + i % 7, 112 + i % 5, 115) }
        val monet = assertNotNull(Monet.pick(px, 0))
        val bal = assertNotNull(Monet.pick(px, 1))
        assertTrue(Monet.hueSat(monet).second > .5f, "莫奈应挑到红色点缀")
        assertTrue(ColorPick.lch(bal).second < .03, "均衡应保持中性，实际彩度 ${ColorPick.lch(bal).second}")
        // 中性种子不改主色
        assertEquals(Light.p, Monet.palette(Light, bal, .5f, 1).p)
    }

    @Test fun balancedBackgroundsHaveEvenLightness() {
        // 黄色和蓝色种子生成的页面底色，感知亮度应该一样（莫奈的 HSL 做不到）
        for (base in listOf(Light, Dark)) {
            val y = Monet.palette(base, argb(245, 200, 40), .5f, 1).page.toArgb()
            val b = Monet.palette(base, argb(40, 70, 200), .5f, 1).page.toArgb()
            assertTrue(abs(ColorPick.lch(y).first - ColorPick.lch(b).first) < .01, "亮度不一致：dark=${base.dark}")
        }
    }

    @Test fun algoPersists() {
        TestEnv.init()
        val old = Monet.algo
        try {
            Monet.chooseAlgo(1); Monet.algo = 0; Monet.load()
            assertEquals(1, Monet.algo)
        } finally { Monet.chooseAlgo(old) }
    }

    /**
     * 对比预览图：设置 NEKOPLAY_COLOR_PREVIEW_DIR 指向放封面图的目录时，生成 compare.png。
     * 每行：封面 | 莫奈浅色 | 均衡浅色 | 莫奈深色 | 均衡深色 | 莫奈封面沉浸底 | 均衡封面沉浸底
     */
    @Test fun renderPreview() {
        val dir = System.getenv("NEKOPLAY_COLOR_PREVIEW_DIR")?.let(::File)?.takeIf { it.isDirectory } ?: return
        val covers = dir.listFiles { f -> f.extension.lowercase() in setOf("jpg", "jpeg", "png") }!!.sortedBy { it.name }.mapNotNull { ImageIO.read(it) }
        val cw = 220; val w = 230; val h = 170; val gap = 12
        val out = BufferedImage(cw + gap + 6 * (w + gap), 44 + covers.size * (h + gap), BufferedImage.TYPE_INT_RGB)
        val g = out.createGraphics()
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)
        g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON)
        g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR)
        g.color = java.awt.Color.WHITE; g.fillRect(0, 0, out.width, out.height)
        g.font = Font(Font.SANS_SERIF, Font.BOLD, 17); g.color = java.awt.Color.BLACK
        listOf("Monet light", "Balanced light", "Monet dark", "Balanced dark", "Monet cover bg", "Balanced cover bg")
            .forEachIndexed { i, t -> g.drawString(t, cw + gap + i * (w + gap), 28) }
        fun awt(c: Color) = java.awt.Color(c.toArgb(), true)
        fun mock(p: Pal, x: Int, y: Int) {
            g.color = awt(p.page); g.fillRect(x, y, w, h)
            g.color = awt(p.bar); g.fillRect(x, y, w, 30)
            g.color = awt(p.k); g.font = Font(Font.SANS_SERIF, Font.BOLD, 14); g.drawString("NEKOPLAY", x + 10, y + 20)
            g.color = awt(p.sheet); g.fillRect(x + 12, y + 42, w - 24, 50)
            g.color = awt(p.k); g.drawString("Song title", x + 22, y + 63)
            g.color = awt(p.s); g.font = Font(Font.SANS_SERIF, Font.PLAIN, 12); g.drawString("Artist name", x + 22, y + 81)
            g.color = awt(p.p); g.fillRect(x + 12, y + 104, 96, 32)
            g.color = if (p.dark) java.awt.Color(14, 17, 23) else java.awt.Color.WHITE; g.font = Font(Font.SANS_SERIF, Font.BOLD, 14); g.drawString("Play", x + 40, y + 125)
            g.color = awt(p.ph); g.fillRect(x + 118, y + 104, w - 130, 32)
            g.color = awt(p.pop); g.fillRect(x + 12, y + 146, w - 24, 14)
        }
        val old = Monet.algo
        try {
            covers.forEachIndexed { r, img ->
                val y = 44 + r * (h + gap)
                g.drawImage(img, 0, y, cw, h, null)
                val small = BufferedImage(48, 48, BufferedImage.TYPE_INT_ARGB).also { it.createGraphics().apply { setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR); drawImage(img, 0, 0, 48, 48, null); dispose() } }
                val px = small.getRGB(0, 0, 48, 48, null, 0, 48)
                val seeds = listOf(Monet.pick(px, 0) ?: argb(128, 128, 128), Monet.pick(px, 1) ?: argb(128, 128, 128))
                for ((col, args) in listOf(Light to 0, Light to 1, Dark to 0, Dark to 1).withIndex()) mock(Monet.palette(args.first, seeds[args.second], .5f, args.second), cw + gap + col * (w + gap), y)
                for (a in 0..1) {
                    Monet.algo = a
                    val x = cw + gap + (4 + a) * (w + gap)
                    g.color = awt(Monet.coverDark(seeds[a])); g.fillRect(x, y, w, h)
                    g.drawImage(img, x + (w - 120) / 2, y + 14, 120, 120, null)
                    g.color = java.awt.Color(seeds[a]); g.fillRect(x + (w - 120) / 2, y + 142, 120, 16)
                }
            }
        } finally { Monet.algo = old }
        g.dispose()
        ImageIO.write(out, "png", File(dir, "compare.png"))
    }
}
