package cc.catsuki.nekoplay

enum class Mode { LOOP_ALL, LOOP_ONE, SHUFFLE, HEARTBEAT } // HEARTBEAT：心动模式，见 Heartbeat

data class PlayState(
    val queue: List<Track> = emptyList(),
    val index: Int = -1, val playing: Boolean = false, val loading: Boolean = false,
    val mode: Mode = Mode.LOOP_ALL,
    val format: String = "", val kbps: Int = 0, val cached: Boolean = false,
    val level: String = "", // 插件 / 缓存给的音质档位名（SourceApi.LEVELS），解码器参数读到前用来定档
    val playbackBadge: String? = null,
    val fm: Boolean = false, // 私人 FM：播到最后自动再要几首
    val want: Boolean = false, // 加载完要不要自动播放（加载中点暂停会改成 false）
    val queueGen: Int = 0, // 整队换掉一次加一（历史播放靠它分清「换了张列表」和「在原列表上加删」）
) { val current: Track? get() = queue.getOrNull(index) }

/** 播放队列的纯状态变换（从 Engine.kt 拆出，保持主文件精简） */
internal object EngineQueueOps {
    fun removeAt(s: PlayState, i: Int): PlayState? {
        if (i == s.index || i !in s.queue.indices) return null
        val q = s.queue.toMutableList().apply { removeAt(i) }
        return s.copy(queue = q, index = if (i < s.index) s.index - 1 else s.index)
    }

    /** 第 [from] 首挪到第 [to] 首之后，原来的第 [index] 首在哪 */
    fun indexAfterMove(index: Int, from: Int, to: Int): Int = when {
        index == from -> to
        from < index && to >= index -> index - 1
        from > index && to <= index -> index + 1
        else -> index
    }

    fun enqueueNext(s: PlayState, t: Track): PlayState {
        val q = s.queue.filterIndexed { i, x -> x.id != t.id || i == s.index }.toMutableList()
        val cur = s.index - (0 until s.index).count { s.queue[it].id == t.id }
        q.add(cur + 1, t)
        return s.copy(queue = q, index = cur)
    }
}

/** 给行数有限的显示设备保留当前曲目及其前后文。 */
internal fun queueWindowStart(size: Int, index: Int, window: Int): Int =
    (index - window / 2).coerceIn(0, (size - window).coerceAtLeast(0))
