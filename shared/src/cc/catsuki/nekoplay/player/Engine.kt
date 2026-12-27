package cc.catsuki.nekoplay

import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import cc.catsuki.nekoplay.mix.MixPlanner as Mix

/** 播放引擎：队列自己管，ExoPlayer 一次只放一首（网易云地址会过期，播到哪首才去取地址）。 */
object Engine {
    private val audio get() = Plat.impl.audio
    val state = MutableStateFlow(PlayState())
    val position = MutableStateFlow(0L)
    val buffered = MutableStateFlow(0L)
    val error = MutableStateFlow<String?>(null)
    /** 不算出错的提示（切音质回退等），界面弹一下就清掉 */
    val notice = MutableStateFlow<String?>(null)
    private var qualityCheck: Job? = null
    /** 每次跳进度加一（插件的播放快照靠它判断「拖了进度」，#55） */
    val seekRev = MutableStateFlow(0L)
    /** 真实音质参数（开始出声后从解码器读） */
    val info = MutableStateFlow<AudioInfo?>(null)
    private var localKbps = 0
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var loadJob: Job? = null
    private var borrowed: SourcePlayback.Borrowed? = null; private var retryOnline = false
    var quality by androidx.compose.runtime.mutableIntStateOf(3) // 默认无损，见 SourceApi.LEVELS（界面会跟着刷新）
    /** 用流量时的音质（-1 = 和 Wi-Fi 一样） */
    var qualityCell by androidx.compose.runtime.mutableIntStateOf(-1)
    /** 现在实际用的音质：按流量计费的网络下用流量音质 */
    val q: Int get() = if (qualityCell >= 0 && Plat.impl.metered()) qualityCell else quality
    /** 歌词页可见时进度刷新加快到 50ms（高亮扫过更平滑），平时 250ms */
    @Volatile var fastPos = 0
    val isPlaying get() = audio.isPlaying
    fun pause() = fadePause()

    // ---------- 淡入淡出 ----------
    private val fade = EngineFade(scope) { audio }
    /** 暂停 / 播放 / 切歌时音量渐变的时长（毫秒，0 = 关闭，默认关闭以避免与无缝播放冲突） */
    val fadeMs: Int get() = fade.fadeMs
    private var opened = false
    private var pendingStartMs = 0L
    private var errStreak = 0
    fun setFade(ms: Int) = fade.set(ms, prefs)

    // ---------- 无缝播放 ----------
    var gapless by androidx.compose.runtime.mutableStateOf(true)
    fun changeGapless(v: Boolean) { gapless = v; prefs?.edit()?.putBoolean("gapless", v)?.apply(); if (!v) dropNext() }

    // ---------- 上一首直接切歌 ----------
    /** 打开后点上一首直接切到上一首；关着时播放超过 3 秒先回到这首开头 */
    var prevSkipsDirect by androidx.compose.runtime.mutableStateOf(false)
    fun changePrevSkipsDirect(v: Boolean) { prevSkipsDirect = v; prefs?.edit()?.putBoolean("prevDirect", v)?.apply() }
    private var queuedIndex = -1
    private var queuedMedia: EngineMedia? = null
    private var queuing = false
    /** 每次撤掉排队都 +1：取地址途中队列 / 模式变了，回来时作废，不把过期的下一首排进去 */
    private var queueGen = 0
    internal val queuedNextIndex: Int get() = queuedIndex
    /** 快播完时（剩 12 秒）把下一首排到播放器里（internal 只为让属性测试直接触发） */
    internal fun maybeQueueNext() {
        val s = state.value
        if ((!gapless && !Mix.active) || queuedIndex >= 0 || queuing || !audio.isPlaying || s.queue.size < 2 || s.mode == Mode.LOOP_ONE || Sleep.holdNext || QueueSlots.stepped) return
        val cur = s.current ?: return
        if (cur.durationMs <= 0 || cur.durationMs - audio.position > Mix.leadMs(cur, audio.duration)) return
        if (s.fm && s.index + 1 >= s.queue.size) return
        val ni = if (s.mode == Mode.SHUFFLE && !s.fm) EngineHistory.pickNextShuffle(s.queue.size, s.index) else (s.index + 1) % s.queue.size
        val nt = s.queue[ni]
        queuing = true
        val gen = queueGen
        scope.launch {
            try {
                val media = EngineMedia.local(nt, cachedLevel(nt.id).takeUnless { Plat.isDesktop })
                val next = if (media == null) SourcePlayback.resolve(nt.id, q, MediaPurpose.PRELOAD) else null
                if (gen != queueGen || state.value.current?.id != cur.id) return@launch
                queuedMedia = if (media != null) {
                    VolumeNorm.prepare(nt, media.url, media.key)
                    audio.queueNext(media.url, media.key, nt)
                    media
                } else EngineMedia.online(nt.id, EngineOnline.queue(audio, prefs, nt, checkNotNull(next)) ?: return@launch)
                queuedIndex = ni
            } catch (_: Exception) { } finally { queuing = false }
        }
    }
    private fun dropNext() { queueGen++; if (queuedIndex >= 0) audio.clearNext(); queuedIndex = -1; queuedMedia = null }
    /** 播放器已经自己接上了下一首：只更新状态，不重新加载 */
    private fun onAdvanced() {
        val ni = queuedIndex; queuedIndex = -1
        val s = state.value
        if (ni !in s.queue.indices) return
        if (s.mode == Mode.SHUFFLE && s.index >= 0) EngineHistory.push(s.index, s.queue.size)
        reportPrev()
        val t = s.queue[ni]
        val media = checkNotNull(queuedMedia); queuedMedia = null
        borrowed = null; retryOnline = false
        info.value = null; localKbps = 0
        state.value = s.copy(index = ni)
        trackLoaded(t, media, 0)
        if (s.fm && ni + 3 >= s.queue.size) fmFill()
    }

    private fun trackLoaded(t: Track, media: EngineMedia, at: Long) {
        opened = true
        reportTrack = t; reportTrial = media.trial != null
        localKbps = media.localKbps
        position.value = at
        val s = state.value
        state.value = s.copy(loading = false, format = media.format, kbps = media.kbps, cached = media.cached, level = media.level, playbackBadge = borrowed?.badge)
        if (s.want && SourceApi.loggedIn && !t.local) scope.launch { SourceApi.scrobbleStart(t.id) }
        VolumeNorm.onTrackLoaded(t, media.url, media.key)
        media.trial?.let { error.value = it }
        Store.addRecent(t); if (QueueSlots.own) Store.saveQueue(s.queue, s.index, at)
        Plugins.emitEvent("onTrackChange", PluginBridge.trackJson(t))
        prefetchNext()
    }
    fun fadePause() = fade.fadePause()
    fun fadePlay() {
        val s = state.value
        if (!opened || retryOnline || borrowed?.current() == false) load(s.index, true, position.value) else fade.fadePlay()
    }
    private fun startRampIn() = fade.startRampIn()

    fun init() {
        prefs = Plat.prefs("ui")
        quality = prefs!!.getInt("q2", 3)
        qualityCell = prefs!!.getInt("qCell", -1)
        fade.load(prefs); Mix.load()
        gapless = prefs!!.getBoolean("gapless", true)
        prevSkipsDirect = prefs!!.getBoolean("prevDirect", false)
        scope.launch {
            SourceSessions.changes.collect {
                if (borrowed?.current() == false) load(state.value.index, audio.isPlaying && state.value.want, position.value)
            }
        }
        audio.listener = object : Audio.Listener {
            override fun onPlaying(p: Boolean) {
                state.value = state.value.copy(playing = p)
                if (p) {
                    errStreak = 0; startRampIn()
                    if (error.value?.let { it.startsWith("无法播放") || it.startsWith("播放失败") } == true) error.value = null
                }
                Plugins.emitEvent("onPlayState", org.json.JSONObject().put("playing", p).put("id", state.value.current?.id ?: ""))
            }
            override fun onBuffering(b: Boolean) { state.value = state.value.copy(loading = b) }
            override fun onEnded() = this@Engine.onEnded()
            override fun onAdvanced() = this@Engine.onAdvanced()
            override fun onError(msg: String) {
                state.value.current?.let { Plugins.forgetStream(it.id) }
                if (!state.value.want || QueueSlots.stepped || ++errStreak >= 3) {
                    loadJob?.cancel(); loadJob = null
                    QueueSlots.failed = QueueSlots.stepped && state.value.want
                    state.value = state.value.copy(loading = false, want = false)
                    error.value = if (errStreak >= 3) "连续播放失败已暂停：$msg" else "播放失败：$msg"
                } else { error.value = "播放失败：$msg"; nextInternal() }
            }
        }
        // 播放期定时任务：暂停时挂起等待 playing，避免空闲每秒唤醒多次耗电
        scope.launch {
            var t0 = System.currentTimeMillis(); var tick = 0
            while (isActive) {
                if (!audio.isPlaying) {
                    pollPosition()
                    state.first { it.playing }
                    t0 = System.currentTimeMillis()
                }
                pollPosition()
                if (!audio.idle && opened && audio.isPlaying && fade.pendingRamp) startRampIn()
                runCatching { buffered.value = if (state.value.cached) Long.MAX_VALUE else audio.buffered }
                if (tick % 4 == 0) {
                    if (info.value == null && audio.isPlaying) info.value = audio.info()?.let { if (it.kbps == 0 && localKbps > 0) it.copy(kbps = localKbps) else it }
                    maybeQueueNext()
                    val now = System.currentTimeMillis()
                    if (opened && audio.isPlaying) listenedMs += (now - t0).coerceAtMost(3000)
                    t0 = now
                }
                tick++
                delay(if (fastPos > 0) 50 else 250)
            }
        }
        Store.restoreQueue()?.let { (q, i, pos) -> state.value = state.value.copy(queue = q, index = i); load(i, false, pos) }
    }

    /** 此刻的精确进度，不等定时刷新（[position] 在桌面端可能旧 0.4 秒，对拍子不够用）；还没打开音频时是 null */
    internal fun livePosition(): Long? = if (opened && !audio.idle) audio.livePosition() else null

    internal fun pollPosition() {
        if (!audio.idle && opened) { val p = audio.position; if (position.value != p) position.value = p; EngineDuration.fill(state, audio.duration) }
    }

    fun playList(list: List<Track>, start: Int, shuffle: Boolean = false) {
        if (list.isEmpty()) return
        QueueSlots.claim()
        errStreak = 0
        EngineHistory.clear(); Heartbeat.stop(restore = false)
        val q = if (shuffle) list.shuffled() else list
        state.value = state.value.copy(fm = false, queue = q, queueGen = state.value.queueGen + 1, index = if (shuffle) 0 else start, mode = if (shuffle) Mode.SHUFFLE else state.value.mode.let { if (it == Mode.SHUFFLE || it == Mode.HEARTBEAT) Mode.LOOP_ALL else it })
        load(state.value.index, true)
    }

    fun playAt(i: Int) {
        val s = state.value
        if (i in s.queue.indices) {
            if (s.mode == Mode.SHUFFLE && s.index >= 0 && s.index != i) EngineHistory.push(s.index, s.queue.size)
            errStreak = 0; load(i, true)
        }
    }

    /** 上一首听了多久：切歌时回传给网易云（听满 30 秒或播完才算一次） */
    private var reportTrack: Track? = null; private var reportTrial = false
    /** 这首实际听了多久（按播放时间累加，拖动进度不算） */
    private var listenedMs = 0L
    private fun reportPrev() {
        val t = reportTrack ?: return
        reportTrack = null
        val id = t.id
        val sec = listenedMs / 1000; listenedMs = 0
        if (Features.on("stats")) Stats.add(t, sec)
        if (sec >= 30 || (t.durationMs > 0 && sec * 2000 >= t.durationMs)) {
            ListenSave.onTrackPlayed(t, restricted = retryOnline || borrowed != null || reportTrial, quality = q)
        }
        if (sec >= 30 && SourceApi.loggedIn && !id.startsWith("local:") && !id.startsWith("cd:")) scope.launch { SourceApi.scrobble(id, sec) }
    }

    /** [checkQuality] ≥ 0：用户刚手动切到这一档，只认同档缓存，放起来后核对实际档位 */
    private fun load(i: Int, autoplay: Boolean, startMs: Long = 0, checkQuality: Int = -1) {
        if (i !in state.value.queue.indices) return
        qualityCheck?.cancel(); qualityCheck = null
        ScrubController.stop()
        reportPrev()
        dropNext()
        QueueSlots.ended = false; QueueSlots.failed = false
        val safeStart = startMs.coerceAtLeast(0L)
        if (borrowed != null) audio.clearOnline() else audio.pause()
        borrowed = null; retryOnline = false
        state.value = state.value.copy(index = i, loading = true, format = "", kbps = 0, level = "", want = autoplay, playbackBadge = null)
        opened = false
        pendingStartMs = safeStart
        info.value = null; localKbps = 0
        position.value = safeStart
        loadJob?.cancel()
        // 切歌淡入：先静音，真正出声时再渐变上来
        fade.prepareLoad(autoplay)
        loadJob = scope.launch {
            // 恢复队列后，本地曲目 ID 可能在本次调度前刚迁移完成。
            val t = state.value.current ?: return@launch
            try {
                // 已经完整缓存过（同档位或更高档位）：直接读本地，不联网
                val local = EngineMedia.local(t, if (checkQuality >= 0) EngineCache.exactLevel(t.id, checkQuality, audio, prefs) else cachedLevel(t.id))
                val purpose = if (autoplay) MediaPurpose.PLAYBACK else MediaPurpose.PRELOAD
                val result = if (local == null) SourcePlayback.resolve(t.id, q, purpose) else null
                if (!isActive || state.value.current?.id != t.id) return@launch
                val startAt = pendingStartMs
                val media = if (local != null) {
                    audio.open(local.url, local.key, startAt, state.value.want, t)
                    local
                } else {
                    checkNotNull(result)
                    retryOnline = !autoplay && result.restricted
                    val active = EngineOnline.open(audio, prefs, t, result, startAt, state.value.want)
                    borrowed = active.borrowed
                    EngineMedia.online(t.id, active.requireStream())
                }
                if (!isActive || state.value.current?.id != t.id) return@launch
                trackLoaded(t, media, startAt)
                if (state.value.want && audio.isPlaying) startRampIn()
                if (checkQuality >= 0) verifyQuality(t, media, checkQuality)
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                if (isActive && state.value.current?.id == t.id) {
                    state.value = state.value.copy(loading = false)
                    error.value = "无法播放「${t.title}」：${e.message}"
                }
            }
        }
    }

    fun toggle() {
        val s = state.value; errStreak = 0; QueueSlots.failed = false
        if (s.loading) {
            if (s.want) { loadJob?.cancel(); loadJob = null; state.value = s.copy(loading = false, want = false); audio.pause(); fade.cancelImmediate() }
            else { state.value = s.copy(want = true); if (opened) fadePlay() else load(s.index, true, position.value) }
            return
        }
        if (!opened || audio.idle) load(s.index, true, position.value)
        else if (audio.isPlaying) { state.value = s.copy(want = false); fadePause() }
        else { state.value = s.copy(want = true); fadePlay() }
    }
    fun seek(ms: Long) {
        val t = ms.coerceAtLeast(0)
        QueueSlots.ended = false
        if (!opened) pendingStartMs = t
        else if (!audio.idle) audio.seek(t)
        position.value = t
        seekRev.value++
    }
    val ready: Boolean get() = opened && !state.value.loading
    /** 接力用（#55）：换好队列、进度和模式但不出声，打开后 [ready] 变成 true */
    fun prepare(list: List<Track>, start: Int, startMs: Long, mode: Mode? = null) {
        if (list.isEmpty()) return
        QueueSlots.claim()
        errStreak = 0; EngineHistory.clear(); dropNext(); error.value = null; Heartbeat.stop(restore = false)
        state.value = state.value.copy(fm = false, queue = list, queueGen = state.value.queueGen + 1, index = start.coerceIn(0, list.lastIndex), mode = (mode ?: state.value.mode).takeIf { it != Mode.HEARTBEAT } ?: Mode.LOOP_ALL)
        load(state.value.index, false, startMs)
    }

    // ---------- 换成另一份队列（QueueSlots） ----------
    /** 整份换上来，从它记着的位置接着；空的那份就停下 */
    internal fun adopt(q: ParkedQueue, play: Boolean) {
        errStreak = 0; error.value = null
        swapQueue(q)
        if (q.current != null) { load(q.index, play, q.position); return }
        loadJob?.cancel(); loadJob = null
        reportPrev()
        if (borrowed != null) audio.clearOnline() else audio.pause()
        borrowed = null; opened = false; position.value = 0L
        state.value = state.value.copy(playing = false, loading = false, want = false)
    }
    /** 只换队列，正在放的这首不打断（它在新队列的 [ParkedQueue.index] 处） */
    internal fun swapQueue(q: ParkedQueue) {
        dropNext(); EngineHistory.clear()
        state.value = state.value.copy(queue = q.tracks, index = q.index, mode = q.mode, fm = q.fm, queueGen = q.gen)
    }

    // ---------- 私人 FM ----------
    fun startFm(onError: (String) -> Unit = {}) = EngineFm.start(
        scope,
        setState = { l ->
            QueueSlots.claim(always = true) // 电台不进插件的队列
            EngineHistory.clear(); Heartbeat.stop(restore = false); state.value = state.value.copy(queue = l, index = 0, fm = true, mode = Mode.LOOP_ALL)
        },
        onReady = { load(0, true) },
        onError = onError,
    )
    private fun fmFill(then: (() -> Unit)? = null) = EngineFm.fill(scope, { state.value }, { more -> state.value = state.value.copy(queue = state.value.queue + more) }, then)
    fun fmEnsureNext() { val s = state.value; if (s.fm && s.index + 2 >= s.queue.size) fmFill() }
    fun fmTrash() { val t = state.value.current ?: return; scope.launch { runCatching { SourceApi.fmTrash(t.id) } }; next() }
    /** 换了电台模式：保留已经听过的和正在放的，后面排着的丢掉，按新模式再要一批 */
    fun fmRefill() {
        val s = state.value; if (!s.fm) return
        EngineFm.cancel()
        state.value = s.copy(queue = s.queue.take(s.index + 1))
        fmFill()
    }

    fun next() { errStreak = 0; nextInternal() }
    private fun nextInternal() {
        val s = state.value; if (s.queue.isEmpty()) return
        if (s.fm) {
            if (s.index + 1 < s.queue.size) { load(s.index + 1, true); if (s.index + 3 >= s.queue.size) fmFill() }
            else fmFill { val n = state.value; if (n.index + 1 < n.queue.size) load(n.index + 1, true) }
            return
        }
        val target = if (s.mode == Mode.SHUFFLE) {
            if (s.index >= 0) EngineHistory.push(s.index, s.queue.size)
            EngineHistory.pickNextShuffle(s.queue.size, s.index)
        } else (s.index + 1) % s.queue.size
        load(target, true)
    }

    fun prev() {
        val s = state.value; if (s.queue.isEmpty()) return
        errStreak = 0
        if (!prevSkipsDirect && audio.position > 3000) { seek(0); return }
        val target = if (s.mode == Mode.SHUFFLE) EngineHistory.popValid(s.queue.size, s.index) ?: ((s.index - 1 + s.queue.size) % s.queue.size)
        else (s.index - 1 + s.queue.size) % s.queue.size
        load(target, true)
    }

    private fun onEnded() {
        // 下一首由插件定的队列：停在这里等它；定时关闭到点了就不算放完，插件不会接着放
        if (QueueSlots.stepped) { QueueSlots.ended = !Sleep.stopAtEnd(); state.value = state.value.copy(playing = false); return }
        // 定时关闭：停在这里，顺手把下一首准备好（不自动播）
        if (Sleep.stopAtEnd()) { val s = state.value; if (s.mode != Mode.LOOP_ONE && s.queue.size > 1 && !s.fm) load((s.index + 1) % s.queue.size, false) else seek(0); return }
        if (state.value.mode != Mode.LOOP_ONE) next()
        else if (borrowed?.current() == false) load(state.value.index, true)
        else { seek(0); audio.play() }
    }

    fun setMode(m: Mode) {
        val was = state.value.mode; if (m == was) return
        if (m == Mode.HEARTBEAT && (state.value.fm || !Heartbeat.available(state.value.current))) return
        dropNext(); if (m != Mode.SHUFFLE) EngineHistory.clear()
        state.value = state.value.copy(mode = m)
        if (m == Mode.HEARTBEAT) Heartbeat.start() else if (was == Mode.HEARTBEAT) Heartbeat.stop(restore = true)
    }
    /** 换掉队列但不打断正在放的歌（心动模式用）：[index] 必须指向当前这首 */
    internal fun replaceQueue(q: List<Track>, index: Int) { if (q.getOrNull(index)?.id == state.value.current?.id) { dropNext(); state.value = state.value.copy(queue = q, index = index) } }

    /** 把第 [from] 首挪到第 [to] 首的位置，正在放的歌不打断。[queue] 是界面上看到的那份，已经换过就不动，返回 false */
    internal fun moveInQueue(queue: List<Track>, from: Int, to: Int): Boolean {
        val s = state.value
        if (queue !== s.queue) return false
        val next = PlaylistOrder.move(queue, from, to)
        if (next === queue) return false
        dropNext()
        EngineHistory.onMove(from, to)
        state.value = s.copy(queue = next, index = EngineQueueOps.indexAfterMove(s.index, from, to))
        return true
    }

    fun removeAt(i: Int) {
        dropNext()
        val next = EngineQueueOps.removeAt(state.value, i) ?: return
        EngineHistory.onRemove(i)
        state.value = next
    }

    /** 撤销移除第 [i] 首：[before] 是移除之前的样子。这期间换过整张列表就不动 */
    internal fun undoRemove(before: PlayState, i: Int) {
        val s = state.value
        val t = before.queue.getOrNull(i) ?: return
        if (s.queueGen != before.queueGen || s.queue.isEmpty()) return
        val at = i.coerceAtMost(s.queue.size)
        dropNext()
        EngineHistory.onInsert(at)
        state.value = s.copy(queue = s.queue.toMutableList().apply { add(at, t) }, index = if (at <= s.index) s.index + 1 else s.index)
    }

    fun enqueueNext(t: Track) {
        if (QueueSlots.addToOwn { if (it.queue.isEmpty()) it.copy(queue = listOf(t), index = 0) else EngineQueueOps.enqueueNext(it, t) }) return
        dropNext()
        val s = state.value
        if (s.queue.isEmpty()) { playList(listOf(t), 0); return }
        state.value = EngineQueueOps.enqueueNext(s, t)
    }

    fun enqueue(t: Track) = enqueueAll(listOf(t))
    fun enqueueAll(l: List<Track>) {
        val s = state.value
        if (l.isEmpty()) return
        if (QueueSlots.addToOwn { it.copy(queue = it.queue + l, index = it.index.coerceAtLeast(0)) }) return
        if (s.queue.isEmpty()) { playList(l, 0); return }
        // 正在放最后一首时，已排好的「下一首」是绕回开头的那首，加歌后要改排新加的这首
        if (s.index == s.queue.lastIndex) dropNext()
        state.value = s.copy(queue = s.queue + l)
    }

    private var prefs: KV? = null
    private fun cachedLevel(id: String): Pair<String, String>? = EngineCache.cachedLevel(id, q, audio, prefs)
    private fun prefetchNext() = EngineOnline.prefetch(scope, state.value, q, ::cachedLevel)
    fun cacheBytes(): Long = runCatching { audio.cacheBytes() }.getOrDefault(0); fun clearCache() { runCatching { audio.clearCache() } }
    fun changeQuality(v: Int) {
        quality = v; prefs?.edit()?.putInt("q2", v)?.apply()
        // 用着流量又设了流量音质：实际档位没变，不重载，告诉用户为什么没变
        if (qualityCell >= 0 && Plat.impl.metered()) { if (state.value.current != null) notice.value = QualityCheck.cellMessage(qualityCell); return }
        reloadForQuality()
    }
    fun changeCellQuality(v: Int) { qualityCell = v; prefs?.edit()?.putInt("qCell", v)?.apply(); if (Plat.impl.metered()) reloadForQuality() }
    /** 按新档位重载这首：播放意图看 want（加载中 isPlaying 还是 false，连点两次会被停掉），进度没打开时用记下的 */
    private fun reloadForQuality() {
        val s = state.value; if (s.current == null) return
        load(s.index, s.want, if (opened && !audio.idle) audio.position else position.value, checkQuality = q)
    }
    private fun verifyQuality(t: Track, media: EngineMedia, target: Int) {
        if (media.trial != null) return // 试听片段已经有自己的提示
        val kind = when { t.src != null -> QualityCheck.Kind.LOCAL; media.key.startsWith("dl_") -> QualityCheck.Kind.DOWNLOADED; else -> QualityCheck.Kind.ONLINE }
        val job = loadJob
        qualityCheck = scope.launch {
            // 解码器参数开始出声后才读得到；暂停着就按插件 / 缓存给的格式、码率、档位判断
            val inf = if (state.value.want) withTimeoutOrNull(8000) { info.first { it != null } } else null
            if (loadJob !== job || state.value.current?.id != t.id) return@launch
            QualityCheck.message(target, AudioQuality.current(state.value, inf), kind)?.let { notice.value = it }
        }
    }
    /** 插件按队列项改队列（#57）：正在放的那项在新队列的 newIndex 处，不重新加载 */
    fun editQueue(q: List<Track>, newIndex: Int, fm: Boolean = false) { dropNext(); EngineHistory.clear(); state.value = state.value.copy(queue = q, index = newIndex, fm = fm) }
    fun clearUpcoming() { dropNext(); EngineHistory.clear(); val s = state.value; s.current?.let { state.value = s.copy(queue = listOf(it), index = 0) } }
    /** 撤销清空待播：[before] 是清空之前的样子。清空后又加的歌留在正在放的后面；这期间换过整张列表就不动 */
    fun undoClearUpcoming(before: PlayState) {
        val now = state.value
        val cur = before.current ?: return
        if (now.queueGen != before.queueGen || now.queue.isEmpty()) return
        val kept = now.queue.first().id == cur.id
        val at = before.index + (if (kept) 0 else 1)
        val q = before.queue.take(at) + now.queue + before.queue.drop(before.index + 1)
        editQueue(q, (at + now.index).coerceIn(0, q.lastIndex), now.fm)
    }
    internal fun migrateLocalIds(ids: LocalIds) {
        QueueSlots.migrateLocalIds(ids)
        val s = state.value
        val queue = s.queue.map(ids::track)
        if (queue == s.queue) return
        dropNext()
        reportTrack = reportTrack?.let(ids::track)
        state.value = s.copy(queue = queue)
        if (QueueSlots.own) Store.saveQueue(queue, s.index, position.value)
    }

    fun savePosition() {
        QueueHistory.flushSync()
        Store.flushRecentsSync()
        val s = state.value
        if (s.index >= 0 && QueueSlots.own) Store.saveQueue(s.queue, s.index, if (opened) audio.position else position.value)
    }
}
