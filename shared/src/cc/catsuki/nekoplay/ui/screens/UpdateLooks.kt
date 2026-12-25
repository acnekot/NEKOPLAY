package cc.catsuki.nekoplay

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/** 更新界面的几套样子：[ART] 热力图放大当头图、边缘用像素点消失；[PAIR] 新旧两版的小热力图对照；[BIRD] 热力图的格子排成一只金丝雀 */
internal enum class UpdLook(val shape: PrintShape = PrintShape.SQUARE) { ART, PAIR, BIRD(PrintShape.CANARY) }

/** 选「跟随频道」时哪个频道用哪套，要对调只改这里 */
private val STABLE_LOOK = UpdLook.ART
private val BETA_LOOK = UpdLook.PAIR
private val CANARY_LOOK = UpdLook.BIRD

/** 设置 → 软件更新 →「更新界面样式」的选项，顺序就是 [UiPref.updLook] 的值 */
internal val UPD_LOOKS = listOf("跟随频道", "大热力图", "新旧对照", "金丝雀")

/** 手动固定了就用固定的那套；跟随频道时，有新版本看新版本是哪个频道的，没有就看现在选的频道 */
internal fun updLook(next: Updater.Info?): UpdLook {
    when (UiPref.updLook) { 1 -> return UpdLook.ART; 2 -> return UpdLook.PAIR; 3 -> return UpdLook.BIRD }
    val title = next?.title?.lowercase()
    val on = when {
        title == null -> if (Edition.store) UpdChannel.STABLE else Updater.channel
        "canary" in title -> UpdChannel.CANARY
        "nightly" in title -> UpdChannel.BETA
        else -> UpdChannel.STABLE
    }
    return when (on) { UpdChannel.STABLE -> STABLE_LOOK; UpdChannel.BETA -> BETA_LOOK; UpdChannel.CANARY -> CANARY_LOOK }
}

// ======================= 头图 =======================

/** 头图高度：手机铺满卡片宽度向下消失，宽屏是右上角的一块正方形向左消失 */
internal val UPD_ART = 264.dp

/** 文字别压到宽屏右边那块图上 */
private fun updTextWidth(): Modifier = if (Screen.wide) Modifier.fillMaxWidth(.56f) else Modifier.fillMaxWidth()

/** 状态卡、弹窗的头图：这一版的热力图放大，边缘用像素点消失进 [paper] */
@Composable internal fun BoxScope.UpdateArt(commit: String?, paper: Color, h: Dp, side: Boolean = Screen.wide) =
    if (side) VersionPrintArt(commit, PixelFade.Edges(down = .34f, left = .72f), paper, Modifier.align(Alignment.TopEnd).size(h))
    else VersionPrintArt(commit, PixelFade.Edges(down = .7f), paper, Modifier.fillMaxWidth().height(h))

/** 更新源小标；压在头图上，自带底色才看得清 */
@Composable internal fun ChannelBadge() = Box(Modifier.background(c.page).padding(horizontal = 9.dp, vertical = 5.dp)) {
    T(Updater.channel.badge, 11, c.k, 700, mono = true, ls = .12f)
}

/** 状态和更新源两个小标；字放大到一行放不下时换行 */
@Composable internal fun HeadBadges(phase: UpdPhase, modifier: Modifier = Modifier) =
    FlowRow(modifier, horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        PhaseBadge(phase)
        if (Edition.selfUpdate) ChannelBadge()
    }

@Composable internal fun ArtHead(phase: UpdPhase, title: String, next: Updater.Info?) {
    HeadBadges(phase)
    Spacer(Modifier.height(if (Screen.wide) 40.dp else UPD_ART - 66.dp))
    T(title, Fs.HERO, c.k, 800, lines = 2, modifier = updTextWidth())
    Spacer(Modifier.height(10.dp))
    VersionLines(UpdLook.ART, next, updTextWidth())
    if (Screen.wide) Spacer(Modifier.height(if (next == null) 70.dp else 12.dp))
}

/** 金丝雀是完整的一只，自己占一块地方，不垫在文字下面：手机排在小标下面，宽屏排在文字右边 */
@Composable internal fun ColumnScope.BirdHead(phase: UpdPhase, title: String, next: Updater.Info?, commit: String?) {
    if (Screen.wide) Row {
        Column(Modifier.weight(1f)) {
            HeadBadges(phase)
            Spacer(Modifier.height(40.dp))
            T(title, Fs.HERO, c.k, 800, lines = 2)
            Spacer(Modifier.height(10.dp))
            VersionLines(UpdLook.BIRD, next)
        }
        Bird(commit, 200.dp, Modifier.padding(horizontal = 16.dp).align(Alignment.CenterVertically))
    } else {
        HeadBadges(phase)
        Bird(commit, 164.dp, Modifier.padding(vertical = 10.dp).align(Alignment.CenterHorizontally))
        T(title, Fs.HERO, c.k, 800, lines = 2)
        Spacer(Modifier.height(10.dp))
        VersionLines(UpdLook.BIRD, next)
    }
}

@Composable internal fun Bird(commit: String?, size: Dp, modifier: Modifier = Modifier) = VersionPrintView(commit, size, modifier, PrintShape.CANARY)

/** 头图下面的版本文字：有新版时是新版本号，本机这一版带一张小热力图放在下面；没有就只写本机这一版 */
@Composable internal fun VersionLines(look: UpdLook, next: Updater.Info?, modifier: Modifier = Modifier) {
    val p = c
    val mine = "v$APP_VERSION"
    Column(modifier) {
        T(next?.title ?: mine, 16, if (next != null) p.p else p.k, 800, mono = true, lines = 2, lh = 1.35f)
        VersionPrint.key(if (next != null) next.commit else BuildMeta.COMMIT)?.let { T(it, 12, p.s, mono = true, modifier = Modifier.padding(top = 2.dp)) }
        if (next != null) Row(Modifier.padding(top = 14.dp), verticalAlignment = Alignment.CenterVertically) {
            VersionPrintView(BuildMeta.COMMIT, 40.dp, shape = look.shape)
            Spacer(Modifier.width(12.dp))
            Column {
                T(tr("当前版本"), 12, p.s, 700)
                T(mine + (VersionPrint.key(BuildMeta.COMMIT)?.let { " · $it" } ?: ""), 13, p.k, 700, mono = true, modifier = Modifier.padding(top = 2.dp))
            }
        }
    }
}

/** Canary 的测试结果：一个色点加几个字；别的更新源没有这一行。没有新版时只在说的就是本机这一版时显示 */
@Composable internal fun CheckLine(info: Updater.Info?, modifier: Modifier = Modifier) {
    val k = info?.check ?: return
    if (!info.found && VersionPrint.key(info.commit) != VersionPrint.key(BuildMeta.COMMIT)) return
    val p = c
    val color = when (k) { UpdCheck.PASS -> p.p; UpdCheck.FAIL -> p.bad; else -> p.s }
    Row(modifier, verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(8.dp).background(color, CircleShape))
        Spacer(Modifier.width(8.dp))
        T(tr(k.label), 13, color, 700)
    }
}

// ======================= 对照 =======================

@Composable internal fun PairHead(phase: UpdPhase, title: String, next: Updater.Info?) {
    val p = c
    Row(verticalAlignment = Alignment.CenterVertically) {
        PhaseBadge(phase)
        Spacer(Modifier.weight(1f))
        if (Edition.selfUpdate) T(Updater.channel.badge, 11, p.s, 700, mono = true, ls = .12f)
    }
    Spacer(Modifier.height(16.dp))
    T(title, 22, p.k, 800, lines = 2)
    Spacer(Modifier.height(14.dp))
    VersionPair(next, Screen.wide)
}

/** 版本和各自的热力图：手机上新的在上、大一号；[side] 时「本机 → 新版」并排；没有新版只画本机这一版 */
@Composable internal fun VersionPair(next: Updater.Info?, side: Boolean) {
    val mine: @Composable (Boolean, Modifier) -> Unit = { big, m -> PrintBlock("当前版本", "v$APP_VERSION", BuildMeta.COMMIT, big, m) }
    when {
        next == null -> mine(true, Modifier)
        side -> Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(18.dp)) {
            mine(true, Modifier.weight(1f, fill = false))
            T("→", 18, c.s, 700, mono = true)
            PrintBlock("新版本", next.title, next.commit, true, Modifier.weight(1f, fill = false), accent = true)
        }
        else -> Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            PrintBlock("新版本", next.title, next.commit, true, accent = true)
            mine(false, Modifier)
        }
    }
}

/** 一个版本：左边热力图，右边版本号和提交号 */
@Composable private fun PrintBlock(label: String, name: String, commit: String?, big: Boolean, modifier: Modifier = Modifier, accent: Boolean = false) {
    val p = c
    Row(modifier, verticalAlignment = Alignment.CenterVertically) {
        VersionPrintView(commit, if (big) 96.dp else 48.dp)
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f, fill = false)) {
            T(tr(label), 12, p.s, 700)
            T(name, 14, if (accent) p.p else p.k, 800, mono = true, lines = 2, lh = 1.35f, modifier = Modifier.padding(top = 2.dp))
            VersionPrint.key(commit)?.let { T(it, 12, p.s, mono = true, modifier = Modifier.padding(top = 2.dp)) }
        }
    }
}
