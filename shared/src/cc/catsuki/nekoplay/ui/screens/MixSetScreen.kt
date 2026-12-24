package cc.catsuki.nekoplay.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import cc.catsuki.nekoplay.*
import cc.catsuki.nekoplay.mix.MixAnalysis
import cc.catsuki.nekoplay.mix.MixPair
import cc.catsuki.nekoplay.mix.MixPlanner
import cc.catsuki.nekoplay.mix.MixPreset
import cc.catsuki.nekoplay.mix.MixSet
import cc.catsuki.nekoplay.mix.MixStyle
import cc.catsuki.nekoplay.mix.TrackAnalysis
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.abs
import kotlin.math.roundToInt

/** MIX 首页：整个播放列表按顺序混成一套，每两首之间一段过渡；点过渡进 [MixEditorPage] 单独调 */
@Composable fun MixSetPage() {
    val nav = LocalNav.current
    val p = c
    val st by Engine.state.collectAsState()
    val q = st.queue
    var adding by rememberSaveable { mutableStateOf(false) }
    val ls = rememberLazyListState()
    // 磁盘上分析过的先读进来（不主动解码：在线歌要下载，等用户点「分析全部」或进单段编辑）
    LaunchedEffect(q.map { it.id }) { withContext(Dispatchers.IO) { q.forEach { MixAnalysis.get(it.id) } } }
    val rev = MixPlanner.rev
    val links = remember(q, rev) { MixSet.links(q) }
    val io = rememberPresetIo(nav)
    val keys = remember(q) { queueKeys(q) }
    val sort = rememberDragSort(ls, keys) { a, b -> Engine.moveInQueue(q, a, b) }
    LazyColumn(Modifier.fillMaxSize().dragSort(sort), state = ls, contentPadding = pagePadding()) {
        item {
            Column {
                Tag("MIX"); Spacer(Modifier.height(4.dp))
                Row(Modifier.switchRow(MixPlanner.on, MixPlanner.supported) { MixPlanner.enable(it) }, verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        T(tr("歌单混音"), Fs.HERO, w = 800, lh = 1.3f)
                        T(tr("整个播放列表按顺序像 DJ 一样一首接一首：每两首之间一段过渡，点开可以单独调"), 13, p.s, lines = 2)
                    }
                    if (MixPlanner.supported) NSwitch(MixPlanner.on) { MixPlanner.enable(it) }
                }
                Spacer(Modifier.height(12.dp)); Rule()
                if (!MixPlanner.supported) T(tr("这台设备暂不支持混音过渡"), 13, p.bad, modifier = Modifier.padding(top = 12.dp))
                if (st.mode == Mode.SHUFFLE) T(tr("现在是随机播放，混音会按随机到的顺序接；想按这里的顺序放，先切回列表循环"), 12, p.s, lines = 2,
                    modifier = Modifier.padding(top = 10.dp))
                Spacer(Modifier.height(14.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    StatusText("${two(q.size)} TRACKS · ${fmt(q.sumOf { it.durationMs })} · ${two(links.size)} MIX", Modifier.weight(1f))
                    if (q.isNotEmpty()) SmallBtn("分析全部") { q.forEach { MixAnalysis.request(it) }; nav.toast = tr("开始分析整个歌单的节拍和调性") }
                }
                Spacer(Modifier.height(8.dp))
                ActionRow {
                    PrimaryBar("添加歌曲", NIcons.plus, Modifier.weight(1f)) { adding = !adding }
                    Spacer(Modifier.width(10.dp))
                    OutlineBtn("混音预设") { io.sheet(q) }
                }
                if (adding || q.isEmpty()) MixAddPanel { adding = false }
                if (q.size >= 2) {
                    Spacer(Modifier.height(22.dp))
                    TagRow("APPLY TO ALL", 0.dp); Spacer(Modifier.height(10.dp))
                    val presets = MixPreset.entries.filter { it != MixPreset.CUSTOM }
                    ChipRow(listOf("还原默认") + presets.map { it.label }, -1) { k ->
                        val back = MixSet.snapshot(q)
                        if (k == 0) { MixSet.resetAll(q); Undo.offer("整个歌单都回到默认过渡", undo = back) }
                        else {
                            val pr = presets[k - 1]
                            MixSet.applyAll(q, if (pr == MixPreset.AUTO) MixStyle(bars = MixPlanner.style.bars) else MixStyle.of(pr))
                            Undo.offer(tr("整个歌单都用「%s」过渡").replace("%s", trKnown(pr.label)), undo = back)
                        }
                    }
                }
                Spacer(Modifier.height(22.dp))
                TagRow("SET", 0.dp)
            }
        }
        if (q.isEmpty()) item { T(tr("播放列表是空的：先加几首歌，再来排过渡"), 14, p.s, lines = 2, modifier = Modifier.padding(top = 16.dp)) }
        sortItems(sort, keys, bg = p.page) { at, i ->
            val t = q[i]
            Column {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.weight(1f)) { SetTrackRow(at, t, i == st.index) { trackSheet(nav, i, t) } }
                    SortHandle(sort, i)
                }
                // 拖动中按暂时的顺序接下一首，过渡跟着换成那两首之间的
                val next = q.getOrNull(sort.order(keys).orig(at + 1))
                if (next != null) LinkRow(t, next, remember(t.id, next.id, rev) { MixPlanner.pair(t.id, next.id) }) { nav.push(Page.Mix(i)) }
            }
        }
        if (q.size >= 2) item {
            T(tr("按住右边的三横线可以挪位置，点歌可以从这首播放或移出；点两首之间的过渡可以调长度、曲线和对齐位置"), 12, p.s, lines = 2, modifier = Modifier.padding(top = 14.dp))
        }
    }
    // 第一次进来时滚到正在放的那首附近
    LaunchedEffect(Unit) { if (st.index > 2) ls.scrollToItem(st.index) }
}

@Composable private fun SetTrackRow(i: Int, t: Track, current: Boolean, onClick: () -> Unit) {
    val p = c
    val a = MixAnalysis.peek(t.id)
    val fg = if (current) p.p else p.k
    Row(Modifier.fillMaxWidth().height(60.dp).press(onLong = onClick, onClick = onClick), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(3.dp, 28.dp).background(if (current) p.p else Color.Transparent))
        T(two(i + 1), 12, if (current) p.p else p.s, 700, mono = true, modifier = Modifier.width(30.dp).padding(start = 6.dp))
        Cover(t.cover, 40.dp, t.title)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) { T(t.title, 15, fg, if (current) 700 else 600); T(t.artist, 12, p.s) }
        Spacer(Modifier.width(8.dp))
        Column(horizontalAlignment = Alignment.End) {
            val busy = MixAnalysis.busy[t.id] == true
            T(if (a != null && a.bpm > 0) "${a.bpm.roundToInt()} bpm" else if (busy) "··· bpm" else "— bpm", 13, p.k, 600, mono = true)
            Spacer(Modifier.height(3.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                a?.camelot?.let { code ->
                    Box(Modifier.background(MixColors.camelot(code)).padding(horizontal = 4.dp)) { T(code, 10, Color.Black, 700, mono = true) }
                    Spacer(Modifier.width(6.dp))
                }
                T(fmt(t.durationMs.takeIf { it > 0 } ?: a?.durationMs ?: 0), 12, p.s, mono = true)
            }
        }
    }
}

/** 两首之间的过渡：左边一条竖线连着上下两首的封面，写着用什么过渡、速度差和调性 */
@Composable private fun LinkRow(out: Track, inn: Track, link: MixPair?, onClick: () -> Unit) {
    val p = c
    val oa = MixAnalysis.peek(out.id)
    val ia = MixAnalysis.peek(inn.id)
    val plan = MixPlanner.compute(oa, ia, out.durationMs, link, MixPlanner.style)
    val own = link != null
    Row(Modifier.fillMaxWidth().height(52.dp).press(onClick = onClick), verticalAlignment = Alignment.CenterVertically) {
        // 竖线对准封面中线：3 + 30 + 20
        Spacer(Modifier.width(52.dp))
        Box(Modifier.width(2.dp).fillMaxHeight().background(if (own) p.p else p.l1))
        Spacer(Modifier.width(19.dp))
        Column(Modifier.weight(1f)) {
            val bars = tr("%d 个小节").replace("%d", plan.style.bars.toString())
            T(trKnown(plan.style.preset.label) + " · " + bars + " · " + trKnown(plan.style.eq.label), 13, if (own) p.p else p.k, 600)
            T(compat(oa, ia), 11, p.s, mono = true)
        }
        if (own) { T(tr("单独设置"), 11, p.p, 700); Spacer(Modifier.width(4.dp)) }
        NIcon(NIcons.chevronRight, 14.dp, p.s)
    }
}

/** 「BPM +1.6% · 5B→4B 顺」：没分析过就提示一下 */
private fun compat(oa: TrackAnalysis?, ia: TrackAnalysis?): String {
    if (oa == null || ia == null) return tr("没分析：按普通淡入淡出接")
    val shift = MixSet.tempoShift(oa, ia)
    val tempo = when {
        shift == null -> tr("节拍没测出")
        else -> "BPM " + (if (shift >= 0) "+" else "−") + one(abs(shift)) + "%" + if (MixSet.tempoOk(shift)) "" else " " + tr("差太多不对齐")
    }
    val key = when (MixSet.keyOk(oa.camelot, ia.camelot)) {
        true -> " · ${oa.camelot}→${ia.camelot} " + tr("调性顺")
        false -> " · ${oa.camelot}→${ia.camelot} " + tr("调性跨度大")
        null -> ""
    }
    return tempo + key
}

/** 一位小数（iOS 上没有 String.format） */
private fun one(v: Float): String { val r = (v * 10).roundToInt(); return "${r / 10}.${r % 10}" }

private fun trackSheet(nav: Nav, i: Int, t: Track) {
    val items = buildList {
        add(SheetItem("从这首开始播放", icon = NIcons.play) { Engine.playAt(i) })
        if (i != Engine.state.value.index) add(SheetItem("移出混音", danger = true, icon = NIcons.trash) { Engine.removeAt(i) })
    }
    nav.sheet = SheetSpec(t.title, t.artist, items)
}
