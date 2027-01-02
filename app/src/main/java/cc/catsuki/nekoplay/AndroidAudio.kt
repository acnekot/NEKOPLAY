package cc.catsuki.nekoplay

import android.content.Context
import android.os.Build
import android.os.Looper
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.ForwardingPlayer
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.database.StandaloneDatabaseProvider
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.datasource.HttpDataSource
import androidx.media3.datasource.cache.CacheDataSource
import androidx.media3.datasource.cache.ContentMetadata
import androidx.media3.datasource.cache.LeastRecentlyUsedCacheEvictor
import androidx.media3.datasource.cache.SimpleCache
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.hls.HlsMediaSource
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import java.io.File

/**
 * 断网时别太快放弃：连不上、读到一半断开的，隔几秒再试，大约一分钟还不行才报错，由 Engine 接着等（[NetRetry]）。
 * 这期间播放器还在「缓冲」，通知栏照常能暂停，播放服务也还是前台服务。地址过期、文件坏了这些照旧三次就报错。
 */
@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
internal object NetPatience : androidx.media3.exoplayer.upstream.DefaultLoadErrorHandlingPolicy() {
    private const val NET_TRIES = 12
    private const val OTHER_TRIES = 3
    fun network(e: Throwable?): Boolean = generateSequence(e) { it.cause }.take(8)
        .any { it is HttpDataSource.HttpDataSourceException && it !is HttpDataSource.InvalidResponseCodeException && it !is HttpDataSource.InvalidContentTypeException && it !is HttpDataSource.CleartextNotPermittedException }
    override fun getMinimumLoadableRetryCount(dataType: Int): Int = NET_TRIES
    override fun getRetryDelayMsFor(info: androidx.media3.exoplayer.upstream.LoadErrorHandlingPolicy.LoadErrorInfo): Long {
        val ms = super.getRetryDelayMsFor(info)
        return if (ms != C.TIME_UNSET && info.errorCount > OTHER_TRIES && !network(info.exception)) C.TIME_UNSET else ms
    }
}

/** 两台播放器共用的东西：1GB 播放缓存、网络数据源、仪表采样，以及「哪台是主播放器」 */
@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
class ExoShared(c: Context) {
    /** 仪表采样（只收主播放器的 PCM） */
    val tap = AndroidTap()
    val cache = SimpleCache(File(c.cacheDir, "audio"), LeastRecentlyUsedCacheEvictor(Covers.SONGS), StandaloneDatabaseProvider(c))
    val upstream: DataSource.Factory
    val hlsFactory: HlsMediaSource.Factory
    val onlineFactory: DefaultMediaSourceFactory
    /** 读写播放缓存的数据源（播放和混音分析共用，key 一致） */
    val cached: CacheDataSource.Factory
    /** 主播放器：通知栏 / 锁屏 / 状态栏歌词跟着它 */
    val lead = kotlinx.coroutines.flow.MutableStateFlow<ExoAudio?>(null)
    init {
        val http = DefaultHttpDataSource.Factory().setUserAgent("Mozilla/5.0").setConnectTimeoutMs(10_000).setReadTimeoutMs(15_000)
        // 地址里带账号密码（WebDAV 音乐 https://用户:密码@主机/…）：去掉并改成 Basic 认证头；
        // 音源插件声明的 CDN 请求头（MediaHeaders：Referer / Origin / UA）在这里附加，防 403
        upstream = androidx.media3.datasource.ResolvingDataSource.Factory(http) { spec ->
            val hs = MediaHeaders.forHost(spec.uri.host.orEmpty())
            val s0 = if (hs.isEmpty()) spec else spec.withAdditionalHeaders(hs)
            val ui = s0.uri.encodedUserInfo
            if (ui.isNullOrEmpty()) s0
            else s0.withUri(s0.uri.buildUpon().encodedAuthority(s0.uri.encodedAuthority!!.substringAfter('@')).build())
                .withAdditionalHeaders(mapOf("Authorization" to "Basic " + android.util.Base64.encodeToString(android.net.Uri.decode(ui).toByteArray(), android.util.Base64.NO_WRAP)))
        }
        hlsFactory = HlsMediaSource.Factory(upstream).setLoadErrorHandlingPolicy(NetPatience)
        onlineFactory = DefaultMediaSourceFactory(upstream).setLoadErrorHandlingPolicy(NetPatience)
        cached = CacheDataSource.Factory().setCache(cache).setUpstreamDataSourceFactory(upstream).setFlags(CacheDataSource.FLAG_IGNORE_CACHE_ON_ERROR)
    }
}

/**
 * 一台 ExoPlayer；player 给通知栏 / 锁屏用（上一首下一首走 Engine 的队列）。
 * 混音过渡时有两台：[lead] 那台拿音频焦点、通知栏和仪表采样，另一台只出声。
 */
@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
class ExoAudio(private val c: Context, private val sh: ExoShared, lead: Boolean) : cc.catsuki.nekoplay.mix.MixDeck {
    override var listener: Audio.Listener? = null
    // 固定一个音频会话，效果器都挂在这个会话上
    private val sessionId = (c.getSystemService(Context.AUDIO_SERVICE) as android.media.AudioManager).generateAudioSessionId()
    private var dyn: android.media.audiofx.DynamicsProcessing? = null
    private var eqOld: android.media.audiofx.Equalizer? = null
    private var bassFx: android.media.audiofx.BassBoost? = null
    private var virtFx: android.media.audiofx.Virtualizer? = null
    private var loudFx: android.media.audiofx.LoudnessEnhancer? = null
    val exo: ExoPlayer
    val player: Player
    private val cache get() = sh.cache
    private val hlsFactory get() = sh.hlsFactory
    private val onlineFactory get() = sh.onlineFactory
    /** 过渡用的低音 / 滤波 */
    private val mixFx = MixProcessor()
    /** 音量均衡的增益（满音量也能提升；无缝接歌时按帧数在交界处换） */
    private val norm = NormProcessor()
    private var nextId: String? = null
    @Volatile private var leading = lead
    private val attrs = AudioAttributes.Builder().setUsage(C.USAGE_MEDIA).setContentType(C.AUDIO_CONTENT_TYPE_MUSIC).build()
    /** 只有主播放器的声音进仪表；换主时把这台的格式补告诉 tap */
    private val tapGate = object : androidx.media3.exoplayer.audio.TeeAudioProcessor.AudioBufferSink {
        @Volatile var fmt = Triple(48000, 2, C.ENCODING_PCM_16BIT)
        override fun flush(sampleRateHz: Int, channelCount: Int, encoding: Int) {
            fmt = Triple(sampleRateHz, channelCount, encoding)
            if (leading) sh.tap.flush(sampleRateHz, channelCount, encoding)
        }
        override fun handleBuffer(buffer: java.nio.ByteBuffer) { if (leading) sh.tap.handleBuffer(buffer) }
    }
    init {
        // 多缓冲一点：过隧道、换网络断一会儿也不停；一次多取一些，后台联网的次数反而少。省内存模式照旧
        val low = c.getSharedPreferences("ui", Context.MODE_PRIVATE).getBoolean("lowMem", false) // 这时界面设置还没读进来
        val lc = DefaultLoadControl.Builder().setBufferDurationsMs(if (low) 15_000 else 45_000, if (low) 25_000 else 90_000, 1_500, 4_000)
            .setTargetBufferBytes((if (low) 4 else 12) * 1024 * 1024).build()
        // 音频处理链：混音过渡的低音 / 滤波 → TeeAudioProcessor 给仪表；其余（变速、静音跳过）保持默认
        val rf = object : androidx.media3.exoplayer.DefaultRenderersFactory(c) {
            override fun buildAudioSink(context: Context, enableFloatOutput: Boolean, enableAudioTrackPlaybackParams: Boolean): androidx.media3.exoplayer.audio.AudioSink =
                androidx.media3.exoplayer.audio.DefaultAudioSink.Builder(context)
                    .setAudioProcessors(arrayOf(mixFx, norm, androidx.media3.exoplayer.audio.TeeAudioProcessor(tapGate)))
                    .setEnableFloatOutput(enableFloatOutput).setEnableAudioTrackPlaybackParams(enableAudioTrackPlaybackParams).build()
        }
        exo = ExoPlayer.Builder(c, rf).setLoadControl(lc).setMediaSourceFactory(DefaultMediaSourceFactory(sh.cached).setLoadErrorHandlingPolicy(NetPatience))
            // 锁屏后缓冲时也别让 CPU 和 Wi-Fi 睡过去；暂停就放开
            .setWakeMode(C.WAKE_MODE_NETWORK)
            .setAudioAttributes(attrs, lead)
            .setHandleAudioBecomingNoisy(true).setLooper(Looper.getMainLooper()).build()
        exo.setAudioSessionId(sessionId)
        exo.addListener(object : Player.Listener {
            override fun onIsPlayingChanged(p: Boolean) { listener?.onPlaying(p) }
            override fun onPlaybackStateChanged(s: Int) {
                listener?.onBuffering(s == Player.STATE_BUFFERING)
                if (s == Player.STATE_ENDED) listener?.onEnded()
            }
            override fun onPlayerError(e: PlaybackException) { listener?.onError(e.errorCodeName, NetPatience.network(e)) }
            // 来电、别的应用出声、拔耳机：停着时网络回来不能自己又放起来
            override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
                if (!playWhenReady && leading && (reason == Player.PLAY_WHEN_READY_CHANGE_REASON_AUDIO_FOCUS_LOSS ||
                        reason == Player.PLAY_WHEN_READY_CHANGE_REASON_AUDIO_BECOMING_NOISY)) Engine.halt()
            }
            // 无缝播放：自动接到排好的下一首 → 把上一首从播放器里拿掉，告诉 Engine
            override fun onMediaItemTransition(item: MediaItem?, reason: Int) {
                if (reason == Player.MEDIA_ITEM_TRANSITION_REASON_AUTO && exo.currentMediaItemIndex > 0) {
                    val t = Engine.state.value.queue.firstOrNull { it.id == item?.mediaId }
                    norm.advanced(t?.let { VolumeNorm.linear(VolumeNorm.gainDbFor(it)) } ?: 1f); nextId = null
                    exo.removeMediaItems(0, exo.currentMediaItemIndex); listener?.onAdvanced()
                }
            }
        })
        player = object : ForwardingPlayer(exo) {
            override fun getAvailableCommands(): Player.Commands = super.getAvailableCommands().buildUpon()
                .add(Player.COMMAND_SEEK_TO_NEXT).add(Player.COMMAND_SEEK_TO_PREVIOUS)
                .add(Player.COMMAND_SEEK_TO_NEXT_MEDIA_ITEM).add(Player.COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM).build()
            override fun isCommandAvailable(command: Int) = availableCommands.contains(command)
            // 通知栏、锁屏、耳机直接按到播放器上：在等网络时里面还是上一首，要 Engine 来接
            override fun play() { if (!Engine.systemPlay()) super.play() }
            override fun pause() { Engine.halt(); super.pause() }
            override fun seekToNext() = Engine.next()
            override fun seekToNextMediaItem() = Engine.next()
            override fun seekToPrevious() = Engine.prev()
            override fun seekToPreviousMediaItem() = Engine.prev()
            // 通知栏 / 锁屏拖进度也要告诉均衡处理器新位置
            override fun seekTo(positionMs: Long) { norm.anchor(positionMs); super.seekTo(positionMs) }
            override fun hasNextMediaItem() = true
            override fun hasPreviousMediaItem() = true
        }
    }
    private fun isHls(url: String?) = url != null && (url.substringBefore('?').endsWith(".m3u8", ignoreCase = true) || ".m3u8" in url.lowercase())
    private fun artworkUri(cover: String?) = cover?.let { android.net.Uri.parse(MediaHeaders.resize(it, 512)) }
    override fun open(url: String?, cacheKey: String, startMs: Long, autoplay: Boolean, meta: Track) {
        open(url, cacheKey, startMs, autoplay, meta, onlineOnly = false)
    }
    override fun openOnline(url: String, startMs: Long, autoplay: Boolean, meta: Track) =
        open(url, "", startMs, autoplay, meta, onlineOnly = true)
    override fun clearOnline() { exo.stop(); exo.clearMediaItems() }

    private fun open(url: String?, cacheKey: String, startMs: Long, autoplay: Boolean, meta: Track, onlineOnly: Boolean) {
        nextId = null
        norm.restart(VolumeNorm.linear(VolumeNorm.gainDbFor(meta)))
        norm.anchor(startMs)
        val hls = isHls(url)
        val item = item(url, cacheKey, meta, withCacheKey = !hls && !onlineOnly)
        when {
            url?.startsWith("file:") == true || url?.startsWith("content:") == true ->
                exo.setMediaSource(androidx.media3.exoplayer.source.ProgressiveMediaSource.Factory(androidx.media3.datasource.DefaultDataSource.Factory(c)).createMediaSource(item), startMs)
            hls -> exo.setMediaSource(hlsFactory.createMediaSource(item), startMs)
            onlineOnly -> exo.setMediaSource(onlineFactory.createMediaSource(item), startMs)
            else -> exo.setMediaItem(item, startMs)
        }
        if (lastRateSpeed != 1f || lastRatePitch) { lastRateSpeed = 1f; lastRatePitch = false; runCatching { exo.playbackParameters = androidx.media3.common.PlaybackParameters.DEFAULT } }
        exo.prepare(); exo.playWhenReady = autoplay
    }
    private fun item(url: String?, cacheKey: String, meta: Track, withCacheKey: Boolean = true): MediaItem {
        val m = MediaMetadata.Builder().setTitle(meta.title).setArtist(meta.artist).setAlbumTitle(meta.album)
            .setArtworkUri(artworkUri(meta.cover)).build()
        return MediaItem.Builder().setUri(url ?: "cache://${meta.id}").apply { if (withCacheKey) setCustomCacheKey(cacheKey) }.setMediaId(meta.id).setMediaMetadata(m).build()
    }
    override fun queueNext(url: String?, cacheKey: String, meta: Track) {
        clearNext()
        nextId = meta.id
        norm.schedule(VolumeNorm.linear(VolumeNorm.gainDbFor(meta)), exo.duration.takeIf { it != C.TIME_UNSET && it > 0 } ?: -1L)
        val hls = isHls(url)
        val it = item(url, cacheKey, meta, withCacheKey = !hls)
        when {
            url?.startsWith("file:") == true || url?.startsWith("content:") == true ->
                exo.addMediaSource(androidx.media3.exoplayer.source.ProgressiveMediaSource.Factory(androidx.media3.datasource.DefaultDataSource.Factory(c)).createMediaSource(it))
            hls -> exo.addMediaSource(hlsFactory.createMediaSource(it))
            else -> exo.addMediaItem(it)
        }
    }
    override fun clearNext() { nextId = null; norm.clearNext(); val n = exo.mediaItemCount; val cur = exo.currentMediaItemIndex; if (n > cur + 1) exo.removeMediaItems(cur + 1, n) }
    override fun play() = exo.play()
    override fun pause() = exo.pause()
    override fun seek(ms: Long) { norm.anchor(ms); exo.seekTo(ms) }
    override val isPlaying get() = exo.isPlaying
    override val idle get() = exo.playbackState == Player.STATE_IDLE
    override val position get() = exo.currentPosition
    override val buffered get() = exo.bufferedPosition
    override val duration get() = exo.duration.takeIf { it != C.TIME_UNSET && it > 0 } ?: 0L
    override fun isCached(key: String): Boolean {
        val len = ContentMetadata.getContentLength(cache.getContentMetadata(key))
        return len > 0 && cache.isCached(key, 0, len)
    }
    override fun cacheBytes() = cache.cacheSpace
    override fun clearCache() { cache.keys.toList().forEach { cache.removeResource(it) } }
    override var volume: Float get() = exo.volume; set(v) { exo.volume = v }
    override fun setNormGain(trackId: String, db: Float) {
        val g = VolumeNorm.linear(db)
        if (trackId == nextId) norm.updateNext(g) else if (trackId == exo.currentMediaItem?.mediaId) norm.setCurrent(g)
    }

    // ---------- 混音过渡（MixDeck）----------
    override fun setMixFx(lowDb: Float, hpHz: Float, lpHz: Float) { mixFx.lowDb = lowDb; mixFx.hpHz = hpHz; mixFx.lpHz = lpHz }
    override fun livePosition(): Long = exo.currentPosition
    /** 换主：先让旧的主播放器放掉音频焦点，再让新的拿（同一个 App 里两台都要焦点会互相把对方暂停） */
    override fun setLead(lead: Boolean) {
        if (lead == leading && (!lead || sh.lead.value === this)) return
        leading = lead
        exo.setAudioAttributes(attrs, lead)
        if (lead) { tapGate.fmt.let { (r, ch, e) -> sh.tap.flush(r, ch, e) }; sh.lead.value = this }
    }

    /** 通知栏歌词：把当前 MediaItem 的「歌手」那行换成歌词（null = 恢复原样）。同一个地址只改元数据，不会重新加载 */
    fun setLyric(line: String?) {
        val item = exo.currentMediaItem ?: return
        val t = Engine.state.value.current ?: return
        if (item.mediaId != t.id) return
        val m = item.mediaMetadata.buildUpon().setArtist(line ?: t.artist).setSubtitle(line ?: t.artist).build()
        runCatching { exo.replaceMediaItem(exo.currentMediaItemIndex, item.buildUpon().setMediaMetadata(m).build()) }
    }

    override fun info(): AudioInfo? {
        val f = exo.audioFormat ?: return null
        val codec = when (f.sampleMimeType) { "audio/flac" -> "flac"; "audio/mpeg" -> "mp3"; "audio/mp4a-latm" -> "aac"; "audio/opus" -> "opus"; "audio/vorbis" -> "ogg"; "audio/raw" -> "pcm"; else -> f.sampleMimeType?.substringAfter('/') ?: "?" }
        var bits = when (f.pcmEncoding) { C.ENCODING_PCM_16BIT -> 16; C.ENCODING_PCM_24BIT -> 24; C.ENCODING_PCM_32BIT, C.ENCODING_PCM_FLOAT -> 32; C.ENCODING_PCM_8BIT -> 8; else -> 0 }
        if (bits == 0 && codec == "flac") runCatching {
            val b = f.initializationData.firstOrNull() ?: return@runCatching
            val o = if (b.size >= 4 && b[0] == 'f'.code.toByte() && b[1] == 'L'.code.toByte()) 8 else 0
            bits = (((b[o + 12].toInt() and 1) shl 4) or ((b[o + 13].toInt() and 0xF0) ushr 4)) + 1
        }
        val kbps = listOf(f.bitrate, f.averageBitrate, f.peakBitrate).firstOrNull { it > 0 }?.div(1000) ?: 0
        return AudioInfo(codec, f.sampleRate.coerceAtLeast(0), bits, f.channelCount.coerceAtLeast(0), kbps)
    }

    private var lastRateSpeed = 1f
    private var lastRatePitch = false

    override fun setRate(speed: Float, pitchLinked: Boolean) {
        val s = if (speed.isFinite()) speed.coerceIn(0.25f, 4f) else 1f
        val p = if (pitchLinked) s.coerceAtMost(3.2f) else 1f
        android.os.Handler(Looper.getMainLooper()).post {
            if (kotlin.math.abs(s - lastRateSpeed) < 0.02f && pitchLinked == lastRatePitch && s != 1f) return@post
            lastRateSpeed = s; lastRatePitch = pitchLinked
            runCatching { exo.playbackParameters = androidx.media3.common.PlaybackParameters(s, p) }
        }
    }

    override fun applyFx(fx: Fx) {
        val on = fx.on
        if (Build.VERSION.SDK_INT >= 28) runCatching {
            val d = dyn ?: android.media.audiofx.DynamicsProcessing(0, sessionId,
                android.media.audiofx.DynamicsProcessing.Config.Builder(android.media.audiofx.DynamicsProcessing.VARIANT_FAVOR_FREQUENCY_RESOLUTION, 2,
                    true, 10, false, 0, false, 0, false).build()).also { dyn = it }
            val eq = android.media.audiofx.DynamicsProcessing.Eq(true, true, 10)
            for (i in 0 until 10) {
                val upper = if (i < 9) kotlin.math.sqrt(Fx.FREQS[i].toFloat() * Fx.FREQS[i + 1]) else 20000f
                eq.getBand(i).apply { isEnabled = true; cutoffFrequency = upper; gain = fx.bands[i] }
            }
            d.setPreEqAllChannelsTo(eq)
            d.enabled = on
        } else runCatching {
            val e = eqOld ?: android.media.audiofx.Equalizer(0, sessionId).also { eqOld = it }
            val (lo, hi) = e.bandLevelRange.let { it[0] to it[1] }
            for (b in 0 until e.numberOfBands) {
                val center = e.getCenterFreq(b.toShort()) / 1000f
                val i = Fx.FREQS.indices.minBy { kotlin.math.abs(kotlin.math.ln(Fx.FREQS[it] / center)) }
                e.setBandLevel(b.toShort(), (fx.bands[i] * 100).toInt().coerceIn(lo.toInt(), hi.toInt()).toShort())
            }
            e.enabled = on
        }
        runCatching { (bassFx ?: android.media.audiofx.BassBoost(0, sessionId).also { bassFx = it }).apply { setStrength((fx.bass * 1000).toInt().toShort()); enabled = on && fx.bass > 0 } }
        runCatching { (virtFx ?: android.media.audiofx.Virtualizer(0, sessionId).also { virtFx = it }).apply { setStrength((fx.surround * 1000).toInt().toShort()); enabled = on && fx.surround > 0 } }
        runCatching { (loudFx ?: android.media.audiofx.LoudnessEnhancer(sessionId).also { loudFx = it }).apply { setTargetGain((fx.loud * 1000).toInt()); enabled = on && fx.loud > 0 } }
    }
}
