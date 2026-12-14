package cc.catsuki.nekoplay.ui.settings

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
import androidx.compose.ui.unit.dp
import cc.catsuki.nekoplay.Downloads
import cc.catsuki.nekoplay.Engine
import cc.catsuki.nekoplay.Features
import cc.catsuki.nekoplay.Fs
import cc.catsuki.nekoplay.LocalNav
import cc.catsuki.nekoplay.Page
import cc.catsuki.nekoplay.Plat
import cc.catsuki.nekoplay.Rule
import cc.catsuki.nekoplay.StorageCalc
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

@Composable
fun StoragePage() {
    val nav = LocalNav.current
    val p = c
    val scope = rememberCoroutineScope()
    val loader = SingletonImageLoader.get(LocalPlatformContext.current)
    val dlItems by Downloads.items.collectAsState()
    var refreshTick by remember { mutableIntStateOf(0) }
    var summary by remember {
        mutableStateOf(StorageSummary(0L, 0L, 0L, 0L, 0L, 0L))
    }

    LaunchedEffect(refreshTick, dlItems.size) {
        summary = withContext(Dispatchers.IO) {
            val audioBytes = runCatching { Engine.cacheBytes() }.getOrDefault(0L)
            val imgBytes = runCatching { loader.diskCache?.size ?: 0L }.getOrDefault(0L)
            val dlBytes = dlItems.sumOf { it.bytes }
            val dev = Plat.impl.storageStats()
            StorageCalc.summarize(audioBytes + imgBytes, dlBytes, dev)
        }
    }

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
                Modifier.fillMaxWidth().padding(vertical = 8.dp),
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
                title = tr("数据缓存"),
                sizeText = StorageCalc.formatBytes(summary.cacheBytes),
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
                    title = tr("音乐下载"),
                    sizeText = StorageCalc.formatBytes(summary.downloadBytes),
                    desc = tr("音乐下载是指在音乐下载目录中的单曲、声音等文件，清理请谨慎"),
                    actionLabel = tr("管理"),
                    primaryAction = false,
                ) {
                    nav.push(Page.DlList)
                }
            }
        }

        item {
            Column(Modifier.fillMaxWidth().padding(top = 4.dp)) {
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

@Composable
private fun StorageRing(summary: StorageSummary, appColor: Color, availColor: Color) {
    val p = c
    val (appFrac, otherFrac, availFrac) = remember(summary) { StorageCalc.ringFractions(summary) }
    Box(Modifier.size(210.dp), contentAlignment = Alignment.Center) {
        Canvas(Modifier.fillMaxSize()) {
            val strokePx = 15.dp.toPx()
            val inset = strokePx / 2f
            val arcSize = Size(size.width - strokePx, size.height - strokePx)
            val topLeft = Offset(inset, inset)
            val stroke = Stroke(width = strokePx, cap = StrokeCap.Butt)

            var start = -90f
            if (availFrac > 0f) {
                drawArc(availColor, start, availFrac * 360f, false, topLeft, arcSize, style = stroke)
                start += availFrac * 360f
            }
            if (otherFrac > 0f) {
                drawArc(RING_OTHER_USED, start, otherFrac * 360f, false, topLeft, arcSize, style = stroke)
                start += otherFrac * 360f
            }
            if (appFrac > 0f) {
                drawArc(appColor, start, appFrac * 360f, false, topLeft, arcSize, style = stroke)
            }
        }
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            T(tr("音乐已用空间"), 12, p.s, w = 600)
            Spacer(Modifier.height(4.dp))
            T(StorageCalc.formatBytes(summary.appUsed), 26, p.k, w = 800, mono = true)
            if (summary.deviceTotal > 0L) {
                Spacer(Modifier.height(4.dp))
                T(
                    "${tr("占用设备")} ${StorageCalc.percentText(summary.appUsed, summary.deviceTotal)} ${tr("存储空间")}",
                    11,
                    p.s,
                )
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
    title: String,
    sizeText: String,
    desc: String,
    actionLabel: String,
    primaryAction: Boolean,
    onAction: () -> Unit,
) {
    val p = c
    Column(
        Modifier.fillMaxWidth().background(p.sheet).nb(1.dp, p.l3).padding(16.dp),
    ) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                T(title, 15, p.k, w = 700)
                Spacer(Modifier.height(4.dp))
                T(sizeText, 22, p.k, w = 800, mono = true)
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
        Spacer(Modifier.height(10.dp))
        T(desc, 12, p.s, lines = 3, lh = 1.5f)
    }
}
