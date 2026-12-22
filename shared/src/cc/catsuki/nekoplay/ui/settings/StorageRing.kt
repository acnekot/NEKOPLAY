package cc.catsuki.nekoplay.ui.settings

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.dp
import cc.catsuki.nekoplay.AnimStyle
import cc.catsuki.nekoplay.AppPart
import cc.catsuki.nekoplay.AppUsageScan
import cc.catsuki.nekoplay.StorageCalc
import cc.catsuki.nekoplay.StorageReveal
import cc.catsuki.nekoplay.StorageSummary
import cc.catsuki.nekoplay.T
import cc.catsuki.nekoplay.c
import cc.catsuki.nekoplay.press
import cc.catsuki.nekoplay.tr

// 存储空间管理的环形图：整机 / 应用内两种视图，轻点切换；以及分类颜色、分段绘制、视图指示点、分类图例

/** 应用内各分类的颜色；歌曲缓存跟主题强调色，其余固定，深浅色下都看得清 */
internal fun partColor(part: AppPart, accent: Color): Color = when (part) {
    AppPart.AUDIO -> accent
    AppPart.IMAGE -> Color(0xFF29B6F6)
    AppPart.OTHER_CACHE -> Color(0xFF90A4AE)
    AppPart.DOWNLOAD -> Color(0xFF66BB6A)
    AppPart.LIBRARY -> Color(0xFF8D6E63)
    AppPart.PLUGIN -> Color(0xFFAB47BC)
    AppPart.MIX -> Color(0xFFEC407A)
    AppPart.SKIN -> Color(0xFF26A69A)
    AppPart.SETTINGS -> Color(0xFFFFCA28)
    AppPart.LOG -> Color(0xFFEF5350)
}

/** 在环上 [lo, hi]（0..1，从正上方顺时针）范围内画一组首尾相接的弧段，超出范围的部分裁掉 */
internal fun DrawScope.drawSegments(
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

/** 环形图下面的两个小点：表示有两种视图，当前是哪一种 */
@Composable
internal fun ViewDots(appView: Boolean) {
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
internal fun AppLegend(usage: Map<AppPart, Long>?, accent: Color) {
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
internal fun StorageRing(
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
