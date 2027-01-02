package cc.catsuki.nekoplay

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * 关于页的信息排版：内容全部显示，不出省略号；要换行时只在两节内容之间换，不把一节从中间断开。
 * 一节是一个完整的东西：系统名加版本、一个网址、半条指纹。一节比整行还宽时（窄屏配特大字号）缩小字号放下
 */
internal object WholeLines {
    /** 「A / B」「A · B」里的分隔符；换行时行尾不留分隔符 */
    val INFO = Regex(" [/·] ")
    val WORD = Regex(" ")
    /** 一句话在逗号、句号后面换行，不从词中间断开 */
    val CLAUSE = Regex("(?<=[，。、,.]) ?")
    private const val MIN = 4f

    class Fit(val text: String, val size: Float)

    /** [width] 量一行字在某个字号下多宽。大字号下系统不是按比例放大的，所以缩小后要重新量 */
    fun fit(text: String, sep: Regex, max: Int, size: Float, width: (String, Float) -> Int): Fit {
        val units = text.split(sep)
        var s = size
        repeat(8) {
            val widest = units.maxOf { width(it, s) }
            if (widest > max && s > MIN) s = (s * max / widest * .99f).coerceAtLeast(MIN)
        }
        val seps = sep.findAll(text).map { it.value }.toList()
        val out = StringBuilder()
        var line = ""
        units.forEachIndexed { i, u ->
            val joined = if (i == 0) u else line + seps[i - 1] + u
            if (i == 0 || width(joined, s) <= max) line = joined else { out.append(line).append('\n'); line = u }
        }
        return Fit(out.append(line).toString(), s)
    }
}

@Composable private fun widthOf(m: TextMeasurer, w: Int, mono: Boolean, ls: Float): (String, Float) -> Int {
    val family = if (mono) Mono else Typo.family
    val density = LocalDensity.current
    return { text, size ->
        m.measure(text, TextStyle(fontSize = size.sp, fontWeight = FontWeight(w), fontFamily = family, letterSpacing = (ls * size).sp), softWrap = false, maxLines = 1, density = density).size.width
    }
}

/** 完整显示的一段字，规则见 [WholeLines] */
@Composable internal fun WholeText(
    text: String, size: Int, color: Color, modifier: Modifier = Modifier, sep: Regex = WholeLines.INFO,
    w: Int = 400, mono: Boolean = false, ls: Float = 0f, lh: Float = 0f, align: TextAlign? = null,
) = BoxWithConstraints(modifier) {
    val fit = WholeLines.fit(text, sep, constraints.maxWidth, size.toFloat(), widthOf(rememberTextMeasurer(), w, mono, ls))
    T(fit.text, fit.size, color, w, mono = mono, lines = Int.MAX_VALUE, ls = ls, lh = lh, align = align)
}

/** 标题和值：一行放得下就标题在左、值在右；放不下值挪到标题下面，用整行的宽度（和安卓系统「关于手机」一样） */
@Composable internal fun WholeTitleValue(title: String, value: String?) = BoxWithConstraints(Modifier.fillMaxWidth()) {
    val width = widthOf(rememberTextMeasurer(), 400, false, 0f)
    val gap = with(LocalDensity.current) { RowSz.VALUE_GAP.roundToPx() }
    if (value.isNullOrEmpty() || width(title, 16f) + gap + width(value, 13f) <= constraints.maxWidth) {
        Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween, Alignment.CenterVertically) {
            WholeText(title, 16, c.k, sep = WholeLines.WORD)
            if (!value.isNullOrEmpty()) T(value, 13, c.s, lh = 1.4f)
        }
    } else {
        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            WholeText(title, 16, c.k, sep = WholeLines.WORD)
            WholeText(value, 13, c.s, lh = 1.4f)
        }
    }
}
