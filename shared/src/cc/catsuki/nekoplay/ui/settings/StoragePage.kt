package cc.catsuki.nekoplay.ui.settings

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Easing
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import cc.catsuki.nekoplay.Anim
import cc.catsuki.nekoplay.AppPart
import cc.catsuki.nekoplay.AppUsageScan
import cc.catsuki.nekoplay.AnimStyle
import cc.catsuki.nekoplay.Downloads
import cc.catsuki.nekoplay.Engine
import cc.catsuki.nekoplay.Features
import cc.catsuki.nekoplay.Fs
import cc.catsuki.nekoplay.LocalNav
import cc.catsuki.nekoplay.LocalRowSubs
import cc.catsuki.nekoplay.Page
import cc.catsuki.nekoplay.Plat
import cc.catsuki.nekoplay.Rule
import cc.catsuki.nekoplay.SmoothBezierEasing
import cc.catsuki.nekoplay.StorageCalc
import cc.catsuki.nekoplay.StorageReveal
import cc.catsuki.nekoplay.StorageSummary
import cc.catsuki.nekoplay.T
import cc.catsuki.nekoplay.Tag
import cc.catsuki.nekoplay.c
import cc.catsuki.nekoplay.nb
import cc.catsuki.nekoplay.press
import cc.catsuki.nekoplay.tr
import coil3.SingletonImageLoader
import coil3.compose.LocalPlatformContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private val RING_OTHER_USED = Color(0xFFFFA500)

/** 应用内各分类的颜色；歌曲缓存跟主题强调色，其余固定，深浅色下都看得清 */
private fun partColor(part: AppPart, accent: Color): Color = when (part) {
    AppPart.AUDIO -> accent
    AppPart.IMAGE -> Color(0xFF29B6F6)
    AppPart.OTHER_CACHE -> Color(0xFF90A4AE)
    AppPart.DOWNLOAD -> RING_OTHER_USED
    AppPart.LIBRARY -> Color(0xFF66BB6A)
    AppPart.PLUGIN -> Color(0xFFAB47BC)
    AppPart.MIX -> Color(0xFFEC407A)
    AppPart.SKIN -> Color(0xFF26A69A)
    AppPart.SETTINGS -> Color(0xFFFFCA28)
    AppPart.LOG -> Color(0xFFEF5350)
}

/** 测试用：直接给出统计结果，不走真实目录 */
internal var storageScanOverride: (() -> Pair<StorageSummary, Map<AppPart, Long>>)? = null

/** 进入动效默认曲线：和启动页、自定义曲线默认值同一条（0.22, 1, 0.36, 1），前段快、尾段长 */
private val RevealEase = SmoothBezierEasing(0.22f, 1f, 0.36f, 1f)

/** 用户选了线性、自定义曲线或装了动效插件时跟随全局曲线，其余用 RevealEase */
private val revealEasing: Easing
    get() = if (AnimStyle.pluginProfile != null || AnimStyle.style == 2 || AnimStyle.style == 4) AnimStyle.activeEasing else RevealEase

/** 基准时长按全局动效速率档位缩放 */
private fun revealMs(base: Int) = (base / Anim.f).toInt().coerceAtLeast(1)

private const val ENTER_MS = 640       // 各区块错峰淡入上移的总时间线
private const val ENTER_SPAN = .55f    // 每个区块占时间线的比例
private const val SWEEP_MS = 960       // 环形图各段从 0 扫到实际占比
private const val ROLL_MS = 820        // 数字滚动
private const val REFRESH_MS = 520     // 清理后环形图刷新
private const val SWITCH_MS = 620      // 整机 / 应用内两种视图切换
private const val BLOCKS = 4           // 环形图、数据缓存卡、音乐下载卡、说明

@Composable
fun StoragePage(startAppView: Boolean = false) {
    val nav = LocalNav.current
    val p = c
    val scope = rememberCoroutineScope()
    val loader = SingletonImageLoader.get(LocalPlatformContext.current)
    val dlItems by Downloads.items.collectAsState()
    var refreshTick by remember { mutableIntStateOf(0) }
    // 第一次统计完成前为 null，界面显示占位；之后清理缓存再统计时保留旧值，数字从旧值平滑滚到新值
    var summary by remember { mutableStateOf<StorageSummary?>(null) }
    // 应用内各分类占用：要遍历整个应用目录，比上面的总览慢，单独算、晚一点到
    var usage by remember { mutableStateOf<Map<AppPart, Long>?>(null) }
    // 轻点环形图在「整机」和「应用内」两种视图间切换
    var appView by remember { mutableStateOf(startAppView) }

    LaunchedEffect(refreshTick, dlItems.size) {
        storageScanOverride?.let { f -> val (sm, us) = f(); summary = sm; usage = us; return@LaunchedEffect }
        summary = withContext(Dispatchers.IO) {
            val audioBytes = runCatching { Engine.cacheBytes() }.getOrDefault(0L)
            val imgBytes = runCatching { loader.diskCache?.size ?: 0L }.getOrDefault(0L)
            val dlBytes = dlItems.sumOf { it.bytes }
            val dev = Plat.impl.storageStats()
            StorageCalc.summarize(audioBytes + imgBytes, dlBytes, dev)
        }
        val dlBytes = summary?.downloadBytes ?: 0L
        usage = withContext(Dispatchers.IO) {
            val pl = Plat.impl
            AppUsageScan.scan(pl.filesDir, pl.cacheDir, runCatching { pl.appDataExtras() }.getOrDefault(emptyList()),
                runCatching { pl.downloadDir() }.getOrNull(), dlBytes)
        }
    }

    // 进入：环形图、两张卡片、说明依次淡入上移（动效关闭时直接到位）
    val enter = remember { Animatable(if (AnimStyle.off) 1f else 0f) }
    LaunchedEffect(Unit) {
        if (AnimStyle.off) enter.snapTo(1f)
        else enter.animateTo(1f, tween(revealMs(ENTER_MS), easing = LinearEasing))
    }
    val risePx = with(LocalDensity.current) { 18.dp.toPx() }
    val enterAt = { i: Int -> revealEasing.transform(StorageReveal.stagger(enter.value, i, BLOCKS, ENTER_SPAN)) }

    LazyColumn(
        Modifier.fillMaxSize(),
        contentPadding = PaddingValues(18.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        item {
            Column {
                Tag("STORAGE")
                Spacer(Modifier.height(4.dp))
                T(tr("存储空间管理"), Fs.HERO, w = 800, lh = 1.3f)
                Spacer(Modifier.height(10.dp))
                Rule()
            }
        }

        item {
            Column(
                Modifier.fillMaxWidth().enterRise(risePx) { enterAt(0) }.padding(vertical = 8.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                StorageRing(summary, usage, appView, p.p, p.l3) { appView = !appView }
                Spacer(Modifier.height(14.dp))
                ViewDots(appView)
                Spacer(Modifier.height(14.dp))
                AnimatedContent(
                    appView,
                    Modifier.fillMaxWidth(),
                    transitionSpec = {
                        if (AnimStyle.off) fadeIn(snap()) togetherWith fadeOut(snap()) using SizeTransform(clip = false) { _, _ -> snap() }
                        else fadeIn(tween(revealMs(SWITCH_MS / 2), delayMillis = revealMs(SWITCH_MS / 4))) togetherWith
                            fadeOut(tween(revealMs(SWITCH_MS / 3))) using
                            SizeTransform(clip = false) { _, _ -> tween(revealMs(SWITCH_MS), easing = revealEasing) }
                    },
                    label = "storageLegend",
                ) { app ->
                    if (app) AppLegend(usage, p.p)
                    else Row(
                        Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceEvenly,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        LegendDot(p.p, tr("音乐已用空间"))
                        LegendDot(RING_OTHER_USED, tr("设备已用空间"))
                        LegendDot(p.l3, tr("设备可用空间"))
                    }
                }
            }
        }

        item {
            StorageCard(
                modifier = Modifier.enterRise(risePx) { enterAt(1) },
                title = tr("数据缓存"),
                bytes = summary?.cacheBytes,
                desc = tr("缓存是使用音乐中产生的临时数据，清理缓存不影响音乐的正常使用"),
                actionLabel = tr("清理"),
                primaryAction = true,
            ) {
                scope.launch {
                    withContext(Dispatchers.IO) {
                        Engine.clearCache()
                        loader.memoryCache?.clear()
                        loader.diskCache?.clear()
                    }
                    refreshTick++
                    nav.toast = "已清理数据缓存"
                }
            }
        }

        if (Features.on("dl")) {
            item {
                StorageCard(
                    modifier = Modifier.enterRise(risePx) { enterAt(2) },
                    title = tr("音乐下载"),
                    bytes = summary?.downloadBytes,
                    desc = tr("音乐下载是指在音乐下载目录中的单曲、声音等文件，清理请谨慎"),
                    actionLabel = tr("管理"),
                    primaryAction = false,
                ) {
                    nav.push(Page.DlList)
                }
            }
        }

        item {
            Column(Modifier.fillMaxWidth().enterRise(risePx) { enterAt(3) }.padding(top = 4.dp)) {
                T(tr("已用空间说明："), 12, p.s, w = 700)
                Spacer(Modifier.height(4.dp))
                T(
                    tr("受系统限制，仅统计应用的音乐缓存、音乐下载等数据的占用空间"),
                    12,
                    p.s,
                    lines = 4,
                    lh = 1.5f,
                )
            }
        }
    }
}

/** 淡入 + 上移；进度在绘制层读取，动画期间不触发重组 */
private fun Modifier.enterRise(risePx: Float, progress: () -> Float): Modifier = graphicsLayer {
    val v = progress()
    alpha = v.coerceIn(0f, 1f)
    translationY = (1f - v) * risePx
}

/**
 * 数字滚动：第一次显示从 0 滚到 [target]；之后 target 变化（如清理缓存）从当前显示的值滚到新值。
 * 动效关闭时直接显示目标值。
 */
@Composable
private fun rollingBytes(target: Long, durationMs: Int = ROLL_MS): Long {
    val off = AnimStyle.off
    val prog = remember { Animatable(if (off) 1f else 0f) }
    var from by remember { mutableLongStateOf(0L) }
    var to by remember { mutableLongStateOf(target) }
    LaunchedEffect(target) {
        val shown = StorageReveal.lerpLong(from, to, prog.value)
        from = shown
        to = target
        if (AnimStyle.off || shown == target) prog.snapTo(1f)
        else {
            prog.snapTo(0f)
            prog.animateTo(1f, tween(revealMs(durationMs), easing = revealEasing))
        }
    }
    return StorageReveal.lerpLong(from, to, prog.value)
}

/** 统计中的占位：和首页预载框架同款的淡色块，缓慢呼吸（动效关闭时静止） */
@Composable
private fun placeholderAlpha(): Float {
    if (AnimStyle.off) return .7f
    val t = rememberInfiniteTransition(label = "storagePh")
    val a by t.animateFloat(
        .45f, 1f,
        infiniteRepeatable(tween(revealMs(900), easing = FastOutSlowInEasing), RepeatMode.Reverse),
        label = "storagePhA",
    )
    return a
}

@Composable
private fun PlaceholderBar(width: Dp, height: Dp, alpha: Float) {
    Box(Modifier.width(width).height(height).graphicsLayer { this.alpha = alpha }.background(c.k.copy(alpha = .10f)))
}

/** 在环上 [lo, hi]（0..1，从正上方顺时针）范围内画一组首尾相接的弧段，超出范围的部分裁掉 */
private fun DrawScope.drawSegments(
    segs: List<Pair<Color, Float>>,
    lo: Float,
    hi: Float,
    topLeft: Offset,
    arcSize: Size,
    stroke: Stroke,
) {
    if (hi <= lo) return
    var at = 0f
    for ((color, frac) in segs) {
        if (frac <= 0f) continue
        val s0 = maxOf(at, lo)
        val s1 = minOf(at + frac, hi)
        if (s1 > s0) drawArc(color, -90f + s0 * 360f, (s1 - s0) * 360f, false, topLeft, arcSize, style = stroke)
        at += frac
    }
}

@Composable
private fun StorageRing(
    summary: StorageSummary?,
    usage: Map<AppPart, Long>?,
    appView: Boolean,
    appColor: Color,
    availColor: Color,
    onToggle: () -> Unit,
) {
    val p = c
    val loaded = summary != null
    val phAlpha = if (loaded && (!appView || usage != null)) 1f else placeholderAlpha()

    // 首次拿到统计后，三段依次从 0 扫出来；之后的刷新由下面的 animateFloatAsState 平滑过渡
    val sweep = remember { Animatable(if (AnimStyle.off) 1f else 0f) }
    LaunchedEffect(loaded) {
        if (!loaded) return@LaunchedEffect
        if (AnimStyle.off) sweep.snapTo(1f)
        else sweep.animateTo(1f, tween(revealMs(SWEEP_MS), easing = LinearEasing))
    }
    val (appT, otherT, availT) = remember(summary) {
        summary?.let { StorageCalc.ringFractions(it) } ?: Triple(0f, 0f, 0f)
    }
    val refreshSpec = if (AnimStyle.off) snap<Float>() else tween(revealMs(REFRESH_MS), easing = revealEasing)
    // 统计到之前目标就是 0，首次到值时 sweep 还在 0，不会和扫入叠加出跳变
    val appF by animateFloatAsState(appT, if (sweep.value < 1f) snap<Float>() else refreshSpec, label = "ringApp")
    val otherF by animateFloatAsState(otherT, if (sweep.value < 1f) snap<Float>() else refreshSpec, label = "ringOther")
    val availF by animateFloatAsState(availT, if (sweep.value < 1f) snap<Float>() else refreshSpec, label = "ringAvail")

    // 应用内各分类：分类固定、顺序固定，每段各自平滑过渡（第一次到值从 0 长出来）
    val partT = remember(usage) { usage?.let { AppUsageScan.fractions(it) } }
    val partF = AppPart.entries.map { part ->
        val v by animateFloatAsState(partT?.get(part) ?: 0f, refreshSpec, label = "ringPart")
        part to v
    }
    // 视图切换：应用内的弧段从正上方顺时针扫过来盖住整机视图，切回时反向收起
    val mode by animateFloatAsState(
        if (appView) 1f else 0f,
        if (AnimStyle.off) snap() else tween(revealMs(SWITCH_MS), easing = revealEasing),
        label = "ringMode",
    )
    val appTotal = usage?.let { AppUsageScan.total(it) }

    Box(
        Modifier.size(210.dp).press(.97f, true, onClick = onToggle),
        contentAlignment = Alignment.Center,
    ) {
        Canvas(Modifier.fillMaxSize()) {
            val strokePx = 15.dp.toPx()
            val inset = strokePx / 2f
            val arcSize = Size(size.width - strokePx, size.height - strokePx)
            val topLeft = Offset(inset, inset)
            val stroke = Stroke(width = strokePx, cap = StrokeCap.Butt)

            // 底轨：统计中呼吸，扫入时作为还没扫到的部分
            drawArc(availColor.copy(alpha = .35f * phAlpha), 0f, 360f, false, topLeft, arcSize, style = stroke)
            if (!loaded) return@Canvas

            val sv = sweep.value
            val seg = { i: Int -> revealEasing.transform(StorageReveal.stagger(sv, i, 3, .6f)) }
            val device = listOf(
                availColor to availF * seg(0),
                RING_OTHER_USED to otherF * seg(1),
                appColor to appF * seg(2),
            )
            // 整机视图：扫入阶段各段还没长满时总和不到 1，直接按原样画；被应用内视图盖住的部分裁掉
            drawSegments(device, mode, 1f, topLeft, arcSize, stroke)
            if (mode > 0f) {
                val parts = partF.map { (part, f) -> partColor(part, appColor) to f }
                drawSegments(parts, 0f, mode, topLeft, arcSize, stroke)
            }
        }
        // 中间的文字：前半程淡出旧视图，后半程淡入新视图，不会叠在一起
        Box(contentAlignment = Alignment.Center) {
            Column(
                Modifier.graphicsLayer { alpha = (1f - mode * 2f).coerceIn(0f, 1f) },
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                T(tr("音乐已用空间"), 12, p.s, w = 600)
                Spacer(Modifier.height(4.dp))
                if (summary == null) {
                    Spacer(Modifier.height(4.dp))
                    PlaceholderBar(96.dp, 24.dp, phAlpha)
                    Spacer(Modifier.height(8.dp))
                    PlaceholderBar(120.dp, 10.dp, phAlpha)
                } else {
                    val app = rollingBytes(summary.appUsed)
                    T(StorageCalc.formatBytes(app), 26, p.k, w = 800, mono = true)
                    if (summary.deviceTotal > 0L) {
                        Spacer(Modifier.height(4.dp))
                        T(
                            "${tr("占用设备")} ${StorageCalc.percentText(app, summary.deviceTotal)} ${tr("存储空间")}",
                            11,
                            p.s,
                        )
                    }
                }
            }
            if (mode > 0f) Column(
                Modifier.graphicsLayer { alpha = (mode * 2f - 1f).coerceIn(0f, 1f) },
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                T(tr("应用内占用"), 12, p.s, w = 600)
                Spacer(Modifier.height(4.dp))
                if (appTotal == null) {
                    Spacer(Modifier.height(4.dp))
                    PlaceholderBar(96.dp, 24.dp, phAlpha)
                    Spacer(Modifier.height(8.dp))
                    PlaceholderBar(120.dp, 10.dp, phAlpha)
                } else {
                    val total = rollingBytes(appTotal)
                    T(StorageCalc.formatBytes(total), 26, p.k, w = 800, mono = true)
                    val devTotal = summary?.deviceTotal ?: 0L
                    if (devTotal > 0L) {
                        Spacer(Modifier.height(4.dp))
                        T("${tr("占用设备")} ${StorageCalc.percentText(total, devTotal)} ${tr("存储空间")}", 11, p.s)
                    }
                }
            }
        }
    }
}

/** 环形图下面的两个小点：表示有两种视图，当前是哪一种 */
@Composable
private fun ViewDots(appView: Boolean) {
    val p = c
    val spec = if (AnimStyle.off) snap<Float>() else tween(revealMs(SWITCH_MS), easing = revealEasing)
    val m by animateFloatAsState(if (appView) 1f else 0f, spec, label = "storageDots")
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
        for (i in 0..1) {
            val on = if (i == 0) 1f - m else m
            Box(
                Modifier
                    .height(6.dp)
                    .width(6.dp + 12.dp * on)
                    .background(p.k.copy(alpha = .18f + .52f * on), RoundedCornerShape(3.dp)),
            )
        }
    }
}

/** 应用内视图的图例：两列，每格是颜色、分类名和大小，按大小从大到小 */
@Composable
private fun AppLegend(usage: Map<AppPart, Long>?, accent: Color) {
    val p = c
    if (usage == null) {
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            val a = placeholderAlpha()
            repeat(2) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                    Box(Modifier.weight(1f)) { PlaceholderBar(120.dp, 12.dp, a) }
                    Box(Modifier.weight(1f)) { PlaceholderBar(120.dp, 12.dp, a) }
                }
            }
        }
        return
    }
    val items = AppUsageScan.legend(usage)
    if (items.isEmpty()) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Center) { T(tr("暂无占用"), 12, p.s) }
        return
    }
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        items.chunked(2).forEach { row ->
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                row.forEach { (part, bytes) ->
                    Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.size(8.dp).background(partColor(part, accent), RoundedCornerShape(2.dp)))
                        Spacer(Modifier.width(6.dp))
                        T(tr(part.label), 12, p.s, modifier = Modifier.weight(1f))
                        Spacer(Modifier.width(6.dp))
                        T(StorageCalc.formatBytes(bytes), 12, p.k, w = 700, mono = true)
                    }
                }
                if (row.size == 1) Spacer(Modifier.weight(1f))
            }
        }
    }
}

@Composable
private fun LegendDot(color: Color, label: String) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(8.dp).background(color, RoundedCornerShape(2.dp)))
        Spacer(Modifier.width(6.dp))
        T(label, 12, c.s)
    }
}

@Composable
private fun StorageCard(
    modifier: Modifier = Modifier,
    title: String,
    bytes: Long?,
    desc: String,
    actionLabel: String,
    primaryAction: Boolean,
    onAction: () -> Unit,
) {
    val p = c
    Column(
        modifier.fillMaxWidth().background(p.sheet).nb(1.dp, p.l3).padding(16.dp),
    ) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                T(title, 15, p.k, w = 700)
                Spacer(Modifier.height(4.dp))
                if (bytes == null) {
                    Spacer(Modifier.height(4.dp))
                    PlaceholderBar(84.dp, 20.dp, placeholderAlpha())
                    Spacer(Modifier.height(2.dp))
                } else {
                    T(StorageCalc.formatBytes(rollingBytes(bytes)), 22, p.k, w = 800, mono = true)
                }
            }
            Box(
                Modifier
                    .press(.95f, true, onClick = onAction)
                    .background(if (primaryAction) p.p else Color.Transparent, RoundedCornerShape(16.dp))
                    .then(if (primaryAction) Modifier else Modifier.nb(1.dp, p.s))
                    .padding(horizontal = 16.dp, vertical = 7.dp),
                contentAlignment = Alignment.Center,
            ) {
                T(actionLabel, 13, if (primaryAction) Color.White else p.k, w = 700)
            }
        }
        if (LocalRowSubs.current) { Spacer(Modifier.height(10.dp)); T(desc, 12, p.s, lines = 3, lh = 1.5f) }
    }
}
