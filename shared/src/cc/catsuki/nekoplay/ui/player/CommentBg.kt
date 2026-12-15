package cc.catsuki.nekoplay

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.unit.dp

/**
 * 评论区背景：默认底色 / 自定义背景图 / 当前歌曲封面主色。
 * 手机全屏评论和 PC 右栏评论共用；没设自定义背景时「自定义背景」退回默认样式。
 */
object CommentBg {
    val MODES = listOf("默认", "自定义背景", "封面主色")
    var mode by mutableIntStateOf(0)

    /** 设置里能选的模式：关掉了「自定义背景」功能就不给这一项 */
    val availableModes: List<Int> get() = MODES.indices.filter { it != 1 || Features.on("bg") }

    /** 现在真的在画自定义背景图（评论区底色要透明） */
    val image: Boolean get() = mode == 1 && Bg.on

    fun load() { mode = Plat.prefs("ui").getInt("commentBg", 0).coerceIn(0, MODES.size - 1) }
    fun set(m: Int) { mode = m; Plat.prefs("ui").edit().putInt("commentBg", m).apply() }
}

/** 封面主色配色：深色主题沿用封面沉浸播放页的压暗底 + 白字；浅色主题用同色相的浅底 + 深字，文字对比度都够 */
internal fun commentCoverPal(bg: Color, dark: Boolean): Pal {
    if (dark) {
        return coverPal(bg).copy(bar = lerp(bg, Color.White, .07f), pop = lerp(bg, Color.White, .1f), page = lerp(bg, Color.Black, .18f))
    }
    val ink = Color(0xFF0E1117)
    return Light.copy(
        k = ink, s = ink.copy(alpha = .62f), s2 = ink.copy(alpha = .75f),
        p = lerp(bg, Color.Black, .55f), sheet = bg, bar = lerp(bg, Color.Black, .06f), page = lerp(bg, Color.White, .55f),
        pop = lerp(bg, Color.White, .4f), hl = ink.copy(alpha = .07f), ph = lerp(bg, Color.Black, .1f), tagBg = ink, tagFg = bg,
    )
}

/** 封面种子色 → 评论区底色（深色压暗、浅色提亮，色相跟封面一致） */
internal fun commentCoverBg(argb: Int, dark: Boolean): Color {
    if (dark) return coverBg(argb)
    val (h, s) = Monet.hueSat(argb)
    return Monet.hsl(h, (s * .7f).coerceIn(.12f, .6f), .88f)
}

/** 给评论区套上背景：自定义背景图（叠一层底色保证文字可读）或封面主色配色 */
@Composable fun CommentSurface(t: Track, content: @Composable () -> Unit) {
    val p = c
    when {
        CommentBg.image -> Box(Modifier.fillMaxSize()) {
            BgLayer(base = p.sheet)
            Box(Modifier.fillMaxSize().background(p.sheet.copy(alpha = .35f)))
            content()
        }
        CommentBg.mode == 2 -> {
            var seed by remember { mutableStateOf<Int?>(null) }
            LaunchedEffect(t.cover) { seed = t.cover?.let { runCatching { Monet.fromCover(it) }.getOrNull() } ?: seed }
            val target = seed?.let { commentCoverBg(it, p.dark) } ?: p.sheet
            val bg by animateColorAsState(target, tween(600), label = "commentBg")
            CompositionLocalProvider(LocalPal provides commentCoverPal(bg, p.dark), content = content)
        }
        else -> content()
    }
}

/** 设置里的评论区背景选项 */
@Composable fun CommentBgSettings() {
    val p = c
    SetLine("评论区背景", "评论区用默认底色、自定义背景图，或者跟着当前歌曲封面的主色变") {
        val modes = CommentBg.availableModes
        ChipRow(modes.map { tr(CommentBg.MODES[it]) }, modes.indexOf(CommentBg.mode).coerceAtLeast(0)) { CommentBg.set(modes[it]) }
        if (CommentBg.mode == 1 && !Bg.on) T(tr("还没有设置自定义背景图，评论区先用默认样式"), 13, p.s, modifier = Modifier.padding(top = 8.dp))
    }
}
