package cc.catsuki.nekoplay

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

// ======================= Spotify 样式播放页往下滚的卡片和全屏歌词（布局见 SpotifyPlayer.kt） =======================

private const val SP_EXPAND = "s|M14 4h6v6M20 4l-6 6M10 20H4v-6M4 20l6-6"

private val CREDIT_RE = Regex("""^\s*(作词|作曲|编曲|制作人|监制|混音|母带|录音|和声|吉他|贝斯|鼓|键盘|弦乐|出品|词|曲)\s*[:：]\s*(.+?)\s*$""")

/** 歌词里「作词：xxx」这类署名行：返回职位和名字（多个名字用 / 、, & 分开），不是署名行返回 null */
internal fun spCreditOf(text: String): Pair<String, List<String>>? = CREDIT_RE.find(text)?.let { m ->
    val role = when (val r = m.groupValues[1]) { "词" -> "作词"; "曲" -> "作曲"; else -> r }
    role to m.groupValues[2].split('/', '、', ',', '，', '&').map { it.trim() }.filter { it.isNotEmpty() }
}

/** 演职人员一行：名字、歌手 id（能点进歌手页时有）、职位 */
internal data class SpCredit(val name: String, val id: String?, val roles: List<String>)

/**
 * 演职人员：歌手（第一位是主要艺人，其余是合作艺人）+ 歌词开头写的作词、作曲、编曲等；同一个人合成一行。
 * 只用歌曲和歌词里已有的信息，插件没给的不编。
 */
internal fun spCredits(t: Track, lines: List<LyricLine>?): List<SpCredit> {
    val m = LinkedHashMap<String, Pair<String?, MutableList<String>>>()
    fun add(n: String, id: String?, r: String) {
        val e = m.getOrPut(n) { id to mutableListOf() }
        if (r !in e.second) e.second += r
        if (e.first == null && id != null) m[n] = id to e.second
    }
    val ars = t.artists.ifEmpty { t.artist.split('/', '、').map { "" to it.trim() }.filter { it.second.isNotEmpty() } }
    ars.forEachIndexed { i, (id, n) -> add(n, id.takeIf { it.isNotEmpty() && it != "0" }, if (i == 0) "主要艺人" else "合作艺人") }
    lines.orEmpty().take(16).forEach { l -> spCreditOf(l.text)?.let { (r, names) -> names.forEach { add(it, null, r) } } }
    return m.map { (n, v) -> SpCredit(n, v.first, v.second) }
}

/** 封面色的歌词卡：跟随播放滚动，只突出当前句；点卡片或右上角展开成全屏歌词。[height] 是歌词那一块的高度 */
@Composable internal fun SpLyricsCard(id: String, l: List<LyricLine>, index: State<Int>, height: Dp = 272.dp) {
    val nav = LocalNav.current
    val sp = LocalSp.current
    val p = c
    if (l.isEmpty()) return
    val i by index
    val offset = with(LocalDensity.current) { 90.dp.roundToPx() }
    val target = i.coerceIn(l.indices)
    // 歌词卡不能手动滚动。首帧直接从当前句排起，避免先排开头再强制重测。
    val list = remember(id, l, offset) { LazyListState(target, -offset) }
    var previous by remember(list) { mutableIntStateOf(target) }
    LaunchedEffect(list, target) {
        if (target == previous) return@LaunchedEffect
        previous = target
        if (AnimStyle.off || kotlin.math.abs(target - list.firstVisibleItemIndex) > 5) list.requestScrollToItem(target, -offset)
        else list.animateScrollToItem(target, -offset)
    }
    SpCard(spLyricBg(sp), Modifier.press(1f) { nav.lyrics = true }) {
        Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 10.dp, top = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            T(tr("歌词"), 16, p.k, 700, modifier = Modifier.weight(1f))
            Box(Modifier.size(36.dp).clip(CircleShape).background(Color.Black.copy(alpha = if (sp.dark) .25f else .08f)).press(.9f, true) { nav.lyrics = true },
                contentAlignment = Alignment.Center) { NIcon(SP_EXPAND, 16.dp, p.k) }
        }
        val bg = spLyricBg(sp)
        LazyColumn(Modifier.fillMaxWidth().height(height).drawWithContent {
            drawContent()
            drawRect(Brush.verticalGradient(0f to bg, .07f to bg.copy(0f), .82f to bg.copy(0f), 1f to bg))
        }, state = list, userScrollEnabled = false,
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 14.dp, bottom = height - 140.dp)) { // 最后一句也停得到当前句的位置
            items(l.size) { k ->
                val active = k == i
                val color by animateColorAsState(if (active) p.k else p.k.copy(alpha = .68f), label = "lyricColor")
                val scale by animateFloatAsState(if (active) 1f else .87f, label = "lyricScale")
                T(l[k].text, 22, color, 700, lines = 4, lh = 1.28f, modifier = Modifier.fillMaxWidth().padding(bottom = 16.dp)
                    .graphicsLayer { transformOrigin = androidx.compose.ui.graphics.TransformOrigin(0f, .5f); scaleX = scale; scaleY = scale })
            }
        }
    }
}

/** 取歌手详情：只查插件音源的歌手（本地 / WebDAV 的歌没有歌手详情）；测试里换掉 */
internal var spArtistFetch: suspend (String) -> Artist? = { id -> if (Plugins.isPlugin(id)) SourceApi.artist(id) else null }

/** 歌手卡：大图、名字、关注按钮（登录了音源才显示）、简介；插件没给头像也没给简介时整张不显示。点了进歌手页 */
@Composable internal fun SpArtistCard(t: Track) {
    val nav = LocalNav.current
    val sp = LocalSp.current
    val p = c
    val id = t.artists.firstOrNull()?.first?.takeIf { it.isNotEmpty() && it != "0" } ?: return
    val ar by produceState<Artist?>(null, id) { value = runCatching { spArtistFetch(id) }.getOrNull() }
    val a = ar ?: return
    val pic = a.pic?.takeIf { it.isNotBlank() }
    val brief = a.brief.trim()
    if (pic == null && brief.isEmpty()) return
    SpCard(spCard(sp), Modifier.press(1f) { nav.player = false; nav.push(Page.Artist(id, a.name)) }) {
        if (pic != null) BoxWithConstraints(Modifier.fillMaxWidth().height(220.dp).clipToBounds()) {
            val w = maxWidth
            Box(Modifier.align(Alignment.Center).requiredSize(w)) { Cover(pic, w, a.name, border = false) }
            Box(Modifier.matchParentSize().background(Brush.verticalGradient(0f to Color.Black.copy(alpha = .45f), .45f to Color.Transparent)))
            T(tr("关于艺人"), 16, Color.White, 700, modifier = Modifier.padding(16.dp))
        } else T(tr("关于艺人"), 16, p.k, 700, modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 16.dp))
        Row(Modifier.fillMaxWidth().padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
            T(a.name.ifBlank { t.artists.first().second }, 18, p.k, 700, modifier = Modifier.weight(1f))
            if (SourceApi.loggedIn) SpFollow(id, a.followed)
        }
        if (brief.isNotEmpty()) T(brief, 14, p.s2, lines = 4, lh = 1.5f, modifier = Modifier.padding(start = 16.dp, end = 16.dp, bottom = 16.dp))
    }
}

/** 关注按钮：描边胶囊，点了关注 / 取消关注，失败时退回原样 */
@Composable private fun SpFollow(id: String, followed: Boolean) {
    val nav = LocalNav.current
    val p = c
    var on by remember(id, followed) { mutableStateOf(followed) }
    Box(Modifier.height(32.dp).clip(RoundedCornerShape(16.dp)).border(1.dp, p.s, RoundedCornerShape(16.dp)).press(.95f, true) {
        val n = !on; on = n
        Store.run {
            try { SourceApi.followArtist(id, n); nav.toast = tr(if (n) "已关注" else "已取消关注") } catch (e: Exception) { on = !n; nav.toast = tr("操作失败") + "：${e.message}" }
        }
    }.padding(horizontal = 16.dp), contentAlignment = Alignment.Center) { T(tr(if (on) "已关注" else "关注"), 13, p.k, 700) }
}

/** 演职人员卡：一人一行，名字和职位；是歌手的点了进歌手页 */
@Composable internal fun SpCreditsCard(t: Track) {
    val nav = LocalNav.current
    val sp = LocalSp.current
    val p = c
    val lines by rememberLyricLines(t.id)
    val list = remember(t, lines) { spCredits(t, lines) }
    if (list.isEmpty()) return
    SpCard(spCard(sp)) {
        T(tr("演职人员"), 16, p.k, 700, modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 6.dp))
        list.take(10).forEach { cr ->
            Column(Modifier.fillMaxWidth().then(if (cr.id != null) Modifier.press { nav.player = false; nav.push(Page.Artist(cr.id, cr.name)) } else Modifier)
                .padding(horizontal = 16.dp, vertical = 8.dp)) {
                T(cr.name, 15, p.k, 700)
                T(cr.roles.joinToString(" · ") { tr(it) }, 13, p.s)
            }
        }
        Spacer(Modifier.height(10.dp))
    }
}

/** 全屏歌词：封面色底，顶上收起 + 歌名歌手 + 译文开关（有译文才显示），中间大字歌词，底下进度条和播放键 */
@Composable internal fun SpLyricsPage(t: Track, st: PlayState, showTr: Boolean, top: Dp, bottom: Dp, toggleTr: () -> Unit) {
    val nav = LocalNav.current
    val sp = LocalSp.current
    val p = c
    Column(Modifier.fillMaxSize().background(spLyricBg(sp))) {
        Spacer(Modifier.height(top))
        Row(Modifier.fillMaxWidth().height(56.dp).padding(horizontal = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(44.dp).press { nav.lyrics = false }, contentAlignment = Alignment.Center) { NIcon(NIcons.chevronDown, 22.dp) }
            Column(Modifier.weight(1f).padding(horizontal = 8.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                T(t.title, 15, p.k, 700); T(t.artist, 13, p.s)
            }
            val lines by rememberLyricLines(t.id)
            if (lines?.any { it.tr != null } == true) Box(Modifier.size(44.dp).press(.9f, true) { toggleTr() }, contentAlignment = Alignment.Center) {
                NIcon(NIcons.globe, 20.dp, if (showTr) p.k else p.s)
            } else Spacer(Modifier.width(44.dp))
        }
        Box(Modifier.weight(1f).fillMaxWidth().padding(horizontal = 8.dp)) { Lyrics(t, showTr, active = nav.lyrics) { nav.lyrics = false } }
        // 歌词页自动隐藏控件：进度条和播放键往下收、淡出，歌词区跟着变高
        val chrome = LocalLyricChrome.current
        Column(Modifier.fillMaxWidth().lyricChromeCollapse({ chrome?.hide() ?: 0f }).lyricChromeGuard(chrome)) {
        SpProgress(t)
        Row(Modifier.fillMaxWidth().height(80.dp).padding(bottom = 8.dp), horizontalArrangement = Arrangement.spacedBy(28.dp, Alignment.CenterHorizontally),
            verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(52.dp).holdScrub(-1, haptic = true, scale = .88f) { Ctl.prev() }, contentAlignment = Alignment.Center) { NIcon(NIcons.prevFill, 28.dp) }
            Box(Modifier.size(60.dp).press(.92f, true) { Ctl.toggle() }.clip(CircleShape).background(p.k), contentAlignment = Alignment.Center) {
                NIcon(if (st.playing) NIcons.pauseFill else NIcons.play, 28.dp, spOnK(sp))
            }
            Box(Modifier.size(52.dp).holdScrub(1, haptic = true, scale = .88f) { Ctl.next() }, contentAlignment = Alignment.Center) { NIcon(NIcons.nextFill, 28.dp) }
        }
        }
        Spacer(Modifier.height(bottom))
    }
}
