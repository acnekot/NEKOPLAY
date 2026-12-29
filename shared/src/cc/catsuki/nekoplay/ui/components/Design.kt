package cc.catsuki.nekoplay

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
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
@Composable fun pagePadding(bottom: Dp = Sz.PAGE_BOTTOM, top: Dp = room.top) = PaddingValues(start = room.page, end = room.page, top = top, bottom = bottom)

/** 压在主色上的字和图标：平常是白的；Spotify、YT Music 样式的播放页拿白色当主色，那时用黑的 */
internal val Pal.onP: Color get() = if (p.luminance() > .7f) Color.Black else Color.White

/** 实心按钮（弹窗里的确认、允许这类）：主色底白字，危险操作用报错色 */
@Composable fun FillBtn(label: String, modifier: Modifier = Modifier, sz: Btn = Btn.M, danger: Boolean = false, onClick: () -> Unit) {
    val bg = if (danger) c.bad else c.p
    val sb = rememberSkinButton("btn.primary", "primary", defaultBg = bg, defaultFg = c.onP)
    val hasSkin = SkinStore.active() != null
    Box(modifier.press(.96f, true, onClick = onClick).height(sz.h).then(if (hasSkin && !danger) sb.modifier else Modifier.background(bg))
        .padding(horizontal = sz.pad), contentAlignment = Alignment.Center) { T(trKnown(label), sz.font, if (danger) Color.White else sb.fg, 700) }
}

/** 弹窗底部「取消 / 确认」一行：两个 M 档按钮各占一半。[ready] 为 false 时确认变淡、点不了 */
@Composable fun DialogBtns(cancel: String, ok: String, danger: Boolean = false, ready: Boolean = true, onCancel: () -> Unit, onOk: () -> Unit) =
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(Sz.GAP)) {
        if (cancel.isNotEmpty()) OutlineBtn(cancel, Btn.M, modifier = Modifier.weight(1f), onClick = onCancel)
        Box(Modifier.weight(1f).alpha(if (ready) 1f else .35f)) { FillBtn(ok, Modifier.fillMaxWidth(), danger = danger) { if (ready) onOk() } }
    }

/**
 * 行内小按钮（S 档）：28 高的方块，12 号粗体，外面留 44 的点击热区。
 * icon 在文字前，trailing 在文字后（比如「历史日推 >」）；on 时主色底白字。
 * 报错色的是删除、清空这类，按下震一下；其它的不震。
 * hit = false 时不加 44 的热区外框，用在要和别的元素底边对齐的地方。
 * line = true 时画成细描边（设置行尾的「清空」「复制」），不用浅色底；有皮肤时照皮肤的画。
 */
@Composable fun SmallBtn(text: String, icon: String? = null, trailing: String? = null, on: Boolean = false, color: Color = c.k, hit: Boolean = true, line: Boolean = false, onClick: () -> Unit) {
    val sb = rememberSkinButton("btn.link", "outline", defaultBg = Color.Transparent, defaultFg = color, defaultBorder = SkinStore.active()?.defaultBorder)
    val hasSkin = SkinStore.active() != null
    val fg = if (on) Color.White else sb.fg
    Box(Modifier.press(.96f, color == c.bad, onClick = onClick).then(if (hit) Modifier.defaultMinSize(Sz.HIT, Sz.HIT) else Modifier), contentAlignment = Alignment.Center) {
        // 高度跟着字号长，特大字号时字不会被切掉半截
        val face = when { on -> Modifier.background(c.p).nbf(1.dp, c.p); hasSkin -> sb.modifier; line -> Modifier.border(1.dp, color); else -> Modifier.nbf(1.dp, color) }
        Row(Modifier.heightIn(min = Sz.SMALL).then(face)
            .padding(start = Sz.SMALL_PAD, end = if (trailing != null) 6.dp else Sz.SMALL_PAD), verticalAlignment = Alignment.CenterVertically) {
            if (icon != null) { NIcon(icon, 14.dp, fg); Spacer(Modifier.width(5.dp)) }
            T(tr(text), Fs.META, fg, 700, ls = .04f, lines = 1)
            if (trailing != null) { Spacer(Modifier.width(2.dp)); NIcon(trailing, 12.dp, fg) }
        }
    }
}

/**
 * 可选中的标签（chip 档）：32 高，选中时墨色底；筛选行、分段切换共用，全应用只有这一种。
 * Spotify / YT Music 主题里画成它们的胶囊（Spotify 选中是主色底）；[border] = false 的是外面已经有框的分段切换，不变形。
 * 单选的一组里再点已选的不该有变化，由调用处判断（多选的地方要靠再点一次取消）。
 * [haptic]：切换状态会震一下，点了只是进别的页面的传 false。[pad] 是左右内边距；[fit] 时（等宽格子里）字放不下先缩字号，不截成省略号
 */
/** 状态灯的颜色：ok 绿、busy 黄、bad 红；[dark] 是灯底下是不是深色 */
fun toneColor(tone: String, dark: Boolean): Color = when (tone) {
    "ok" -> if (dark) Color(0xFF3FB950) else Color(0xFF1A7F37)
    "busy" -> if (dark) Color(0xFFE3B341) else Color(0xFFB07D00)
    else -> if (dark) Dark.bad else Light.bad
}

/** 状态灯：一个小圆点。只有颜色分不清，旁边要配字 */
@Composable fun StatusDot(tone: String, dark: Boolean = c.dark, size: Dp = 8.dp) = Box(Modifier.size(size).background(toneColor(tone, dark), CircleShape))

/** [tone]：文字前面加一个状态灯，空的不加 */
@Composable fun ChipBtn(
    label: String, on: Boolean, modifier: Modifier = Modifier, border: Boolean = true, pad: Dp = Sz.CHIP_PAD, fit: Boolean = false, haptic: Boolean = true,
    tone: String = "", onClick: () -> Unit,
) {
    val p = c
    val pill = AppTheme.custom && border
    val spotify = pill && AppTheme.spotify
    val fill = if (on) (if (spotify) p.p else p.k) else if (pill) p.sheet else Color.Transparent
    val fg = if (!on) p.k else if (spotify) (if (p.dark) Color.Black else Color.White) else if (pill) p.page else p.tagFg
    val bg = androidx.compose.animation.animateColorAsState(fill, Motion.standard(), label = "chip")
    // 选中时文字轻放大 5%，和变色一起过渡（#101 统一风格时丢了，补回）
    val selA = androidx.compose.animation.core.animateFloatAsState(if (on) 1f else 0f, Motion.standard(), label = "chipSel")
    val skinShape = if (pill) RoundedCornerShape(if (spotify) 16.dp else 8.dp) else SkinStore.active()?.defaultShape?.toComposeShape()
    Box(modifier.press(haptic = haptic, onClick = onClick).height(Sz.CHIP)
        .then(if (skinShape != null) Modifier.clip(skinShape) else Modifier)
        .drawBehind { drawRect(bg.value) }
        .then(if (border && !pill) Modifier.nbf(1.dp, p.k) else Modifier)
        .padding(horizontal = pad), contentAlignment = Alignment.Center) {
        Box(Modifier.graphicsLayer { val sc = 1f + .05f * selA.value; scaleX = sc; scaleY = sc }) {
            val text = @Composable { T(trKnown(label), Fs.SUB, fg, if (pill) 600 else 700, lines = 1, fitMin = if (fit) Fs.TAG - 1 else null) }
            if (tone.isEmpty()) text() else Row(verticalAlignment = Alignment.CenterVertically) { StatusDot(tone, dark = fg.luminance() > .5f); Spacer(Modifier.width(6.dp)); text() }
        }
    }
}

/** 图标按钮：44 的点击热区里放一个图标；关闭用 Sz.ICON_CLOSE，列表行尾的删除用 Sz.ICON_ROW（按下震一下） */
@Composable fun IconHit(icon: String, iconSize: Dp = Sz.ICON_CLOSE, color: Color = c.k, onClick: () -> Unit) =
    Box(Modifier.size(Sz.HIT).press(haptic = iconSize == Sz.ICON_ROW, onClick = onClick), contentAlignment = Alignment.Center) { NIcon(icon, iconSize, color) }

/** 面板右上角的关闭：全应用只有这一种写法，读屏软件念「关闭面板」 */
@Composable fun CloseBtn(modifier: Modifier = Modifier, onClick: () -> Unit) {
    val what = tr("关闭面板")
    Box(modifier.size(Sz.HIT).semantics { contentDescription = what }.press(onClick = onClick), contentAlignment = Alignment.Center) { NIcon(NIcons.close, Sz.ICON_CLOSE) }
}

/** 输入框外框：44 高、左右 12，和 M 档按钮一样高 */
@Composable fun Modifier.fieldBox(color: Color = c.k): Modifier = fillMaxWidth().height(Sz.FIELD).nbf(1.dp, color).padding(horizontal = Sz.FIELD_PAD)

/** 导航标签：LIST、QUEUE、NOW PLAYING 这类等宽小字，全应用一个写法 */
@Composable fun NavLabel(text: String, color: Color = c.s, modifier: Modifier = Modifier) = T(text, Fs.META, color, 700, mono = true, ls = .12f, modifier = modifier)

/** 列表状态占位（LOADING、EMPTY、NO TRACK 这类）：13 号等宽次要色，全应用一个写法 */
@Composable fun StatusText(text: String, modifier: Modifier = Modifier) = T(text, Fs.SUB, c.s, mono = true, ls = .08f, modifier = modifier)

/** 空状态：英文小标签；[hint] 只在要用户动手才会有内容时写，一句话说清做什么 */
@Composable fun EmptyNote(tag: String, hint: String? = null, modifier: Modifier = Modifier) = Column(modifier) {
    StatusText(tag)
    if (hint != null) { Spacer(Modifier.height(6.dp)); T(tr(hint), Fs.SUB, c.s, lines = 3, lh = 1.4f) }
}

/** 加载失败：写清原因，下面放「重试」。[note] 是接在原因后面的补充说明 */
@Composable fun LoadFail(why: String?, modifier: Modifier = Modifier, note: String = "", onRetry: () -> Unit) = Column(modifier) {
    val head = tr("加载失败") + if (why.isNullOrBlank()) "" else "：$why"
    T(head + if (note.isEmpty()) "" else tr(note), Fs.SUB, c.bad, lines = if (Debug.on) 12 else 3, lh = 1.4f)
    SmallBtn("重试", onClick = onRetry)
}

/** 分页列表最后一行：失败（带重试）、加载中、空、到底。[empty] 是列表里还一条都没有 */
@Composable fun ListTail(err: String?, busy: Boolean, empty: Boolean, more: Boolean, modifier: Modifier = Modifier.padding(vertical = 20.dp), emptyTag: String = "EMPTY", onRetry: () -> Unit) {
    if (err != null) LoadFail(err, modifier, onRetry = onRetry)
    else StatusText(when { busy -> "LOADING"; more -> ""; empty -> emptyTag; else -> "END" }, modifier)
}

/** 默认主题直角，Spotify / YT Music 主题跟它们自己的圆角走 */
internal fun themeShape(radius: Dp): Shape = if (AppTheme.custom) RoundedCornerShape(radius) else RectangleShape
