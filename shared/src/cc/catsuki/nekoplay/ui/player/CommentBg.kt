package cc.catsuki.nekoplay

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay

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

    /** 评论区动效：评论逐条浮现（设置 → 播放页里的开关，默认开） */
    var enter by mutableStateOf(true)

    /** 楼层回复怎么看：弹出面板，或在那条评论下面就地展开 */
    val REPLY_MODES = listOf("弹出面板", "就地展开")
    var reply by mutableIntStateOf(0)
    val replyPopup: Boolean get() = reply == 0

    /** 一条评论怎么排：标准，或头像小、日期跟在昵称下面、行距更密的紧凑 */
    val LAYOUTS = listOf("标准", "紧凑")
    var layout by mutableIntStateOf(0)
    val compact: Boolean get() = layout == 1

    fun load() {
        mode = Plat.prefs("ui").getInt("commentBg", 0).coerceIn(0, MODES.size - 1)
        enter = Plat.prefs("ui").getBoolean("commentEnter", true)
        reply = Plat.prefs("ui").getInt("commentReply", 0).coerceIn(0, REPLY_MODES.size - 1)
        layout = Plat.prefs("ui").getInt("commentLayout", 0).coerceIn(0, LAYOUTS.size - 1)
    }
    fun set(m: Int) { mode = m; Plat.prefs("ui").edit().putInt("commentBg", m).apply() }
    fun saveEnter(on: Boolean) { enter = on; Plat.prefs("ui").edit().putBoolean("commentEnter", on).apply() }
    fun saveReply(m: Int) { reply = m; Plat.prefs("ui").edit().putInt("commentReply", m).apply() }
    fun saveLayout(m: Int) { layout = m; Plat.prefs("ui").edit().putInt("commentLayout", m).apply() }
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
internal fun commentCoverBg(argb: Int, dark: Boolean): Color = if (dark) coverBg(argb) else Monet.coverLight(argb)

/** 评论区现在用的配色：选了「封面主色」时跟着这首歌的封面走，其余跟主题 */
@Composable internal fun rememberCommentPal(t: Track): Pal {
    val p = c
    if (CommentBg.mode != 2) return p
    var seed by remember { mutableStateOf<Int?>(null) }
    LaunchedEffect(t.cover, Monet.algo) { seed = t.cover?.let { Monet.fromCover(it) } }
    val target = remember(seed, Monet.algo, p.dark) { seed?.let { commentCoverBg(it, p.dark) } } ?: p.sheet
    val bg by animateColorAsState(target, Motion.timed(600), label = "commentBg")
    return commentCoverPal(bg, p.dark)
}

/** 给评论区套上背景：默认底色、自定义背景图（叠一层底色保证文字可读）或封面主色，上面再盖一层跟着进退场走的压暗（CommentDim.kt） */
@Composable internal fun CommentSurface(t: Track, lift: (Float) -> Float, content: @Composable () -> Unit) {
    CompositionLocalProvider(LocalPal provides rememberCommentPal(t)) {
        val p = c
        Box(Modifier.fillMaxSize()) {
            if (CommentBg.image) {
                BgLayer(base = p.sheet)
                Box(Modifier.fillMaxSize().background(p.sheet.copy(alpha = CommentDim.BASE)))
            } else Box(Modifier.fillMaxSize().background(p.sheet))
            CommentScrim(lift)
            content()
        }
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

/** 设置里的评论布局选项 */
@Composable fun CommentLayoutSettings() = SetLine("评论布局", null) {
    ChipRow(CommentBg.LAYOUTS.map { tr(it) }, CommentBg.layout) { CommentBg.saveLayout(it) }
}

/** 设置里的评论区动效开关 */
@Composable fun CommentEnterSettings() =
    SwitchRow("评论区动效", "打开评论区、切换热门 / 最新、加载更多时，评论一条接一条浮现出来", CommentBg.enter) { CommentBg.saveEnter(it) }

/**
 * 评论逐条进场的记账：同一批出现的评论（打开评论区、切换热门 / 最新、翻到下一页）按先后错开浮现，
 * 已经浮现过的评论滚出屏幕再滚回来不重播。每个列表（每首歌的热门 / 最新、每层楼的回复）各用一份。
 */
internal class CommentEnterState {
    private val seen = HashSet<Long>()
    private var batchAt = 0L
    private var batchN = 0

    /** 第一次见到这条评论返回 true（要播进场），见过的返回 false */
    fun firstSeen(id: Long): Boolean = seen.add(id)

    /** 这条评论在本批里该等多久再浮现：隔得近的算同一批，往后排；一批最多错开 [MAX_STEPS] 条，后面的一起出 */
    fun delayFor(now: Long, stepMs: Long): Long {
        if (now - batchAt > BATCH_GAP_MS) { batchAt = now; batchN = 0 }
        return stepMs * minOf(batchN++, MAX_STEPS)
    }

    companion object {
        const val STEP_MS = 38L
        const val MAX_STEPS = 8
        const val BATCH_GAP_MS = 250L
        const val RISE_DP = 14f
    }
}

/**
 * 评论进场动效：淡入 + 从下面浮上来一点，时长和曲线跟应用的「页面」动效一致（动效速度、外置动效插件都生效）。
 * 装了带列表瀑布入场的动效插件时，跟其它列表一样走插件的瀑布入场；关掉「评论区动效」或全局关动效时直接显示。
 */
@Composable internal fun Modifier.commentEnter(id: Long, st: CommentEnterState): Modifier {
    val fresh = remember(st, id) { st.firstSeen(id) }
    if (!CommentBg.enter || AnimStyle.off) return this
    if (AnimStyle.pluginProfile != null && MotionEffects.listStaggerMs > 0) return cascadeEnter()
    val prog = remember(st, id) { Animatable(if (fresh) 0f else 1f) }
    LaunchedEffect(st, id) {
        if (prog.value >= 1f) return@LaunchedEffect
        val d = st.delayFor(System.currentTimeMillis(), (CommentEnterState.STEP_MS / Anim.f).toLong())
        if (d > 0L) delay(d)
        prog.animateTo(1f, Motion.page())
    }
    return graphicsLayer {
        val v = prog.value
        if (v < 1f) {
            alpha = v
            translationY = (1f - v) * CommentEnterState.RISE_DP.dp.toPx()
            // 整行一起淡入。逐笔乘透明度（ModulateAlpha）在电脑上会把淡入时的透明度留在头像上，淡入完头像还是看不见
        }
    }
}
