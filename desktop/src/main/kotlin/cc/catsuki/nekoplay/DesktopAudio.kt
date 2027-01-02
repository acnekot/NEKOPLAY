@file:Suppress("ktlint:standard:function-naming")

package cc.catsuki.nekoplay

import com.sun.jna.Library
import com.sun.jna.Native
import com.sun.jna.Pointer
import com.sun.jna.ptr.DoubleByReference
import java.io.File

/** libmpv 的最小 JNA 绑定 */
internal interface Mpv : Library {
    fun mpv_create(): Pointer?
    fun mpv_initialize(h: Pointer): Int
    fun mpv_set_option_string(h: Pointer, name: String, v: String): Int
    fun mpv_command(h: Pointer, args: Array<String?>): Int
    fun mpv_set_property_string(h: Pointer, name: String, v: String): Int
    fun mpv_get_property_string(h: Pointer, name: String): Pointer?
    fun mpv_get_property(h: Pointer, name: String, format: Int, out: DoubleByReference): Int
    fun mpv_free(p: Pointer)
    fun mpv_observe_property(h: Pointer, replyUserdata: Long, name: String, format: Int): Int
    fun mpv_wait_event(h: Pointer, timeout: Double): Pointer?
    fun mpv_wakeup(h: Pointer)
    fun mpv_terminate_destroy(h: Pointer)
}

/** libmpv 只加载一次：主播放器、混音用的第二台播放器、分析解码都用它 */
internal object MpvLib {
    val errors = ArrayList<String>()
    val lib: Mpv? by lazy {
        val bundled = System.getProperty("compose.application.resources.dir")?.let { File(it) }
            ?.listFiles { f -> f.name.startsWith("libmpv") && (f.name.endsWith(".dll") || f.name.endsWith(".dylib") || f.name.contains(".so")) }
            ?.sortedBy { it.name.length }?.map { it.absolutePath } ?: emptyList()
        (bundled + listOf("mpv", "libmpv-2", "mpv-2", "libmpv", "mpv.2")).firstNotNullOfOrNull { n ->
            runCatching { Native.load(n, Mpv::class.java, mapOf(Library.OPTION_STRING_ENCODING to "UTF-8")) }.onFailure { e -> if (errors.size < 3 && (n.contains('/') || n.contains('\\'))) errors += "${File(n).name}: ${e.message?.lineSequence()?.firstOrNull()}" }.getOrNull()
        }
    }
}

/**
 * 桌面播放内核：libmpv（支持 FLAC / 边下边播，占用低）。
 * Windows 需要把 libmpv-2.dll 放在程序目录；macOS / Linux 装 mpv 即可。
 * 加载失败时界面照常可用，只是播放会提示错误。
 */
internal class MpvAudio(tag: String = "", private val cache: DesktopAudioCache? = null) : cc.catsuki.nekoplay.mix.MixDeck {
    override var listener: Audio.Listener? = null
    private val logFile = File(System.getProperty("user.home"), if (System.getProperty("os.name").lowercase().contains("win")) "AppData/Roaming/NEKOPLAY/mpv$tag.log" else ".nekoplay/mpv$tag.log").apply {
        parentFile?.mkdirs()
        // 启动时截断超过 1MB 的历史日志，避免长期运行后单文件无限膨胀
        if (exists() && length() > 1_048_576L) runCatching { delete() }
    }
    private fun lastLogError(): String? = runCatching {
        if (!logFile.exists()) return@runCatching null
        val tail = java.io.RandomAccessFile(logFile, "r").use { raf ->
            val len = raf.length()
            val take = minOf(len, 32_768L).toInt()
            raf.seek(len - take)
            val buf = ByteArray(take)
            raf.readFully(buf)
            String(buf, Charsets.UTF_8)
        }
        tail.lineSequence().toList().takeLast(200).lastOrNull { l -> Regex("\\]\\[[ef]\\]|error|failed|Failed|Cannot|cannot", RegexOption.IGNORE_CASE).containsMatchIn(l) }
            ?.substringAfter("] ")?.trim()?.take(160)
    }.getOrNull()
    @Volatile private var openedAt = 0L
    private val newLoadfile: Boolean by lazy {
        val v = runCatching { str("mpv-version") }.getOrNull() ?: return@lazy true
        val m = Regex("(\\d+)\\.(\\d+)").find(v) ?: return@lazy true
        val (a, b) = m.destructured
        a.toInt() > 0 || b.toInt() >= 38
    }
    @Volatile private var failed = false
    @Volatile private var onlineOnly = false
    private val loadErrors get() = MpvLib.errors
    private val lib: Mpv? = MpvLib.lib
    private val h: Pointer? = lib?.mpv_create()?.also { h ->
        lib.mpv_set_option_string(h, "vid", "no")
        lib.mpv_set_option_string(h, "keep-open", "yes")
        lib.mpv_set_option_string(h, "idle", "yes")
        lib.mpv_set_option_string(h, "user-agent", "Mozilla/5.0")
        lib.mpv_set_option_string(h, "cache", "yes")
        lib.mpv_set_option_string(h, "demuxer-max-bytes", "64MiB")
        lib.mpv_set_option_string(h, "demuxer-max-back-bytes", "16MiB")
        lib.mpv_set_option_string(h, "audio-buffer", "0.5")
        lib.mpv_set_option_string(h, "log-file", logFile.absolutePath)
        lib.mpv_initialize(h)
        // 监听关键播放状态属性，配合 mpv_wait_event 替代固定高频轮询
        listOf("pause", "eof-reached", "paused-for-cache", "playlist-pos", "idle-active", "duration").forEach { prop ->
            lib.mpv_observe_property(h, 0L, prop, 0)
        }
    }
    @Volatile private var opened = false
    @Volatile private var playing = false
    @Volatile private var ended = false
    @Volatile private var resetState = false
    @Volatile private var pos = 0L
    @Volatile private var bufPos = 0L
    /** 总时长只认「正在放的这首」：loadfile 是异步的，刚切歌时 mpv 可能还报上一首的 duration */
    @Volatile private var curSrc: String? = null
    @Volatile private var nextSrc: String? = null
    @Volatile private var dur = 0L

    // ---------- 音量均衡 ----------
    /** mpv 0.37+ 有 volume-gain（dB，叠在音量之后）：能当单文件选项带给排好的下一首，接上那一刻就生效 */
    private val hasGain: Boolean by lazy { lib != null && h != null && runCatching { str("volume-gain") != null }.getOrDefault(false) }
    @Volatile private var curId: String? = null
    @Volatile private var nextId: String? = null
    @Volatile private var curDb = 0f
    @Volatile private var nextDb = 0f
    @Volatile private var nextBaked = 0f
    private fun dbText(db: Float) = "%.2f".format(java.util.Locale.US, db.coerceIn(-40f, 12f))
    private fun gainOpt(db: Float) = if (hasGain) ",volume-gain=${dbText(db)}" else ""
    private fun pushVolume() {
        val hh = h ?: return
        // 老版本 mpv 没有 volume-gain：乘进音量（mpv 音量最高 130%，能提升 2.3 dB）
        val v = if (hasGain) volume else volume * VolumeNorm.linear(curDb)
        lib!!.mpv_set_property_string(hh, "volume", "%.1f".format(java.util.Locale.US, (v * 100).coerceIn(0f, 130f)))
    }
    private fun pushGain() {
        val hh = h ?: return
        if (hasGain) lib!!.mpv_set_property_string(hh, "volume-gain", dbText(curDb)) else pushVolume()
    }
    override fun setNormGain(trackId: String, db: Float) {
        when (trackId) {
            curId -> { curDb = db; pushGain() }
            nextId -> nextDb = db
        }
    }

    init {
        val ll = lib
        val hh = h
        if (ll != null && hh != null) {
            // lastPlaying / lastBuf 仅在 AWT EDT 上读写，避免与 mpv-events 线程竞争
            var lastPlaying = false
            var lastBuf = false
            Thread {
                while (true) {
                    val waitSec = when { !opened -> 2.0; !playing -> 1.0; else -> 0.2 }
                    val first = ll.mpv_wait_event(hh, waitSec)
                    if (first != null && first.getInt(0) == 1) break
                    // 排空已就绪事件队列，避免长时间播放堆积内部事件
                    while (true) {
                        val ev = ll.mpv_wait_event(hh, 0.0) ?: break
                        val evId = ev.getInt(0)
                        if (evId == 0) break
                        if (evId == 1) return@Thread
                    }
                    if (!opened) continue
                    val doReset = resetState
                    if (doReset) resetState = false
                    val paused = str("pause") == "yes"
                    val eof = str("eof-reached") == "yes"
                    val pp = str("playlist-pos")?.toIntOrNull() ?: 0
                    if (pp > 0) {
                        cmd("playlist-remove", "0"); curSrc = nextSrc; nextSrc = null; dur = 0
                        // 下一首的增益已经作为单文件选项带上了；排好之后才测完、值变了的，这里补上
                        curId = nextId; nextId = null; curDb = nextDb
                        if (!hasGain || nextDb != nextBaked) pushGain()
                        java.awt.EventQueue.invokeLater { listener?.onAdvanced() }
                    }
                    val buf = str("paused-for-cache") == "yes"
                    if (!failed && System.currentTimeMillis() - openedAt > 4000 && str("idle-active") == "yes" && str("path").isNullOrEmpty()) {
                        failed = true; opened = false; playing = false
                        val why = if (onlineOnly) null else lastLogError()
                        java.awt.EventQueue.invokeLater {
                            lastPlaying = false; lastBuf = false
                            listener?.onPlaying(false)
                            listener?.onError("播放内核打不开这首歌" + (why?.let { "：$it" } ?: "") + "（日志：${logFile.absolutePath}）")
                        }
                        continue
                    }
                    pos = (num("time-pos") * 1000).toLong()
                    bufPos = (num("demuxer-cache-time") * 1000).toLong()
                    if (dur <= 0 && curSrc != null && str("path") == curSrc) dur = (num("duration") * 1000).toLong().coerceAtLeast(0)
                    val nowPlaying = !paused && !eof
                    playing = nowPlaying
                    java.awt.EventQueue.invokeLater {
                        if (doReset) { lastPlaying = false; lastBuf = false }
                        if (nowPlaying != lastPlaying) { lastPlaying = nowPlaying; listener?.onPlaying(nowPlaying) }
                        if (buf != lastBuf) { lastBuf = buf; listener?.onBuffering(buf) }
                        if (eof && !ended) { ended = true; listener?.onEnded() }
                    }
                }
            }.apply { isDaemon = true; name = "mpv-events" }.start()
        }
    }

    override fun info(): AudioInfo? = runCatching {
        if (lib == null || h == null) return null
        val codec = str("audio-codec-name") ?: return null
        val fmt = str("audio-params/format") ?: ""
        val bits = when { fmt.startsWith("s16") -> 16; fmt.startsWith("s32") -> if (codec == "flac") 24 else 32; fmt.startsWith("u8") -> 8; else -> 0 }
        AudioInfo(codec, str("audio-params/samplerate")?.toIntOrNull() ?: 0, bits, str("audio-params/channel-count")?.toIntOrNull() ?: 0, (str("audio-bitrate")?.toDoubleOrNull() ?: 0.0).toInt() / 1000)
    }.getOrNull()
    private fun str(n: String): String? { val p = lib!!.mpv_get_property_string(h!!, n) ?: return null; val s = p.getString(0, "UTF-8"); lib.mpv_free(p); return s }
    private fun num(n: String): Double { val r = DoubleByReference(); return if (lib!!.mpv_get_property(h!!, n, 5, r) >= 0) r.value else 0.0 }
    private fun cmd(vararg a: String) { lib?.mpv_command(h!!, arrayOf(*a, null)) }

    /** 每首歌按地址取音源插件声明的 CDN 请求头（MediaHeaders），没有就恢复默认 */
    private fun applyStreamHeaders(url: String) {
        val hh = h ?: return
        val hs = MediaHeaders.forUrl(url)
        lib?.mpv_set_property_string(hh, "referrer", hs["Referer"] ?: "")
        lib?.mpv_set_property_string(hh, "user-agent", hs["User-Agent"] ?: "Mozilla/5.0")
        lib?.mpv_set_property_string(hh, "http-header-fields", mpvHeaderFields(hs))
    }

    private fun wake() { h?.let { lib?.mpv_wakeup(it) } }

    override fun openOnline(url: String, startMs: Long, autoplay: Boolean, meta: Track) = openStream(url, "", startMs, autoplay, onlyOnline = true, meta)
    override fun clearOnline() {
        opened = false; playing = false; curSrc = null; nextSrc = null; dur = 0; curId = null; nextId = null
        cmd("stop")
        wake()
        listener?.onPlaying(false)
    }

    override fun open(url: String?, cacheKey: String, startMs: Long, autoplay: Boolean, meta: Track) = openStream(url, cacheKey, startMs, autoplay, onlyOnline = false, meta)

    private fun openStream(url: String?, cacheKey: String, startMs: Long, autoplay: Boolean, onlyOnline: Boolean, meta: Track) {
        if (lib == null || h == null) throw Exception("播放内核 libmpv 加载失败" + if (lib != null) "（mpv_create 失败）" else if (loadErrors.isNotEmpty()) "（可能被安全软件误删，请在保护历史中还原）：" + loadErrors.joinToString("；") else "（程序目录里没有找到 libmpv，可能被安全软件误删）")
        val cached = if (!onlyOnline && cacheKey.isNotBlank()) cache?.cachedFile(cacheKey) else null
        val src = when {
            cached != null -> cached.absolutePath
            url == null -> throw Exception("本地缓存已失效")
            url.startsWith("file:") -> File(java.net.URI(url)).absolutePath
            else -> url
        }
        val ll = lib; val hh = h
        if (onlineOnly != onlyOnline) {
            val log = if (onlyOnline) "" else logFile.absolutePath
            check(ll.mpv_set_property_string(hh, "options/log-file", log) >= 0) { "无法切换播放日志" }
            onlineOnly = onlyOnline
        }
        ended = false; opened = true; failed = false; playing = false; resetState = true; pos = startMs; openedAt = System.currentTimeMillis()
        curSrc = src; nextSrc = null; dur = 0
        curId = meta.id; nextId = null; curDb = VolumeNorm.gainDbFor(meta)
        pushGain()
        mixLast.fill(Float.NaN)
        if (wantStage() != mixStage) { mixStage = !mixStage; rebuildAf() }
        synchronized(rateLock) {
            if (lastSpeed != 1f || lastPitchLinked == true) {
                runCatching {
                    ll.mpv_set_property_string(hh, "audio-pitch-correction", "yes")
                    ll.mpv_set_property_string(hh, "speed", "1.000")
                }
            }
            lastSpeed = 1f; lastPitchLinked = false
        }
        if (cached == null && url != null) applyStreamHeaders(url)
        lib.mpv_set_property_string(h, "pause", if (autoplay) "no" else "yes")
        val opts = "start=${startMs / 1000.0}" + (if (onlyOnline) ",cache-on-disk=no" else "") + gainOpt(curDb)
        if (newLoadfile) cmd("loadfile", src, "replace", "-1", opts)
        else cmd("loadfile", src, "replace", opts)
        wake()
        if (!onlyOnline && cached == null && url != null && url.startsWith("http", ignoreCase = true) && cacheKey.isNotBlank()) {
            cache?.fetchAsync(url, cacheKey)
        }
    }
    override fun queueNext(url: String?, cacheKey: String, meta: Track) {
        if (lib == null || h == null) return
        val cached = if (cacheKey.isNotBlank()) cache?.cachedFile(cacheKey) else null
        val src = when {
            cached != null -> cached.absolutePath
            url == null -> return
            url.startsWith("file:") -> File(java.net.URI(url)).absolutePath
            else -> url
        }
        clearNext()
        // 请求头用 loadfile 的单文件选项带上：改全局选项会让正在放的这首在拖动 / 断线重连时用错 Referer
        nextId = meta.id; nextDb = VolumeNorm.gainDbFor(meta); nextBaked = nextDb
        val headerOpts = if (cached == null && url != null) mpvFileOptions(MediaHeaders.forUrl(url)) else ""
        val opts = (if (headerOpts.isNotEmpty()) headerOpts + gainOpt(nextDb) else gainOpt(nextDb).removePrefix(","))
        nextSrc = src
        if (opts.isEmpty()) cmd("loadfile", src, "append")
        else if (newLoadfile) cmd("loadfile", src, "append", "-1", opts)
        else cmd("loadfile", src, "append", opts)
        if (cached == null && url != null && url.startsWith("http", ignoreCase = true) && cacheKey.isNotBlank()) {
            cache?.fetchAsync(url, cacheKey)
        }
    }
    override fun clearNext() { nextSrc = null; nextId = null; if (lib == null || h == null) return; val n = str("playlist-count")?.toIntOrNull() ?: 0; for (i in n - 1 downTo 1) cmd("playlist-remove", i.toString()) }
    override fun play() { h?.let { lib!!.mpv_set_property_string(it, "pause", "no"); wake() } }
    override fun pause() { playing = false; h?.let { lib!!.mpv_set_property_string(it, "pause", "yes"); wake() } }
    override fun seek(ms: Long) { cmd("seek", (ms / 1000.0).toString(), "absolute"); pos = ms; ended = false; wake() }
    override val isPlaying get() = playing
    override val idle get() = !opened
    override val position get() = pos
    override val buffered get() = bufPos
    override val duration get() = dur
    override fun isCached(key: String) = cache?.isCached(key) == true
    override fun cacheBytes() = cache?.cacheBytes() ?: 0L
    override fun clearCache() { cache?.clear() }
    override var volume: Float = 1f
        set(v) { field = v; pushVolume() }

    private val rateLock = Any()
    private var lastPitchLinked: Boolean? = null
    private var lastSpeed = 1f

    override fun setRate(speed: Float, pitchLinked: Boolean) {
        val hh = h ?: return
        val ll = lib ?: return
        val clamped = if (speed.isFinite()) speed.coerceIn(0.25f, 4f) else 1f
        synchronized(rateLock) {
            runCatching {
                if (lastPitchLinked != pitchLinked) {
                    ll.mpv_set_property_string(hh, "audio-pitch-correction", if (pitchLinked) "no" else "yes")
                    lastPitchLinked = pitchLinked
                }
                if (kotlin.math.abs(clamped - lastSpeed) >= 0.02f || clamped == 1f) {
                    ll.mpv_set_property_string(hh, "speed", "%.3f".format(java.util.Locale.US, clamped))
                    lastSpeed = clamped
                }
            }
        }
    }

    override fun applyFx(fx: Fx) {
        if (h == null) return
        val f = ArrayList<String>()
        if (fx.on) {
            Fx.FREQS.forEachIndexed { i, hz -> if (fx.bands[i] != 0f) f += "equalizer=f=$hz:t=o:w=1:g=${fx.bands[i]}" }
            if (fx.bass > 0) f += "bass=g=${"%.1f".format(java.util.Locale.US, fx.bass * 12)}:f=100"
            if (fx.surround > 0) f += "extrastereo=m=${"%.2f".format(java.util.Locale.US, 1 + fx.surround * 1.5f)}"
            if (fx.loud > 0) f += "volume=${"%.1f".format(java.util.Locale.US, fx.loud * 10)}dB"
            val boost = (fx.bands.maxOrNull() ?: 0f).coerceAtLeast(0f) + fx.bass * 6f
            if (boost > 0f && fx.loud <= 0f) f += "volume=-${"%.1f".format(java.util.Locale.US, (boost * 0.5f).coerceAtMost(6f))}dB"
        }
        fxAf = if (f.isEmpty()) "" else "lavfi=[${f.joinToString(",")}]"
        rebuildAf()
    }

    // ---------- 混音过渡（MixDeck）----------
    private var fxAf = ""
    /** 低音 / 高通 / 低通三个滤波器一直挂着（中性时不改声音），过渡时用 af-command 实时改参数，不重建滤镜链 */
    private var mixStage = false
    private val mixLast = FloatArray(3) { Float.NaN }
    /** 滤波器的 m（干湿比）参数要 FFmpeg 4.4+；更老的系统 mpv 只做音量交叉 */
    private val ffmpegOk: Boolean by lazy {
        val v = runCatching { str("ffmpeg-version") }.getOrNull().orEmpty()
        if (v.startsWith("N-")) return@lazy true
        val m = Regex("(\\d+)\\.(\\d+)").find(v) ?: return@lazy false
        val (a, b) = m.destructured
        a.toInt() > 4 || (a.toInt() == 4 && b.toInt() >= 4)
    }
    private fun wantStage() = h != null && cc.catsuki.nekoplay.mix.MixPlanner.on && ffmpegOk
    private fun rebuildAf() {
        val hh = h ?: return
        val stage = "@mix:lavfi=[bass@lo=g=0:f=180:t=s:w=0.7,highpass@hp=f=30:m=0,lowpass@lp=f=18000:m=0]"
        val af = listOf(fxAf, if (mixStage) stage else "").filter { it.isNotEmpty() }.joinToString(",")
        lib!!.mpv_set_property_string(hh, "af", af)
        mixLast.fill(Float.NaN)
    }
    override fun setMixFx(lowDb: Float, hpHz: Float, lpHz: Float) {
        if (!mixStage || h == null) return
        fun send(i: Int, v: Float, vararg cmds: Pair<String, String>) {
            if (mixLast[i] == v) return
            val target = when (i) { 0 -> "bass@lo"; 1 -> "highpass@hp"; else -> "lowpass@lp" }
            var ok = true
            for ((k, x) in cmds) ok = ok && (lib!!.mpv_command(h, arrayOf("af-command", "mix", k, x, target, null)) >= 0)
            mixLast[i] = if (ok) v else Float.NaN
        }
        fun f(x: Float) = "%.1f".format(java.util.Locale.US, x)
        send(0, lowDb, "g" to f(lowDb))
        send(1, hpHz, *(if (hpHz > 0f) arrayOf("f" to f(hpHz), "m" to "1") else arrayOf("m" to "0")))
        send(2, lpHz, *(if (lpHz > 0f) arrayOf("f" to f(lpHz), "m" to "1") else arrayOf("m" to "0")))
    }
    override fun livePosition(): Long = if (lib != null && h != null && opened) (num("time-pos") * 1000).toLong() else pos
    /** 原生引擎开着却没有第二路管道（老版本库）：这台出声会比主管道早一秒多，不能拿来做过渡 */
    @Volatile override var mixable = true; private set

    fun setPcmPipe(pipe: String?, required: Boolean = false) {
        val hh = h ?: return
        mixable = pipe != null || !required
        if (pipe != null) {
            lib!!.mpv_set_property_string(hh, "ao-pcm-waveheader", "no")
            lib.mpv_set_property_string(hh, "ao-pcm-append", "no")
            lib.mpv_set_property_string(hh, "ao-pcm-file", pipe)
            lib.mpv_set_property_string(hh, "audio-samplerate", "48000")
            lib.mpv_set_property_string(hh, "audio-format", "float")
            lib.mpv_set_property_string(hh, "audio-channels", "stereo")
            lib.mpv_set_property_string(hh, "ao", "pcm")
        } else {
            lib!!.mpv_set_property_string(hh, "ao", "")
        }
        cmd("ao-reload")
    }
}

/** mpv 的 http-header-fields：Referer / User-Agent 有专门选项，其余（如 Origin）拼成 "Key: Value" 列表；值里有逗号的用 %字节数% 转义 */
internal fun mpvHeaderFields(hs: Map<String, String>): String =
    hs.filterKeys { it != "Referer" && it != "User-Agent" }.entries.joinToString(",") { (k, v) ->
        val entry = "$k: $v"
        if (',' in entry) "%${entry.encodeToByteArray().size}%$entry" else entry
    }

/** loadfile 的单文件选项串；值用 mpv 的 %字节数% 写法包起来，里面有逗号、等号也不会被拆开 */
internal fun mpvFileOptions(hs: Map<String, String>): String {
    fun q(v: String) = "%${v.encodeToByteArray().size}%$v"
    return listOf("referrer" to (hs["Referer"] ?: ""), "user-agent" to (hs["User-Agent"] ?: "Mozilla/5.0"), "http-header-fields" to mpvHeaderFields(hs))
        .joinToString(",") { (k, v) -> "$k=${q(v)}" }
}
