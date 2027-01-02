package cc.catsuki.nekoplay

import okhttp3.Request
import okhttp3.Response
import java.io.OutputStream

/**
 * 在线歌投放（#114）：接收端来拉局域网地址时，本机拿音源地址去取音频再原样转过去。
 * - 音源地址、请求头、Cookie 都只在本机用，回给接收端的只有类型、长度、Range 这些
 * - 音源地址过期（401/403/404/410）时用 refresh 重新取一次
 */
internal object LanRelay {
    private val EXPIRED = setOf(401, 403, 404, 410)

    class Remote(@Volatile var url: String, val refresh: (() -> String)?, val size: Long)

    /** 测试用：替换真实的网络请求 */
    @Volatile internal var fetch: (url: String, range: String?, head: Boolean) -> Response = ::realFetch
    @Volatile internal var fetchDirect: (url: String) -> Response = ::realFetchDirect

    private fun realFetchDirect(url: String): Response =
        SourceApi.http.newCall(Request.Builder().url(url).header("Range", "bytes=0-0").build()).execute()

    /** 不带自定义请求头/Cookie 试拉第一个字节，确认音响可直接拉取直链 */
    fun probeDirect(url: String): Long? {
        if (!isWeb(url)) return null
        return runCatching {
            fetchDirect(url).use {
                when (it.code) {
                    206 -> it.header("Content-Range")?.substringAfterLast('/')?.trim()?.toLongOrNull() ?: -1L
                    200 -> it.body?.contentLength() ?: -1L
                    else -> null
                }
            }
        }.getOrNull()
    }

    private fun realFetch(url: String, range: String?, head: Boolean): Response {
        val b = Request.Builder().url(url).header("User-Agent", "Mozilla/5.0")
        MediaHeaders.forUrl(url).forEach { (k, v) -> b.header(k, v) }
        range?.let { b.header("Range", it) }
        if (head) b.head()
        return SourceApi.http.newCall(b.build()).execute()
    }

    private fun isWeb(url: String) = url.startsWith("https://", true) || url.startsWith("http://", true)

    /** 打开音源地址；过期了换个新地址再试一次 */
    private fun open(r: Remote, range: String?, head: Boolean): Response {
        val first = fetch(r.url, range, head)
        val refresh = r.refresh ?: return first
        if (first.code !in EXPIRED) return first
        first.close()
        val fresh = refresh().takeIf { isWeb(it) } ?: throw SourceError("音源给的不是网络地址，不能投放", ErrCode.UNSUPPORTED)
        r.url = fresh
        return fetch(fresh, range, head)
    }

    /** 投放前先拉第一个字节：确认取得到，顺便从 Content-Range 拿到整首的大小（拿不到为 -1） */
    fun probe(url: String, refresh: (() -> String)?): Remote {
        if (!isWeb(url)) throw SourceError("音源给的不是网络地址，不能投放", ErrCode.UNSUPPORTED)
        val r = Remote(url, refresh, -1)
        val resp = try { open(r, "bytes=0-0", false) }
            catch (e: SourceError) { throw e }
            catch (e: Exception) { throw SourceError("取不到这首歌的音频：${e.message ?: e.javaClass.simpleName}", ErrCode.NETWORK) }
        resp.use {
            val size = when (it.code) {
                206 -> it.header("Content-Range")?.substringAfterLast('/')?.trim()?.toLongOrNull() ?: -1
                200 -> it.body?.contentLength() ?: -1
                else -> throw SourceError("取不到这首歌的音频（HTTP ${it.code}）", ErrCode.NETWORK)
            }
            return Remote(r.url, refresh, size)
        }
    }

    /** 发给音源的 Range：知道大小时按本机规则校验过再发，不知道时只转写法正确的单段 */
    fun upstreamRange(h: String?, size: Long): Pair<String?, Boolean> {
        if (h == null) return null to true
        if (size < 0) return h.trim().takeIf { Regex("(?i)bytes=\\d*-\\d*").matches(it) && it.length > 7 } to true
        return when (val p = LanServer.parseRange(h, size)) {
            LanServer.RangeResult.Whole -> null to true
            LanServer.RangeResult.Bad -> null to false
            is LanServer.RangeResult.Part -> "bytes=${p.from}-${p.to}" to true
        }
    }

    /**
     * 回一个接收端请求；返回连接还能不能接着用。
     * HEAD 不去问音源（不少 CDN 不认），用试拉时拿到的大小回答。
     */
    fun respond(
        r: Remote, head: Boolean, rangeHeader: String?, keep: Boolean, mime: String, out: OutputStream,
        alive: () -> Boolean, status: (Int, String, String) -> Boolean, onBytes: (Long) -> Unit = {},
    ): Boolean {
        val (range, ok) = upstreamRange(rangeHeader, r.size)
        if (!ok) return status(416, "Range Not Satisfiable", "Content-Range: bytes */${r.size}\r\n")
        val tail = LanServer.dlnaHeaders(mime) + (if (keep) "" else "Connection: close\r\n") + "\r\n"
        if (head) {
            val len = if (r.size >= 0) "Content-Length: ${r.size}\r\n" else ""
            out.write("HTTP/1.1 200 OK\r\nContent-Type: $mime\r\n${len}Accept-Ranges: bytes\r\n$tail".toByteArray()); out.flush()
            return keep
        }
        val resp = try { open(r, range, false) } catch (e: Exception) { return status(502, "Bad Gateway", "") }
        resp.use {
            if (it.code == 416) return status(416, "Range Not Satisfiable", if (r.size >= 0) "Content-Range: bytes */${r.size}\r\n" else "")
            if (it.code != 200 && it.code != 206) return status(502, "Bad Gateway", "")
            val body = it.body ?: return status(502, "Bad Gateway", "")
            val bodyLen = body.contentLength()
            val len = if (bodyLen >= 0) bodyLen else if (it.code == 200 && range == null) r.size else -1L
            // 不知道长度时只能读到音源断开为止，这条连接用完就关
            val reuse = keep && len >= 0
            val sb = StringBuilder(if (it.code == 206) "HTTP/1.1 206 Partial Content\r\n" else "HTTP/1.1 200 OK\r\n")
            sb.append("Content-Type: $mime\r\nAccept-Ranges: bytes\r\n")
            if (len >= 0) sb.append("Content-Length: $len\r\n")
            if (it.code == 206) it.header("Content-Range")?.takeIf { cr -> Regex("bytes \\d+-\\d+/(\\d+|\\*)").matches(cr) }?.let { cr -> sb.append("Content-Range: $cr\r\n") }
            sb.append(LanServer.dlnaHeaders(mime)).append(if (reuse) "" else "Connection: close\r\n").append("\r\n")
            out.write(sb.toString().toByteArray())
            body.byteStream().use { ins ->
                val b = ByteArray(64 * 1024)
                while (true) {
                    if (!alive()) return false
                    val n = ins.read(b); if (n < 0) break
                    out.write(b, 0, n)
                    onBytes(n.toLong())
                }
            }
            out.flush()
            return reuse
        }
    }
}
