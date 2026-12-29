package cc.catsuki.nekoplay

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutLinearInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.pow

// ======================= 私人 FM =======================
// 背景从封面主色淡出；中间是一叠唱片卡：当前这首在最上面，后两首从右边露出一角。
// 拖最上面这张：左甩跳过、右甩喜欢（卡片弹回、冒心）、下拉不喜欢（5 秒内可撤销）；双击也是喜欢，单击打开播放页。
// 往上推不做事，留给系统手势；上一首只放在按钮上，不跟系统返回手势（从左边缘右滑）抢。
// 手机竖屏底部四个大按钮（上一首 / 不喜欢 / 播放 / 下一首），喜欢放在歌名右边，单手拇指够得着；
// 宽屏（电脑、平板横屏）左边卡片、右边信息和控制，外加「接下来」三首。

/** 松手后做什么 */
internal enum class FmSwipe { NONE, NEXT, LIKE, TRASH }

/**
 * 按拖动距离和松手速度判断手势（px）：
 * 左滑超过卡片 28% 或快速左甩 = 跳过；右滑同样的量 = 喜欢；
 * 下拉（竖向为主、超过 22% 或快速下甩）= 不喜欢；往上和其余都弹回。
 */
internal fun fmSwipeOf(dx: Float, dy: Float, vx: Float, vy: Float, card: Float): FmSwipe {
    val thrX = card * .28f; val thrY = card * .22f; val fling = card * 2.2f
    val vertical = abs(dy) > abs(dx) * 1.15f
    return when {
        vertical && dy > 0 && (dy > thrY || (vy > fling && dy > card * .06f)) -> FmSwipe.TRASH
        !vertical && dx < 0 && (-dx > thrX || (-vx > fling && -dx > card * .06f)) -> FmSwipe.NEXT
        !vertical && dx > 0 && (dx > thrX || (vx > fling && dx > card * .06f)) -> FmSwipe.LIKE
        else -> FmSwipe.NONE
    }
}

private const val NO_CARRY = 99f
/** 每往后一层缩小这么多 */
private const val FM_SHRINK = .085f

/** 最上面那张卡的位移：拖动跟手、松手飞出或弹回；歌换了再复位 */
@Stable private class FmDeck(private val scope: CoroutineScope) {
    val dx = Animatable(0f)
    val dy = Animatable(0f)
    /** 已经飞出去、等着换歌的那首（换歌前不让它弹回来闪一下） */
    var gone by mutableStateOf<String?>(null)
    var card = 1f
    val busy get() = gone != null
    /** 最上面那张卡的层级动画，走完是 0 */
    var top by mutableStateOf<State<Float>?>(null)
    /** 一张不透明的卡稳稳盖在最上面：没在拖、没在飞，换歌的层级动画走完了，封面也没飞去别处 */
    val covered get() = gone == null && dx.value == 0f && dy.value == 0f && top?.value == 0f && SharedHero.flight == null
    /**
     * 飞出去那一刻第二张卡已经被拖到的层级（拖满是 0.4）。换歌后它升成最上面那张，层级从这里接着往 0 走，
     * 不会先跳回 1 再往前；不是拖 / 按钮飞走的换歌（自动下一首）用不到，过一会儿清掉。
     */
    var carry by mutableFloatStateOf(NO_CARRY)

    fun drag(x: Float, y: Float) { scope.launch { dx.snapTo(dx.value + x); dy.snapTo(dy.value + y) } }

    fun settle() = scope.launch {
        launch { dx.animateTo(0f, spring(.72f, 420f)) }
        dy.animateTo(0f, spring(.72f, 420f))
    }

    /** 往 (ux, uy) 方向飞出去，飞完执行 action；1.5 秒内没换歌（比如没有下一首）就弹回来 */
    fun fly(id: String, ux: Float, uy: Float, action: () -> Unit) {
        if (busy) return
        gone = id
        scope.launch {
            val spec = tween<Float>(if (AnimStyle.off) 0 else 210, easing = FastOutLinearInEasing)
            val a = launch { dx.animateTo(ux * card * 1.35f, spec) }
            dy.animateTo(uy * card * 1.25f, spec); a.join()
            carry = 1f - .6f * ((abs(dx.value) + dy.value.coerceAtLeast(0f)) / card).coerceIn(0f, 1f)
            action()
            delay(1500)
            if (gone == id) { gone = null; carry = NO_CARRY; settle() }
        }
    }

    /** 换歌：往回切时新卡从左边滑进来，其余直接复位 */
    suspend fun arrived(back: Boolean) {
        gone = null
        dy.snapTo(0f)
        if (back && !AnimStyle.off) { carry = NO_CARRY; dx.snapTo(-card * 1.1f); dx.animateTo(0f, spring(.8f, 300f)) } else dx.snapTo(0f)
    }

    /** 升上来的那张走完层级动画以后清掉 [carry] */
    suspend fun settled() { delay(700); carry = NO_CARRY }
}

/**
 * 背景光晕的颜色：封面主色，深色主题压暗、浅色主题提亮。
 * 取色是异步的：新封面的颜色没算出来（或取色失败）时停在上一首的颜色上，不先闪回主题色再变过去。
 */
@Composable private fun fmGlow(cover: String?): Color {
    val p = c
    var seed by remember { mutableStateOf<Int?>(null) }
    LaunchedEffect(cover, Monet.algo) { cover?.let { Monet.fromCover(it) }?.let { seed = it } }
    val target = remember(seed, p.dark) {
        seed?.let { val (h, s) = Monet.hueSat(it); Monet.hsl(h, s.coerceIn(.22f, .7f), if (p.dark) .32f else .72f) }
    } ?: p.p
    val col by animateColorAsState(target, tween(if (AnimStyle.off) 0 else 900), label = "fmGlow")
    return col
}

@Composable fun FmPage() {
    val nav = LocalNav.current
    val p = c
    val st by Now.state.collectAsState()
    val liked by Store.likedIds.collectAsState()
    // 不自动开播，由用户点播放按钮启动；已在放 FM 时提前预取下一批，保证卡片后面总有歌
    LaunchedEffect(st.index, st.fm) { if (st.fm) Engine.fmEnsureNext() }
    val cur = if (st.fm) st.current else null
    val prev = if (st.fm) st.queue.getOrNull(st.index - 1) else null
    val ahead = if (st.fm) st.queue.drop(st.index + 1).take(3) else emptyList()
    val scope = rememberCoroutineScope()
    val deck = remember { FmDeck(scope) }
    var lastIndex by remember { mutableIntStateOf(st.index) }
    LaunchedEffect(cur?.id) { deck.arrived(st.index < lastIndex); lastIndex = st.index; deck.settled() }
    val toast: (String) -> Unit = { nav.toast = it }
    val on = cur != null && cur.id in liked
    val acts = FmActs(
        next = { if (cur != null) deck.fly(cur.id, -1f, 0f) { Ctl.next() } },
        trash = { if (cur != null) deck.fly(cur.id, 0f, 1f) { FmTrash.trash(cur) } },
        prev = { if (cur != null && prev != null) deck.fly(cur.id, 1f, 0f) { Ctl.playAt(st.index - 1) } },
        like = { if (cur != null) Store.toggleLike(cur, toast) },
        play = { if (st.fm) Ctl.toggle() else Ctl.startFm(toast) },
        open = { if (cur != null) { SharedHero.capture("now:${cur.id}", cur.cover, cur.title, tag = "fm"); nav.lyrics = false; nav.player = true } },
    )
    val glow = fmGlow(cur?.cover)
    // 电台模式（插件给了才有）：进页面读一次
    LaunchedEffect(Unit) { FmModes.refresh() }
    val modes = FmModes.list
    // 电台模式拨轮：标题旁一个把手，按住上下滑换档（见 FmDial.kt）
    val dial = rememberFmDial(modes)
    val knob: (@Composable () -> Unit)? = if (modes.isNotEmpty()) ({ FmModeKnob(modes, dial) }) else null
    // 后面几首的封面主色先算好放进缓存，切过去时背景直接开始渐变，不用等取色
    LaunchedEffect(ahead.map { it.id }) { ahead.forEach { t -> t.cover?.let { runCatching { Monet.fromCover(it) } } } }
    val peak = if (p.dark) .55f else .6f
    // 后面露出来的卡往背景色里压：用页面底色混一点光晕色，卡片退到背景里，不发灰
    val dim = lerp(p.page, glow, .3f)
    BoxWithConstraints(Modifier.fillMaxSize().onGloballyPositioned { dial.root = it.boundsInRoot().topLeft }.fmGlowBack(glow, peak, LocalSoftwareRendering.current)) {
        val wide = maxWidth >= 720.dp && maxHeight >= 420.dp
        if (wide) {
            val big = minOf(maxHeight - 120.dp, maxWidth - 500.dp, 460.dp).coerceAtLeast(200.dp)
            Row(Modifier.fillMaxSize().padding(horizontal = 36.dp, vertical = 28.dp), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.weight(1f), contentAlignment = Alignment.Center) { FmStack(st, cur, ahead, big, on, deck, acts, dim) }
                Spacer(Modifier.width(36.dp))
                Column(Modifier.width(380.dp).fillMaxHeight()) {
                    FmHeader(st, knob)
                    Spacer(Modifier.weight(1f))
                    FmInfo(cur, on, acts, nav)
                    Spacer(Modifier.height(14.dp))
                    FmProgress(cur)
                    Spacer(Modifier.height(18.dp))
                    FmDock(st, cur, prev != null, acts, on)
                    Spacer(Modifier.height(24.dp))
                    FmAhead(ahead, acts)
                    Spacer(Modifier.weight(1f))
                }
            }
        } else {
            // 顶部 + 歌名区 + 进度 + 底部按钮大约占 340dp，剩下的给卡片；右边留 34dp 给露出来的后两张
            val big = minOf(maxWidth - Sz.PAGE * 2 - 34.dp, maxHeight - 344.dp, 420.dp).coerceAtLeast(168.dp)
            Column(Modifier.fillMaxSize().padding(horizontal = Sz.PAGE), horizontalAlignment = Alignment.CenterHorizontally) {
                Spacer(Modifier.height(14.dp))
                FmHeader(st, knob)
                // 封面和歌名进度贴成一组靠上，按钮压到底部拇指区，多出的高度都留在两组中间
                Spacer(Modifier.height(20.dp))
                Spacer(Modifier.weight(.35f))
                FmStack(st, cur, ahead, big, on, deck, acts, dim)
                Spacer(Modifier.height(24.dp))
                FmInfo(cur, on, acts, nav)
                Spacer(Modifier.height(10.dp))
                FmProgress(cur)
                Spacer(Modifier.height(16.dp))
                Spacer(Modifier.weight(1f))
                FmDock(st, cur, prev != null, acts, on)
                Spacer(Modifier.height(Sz.PAGE))
            }
        }
        // 下拉不喜欢后 5 秒内的撤销条：手机浮在底部按钮上方，宽屏贴右栏底部
        if (wide) FmUndo(Modifier.align(Alignment.BottomEnd).padding(end = 36.dp, bottom = 28.dp).width(380.dp))
        else FmUndo(Modifier.align(Alignment.BottomCenter).padding(start = Sz.PAGE, end = Sz.PAGE, bottom = Sz.PAGE + 102.dp).fillMaxWidth())
        // 电台模式拨轮浮在最上面
        FmDialOverlay(modes, dial)
    }
}

internal class FmActs(val next: () -> Unit, val trash: () -> Unit, val prev: () -> Unit, val like: () -> Unit, val play: () -> Unit, val open: () -> Unit)

/**
 * 一叠卡：当前这首在最上，后两首往右错开、缩小、往背景色里压。
 * 层级 depth 是动画值，压暗、缩放、错位都跟着它走：切到下一首时后面那张一路亮起来、放大、挪到前面，
 * 不会在换到最上层的那一帧突然变亮；新补进来的最后一张淡入。
 */
@Composable private fun FmStack(st: PlayState, cur: Track?, ahead: List<Track>, big: Dp, liked: Boolean, deck: FmDeck, acts: FmActs, dim: Color) {
    val p = c
    val peek = 17.dp
    val d = LocalDensity.current
    deck.card = with(d) { big.toPx() }
    // 往下拉不喜欢时卡片会盖过歌名和进度，整叠卡画在同一列其他东西上面
    Box(Modifier.size(big + peek * 2, big).zIndex(2f), contentAlignment = Alignment.CenterStart) {
        if (cur == null) {
            // 还没开播：一张主色大卡，点一下开始
            Box(Modifier.size(big).background(p.p).nbf(1.dp, p.k).press(.98f, true) { acts.play() }, contentAlignment = Alignment.Center) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    NIcon(NIcons.radio, big * .24f, Color.White)
                    Spacer(Modifier.height(14.dp))
                    T(tr("开始收听"), Fs.HEAD, Color.White, 800)
                    Spacer(Modifier.height(4.dp))
                    T(tr("按你的口味无限连播"), Fs.META, Color.White.copy(alpha = .75f), mono = true, ls = .06f)
                }
            }
            return@Box
        }
        val cards = listOf(cur) + ahead.take(2)
        // 皮肤可能把封面裁成圆角，后面的卡会从角上露出来，那时照旧整张画
        val trim = LocalSoftwareRendering.current && SkinStore.active() == null && p.ph.alpha == 1f
        for (i in cards.indices.reversed()) {
            val t = cards[i]
            key(t.id) {
                val level = animateFloatAsState(i.toFloat(), if (AnimStyle.off) tween<Float>(0) else spring<Float>(.85f, 260f), label = "fmDepth")
                val depth by level
                if (i == 0) SideEffect { deck.top = level }
                // 第一次出现在叠里的卡淡入（换歌后从最后面补进来的那张）
                val enter = remember { Animatable(if (i == 0 || AnimStyle.off) 1f else 0f) }
                LaunchedEffect(Unit) { if (enter.value < 1f) enter.animateTo(1f, tween(360)) }
                val layer = Modifier.graphicsLayer {
                    // 最上面那张被拖开时，第二张跟着往前补一点（压暗也跟着退一点）
                    val e = fmDepthOf(depth, i, deck)
                    val sc = 1f - FM_SHRINK * e
                    scaleX = sc; scaleY = sc
                    translationX = peek.toPx() * e + size.width * (1f - sc) / 2f
                    alpha = enter.value
                }.drawWithContent {
                    val e = fmDepthOf(depth, i, deck)
                    val paint: DrawScope.() -> Unit = { this@drawWithContent.drawContent(); if (e > .001f) drawRect(dim, alpha = fmDimOf(e)) }
                    // 软件渲染时后两张只画右边露出来的那条，盖住的不画：每张大图缩放一次要好几毫秒，红点每闪一下都得重来。
                    // 上、右、下多留一像素，半像素的边不会被裁两次变淡
                    if (i > 0 && trim && deck.covered) {
                        val left = size.width - peek.toPx() * e / (1f - FM_SHRINK * e) - 2f
                        clipRect(left, -1f, size.width + 1f, size.height + 1f, block = paint)
                    } else paint()
                }
                if (i == 0) FmTopCard(t, big, liked, deck, acts, Modifier.zIndex(-depth).then(layer))
                else Box(Modifier.zIndex(-depth).then(layer)) { Cover(t.cover, big, t.title, decodeSize = 256.dp) }
            }
        }
    }
}

/** 卡片在叠里的实际层级：第二张在最上面那张被拖开时往前补位，最多补 0.6 层；升到最上面时从补到的位置接着走 */
private fun fmDepthOf(depth: Float, i: Int, deck: FmDeck): Float {
    if (i == 0) return minOf(depth, deck.carry)
    if (i != 1) return depth
    val pull = ((abs(deck.dx.value) / deck.card).coerceIn(0f, 1f) + (deck.dy.value / deck.card).coerceIn(0f, 1f)).coerceAtMost(1f)
    return (depth - .6f * pull).coerceAtLeast(0f)
}

/** 层级对应的压暗程度：第二张 40%，第三张 62%，往背景色里退 */
internal fun fmDimOf(depth: Float): Float = (1f - .6f.pow(depth.coerceAtLeast(0f))).coerceIn(0f, .7f)

/** 最上面那张：跟手拖动、按方向显示提示章，双击喜欢冒心 */
@Composable private fun FmTopCard(t: Track, big: Dp, liked: Boolean, deck: FmDeck, acts: FmActs, layer: Modifier) {
    val p = c
    val h = LocalHapticFeedback.current
    val burst = remember { Animatable(0f) }
    val scope = rememberCoroutineScope()
    val curActs by rememberUpdatedState(acts)
    val curLiked by rememberUpdatedState(liked)
    val heart = {
        h.performHapticFeedback(HapticFeedbackType.LongPress)
        scope.launch { burst.snapTo(0f); burst.animateTo(1f, tween(if (AnimStyle.off) 0 else 620)) }
    }
    // 手势挂在不动的外框上，跟手位移只画在里层，指针坐标不会跟着卡片一起跑；
    // 层级动画（从第二张升上来时的缩放、错位、压暗）挂在外框上，只在换歌那一下动
    Box(layer.size(big)
        .pointerInput(t.id) {
            val vt = VelocityTracker()
            var armed = FmSwipe.NONE
            detectDragGestures(
                onDragStart = { vt.resetTracking(); armed = FmSwipe.NONE },
                onDragCancel = { deck.settle() },
                onDragEnd = {
                    val v = vt.calculateVelocity()
                    if (!deck.busy) when (fmSwipeOf(deck.dx.value, deck.dy.value, v.x, v.y, deck.card)) {
                        FmSwipe.NEXT -> curActs.next()
                        FmSwipe.TRASH -> curActs.trash()
                        // 喜欢：卡片弹回原位接着放，冒一颗心；已经喜欢的不会被取消
                        FmSwipe.LIKE -> { if (!curLiked) curActs.like(); deck.settle(); heart() }
                        FmSwipe.NONE -> deck.settle()
                    }
                },
            ) { change, amount ->
                if (deck.busy) return@detectDragGestures
                change.consume()
                vt.addPosition(change.uptimeMillis, change.position)
                deck.drag(amount.x, amount.y)
                // 越过松手生效的位置时轻震一下
                val now = fmSwipeOf(deck.dx.value + amount.x, deck.dy.value + amount.y, 0f, 0f, deck.card)
                if (now != armed) { if (now != FmSwipe.NONE) h.performHapticFeedback(HapticFeedbackType.TextHandleMove); armed = now }
            }
        }
        .pointerInput(t.id) {
            detectTapGestures(
                onDoubleTap = { if (!curLiked) curActs.like(); heart() },
                onTap = { curActs.open() },
            )
        },
    ) { Box(Modifier.matchParentSize().graphicsLayer {
        val hidden = deck.gone == t.id && abs(deck.dx.value) < 1f && abs(deck.dy.value) < 1f
        alpha = if (hidden) 0f else 1f
        translationX = deck.dx.value; translationY = deck.dy.value
        rotationZ = deck.dx.value / deck.card * 7f
    }) {
        Cover(t.cover, big, t.title, decodeSize = 512.dp, modifier = Modifier.heroAnchor("now:${t.id}", t.cover, t.title, tag = "fm", priority = 1))
        // 拖动方向提示章
        val dx = deck.dx.value; val dy = deck.dy.value
        val vertical = abs(dy) > abs(dx) * 1.15f
        val kNext = if (!vertical) (-dx / (deck.card * .28f)).coerceIn(0f, 1f) else 0f
        val kLike = if (!vertical) (dx / (deck.card * .28f)).coerceIn(0f, 1f) else 0f
        val kTrash = if (vertical) (dy / (deck.card * .22f)).coerceIn(0f, 1f) else 0f
        if (kNext > 0f) Stamp(NIcons.next, tr("跳过"), p.k, kNext, Alignment.CenterEnd, ink = p.page)
        if (kLike > 0f) Stamp(NIcons.heart, tr("喜欢"), p.p, kLike, Alignment.CenterStart)
        if (kTrash > 0f) Stamp(NIcons.trash, tr("不喜欢"), p.bad, kTrash, Alignment.TopCenter)
        // 双击冒心
        val b = burst.value
        if (b in .001f..0.999f) Box(Modifier.matchParentSize(), contentAlignment = Alignment.Center) {
            Box(Modifier.graphicsLayer {
                val sc = if (b < .35f) .5f + b / .35f * .75f else 1.25f - (b - .35f) * .25f
                scaleX = sc; scaleY = sc; alpha = if (b < .6f) 1f else (1f - (b - .6f) / .4f)
            }) { NIcon(NIcons.heart, big * .3f, Color.White) }
        }
    } }
}

/** 拖动时卡上浮出的提示章：图标 + 字，随拖动距离变实 */
@Composable private fun BoxScope.Stamp(icon: String, label: String, bg: Color, k: Float, at: Alignment, ink: Color = Color.White) {
    Box(Modifier.matchParentSize().background(bg.copy(alpha = .22f * k)))
    Row(Modifier.align(at).padding(18.dp).graphicsLayer { alpha = k; val sc = .85f + .15f * k; scaleX = sc; scaleY = sc }
        .background(bg).padding(horizontal = 14.dp, vertical = 9.dp), verticalAlignment = Alignment.CenterVertically) {
        NIcon(icon, 18.dp, ink)
        Spacer(Modifier.width(8.dp))
        T(label, Fs.BODY, ink, 800, ls = .04f)
    }
}
