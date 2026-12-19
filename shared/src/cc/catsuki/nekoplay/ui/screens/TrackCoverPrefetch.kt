package cc.catsuki.nekoplay

import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import coil3.SingletonImageLoader
import coil3.compose.LocalPlatformContext
import coil3.request.ImageRequest
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit

/** 歌单第一项为页头。只找视口外下一屏的封面，搜索时按筛选后的顺序走。 */
internal fun upcomingCovers(list: List<Track>, hits: List<Int>?, first: Int, last: Int, forward: Boolean): Set<String> {
    val count = hits?.size ?: list.size
    val span = (last - first + 1).coerceIn(0, 12)
    val rows = if (forward) last until minOf(count, last + span)
        else first - 2 downTo maxOf(0, first - 1 - span)
    return buildSet {
        for (row in rows) {
            if (row !in 0 until count) continue
            val cover = list[hits?.get(row) ?: row].cover
            if (!cover.isNullOrBlank()) add(cover)
        }
    }
}

@Composable internal fun PrefetchTrackCovers(state: LazyListState, list: List<Track>, hits: List<Int>?) {
    val context = LocalPlatformContext.current
    val px = coverDecodePx(with(LocalDensity.current) { 44.dp.roundToPx() })
    LaunchedEffect(state, list, hits, px, context) {
        val loader = SingletonImageLoader.get(context)
        val slots = Semaphore(2)
        val jobs = mutableMapOf<String, Job>()
        var previous = -1
        var forward = true
        snapshotFlow {
            val visible = state.layoutInfo.visibleItemsInfo
            (visible.firstOrNull()?.index ?: 0) to (visible.lastOrNull()?.index ?: -1)
        }.collect { (first, last) ->
            if (first != previous) forward = first > previous
            previous = first
            val wanted = upcomingCovers(list, hits, first, last, forward)
            for (url in jobs.keys - wanted) jobs.remove(url)?.cancel()
            for (url in wanted) jobs.getOrPut(url) {
                launch {
                    slots.withPermit {
                        val request = ImageRequest.Builder(context).data(img(url, px)).size(px).build()
                        loader.execute(request)
                    }
                }
            }
        }
    }
}
