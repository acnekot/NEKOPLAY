package cc.catsuki.nekoplay

import org.json.JSONArray
import org.json.JSONObject
import kotlin.random.Random

internal const val REMOTE_PAGE = 500

/** 来自插件的快照只在访问时转换元数据，保留所有原始序号。 */
internal class RemoteTracks(override val size: Int, decode: (Int) -> Track) : AbstractList<Track>() {
    private val pages = List((size + REMOTE_PAGE - 1) / REMOTE_PAGE) { p ->
        lazy {
            val start = p * REMOTE_PAGE
            List(minOf(REMOTE_PAGE, size - start)) { decode(start + it) }
        }
    }

    override fun get(index: Int): Track {
        if (index !in indices) throw IndexOutOfBoundsException()
        return pages[index / REMOTE_PAGE].value[index % REMOTE_PAGE]
    }
}

/** 旧插件仍接收单个 replace。声明 replacePage 的插件收齐后再一次性替换，避免播放半张歌单。 */
internal fun remotePages(queue: List<Track>, index: Int, shuffle: Boolean, paged: Boolean): Sequence<JSONObject> = sequence {
    if (queue.isEmpty()) return@sequence
    val transfer = Random.nextLong().toString(16)
    val step = if (paged) REMOTE_PAGE else queue.size
    for (start in queue.indices step step) {
        val rows = JSONArray()
        for (i in start until minOf(start + step, queue.size)) rows.put(TrackRefs.refOf(queue[i]) ?: PluginBridge.trackJson(queue[i]))
        val cmd = JSONObject().put("tracks", rows).put("index", index)
        if (shuffle) cmd.put("mode", "shuffle")
        if (paged) cmd.put("op", "replacePage").put("transfer", transfer).put("offset", start).put("total", queue.size)
        else cmd.put("op", "replace")
        yield(cmd)
    }
}
