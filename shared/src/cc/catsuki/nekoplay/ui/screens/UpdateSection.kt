package cc.catsuki.nekoplay

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

/**
 * 设置 → 软件更新（直角，和设置页其他控件一致）：顶部一张状态卡（没检查 / 检查中 / 已是最新 / 有新版 / 下载中 / 校验 / 可安装 / 失败），
 * 下面是更新源（正式版 / 测试版两张卡片）和选项（启动时检查、下载线路）。
 * 以前这些挤在关于页底部几行里，检查结果只是一行小字。
 */
internal enum class UpdPhase { IDLE, CHECKING, LATEST, FOUND, CHECK_FAILED, DOWNLOADING, VERIFYING, READY, DL_FAILED }

/** 状态卡显示哪一种：在下这一版时以下载状态为准，否则看检查结果 */
internal fun updPhase(checking: Boolean, error: String?, info: Updater.Info?, dl: UpdateDownload.State?): UpdPhase {
    if (info != null && info.found && dl != null && dl.tag == info.title) {
        return when (dl) {
            is UpdateDownload.State.Running -> UpdPhase.DOWNLOADING
            is UpdateDownload.State.Verifying -> UpdPhase.VERIFYING
            is UpdateDownload.State.Ready -> UpdPhase.READY
            is UpdateDownload.State.Failed -> UpdPhase.DL_FAILED
        }
    }
    return when {
        checking -> UpdPhase.CHECKING
        error != null -> UpdPhase.CHECK_FAILED
        info == null -> UpdPhase.IDLE
        info.found -> UpdPhase.FOUND
        else -> UpdPhase.LATEST
    }
}

/** 「刚刚 / 5 分钟前 / 3 小时前 / 2 天前」；0 表示没检查过 */
internal fun updAgo(thenMs: Long, nowMs: Long): String {
    if (thenMs <= 0L) return tr("还没检查过")
    val s = ((nowMs - thenMs) / 1000).coerceAtLeast(0)
    return when {
        s < 60 -> tr("刚刚")
        s < 3600 -> tr("%d 分钟前").replace("%d", "${s / 60}")
        s < 86400 -> tr("%d 小时前").replace("%d", "${s / 3600}")
        else -> tr("%d 天前").replace("%d", "${s / 86400}")
    }
}

/** 打开更新页时没有结果就自动查一次；截图测试关掉，不联网 */
internal var updAutoCheckOnOpen = true

/** 设置首页「软件更新」一行右边的值 */
internal fun updRowValue(): String? = Updater.latest?.takeIf { it.found }?.let { tr("有新版本") + " " + it.title }

/** 正看着软件更新页（播放页没盖在上面）：新版本已经写在页里，不再另外弹窗 */
internal val Nav.onUpdatePage: Boolean get() = !player && stack.lastOrNull() == Page.SetSub("update")

internal fun LazyListScope.settingsUpdateSection(nav: Nav, scope: CoroutineScope) {
    if (Edition.store) {
        item { UpdateHero(nav, scope) }
        return
    }
    item { UpdateHero(nav, scope) }
    item { Group("CHANNEL") }
    item { ChannelPicker(scope) }
    item { Group("OPTIONS") }
    item { SwitchRow("启动时检查更新", null, Updater.autoOn) { Updater.setAuto(it) } }
    if (UpdateDownload.supported) item {
        SetLine("下载线路", null) {
            val keys = listOf(UpdateMirror.AUTO, UpdateMirror.DIRECT) + UpdateMirror.all.map { it.host }
            val labels = listOf(tr("自动"), tr("仅直连")) + UpdateMirror.all.map { it.host }
            ChipRow(labels, keys.indexOf(UpdateMirror.choice).coerceAtLeast(0)) { UpdateMirror.choose(keys[it]) }
        }
    }
}

private fun runCheck(scope: CoroutineScope) { if (!Updater.checking) scope.launch { runCatching { Updater.check() } } }

// ======================= 状态卡 =======================

@Composable private fun UpdateHero(nav: Nav, scope: CoroutineScope) {
    val p = c
    val uri = LocalUriHandler.current
    val info = Updater.latest
    val dl = info?.let { UpdateDownload.stateFor(it) }
    val phase = if (Edition.store) UpdPhase.LATEST else updPhase(Updater.checking, Updater.error, info, dl)
    LaunchedEffect(Unit) { if (updAutoCheckOnOpen && Edition.selfUpdate && Updater.latest == null && Updater.error == null) runCheck(scope) }
    val open: (String) -> Unit = { u -> runCatching { uri.openUri(u) }.onFailure { nav.toast = "打不开浏览器" } }
    val next = info?.takeIf { it.found && phase >= UpdPhase.FOUND && phase != UpdPhase.CHECK_FAILED }
    Box(Modifier.fillMaxWidth().padding(top = 10.dp).background(p.k.copy(alpha = PRINT_CARD)).animateContentSize(Motion.standard())) {
    UpdateArt(if (next != null) next.commit else BuildMeta.COMMIT, printCard(), UPD_ART)
    Column(Modifier.fillMaxWidth().padding(18.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            PhaseBadge(phase)
            if (Edition.selfUpdate) { Spacer(Modifier.width(8.dp)); ChannelBadge() }
        }
        Spacer(Modifier.height(if (Screen.wide) 40.dp else UPD_ART - 66.dp))
        T(tr(if (Edition.store) "由 Microsoft Store 更新" else phaseTitle(phase)), Fs.HERO, p.k, 800, lines = 2, modifier = updTextWidth())
        Spacer(Modifier.height(10.dp))
        VersionLines(next, updTextWidth())
        if (Screen.wide) Spacer(Modifier.height(if (next == null) 44.dp else 12.dp))
        when (phase) {
            UpdPhase.IDLE -> {
                MetaLine(tr("上次检查") + " · " + updAgo(Updater.lastAt, System.currentTimeMillis()))
                Spacer(Modifier.height(16.dp))
                PrimaryBar("检查更新", NIcons.cloud, Modifier.fillMaxWidth()) { runCheck(scope) }
            }
            UpdPhase.CHECKING -> { Spacer(Modifier.height(18.dp)); SweepBar() }
            UpdPhase.LATEST -> {
                if (Edition.store) MetaLine(tr("此版本由 Microsoft Store 自动更新"))
                else Row(Modifier.fillMaxWidth().padding(top = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                    T(tr("上次检查") + " · " + updAgo(Updater.lastAt, System.currentTimeMillis()), 12, p.s, modifier = Modifier.weight(1f))
                    SmallBtn("重新检查", hit = false) { runCheck(scope) }
                }
            }
            UpdPhase.CHECK_FAILED -> {
                T(tr(Updater.error.orEmpty()), 13, p.bad, lines = 3, lh = 1.45f, modifier = Modifier.padding(top = 10.dp))
                Spacer(Modifier.height(16.dp))
                PrimaryBar("重试", NIcons.cloud, Modifier.fillMaxWidth()) { runCheck(scope) }
            }
            else -> if (info != null) {
                Spacer(Modifier.height(14.dp))
                UpdateNotes(info.notes, if (phase == UpdPhase.FOUND) 200 else 110)
                Spacer(Modifier.height(14.dp))
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    UpdateActions(info) { open(it) }
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlineBtn("查看详情", Btn.M, modifier = Modifier.weight(1f)) { open(info.page) }
                        if (phase == UpdPhase.DL_FAILED) OutlineBtn("用浏览器下载", Btn.M, modifier = Modifier.weight(1f)) { open(info.url ?: info.page) }
                        else if (phase == UpdPhase.FOUND) OutlineBtn("跳过此版本", Btn.M, modifier = Modifier.weight(1f)) { Updater.skip(info.title); nav.toast = "已跳过 ${info.title}" }
                    }
                }
            }
        }
    }
    }
}

private fun phaseTitle(ph: UpdPhase) = when (ph) {
    UpdPhase.IDLE -> "检查更新"
    UpdPhase.CHECKING -> "正在检查更新"
    UpdPhase.LATEST -> "已是最新版本"
    UpdPhase.FOUND -> "发现新版本"
    UpdPhase.CHECK_FAILED -> "检查更新失败"
    UpdPhase.DOWNLOADING -> "正在下载更新"
    UpdPhase.VERIFYING -> "正在校验安装包"
    UpdPhase.READY -> "更新已准备好"
    UpdPhase.DL_FAILED -> "下载没有完成"
}

/** 左上角的状态小标：有新版 / 下载相关用主题色，失败用红色，其余用浅底 */
@Composable internal fun PhaseBadge(ph: UpdPhase) {
    val p = c
    val (label, strong) = when (ph) {
        UpdPhase.IDLE -> "UPDATE" to false
        UpdPhase.CHECKING -> "CHECKING" to false
        UpdPhase.LATEST -> "UP TO DATE" to false
        UpdPhase.FOUND -> "NEW" to true
        UpdPhase.DOWNLOADING -> "DOWNLOADING" to true
        UpdPhase.VERIFYING -> "VERIFYING" to true
        UpdPhase.READY -> "READY" to true
        UpdPhase.CHECK_FAILED, UpdPhase.DL_FAILED -> "FAILED" to true
    }
    val failed = ph == UpdPhase.CHECK_FAILED || ph == UpdPhase.DL_FAILED
    val bg by animateColorAsState(if (failed) p.bad else if (strong) p.p else p.k.copy(alpha = .1f), Motion.standard(), label = "updBadge")
    val fg = if (strong) Color.White else p.k
    // 下面可能是头图，先垫一层底色
    Row(Modifier.background(p.page).background(bg).padding(horizontal = 9.dp, vertical = 5.dp), verticalAlignment = Alignment.CenterVertically) {
        val live = ph == UpdPhase.CHECKING || ph == UpdPhase.FOUND || ph == UpdPhase.DOWNLOADING || ph == UpdPhase.VERIFYING
        val pulse = if (live && !AnimStyle.off) {
            rememberInfiniteTransition(label = "updDot").animateFloat(.35f, 1f, infiniteRepeatable(tween(950, easing = FastOutSlowInEasing), RepeatMode.Reverse), label = "a")
        } else null
        Box(Modifier.size(6.dp).graphicsLayer { alpha = pulse?.value ?: 1f }.background(if (ph == UpdPhase.LATEST) p.p else fg, CircleShape))
        Spacer(Modifier.width(6.dp))
        T(label, 11, fg, 800, mono = true, ls = .06f)
    }
}

/** 头图高度：手机铺满卡片宽度向下消失，宽屏是右上角的一块正方形向左消失 */
private val UPD_ART = 264.dp

/** 文字别压到宽屏右边那块图上 */
private fun updTextWidth(): Modifier = if (Screen.wide) Modifier.fillMaxWidth(.56f) else Modifier.fillMaxWidth()

/** 状态卡、弹窗的头图：这一版的热力图放大，边缘用像素点消失进 [paper] */
@Composable internal fun BoxScope.UpdateArt(commit: String?, paper: Color, h: Dp, side: Boolean = Screen.wide) =
    if (side) VersionPrintArt(commit, PixelFade.Edges(down = .34f, left = .72f), paper, Modifier.align(Alignment.TopEnd).size(h))
    else VersionPrintArt(commit, PixelFade.Edges(down = .7f), paper, Modifier.fillMaxWidth().height(h))

/** 更新源小标；压在头图上，自带底色才看得清 */
@Composable internal fun ChannelBadge() = Box(Modifier.background(c.page).padding(horizontal = 9.dp, vertical = 5.dp)) {
    T(if (Updater.nightly) "BETA" else "STABLE", 11, c.k, 700, mono = true, ls = .12f)
}

/** 头图下面的版本文字：有新版时是新版本号，本机这一版带一张小热力图放在下面；没有就只写本机这一版 */
@Composable internal fun VersionLines(next: Updater.Info?, modifier: Modifier = Modifier) {
    val p = c
    val mine = "v$APP_VERSION"
    Column(modifier) {
        T(next?.title ?: mine, 16, if (next != null) p.p else p.k, 800, mono = true, lines = 2, lh = 1.35f)
        VersionPrint.key(if (next != null) next.commit else BuildMeta.COMMIT)?.let { T(it, 12, p.s, mono = true, modifier = Modifier.padding(top = 2.dp)) }
        if (next != null) Row(Modifier.padding(top = 14.dp), verticalAlignment = Alignment.CenterVertically) {
            VersionPrintView(BuildMeta.COMMIT, 40.dp)
            Spacer(Modifier.width(12.dp))
            Column {
                T(tr("当前版本"), 12, p.s, 700)
                T(mine + (VersionPrint.key(BuildMeta.COMMIT)?.let { " · $it" } ?: ""), 13, p.k, 700, mono = true, modifier = Modifier.padding(top = 2.dp))
            }
        }
    }
}

@Composable private fun MetaLine(text: String) = T(text, 12, c.s, lines = 2, modifier = Modifier.padding(top = 10.dp))

/** 更新内容：浅底方块，长了在框里滚；Release 说明里的「## 标题」加粗显示，「- / *」列表换成圆点 */
@Composable internal fun UpdateNotes(notes: String, maxH: Int) {
    val p = c
    Column(Modifier.fillMaxWidth()) {
        T(tr("更新内容"), 12, p.s, 700, modifier = Modifier.padding(bottom = 6.dp))
        Column(Modifier.fillMaxWidth().heightIn(min = 48.dp, max = maxH.dp).background(p.k.copy(alpha = .05f))
            .verticalScroll(rememberScrollState()).padding(12.dp)) {
            val lines = noteLines(notes.ifBlank { tr("包含新功能与稳定性修复，建议更新体验。") })
            lines.forEachIndexed { i, (head, text) ->
                if (head) T(text, 13, p.k, 800, lines = 2, modifier = Modifier.padding(top = if (i == 0) 0.dp else 8.dp, bottom = 2.dp))
                else T(text, 13, p.k, lines = 6, lh = 1.55f)
            }
        }
    }
}

/** Release 说明逐行整理：(是不是标题, 文字)；空行去掉，**粗体** 和反引号只留文字 */
internal fun noteLines(md: String): List<Pair<Boolean, String>> = md.lines().map { it.trim() }.filter { it.isNotEmpty() }.map { l ->
    val plain = { s: String -> s.replace("**", "").replace("`", "") }
    when {
        l.startsWith("#") -> true to plain(l.trimStart('#').trim())
        l.startsWith("- ") || l.startsWith("* ") -> false to "• " + plain(l.drop(2))
        else -> false to plain(l)
    }
}

/** 检查中：一段主题色在细轨道里来回扫 */
@Composable private fun SweepBar() {
    val p = c
    val x = if (AnimStyle.off) null else rememberInfiniteTransition(label = "updSweep").animateFloat(0f, 1f, infiniteRepeatable(tween(1100, easing = LinearEasing)), label = "x")
    Box(Modifier.fillMaxWidth().height(6.dp).background(p.k.copy(alpha = .1f)).drawBehind {
        val seg = size.width * .32f
        val pos = (x?.value ?: .34f) * (size.width + seg) - seg
        drawRect(p.p, Offset(pos.coerceAtLeast(0f), 0f), Size((pos + seg).coerceAtMost(size.width) - pos.coerceAtLeast(0f), size.height))
    })
}

// ======================= 更新源 =======================

@Composable private fun ChannelPicker(scope: CoroutineScope) {
    Row(Modifier.fillMaxWidth().padding(bottom = 4.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        ChannelCard("正式版", "STABLE", NIcons.shield, !Updater.nightly, Modifier.weight(1f)) { pickChannel(false, scope) }
        ChannelCard("测试版", "BETA", NIcons.code, Updater.nightly, Modifier.weight(1f)) { pickChannel(true, scope) }
    }
}

/** 换了源就清掉旧结果并马上按新源查一次 */
private fun pickChannel(beta: Boolean, scope: CoroutineScope) {
    if (beta == Updater.nightly) return
    Updater.useNightly(beta)
    if (updAutoCheckOnOpen) runCheck(scope)
}

@Composable private fun ChannelCard(title: String, tag: String, icon: String, on: Boolean, modifier: Modifier, onClick: () -> Unit) {
    val p = c
    val bg by animateColorAsState(if (on) p.p.copy(alpha = .1f) else p.k.copy(alpha = .04f), Motion.standard(), label = "chBg")
    Column(modifier.height(104.dp).press(.97f, onClick = onClick).background(bg).border(if (on) 2.dp else 1.dp, if (on) p.p else p.l2).padding(14.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            NIcon(icon, 20.dp, if (on) p.p else p.s)
            Spacer(Modifier.weight(1f))
            Box(Modifier.size(18.dp).border(if (on) 5.dp else 1.5.dp, if (on) p.p else p.l3, CircleShape))
        }
        Spacer(Modifier.weight(1f))
        T(tr(title), 17, if (on) p.p else p.k, 800)
        T(tag, 11, p.s, 700, mono = true, ls = .12f)
    }
}
