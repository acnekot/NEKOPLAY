package cc.catsuki.nekoplay

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterExitState
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

// ======================= 宽屏播放页（PC / 平板横屏） =======================
// 左边是封面、歌名和控制键，右边是手机上要切过去才看得到的歌词、评论、队列。
// 五种样式和手机是同一个设置、同一套零件：经典和唱片在这个文件，封面沉浸 / YT Music / Spotify 在 WideStyles.kt。

@Composable internal fun WidePlayerBody(t: Track, st: PlayState, showTr: Boolean, style: Int = PlayerLayout.style, toggleTr: () -> Unit) {
    val x = BtnCtx(t, st, showTr, toggleTr)
    when (style) {
        1 -> WideCoverBody(t, st, x)
        3 -> WideYtmBody(t, st, x)
        4 -> WideSpBody(t, st, x)
        else -> WideClassicBody(t, st, x, disc = style == 2)
    }
}

/** 右边现在是不是歌词，歌词页自动隐藏控件按这个计时。经典和唱片的队列另起一栏，歌词一直在；Spotify 平时放的是卡片，展开歌词才算 */
internal fun Nav.wideLyrics(): Boolean = when {
    !PlayerLayout.tinted -> true
    side == 2 -> false
    else -> !PlayerLayout.spotify || lyrics
}

/** 队列那一块：标题 + 右上角关闭 + 列表 */
@Composable internal fun WideQueue(st: PlayState, entering: Boolean) {
    val nav = LocalNav.current
    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().height(48.dp).padding(start = 18.dp, end = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            NavLabel("QUEUE", c.k, Modifier.weight(1f))
            CloseBtn { nav.side = 0 }
        }
        Box(Modifier.weight(1f)) { QueueList(st, entering) }
    }
}

/** 经典和唱片：版面一样，唱片把封面换成转动的黑胶，模式和队列固定在播放键两边 */
@Composable private fun WideClassicBody(t: Track, st: PlayState, bx: BtnCtx, disc: Boolean) {
    val copy = rememberCopy()
    val nav = LocalNav.current
    val p = c
    val discAngle = if (disc) rememberDiscAngle(st.playing) else null
    // 封面仍作为歌词定位基准，裁剪边界可独立向上扩展。
    var coverY by remember { mutableFloatStateOf(-1f) }
    var rightY by remember { mutableFloatStateOf(0f) }
    val dens = LocalDensity.current
    // 仅在队列栏开关时跑弹簧插值；拖窗缩放时 queueAnim 恒定在 0 或 1，封面与左栏 1:1 实时贴合零追尾滞后
    val queueOpen = nav.side == 2
    val queueAnim = animateFloatAsState(if (queueOpen) 1f else 0f, if (AnimStyle.off) snap() else spring(1f, Anim.stiff(Spring.StiffnessMediumLow)), label = "qOpen")
    BoxWithConstraints(Modifier.fillMaxSize()) {
    val bodyW = maxWidth; val bodyH = maxHeight
    val sideKeys = PlayerLayout.keys(true, "side").let { if (disc) it.discOps() else it }
    val infoKeys = PlayerLayout.keys(true, "info").let { if (disc) it.discOps() else it }
    val sideW0 = if (sideKeys.isEmpty()) 0.dp else 52.dp
    val chrome = 44.dp + 56.dp + sideW0 + 16.dp
    // 电脑上的音量：控制条下面有按钮就和它们一排，没有就在播放键下面单独占一行
    val bottom = PlayerLayout.keys(true, "bottom")
    val volRow = Plat.isDesktop && (if (disc) bottom.discOps() else bottom).isEmpty()
    // 封面以外要 290dp 高（带音量那一行再加 36dp）。封面最小 200dp，大屏手机横屏连这也放不下时再往小缩，不把播放键挤出屏幕
    val coverRoom = bodyH - 290.dp - if (volRow) 36.dp else 0.dp
    val coverMin = coverRoom.coerceIn(96.dp, 200.dp)
    val hLimit = minOf(minOf(bodyH - 290.dp, 560.dp) * (UiPref.coverPct / 100f), coverRoom)
    val coverClosed = minOf(hLimit, bodyW * .5f - chrome).coerceAtLeast(coverMin)
    val coverOpened = minOf(hLimit, (bodyW - 363.dp) * .5f - chrome).coerceAtLeast(coverMin)
    val q = queueAnim.value
    val cover = coverClosed + (coverOpened - coverClosed) * q
    // 封面那一列比封面宽 44dp；封面缩小了这一列也不跟着窄下去：歌名要留 200dp，唱片的五个键要 300dp 才排得开
    fun colOf(cover: Dp) = maxOf(cover + 44.dp, if (disc) 308.dp else 244.dp)
    val leftW = colOf(cover) + chrome + 12.dp
    val rightRoom = bodyW - (if (queueOpen) 363.dp else 0.dp) - colOf(if (queueOpen) coverOpened else coverClosed) - chrome - 12.dp
    val rightTarget = rightRoom.coerceAtLeast(160.dp)
    Row(Modifier.fillMaxSize()) {
        Box(Modifier.width(leftW).fillMaxHeight().clipToBounds(), contentAlignment = Alignment.CenterStart) {
            Row(Modifier.padding(start = 56.dp, top = 12.dp, bottom = 12.dp), verticalAlignment = Alignment.Bottom) {
            Column(Modifier.width(colOf(cover)), horizontalAlignment = Alignment.CenterHorizontally) {
                Box(Modifier.skinNode("player.cover")
                    .onPlaced { val ny = it.positionInRoot().y; if (kotlin.math.abs(ny - coverY) > 1f) coverY = ny }
                    .heroAnchor("now:${t.id}", t.cover, t.title, isTarget = true, coverStyle = if (disc) HeroCoverStyle.Disc else HeroCoverStyle.Plain, discAngle = discAngle)) {
                    if (discAngle != null) DiscCover(t, cover, discAngle)
                    else CoverRevealSwitch(t.cover, cover, t.title, decodeSize = 560.dp, revealKey = t.id)
                    if (!disc) MotionCover(t.id)
                }
                Spacer(Modifier.height(22.dp))
                Row(Modifier.width(maxOf(cover, 200.dp)).skinNode("player.title"), verticalAlignment = Alignment.Top) {
                    Column(Modifier.weight(1f)) {
                        T(t.title, Fs.PAGE, w = 800, lh = 1.25f, lines = 2, modifier = Modifier.press(onLong = { copy(t.title, "歌名") }) { playerMore(nav, t) })
                        T(playbackArtist(t.artist, st.playbackBadge), 15, p.s, lh = 1.3f, lines = 2,
                            modifier = Modifier.press(onLong = { copy(t.artist, "歌手") }) { openArtists(nav, t) })
                        val ainfo by Engine.info.collectAsState()
                        T(AudioQuality.playerLine(st, ainfo, Engine.quality) + " ▾",
                            11, p.s, mono = true, ls = .06f, modifier = Modifier.padding(top = 6.dp).press { qualitySheet(nav) })
                    }
                    // 右侧一列：歌名右侧槽位（默认 喜欢 / 译 / 播放模式），和封面右边缘对齐
                    Column(Modifier.offset(x = 10.dp), horizontalAlignment = Alignment.CenterHorizontally) { BtnCol(infoKeys, bx, 0.dp) }
                }
                Spacer(Modifier.height(10.dp))
                // 歌词页自动隐藏控件：宽屏整页都是歌词，没碰就淡出进度条和播放键
                Column(Modifier.fillMaxWidth().skinNode("player.controls").lyricChromeFade(LocalLyricChrome.current), horizontalAlignment = Alignment.CenterHorizontally) {
                    if (disc) DiscControls(t, st, bx, bottom)
                    else Controls(t, st, row = if (bottom.isEmpty()) null else ({
                        Spacer(Modifier.weight(1f)); SlotRow(true, "bottom", bx); Spacer(Modifier.weight(1f))
                        VolumeLine(Modifier.weight(3f))
                    }))
                    if (volRow) VolumeLine(Modifier.padding(horizontal = Sz.PAGE).padding(top = 8.dp).widthIn(max = 200.dp))
                }
            }
            // 按钮竖栏：贴在封面区右边、和控制条底部对齐，往上排
            // 自动隐藏（电脑默认开、平板默认关）：鼠标靠近才淡入；触屏隐藏时点一下 / 划过先呼出，这一下不触发按钮（SideReveal.kt）
            if (sideKeys.isNotEmpty()) {
                val reveal = rememberSideReveal(alwaysShow = !UiPref.sideAutoHideHere)
                val show = reveal.shown
                val a = animateFloatAsState(if (show) 1f else 0f, tween(if (show) 160 else 420, delayMillis = if (show) 0 else 900), label = "side")
                // 最上面一个按钮再往上 80dp 也算靠近；窗口矮的时候这段先让出来，按钮才排得下
                val above = (bodyH - 28.dp - 48.dp * sideKeys.size).coerceIn(0.dp, 80.dp)
                Box(Modifier.width(76.dp).sideReveal(reveal)
                    .padding(start = 8.dp, top = above, bottom = 4.dp, end = 24.dp).graphicsLayer { alpha = a.value }) {
                    Column(Modifier.width(44.dp), horizontalAlignment = Alignment.CenterHorizontally) { BtnCol(sideKeys, bx, 4.dp) }
                }
            }
            }
            // 收起播放页（也可以按 Esc）
            Box(Modifier.align(Alignment.TopStart).padding(8.dp).size(44.dp).press { nav.player = false }, contentAlignment = Alignment.Center) { NIcon(NIcons.chevronDown, 20.dp, p.s) }
        }
        Box(Modifier.weight(1f).fillMaxHeight().clipToBounds().onPlaced { val ny = it.positionInRoot().y; if (kotlin.math.abs(ny - rightY) > 1f) rightY = ny }) {
            AnimatedContent(nav.comments, Modifier.fillMaxSize(), transitionSpec = {
                if (targetState != null) (slideInHorizontally(Motion.page()) { it / 3 } + fadeIn(Motion.standard())) togetherWith fadeOut(Motion.quick())
                else fadeIn(Motion.standard()) togetherWith (slideOutHorizontally(Motion.standard()) { it / 3 } + fadeOut(Motion.quick()))
            }, label = "right") { ct ->
                if (ct != null) CommentsBody(ct) { nav.comments = null }
                else {
                    val anchorTop = if (coverY < 0) 24.dp else with(dens) { (coverY - rightY).toDp() - 12.dp }.coerceAtLeast(0.dp)
                    val visibleTop = if (Plat.isDesktop) minOf(anchorTop, PluginExtV4.layoutTokenFloat("player.lyrics.topMinDp", 90f, 0f, 320f).dp) else anchorTop
                    Box(Modifier.fillMaxHeight().wrapContentWidth(Alignment.Start, unbounded = true).width(rightTarget).skinNode("player.lyrics")
                        // 小窗口里再打开队列，歌词只剩窄窄一条、每行都切断，跟着队列淡出去
                        .graphicsLayer { alpha = if (rightRoom < 160.dp) 1f - queueAnim.value else 1f }
                        .padding(top = visibleTop, end = 24.dp)) { Lyrics(t, bx.showTr, extraAbove = anchorTop - visibleTop) }
                }
            }
        }
        AnimatedVisibility(nav.side == 2, Modifier.fillMaxHeight(),
            enter = expandHorizontally(Motion.hero(), expandFrom = Alignment.Start) + fadeIn(Motion.standard()),
            exit = shrinkHorizontally(Motion.standard(), shrinkTowards = Alignment.Start) + fadeOut(Motion.quick())) {
            Box(Modifier.width(360.dp).fillMaxHeight().drawBehind {
                if (!Look.flat) drawRect(p.k, Offset.Zero, Size(3.dp.toPx(), size.height))
            }.padding(start = 3.dp)) { WideQueue(st, transition.currentState == EnterExitState.PreEnter) }
        }
    }
    SkinLayersOverlay("player", 0f..399f)
    }
}
