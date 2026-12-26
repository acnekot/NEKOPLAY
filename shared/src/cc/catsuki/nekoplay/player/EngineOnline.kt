package cc.catsuki.nekoplay

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

internal data class EngineMedia(val url: String?, val key: String, val format: String, val level: String = "", val cached: Boolean = true,
    val kbps: Int = 0, val trial: String? = null, val localKbps: Int = 0) {
    companion object {
        fun online(id: String, stream: Stream) = EngineMedia(stream.url, EngineCache.key(id, stream.level), stream.format, stream.level, false, stream.kbps, stream.trial)

        fun local(t: Track, hit: Pair<String, String>?): EngineMedia? {
            if (t.src != null) {
                if (t.src.startsWith("cd:")) return EngineMedia(CdLib.playUrl(t.src), "loc_${t.id}", "wav")
                val url = if (t.src.startsWith("dav:")) DavMusic.playUrl(t.src) else t.src
                return EngineMedia(url, "loc_${t.id}", t.src.substringAfterLast('.', "").takeIf { it.length in 2..4 }?.lowercase() ?: "")
            }
            Downloads.file(t.id)?.let {
                val rate = if (t.durationMs > 0) (it.length() * 8 / t.durationMs).toInt() else 0
                return EngineMedia(it.toURI().toString(), "dl_${t.id}", it.extension.lowercase(), localKbps = rate)
            }
            return hit?.let { EngineMedia(null, EngineCache.key(t.id, it.first), it.second, it.first) }
        }
    }
}

internal object EngineOnline {
    fun prefetch(scope: CoroutineScope, state: PlayState, quality: Int, cached: (String) -> Pair<String, String>?) {
        if (state.mode == Mode.SHUFFLE || state.queue.size < 2) return
        val track = state.queue[(state.index + 1) % state.queue.size]
        scope.launch {
            // 下一首的响度趁这首刚开始放就测好，接上时直接用准确值
            val local = EngineMedia.local(track, cached(track.id).takeUnless { Plat.isDesktop })
            if (local != null) { VolumeNorm.prepare(track, local.url, local.key); return@launch }
            if (track.src == null && Downloads.file(track.id) == null && cached(track.id) == null) {
                val r = runCatching { SourcePlayback.resolve(track.id, quality, MediaPurpose.PRELOAD) }.getOrNull() ?: return@launch
                if (!r.restricted && r.borrowed == null) r.stream?.let { VolumeNorm.prepare(track, it.url, EngineCache.key(track.id, it.level)) }
            }
        }
    }

    fun queue(audio: Audio, prefs: KV?, track: Track, result: SourcePlayback.Result): Stream? {
        if (result.restricted) return null // Resolve again at the playback boundary, before handing anything to audio.
        val stream = result.requireStream()
        val key = EngineCache.key(track.id, stream.level)
        VolumeNorm.prepare(track, stream.url, key)
        audio.queueNext(stream.url, key, track)
        prefs?.edit()?.putString("fmt_$key", stream.format)?.apply()
        return stream
    }

    fun open(audio: Audio, prefs: KV?, track: Track, result: SourcePlayback.Result, at: Long, play: Boolean): SourcePlayback.Result {
        val borrowed = result.borrowed
        if (borrowed != null) {
            if (play && borrowed.use { audio.openOnline(result.requireStream().url, at, true, track) }) return result
            return open(audio, prefs, track, checkNotNull(result.fallback), at, play)
        }
        val stream = result.requireStream()
        if (result.restricted) {
            audio.openOnline(stream.url, at, play, track)
        } else {
            val key = EngineCache.key(track.id, stream.level)
            audio.open(stream.url, key, at, play, track)
            prefs?.edit()?.putString("fmt_$key", stream.format)?.apply()
        }
        return result
    }
}
