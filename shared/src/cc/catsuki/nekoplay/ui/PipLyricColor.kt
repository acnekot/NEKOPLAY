package cc.catsuki.nekoplay

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance

/** iOS 画中画歌词的颜色（#359）。窗口不能透明，底色总是深的 */
object PipLyricColor {
    val BG = Color(0xFF14171F)

    /** 主题主色太暗时往白里提，直到看得清（对比度 4.5） */
    fun readable(accent: Color): Color {
        val bg = BG.luminance() + .05f
        var c = accent
        repeat(20) {
            if ((c.luminance() + .05f) / bg >= 4.5f) return c
            c = lerp(c, Color.White, .1f)
        }
        return c
    }
}
