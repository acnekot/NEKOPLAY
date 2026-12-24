package cc.catsuki.nekoplay

import kotlinx.coroutines.launch

/**
 * 播放队列辅助：随机播放历史栈 + 缓存档位匹配（纯核心逻辑，零 UI 依赖）。
 * - SHUFFLE 模式下切下一首时记录真实听过的索引，「上一首」按历史栈原路回退；
 * - 选下一首随机曲目时避开最近刚听过的几首，减少重复感。
 */
internal object EngineHistory {
    private val stack = ArrayDeque<Int>()

    fun clear() = stack.clear()

    fun push(index: Int, queueSize: Int = 64) {
        if (index < 0) return
        if (stack.lastOrNull() == index) return
        stack.addLast(index)
        while (stack.size > maxOf(64, queueSize)) stack.removeFirst()
    }

    fun popValid(size: Int, current: Int): Int? {
        while (stack.isNotEmpty()) {
            val i = stack.removeLast()
            if (i in 0 until size && i != current) return i
        }
        return null
    }

    fun onMove(from: Int, to: Int) {
        for (k in stack.indices) {
            val i = stack[k]
            stack[k] = when {
                i == from -> to
                i > from && i <= to -> i - 1
                i < from && i >= to -> i + 1
                else -> i
            }
        }
    }

    fun onInsert(at: Int) { for (k in stack.indices) if (stack[k] >= at) stack[k]++ }

    fun onRemove(removed: Int) {
        val next = stack.mapNotNull { i ->
            when {
                i == removed -> null
                i > removed -> i - 1
                else -> i
            }
        }
        stack.clear()
        stack.addAll(next)
    }

    fun pickNextShuffle(size: Int, current: Int): Int {
        if (size <= 1) return 0
        // 在可用序号中均匀抽样，再跳过至多五个禁用位置，无需构建整张候选表。
        val excluded = mutableSetOf<Int>()
        if (current in 0 until size) excluded += current
        for (i in stack.lastIndex downTo maxOf(0, stack.size - 4)) {
            if (excluded.size >= size - 1) break
            if (stack[i] in 0 until size) excluded += stack[i]
        }
        var pick = kotlin.random.Random.nextInt(size - excluded.size)
        for (skip in excluded.sorted()) if (pick >= skip) pick++
        return pick
    }

    fun size(): Int = stack.size
}

/** 播放音频缓存键与可用档位检索 */
internal object EngineCache {
    fun key(id: String, level: String) = "${id}_$level"

    fun cachedLevel(id: String, targetQuality: Int, audio: Audio, prefs: KV?): Pair<String, String>? {
        val start = targetQuality.coerceIn(0, SourceApi.LEVELS.lastIndex)
        for (i in start..SourceApi.LEVELS.lastIndex) {
            val lv = SourceApi.LEVELS[i]
            val k = key(id, lv)
            if (audio.isCached(k)) return lv to (prefs?.getString("fmt_$k", "") ?: "")
        }
        return null
    }

    /** 手动切音质时只认同一档的缓存：不然从无损切到极高，会一直命中已缓存的无损，看起来像切不动 */
    fun exactLevel(id: String, targetQuality: Int, audio: Audio, prefs: KV?): Pair<String, String>? {
        val lv = SourceApi.LEVELS.getOrNull(targetQuality) ?: return null
        val k = key(id, lv)
        return if (audio.isCached(k)) lv to (prefs?.getString("fmt_$k", "") ?: "") else null
    }
}

/** 私人 FM 续播与不喜欢管理（从 Engine.kt 拆出，保持主引擎文件轻量可读） */
internal object EngineFm {
    private var fmJob: kotlinx.coroutines.Job? = null

    /** 换电台模式时把还在要的那一批停掉，免得旧模式的歌又接到队列后面 */
    fun cancel() { fmJob?.cancel(); fmJob = null }

    fun start(
        scope: kotlinx.coroutines.CoroutineScope,
        setState: (List<Track>) -> Unit,
        onReady: () -> Unit,
        onError: (String) -> Unit,
    ) {
        scope.launch {
            try {
                val l = SourceApi.fm()
                if (l.isEmpty()) { onError("私人 FM 暂时没有歌曲"); return@launch }
                setState(l)
                onReady()
            } catch (e: Exception) { onError("私人 FM 加载失败：${e.message}") }
        }
    }

    fun fill(
        scope: kotlinx.coroutines.CoroutineScope,
        getState: () -> PlayState,
        append: (List<Track>) -> Unit,
        then: (() -> Unit)? = null,
    ) {
        if (fmJob?.isActive == true) {
            if (then != null) scope.launch { fmJob?.join(); then() }
            return
        }
        fmJob = scope.launch {
            runCatching { SourceApi.fm() }.onSuccess { more ->
                val s = getState()
                if (s.fm) append(more.filter { m -> s.queue.none { it.id == m.id } })
            }
            then?.invoke()
        }
    }
}

/** 曲目信息里没有时长（电脑扫到的本地歌、个别插件）时，用解码器读到的补上，否则总时长是 00:00、进度条拖不动（#94） */
internal object EngineDuration {
    fun fill(state: kotlinx.coroutines.flow.MutableStateFlow<PlayState>, decodedMs: Long) {
        val s = state.value
        val cur = s.current ?: return
        if (cur.durationMs > 0 || decodedMs <= 0) return
        state.value = s.copy(queue = s.queue.map { if (it.id == cur.id && it.durationMs <= 0) it.copy(durationMs = decodedMs) else it })
        if (cur.local) LocalMusic.fillDuration(cur.id, decodedMs)
    }
}
