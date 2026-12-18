package cc.catsuki.nekoplay

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.dp

// 私人 FM 页的零件：顶部、歌名和喜欢键、进度、底部按钮、接下来、手势提示（卡片叠在 Fm.kt）

/** 顶部：PERSONAL FM 小标签 + ON AIR 指示灯 + 大标题；右边「打开播放页」 */
@Composable internal fun FmHeader(st: PlayState, cur: Track?, nav: Nav) {
    val p = c
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Bottom) {
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Tag("PERSONAL FM")
                Spacer(Modifier.width(10.dp))
                OnAir(st.fm && st.playing)
            }
            Spacer(Modifier.height(6.dp))
            T(tr("私人 FM"), Fs.HERO, w = 800, lh = 1.15f)
        }
        if (cur != null) LinkBtn("打开播放页", color = p.k) { nav.lyrics = false; nav.player = true }
    }
}

/** 播放中红点呼吸 + ON AIR；没在放时灰点 + OFF AIR */
@Composable private fun OnAir(live: Boolean) {
    val p = c
    val pulse = infiniteRepeatable<Float>(tween(900, easing = LinearEasing), RepeatMode.Reverse)
    val a = if (live && !AnimStyle.off) rememberInfiniteTransition(label = "onAir").animateFloat(1f, .25f, pulse, label = "onAirA").value else 1f
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(7.dp).graphicsLayer { alpha = a }.background(if (live) p.bad else p.s))
        Spacer(Modifier.width(6.dp))
        T(if (live) "ON AIR" else "OFF AIR", Fs.TAG, if (live) p.bad else p.s, 700, mono = true, ls = .12f)
    }
}

/** 歌名、歌手，右边一个大的喜欢键 */
@Composable internal fun FmInfo(cur: Track?, liked: Boolean, acts: FmActs, nav: Nav) {
    val p = c
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            T(cur?.title ?: tr("私人 FM"), Fs.PAGE, w = 800, lines = 1, lh = 1.2f)
            Spacer(Modifier.height(2.dp))
            T(cur?.artist ?: tr("点封面或下方播放键开始"), Fs.SUB, p.s, lines = 1, modifier = Modifier.press { if (cur != null) openArtists(nav, cur) })
        }
        Spacer(Modifier.width(12.dp))
        val heartScale by animateFloatAsState(if (liked) 1f else .9f, spring(.45f, 600f), label = "fmHeart")
        Box(Modifier.size(52.dp).graphicsLayer { alpha = if (cur == null) .3f else 1f }
            .then(if (liked) Modifier.background(p.p.copy(alpha = .14f)) else Modifier).nbf(1.dp, if (liked) p.p else p.k)
            .press(.92f, true) { acts.like() }, contentAlignment = Alignment.Center) {
            Box(Modifier.graphicsLayer { scaleX = heartScale; scaleY = heartScale }) { NIcon(if (liked) NIcons.heart else NIcons.heartLine, 24.dp, if (liked) p.p else p.k) }
        }
    }
}

@Composable internal fun FmProgress(cur: Track?) {
    val p = c
    if (cur != null) Column(Modifier.fillMaxWidth()) { ScrubBar(cur.durationMs); TimeRow(cur.durationMs) }
    else Column(Modifier.fillMaxWidth()) {
        Box(Modifier.fillMaxWidth().padding(vertical = 6.dp).height(4.dp).background(p.l2))
        Row { T("--:--", Fs.META, p.s, mono = true, modifier = Modifier.weight(1f)); T("--:--", Fs.META, p.s, mono = true) }
    }
}

/** 控制区：上一首（窄一点）/ 不喜欢 / 播放（加宽、主色）/ 下一首 */
@Composable internal fun FmDock(st: PlayState, cur: Track?, hasPrev: Boolean, acts: FmActs) {
    val p = c
    val playing = st.fm && st.playing
    Row(Modifier.fillMaxWidth().height(64.dp), horizontalArrangement = Arrangement.spacedBy(Sz.GAP)) {
        DockBtn(NIcons.prev, tr("上一首"), hasPrev, Modifier.weight(.85f), onClick = acts.prev)
        DockBtn(NIcons.trash, tr("不喜欢"), cur != null, Modifier.weight(1f), onClick = acts.trash)
        Box(Modifier.weight(1.5f).fillMaxHeight().press(.96f, true) { acts.play() }.background(p.p), contentAlignment = Alignment.Center) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                NIcon(if (playing) NIcons.pause else NIcons.play, 22.dp, Color.White)
                Spacer(Modifier.width(10.dp))
                T(tr(when { playing -> "暂停"; st.fm -> "继续播放"; else -> "开始收听" }), Fs.BODY, Color.White, 800)
            }
        }
        DockBtn(NIcons.next, tr("下一首"), cur != null, Modifier.weight(1f), onClick = acts.next)
    }
}

@Composable private fun DockBtn(icon: String, label: String, enabled: Boolean, modifier: Modifier, onClick: () -> Unit) {
    val p = c
    Column(modifier.fillMaxHeight().graphicsLayer { alpha = if (enabled) 1f else .3f }.nbf(1.dp, p.k).press(.94f, true) { if (enabled) onClick() },
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
        NIcon(icon, 20.dp, p.k)
        Spacer(Modifier.height(5.dp))
        T(label, Fs.TAG, p.s, 700, lines = 1)
    }
}

/** 宽屏右栏底部：接下来的三首，点了直接切过去 */
@Composable internal fun FmAhead(ahead: List<Track>, acts: FmActs) {
    if (ahead.isEmpty()) return
    val p = c
    NavLabel("UP NEXT")
    Spacer(Modifier.height(8.dp))
    val st by Now.state.collectAsState()
    ahead.forEachIndexed { i, t ->
        Row(Modifier.fillMaxWidth().height(52.dp).press { if (i == 0) acts.next() else Ctl.playAt(st.index + 1 + i) }, verticalAlignment = Alignment.CenterVertically) {
            T("0${i + 1}", Fs.META, p.s, 700, mono = true)
            Spacer(Modifier.width(12.dp))
            Cover(t.cover, 40.dp, t.title, decodeSize = 160.dp)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                T(t.title, Fs.SUB, p.k, 700, lines = 1)
                T(t.artist, Fs.META, p.s, lines = 1)
            }
        }
    }
}

/** 手势提示：一行等宽小字 */
@Composable internal fun FmHint(cur: Track?, mouse: Boolean) {
    if (cur == null) return
    val txt = if (mouse) tr("拖动封面：← 跳过 · → 喜欢 · ↓ 不喜欢 · 双击 喜欢") else tr("← 跳过 · ↓ 不喜欢 · 喜欢 →")
    Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) { T(txt, Fs.TAG, c.s, mono = true, ls = .04f) }
}

/** 不喜欢之后的撤销条：哪首、撤销键，底下一根细条倒数 5 秒 */
@Composable internal fun FmUndo(modifier: Modifier) {
    val t by FmTrash.pending.collectAsState()
    var last by remember { mutableStateOf<Track?>(null) }
    if (t != null) last = t
    val left = remember { Animatable(1f) }
    LaunchedEffect(t?.id) { if (t != null) { left.snapTo(1f); left.animateTo(0f, tween(FmTrash.WINDOW_MS.toInt(), easing = LinearEasing)) } }
    val p = c
    AnimatedVisibility(t != null, modifier, enter = fadeIn() + slideInVertically { it / 2 }, exit = fadeOut() + slideOutVertically { it / 2 }) {
        Column(Modifier.fillMaxWidth().background(p.k)) {
            Row(Modifier.fillMaxWidth().height(52.dp).padding(start = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                NIcon(NIcons.trash, 18.dp, p.page)
                Spacer(Modifier.width(10.dp))
                T(tr("已不喜欢") + "「${last?.title.orEmpty()}」", Fs.SUB, p.page, 700, lines = 1, modifier = Modifier.weight(1f))
                Box(Modifier.fillMaxHeight().press(.94f, true) { FmTrash.undo() }.padding(horizontal = 18.dp), contentAlignment = Alignment.Center) {
                    T(tr("撤销"), Fs.BODY, p.p, 800, ls = .04f)
                }
            }
            Box(Modifier.fillMaxWidth(left.value).height(3.dp).background(p.p))
        }
    }
}
