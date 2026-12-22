package cc.catsuki.nekoplay.ui.settings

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
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import cc.catsuki.nekoplay.Anim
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
private const val BLOCKS = 4           // 环形图、数据缓存卡、音乐下载卡、说明

@Composable
fun StoragePage() {
    val nav = LocalNav.current
    val p = c
    val scope = rememberCoroutineScope()
    val loader = SingletonImageLoader.get(LocalPlatformContext.current)
    val dlItems by Downloads.items.collectAsState()
    var refreshTick by remember { mutableIntStateOf(0) }
    // 第一次统计完成前为 null，界面显示占位；之后清理缓存再统计时保留旧值，数字从旧值平滑滚到新值
    var summary by remember { mutableStateOf<StorageSummary?>(null) }

    LaunchedEffect(refreshTick, dlItems.size) {
        summary = withContext(Dispatchers.IO) {
            val audioBytes = runCatching { Engine.cacheBytes() }.getOrDefault(0L)
            val imgBytes = runCatching { loader.diskCache?.size ?: 0L }.getOrDefault(0L)
            val dlBytes = dlItems.sumOf { it.bytes }
            val dev = Plat.impl.storageStats()
            StorageCalc.summarize(audioBytes + imgBytes, dlBytes, dev)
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
                StorageRing(summary, p.p, p.l3)
                Spacer(Modifier.height(18.dp))
                Row(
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

@Composable
private fun StorageRing(summary: StorageSummary?, appColor: Color, availColor: Color) {
    val p = c
    val loaded = summary != null
    val phAlpha = if (loaded) 1f else placeholderAlpha()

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

    Box(Modifier.size(210.dp), contentAlignment = Alignment.Center) {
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
            var start = -90f
            val availDeg = availF * seg(0) * 360f
            if (availDeg > 0f) {
                drawArc(availColor, start, availDeg, false, topLeft, arcSize, style = stroke)
                start += availDeg
            }
            val otherDeg = otherF * seg(1) * 360f
            if (otherDeg > 0f) {
                drawArc(RING_OTHER_USED, start, otherDeg, false, topLeft, arcSize, style = stroke)
                start += otherDeg
            }
            val appDeg = appF * seg(2) * 360f
            if (appDeg > 0f) {
                drawArc(appColor, start, appDeg, false, topLeft, arcSize, style = stroke)
            }
        }
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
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
