package cc.catsuki.nekoplay

import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import cc.catsuki.nekoplay.ui.player.sleepSheet
import cc.catsuki.nekoplay.ui.settings.downloadSheet
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map

// ======================= YT Music 样式播放页的零件（布局见 YtmPlayer.kt） =======================

private val YtmDim = Color.White.copy(alpha = .6f)

/** YT Music 的强调色是白色：进度条、选中态都用白 */
internal fun ytmPal(p: Pal): Pal = p.copy(p = Color.White, l3 = Color.White.copy(alpha = .2f))

/** 整页背景：从封面主色往下压暗 */
internal fun ytmGradient(page: Color): Brush = Brush.verticalGradient(0f to page, 1f to lerp(page, Color.Black, .45f))

/** 顶栏中间的胶囊：左边「歌曲」（耳机），右边「歌词」；YT Music 这里是音乐 / 视频，没有视频就换成歌词 */
@Composable internal fun YtmSwitch(lyrics: Boolean, onPick: (Boolean) -> Unit) {
    Row(Modifier.height(40.dp).clip(RoundedCornerShape(20.dp)).background(Color.Black.copy(alpha = .35f)).padding(4.dp)) {
        for (ly in listOf(false, true)) {
            val sel = ly == lyrics
            Box(Modifier.size(56.dp, 36.dp).clip(RoundedCornerShape(18.dp)).background(if (sel) Color.White.copy(alpha = .18f) else Color.Transparent)
                .press { onPick(ly) }, contentAlignment = Alignment.Center) {
                NIcon(if (ly) NIcons.lyric else NIcons.headphones, 20.dp, if (sel) Color.White else YtmDim)
            }
        }
    }
}

/**
 * 一个胶囊按钮：图标 + 字，on 时白底黑字。宽屏那一列比手机窄，按钮小一号，中文两行放得完。
 * [also] 是这个按钮别的时候会显示的字：宽屏按最长的那种留宽度，点了喜欢、下载完，后面的按钮不挪位，也不会多出一行。
 */
@Composable private fun YChip(icon: String, label: String, on: Boolean = false, also: List<String> = emptyList(), onClick: () -> Unit) {
    val fg = if (on) Color.Black else Color.White
    val small = Screen.wide
    Box(Modifier.height(if (small) CHIP_H else 40.dp).clip(RoundedCornerShape(20.dp)).background(if (on) Color.White else Color.White.copy(alpha = .1f))
        .press(.96f, true, onClick = onClick).padding(horizontal = if (small) 13.dp else 16.dp), contentAlignment = Alignment.Center) {
        if (small) also.forEach { ChipFace(icon, it, fg, true, Modifier.alpha(0f).clearAndSetSemantics {}) }
        ChipFace(icon, label, fg, small)
    }
}

@Composable private fun ChipFace(icon: String, label: String, fg: Color, small: Boolean, modifier: Modifier = Modifier) =
    Row(modifier, verticalAlignment = Alignment.CenterVertically) {
        NIcon(icon, if (small) 16.dp else 18.dp, fg); Spacer(Modifier.width(if (small) 6.dp else 8.dp)); T(label, 14, fg, 600)
    }

/** 宽屏胶囊按钮的高度和间距 */
internal val CHIP_H = 36.dp
internal val CHIP_GAP = 8.dp

/**
 * 胶囊按钮行（横向可滑）：喜欢、歌词、评论、添加到歌单、下载、心动模式、定时关闭。
 * YT Music 的点赞数 / 点踩 / 分享这里没有对应功能，不显示；不编数字。
 */
@Composable internal fun YtmChips(t: Track, st: PlayState) =
    Row(Modifier.fillMaxSize().horizontalScroll(rememberScrollState()).padding(horizontal = 24.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) { ChipItems(t, st) }

/** 宽屏的胶囊按钮：鼠标不好横着滑，放不下就换行。中文两行，英文和日文字长会到三行，多出来的高度由封面让（见 WideStyles 的 CoverSlot） */
@Composable internal fun YtmChipsWrap(t: Track, st: PlayState, modifier: Modifier = Modifier) =
    FlowRow(modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(CHIP_GAP), verticalArrangement = Arrangement.spacedBy(CHIP_GAP)) { ChipItems(t, st) }

@Composable private fun ChipItems(t: Track, st: PlayState) {
    val nav = LocalNav.current
    val liked by Store.likedIds.collectAsState(); val on = t.id in liked
    YChip(if (on) NIcons.heart else NIcons.heartLine, tr(if (on) "已喜欢" else "喜欢"), on, listOf(tr("喜欢"), tr("已喜欢"))) { Store.toggleLike(t) { nav.toast = it } }
    if (!Screen.wide) VolumeChip() // 宽屏的在歌名右边（VolumeBtn），这里再加一个要多占一行
    if (!Screen.wide) YChip(NIcons.lyric, tr("歌词")) { nav.lyrics = true } // 宽屏右边就有「歌词」标签
    val reading = Screen.wide && nav.comments != null // 手机的评论盖住整页，看不到这个按钮
    YChip(NIcons.comment, tr("评论"), reading) { nav.comments = if (reading) null else t }
    YChip(NIcons.plus, tr("添加到歌单")) { addToPlaylist(nav, t) }
    if (!t.local && Features.on("dl")) {
        val dlIds by Downloads.downloadedIds.collectAsState()
        val prog by remember(t.id) { Downloads.active.map { it[t.id] }.distinctUntilChanged() }.collectAsState(Downloads.active.value[t.id])
        val has = t.id in dlIds
        val pr = prog
        val label = when { has -> tr("已下载"); pr != null -> if (pr < 0) "…" else "${(pr * 100f).toInt()}%"; else -> tr("下载") }
        YChip(NIcons.download, label, also = listOf(tr("下载"), tr("已下载"), "100%")) { if (has) nav.toast = tr("已经下载过了") else if (pr == null) downloadSheet(nav, listOf(t)) }
    }
    if (!t.local) {
        val info by Engine.info.collectAsState()
        val ql = AudioQuality.shortLabel(st, info, Engine.quality)
        YChip(NIcons.cloud, ql, also = listOf(ql)) { qualitySheet(nav) }
    }
    if (!t.local && Plugins.ofOrNull(t.id)?.has("mvUrl") == true) {
        YChip(NIcons.monitor, tr("视频")) { nav.player = false; nav.push(Page.Mv(t.id, t.title, t.artist)) }
    }
    if (kotlin.math.abs(Engine.speed - 1f) >= 0.01f) {
        val spLabel = formatSpeed(Engine.speed)
        YChip(NIcons.clockSmall, spLabel, on = true, also = listOf(spLabel)) { speedSheet(nav) }
    }
    val hbOn = st.mode == Mode.HEARTBEAT
    if (hbOn || (!Now.remote && Heartbeat.available(t))) YChip(NIcons.radio, tr("心动模式"), hbOn) {
        Ctl.setMode(if (hbOn) Mode.LOOP_ALL else Mode.HEARTBEAT); nav.toast = tr(if (hbOn) "列表循环" else "心动模式")
    }
    if (Features.on("sleep")) YChip(NIcons.moon, if (Sleep.active) Sleep.left() else tr("定时关闭"), Sleep.active, listOf(tr("定时关闭"))) { sleepSheet(nav) }
}

/** 歌名 ›（点了打开「更多」，长按复制）+ 歌手 */
@Composable internal fun YtmInfo(t: Track, st: PlayState) {
    val nav = LocalNav.current
    val copy = rememberCopy()
    val p = c
    Row(Modifier.press(onLong = { copy(t.title, "歌名") }) { playerMore(nav, t) }, verticalAlignment = Alignment.CenterVertically) {
        T(t.title, 24, p.k, 700, modifier = Modifier.weight(1f, fill = false))
        Spacer(Modifier.width(4.dp)); NIcon(NIcons.chevronRight, 20.dp, p.s)
    }
    T(playbackArtist(t.artist, st.playbackBadge), 16, p.s, modifier = Modifier.padding(top = 2.dp, bottom = 6.dp)
        .press(onLong = { copy(t.artist, "歌手") }) { openArtists(nav, t) })
}

/** 进度条和下面一行时间 */
@Composable internal fun YtmProgress(t: Track) {
    var scrub by remember { mutableStateOf<Float?>(null) }
    ScrubBar(t.durationMs) { scrub = it }
    YtmTime(t.durationMs, scrub)
}

/** 进度条下面：左边当前时间，右边总时长，都是灰字 */
@Composable internal fun YtmTime(durMs: Long, scrub: Float?) {
    val sec = playSec(durMs)
    val known by Now.posKnown.collectAsState()
    Row(Modifier.fillMaxWidth()) {
        T(posText(if (scrub != null) (scrub * durMs).toLong() else sec * 1000L, known || scrub != null), 12, c.s, mono = true, modifier = Modifier.weight(1f))
        T(fmt(durMs), 12, c.s, mono = true)
    }
}

@Composable private fun YIcon(icon: String, size: Int, color: Color = Color.White, mod: Modifier = Modifier, onClick: () -> Unit) =
    Box(Modifier.size(56.dp).then(mod).press(.88f, true, onClick = onClick), contentAlignment = Alignment.Center) { NIcon(icon, size.dp, color) }

/**
 * 控制键：随机 / 上一首 / 白色圆形播放键 / 下一首 / 循环。
 * 随机键在随机和列表循环之间切；循环键在单曲循环和列表循环之间切（应用里没有「不循环」）；心动模式时随机键位显示心动图标。
 */
@Composable internal fun YtmControls(st: PlayState, pad: Dp = 14.dp) {
    val nav = LocalNav.current
    Row(Modifier.fillMaxSize().padding(horizontal = pad), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
        val shuf = st.mode == Mode.SHUFFLE || st.mode == Mode.HEARTBEAT
        YIcon(if (st.mode == Mode.HEARTBEAT) NIcons.modeHeart else NIcons.modeShuffle, 24, if (shuf) Color.White else YtmDim) {
            val m = if (shuf) Mode.LOOP_ALL else Mode.SHUFFLE; Ctl.setMode(m); nav.toast = tr(m.label())
        }
        PlayTrio(PlayerLayout.ctrlFor(3), st) // 中间三个键，设置里可以换成别的播放页那套（PlayTrio.kt）
        val one = st.mode == Mode.LOOP_ONE
        YIcon(if (one) NIcons.modeOne else NIcons.modeSeq, 24, if (one || st.mode == Mode.LOOP_ALL) Color.White else YtmDim) {
            val m = if (one) Mode.LOOP_ALL else Mode.LOOP_ONE; Ctl.setMode(m); nav.toast = tr(m.label())
        }
    }
}

/** 队列从哪来：歌单 / 专辑名，没记来源时写「接下来播放」 */
@Composable private fun queueName(st: PlayState): String = playerSource(st)?.displayName() ?: tr("接下来播放")

/** 底部抓手 + 队列来源名；labelAlpha 跟着拉开进度淡出 */
@Composable internal fun YtmGrip(st: PlayState, labelAlpha: () -> Float) {
    Spacer(Modifier.height(10.dp))
    Box(Modifier.size(36.dp, 4.dp).clip(RoundedCornerShape(2.dp)).background(Color.White.copy(alpha = .3f)))
    Spacer(Modifier.height(14.dp))
    T(queueName(st), 14, Color.White.copy(alpha = .85f), 600, modifier = Modifier.graphicsLayer { alpha = labelAlpha() }.padding(horizontal = 24.dp))
}

/** 拉开后的播放队列：标题（来源名）+ 存为歌单、清空待播，下面一行行歌，点了播放那首；能做的事和别的队列一样（QueueKit.kt）。[onClose] 不为空时右上角有关闭（手机） */
@Composable internal fun YtmQueue(st: PlayState, onClose: (() -> Unit)? = null) {
    val nav = LocalNav.current
    val p = c
    val name = queueName(st)
    val ls = rememberLazyListState((st.index - 1).coerceAtLeast(0))
    val kit = rememberQueueKit(st, ls)
    val named = !Screen.wide || playerSource(st) != null // 宽屏的标签上已经写着「接下来播放」，没有来源名时不再写一遍
    val tabs = rememberQueueTabs()
    Column(Modifier.fillMaxSize()) {
        // 宽屏看插件的队列时这一行没有东西可放
        if (tabs.plain || onClose != null) Row(Modifier.fillMaxWidth().height(52.dp).padding(start = 20.dp, end = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            T(if (named) name else "", 20, p.k, 800, modifier = Modifier.weight(1f))
            if (tabs.plain) T(tr("${st.queue.size} 首"), 12, p.s, mono = true, modifier = Modifier.padding(end = 4.dp))
            QueueHeadTools(kit, st, name, 22.dp)
            if (onClose != null) CloseBtn(onClick = onClose)
        }
        QueueSwitch(tabs, st, 20.dp)
        if (!tabs.plain) { QueueSlotView(tabs, st, p.page, Modifier.weight(1f).navigationBarsPadding(), 20.dp, round = true); return@Column }
        Box(Modifier.weight(1f).fillMaxWidth()) {
            LazyColumn(Modifier.fillMaxSize().dragSort(kit.sort), ls, contentPadding = PaddingValues(bottom = LOCATE_CLEARANCE)) {
                sortItems(kit.sort, kit.keys, contentType = "ytmq", bg = p.page) { _, i ->
                    val x = st.queue[i]
                    val cur = i == st.index
                    Row(Modifier.fillMaxWidth().height(72.dp).press(onLong = { queueTrackMenu(nav, i, x, cur, kit) }) { Ctl.tapAt(i) }
                        .padding(start = 20.dp, end = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.size(52.dp).clip(RoundedCornerShape(4.dp))) { Cover(x.cover, 52.dp, x.title, border = false) }
                        Spacer(Modifier.width(16.dp))
                        Column(Modifier.weight(1f)) {
                            T(x.title, 16, if (cur) Color.White else p.k.copy(alpha = .9f), if (cur) 700 else 500)
                            T(x.artist + " · " + fmt(x.durationMs), 14, p.s)
                        }
                        if (cur) NIcon(NIcons.headphones, 20.dp, Color.White)
                        QueueTail(kit, i, x, cur)
                    }
                }
            }
            LocateBtn(ls, kit.locate(st.index), end = 10.dp, round = true)
        }
        Spacer(Modifier.navigationBarsPadding())
    }
}

/** 歌词页：顶部迷你播放条（封面由外层飞到左边那格）+ 抓手 + 大字歌词，底部「翻译」悬浮按钮（有译文才显示） */
/** 迷你播放条：左边留给飞过来的小封面，歌名歌手、播放 / 暂停。歌词页和拉到顶的队列共用 */
@Composable internal fun YtmMiniBar(t: Track, st: PlayState, top: Dp, modifier: Modifier = Modifier, onTap: () -> Unit) {
    val p = c
    Column(modifier.fillMaxWidth().background(p.page).background(Color.Black.copy(alpha = .28f))) {
        Spacer(Modifier.height(top))
        Row(Modifier.fillMaxWidth().height(YTM_MINI.dp).press { onTap() }.padding(start = 78.dp, end = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) { T(t.title, 16, p.k, 600); T(t.artist, 14, p.s) }
            Box(Modifier.size(48.dp).press(.9f, true) { Ctl.toggle() }, contentAlignment = Alignment.Center) {
                NIcon(if (st.playing) NIcons.pauseFill else NIcons.play, 26.dp, Color.White)
            }
        }
    }
}

@Composable internal fun YtmLyricsPage(t: Track, st: PlayState, showTr: Boolean, top: Dp, toggleTr: () -> Unit) {
    val nav = LocalNav.current
    Column(Modifier.fillMaxSize()) {
        YtmMiniBar(t, st, top, Modifier.pointerInput(Unit) {
            // 往下划收回到封面页
            var net = 0f
            detectVerticalDragGestures(onDragStart = { net = 0f }, onDragEnd = { if (net > 40.dp.toPx()) nav.lyrics = false }) { ch, dy -> ch.consume(); net += dy }
        }) { nav.lyrics = false }
        Box(Modifier.fillMaxWidth().height(20.dp), contentAlignment = Alignment.Center) {
            Box(Modifier.size(36.dp, 4.dp).clip(RoundedCornerShape(2.dp)).background(Color.White.copy(alpha = .3f)))
        }
        Box(Modifier.weight(1f).fillMaxWidth()) {
            Box(Modifier.fillMaxSize().padding(horizontal = 8.dp)) { Lyrics(t, showTr, active = nav.lyrics) { nav.lyrics = false } }
            YtmTrPill(t, showTr, toggleTr)
        }
    }
}

/** 歌词底部的「翻译」悬浮按钮，有译文才显示 */
@Composable internal fun BoxScope.YtmTrPill(t: Track, showTr: Boolean, toggleTr: () -> Unit) {
    // 外层只管摆在底部，胶囊本身和上面的胶囊按钮一样用 Row 定高、上下居中
    // 歌词页自动隐藏控件：翻译按钮跟着淡出
    val chrome = LocalLyricChrome.current
    if (hasLyricTr(t.id)) Box(Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(bottom = 24.dp)
        .graphicsLayer { alpha = 1f - (chrome?.hide() ?: 0f) }.lyricChromeGuard(chrome)) {
        Row(Modifier.height(40.dp).clip(RoundedCornerShape(20.dp)).background(Color(0xFF3A3A3A).copy(alpha = .92f)).press(.95f, true) { toggleTr() }
            .padding(horizontal = 20.dp), verticalAlignment = Alignment.CenterVertically) {
            T(tr("翻译"), 15, if (showTr) Color.White else YtmDim, 600)
        }
    }
}

/** 宽屏右边那一块顶上的标签：选中的白字加一道下划线 */
@Composable internal fun YtmTabs(labels: List<String>, sel: Int, onPick: (Int) -> Unit) {
    Row(Modifier.fillMaxWidth().height(48.dp).drawBehind { drawRect(Color.White.copy(alpha = .12f), Offset(0f, size.height - 1.dp.toPx()), Size(size.width, 1.dp.toPx())) }) {
        labels.forEachIndexed { i, l ->
            val on = i == sel
            Box(Modifier.weight(1f).fillMaxHeight().press(1f) { onPick(i) }
                .drawBehind { if (on) drawRect(Color.White, Offset(0f, size.height - 2.dp.toPx()), Size(size.width, 2.dp.toPx())) },
                contentAlignment = Alignment.Center) { T(l, 15, if (on) Color.White else YtmDim, 700) }
        }
    }
}
