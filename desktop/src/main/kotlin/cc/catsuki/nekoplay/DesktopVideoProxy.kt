package cc.catsuki.nekoplay

import okhttp3.Request
import okhttp3.Response
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.Closeable
import java.io.InputStream
import java.io.OutputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketTimeoutException
import java.security.SecureRandom
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import kotlin.concurrent.thread

/**
 * 桌面端内嵌视频播放用的本地回环代理（127.0.0.1）：
 * - WebView2 直接播远端 MV / B 站视频地址无法附带 Referer / User-Agent 等音源请求头，
 *   通过仅监听回环地址、带随机令牌的本地代理转发上游流并透传 Range（206 拖进度）。
 * - /<token>/player 提供铺满容器的 HTML5 <video> 页与 JS 控制桥；/<token>/stream 转发视频流。
 */
internal class DesktopVideoProxy(
    val upstreamUrl: String,
    private val fetch: (url: String, range: String?, head: Boolean) -> Response = ::defaultFetch,
) : Closeable {
    companion object {
        private const val MAX_CONN = 16
        private const val MAX_HEAD = 8 * 1024
        private val rnd = SecureRandom()
        private val RANGE_RE = Regex("(?i)bytes=\\d*-\\d*")
        private val CONTENT_RANGE_RE = Regex("bytes \\d+-\\d+/(\\d+|\\*)")

        private fun defaultFetch(url: String, range: String?, head: Boolean): Response {
            val b = Request.Builder().url(url).header("User-Agent", "Mozilla/5.0")
            MediaHeaders.forUrl(url).forEach { (k, v) -> b.header(k, v) }
            range?.let { b.header("Range", it) }
            if (head) b.head()
            return SourceApi.http.newCall(b.build()).execute()
        }
    }

    val token: String = ByteArray(16).also { rnd.nextBytes(it) }.joinToString("") { "%02x".format(it) }
    private val server: ServerSocket = ServerSocket(0, 16, InetAddress.getLoopbackAddress())
    private val sockets: MutableSet<Socket> = ConcurrentHashMap.newKeySet()
    private val conns = AtomicInteger()
    @Volatile private var closed = false

    val port: Int get() = server.localPort
    val playerUrl: String get() = "http://127.0.0.1:$port/$token/player"
    val streamUrl: String get() = "http://127.0.0.1:$port/$token/stream"

    init {
        thread(name = "video-proxy", isDaemon = true) {
            while (!closed && !server.isClosed) {
                val s = runCatching { server.accept() }.getOrNull() ?: continue
                if (closed || !s.inetAddress.isLoopbackAddress) {
                    runCatching { s.close() }
                    continue
                }
                if (conns.incrementAndGet() > MAX_CONN) {
                    conns.decrementAndGet()
                    runCatching { s.close() }
                    continue
                }
                sockets += s
                thread(name = "video-conn", isDaemon = true) {
                    try {
                        handle(s)
                    } finally {
                        sockets -= s
                        conns.decrementAndGet()
                        runCatching { s.close() }
                    }
                }
            }
        }
    }

    override fun close() {
        if (closed) return
        closed = true
        runCatching { server.close() }
        sockets.forEach { runCatching { it.close() } }
        sockets.clear()
    }

    private fun handle(s: Socket) {
        s.soTimeout = 30_000
        val ins = BufferedInputStream(s.getInputStream())
        val out = BufferedOutputStream(s.getOutputStream(), 64 * 1024)
        repeat(64) {
            if (closed) return
            val head = try { readHead(ins) } catch (_: SocketTimeoutException) { null } ?: return
            if (!respond(head, out)) return
        }
    }

    private fun readHead(ins: InputStream): List<String>? {
        val buf = StringBuilder()
        var n = 0
        while (true) {
            val c = ins.read()
            if (c < 0) return null
            if (++n > MAX_HEAD) return null
            buf.append(c.toChar())
            if (buf.endsWith("\r\n\r\n") || buf.endsWith("\n\n")) break
        }
        return buf.lines().map { it.trimEnd('\r') }.filter { it.isNotEmpty() }
    }

    private fun respond(head: List<String>, out: OutputStream): Boolean {
        val req = head.firstOrNull()?.split(' ') ?: return false
        val method = req.getOrNull(0).orEmpty()
        val rawPath = req.getOrNull(1).orEmpty().substringBefore('?')
        val ver = req.getOrNull(2).orEmpty()
        val hs = head.drop(1).mapNotNull { l ->
            l.indexOf(':').takeIf { it > 0 }?.let { l.substring(0, it).trim().lowercase() to l.substring(it + 1).trim() }
        }.toMap()
        val keep = ver == "HTTP/1.1" && !hs["connection"].equals("close", true)
        fun status(code: Int, text: String, extra: String = ""): Boolean {
            val conn = if (keep) "" else "Connection: close\r\n"
            out.write("HTTP/1.1 $code $text\r\nContent-Length: 0\r\n$extra$conn\r\n".toByteArray())
            out.flush()
            return keep
        }
        if (method != "GET" && method != "HEAD") return status(405, "Method Not Allowed", "Allow: GET, HEAD\r\n")
        return when (rawPath) {
            "/$token/player" -> servePlayer(method == "HEAD", keep, out)
            "/$token/stream" -> serveStream(method == "HEAD", hs["range"], keep, out, ::status)
            else -> status(404, "Not Found")
        }
    }

    private fun servePlayer(head: Boolean, keep: Boolean, out: OutputStream): Boolean {
        val html = buildPlayerHtml().toByteArray(Charsets.UTF_8)
        val conn = if (keep) "" else "Connection: close\r\n"
        out.write(
            ("HTTP/1.1 200 OK\r\nContent-Type: text/html; charset=utf-8\r\n" +
                "Content-Length: ${html.size}\r\nCache-Control: no-store\r\n$conn\r\n").toByteArray(),
        )
        if (!head) out.write(html)
        out.flush()
        return keep
    }

    private fun serveStream(
        head: Boolean,
        rangeHeader: String?,
        keep: Boolean,
        out: OutputStream,
        status: (Int, String, String) -> Boolean,
    ): Boolean {
        val range = rangeHeader?.trim()?.takeIf { RANGE_RE.matches(it) && it.length > 7 }
        val resp = try { fetch(upstreamUrl, range, head) } catch (_: Exception) { return status(502, "Bad Gateway", "") }
        resp.use { r ->
            if (r.code == 416) {
                val cr = r.header("Content-Range")?.let { "Content-Range: $it\r\n" }.orEmpty()
                return status(416, "Range Not Satisfiable", cr)
            }
            if (r.code != 200 && r.code != 206) return status(502, "Bad Gateway", "")
            val mime = r.header("Content-Type")?.takeIf { it.isNotBlank() } ?: "video/mp4"
            val body = r.body
            val len = r.header("Content-Length")?.toLongOrNull() ?: body?.contentLength() ?: -1L
            val reuse = keep && (head || len >= 0)
            val sb = StringBuilder(if (r.code == 206) "HTTP/1.1 206 Partial Content\r\n" else "HTTP/1.1 200 OK\r\n")
            sb.append("Content-Type: $mime\r\nAccept-Ranges: bytes\r\nCache-Control: no-store\r\n")
            if (len >= 0) sb.append("Content-Length: $len\r\n")
            if (r.code == 206) {
                r.header("Content-Range")?.takeIf { CONTENT_RANGE_RE.matches(it) }?.let { sb.append("Content-Range: $it\r\n") }
            }
            if (!reuse) sb.append("Connection: close\r\n")
            sb.append("\r\n")
            out.write(sb.toString().toByteArray())
            if (head) {
                out.flush()
                return reuse
            }
            val ins = body?.byteStream() ?: return false
            ins.use { stream ->
                val buf = ByteArray(64 * 1024)
                while (!closed) {
                    val n = stream.read(buf)
                    if (n < 0) break
                    out.write(buf, 0, n)
                }
            }
            out.flush()
            return reuse && !closed
        }
    }

    internal fun buildPlayerHtml(): String = """<!DOCTYPE html>
<html>
<head>
<meta charset="utf-8">
<style>
html,body{margin:0;padding:0;width:100%;height:100%;background:#000;overflow:hidden}
video{width:100%;height:100%;object-fit:contain;background:#000;display:block;outline:none}
</style>
</head>
<body>
<video id="v" autoplay playsinline preload="auto" src="/$token/stream"></video>
<script>
(function(){
  var v=document.getElementById('v');
  var reportedErr=null;
  function send(){
    if(typeof window.__nkVid!=='function') return;
    var dur=(isFinite(v.duration)&&v.duration>0)?Math.round(v.duration*1000):0;
    var pos=(isFinite(v.currentTime)&&v.currentTime>=0)?Math.round(v.currentTime*1000):0;
    var playing=!v.paused&&!v.ended&&v.readyState>=2;
    try{window.__nkVid(JSON.stringify({playing:playing,pos:pos,dur:dur,w:v.videoWidth||0,h:v.videoHeight||0,err:reportedErr}));}catch(e){}
  }
  window.__nkToggle=function(){
    if(v.paused||v.ended){var p=v.play();if(p&&p.catch)p.catch(function(){});}
    else{v.pause();}
    send();
  };
  window.__nkSeek=function(ms){
    if(isFinite(ms)&&ms>=0){try{v.currentTime=ms/1000;}catch(e){}}
    send();
  };
  v.addEventListener('click',function(){window.__nkToggle();});
  ['play','pause','ended','loadedmetadata','resize','seeked'].forEach(function(ev){v.addEventListener(ev,send);});
  v.addEventListener('error',function(){
    var code=v.error?v.error.code:0;
    reportedErr='media:'+code;
    send();
  });
  setInterval(send,250);
})();
</script>
</body>
</html>
"""
}
