package cc.catsuki.nekoplay

import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.InetSocketAddress
import java.net.URL
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** #114 在线歌投放：本机代取音源地址，接收端只看得到局域网地址 */
class LanCastOnlineTest {
    private val bytes = Random(11).nextBytes(200_000)
    /** 假的音源 CDN：只认 sig=good，sig=old 当过期；支持单段 Range */
    private val seen = CopyOnWriteArrayList<String>()
    private val cdn = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
        createContext("/") { ex ->
            seen += ex.requestURI.toString()
            val q = ex.requestURI.query.orEmpty()
            if (ex.requestURI.path != "/song.mp3" || "sig=good" !in q) { ex.sendResponseHeaders(if ("sig=old" in q) 403 else 404, -1); ex.close(); return@createContext }
            val r = ex.requestHeaders.getFirst("Range")?.removePrefix("bytes=")
            val from = r?.substringBefore('-')?.toLongOrNull() ?: 0
            val to = r?.substringAfter('-')?.toLongOrNull()?.coerceAtMost(bytes.size - 1L) ?: (bytes.size - 1L)
            ex.responseHeaders.add("Content-Type", "audio/mpeg")
            ex.responseHeaders.add("Set-Cookie", "secret=1")
            if (r != null) ex.responseHeaders.add("Content-Range", "bytes $from-$to/${bytes.size}")
            ex.sendResponseHeaders(if (r != null) 206 else 200, to - from + 1)
            ex.responseBody.use { it.write(bytes, from.toInt(), (to - from + 1).toInt()) }
        }
        start()
    }
    private val base = "http://127.0.0.1:${cdn.address.port}"

    private fun source(id: String, body: String) = """
        // @id $id
        // @name $id
        // @type source
        // @version 1.0.0
        // @api 2
        let n = 0;
        nk.register({ search() { return []; }, stream(id) { n++; $body } });
    """.trimIndent()
    private val caster = """
        // @id _lan_caster
        // @name caster
        // @type feature
        // @version 1.0.0
        // @api 4
        // @permissions lan.serve
        nk.registerFeature({ serve(t) { return nk.lan.serve(t, { peer: '127.0.0.1' }); }, stop(u) { return nk.lan.stop(u); } });
    """.trimIndent()

    private class Resp(val code: Int, val headers: Map<String, List<String>>, val body: ByteArray)
    private fun get(url: String, method: String = "GET", range: String? = null): Resp {
        val c = URL(url).openConnection() as HttpURLConnection
        c.requestMethod = method; range?.let { c.setRequestProperty("Range", it) }
        val code = c.responseCode
        val body = runCatching { (if (code >= 400) c.errorStream else c.inputStream)?.readBytes() }.getOrNull() ?: ByteArray(0)
        val hs = c.headerFields.filterKeys { it != null }.mapKeys { it.key.lowercase() }
        c.disconnect()
        return Resp(code, hs, body)
    }
    private fun track(pid: String) = PluginBridge.trackJson(Track("@$pid:1", "在线 歌", "歌手", "专辑", 180_000, null))
    private suspend fun <T> withPlugins(src: String, block: suspend (JsSource) -> T): T {
        TestEnv.init()
        val s = Plugins.importAll(src); val c = Plugins.importAll(caster)
        try { return block(c) } finally { c.call("stop", null); Plugins.delete(c.id); Plugins.delete(s.id); SourcePlayback.forget("@${s.id}:1") }
    }

    @Test fun onlineTrackIsRelayedWithoutLeakingTheSourceAddress() = runBlocking {
        // 第一次给的地址已经过期，本机要自己换一个新的
        withPlugins(source("_lan_src_ok", "return { url: '$base/song.mp3?sig=' + (n === 1 ? 'old' : 'good'), ext: 'mp3' };")) { c ->
            try {
                val s = c.call("serve", track("_lan_src_ok")) as JSONObject
                val url = s.getString("url")
                assertTrue(url.startsWith("http://127.0.0.1:") && "sig" !in url && base !in url, url)
                assertEquals("audio/mpeg", s.getString("mime"))
                assertEquals(bytes.size.toLong(), s.getLong("size"))
                val whole = get(url)
                assertEquals(200, whole.code); assertContentEquals(bytes, whole.body)
                assertEquals("audio/mpeg", whole.headers["content-type"]?.first())
                val all = whole.headers.values.flatten().joinToString("\n")
                assertFalse("sig=" in all || "secret" in all || base in all, all)
                val part = get(url, range = "bytes=100-199")
                assertEquals(206, part.code); assertContentEquals(bytes.copyOfRange(100, 200), part.body)
                assertEquals("bytes 100-199/${bytes.size}", part.headers["content-range"]?.first())
                val head = get(url, "HEAD")
                assertEquals(200, head.code); assertEquals(bytes.size.toString(), head.headers["content-length"]?.first())
                assertEquals(416, get(url, range = "bytes=${bytes.size + 5}-").code)
                c.call("stop", url)
                // 收回后要么 404，要么全部收回时端口已经关了
                assertTrue(runCatching { get(url).code }.getOrNull().let { it == null || it == 404 })
            } finally { cdn.stop(0); assertTrue(seen.any { "sig=old" in it } && seen.any { "sig=good" in it }) }
        }
    }

    @Test fun clearMessagesWhenItCannotBeCast() = runBlocking {
        suspend fun err(body: String, pid: String) = withPlugins(source(pid, body)) { c ->
            runCatching { c.call("serve", track(pid)) }.exceptionOrNull()?.message.orEmpty()
        }
        assertTrue(err("return { url: '$base/missing.mp3', ext: 'mp3' };", "_lan_src_404").contains("取不到这首歌的音频"))
        assertTrue(err("return { url: '$base/song.xyz?sig=good', ext: 'xyz' };", "_lan_src_fmt").contains(".xyz"))
        assertTrue(err("return { url: '$base/song.mp3?sig=good', ext: 'mp3', trial: true };", "_lan_src_trial").contains("试听"))
        assertTrue(err("return null;", "_lan_src_none").contains("取不到这首歌的音频"))
        cdn.stop(0)
    }

    @Test fun rangesSentUpstreamAreNormalised() {
        assertEquals(null to true, LanRelay.upstreamRange(null, 100))
        assertEquals("bytes=10-99" to true, LanRelay.upstreamRange("bytes=10-", 100))
        assertEquals("bytes=90-99" to true, LanRelay.upstreamRange("bytes=-10", 100))
        assertEquals(null to false, LanRelay.upstreamRange("bytes=200-", 100))
        assertEquals(null to true, LanRelay.upstreamRange("bytes=1-2,5-6", 100))
        assertEquals("bytes=5-" to true, LanRelay.upstreamRange("bytes=5-", -1))
        assertEquals(null to true, LanRelay.upstreamRange("bytes=-", -1))
        assertEquals(null to true, LanRelay.upstreamRange("items=1-2", -1))
    }
}
