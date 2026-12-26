package cc.catsuki.nekoplay

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * CD 播放（电脑版）：每隔几秒看一眼光驱，放进音乐 CD 就读目录、查专辑信息，列成一张可以直接播放的歌单。
 * 曲目 id 是「cd:光盘 ID:轨号」，src 是「cd:光盘 ID:轨号」；播放时按光盘 ID 找到它现在在哪个光驱里。
 * 歌词：查到歌名后到各音源插件里找同一首歌的歌词（和本地歌手动选歌词用的是同一套匹配）。
 */
object CdLib {
    /** 光驱里的一张盘：[looking] 为 true 时还在联网查专辑信息 */
    data class Disc(val drive: String, val label: String, val id: String, val toc: CdToc, val album: CdAlbum?, val tracks: List<Track>, val looking: Boolean = false) {
        val title: String get() = album?.title?.ifBlank { null } ?: tr("音乐 CD")
        val artist: String get() = album?.artist.orEmpty()
        val cover: String? get() = album?.cover
    }

    private const val POLL_MS = 4_000L
    private val host get() = Plat.impl.cd
    val drives = MutableStateFlow<List<String>>(emptyList())
    val discs = MutableStateFlow<Map<String, Disc>>(emptyMap())
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var job: Job? = null

    /** 本平台能读 CD 并且功能开着 */
    val available: Boolean get() = host != null && Features.on("cd")

    /** 开始看光驱（应用启动时调一次；手机上什么都不做） */
    fun start() {
        if (host == null || job != null) return
        job = scope.launch { while (isActive) { if (Features.on("cd")) poll(); delay(POLL_MS) } }
    }

    /** 马上看一眼（进 CD 页时） */
    fun refresh() { if (host != null) scope.launch { poll() } }

    private var polling = false
    private fun claim(): Boolean = synchronized(this) { if (polling) false else true.also { polling = true } }

    private suspend fun poll() {
        val h = host ?: return
        if (!claim()) return
        try {
            val ds = runCatching { h.drives() }.getOrDefault(emptyList())
            if (ds != drives.value) drives.value = ds
            for (d in ds) {
                val disc = runCatching { h.read(d) }.getOrNull()
                val old = discs.value[d]
                if (disc == null) { if (old != null) discs.value = discs.value - d; continue }
                val id = CdId.musicBrainz(disc.toc)
                if (old?.id == id) continue
                val cached = CdMeta.cached(id) ?: disc.text?.takeIf { !it.empty }?.let { CdMeta.fromText(it, disc.toc) }
                put(Disc(d, h.label(d), id, disc.toc, cached, tracks(id, disc.toc, cached), looking = cached?.from != "musicbrainz"))
                if (cached?.from == "musicbrainz") continue
                scope.launch {
                    val album = runCatching { CdMeta.lookup(disc, id) }.getOrNull()
                    val cur = discs.value[d]?.takeIf { it.id == id } ?: return@launch
                    put(cur.copy(album = album ?: cur.album, tracks = tracks(id, disc.toc, album ?: cur.album), looking = false))
                }
            }
            (discs.value.keys - ds.toSet()).forEach { discs.value = discs.value - it }
        } finally { synchronized(this) { polling = false } }
    }

    private fun put(d: Disc) { discs.value = discs.value + (d.drive to d) }

    /** 重新联网查一次（换了一张同 ID 的盘或上次没查到时） */
    fun relookup(drive: String) {
        val cur = discs.value[drive] ?: return
        CdMeta.forget(cur.id)
        discs.value = discs.value - drive
        refresh()
    }

    val canEject: Boolean get() = host?.canEject == true
    fun eject(drive: String): Boolean = runCatching { host?.eject(drive) == true }.getOrDefault(false)
    fun label(drive: String): String = host?.label(drive) ?: drive

    fun trackId(discId: String, n: Int) = "cd:$discId:$n"

    /** 没查到歌名时的「音轨 01」 */
    fun placeholder(n: Int) = tr("音轨") + " " + n.toString().padStart(2, '0')

    internal fun tracks(id: String, toc: CdToc, album: CdAlbum?): List<Track> = toc.audio.map { n ->
        val s = album?.tracks?.get(n)
        Track(
            trackId(id, n), s?.title?.ifBlank { null } ?: placeholder(n), s?.artist?.ifBlank { null } ?: album?.artist?.ifBlank { null } ?: tr("未知艺人"),
            album?.title.orEmpty(), toc.durationMs(n), album?.cover, src = trackId(id, n),
        )
    }

    fun byId(id: String): Track? = discs.value.values.firstNotNullOfOrNull { d -> d.tracks.firstOrNull { it.id == id } }

    /** 查到了真正的歌名（不是「音轨 01」），才值得去找歌词 */
    fun named(id: String): Boolean {
        val parts = id.split(':'); val n = parts.getOrNull(2)?.toIntOrNull() ?: return false
        return discs.value.values.any { it.id == parts.getOrNull(1) && it.album?.tracks?.get(n)?.title?.isNotBlank() == true }
    }

    /** 「cd:光盘 ID:轨号」→ 本机的播放地址；盘已经取出时报错 */
    fun playUrl(src: String): String {
        val parts = src.split(':')
        val n = parts.getOrNull(2)?.toIntOrNull() ?: throw SourceError("CD 曲目地址不对")
        val d = discs.value.values.firstOrNull { it.id == parts.getOrNull(1) } ?: throw SourceError(tr("光驱里没有这张 CD"), ErrCode.NOT_FOUND)
        return host?.url(d.drive, n) ?: throw SourceError(tr("读不了这条音轨"))
    }

    /** 自动找歌词：各音源里最像的那首，有歌词就用 */
    suspend fun lyric(id: String): LyricData? {
        if (!named(id)) return null
        val t = byId(id) ?: return null
        return LyricSources.candidates(t).firstOrNull { it.lyric != null }?.lyric
    }
}
