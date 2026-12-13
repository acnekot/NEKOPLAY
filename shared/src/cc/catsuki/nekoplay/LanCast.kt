package cc.catsuki.nekoplay

import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull

/**
 * 把歌临时放到局域网上（#46，给 DLNA 之类的投放插件用）。
 * 平台只管「给一个文件或在线音频开一个局域网地址」和「SSDP 搜索设备」，选哪首歌、怎么让设备播放都在插件里。
 */
interface LanHost {
    /** 一个开出去的地址 */
    class Served(val url: String, val size: Long)
    /** 设备 SSDP 回应：description 地址、类型、唯一名、服务器标识 */
    class Found(val location: String, val st: String, val usn: String, val server: String)

    /** 给 [file] 开一个局域网地址，归 [owner]（插件 id）；[peer] 是接收端地址，用来挑对着它的那块网卡 */
    fun serve(owner: String, file: File, name: String, mime: String, peer: String?): Served
    /** 收回地址；[url] 为 null 时收回 [owner] 开过的全部。返回收回了几个 */
    fun stop(owner: String, url: String?): Int
    /**
     * 给在线歌开局域网地址（#114）：本机去 [upstream] 取音频再转给接收端，接收端只拿得到局域网地址，看不到音源地址和登录信息。
     * [refresh] 在音源地址过期（401/403/404/410）时重新取一个。不支持的平台保持默认：提示先下载。
     */
    fun serveRemote(owner: String, upstream: String, name: String, mime: String, peer: String?, refresh: (() -> String)?): Served =
        throw SourceError("这个平台还不能投放没下载的在线歌，先下载到本机", ErrCode.UNSUPPORTED)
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

    /** 插件的 nk.lan.serve：返回 {url, mime, size, name, title, artist, album, duration, cover} */
    fun serve(s: JsSource, host: LanHost, t: Track, peer: String?): JSONObject {
        if (peer != null && (peer.isBlank() || !NetAddr.isPrivate(peer))) throw SourceError("接收端要是局域网地址：$peer", ErrCode.INVALID)
        if (t.src?.startsWith("dav:") == true) throw SourceError("WebDAV 上的歌暂不支持投放，先下载到本机", ErrCode.UNSUPPORTED)
        val f = fileOf(t) ?: return serveOnline(s, host, t, peer)
        val ext = f.extension.lowercase()
        val mime = MIME[ext] ?: throw SourceError("不支持投放这种格式：.$ext", ErrCode.UNSUPPORTED)
        val r = host.serve(s.id, f, safeName(t.title, ext), mime, peer)
        remember(s.id, r.url, t)
        return PluginBridge.trackJson(t).put("url", r.url).put("mime", mime).put("size", r.size).put("ext", ext)
    }

    /** 在线歌一次取地址最多等多久 */
    const val RESOLVE_MS = 20_000L

    /** 没下载的在线歌：用音源插件按当前音质取地址，交给平台转发 */
    private fun serveOnline(s: JsSource, host: LanHost, t: Track, peer: String?): JSONObject {
        if (t.local || !Plugins.isPlugin(t.id)) throw SourceError("只能投放本地歌、已下载的歌或在线音源里的歌", ErrCode.UNSUPPORTED)
        val src = Plugins.ofOrNull(t.id) ?: throw SourceError("要先打开「${Plugins.nameOf(Plugins.pidOf(t.id))}」音源插件才能投放这首歌", ErrCode.NOT_FOUND)
        // 音源插件投自己的歌：取地址要再进同一个插件，会卡住
        if (src === s) throw SourceError("音源插件不能投放自己的在线歌，先下载到本机", ErrCode.UNSUPPORTED)
        val st = onlineStream(t.id, fresh = false)
        val ext = st.format.lowercase().substringBefore('?').take(8)
        val mime = MIME[ext] ?: throw SourceError("接收端多半放不了这种格式：.$ext，换个音质再试", ErrCode.UNSUPPORTED)
        val r = host.serveRemote(s.id, st.url, safeName(t.title, ext), mime, peer) { onlineStream(t.id, fresh = true).url }
        remember(s.id, r.url, t)
        return PluginBridge.trackJson(t).put("url", r.url).put("mime", mime).put("size", r.size).put("ext", ext)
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

    fun discoverJson(host: LanHost, st: String, timeoutMs: Long): String = JSONArray().apply {
        host.discover(st.ifBlank { "ssdp:all" }.take(200), timeoutMs.coerceIn(300, MAX_DISCOVER_MS))
            // 只给局域网里的设备地址：插件拿 lan 权限去读设备说明
            .filter { f -> NetAddr.host(f.location)?.let { NetAddr.isPrivate(it) } == true }
            .forEach { put(JSONObject().put("location", it.location).put("st", it.st).put("usn", it.usn).put("server", it.server)) }
    }.toString()
}
