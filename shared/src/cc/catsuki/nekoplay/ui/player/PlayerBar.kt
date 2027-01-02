package cc.catsuki.nekoplay

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map

/**
 * PC 宽屏布局（窗口 ≥ 900dp）：
 * ┌──────────┬──────────────────────────┬─────────────┐
 * │ 侧边栏    │ 内容区（主页 / 曲库 / 子页面） │ 歌词 / 队列  │
 * ├──────────┴──────────────────────────┴─────────────┤
 * │ 底部播放条：封面 · 歌名 | 控制 + 进度 | 喜欢 评论 歌词 队列 音量 │
 * └────────────────────────────────────────────────────┘
 * 页面组件和手机版是同一套，只是摆放方式不同。
 */
internal fun playbackArtist(artist: String, badge: String?) = if (badge == null) artist else "$badge · $artist"

internal data class PlayerBarWidths(val leftDp: Float, val midPadDp: Float, val rightMaxDp: Float)

/** 按宽屏底栏宽度分配左/中/右空间：平时左右对称，连上外部设备显示名字时右区可适度放宽、设备名优先截断，音量条始终完整可见（#156） */
internal fun playerBarWidths(barWidthDp: Float, padDp: Float = 14f): PlayerBarWidths {
    val left = (barWidthDp * 0.25f).coerceIn(210f, 300f)
    val midPad = if (barWidthDp < 1040f) 12f else 24f
    val usable = (barWidthDp - padDp * 2).coerceAtLeast(0f)
    val rightMax = (usable - left - 280f).coerceIn(300f, 440f)
    return PlayerBarWidths(left, midPad, rightMax)
}

/** 触屏宽屏（iPad、安卓平板）的底栏高度和进度条的触摸高度 */
private val TOUCH_BAR = 96.dp
internal val TOUCH_SCRUB = 44.dp

/** 触屏上屏幕底边要让给系统的那一段：iPad 的横条、安卓的手势条或导航键。电脑上没有 */
@Composable private fun barInset(): Dp =
    if (Plat.isDesktop) 0.dp else with(LocalDensity.current) { WindowInsets.navigationBars.getBottom(this).toDp() }

/**
 * 电脑上进度条在按钮下面。触屏上挪到按钮上面、触摸高度加大，整条让开 [inset]：
 * 以前进度条贴着屏幕底边，拖的时候容易滑进系统手势区，变成切换应用（#361）。
 */
@Composable internal fun PlayerBar(inset: Dp = barInset()) {
    val nav = LocalNav.current
    val p = c
    val st by Now.state.collectAsState()
    val liked by Store.likedIds.collectAsState()
    val t = st.current
    val sk = SkinStore.active()
    val sh = sk?.shell
    val floating = sh?.miniBarPos == "floatBottom"
    val touch = !Plat.isDesktop
    val barMod = if (sk != null && sh != null) {
        val m = sh.miniBarMarginDp
        val h = if (touch) TOUCH_BAR else 84.dp
        Modifier.fillMaxWidth()
            .then(if (floating) Modifier.padding(bottom = inset) else Modifier)
            .then(if (floating && m > 0f) Modifier.padding(horizontal = m.dp, vertical = (m * 0.6f).dp) else Modifier)
            .height(if (floating) h else h + inset)
            .skinNode("bar.mini")
            .skinSurface(sh.miniBarSurface, sh.miniBarBorder, sh.miniBarShape, p, fallbackBg = barBg())
    } else {
        Modifier.fillMaxWidth().height((if (touch) TOUCH_BAR else room.bar) + inset).background(barBg()).drawBehind {
            if (!Look.flat) drawRect(p.k, Offset.Zero, Size(size.width, 3.dp.toPx()))
        }
    }
    BoxWithConstraints(barMod) {
    val w = playerBarWidths(maxWidth.value, room.barPad.value)
    // 底色铺到屏幕底边，按钮和进度条都在系统手势区上面
    Row(Modifier.fillMaxSize().padding(top = 3.dp, start = room.barPad, end = room.barPad, bottom = if (floating) 0.dp else inset), verticalAlignment = Alignment.CenterVertically) {
        // 左：封面 + 歌名（切歌时丝滑上下滑入淡入淡出）
        AnimatedContent(t, Modifier.width(w.leftDp.dp), contentKey = { it?.id ?: "" }, transitionSpec = {
            val ms = Motion.standardMs
            val ease = AnimStyle.activeEasing
            (androidx.compose.animation.slideInVertically(tween(ms, easing = ease)) { it / 3 } + fadeIn(tween(ms, easing = ease))) togetherWith
                (androidx.compose.animation.slideOutVertically(tween((ms * .7f).toInt(), easing = ease)) { -it / 3 } + fadeOut(tween((ms * .6f).toInt())))
        }, label = "barTrack") { cur ->
            Row(Modifier.fillMaxWidth().press(onLong = cur?.let { x -> { playerMore(nav, x) } }) {
                if (cur != null) { SharedHero.capture("now:${cur.id}", cur.cover, cur.title, tag = "bar"); nav.lyrics = false; nav.player = true }
            }, verticalAlignment = Alignment.CenterVertically) {
                Cover(cur?.cover, 56.dp, cur?.title ?: "", modifier = Modifier.heroAnchor(cur?.let { "now:${it.id}" }, cur?.cover, cur?.title ?: "", tag = "bar", priority = 2))
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    T(cur?.title ?: tr("还没有曲目"), 15, w = 800, lh = 1.3f)
                    T(cur?.artist ?: tr("选一首歌开始播放"), 12, p.s, lh = 1.3f, modifier = Modifier.press { if (cur != null) openArtists(nav, cur) })
                    if (cur?.id == t?.id) st.playbackBadge?.let { T(it, 10, p.p, lines = 1) }
                }
            }
        }
        // 中：控制 + 进度
        Column(Modifier.weight(1f).padding(horizontal = w.midPadDp.dp).padding(bottom = if (touch) 6.dp else 0.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            if (touch) BarProgress(t, TOUCH_SCRUB)
            Row(verticalAlignment = Alignment.CenterVertically) {
                ScrubRateTag(-1)
                val modeSb = rememberSkinButton("btn.mode", "transport", defaultBg = Color.Transparent, defaultFg = p.s)
                TipBox(st.mode.label()) {
                    Box(Modifier.size(36.dp).press(haptic = true) { Ctl.cycleMode(); nav.toast = Now.state.value.mode.label() }.then(modeSb.modifier),
                        contentAlignment = Alignment.Center) {
                        NIcon(modeSb.iconSpec ?: st.mode.icon(),
                            modeSb.iconSizeDp?.dp ?: 18.dp, modeSb.fg)
                    }
                }
                Spacer(Modifier.width(14.dp))
                val prevSb = rememberSkinButton("btn.prev", "transport", defaultBg = Color.Transparent, defaultFg = if (ScrubController.dir < 0) p.p else p.k)
                TipBox(if (st.fm) "不喜欢" else "上一首 (Ctrl+←)") {
                    Box(Modifier.size(36.dp).holdScrub(-1, enabled = !st.fm && t != null, haptic = true) { if (st.fm) FmTrash.trashCurrent() else Ctl.prev() }.then(prevSb.modifier),
                        contentAlignment = Alignment.Center) { NIcon(prevSb.iconSpec ?: if (st.fm) NIcons.trash else NIcons.prev, prevSb.iconSizeDp?.dp ?: 18.dp, prevSb.fg) }
                }
                Spacer(Modifier.width(14.dp))
                val playSb = rememberSkinButton("btn.play", "primary", active = st.playing, defaultBg = p.p, defaultFg = Color.White)
                val hasSkin = SkinStore.active() != null
                TipBox(if (st.playing) "暂停 (空格)" else "播放 (空格)") {
                    Box(Modifier.size(40.dp).press(.94f, true) { Ctl.toggle() }.then(if (hasSkin) playSb.modifier else Modifier.background(p.p)), contentAlignment = Alignment.Center) {
                        AnimatedContent(st.playing, transitionSpec = {
                            (fadeIn(Motion.quick()) + scaleIn(Motion.standard(), initialScale = if (MotionEffects.pageScale) .75f else 1f)) togetherWith
                                (fadeOut(Motion.quick()) + scaleOut(Motion.quick(), targetScale = if (MotionEffects.pageScale) .75f else 1f))
                        }, label = "playIcon") { playing ->
                            NIcon(playSb.iconSpec ?: if (playing) NIcons.pause else NIcons.play, playSb.iconSizeDp?.dp ?: 18.dp, playSb.fg)
                        }
                    }
                }
                Spacer(Modifier.width(14.dp))
                val nextSb = rememberSkinButton("btn.next", "transport", defaultBg = Color.Transparent, defaultFg = if (ScrubController.dir > 0) p.p else p.k)
                TipBox("下一首 (Ctrl+→)") {
                    Box(Modifier.size(36.dp).holdScrub(1, enabled = t != null, haptic = true) { Ctl.next() }.then(nextSb.modifier),
                        contentAlignment = Alignment.Center) { NIcon(nextSb.iconSpec ?: NIcons.next, nextSb.iconSizeDp?.dp ?: 18.dp, nextSb.fg) }
                }
                Spacer(Modifier.width(14.dp))
                val moreSb = rememberSkinButton("btn.more", "transport", defaultBg = Color.Transparent, defaultFg = p.s)
                TipBox("更多操作") {
                    Box(Modifier.size(36.dp).press { if (t != null) playerMore(nav, t) }.then(moreSb.modifier), contentAlignment = Alignment.Center) { NIcon(moreSb.iconSpec ?: NIcons.more,
                        moreSb.iconSizeDp?.dp ?: 18.dp, moreSb.fg) }
                }
                ScrubRateTag(1)
            }
            if (!touch) BarProgress(t, 18.dp)
        }
        // 右：喜欢 · 评论 · 歌词 · 队列 · 设备 · 音量（设备名按剩余空间截断，不挤掉音量滑条）
        Row(Modifier.widthIn(min = w.leftDp.dp, max = w.rightMaxDp.dp), horizontalArrangement = Arrangement.End, verticalAlignment = Alignment.CenterVertically) {
            val on = t != null && t.id in liked
            TipBox(if (on) "取消喜欢 (Ctrl+L)" else "喜欢 (Ctrl+L)") {
                BarBtn(if (on) NIcons.heart else NIcons.heartLine, on, haptic = true) {
                    if (t != null) {
                        Store.toggleLike(t) { nav.toast = it }
                        nav.toast = if (on) "已取消喜欢" else "已喜欢"
                    }
                }
            }
            TipBox("评论") { BarBtn(NIcons.comment, nav.comments != null) { if (t != null) nav.comments = if (nav.comments != null) null else t } }
            if (Features.on("desk")) { val toggle = rememberDeskToggle(nav); TipBox("桌面歌词") { BarText("桌", DeskLyric.on) { toggle(!DeskLyric.on) } } }
            TipBox("歌词栏 (Ctrl+D)") { BarText("词", nav.side == 1 && nav.comments == null) { nav.flipSide(1) } }
            TipBox("播放队列 (Ctrl+Q)") { BarBtn(NIcons.queue, nav.side == 2 && nav.comments == null) { nav.flipSide(2) } }
            DeviceBtn(36.dp, label = true, modifier = Modifier.weight(1f, fill = false))
            Spacer(Modifier.width(8.dp))
            VolumeBar()
        }
    }
    }
}

/** 已播时间 · 进度条 · 总时长；[hit] 是进度条的触摸高度 */
@Composable private fun BarProgress(t: Track?, hit: Dp) =
    Row(Modifier.widthIn(max = 620.dp).fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        PosText(c.p, Modifier.width(44.dp))
        Box(Modifier.weight(1f)) { ScrubBar(t?.durationMs ?: 0, hit, interactive = t != null) }
        T(fmt(t?.durationMs ?: 0), 11, c.s, mono = true, modifier = Modifier.width(44.dp).padding(start = 8.dp))
    }

/** 独立作用域 + 按秒去重：避免进度条每 50ms/250ms 触发整个底部播放条重组 */
@Composable private fun PosText(color: Color, modifier: Modifier = Modifier) {
    val sec by remember { Now.position.map { it / 1000L }.distinctUntilChanged() }.collectAsState(Now.position.value / 1000L)
    val known by Now.posKnown.collectAsState()
    T(posText(sec * 1000L, known), 11, color, mono = true, modifier = modifier)
}

/** [haptic]：切换状态（喜欢）震一下，打开面板不震 */
@Composable private fun BarBtn(icon: String, on: Boolean, haptic: Boolean = false, onClick: () -> Unit) =
    Box(Modifier.size(38.dp).press(haptic = haptic, onClick = onClick), contentAlignment = Alignment.Center) { NIcon(icon, 18.dp, if (on) c.p else c.k) }

@Composable private fun BarText(s: String, on: Boolean, onClick: () -> Unit) =
    Box(Modifier.size(38.dp).press(haptic = true, onClick = onClick), contentAlignment = Alignment.Center) {
        Box(Modifier.size(22.dp).background(if (on) c.p else Color.Transparent).nbf(1.dp, c.k), contentAlignment = Alignment.Center) { T(s, 12, if (on) Color.White else c.k, 700) }
    }

/** 全局音量（音量条和快捷键共用） */
object Vol {
    var v by mutableFloatStateOf(1f)
    private var preMute = 1f
    /** 音量均衡的增益不在这里乘：播放器在自己的处理链里加（满音量时也能提升） */
    fun effective(): Float = v
    fun reapply() { runCatching { Plat.impl.audio.volume = effective() } }
    fun load() {
        v = Plat.prefs("ui").getFloat("vol", 1f).takeUnless { it.isNaN() }?.coerceIn(0f, 1f) ?: 1f
        if (v > 0f) preMute = v
        reapply()
    }
    /** NaN（比如拖动时宽度还是 0）不改音量，也不存进配置 */
    fun set(x: Float, save: Boolean = true) {
        if (x.isNaN()) return
        v = x.coerceIn(0f, 1f)
        if (v > 0f) preMute = v
        Plat.impl.audio.volume = effective()
        if (save) Plat.prefs("ui").edit().putFloat("vol", v).apply()
    }
    /** 静音 / 恢复静音前的音量 */
    fun toggleMute() {
        if (v > 0.001f) { preMute = v; set(0f) }
        else set(if (preMute > 0.001f) preMute else 0.5f)
    }
}

/**
 * 长按快进 / 快退的倍速提示：挂在按钮行两端的零宽锚点上向外溢出，不占按钮行的宽度。
 * 以前提示插在按钮中间，一出现整行重新居中，按住的按钮被挤到鼠标外面，长按随即被当成取消（插件仓库 #1）。
 */
@Composable private fun ScrubRateTag(dir: Int) {
    val back = dir < 0
    Box(Modifier.width(0.dp), contentAlignment = if (back) Alignment.CenterEnd else Alignment.CenterStart) {
        if (ScrubController.dir == dir) {
            T((if (back) "<< " else ">> ") + "%.1f×".format(ScrubController.rate), 11, c.p, 700, mono = true,
                modifier = Modifier.wrapContentWidth(if (back) Alignment.End else Alignment.Start, unbounded = true).padding(horizontal = 10.dp))
        }
    }
}
