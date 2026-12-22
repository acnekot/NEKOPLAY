package cc.catsuki.nekoplay

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * 尺寸规范：页面边距、控件高度和图标大小全局只用这几档，新页面照着用，不要再写零散的数值。
 *
 *   页面：左右 18，列表顶部 20、底部 28；并排按钮之间 10
 *   按钮：L 48（页面主操作：播放、随机播放）/ M 44（弹窗确认取消、表单提交、输入框）
 *         chip 32（可选中的标签、分段切换）/ S 28（行内小按钮，外面留 44 的点击热区）
 *   图标按钮：点击热区 44；弹层 / 标题栏的关闭 14，列表行尾的删除 12
 *   导航标签（LIST、QUEUE、NOW PLAYING 这类等宽小字）：12 号、700、字距 .12
 */
object Sz {
    val PAGE = 18.dp
    val PAGE_TOP = 20.dp
    val PAGE_BOTTOM = 28.dp
    val GAP = 10.dp
    val HIT = 44.dp
    val FIELD = 44.dp
    val FIELD_PAD = 12.dp
    val CHIP = 32.dp
    val CHIP_PAD = 14.dp
    val SMALL = 28.dp
    val SMALL_PAD = 10.dp
    val ICON_CLOSE = 14.dp
    val ICON_ROW = 12.dp
}

/** 按钮档位：高度、字号、左右内边距 */
enum class Btn(val h: Dp, val font: Int, val pad: Dp) {
    L(48.dp, Fs.BODY, 14.dp),
    M(44.dp, Fs.SUB, 14.dp),
}

/** 列表页统一的内容边距 */
fun pagePadding(bottom: Dp = Sz.PAGE_BOTTOM, top: Dp = Sz.PAGE_TOP) = PaddingValues(start = Sz.PAGE, end = Sz.PAGE, top = top, bottom = bottom)

/** 实心按钮（弹窗里的确认、允许这类）：主色底白字，危险操作用报错色 */
@Composable fun FillBtn(label: String, modifier: Modifier = Modifier, sz: Btn = Btn.M, danger: Boolean = false, onClick: () -> Unit) {
    val bg = if (danger) c.bad else c.p
    val sb = rememberSkinButton("btn.primary", "primary", defaultBg = bg, defaultFg = Color.White)
    val hasSkin = SkinStore.active() != null
    Box(modifier.press(.96f, true, onClick = onClick).height(sz.h).then(if (hasSkin && !danger) sb.modifier else Modifier.background(bg))
        .padding(horizontal = sz.pad), contentAlignment = Alignment.Center) { T(trKnown(label), sz.font, if (danger) Color.White else sb.fg, 700) }
}

/** 弹窗底部「取消 / 确认」一行：两个 M 档按钮各占一半 */
@Composable fun DialogBtns(cancel: String, ok: String, danger: Boolean = false, onCancel: () -> Unit, onOk: () -> Unit) =
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(Sz.GAP)) {
        if (cancel.isNotEmpty()) OutlineBtn(cancel, Btn.M, modifier = Modifier.weight(1f), onClick = onCancel)
        FillBtn(ok, Modifier.weight(1f), danger = danger, onClick = onOk)
    }

/**
 * 行内小按钮（S 档）：28 高的方块，12 号粗体，外面留 44 的点击热区。
 * icon 在文字前，trailing 在文字后（比如「历史日推 >」）；on 时主色底白字。
 * hit = false 时不加 44 的热区外框，用在要和别的元素底边对齐的地方。
 */
@Composable fun SmallBtn(text: String, icon: String? = null, trailing: String? = null, on: Boolean = false, color: Color = c.k, hit: Boolean = true, onClick: () -> Unit) {
    val sb = rememberSkinButton("btn.link", "outline", defaultBg = Color.Transparent, defaultFg = color, defaultBorder = SkinStore.active()?.defaultBorder)
    val hasSkin = SkinStore.active() != null
    val fg = if (on) Color.White else sb.fg
    Box(Modifier.press(.96f, onClick = onClick).then(if (hit) Modifier.defaultMinSize(Sz.HIT, Sz.HIT) else Modifier), contentAlignment = Alignment.Center) {
        Row(Modifier.height(Sz.SMALL).then(when { on -> Modifier.background(c.p).nbf(1.dp, c.p); hasSkin -> sb.modifier; else -> Modifier.nbf(1.dp, color) })
            .padding(start = Sz.SMALL_PAD, end = if (trailing != null) 6.dp else Sz.SMALL_PAD), verticalAlignment = Alignment.CenterVertically) {
            if (icon != null) { NIcon(icon, 14.dp, fg); Spacer(Modifier.width(5.dp)) }
            T(tr(text), Fs.META, fg, 700, ls = .04f, lines = 1)
            if (trailing != null) { Spacer(Modifier.width(2.dp)); NIcon(trailing, 12.dp, fg) }
        }
    }
}

/** 可选中的标签（chip 档）：32 高，选中时墨色底；筛选行、分段切换共用 */
/** [pad] 是左右内边距；[fit] 时（等宽格子里）字放不下先缩字号，不截成省略号 */
@Composable fun ChipBtn(label: String, on: Boolean, modifier: Modifier = Modifier, border: Boolean = true, pad: Dp = Sz.CHIP_PAD, fit: Boolean = false, onClick: () -> Unit) {
    val p = c
    val bg = androidx.compose.animation.animateColorAsState(if (on) p.k else Color.Transparent, Motion.standard(), label = "chip")
    // 选中时文字轻放大 5%，和变色一起过渡（#101 统一风格时丢了，补回）
    val selA = androidx.compose.animation.core.animateFloatAsState(if (on) 1f else 0f, Motion.standard(), label = "chipSel")
    val skinShape = SkinStore.active()?.defaultShape?.toComposeShape()
    Box(modifier.press(onClick = onClick).height(Sz.CHIP)
        .then(if (skinShape != null) Modifier.clip(skinShape) else Modifier)
        .drawBehind { drawRect(bg.value) }
        .then(if (border) Modifier.nbf(1.dp, p.k) else Modifier)
        .padding(horizontal = pad), contentAlignment = Alignment.Center) {
        Box(Modifier.graphicsLayer { val sc = 1f + .05f * selA.value; scaleX = sc; scaleY = sc }) {
            T(trKnown(label), Fs.SUB, if (on) p.tagFg else p.k, 700, lines = 1, fitMin = if (fit) Fs.TAG - 1 else null)
        }
    }
}

/** 图标按钮：44 的点击热区里放一个图标；关闭用 Sz.ICON_CLOSE，列表行尾的删除用 Sz.ICON_ROW */
@Composable fun IconHit(icon: String, iconSize: Dp = Sz.ICON_CLOSE, color: Color = c.k, onClick: () -> Unit) =
    Box(Modifier.size(Sz.HIT).press(onClick = onClick), contentAlignment = Alignment.Center) { NIcon(icon, iconSize, color) }

/** 输入框外框：44 高、左右 12，和 M 档按钮一样高 */
@Composable fun Modifier.fieldBox(color: Color = c.k): Modifier = fillMaxWidth().height(Sz.FIELD).nbf(1.dp, color).padding(horizontal = Sz.FIELD_PAD)

/** 导航标签：LIST、QUEUE、NOW PLAYING 这类等宽小字，全应用一个写法 */
@Composable fun NavLabel(text: String, color: Color = c.s, modifier: Modifier = Modifier) = T(text, Fs.META, color, 700, mono = true, ls = .12f, modifier = modifier)

/** 列表状态占位（LOADING、EMPTY、NO TRACK 这类）：13 号等宽次要色，全应用一个写法 */
@Composable fun StatusText(text: String, modifier: Modifier = Modifier) = T(text, Fs.SUB, c.s, mono = true, ls = .08f, modifier = modifier)
