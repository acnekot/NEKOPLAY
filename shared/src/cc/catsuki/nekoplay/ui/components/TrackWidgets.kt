package cc.catsuki.nekoplay

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.HoverInteraction
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

@Composable fun TrackRow(
    t: Track, current: Boolean, label: String? = null, onLong: (() -> Unit)? = null,
    scrollState: androidx.compose.foundation.lazy.LazyListState? = null,
    /** 序号（从 1 数）；只有歌单 / 专辑这类有顺序的列表传，并且 设置 → 首页与曲库 → 歌单显示序号 开着才显示 */
    num: Int? = null, numDigits: Int = 2,
    /** 点的是正在放的这首时暂停 / 继续，不从头放；点了另有用处的列表传 false */
    tapToggles: Boolean = true,
    /** 行尾的按钮（队列的移除和拖动），和整行共用选中底色 */
    tail: (@Composable RowScope.() -> Unit)? = null, onClick: () -> Unit,
) {
    val p = c
    val unplayable = remember(t.id, TrackPrivilegeCache.version) {
        !t.local && Plugins.isPlugin(t.id) && TrackPrivilegeCache.isUnplayable(t.id)
    }
    val fg = when {
        current -> p.p
        unplayable -> p.k.copy(alpha = 0.45f)
        else -> p.k
    }
    // 懒分配选中动效与悬停动效：未选中且未悬停的普通曲目行 0 Animatable / 0 协程，消除切页首帧协程风暴
    var everCur by remember { mutableStateOf(current) }
    if (current) everCur = true
    val curAnim = if (everCur) remember { Animatable(if (current) 1f else 0f) } else null
    if (curAnim != null) {
        LaunchedEffect(current) {
            val target = if (current) 1f else 0f
            if (curAnim.value != target) curAnim.animateTo(target, Motion.standard())
        }
    }
    val desktopHover = Plat.isDesktop && !AnimStyle.off && (MotionEffects.hoverTint || MotionEffects.hoverShiftDp > 0.1f)
    var hovered by remember { mutableStateOf(false) }
    var everHov by remember { mutableStateOf(false) }
    val hovAnim = if (desktopHover && everHov) remember { Animatable(0f) } else null
    if (hovAnim != null) {
        LaunchedEffect(hovered) {
            hovAnim.animateTo(if (hovered) 1f else 0f, if (hovered) Motion.quick() else Motion.standard())
        }
    }
    // 关了悬停效果也要知道鼠标在不在行上：行尾的「…」靠它显示
    val hoverMore = Plat.isDesktop && onLong != null
    val shiftDp = if (desktopHover && MotionEffects.hoverShiftDp > 0.1f) MotionEffects.hoverShiftDp * 0.55f else 0f
    val showTint = desktopHover && MotionEffects.hoverTint
    // 只有首屏走错峰入场。滚轮带入的新行直接显示，停下来也不再补播入场。
    val skipEntry = remember(t.id, scrollState) { Plat.isDesktop && scrollState?.isScrollInProgress == true }
    Row(Modifier.fillMaxWidth().height(room.track).then(if (skipEntry) Modifier else Modifier.cascadeEnter()).originRippleItem()
        .then(if (hovAnim != null && shiftDp > 0f) Modifier.graphicsLayer { val h = hovAnim.value; if (h > 0.001f) translationX = (h * shiftDp).dp.toPx() } else Modifier)
        .then(if (desktopHover || hoverMore) Modifier.pointerInput(Unit) {
            awaitPointerEventScope {
                while (true) {
                    val e = awaitPointerEvent()
                    when (e.type) {
                        androidx.compose.ui.input.pointer.PointerEventType.Enter -> { everHov = true; hovered = true }
                        androidx.compose.ui.input.pointer.PointerEventType.Exit -> hovered = false
                    }
                }
            }
        } else Modifier)
        .press(onLong = onLong, hover = Hov.OFF) { if (tapToggles && current && Now.state.value.current?.id == t.id) Ctl.toggle() else onClick() }
        .drawBehind {
            val ext = 10.dp.toPx()
            val ca = curAnim?.value ?: 0f
            val ha = if (showTint && !current && hovAnim != null) hovAnim.value else 0f
            if (ha > 0.01f) drawRect(p.k.copy(alpha = .045f * ha), Offset(-ext, 0f), Size(size.width + ext * 2, size.height))
            if (ca > 0.01f) {
                drawRect(p.hl.copy(alpha = p.hl.alpha * ca), Offset(-ext, 0f), Size(size.width + ext * 2, size.height))
                val barH = size.height * ca
                drawRect(p.p.copy(alpha = ca), Offset(-ext, (size.height - barH) / 2f), Size(3.dp.toPx(), barH))
            }
            if (!Look.flat) drawRect(p.l1, Offset(if (current) -ext else 0f, size.height - 1.dp.toPx()), Size(size.width + if (current) ext * 2 else 0f, 1.dp.toPx()))
        }, verticalAlignment = Alignment.CenterVertically) {
        if (num != null && UiPref.trackNum) {
            // 宽度按整张列表的位数定，10、100 这类换位的地方封面不跟着挪
            Box(Modifier.width((numDigits.coerceAtLeast(2) * 8 + 4).dp), contentAlignment = Alignment.CenterStart) {
                T(num.toString(), 14, if (current) p.p else p.s, if (current) 700 else 500, mono = true)
            }
            Spacer(Modifier.width(6.dp))
        }
        val coverGain = (MotionEffects.selectCoverScale - 1f).coerceAtLeast(0f)
        val fontGain = (MotionEffects.selectFontScale - 1f).coerceAtLeast(0f)
        Box(if (curAnim != null || unplayable) Modifier.graphicsLayer {
            if (curAnim != null) {
                val s = 1f + coverGain * curAnim.value
                scaleX = s; scaleY = s
            }
            if (unplayable && !current) alpha = 0.45f
        } else Modifier) { Cover(t.cover, 44.dp, t.title) }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f).then(if (curAnim != null) Modifier.graphicsLayer {
            val ca = curAnim.value
            if (ca > 0.001f) translationX = 3.dp.toPx() * ca
        } else Modifier)) {
            Row(if (curAnim != null) Modifier.graphicsLayer {
                val s = 1f + fontGain * curAnim.value
                scaleX = s; scaleY = s
                transformOrigin = androidx.compose.ui.graphics.TransformOrigin(0f, 0.5f)
            } else Modifier, verticalAlignment = Alignment.CenterVertically) {
                T(t.title, 16, fg, if (current) 700 else 600, lh = 1.4f, modifier = Modifier.weight(1f, fill = false))
                if (t.vip && UiPref.vipPos == UiPref.VIP_AFTER_TITLE) { Spacer(Modifier.width(6.dp)); VipTag() }
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (t.vip && UiPref.vipPos == UiPref.VIP_BEFORE_ARTIST) VipTag(Modifier.padding(end = 6.dp))
                SourceTag(t)
                T(t.artist, 13, p.s, lh = 1.4f)
            }
        }
        Spacer(Modifier.width(12.dp))
        if (t.vip && UiPref.vipPos == UiPref.VIP_ROW_END) { VipTag(); Spacer(Modifier.width(10.dp)) }
        val durationContent: @Composable () -> Unit = {
            Column(horizontalAlignment = Alignment.End) {
                T(if (t.durationMs > 0) fmt(t.durationMs) else "--:--", 12, fg, mono = true)
                TrackDownloadLabel(t.id, label ?: if (unplayable) "不可播" else null)
            }
        }
        if (Plat.isDesktop && tail == null && onLong != null) {
            DesktopTrackTail(t, hovered, onLong, durationContent)
        } else {
            HoverMore({ hovered }, onLong, durationContent)
        }
        tail?.invoke(this)
    }
}

/**
 * 行尾的 [content]（时长、箭头）：电脑上鼠标移到这一行时换成「…」，点了和长按、右键出同一个菜单。
 * 手机和平板没有这个按钮，靠长按。换的时候宽度不变，歌名不会跟着挪
 */
@Composable internal fun HoverMore(hovered: () -> Boolean, onMore: (() -> Unit)?, content: @Composable () -> Unit) {
    if (onMore == null || !Plat.isDesktop) { content(); return }
    val on by remember { derivedStateOf(hovered) }
    Box(contentAlignment = Alignment.CenterEnd) {
        Box(Modifier.graphicsLayer { alpha = if (on) 0f else 1f }) { content() }
        if (on) Box(Modifier.matchParentSize(), contentAlignment = Alignment.Center) {
            Box(Modifier.requiredSize(44.dp).press(.92f, onClick = onMore), contentAlignment = Alignment.Center) { NIcon(NIcons.more, 18.dp) }
        }
    }
}

@Composable private fun TrackDownloadLabel(id: String, label: String?) {
    if (label != null) { T(trKnown(label), 11, c.s, mono = true, ls = .06f); return }
    if (!Downloads.hasAny) return
    val lab = remember(id) { Downloads.labelFlow(id) }.collectAsState(Downloads.labelNow(id)).value
    if (lab != null) T(trKnown(lab), 11, c.s, mono = true, ls = .06f)
}

/** 拖动进度条时进度线追上手指用的时间 */
const val SCRUB_TRAIL_MS = 150

/** 拖进度条时离副歌标记多近就吸上去、拖出多远松开 */
private val SCRUB_SNAP = 6.dp
private val SCRUB_UNSNAP = 9.dp

/**
 * 进度条：热区 16，线 4（拖动时 6），拖动时出现方形滑块；全程纯绘制层驱动，播放中 0 重组，走满一个像素才重画（见 PlayLine.kt）。
 * 按下/拖动时方块立刻跟手，进度线用 150ms 匀速追上方块（拖尾）；关掉动画时直接跳到位。
 */
@Composable fun ScrubBar(durMs: Long, hit: Dp = 16.dp, interactive: Boolean = true, onScrub: (Float?) -> Unit = {}) {
    val dur = durMs.coerceAtLeast(1L)
    val scope = rememberCoroutineScope()
    val dragState = remember(dur) { mutableStateOf<Float?>(null) }
    val still = LocalStill.current != null
    val fill = remember(dur) { Animatable(if (still) STILL_AT else (Now.position.value.toFloat() / dur).coerceIn(0f, 1f)) }
    val bufFrac = remember(dur) { mutableFloatStateOf(if (still) 0f else (Engine.buffered.value.toFloat() / dur).coerceIn(0f, 1f)) }
    val dragAnim = remember { Animatable(0f) }
    val curScrub by rememberUpdatedState(onScrub)
    val lineW = remember { intArrayOf(0) }
    if (!still) LaunchedEffect(dur) {
        Now.position.collectLatest { pos ->
            if (dragState.value != null) return@collectLatest
            val w = lineW[0]
            val to = nextLine(fill.value, (pos.toFloat() / dur).coerceIn(0f, 1f), w)
            if (to == fill.value) return@collectLatest
            if (AnimStyle.off || kotlin.math.abs(to - fill.value) > 0.08f) fill.snapTo(to)
            else fill.walkLine(to, w, if (Engine.fastPos > 0) 70 else 240) { dragState.value != null }
        }
    }
    if (interactive && !still && UiPref.showBuffer) {
        LaunchedEffect(dur) {
            Engine.buffered.collect { b -> bufFrac.floatValue = nextLine(bufFrac.floatValue, (b.toFloat() / dur).coerceIn(0f, 1f), lineW[0]) }
        }
    }
    // 副歌标记（尝鲜功能，默认关）：只画在能拖的进度条上
    val chorus = if (interactive && !still) rememberChorusMarks(durMs) else emptyList()
    // 手指很靠近副歌起止时吸过去，吸上那一下轻震；没有标记时和原来一样
    val stops by rememberUpdatedState(remember(chorus) { chorusStops(chorus) })
    val haptic = LocalHapticFeedback.current
    val density = LocalDensity.current
    val snap = remember(density) { with(density) { ScrubSnap(SCRUB_SNAP.toPx(), SCRUB_UNSNAP.toPx()) } }
    var hoverFrac by remember(dur) { mutableStateOf<Float?>(null) }
    val p = c
    Box(Modifier.fillMaxWidth().height(hit).then(if (!interactive) Modifier else Modifier.handCursor().then(if (Plat.isDesktop) Modifier.wheelSteps() else Modifier).pointerInput(dur, snap) {
        awaitPointerEventScope {
            while (true) {
                val e = awaitPointerEvent()
                val ch = e.changes.firstOrNull() ?: continue
                if (e.type == androidx.compose.ui.input.pointer.PointerEventType.Scroll && Plat.isDesktop) {
                    val d = e.changes.fold(0f) { a, c0 -> a + c0.scrollDelta.y + c0.scrollDelta.x }.coerceIn(-2f, 2f)
                    e.changes.forEach { it.consume() }
                    if (d != 0f) {
                        val deltaMs = (-d * 5000f).toLong()
                        Ctl.seek((Now.position.value + deltaMs).coerceIn(0L, dur))
                    }
                    continue
                }
                if (e.type == androidx.compose.ui.input.pointer.PointerEventType.Exit) {
                    hoverFrac = null
                } else if (Plat.isDesktop && size.width > 0 && !ch.pressed) {
                    hoverFrac = (ch.position.x / size.width.toFloat()).coerceIn(0f, 1f)
                }
                if (ch.pressed) {
                    val f = snap.move(ch.position.x, size.width.toFloat(), stops) { haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove) }
                    val first = dragState.value == null
                    dragState.value = f; hoverFrac = f; curScrub(f); ch.consume()
                    scope.launch { if (AnimStyle.off) fill.snapTo(f) else fill.animateTo(f, tween(SCRUB_TRAIL_MS, easing = LinearEasing)) }
                    if (first) scope.launch { dragAnim.animateTo(1f, tween(130, easing = LinearEasing)) }
                } else if (dragState.value != null) {
                    val d = dragState.value!!
                    dragState.value = null; curScrub(null); snap.release()
                    Ctl.seek((d * dur).toLong())
                    scope.launch { dragAnim.animateTo(0f, tween(150, easing = LinearEasing)) }
                }
            }
        }
    }).drawBehind {
        lineW[0] = size.width.toInt()
        val y = size.height / 2f
        val da = dragAnim.value
        val hovering = Plat.isDesktop && interactive && hoverFrac != null
        val hp = (if (hovering && da < 0.01f) 5.5f else 4f + 2f * da).dp.toPx()
        val fv = fill.value
        drawRect(p.l3, Offset(0f, y - hp / 2f), Size(size.width, hp))
        if (UiPref.showBuffer && interactive) drawRect(p.k.copy(alpha = .22f), Offset(0f, y - hp / 2f), Size(size.width * bufFrac.floatValue, hp))
        chorusTint(chorus, p.p, y, hp)
        drawRect(p.p, Offset(0f, y - hp / 2f), Size(size.width * fv, hp))
        chorusDots(chorus, p.p, y, hp)
        val thumbA = if (da > 0.005f) da else if (hovering) 0.9f else 0f
        if (thumbA > 0.005f) {
            val s = 12.dp.toPx() * (if (da > 0.005f) 0.4f + 0.6f * da else 0.85f)
            val thumbAt = dragState.value ?: fv
            drawRect(p.p.copy(alpha = thumbA), Offset(size.width * thumbAt - s / 2f, y - s / 2f), Size(s, s))
        }
    }) {
        val tipF = if (Plat.isDesktop && interactive) dragState.value ?: hoverFrac else null
        if (tipF != null && lineW[0] > 0) {
            val tipMs = (tipF * dur).toLong()
            Box(Modifier.align(Alignment.TopStart).graphicsLayer {
                translationX = (tipF * lineW[0] - size.width / 2f).coerceIn(0f, (lineW[0] - size.width).coerceAtLeast(0f))
                translationY = -size.height - 4.dp.toPx()
            }.background(p.k).padding(horizontal = 6.dp, vertical = 2.dp)) {
                T(fmt(tipMs), 10, p.tagFg, mono = true, lines = 1)
            }
        }
    }
}

/** 现在播到第几秒，一秒变一次；样式预览里停在固定的地方，不跟播放走 */
@Composable internal fun playSec(durMs: Long): Long {
    if (LocalStill.current != null) return (durMs * STILL_AT / 1000f).toLong()
    return remember { Now.position.map { it / 1000L }.distinctUntilChanged() }.collectAsState(Now.position.value / 1000L).value
}

@Composable fun TimeRow(durMs: Long, scrub: Float? = null, size: Int = 12) {
    val sec = playSec(durMs)
    val known by Now.posKnown.collectAsState()
    Row(Modifier.fillMaxWidth()) {
        T(posText(if (scrub != null) (scrub * durMs).toLong() else sec * 1000L, known || scrub != null), size, c.p, mono = true, modifier = Modifier.weight(1f))
        T(fmt(durMs), size, c.s, mono = true)
    }
}

/** 当前时间：投放设备报不出可靠进度时显示 --:--，不把推算值当成实际进度（#143） */
fun posText(ms: Long, known: Boolean): String = if (known) fmt(ms) else "--:--"

/** 封面图片按显示尺寸取合适缩略图：各图床的尺寸参数由音源插件声明（MediaHeaders.resize），宿主不写死任何平台 */
fun img(url: String?, px: Int): String? = url?.let { MediaHeaders.resize(it, px) }

internal fun coverDecodePx(px: Int): Int = when { px <= 160 -> 160; px <= 256 -> 256; px <= 512 -> 512; else -> 768 }

@Composable internal fun rememberCoverRequest(url: String, decodeSize: Dp, useThumbnail: Boolean): coil3.request.ImageRequest {
    val ctx = coil3.compose.LocalPlatformContext.current
    val density = LocalDensity.current
    val targetPx = with(density) { coverDecodePx(decodeSize.roundToPx()) }
    val thumbPx = if (useThumbnail) with(density) { coverDecodePx((if (Screen.wide) 56.dp else 40.dp).roundToPx()) } else 0
    return remember(ctx, url, targetPx, thumbPx) {
        val builder = coil3.request.ImageRequest.Builder(ctx).data(img(url, targetPx)).size(targetPx)
        // 只查底栏已加载的同一首歌的缩略图，不另发请求。
        if (thumbPx in 1 until targetPx) builder.placeholderMemoryCacheKey(img(url, thumbPx))
        builder.build()
    }
}

/** 列表底部要给定位按钮留出的空白（按钮 44 + 下边距 16 + 余量），翻到底时最后一行不被压住 */
val LOCATE_CLEARANCE = 72.dp

/** 定位到正在播放：当前曲目不在可见视口内时右下角显示定位按钮 */
@Composable fun BoxScope.LocateBtn(ls: LazyListState, target: Int, bottom: Dp = 16.dp, end: Dp = 16.dp,
    /** YT Music、Spotify 样式的队列用圆的，和那边的按钮一个样子 */
    round: Boolean = false) {
    val scope = rememberCoroutineScope()
    // 列表第一帧还没排版（可见项为空）时先不显示：以前把这一帧当成「看不到当前曲」，
    // 打开播放列表时按钮会整个冒出来一帧再淡出，看着像样式闪了一下
    val show by remember(target) { derivedStateOf {
        target >= 0 && ls.layoutInfo.visibleItemsInfo.let { v ->
            v.isNotEmpty() && (v.none { it.index == target } || v.first { it.index == target }.let { it.offset < 0 || it.offset + it.size > ls.layoutInfo.viewportEndOffset }) }
    } }
    AnimatedVisibility(show, Modifier.align(Alignment.BottomEnd).padding(end = end, bottom = bottom),
        enter = fadeIn(Motion.quick()) + scaleIn(Motion.quick(), if (MotionEffects.pageScale) .8f else 1f),
        exit = fadeOut(Motion.quick()) + scaleOut(Motion.quick(), if (MotionEffects.pageScale) .8f else 1f)) {
        Box(Modifier.size(44.dp).press(.92f, true) {
            scope.launch {
                val off = -(ls.layoutInfo.viewportEndOffset / 3)
                // 远距离跳转直接落位到目标视口，避免先跳顶再回滑把上下行拆成两股同时入场
                if (kotlin.math.abs(ls.firstVisibleItemIndex - target) > 25) ls.scrollToItem(target, off)
                else ls.animateScrollToItem(target, off)
            }
        }.then(if (round) Modifier.background(lerp(c.sheet, c.k, .16f), CircleShape)
            else Modifier.background(c.sheet).border(if (Look.flat) 0.dp else 1.dp, c.k)), contentAlignment = Alignment.Center) { NIcon(NIcons.locate, 20.dp, c.p) }
    }
}

/** 歌在页面最后一段时用这个定位：前面有几块（按钮、专辑、下载中…）不固定，从列表总数倒着数。[count] 首歌里的第 [row] 首，-1 是不在里面 */
@Composable fun BoxScope.LocateTail(ls: LazyListState, count: Int, row: Int) {
    val total by remember(ls) { derivedStateOf { ls.layoutInfo.totalItemsCount } }
    LocateBtn(ls, if (row < 0 || total < count) -1 else total - count + row)
}
