package cc.catsuki.nekoplay

import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * 把歌临时放到局域网上（#46，给 DLNA 之类的投放插件用）。
 * 平台只管「给一个文件或在线音频开一个局域网地址」和「SSDP 搜索设备」，选哪首歌、怎么让设备播放都在插件里。
 */
interface LanHost {
    /** 一个开出去的地址 */
    class Served(val url: String, val size: Long)
    /** 设备 SSDP 回应：description 地址、类型、唯一名、服务器标识 */
    class Found(val location: String, val st: String, val usn: String, val server: String)

    /**
     * 给 [file] 开一个局域网地址，归 [owner]（插件 id）；[peer] 是接收端地址，用来挑对着它的那块网卡。
     * [temp] 为 true 时文件是投放转码出来的临时文件，地址收回时一起删掉
     */
    fun serve(owner: String, file: File, name: String, mime: String, peer: String?, temp: Boolean = false): Served
    /** 收回地址；[url] 为 null 时收回 [owner] 开过的全部。返回收回了几个 */
    fun stop(owner: String, url: String?): Int
    /**
     * 给在线歌开局域网地址（#114）：本机去 [upstream] 取音频再转给接收端，接收端只拿得到局域网地址，看不到音源地址和登录信息。
     * [refresh] 在音源地址过期（401/403/404/410）时重新取一个。不支持的平台保持默认：提示先下载。
     */
    fun serveRemote(owner: String, upstream: String, name: String, mime: String, peer: String?, refresh: (() -> String)?): Served =
        throw SourceError("这个平台还不能投放没下载的在线歌，先下载到本机", ErrCode.UNSUPPORTED)
    /** 能不能把设备不收的格式转码（#投放转码）；不支持的平台保持 false */
    val canTranscode: Boolean get() = false
    /** 把 [src]（file: 或网络地址）整首转成 [target]（mp3 / wav / l16）存进临时文件；转不了返回 null */
    fun transcode(src: String, target: String): File? = null
    /** [owner] 开出去的 [url] 被接收端请求了几次（含 HEAD）、送出了多少字节；不是它开的或已收回返回 null */
    fun stats(owner: String, url: String): Pair<Int, Long>? = null
    /** 试探直链能否不带自定义请求头直接拉取；成功返回内容长度（未知为 -1），失败返回 null */
    fun probeDirect(url: String): Long? = null
    /** 局域网里发 SSDP M-SEARCH，等 [timeoutMs] 收回应 */
    fun discover(st: String, timeoutMs: Long): List<Found>
}

internal object LanCast {
    /** 一次搜索最多等多久 */
    const val MAX_DISCOVER_MS = 6_000L

    /** 按扩展名给接收端的类型；不认识的格式不投（设备多半也放不了） */
    val MIME = mapOf(
        "mp3" to "audio/mpeg", "flac" to "audio/flac", "m4a" to "audio/mp4", "mp4" to "audio/mp4", "aac" to "audio/aac",
        "ogg" to "audio/ogg", "oga" to "audio/ogg", "opus" to "audio/ogg", "wav" to "audio/wav", "wma" to "audio/x-ms-wma", "ape" to "audio/x-ape",
    )

    /** 这首歌在本机的文件：本地歌、已下载的歌；别的（在线没下载、WebDAV）返回 null */
    fun fileOf(t: Track): File? {
        t.src?.takeIf { it.startsWith("file:") }?.let { src ->
            runCatching { File(java.net.URI(src)) }.getOrNull()?.takeIf { it.isFile }?.let { return it }
        }
        return Downloads.file(t.id)?.takeIf { it.isFile }
    }

    /** 文件名里只留安全字符（接收端拿它当标题兜底，有的设备看扩展名认格式） */
    fun safeName(title: String, ext: String): String {
        val base = title.map { if (it.isLetterOrDigit() || it == '-' || it == '_') it else '_' }.joinToString("").trim('_').take(60).ifEmpty { "track" }
        return "$base.$ext"
    }

    /** 开出去的地址 → (插件 id, 曲目)：投放会话靠它把设备上的歌认回本机曲目（#143）；只留最近 [MAX_SERVED] 个 */
    const val MAX_SERVED = 32
    private val served = LinkedHashMap<String, Pair<String, Track>>()
    private fun remember(owner: String, url: String, t: Track) = synchronized(served) {
        served.remove(url); served[url] = owner to t
        while (served.size > MAX_SERVED) served.remove(served.keys.first())
    }
    /** [owner] 自己开过的 [url] 对应的曲目；别的插件开的不给 */
    fun servedTrack(owner: String, url: String): Track? = synchronized(served) { served[url]?.takeIf { it.first == owner }?.second }

    /**
     * 插件的 nk.lan.serve：返回 {url, mime, size, ext, title, artist, album, duration, cover}。
     * [accept] 是接收端收的类型（DLNA 的 GetProtocolInfo Sink 里的第三段）；原格式不在里面时转码成设备收的 MP3 / WAV / L16，
     * 返回里多 transcoded（转成了什么）和 from（原来的扩展名）。null 或空 = 不知道，原样给
     */
    fun serve(
        s: JsSource,
        host: LanHost,
        t: Track,
        peer: String?,
        accept: List<String>? = null,
        direct: Boolean = false,
        allowHttps: Boolean = false,
    ): JSONObject {
        if (peer != null && (peer.isBlank() || !NetAddr.isPrivate(peer))) throw SourceError("接收端要是局域网地址：$peer", ErrCode.INVALID)
        if (t.src?.startsWith("dav:") == true) throw SourceError("WebDAV 上的歌暂不支持投放，先下载到本机", ErrCode.UNSUPPORTED)
        val f = fileOf(t) ?: return serveOnline(s, host, t, peer, accept, direct, allowHttps)
        val ext = f.extension.lowercase()
        val mime = MIME[ext]
        if (needsTranscode(accept, mime)) return transcoded(s, host, t, f.toURI().toString(), ext, peer, accept!!)
        mime ?: throw SourceError("不支持投放这种格式：.$ext", ErrCode.UNSUPPORTED)
        val r = host.serve(s.id, f, safeName(t.title, ext), mime, peer)
        remember(s.id, r.url, t)
        return PluginBridge.trackJson(t).put("url", r.url).put("mime", mime).put("size", r.size).put("ext", ext)
    }

    // ---------- 转码：设备不收原格式时（Mac 测试者的音箱只收 MP3） ----------
    /** 同一种格式的不同写法归到一个 */
    private val ALIAS = mapOf(
        "audio/mp3" to "audio/mpeg", "audio/x-mp3" to "audio/mpeg", "audio/mpeg3" to "audio/mpeg", "audio/x-mpeg" to "audio/mpeg", "audio/mpg" to "audio/mpeg",
        "audio/x-flac" to "audio/flac", "audio/x-wav" to "audio/wav", "audio/wave" to "audio/wav", "audio/vnd.wave" to "audio/wav",
        "audio/x-m4a" to "audio/mp4", "audio/m4a" to "audio/mp4", "audio/x-mp4" to "audio/mp4", "audio/x-aac" to "audio/aac", "audio/aacp" to "audio/aac",
        "application/ogg" to "audio/ogg", "audio/x-ogg" to "audio/ogg", "audio/vorbis" to "audio/ogg",
    )
    fun norm(mime: String): String = mime.substringBefore(';').trim().lowercase().let { ALIAS[it] ?: it }
    private fun wild(a: String) = a == "*" || a == "*/*" || a == "audio/*"
    /** 接收端收不收 [mime]；不知道接收端收什么（空表）时当收 */
    fun accepts(accept: List<String>, mime: String): Boolean {
        val l = accept.map(::norm).filter { it.isNotEmpty() }
        return l.isEmpty() || l.any { wild(it) || it == norm(mime) }
    }
    private fun needsTranscode(accept: List<String>?, mime: String?) =
        accept != null && accept.any { norm(it).isNotEmpty() } && (mime == null || !accepts(accept, mime))

    /** 转码目标 → 类型；L16 要写清采样率和声道 */
    val TARGET_MIME = mapOf("mp3" to "audio/mpeg", "wav" to "audio/wav", "l16" to "audio/L16;rate=44100;channels=2")
    /** 设备收的里面能转成哪些，按优先顺序：MP3（小）、WAV、L16 */
    fun targetsFor(accept: List<String>): List<String> {
        val l = accept.map(::norm).toSet()
        return listOf("mp3" to "audio/mpeg", "wav" to "audio/wav", "l16" to "audio/l16").filter { it.second in l }.map { it.first }
    }

    private fun transcoded(s: JsSource, host: LanHost, t: Track, src: String, ext: String, peer: String?, accept: List<String>): JSONObject {
        val targets = targetsFor(accept)
        if (targets.isEmpty()) throw SourceError("设备不收 .$ext，也不收能转成的 MP3 / WAV", ErrCode.UNSUPPORTED)
        if (!host.canTranscode) throw SourceError("设备不收 .$ext，这个平台还不能转码", ErrCode.UNSUPPORTED)
        for (tg in targets) {
            val out = host.transcode(src, tg) ?: continue
            val mime = TARGET_MIME.getValue(tg)
            val outExt = if (tg == "l16") "pcm" else tg
            val r = try { host.serve(s.id, out, safeName(t.title, outExt), mime, peer, temp = true) } catch (e: Exception) { out.delete(); throw e }
            remember(s.id, r.url, t)
            return PluginBridge.trackJson(t).put("url", r.url).put("mime", mime).put("size", r.size).put("ext", outExt)
                .put("transcoded", tg).put("from", ext)
        }
        throw SourceError(
            if (targets == listOf("mp3")) "设备只收 MP3，这台电脑的播放内核转不了 MP3" else "转码失败：.$ext 转不成 ${targets.joinToString(" / ") { it.uppercase() }}",
            ErrCode.FAILED,
        )
    }

    /** 在线歌一次取地址最多等多久 */
    const val RESOLVE_MS = 20_000L

    /** 没下载的在线歌：优先尝试直链（需无需自定义请求头且设备支持该格式），不可用时再走本机代理转发 */
    private fun serveOnline(
        s: JsSource,
        host: LanHost,
        t: Track,
        peer: String?,
        accept: List<String>?,
        direct: Boolean = false,
        allowHttps: Boolean = false,
    ): JSONObject {
        if (t.local || !Plugins.isPlugin(t.id)) throw SourceError("只能投放本地歌、已下载的歌或在线音源里的歌", ErrCode.UNSUPPORTED)
        val src = Plugins.ofOrNull(t.id) ?: throw SourceError("要先打开「${Plugins.nameOf(Plugins.pidOf(t.id))}」音源插件才能投放这首歌", ErrCode.NOT_FOUND)
        // 音源插件投自己的歌：取地址要再进同一个插件，会卡住
        if (src === s) throw SourceError("音源插件不能投放自己的在线歌，先下载到本机", ErrCode.UNSUPPORTED)
        val st = onlineStream(t.id, fresh = false)
        val ext = st.format.lowercase().substringBefore('?').take(8)
        // 转码时由本机播放内核直接去取音源地址（带上音源要的请求头），接收端拿到的是转好的文件
        if (needsTranscode(accept, MIME[ext])) return transcoded(s, host, t, st.url, ext, peer, accept!!)
        val mime = MIME[ext] ?: throw SourceError("接收端多半放不了这种格式：.$ext，换个音质再试", ErrCode.UNSUPPORTED)
        if (direct) {
            tryDirect(host, st.url, allowHttps)?.let { (directUrl, size) ->
                remember(s.id, directUrl, t)
                return PluginBridge.trackJson(t).put("url", directUrl).put("mime", mime).put("size", size).put("ext", ext).put("direct", true)
            }
        }
        val r = host.serveRemote(s.id, st.url, safeName(t.title, ext), mime, peer) { onlineStream(t.id, fresh = true).url }
        remember(s.id, r.url, t)
        return PluginBridge.trackJson(t).put("url", r.url).put("mime", mime).put("size", r.size).put("ext", ext)
    }

    /** 直链可用性探测：不带自定义请求头/Cookie 且能拉通才走直链；https 直链在设备不支持 https 时尝试同 CDN 的 http 版本 */
    internal fun tryDirect(host: LanHost, url: String, allowHttps: Boolean): Pair<String, Long>? {
        if (MediaHeaders.forUrl(url).isNotEmpty()) return null
        if (url.startsWith("http://", ignoreCase = true)) {
            val size = host.probeDirect(url) ?: return null
            return url to size
        }
        if (url.startsWith("https://", ignoreCase = true)) {
            if (!allowHttps) {
                val httpUrl = "http://" + url.substring(8)
                val size = host.probeDirect(httpUrl) ?: return null
                return httpUrl to size
            }
            val size = host.probeDirect(url) ?: return null
            return url to size
        }
        return null
    }

    /** 在线歌的音频地址；试听片段、拿不到地址都报清楚 */
    fun onlineStream(id: String, fresh: Boolean): Stream = runBlocking {
        if (fresh) SourcePlayback.forget(id)
        val r = withTimeoutOrNull(RESOLVE_MS) { SourcePlayback.resolve(id, Engine.q, MediaPurpose.PRELOAD) }
            ?: throw SourceError("取这首歌的音频超时了，稍后再试", ErrCode.FAILED)
        val st = r.stream ?: throw SourceError("取不到这首歌的音频：${r.error}", ErrCode.FAILED)
        if (st.trial != null) throw SourceError("这首歌现在只能放试听片段，不能投放", ErrCode.UNSUPPORTED)
        if (!st.url.startsWith("https://", true) && !st.url.startsWith("http://", true)) throw SourceError("音源给的不是网络地址，不能投放", ErrCode.UNSUPPORTED)
        st
    }

    /** nk.lan.stats：{hits, bytes}；不是自己开的或已收回返回 null */
    fun statsJson(host: LanHost, owner: String, url: String): String? =
        host.stats(owner, url)?.let { (h, b) -> JSONObject().put("hits", h).put("bytes", b).toString() }

    fun discoverJson(host: LanHost, st: String, timeoutMs: Long): String = JSONArray().apply {
        host.discover(st.ifBlank { "ssdp:all" }.take(200), timeoutMs.coerceIn(300, MAX_DISCOVER_MS))
            // 只给局域网里的设备地址：插件拿 lan 权限去读设备说明
            .filter { f -> NetAddr.host(f.location)?.let { NetAddr.isPrivate(it) } == true }
            .forEach { put(JSONObject().put("location", it.location).put("st", it.st).put("usn", it.usn).put("server", it.server)) }
    }.toString()
}
