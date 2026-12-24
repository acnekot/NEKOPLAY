package cc.catsuki.nekoplay.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import cc.catsuki.nekoplay.*
import cc.catsuki.nekoplay.ChipRow
import cc.catsuki.nekoplay.Cover
import cc.catsuki.nekoplay.Engine
import cc.catsuki.nekoplay.Fs
import cc.catsuki.nekoplay.IconHit
import cc.catsuki.nekoplay.LinkBtn
import cc.catsuki.nekoplay.LocalNav
import cc.catsuki.nekoplay.NIcon
import cc.catsuki.nekoplay.NIcons
import cc.catsuki.nekoplay.NSwitch
import cc.catsuki.nekoplay.Page
import cc.catsuki.nekoplay.Rule
import cc.catsuki.nekoplay.SheetItem
import cc.catsuki.nekoplay.SheetSpec
import cc.catsuki.nekoplay.SmallBtn
import cc.catsuki.nekoplay.SquareBtn
import cc.catsuki.nekoplay.StatusText
import cc.catsuki.nekoplay.Sz
import cc.catsuki.nekoplay.T
import cc.catsuki.nekoplay.Tag
import cc.catsuki.nekoplay.TagRow
import cc.catsuki.nekoplay.Track
import cc.catsuki.nekoplay.c
import cc.catsuki.nekoplay.fmt
import cc.catsuki.nekoplay.mix.MixAnalysis
import cc.catsuki.nekoplay.mix.MixEq
import cc.catsuki.nekoplay.mix.MixFilter
import cc.catsuki.nekoplay.mix.MixLines
import cc.catsuki.nekoplay.mix.MixPair
import cc.catsuki.nekoplay.mix.MixPlanner
import cc.catsuki.nekoplay.mix.MixPreset
import cc.catsuki.nekoplay.mix.MixStyle
import cc.catsuki.nekoplay.mix.MixVol
import cc.catsuki.nekoplay.mix.TrackAnalysis
import cc.catsuki.nekoplay.pagePadding
import cc.catsuki.nekoplay.press
import cc.catsuki.nekoplay.tr
import cc.catsuki.nekoplay.trKnown
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** 过渡编辑页：队列里第 [Page.Mix.index] 首（-1 = 正在放的）到它的下一首 */
@Composable fun MixEditorPage(page: Page.Mix) {
    val nav = LocalNav.current
    val p = c
    val st by Engine.state.collectAsState()
    val i = if (page.index >= 0) page.index else st.index
    val out = st.queue.getOrNull(i)
    val inn = st.queue.getOrNull(i + 1)
    LazyColumn(Modifier.fillMaxSize(), contentPadding = pagePadding()) {
        item {
            Column {
                Tag("MIX"); Spacer(Modifier.height(4.dp))
                Row(Modifier.switchRow(MixPlanner.on, MixPlanner.supported) { MixPlanner.enable(it) }, verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) { T(tr("混音过渡"), Fs.HERO, w = 800, lh = 1.3f); T(tr("歌和歌之间像 DJ 一样接上：对齐节拍、交换低音、交叉淡化"), 13, p.s, lines = 2) }
                    if (MixPlanner.supported) NSwitch(MixPlanner.on) { MixPlanner.enable(it) }
                }
                Spacer(Modifier.height(12.dp)); Rule()
                if (!MixPlanner.supported) T(tr("这台设备暂不支持混音过渡"), 13, p.bad, modifier = Modifier.padding(top = 12.dp))
            }
        }
        if (out == null || inn == null) {
            item { T(tr("播放列表里至少要有两首歌，才能编辑它们之间的过渡"), 14, p.s, lines = 3, modifier = Modifier.padding(top = 24.dp)) }
            return@LazyColumn
        }
        item { MixEditorBody(out, inn, i, nav) }
    }
}

@Composable private fun MixEditorBody(out: Track, inn: Track, index: Int, nav: cc.catsuki.nekoplay.Nav) {
    val p = c
    val st by Engine.state.collectAsState()
    // 播放位置每秒变好几次：只在画波形时读，整页不跟着重组
    val pos = Engine.position.collectAsState()
    LaunchedEffect(out.id, inn.id) {
        withContext(Dispatchers.IO) { MixAnalysis.get(out.id); MixAnalysis.get(inn.id) }
        MixAnalysis.request(out); MixAnalysis.request(inn)
    }
    val oa = MixAnalysis.peek(out.id)
    val ia = MixAnalysis.peek(inn.id)
    val saved = remember(out.id, inn.id, MixPlanner.rev) { MixPlanner.pair(out.id, inn.id) }
    var style by remember(out.id, inn.id) { mutableStateOf(saved?.style ?: MixPlanner.style) }
    var outAt by remember(out.id, inn.id) { mutableStateOf(saved?.outStart) }
    var inAt by remember(out.id, inn.id) { mutableStateOf(saved?.inStart) }
    val draft = MixPair(style, outAt, inAt)
    LaunchedEffect(draft) { MixPlanner.setDraft(out.id, inn.id, draft) }
    DisposableEffect(out.id, inn.id) { onDispose { MixPlanner.draft = null } }
    val plan = MixPlanner.compute(oa, ia, out.durationMs, draft, MixPlanner.style)
    val dirty = draft != (saved ?: MixPair(MixPlanner.style))
    val custom = { s: MixStyle -> style = s.copy(preset = MixPreset.CUSTOM) }
    // 0 拖波形对齐；1 音量 / 2 低音 / 3 滤波：拉对应曲线上的点
    var pickMode by remember(out.id, inn.id) { mutableStateOf(0) }
    val hasFilter = plan.style.filter != MixFilter.NONE
    val mode = if (pickMode == 3 && !hasFilter) 0 else pickMode
    val edit = when (mode) { 1 -> MixLines.VOL; 2 -> MixLines.BASS; 3 -> MixLines.FILT; else -> emptyList() }

    Column(Modifier.padding(top = 18.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            SegmentNav(index, st.queue.size, nav)
            Box(Modifier.weight(1f))
            if (saved != null) { LinkBtn("还原") { MixPlanner.savePair(out.id, inn.id, null); style = MixPlanner.style; outAt = null; inAt = null }; Spacer(Modifier.width(8.dp)) }
            LinkBtn("设为默认") { MixPlanner.setDefault(style.copy(preset = if (style.preset == MixPreset.CUSTOM) MixPreset.CUSTOM else style.preset)); nav.toast = tr("没单独设置过的歌之间都用这个过渡") }
            Spacer(Modifier.width(8.dp))
            // 有改动时是主色实心，没改动时是次要色描边
            SmallBtn("保存", on = dirty, color = if (dirty) p.k else p.s) {
                MixPlanner.savePair(out.id, inn.id, draft); nav.toast = tr("已保存这两首之间的过渡")
            }
        }
        Spacer(Modifier.height(14.dp))
        TrackLine(out, oa)
        Spacer(Modifier.height(12.dp))
        val modes = listOf(tr("对齐位置"), tr("音量"), tr("低音"), tr("滤波")).let { if (hasFilter) it else it.dropLast(1) }
        ChipRow(modes, mode) { pickMode = it }
        Spacer(Modifier.height(10.dp))
        Box(Modifier.fillMaxWidth().height(320.dp)) {
            val onOut = st.current?.id == out.id
            MixWave(oa, ia, plan, { if (onOut) pos.value else null }, card = p.l1, grid = p.l1, modifier = Modifier.fillMaxSize(),
                edit = edit, onPoint = { id, idx, t, v -> style = MixLines.move(plan.style, id, idx, t, v) },
                onDrag = { top, d ->
                    if (top) outAt = ((outAt ?: plan.outStart) + d).coerceIn(0, (oa?.durationMs ?: out.durationMs).coerceAtLeast(1000) - 1000)
                    else inAt = ((inAt ?: plan.inStart) + d).coerceAtLeast(0)
                },
                onDragEnd = { top ->
                    if (top) outAt?.let { v -> outAt = oa?.snapBeat(v) ?: v } else inAt?.let { v -> inAt = (ia?.snapBeat(v) ?: v).coerceAtLeast(0) }
                })
            PreviewBtn(Modifier.align(Alignment.Center), st.current?.id == out.id && st.playing) {
                if (!MixPlanner.on) { nav.toast = tr("先打开混音过渡"); return@PreviewBtn }
                if (st.current?.id == out.id && st.playing) { Engine.pause(); return@PreviewBtn }
                if (st.index != index) Engine.playAt(index)
                Engine.seek((plan.outStart - 6000).coerceAtLeast(0))
                if (!Engine.state.value.playing && !Engine.state.value.want) Engine.toggle()
            }
            // 分析没出来的那条先占位，分析完哪条先好哪条先画
            if (oa == null && MixAnalysis.busy[out.id] == true) StatusText("ANALYZING", Modifier.align(Alignment.Center).offset(y = (-80).dp))
            if (ia == null && MixAnalysis.busy[inn.id] == true) StatusText("ANALYZING", Modifier.align(Alignment.Center).offset(y = 80.dp))
            Box(Modifier.align(Alignment.BottomCenter).padding(bottom = 10.dp).background(p.page)) {
                SmallBtn(tr("%d 个小节").replace("%d", style.bars.toString()), trailing = NIcons.chevronDown, hit = false) {
                    barsSheet(nav, style.bars) { b -> style = style.copy(bars = b) }
                }
            }
        }
        Spacer(Modifier.height(12.dp))
        TrackLine(inn, ia)
        Status(oa, ia, out, inn)
        Spacer(Modifier.height(22.dp))
        TagRow("PRESET", 0.dp); Spacer(Modifier.height(10.dp))
        val presets = MixPreset.entries
        ChipRow(presets.map { it.label }, presets.indexOf(style.preset)) { k ->
            val pr = presets[k]
            style = when (pr) { MixPreset.CUSTOM -> plan.style.copy(preset = MixPreset.CUSTOM); MixPreset.AUTO -> MixStyle(bars = style.bars); else -> MixStyle.of(pr, style.bars) }
        }
        Spacer(Modifier.height(22.dp))
        TagRow("PARAMS", 0.dp); Spacer(Modifier.height(4.dp))
        // 换了类型就丢掉这组手动拉过的点，按新类型重新算
        ParamRow("音量", plan.style.vol.label, MixColors.vol) {
            pickSheet(nav, "音量", plan.style.vol.label, MixVol.entries.map { it.label }) {
                custom(MixLines.reset(plan.style.copy(vol = MixVol.entries[it]), MixLines.VOL))
            }
        }
        ParamRow("均衡器", plan.style.eq.label, MixColors.bass) {
            pickSheet(nav, "均衡器", plan.style.eq.label, MixEq.entries.map { it.label }) {
                custom(MixLines.reset(plan.style.copy(eq = MixEq.entries[it]), MixLines.BASS))
            }
        }
        ParamRow("滤波", plan.style.filter.label, MixColors.filter) {
            pickSheet(nav, "滤波", plan.style.filter.label, MixFilter.entries.map { it.label }) {
                custom(MixLines.reset(plan.style.copy(filter = MixFilter.entries[it]), MixLines.FILT))
            }
        }
        if (plan.style.curves != null) Row(Modifier.fillMaxWidth().padding(vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                T(tr("手动拉过的曲线"), 15, p.k, 600)
                T(tr("拉过的点会跟着预设一起导出"), 12, p.s, lines = 2)
            }
            SmallBtn(tr("重置曲线")) { custom(plan.style.copy(curves = null)) }
        }
        Row(Modifier.fillMaxWidth().switchRow(plan.style.tempo) { custom(plan.style.copy(tempo = it)) }.padding(vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(3.dp, 18.dp).background(MixColors.head)); Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                T(tr("对齐节拍"), 15, p.k, 600)
                T(tr("把下一首临时调到同样的速度，鼓点对齐；速度差太多时不调"), 12, p.s, lines = 2)
            }
            NSwitch(plan.style.tempo) { custom(plan.style.copy(tempo = it)) }
        }
        val hint = if (mode == 0) tr("拖动上下两条波形可以改两首歌对齐的位置，松手会吸附到拍子上")
            else tr("拖曲线上的小方块改形状，首尾两个点只能上下拉")
        T(hint, 12, p.s, lines = 2, modifier = Modifier.padding(top = 8.dp))
    }
}

/** 整单混音里一段一段往前 / 往后切：换掉栈顶这一页，返回还是回到整单页 */
@Composable private fun SegmentNav(index: Int, size: Int, nav: cc.catsuki.nekoplay.Nav) {
    val p = c
    fun go(i: Int) { if (i in 0 until size - 1 && nav.stack.isNotEmpty()) nav.stack[nav.stack.lastIndex] = Page.Mix(i) }
    IconHit(NIcons.back, 14.dp, if (index > 0) p.k else p.l1) { go(index - 1) }
    T("${index + 1}/${(size - 1).coerceAtLeast(1)}", 12, p.s, 700, mono = true)
    IconHit(NIcons.chevronRight, 14.dp, if (index < size - 2) p.k else p.l1) { go(index + 1) }
}

@Composable private fun TrackLine(t: Track, a: TrackAnalysis?) {
    val p = c
    Row(verticalAlignment = Alignment.CenterVertically) {
        Cover(t.cover, 48.dp, t.title)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) { T(t.title, 16, p.k, 600); T(t.artist, 14, p.s) }
        Column(horizontalAlignment = Alignment.End) {
            T(if (a != null && a.bpm > 0) "${a.bpm.toInt()} bpm" else "— bpm", 14, p.k, 600, mono = true)
            Spacer(Modifier.height(4.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                a?.camelot?.let { code ->
                    Box(Modifier.background(MixColors.camelot(code)).padding(horizontal = 5.dp, vertical = 1.dp)) { T(code, 11, Color.Black, 700, mono = true) }
                    Spacer(Modifier.width(6.dp))
                }
                T(fmt(a?.durationMs?.takeIf { t.durationMs <= 0 } ?: t.durationMs), 13, p.s, mono = true)
            }
        }
    }
}

@Composable private fun Status(oa: TrackAnalysis?, ia: TrackAnalysis?, out: Track, inn: Track) {
    val p = c
    val busy = MixAnalysis.busy[out.id] == true || MixAnalysis.busy[inn.id] == true
    val msg = when {
        busy -> tr("正在分析节拍和调性…")
        oa == null || ia == null -> tr("有一首歌没法分析（在线试听、受限音源等），会按普通交叉淡化来接")
        oa.bpm <= 0 || ia.bpm <= 0 -> tr("有一首歌没测出稳定的节拍，过渡按秒计算，不对齐鼓点")
        else -> null
    }
    if (msg != null) T(msg, 12, p.s, lines = 2, modifier = Modifier.padding(top = 10.dp))
}

/** 试听：和播放页一样的 44 主色方块按钮 */
@Composable private fun PreviewBtn(m: Modifier, playing: Boolean, onClick: () -> Unit) {
    Box(m) { SquareBtn(if (playing) NIcons.pauseFill else NIcons.play, Sz.HIT, 18.dp, filled = true, onClick = onClick) }
}

@Composable private fun ParamRow(title: String, value: String, color: Color, onClick: () -> Unit) {
    val p = c
    Row(Modifier.fillMaxWidth().press(onClick = onClick).padding(vertical = 12.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.Start) {
        Box(Modifier.size(3.dp, 18.dp).background(color)); Spacer(Modifier.width(10.dp))
        T(tr(title), 15, p.k, 600, modifier = Modifier.weight(1f))
        T(trKnown(value), 14, p.s); Spacer(Modifier.width(6.dp)); NIcon(NIcons.chevronDown, 14.dp, p.s)
    }
}

private fun pickSheet(nav: cc.catsuki.nekoplay.Nav, title: String, cur: String, labels: List<String>, pick: (Int) -> Unit) {
    nav.sheet = SheetSpec(title, tr("当前：") + trKnown(cur), labels.mapIndexed { i, l -> SheetItem(l) { pick(i) } })
}

private fun barsSheet(nav: cc.catsuki.nekoplay.Nav, cur: Int, pick: (Int) -> Unit) {
    nav.sheet = SheetSpec("过渡长度", tr("当前：") + tr("%d 个小节").replace("%d", cur.toString()),
        MixStyle.BARS.map { b -> SheetItem(tr("%d 个小节").replace("%d", b.toString())) { pick(b) } })
}
