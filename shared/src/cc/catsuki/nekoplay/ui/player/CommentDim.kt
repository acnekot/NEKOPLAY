package cc.catsuki.nekoplay

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.unit.IntSize
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.pow

/**
 * 进评论区时把背景压暗多少。都按「看上去的明度」算：相对亮度开 2.2 次方，0 黑 1 白，盖一层半透明黑正好按比例变小。
 * 深色配色盖黑；浅色配色的字是深的，盖黑只会更难读，改成把背景图里偏暗的地方往底色提，纯色底本来就看得清，不动。
 */
internal object CommentDim {
    /** 深色：背景亮的地方压到这么暗，昵称和日期那种灰字的对比度才有 4.5 */
    const val DARK_MAX = .23f

    /** 浅色：背景暗的地方至少提到这么亮，道理同上 */
    const val LIGHT_MIN = .77f

    /** 已经看得清的背景也压掉两成多，进出评论区有个明暗变化 */
    const val EASE = .78f

    /** 压到这里为止，本来就比这暗的不动，免得变成一片黑 */
    const val FLOOR = .12f

    /** 自定义背景图上原来就叠着的那层底色 */
    const val BASE = .35f

    fun tone(c: Color): Float = c.luminance().pow(1 / 2.2f)

    /** 深色配色盖多浓的黑；[bright] 是背景里偏亮的地方 */
    fun black(bright: Float): Float =
        if (bright <= FLOOR) 0f else 1f - minOf(DARK_MAX, bright * EASE).coerceAtLeast(FLOOR) / bright

    /** 浅色配色再盖多浓的底色；[dim] 是背景里偏暗的地方，[sheet] 是底色 */
    fun wash(dim: Float, sheet: Float): Float {
        val to = minOf(LIGHT_MIN, sheet * .95f)
        return if (dim >= to) 0f else (to - dim) / (sheet - dim)
    }

    /** 纯色底（默认底色、封面主色）压暗后的颜色，楼层回复面板直接用它当底色 */
    fun flat(sheet: Color, dark: Boolean): Color = if (dark) Color.Black.copy(alpha = black(tone(sheet))).compositeOver(sheet) else sheet

    /** 缩得很小的背景图，每格一个明度 */
    class Tones(val w: Int, val h: Int, val v: FloatArray)

    // 只记图的身份不记图本身，换掉的背景图才放得掉
    private var memo: Pair<Int, Tones>? = null
    fun cached(img: ImageBitmap): Tones? = memo?.takeIf { it.first == img.hashCode() }?.second

    suspend fun measure(img: ImageBitmap): Tones = cached(img) ?: withContext(Dispatchers.Default) {
        val w = 40; val h = (img.height * w / img.width.coerceAtLeast(1)).coerceIn(1, 160)
        val px = Plat.impl.pixels(Plat.impl.scaled(img, w, h))
        Tones(w, h, FloatArray(w * h) { tone(Color(px[it] or (0xFF shl 24))) })
    }.also { memo = img.hashCode() to it }

    /** 屏幕上看得到的那部分（铺满裁切，再按背景设置缩放、挪位置）里偏暗和偏亮的明度，各留一成给零星的暗点和高光 */
    fun range(t: Tones, view: IntSize, scale: Float, ox: Float, oy: Float): ClosedFloatingPointRange<Float>? {
        if (view.width <= 0 || view.height <= 0) return null
        val k = maxOf(view.width.toFloat() / t.w, view.height.toFloat() / t.h) * scale
        val x0 = (view.width - t.w * k) / 2 + ox * view.width; val y0 = (view.height - t.h * k) / 2 + oy * view.height
        val seen = ArrayList<Float>(t.v.size)
        for (y in 0 until t.h) {
            if (y0 + (y + .5f) * k !in 0f..view.height.toFloat()) continue
            for (x in 0 until t.w) if (x0 + (x + .5f) * k in 0f..view.width.toFloat()) seen += t.v[y * t.w + x]
        }
        if (seen.isEmpty()) return null
        seen.sort()
        return seen[seen.lastIndex / 10]..seen[seen.lastIndex * 9 / 10]
    }

    /** 背景图按不透明度叠在底色上，再盖上原来那层底色之后的明度 */
    fun behind(img: Float, sheet: Float, alpha: Float): Float = (img * alpha + sheet * (1 - alpha)) * (1 - BASE) + sheet * BASE

    /** 自定义背景图上这一层该多浓；没量到图之前先按底色算 */
    fun overImage(r: ClosedFloatingPointRange<Float>?, sheet: Float, alpha: Float, dark: Boolean): Float =
        if (dark) black(behind(r?.endInclusive ?: sheet, sheet, alpha)) else wash(behind(r?.start ?: sheet, sheet, alpha), sheet)
}

/**
 * 评论区背景和文字之间的那层压暗。跟着评论区一起来一起走：打开时和滑进来同一套动效，关掉时退回去；
 * 手指往下拉的时候按露出来的比例变淡（[lift] 收到面板高度，返回还剩多少，1 是没拉）。
 */
@Composable internal fun CommentScrim(lift: (Float) -> Float) {
    val p = c
    val open = LocalNav.current.comments != null
    var view by remember { mutableStateOf(IntSize.Zero) }
    val sheet = CommentDim.tone(p.sheet)
    val img = Bg.image.takeIf { CommentBg.image }
    val amount = if (img == null) {
        rememberUpdatedState(if (p.dark) CommentDim.black(sheet) else 0f)
    } else {
        var tones by remember(img) { mutableStateOf(CommentDim.cached(img)) }
        LaunchedEffect(img) { if (tones == null) tones = CommentDim.measure(img) }
        val range = remember(tones, view, Bg.scale, Bg.ox, Bg.oy) { tones?.let { CommentDim.range(it, view, Bg.scale, Bg.ox, Bg.oy) } }
        animateFloatAsState(CommentDim.overImage(range, sheet, Bg.alpha, p.dark), Motion.standard(), label = "commentDim")
    }
    val shown = remember { Animatable(0f) }
    LaunchedEffect(open) { shown.animateTo(if (open) 1f else 0f, if (!Screen.wide) spF else if (open) Motion.page() else Motion.standard()) }
    val ink = if (p.dark) Color.Black else p.sheet
    // 单独一层：明暗在变的时候只重画这一块，不连累下面的背景图和上面的评论
    Box(Modifier.fillMaxSize().onSizeChanged { view = it }.graphicsLayer().drawBehind {
        val a = (amount.value * shown.value * lift(size.height)).coerceIn(0f, 1f)
        if (a > 0f) drawRect(ink, alpha = a)
    })
}
