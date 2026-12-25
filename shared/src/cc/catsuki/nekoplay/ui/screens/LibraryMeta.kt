package cc.catsuki.nekoplay

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import cc.catsuki.nekoplay.ui.settings.localAll

// 曲库列表里「本地音乐 / 听歌统计 / 听歌识曲」三行下面的小字，用实际数据拼

/** 曲库「本地音乐」一行的小字：合起来几首，两项功能都开时再分下载 / 本机 */
/** 「本地音乐」一共几首：下载的和本机扫到的合起来，同一首只算一次 */
@Composable internal fun localCount(): Int {
    val dlOn = Features.on("dl"); val scanOn = Features.on("local")
    val dls by Downloads.items.collectAsState()
    val loc by LocalMusic.list.collectAsState()
    return remember(dls, loc, dlOn, scanOn) { localAll(if (dlOn) dls else emptyList(), if (scanOn) loc else emptyList()).size }
}

@Composable internal fun localMeta(): String {
    val dlOn = Features.on("dl"); val scanOn = Features.on("local")
    val dls by Downloads.items.collectAsState()
    val loc by LocalMusic.list.collectAsState()
    val all = remember(dls, loc, dlOn, scanOn) { localAll(if (dlOn) dls else emptyList(), if (scanOn) loc else emptyList()) }
    if (all.isEmpty()) return tr(if (scanOn) "下载的歌和手机 / 电脑里的歌" else "下载的歌放在这里")
    val dlN = if (dlOn) dls.size else 0
    return "${two(all.size)} 首" + if (dlOn && scanOn) " · ${tr("下载")} ${two(dlN)} · ${tr("本机")} ${two(all.size - dlN)}" else ""
}

/** 曲库「听歌统计」一行的小字：今天听了多久、一共多少次、多久 */
@Composable internal fun statsMeta(): String {
    val songs by Stats.songs.collectAsState()
    val days by Stats.days.collectAsState()
    val plays = remember(songs) { songs.values.sumOf { it.plays } }
    val total = remember(days) { days.values.sum() }
    if (plays == 0 && total == 0L) return tr("还没有记录，一首听满 30 秒算一次")
    val today = days[Stats.today()] ?: 0L
    val all = if (total >= 3600) "${total / 3600} 小时" else Stats.fmtTime(total)
    return (if (today > 0) "${tr("今天")} ${Stats.fmtTime(today)} · " else "") + "${tr("共")} $plays ${tr("次")} · $all"
}

/** 曲库「听歌识曲」一行的小字：只显示一共识别了几次，不露出认出的歌名 */
@Composable internal fun recogMeta(): String {
    LaunchedEffect(Unit) { RecognizeHistory.load() }
    val h by RecognizeHistory.list.collectAsState()
    return tr("识别 %d 次").replace("%d", "${h.size}")
}
