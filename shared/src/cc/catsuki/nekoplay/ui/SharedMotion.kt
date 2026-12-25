package cc.catsuki.nekoplay

import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.findRootCoordinates
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * 两阶段零开销实时缩放状态：
 * - 拖动「界面缩放」滑块或桌面开启 autoScale 拖窗期间，仅更新 GPU 缩放比例（0 重组、0 字体/图片缓存重建）；
 * - 配合 liveScaleContainer() 做约束反补偿，放大缩小始终 100% 铺满视口、无黑边不裁切；
 * - 松手或窗口停稳后同一帧原子落位到 LocalDensity 并归零 GPU 倍率，像素位置完全吻合，零跳变且恢复原生锐利渲染。
 */
object UiScalePreview {
    /** 用户正在拖动「界面缩放」滑块时的实时目标比例（如 1.15f）；null 表示未在拖动 */
    var liveUserScale by mutableStateOf<Float?>(null)
    /** 桌面开启 autoScale 拖窗期间的实时自适应倍率；null 表示已与 LocalDensity 同步 */
    var liveAutoScale by mutableStateOf<Float?>(null)
    /** 当前已提交到 LocalDensity 的用户缩放倍率 */
    var committedUserScale by mutableFloatStateOf(1f)
    /** 当前已提交到 LocalDensity 的桌面自适应倍率 */
    var committedAutoScale by mutableFloatStateOf(1f)

    /** 拖动「界面缩放」滑块期间暂时冻结宽窄屏断点切换，避免布局树中途重建打断手指拖动 */
    val freezeBreakpoint: Boolean get() = liveUserScale != null

    /** 当前生效的目标总倍率 */
    fun targetTotalScale(): Float {
        val u = liveUserScale ?: committedUserScale
        val a = liveAutoScale ?: committedAutoScale
        return (u * a).coerceIn(0.6f, 1.6f)
    }

    /** 当前已提交到 LocalDensity 的总倍率 */
    fun committedTotalScale(): Float = (committedUserScale * committedAutoScale).coerceIn(0.6f, 1.6f)

    /** 仅在 Layout / Draw 阶段读取的纯 GPU 相对缩放倍率 */
    fun gpuRatio(): Float {
        if (liveUserScale == null && liveAutoScale == null) return 1f
        val base = committedTotalScale().coerceAtLeast(0.5f)
        return (targetTotalScale() / base).coerceIn(0.55f, 1.85f)
    }

    fun clear() {
        liveUserScale = null
        liveAutoScale = null
    }
}

/**
 * 约束反补偿 + 纯 GPU 缩放容器：
 * 以 W/r × H/r 测量内容再由 GPU 放大 r 倍，确保任意缩放比例下都 100% 贴边铺满，
 * 且松手切回原生 LocalDensity 时逻辑 dp 宽度完全一致（(W/r)/(d*base) == W/(d*target)），视觉零跳变。
 */
fun Modifier.liveScaleContainer(): Modifier = this
    .layout { measurable, constraints ->
        val r = UiScalePreview.gpuRatio()
        if (abs(r - 1f) < 0.0005f) {
            val p = measurable.measure(constraints)
            layout(p.width, p.height) { p.place(0, 0) }
        } else {
            val cw = if (constraints.hasBoundedWidth) (constraints.maxWidth / r).roundToInt().coerceAtLeast(1) else constraints.maxWidth
            val ch = if (constraints.hasBoundedHeight) (constraints.maxHeight / r).roundToInt().coerceAtLeast(1) else constraints.maxHeight
            val minW = if (constraints.hasBoundedWidth) (constraints.minWidth / r).roundToInt().coerceAtMost(cw) else constraints.minWidth
            val minH = if (constraints.hasBoundedHeight) (constraints.minHeight / r).roundToInt().coerceAtMost(ch) else constraints.minHeight
            val p = measurable.measure(constraints.copy(minWidth = minW, maxWidth = cw, minHeight = minH, maxHeight = ch))
            val outW = if (constraints.hasBoundedWidth) constraints.maxWidth else (p.width * r).roundToInt()
            val outH = if (constraints.hasBoundedHeight) constraints.maxHeight else (p.height * r).roundToInt()
            layout(outW, outH) { p.place(0, 0) }
        }
    }
    .graphicsLayer {
        val r = UiScalePreview.gpuRatio()
        if (abs(r - 1f) >= 0.0005f) {
            transformOrigin = TransformOrigin(0f, 0f)
            scaleX = r
            scaleY = r
        }
    }

// ======================= 共享元素平滑直飞引擎（相同内容切换直接移动过去） =======================

/**
 * 轻量跨页共享元素飞行控制器（严格意图驱动，杜绝切歌/滚动误触）：
 * - 仅在点击进入目标页/播放页显式调用 capture(...) 后，才允许对应 isTarget=true 锚点消费触发直飞；
 * - 切歌、滚动列表、背景页更新等未武装场景绝不产生任何误飞或重影；
 * - 支持按 tag 精准锁定被点击的源卡片/播放条，以及按 priority 精准回飞至前台播控栏。
 */
object SharedHero {
    private var nextToken = 1
    private var nextSeq = 1
    private val anchors = LinkedHashMap<Int, HeroAnchorEntry>()
    private var pendingOpen: PendingHero? = null
    internal var flight by mutableStateOf<HeroFlight?>(null)
    internal var hostOrigin by mutableStateOf(Offset.Zero)

    internal fun allocToken(): Int = nextToken++

    internal fun register(entry: HeroAnchorEntry) {
        anchors[entry.token] = entry
    }

    internal fun unregister(token: Int) {
        anchors.remove(token)
        if (flight?.destToken == token) flight = null
    }

    /** 供测试或重置状态清理使用 */
    internal fun resetForTest() {
        anchors.clear()
        pendingOpen = null
        flight = null
    }

    /** 是否刚武装了同前缀的打开直飞，或正在执行同前缀直飞 */
    fun hasPendingOrFlight(prefix: String): Boolean {
        val p = pendingOpen
        if (p != null && p.key.startsWith(prefix) && System.currentTimeMillis() - p.atMs <= 450L) return true
        return flight?.key?.startsWith(prefix) == true
    }

    // 播放页单独选择开合方式，不影响专辑、歌单等页面的共享封面。
    private fun enabled(key: String): Boolean {
        if (key.isEmpty() || AnimStyle.off) return false
        if (key.startsWith("now:")) {
            if (MotionEffects.coverTransition != CoverTransition.ZOOM) return false
            if (PlayerSheet.on) return true
        }
        // 容器动效已接管开合时，避免再叠一层飞行封面。
        return !MotionEffects.originExpand && !MotionEffects.geomContainer
    }

    /** 当前是否满足回飞条件（存在同 key 的目标与源锚点且位置不同） */
    fun canFlyBack(key: String): Boolean {
        if (!enabled(key)) return false
        val src = anchors.values.lastOrNull { it.key == key && it.isTarget } ?: return false
        val fromRect = src.getRect()?.takeIf { it.width > 4f && it.height > 4f } ?: return false
        return landings(key).any { isDistinct(fromRect, it.second) }
    }

    /** 能当回飞终点的锚点：所在页面没在退场、没被别的页面盖住，而且看得见 */
    private fun landings(key: String): List<Pair<HeroAnchorEntry, Rect>> =
        anchors.values.filter { it.key == key && !it.isTarget && !it.leaving() }.mapNotNull { entry ->
            entry.getRect()?.takeIf { it.width > 4f && it.height > 4f && (entry.unclipped || (it.right > 0f && it.bottom > 0f)) }?.let { entry to it }
        }

    /** 点击源条目或播放条打开目标前武装直飞；传 tag 可在同屏存在多个同 key 封面时精准定位被点击项 */
    fun capture(key: String, url: String? = null, title: String = "", border: Boolean = true, tag: String = "") {
        if (!enabled(key)) return
        val candidates = anchors.values.filter { it.key == key && !it.isTarget }
        val src = (if (tag.isNotEmpty()) candidates.lastOrNull { it.tag == tag } else null) ?: candidates.lastOrNull() ?: return
        val rect = src.getRect()?.takeIf { it.width > 4f && it.height > 4f } ?: return
        pendingOpen = PendingHero(key, url ?: src.url, title.ifEmpty { src.title }, border, rect, System.currentTimeMillis(), src.token, src.corners(rect))
    }

    /** 仅当目标锚点（isTarget=true）首次落位且命中刚武装的同 key 打开意图时启动直飞 */
    internal fun onAnchorFirstPlaced(token: Int, key: String, url: String?, title: String, border: Boolean, isTarget: Boolean, destRect: Rect, coverStyle: HeroCoverStyle = HeroCoverStyle.Plain) {
        if (!isTarget || !enabled(key) || destRect.width <= 4f || destRect.height <= 4f) return
        val p = pendingOpen ?: return
        if (p.key != key) return
        if (System.currentTimeMillis() - p.atMs > 450L) {
            pendingOpen = null
            return
        }
        pendingOpen = null
        if (!isDistinct(p.from, destRect)) return
        val reverse = flight?.takeIf { it.returning && it.key == key && it.destToken == p.sourceToken && it.drawnProgress > 0f }
        flight = HeroFlight(
            nextSeq++, key, url ?: p.url, title.ifEmpty { p.title }, border, reverse?.drawnRect() ?: p.from, token, destRect,
            hideSrcToken = if (key.startsWith("now:")) p.sourceToken else -1, coverStyle = coverStyle,
            startFraction = reverse?.let { it.playerFraction(it.drawnProgress) } ?: 0f,
            fromCorners = reverse?.drawnCorners() ?: p.corners,
            toCorners = anchors[token]?.corners(destRect) ?: HeroCorners.Square,
            artwork = anchors[token]?.artwork,
            miniDisc = anchors[p.sourceToken]?.discAngle,
            playerDisc = anchors[token]?.discAngle,
            miniWidth = p.from.width,
        )
    }

    /** 收起途中再点底栏，旧播放页可能还在淡出，不会再次触发首次布局。 */
    internal fun reopenPlayer() {
        val f = flight?.takeIf { it.returning && it.key.startsWith("now:") } ?: return
        val target = anchors[f.hideSrcToken]?.takeIf { it.key == f.key } ?: return
        val rect = target.getRect() ?: return
        onAnchorFirstPlaced(target.token, f.key, target.url, target.title, target.border, target.isTarget, rect, target.coverStyle)
    }

    private fun isDistinct(a: Rect, b: Rect): Boolean {
        val dx = abs(a.left - b.left) + abs(a.top - b.top)
        val ds = abs(a.width - b.width) + abs(a.height - b.height)
        return dx > 16f || ds > 12f
    }

    /**
     * 主动从关闭中的目标锚点（如播放页大封面）回飞至前台优先级最高的源锚点（优先底栏 MiniBar/PlayerBar）。
     * 正在退场的页面上的锚点不算终点：从播放页点歌手跳走时，私人 FM 页的封面马上就没了，飞过去只会留下残影。
     * 被子页面盖住的主页也不算：设置页没有迷你条，以前会飞去底下主页「继续听」露在屏幕里的那一窄条。
     * 返回是否真的起飞。
     */
    fun flyBack(key: String, lyrics: Boolean = false): Boolean {
        if (!enabled(key)) return false
        val src = anchors.values.lastOrNull { it.key == key && it.isTarget } ?: return false
        val reverse = flight?.takeIf { !it.returning && it.key == key && it.destToken == src.token && it.drawnProgress > 0f }
        val fromRect = reverse?.drawnRect() ?: src.getRect()?.takeIf { it.width > 4f && it.height > 4f } ?: return false
        val dstList = landings(key)
        if (dstList.isEmpty()) return false
        val maxPrio = dstList.maxOf { it.first.priority }
        val (dst, toRect) = dstList.last { it.first.priority == maxPrio }
        if (!isDistinct(fromRect, toRect)) return false
        flight = HeroFlight(
            nextSeq++, key, src.url ?: dst.url, src.title.ifEmpty { dst.title },
            if (src.coverStyle == HeroCoverStyle.Plain) dst.border else src.border, fromRect, dst.token, toRect,
            hideSrcToken = src.token, coverStyle = src.coverStyle, returning = true,
            startFraction = reverse?.let { it.playerFraction(it.drawnProgress) } ?: 1f,
            fromCorners = reverse?.drawnCorners() ?: src.corners(fromRect),
            toCorners = dst.corners(toRect),
            artwork = src.artwork,
            miniDisc = dst.discAngle,
            playerDisc = src.discAngle,
            fadeFromLyrics = lyrics && (src.coverStyle == HeroCoverStyle.Immersive || src.coverStyle == HeroCoverStyle.Spotify),
        )
        return true
    }

    internal fun liveDestRect(f: HeroFlight): Rect {
        val dest = anchors[f.destToken]
        if (dest != null && dest.leaving()) {
            // 终点所在页面中途退场：留在最后的位置并淡出。
            if (f.lostAt < 0f) f.lostAt = f.drawnProgress
            return f.lastTo
        }
        val r = dest?.getRect()?.takeIf { it.width > 4f && it.height > 4f }
        if (r != null) f.lastTo = r
        return f.lastTo
    }

    internal fun finish(seq: Int) {
        if (flight?.seq == seq) flight = null
    }

    internal fun isHidden(token: Int): Boolean {
        val f = flight ?: return false
        return f.destToken == token || (f.hideSrcToken == token && f.overlayReady)
    }
}

/**
 * 页面或底栏是否正在退场，或者被别的页面盖住了。挂在 AnimatedContent / AnimatedVisibility 的内容里，
 * 让这时的锚点不再被选作回飞终点。
 */
val LocalHeroLeaving = staticCompositionLocalOf<() -> Boolean> { { false } }

/** 在 AnimatedContent / AnimatedVisibility 的内容里调用，标出这块内容的锚点何时在退场。 */
@Composable
fun HeroLeavingScope(scope: androidx.compose.animation.AnimatedVisibilityScope, content: @Composable () -> Unit) {
    val tr = scope.transition
    val parent = LocalHeroLeaving.current
    val leaving = remember(tr, parent) { { tr.targetState == androidx.compose.animation.EnterExitState.PostExit || parent() } }
    CompositionLocalProvider(LocalHeroLeaving provides leaving, content = content)
}

/** 常驻的页面和底栏没有退场动画，自己说明什么时候不在最上面（[away]）。 */
@Composable
fun HeroLeavingScope(away: () -> Boolean, content: @Composable () -> Unit) {
    val parent = LocalHeroLeaving.current
    val cur by rememberUpdatedState(away)
    val leaving = remember(parent) { { cur() || parent() } }
    CompositionLocalProvider(LocalHeroLeaving provides leaving, content = content)
}

/**
 * 标记共享内容锚点：源条目用 isTarget=false + tag，目标页/播放页大封面用 isTarget=true；未武装时零飞行、零误触。
 * unclipped=true 时按未裁剪的位置算（迷你条展开时外层会先裁掉，但封面已经在最终位置）。
 */
@Composable
fun Modifier.heroAnchor(
    key: String?,
    url: String?,
    title: String = "",
    border: Boolean = true,
    isTarget: Boolean = false,
    tag: String = "",
    priority: Int = 0,
    coverStyle: HeroCoverStyle = HeroCoverStyle.Plain,
    discAngle: State<Float>? = null,
    cornerPx: (() -> Float)? = null,
    unclipped: Boolean = false,
): Modifier {
    if (key.isNullOrEmpty() || (key.startsWith("now:") && MotionEffects.effectiveCoverTransition != CoverTransition.ZOOM)) return this
    if (LocalStill.current != null) return this // 样式预览里的封面不是飞行的起点或终点
    val token = remember { SharedHero.allocToken() }
    var coords by remember { mutableStateOf<LayoutCoordinates?>(null) }
    var firstPlaced by remember(key) { mutableStateOf(false) }
    val curUrl by rememberUpdatedState(url)
    val curTitle by rememberUpdatedState(title)

    val density = if (key.startsWith("now:")) LocalDensity.current.density else 0f
    val playerCover = isTarget && key.startsWith("now:")
    val artwork = if (playerCover) LocalPlayerArtwork.current?.takeIf { it.url == url } else null
    val leaving = LocalHeroLeaving.current
    val fullBox = playerCover || unclipped
    val aside = if (playerCover) LocalPlayerAside.current else null
    val entry = remember(token, key, url, title, border, isTarget, tag, priority, coverStyle, density, discAngle, cornerPx, artwork, leaving, fullBox, aside) {
        HeroAnchorEntry(token, key, url, title, border, isTarget, tag, priority, coverStyle, discAngle, artwork, leaving = leaving, unclipped = unclipped, corners = { rect ->
            if (!key.startsWith("now:")) HeroCorners.Square else HeroCorners.resolve(
                rect, coords?.size?.width ?: 0, density, cornerPx?.invoke() ?: coverStyle.cornerDp * density, coverStyle == HeroCoverStyle.Disc,
            )
        }) {
            coords?.takeIf { it.isAttached }?.let { lc ->
                // 下拉时窗口底部只裁掉画面，封面本身仍是完整的正方形。
                // 退场中的播放页布局挪到了窗口外，减掉挪开的距离才是看到的位置。
                if (fullBox) lc.findRootCoordinates().localBoundingBoxOf(lc, clipBounds = false).translate(-(aside?.invoke() ?: 0f), 0f)
                else lc.boundsInRoot()
            }
        }
    }
    DisposableEffect(token, key) {
        onDispose { SharedHero.unregister(token) }
    }
    SideEffect { SharedHero.register(entry) }

    return this
        .onPlaced { lc ->
            coords = lc
            if (!firstPlaced && lc.isAttached) {
                firstPlaced = true
                SharedHero.onAnchorFirstPlaced(token, key, curUrl, curTitle, border, isTarget, lc.boundsInRoot(), coverStyle)
            }
        }
        .graphicsLayer {
            if (SharedHero.isHidden(token)) alpha = 0f
        }
}

/** 共享元素飞行浮层：挂载在 Root 顶层，平时空返回零消耗；飞行中纯 GPU 位移+缩放 120fps 精准着陆 */
@Composable
fun SharedHeroHost() {
    Box(Modifier.fillMaxSize().onPlaced { if (it.isAttached) SharedHero.hostOrigin = it.positionInRoot() }) {
        val f = SharedHero.flight ?: return@Box
        SideEffect { f.overlayReady = true }
        val prog = remember(f.seq) { Animatable(0f) }
        LaunchedEffect(f.seq) {
            if (AnimStyle.off) {
                SharedHero.finish(f.seq)
            } else {
                prog.snapTo(0f)
                prog.animateTo(1f, Motion.page())
                SharedHero.finish(f.seq)
            }
        }
        val dens = LocalDensity.current
        val refPx = max(max(f.from.width, f.from.height), max(f.lastTo.width, f.lastTo.height)).coerceAtLeast(32f)
        val refDp = with(dens) { refPx.toDp() }
        val mask = if (f.coverStyle == HeroCoverStyle.Immersive) {
            val bg = CoverTint.bg ?: c.page
            val wide = Screen.wide
            val fade = remember(bg, wide) { immersiveCoverFade(bg, wide) }
            Modifier.drawWithContent {
                drawContent()
                fade.forEach { drawRect(it, alpha = f.playerFraction(prog.value)) }
            }
        } else Modifier
        val clipCorners = !f.fromCorners.square || !f.toCorners.square
        val cut = f.fromCorners.cut || f.toCorners.cut
        val skinCut = if (!cut) Modifier else Modifier.graphicsLayer {
            val t = prog.value.coerceIn(0f, 1f)
            val scale = (f.from.width + (f.lastTo.width - f.from.width) * t).coerceAtLeast(1f) / refPx
            shape = f.fromCorners.outline(f.toCorners, t, scale)
            clip = true
        }
        Box(Modifier.graphicsLayer {
            val t = prog.value.coerceIn(0f, 1.15f)
            f.drawnProgress = t
            val dst = SharedHero.liveDestRect(f)
            var a = if (f.fadeFromLyrics) (t * 2f).coerceAtMost(1f) else 1f
            if (f.lostAt >= 0f) a *= (1f - (t - f.lostAt) / 0.25f).coerceIn(0f, 1f)
            if (a < 1f) alpha = a
            val ox = SharedHero.hostOrigin.x
            val oy = SharedHero.hostOrigin.y
            val x = f.from.left + (dst.left - f.from.left) * t - ox
            val y = f.from.top + (dst.top - f.from.top) * t - oy
            val w = (f.from.width + (dst.width - f.from.width) * t).coerceAtLeast(1f)
            val h = (f.from.height + (dst.height - f.from.height) * t).coerceAtLeast(1f)
            transformOrigin = TransformOrigin(0f, 0f)
            translationX = x
            scaleX = w / refPx
            if (f.coverStyle == HeroCoverStyle.Immersive) {
                // 封面和渐隐蒙层各自抗锯齿，半像素处会漏出一行原图。按屏幕坐标同时对齐上下边缘。
                val top = (y + oy).roundToInt()
                val bottom = (y + oy + h).roundToInt()
                translationY = top - oy
                scaleY = (bottom - top).coerceAtLeast(1) / size.height.coerceAtLeast(1f)
            } else {
                translationY = y
                scaleY = h / refPx
            }
            if (clipCorners) {
                val p = t.coerceAtMost(1f)
                shape = if (cut) RoundedCornerShape(androidx.compose.ui.util.lerp(f.fromCorners.radius, f.toCorners.radius, p) / scaleX)
                    else f.fromCorners.outline(f.toCorners, p, scaleX)
                clip = true
            }
        }.then(skinCut).then(mask)) {
            if (f.miniDisc != null || f.playerDisc != null) {
                VinylFrame(refDp, f.miniDisc, f.playerDisc, { f.vinylFraction(prog.value) }) { FlyingCover(f, refDp) }
            } else FlyingCover(f, refDp)
        }
    }
}

@Composable private fun FlyingCover(f: HeroFlight, side: Dp) {
    val player = f.key.startsWith("now:")
    Cover(f.url, side, f.title, f.border, decodeSize = if (player) side else 512.dp,
        useThumbnail = player, clipByParent = player, painter = f.artwork?.painter)
}
