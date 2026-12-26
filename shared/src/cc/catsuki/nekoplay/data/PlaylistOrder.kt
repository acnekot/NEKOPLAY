package cc.catsuki.nekoplay

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * 歌单自定义排序与置顶持久化：
 * 本地歌单直接改 LocalLib，在线歌单（含「我喜欢」）按歌单 id 记住曲目 id 顺序；
 * 歌单新增的歌曲自动排在最前，其余按用户拖过 / 置顶过的顺序展示。
 */
object PlaylistOrder {
    private val file by lazy { File(Plat.impl.filesDir, "playlist_order.json") }
    private val io = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var loaded = false
    private val map = LinkedHashMap<String, List<String>>()

    /** 任意歌单顺序变化时递增，驱动界面刷新 */
    val rev = MutableStateFlow(0)

    private fun ensureLoaded() {
        if (loaded) return
        loaded = true
        runCatching {
            if (!file.exists()) return
            val o = JSONObject(file.readText())
            for (k in o.keys().asSequence()) {
                val a = o.optJSONArray(k) ?: continue
                map[k] = (0 until a.length()).map { a.optString(it) }.filter { it.isNotEmpty() }
            }
        }.logFailure("PlaylistOrder.load")
    }

    @Synchronized internal fun migrateLocalIds(ids: LocalIds) {
        ensureLoaded()
        val next = map.mapValues { (_, tracks) -> tracks.map(ids::id).distinct() }
        if (next != map) { map.putAll(next); rev.value++; persist() }
    }

    private fun persist() {
        val snap = synchronized(this) {
            JSONObject().apply {
                for ((k, ids) in map) put(k, JSONArray(ids))
            }.toString()
        }
        val v = nextWriteVersion()
        io.launch { runCatching { file.writeTextAtomicIfNewer(v, snap) }.logFailure("PlaylistOrder.save") }
    }

    /** 按已保存顺序重排；未保存过顺序时原样返回，新加入歌单的曲目排在最前 */
    fun apply(plId: String, tracks: List<Track>): List<Track> {
        if (tracks.size <= 1) return tracks
        val saved = synchronized(this) { ensureLoaded(); map[plId] } ?: return tracks
        val byId = tracks.associateBy { it.id }
        val savedSet = saved.toHashSet()
        val fresh = tracks.filter { it.id !in savedSet }
        val ordered = saved.mapNotNull { byId[it] }
        return fresh + ordered
    }

    fun saveOrder(plId: String, trackIds: List<String>) {
        synchronized(this) {
            ensureLoaded()
            map[plId] = trackIds.distinct()
        }
        rev.value++
        persist()
    }

    fun pinTop(plId: String, trackId: String, current: List<Track>) {
        val ids = current.map { it.id }
        if (trackId !in ids) return
        saveOrder(plId, listOf(trackId) + ids.filter { it != trackId })
    }

    fun clear(plId: String) {
        synchronized(this) {
            ensureLoaded()
            map.remove(plId)
        }
        rev.value++
        persist()
    }

    /** 纯列表拖动换位（供拖拽排列与单测共用） */
    fun move(list: List<Track>, from: Int, to: Int): List<Track> {
        if (from == to || from !in list.indices || to !in list.indices) return list
        val m = list.toMutableList()
        val item = m.removeAt(from)
        m.add(to, item)
        return m
    }

    data class DragStepResult(val list: List<Track>, val index: Int, val offsetY: Float, val moved: Boolean)

    /** 根据静止坐标系下的累计偏移量计算换位结果，支持一次跨越多行且避免坐标反馈振荡 */
    fun dragStep(list: List<Track>, currentIndex: Int, offsetY: Float, rowPx: Float): DragStepResult {
        if (currentIndex !in list.indices || rowPx <= 0f) return DragStepResult(list, currentIndex, offsetY, false)
        var cur = list
        var idx = currentIndex
        var off = offsetY
        var moved = false
        val threshold = rowPx * 0.5f
        while (off > threshold && idx < cur.lastIndex) {
            cur = move(cur, idx, idx + 1)
            idx++
            off -= rowPx
            moved = true
        }
        while (off < -threshold && idx > 0) {
            cur = move(cur, idx, idx - 1)
            idx--
            off += rowPx
            moved = true
        }
        return DragStepResult(cur, idx, off, moved)
    }
}
