package cc.catsuki.nekoplay

import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import cc.catsuki.nekoplay.ui.player.sleepSheet
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged

// ======================= Spotify 样式播放页的零件（布局见 SpotifyPlayer.kt） =======================

internal const val SP_TIMER = "s|M10 2h4M12 2v2M18 6l2-2M12 9v5M20 13a8 8 0 1 1-16 0 8 8 0 1 1 16 0"
internal const val SP_SHARE = "s|M8 11l8-5M8 13l8 5M8 12a2.5 2.5 0 1 1-5 0 2.5 2.5 0 1 1 5 0M21 5a2.5 2.5 0 1 1-5 0 2.5 2.5 0 1 1 5 0M21 19a2.5 2.5 0 1 1-5 0 2.5 2.5 0 1 1 5 0"

/** 已加入「喜欢」时加号换成的对勾 */
internal const val SP_CHECK = "s2.6|M6 12.5l4 4 8-9"

/** 顶栏中间两行：上面「播放自专辑」这类来源说明，下面来源名；没记来源时写「正在播放」和专辑名 */
@Composable internal fun spSource(t: Track, st: PlayState): Pair<String, String> {
    if (st.fm || st.mode == Mode.HEARTBEAT) return tr("正在播放") to coverTitle(st)
    return sourceCaption(playerSource(st), t.album)
}

internal fun sourceCaption(s: QueueSrc?, album: String): Pair<String, String> =
    when {
        s?.kind == "album" -> tr("播放自专辑") to s.name
        s?.kind == "d" && s.sub != "daily" -> tr("播放自歌单") to s.name
        s?.kind == "artist" -> tr("播放自歌手") to s.name
        s != null -> tr("正在播放") to s.displayName()
        else -> tr("正在播放") to album
    }

/** 顶栏：收起 / 来源 / 更多 */
@Composable internal fun SpTopBar(t: Track, st: PlayState) {
    val nav = LocalNav.current
    val p = c
    val (lead, name) = spSource(t, st)
    Row(Modifier.fillMaxWidth().height(56.dp).padding(horizontal = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(44.dp).press { nav.player = false }, contentAlignment = Alignment.Center) { NIcon(NIcons.chevronDown, 22.dp) }
        Column(Modifier.weight(1f).padding(horizontal = 8.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            T(lead, 11, p.s, 500)
            if (name.isNotBlank()) T(name, 13, p.k, 700)
        }
        Box(Modifier.size(44.dp).press(haptic = true) { playerMore(nav, t) }, contentAlignment = Alignment.Center) { NIcon(NIcons.more, 22.dp) }
    }
}

/** 当前唱到第几句（和歌词页同一套算法，带歌词偏移） */
@Composable internal fun spLyricIndex(t: Track, l: List<LyricLine>): State<Int> {
    val offset = LyricOffset.of(t.id)
    return remember(l, offset) {
        combine(Now.position, Now.posKnown) { pos, known -> if (known) Lrc.indexAt(l, pos + offset) else -1 }.distinctUntilChanged()
    }.collectAsState(if (Now.posKnown.value) Lrc.indexAt(l, Now.position.value + offset) else -1)
}

internal fun spSungLines(lines: List<LyricLine>?) = lines.orEmpty().filter { it.text.isNotBlank() && spCreditOf(it.text) == null }

/** 封面下面一行：当前唱到的那句歌词，点了进全屏歌词；没歌词时留白 */
@Composable internal fun SpNowLine(t: Track) {
    val nav = LocalNav.current
    val lines by rememberLyricLines(t.id)
    Box(Modifier.fillMaxWidth().height(40.dp).padding(horizontal = 24.dp), contentAlignment = Alignment.CenterStart) {
        val l = remember(lines) { spSungLines(lines) }.ifEmpty { return@Box }
        val i by spLyricIndex(t, l)
        val text = l.getOrNull(i.coerceAtLeast(0))?.text?.takeIf { it.isNotBlank() } ?: "♪"
        Crossfade(text, animationSpec = tween(260), label = "spLine") { s ->
            Row(Modifier.press { nav.lyrics = true }, verticalAlignment = Alignment.CenterVertically) {
                T(s, 15, c.k, 700)
            }
        }
    }
}

/** 圆形加号：点了加入 / 取消「喜欢」，已喜欢时是强调色实心圆 + 对勾；长按收藏到歌单 */
@Composable internal fun SpAddBtn(t: Track, size: Dp = 28.dp) {
    val nav = LocalNav.current
    val sp = LocalSp.current
    val p = c
    val liked by Store.likedIds.collectAsState()
    val on = t.id in liked
    Box(Modifier.size(44.dp).press(.88f, true, onLong = { addToPlaylist(nav, t) }) { Store.toggleLike(t) { nav.toast = it } }, contentAlignment = Alignment.Center) {
        Box(Modifier.size(size).clip(CircleShape).then(if (on) Modifier.background(sp.accent) else Modifier.drawBehind {
            val w = 1.6.dp.toPx(); drawCircle(p.s, radius = size.toPx() / 2 - w / 2, style = androidx.compose.ui.graphics.drawscope.Stroke(w))
        }), contentAlignment = Alignment.Center) {
            if (on) NIcon(SP_CHECK, size * .62f, if (sp.accent.lum() > .5f) Color.Black else Color.White)
            else NIcon(NIcons.plus, size * .58f, p.s2)
        }
    }
}

private fun Color.lum(): Float = .2126f * red + .7152f * green + .0722f * blue

/** 歌名、歌手（左对齐）+ 右边圆形加号 */
@Composable internal fun SpInfo(t: Track, st: PlayState) {
    val nav = LocalNav.current
    val copy = rememberCopy()
    val p = c
    Row(Modifier.fillMaxWidth().height(64.dp).padding(start = 24.dp, end = 12.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            T(t.title, 22, p.k, 700, modifier = Modifier.press(onLong = { copy(t.title, "歌名") }) { playerMore(nav, t) })
            T(playbackArtist(t.artist, st.playbackBadge), 15, p.s, modifier = Modifier.padding(top = 2.dp)
                .press(onLong = { copy(t.artist, "歌手") }) { openArtists(nav, t) })
        }
        SpAddBtn(t)
    }
}

/** 细进度条 + 两头时间；进度条填充用前景色 */
@Composable internal fun SpProgress(t: Track) {
    Column(Modifier.fillMaxWidth().height(44.dp).padding(horizontal = 24.dp), verticalArrangement = Arrangement.Center) {
        var scrub by remember { mutableStateOf<Float?>(null) }
        ScrubBar(t.durationMs) { scrub = it }
        YtmTime(t.durationMs, scrub)
    }
}

@Composable private fun SpIcon(icon: String, size: Int, color: Color, dot: Boolean = false, onClick: () -> Unit) =
    Box(Modifier.size(52.dp).press(.88f, true, onClick = onClick), contentAlignment = Alignment.Center) {
        NIcon(icon, size.dp, color)
        if (dot) Box(Modifier.align(Alignment.BottomCenter).padding(bottom = 6.dp).size(4.dp).clip(CircleShape).background(color))
    }

/**
 * 控制键：播放模式 / 上一首 / 圆形播放键 / 下一首 / 定时关闭。
 * 模式键在列表循环、随机、单曲循环之间轮换，开着随机或单曲循环时亮起并在下面点一个小点；心动模式时显示心动图标；私人 FM 时上一首换成「不再推荐」。
 */
@Composable internal fun SpControls(st: PlayState) {
    val nav = LocalNav.current
    val sp = LocalSp.current
    val p = c
    Row(Modifier.fillMaxWidth().height(84.dp).padding(horizontal = 14.dp), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
        val m = st.mode
        val modeIcon = when (m) { Mode.SHUFFLE -> NIcons.modeShuffle; Mode.LOOP_ONE -> NIcons.modeOne; Mode.HEARTBEAT -> NIcons.modeHeart; else -> NIcons.modeShuffle }
        val lit = m != Mode.LOOP_ALL
        SpIcon(modeIcon, 24, if (lit) sp.accent else p.s, dot = lit) {
            val n = when (m) { Mode.LOOP_ALL -> Mode.SHUFFLE; Mode.SHUFFLE -> Mode.LOOP_ONE; else -> Mode.LOOP_ALL }
            Ctl.setMode(n); nav.toast = tr(n.label())
        }
        if (st.fm) SpIcon(NIcons.trash, 26, p.k) { Ctl.fmTrash(); nav.toast = tr("不再推荐这首") }
        else Box(Modifier.size(52.dp).holdScrub(-1, haptic = true, scale = .88f) { Ctl.prev() }, contentAlignment = Alignment.Center) {
            NIcon(NIcons.prevFill, 30.dp, if (ScrubController.dir < 0) p.s else p.k)
        }
        Box(Modifier.size(68.dp).press(.92f, true) { Ctl.toggle() }.clip(CircleShape).background(p.k), contentAlignment = Alignment.Center) {
            val wait = st.loading && st.want && !st.playing
            Box(Modifier.graphicsLayer { alpha = if (wait) .35f else 1f }) { NIcon(if (st.playing) NIcons.pauseFill else NIcons.play, 30.dp, spOnK(sp)) }
        }
        Box(Modifier.size(52.dp).holdScrub(1, haptic = true, scale = .88f) { Ctl.next() }, contentAlignment = Alignment.Center) {
            NIcon(NIcons.nextFill, 30.dp, if (ScrubController.dir > 0) p.s else p.k)
        }
        val sl = Features.on("sleep") && Sleep.active
        if (Features.on("sleep")) SpIcon(SP_TIMER, 24, if (sl) sp.accent else p.k, dot = sl) { sleepSheet(nav) }
        else Spacer(Modifier.size(44.dp))
    }
}

/** 最下面一行：左边播放设备，右边分享、播放队列；长按分享打开评论 */
@Composable internal fun SpActions(t: Track) {
    val nav = LocalNav.current
    val p = c
    Row(Modifier.fillMaxWidth().height(52.dp).padding(horizontal = 14.dp), verticalAlignment = Alignment.CenterVertically) {
        val active by Remote.active.collectAsState()
        Box(Modifier.size(44.dp).press(.9f, true) { deviceSheet(nav) }, contentAlignment = Alignment.Center) {
            NIcon(DEVICE_ICON, 22.dp, if (active != null || AudioOut.route.airplay) LocalSp.current.accent else p.k)
        }
        Spacer(Modifier.weight(1f))
        Box(Modifier.size(44.dp).press(.9f, true, onLong = { nav.comments = t }) { SpPanel.share = true }, contentAlignment = Alignment.Center) { NIcon(SP_SHARE, 21.dp, p.k) }
        Box(Modifier.size(44.dp).press(.9f, true) { SpPanel.queue = true }, contentAlignment = Alignment.Center) { NIcon(NIcons.queue, 22.dp, p.s2) }
    }
}

/** 一条细进度线（迷你播放条底下），只有它自己跟着进度重画 */
@Composable internal fun SpThinBar(durMs: Long, modifier: Modifier = Modifier) {
    val p = c
    val pos by Now.position.collectAsState()
    Box(modifier.fillMaxWidth().height(2.dp).drawBehind {
        val f = if (durMs > 0) (pos.toFloat() / durMs).coerceIn(0f, 1f) else 0f
        drawRect(p.l2); drawRect(p.k, size = Size(size.width * f, size.height))
    })
}

/** 往下滚过控制键后顶上的迷你播放条：小封面、歌名歌手、加号、播放 / 暂停，底下一条细进度线；点空白处回到第一屏 */
@Composable internal fun SpMiniBar(t: Track, st: PlayState, top: Dp, onTap: () -> Unit) {
    val p = c
    Column(Modifier.fillMaxWidth().background(p.page)) {
        Spacer(Modifier.height(top))
        Row(Modifier.fillMaxWidth().height(60.dp).press { onTap() }.padding(start = 16.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(40.dp).clip(RoundedCornerShape(4.dp))) { Cover(t.cover, 40.dp, t.title, border = false) }
            Column(Modifier.weight(1f).padding(horizontal = 12.dp)) { T(t.title, 14, p.k, 700); T(playbackArtist(t.artist, st.playbackBadge), 12, p.s) }
            SpAddBtn(t, 24.dp)
            Box(Modifier.size(44.dp).press(.9f, true) { Ctl.toggle() }, contentAlignment = Alignment.Center) {
                NIcon(if (st.playing) NIcons.pauseFill else NIcons.play, 24.dp, p.k)
            }
        }
        SpThinBar(t.durationMs)
    }
}
