package cc.catsuki.nekoplay

import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import okio.Buffer
import java.io.File
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.HttpURLConnection
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.URL
import java.util.concurrent.atomic.AtomicInteger
import kotlin.concurrent.thread
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/** 桌面端内嵌视频本地回环代理、LanServer 平台钩子与隔离 WebView 会话测试 */
class DesktopVideoProxyTest {
    private class Resp(val code: Int, val headers: Map<String, String>, val body: ByteArray)

    private fun req(url: String, method: String = "GET", range: String? = null): Resp {
        val c = URL(url).openConnection() as HttpURLConnection
        c.requestMethod = method
        c.connectTimeout = 5000
        c.readTimeout = 5000
        range?.let { c.setRequestProperty("Range", it) }
        val code = c.responseCode
        val body = runCatching { (if (code >= 400) c.errorStream else c.inputStream)?.readBytes() }.getOrNull() ?: ByteArray(0)
        val hs = c.headerFields.filterKeys { it != null }.mapKeys { it.key.lowercase() }.mapValues { it.value.first() }
        c.disconnect()
        return Resp(code, hs, body)
    }

    @Test fun videoProxyServesPlayerForwardsMediaHeadersAndSupportsRange() {
        val payload = Random(42).nextBytes(64_000)
        val seenReferers = mutableListOf<String?>()
        val seenRanges = mutableListOf<String?>()
        val upstream = MockWebServer()
        upstream.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                seenReferers += request.getHeader("Referer")
                val range = request.getHeader("Range")
                seenRanges += range
                if (range != null && range.startsWith("bytes=")) {
                    val spec = range.removePrefix("bytes=")
                    val from = spec.substringBefore('-').toInt()
                    val to = spec.substringAfter('-').ifEmpty { (payload.size - 1).toString() }.toInt().coerceAtMost(payload.size - 1)
                    val slice = payload.copyOfRange(from, to + 1)
                    return MockResponse()
                        .setResponseCode(206)
                        .addHeader("Content-Type", "video/mp4")
                        .addHeader("Content-Range", "bytes $from-$to/${payload.size}")
                        .addHeader("Content-Length", slice.size.toString())
                        .setBody(Buffer().write(slice))
                }
                val resp = MockResponse()
                    .setResponseCode(200)
                    .addHeader("Content-Type", "video/mp4")
                    .addHeader("Content-Length", payload.size.toString())
                return if (request.method == "HEAD") resp else resp.setBody(Buffer().write(payload))
            }
        }
        upstream.start()
        val oldOverride = MediaHeaders.override
        val upstreamUrl = upstream.url("/mv.mp4").toString()
        val host = PluginNet.hostOf(upstreamUrl)
        MediaHeaders.override = listOf(MediaHeaders.Rule(listOf(host), mapOf("Referer" to "https://www.bilibili.com/")))
        val proxy = DesktopVideoProxy(upstreamUrl)
        try {
            assertTrue(proxy.playerUrl.startsWith("http://127.0.0.1:"))
            assertTrue(proxy.streamUrl.endsWith("/${proxy.token}/stream"))

            val htmlResp = req(proxy.playerUrl)
            assertEquals(200, htmlResp.code)
            assertTrue(htmlResp.headers["content-type"].orEmpty().contains("text/html"))
            val html = htmlResp.body.toString(Charsets.UTF_8)
            assertTrue("<video" in html && "src=\"/${proxy.token}/stream\"" in html)
            assertTrue("__nkToggle" in html && "__nkSeek" in html && "__nkVid" in html)

            val full = req(proxy.streamUrl)
            assertEquals(200, full.code)
            assertEquals("video/mp4", full.headers["content-type"])
            assertContentEquals(payload, full.body)

            val head = req(proxy.streamUrl, method = "HEAD")
            assertEquals(200, head.code)
            assertEquals(payload.size.toString(), head.headers["content-length"])
            assertEquals(0, head.body.size)

            val part = req(proxy.streamUrl, range = "bytes=100-299")
            assertEquals(206, part.code)
            assertEquals("bytes 100-299/${payload.size}", part.headers["content-range"])
            assertContentEquals(payload.copyOfRange(100, 300), part.body)

            assertTrue(seenReferers.all { it == "https://www.bilibili.com/" }, "MediaHeaders Referer 应透传给上游：$seenReferers")
            assertTrue("bytes=100-299" in seenRanges)

            val badToken = req("http://127.0.0.1:${proxy.port}/deadbeef/stream")
            assertEquals(404, badToken.code)
            assertEquals(405, req(proxy.streamUrl, method = "POST").code)
        } finally {
            proxy.close()
            MediaHeaders.override = oldOverride
            upstream.shutdown()
        }
        assertTrue(runCatching { req(proxy.playerUrl) }.isFailure, "关闭后回环端口应立即释放")
    }

    @Test fun lanServerHooksManageMulticastLockAndTranscode() {
        val oldCan = LanServer.canTranscodeHook
        val oldTx = LanServer.transcodeHook
        val oldLock = LanServer.multicastLockHook
        val oldTarget = LanServer.ssdpTarget
        val acquired = AtomicInteger()
        val released = AtomicInteger()
        val responder = DatagramSocket(0, InetAddress.getLoopbackAddress())
        try {
            val stubOut = File.createTempFile("lan-hook-tx", ".mp3")
            LanServer.canTranscodeHook = { true }
            LanServer.transcodeHook = { src, target -> if (src == "file:///a.flac" && target == "mp3") stubOut else null }
            assertTrue(LanServer.canTranscode)
            assertEquals(stubOut, LanServer.transcode("file:///a.flac", "mp3"))
            assertEquals(null, LanServer.transcode("file:///a.flac", "wav"))
            stubOut.delete()

            LanServer.ssdpTarget = InetSocketAddress(InetAddress.getLoopbackAddress(), responder.localPort)
            LanServer.multicastLockHook = {
                acquired.incrementAndGet()
                val unlock: () -> Unit = { released.incrementAndGet() }
                unlock
            }
            val t = thread(isDaemon = true) {
                val buf = ByteArray(1024)
                val p = DatagramPacket(buf, buf.size)
                runCatching { responder.receive(p) }
                val reply = "HTTP/1.1 200 OK\r\nLOCATION: http://192.168.1.9:8200/desc.xml\r\nST: ssdp:all\r\nUSN: uuid:android-test\r\n\r\n"
                responder.send(DatagramPacket(reply.toByteArray(), reply.length, p.socketAddress))
            }
            val found = LanServer.discover("ssdp:all", 400L)
            t.join(1500)
            assertEquals(1, acquired.get(), "discover 开始前应申请组播锁")
            assertEquals(1, released.get(), "discover 结束后必须释放组播锁")
            assertNotNull(found.firstOrNull { it.location == "http://192.168.1.9:8200/desc.xml" })
        } finally {
            LanServer.canTranscodeHook = oldCan
            LanServer.transcodeHook = oldTx
            LanServer.multicastLockHook = oldLock
            LanServer.ssdpTarget = oldTarget
            responder.close()
        }
    }

    @Test fun macWebViewIsolatedSessionPreservesNavigationPolicy() {
        val urls = mutableListOf<String>()
        val s = MacWebView.Session(
            stopOn = "^https://example\\.test/done",
            cookieUrl = "https://example.test",
            clearCookie = null,
            onCookie = {},
            onUrl = { urls += it },
            onOpen = {},
            isolated = true,
        )
        assertFalse(s.decide("https://example.test/done?ok=1", mainFrame = true))
        assertTrue(s.decide("https://example.test/login", mainFrame = true))
        assertEquals(listOf("https://example.test/done?ok=1", "https://example.test/login"), urls)
    }
}
