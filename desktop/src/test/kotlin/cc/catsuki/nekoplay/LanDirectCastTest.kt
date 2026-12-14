package cc.catsuki.nekoplay

import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import java.net.InetAddress
import java.net.InetSocketAddress
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** macOS DLNA 投放修复单测：同网段选网卡、过滤虚拟/VPN 网卡、直链优先与 https→http 降级、回退本地服务 */
class LanDirectCastTest {
    @Test
    fun matchesSameSubnetAndExcludesVirtualInterfaces() {
        fun ip(s: String) = InetAddress.getByName(s).address
        assertTrue(LanServer.sameSubnet(ip("192.168.1.42"), 24, ip("192.168.1.8")))
        assertFalse(LanServer.sameSubnet(ip("192.168.1.42"), 24, ip("192.168.2.8")))
        assertTrue(LanServer.sameSubnet(ip("10.0.1.5"), 16, ip("10.0.99.8")))
        assertFalse(LanServer.sameSubnet(ip("198.18.0.1"), 16, ip("192.168.1.8")))
        assertFalse(LanServer.sameSubnet(ip("192.168.1.42"), 0, ip("192.168.1.8")))

        assertTrue(LanServer.isVirtualInterface("utun3"))
        assertTrue(LanServer.isVirtualInterface("awdl0"))
        assertTrue(LanServer.isVirtualInterface("llw0"))
        assertTrue(LanServer.isVirtualInterface("bridge100"))
        assertTrue(LanServer.isVirtualInterface("tailscale0"))
        assertTrue(LanServer.isVirtualInterface("wg0"))
        assertFalse(LanServer.isVirtualInterface("en0", "Wi-Fi"))
        assertFalse(LanServer.isVirtualInterface("eth0", "Ethernet"))
    }

    @Test
    fun tryDirectPrefersHttpAndDowngradesHttpsWhenSpeakerLacksHttps() {
        val probed = mutableListOf<String>()
        val fakeHost = object : LanHost {
            override fun serve(owner: String, file: java.io.File, name: String, mime: String, peer: String?, temp: Boolean) =
                LanHost.Served("http://192.168.1.2:8000/x", 10)
            override fun stop(owner: String, url: String?) = 0
            override fun discover(st: String, timeoutMs: Long) = emptyList<LanHost.Found>()
            override fun probeDirect(url: String): Long? {
                probed += url
                return if (url.startsWith("http://")) 123_456L else if (url.contains("tls-ok")) 789_000L else null
            }
        }

        // http 直链直接返回
        val r1 = LanCast.tryDirect(fakeHost, "http://cdn.example.test/track.flac", allowHttps = false)
        assertNotNull(r1)
        assertEquals("http://cdn.example.test/track.flac", r1.first)
        assertEquals(123_456L, r1.second)

        // https 直链且音响不支持 https：自动尝试同 CDN 的 http 版本
        probed.clear()
        val r2 = LanCast.tryDirect(fakeHost, "https://cdn.example.test/track.flac", allowHttps = false)
        assertNotNull(r2)
        assertEquals("http://cdn.example.test/track.flac", r2.first)
        assertEquals(listOf("http://cdn.example.test/track.flac"), probed)

        // 音响支持 https 时保留 https 直链
        probed.clear()
        val r3 = LanCast.tryDirect(fakeHost, "https://tls-ok.example.test/track.flac", allowHttps = true)
        assertNotNull(r3)
        assertEquals("https://tls-ok.example.test/track.flac", r3.first)
        assertEquals(789_000L, r3.second)

        // 直链探测失败时返回 null（回退到本地代理）
        val failHost = object : LanHost by fakeHost {
            override fun probeDirect(url: String): Long? = null
        }
        assertNull(LanCast.tryDirect(failHost, "http://cdn.example.test/fail.flac", allowHttps = false))
    }

    @Test
    fun serveWithDirectOptionReturnsDirectUrlWhenSupported() = runBlocking {
        TestEnv.init()
        val payload = Random(21).nextBytes(16_384)
        val cdn = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
            createContext("/") { ex ->
                val r = ex.requestHeaders.getFirst("Range")?.removePrefix("bytes=")
                ex.responseHeaders.add("Content-Type", "audio/flac")
                if (r == "0-0") {
                    ex.responseHeaders.add("Content-Range", "bytes 0-0/${payload.size}")
                    ex.sendResponseHeaders(206, 1)
                    ex.responseBody.use { it.write(payload, 0, 1) }
                } else {
                    ex.sendResponseHeaders(200, payload.size.toLong())
                    ex.responseBody.use { it.write(payload) }
                }
            }
            start()
        }
        val base = "http://127.0.0.1:${cdn.address.port}"
        val src = """
            // @id _lan_dir_src
            // @name _lan_dir_src
            // @type source
            // @version 1.0.0
            // @api 2
            nk.register({ search() { return []; }, stream(id) { return { url: '$base/sample.flac', ext: 'flac' }; } });
        """.trimIndent()
        val caster = """
            // @id _lan_dir_caster
            // @name _lan_dir_caster
            // @type feature
            // @version 1.0.0
            // @api 4
            // @permissions lan.serve
            nk.registerFeature({
              serve(o) { return nk.lan.serve(o.t, { peer: '127.0.0.1', accept: o.accept, direct: true, https: false }); },
              stop(u) { return nk.lan.stop(u); },
            });
        """.trimIndent()
        val s = Plugins.importAll(src)
        val c = Plugins.importAll(caster)
        try {
            val track = PluginBridge.trackJson(Track("@${s.id}:1", "Sample", "Artist", "Album", 10_000, null))
            val res = c.call("serve", JSONObject().put("t", track).put("accept", JSONArray(listOf("audio/flac", "audio/mpeg")))) as JSONObject
            assertTrue(res.optBoolean("direct", false), "Expected direct URL cast")
            assertEquals("$base/sample.flac", res.getString("url"))
            assertEquals("audio/flac", res.getString("mime"))
            assertEquals(payload.size.toLong(), res.getLong("size"))
        } finally {
            c.call("stop", null)
            Plugins.delete(c.id)
            Plugins.delete(s.id)
            SourcePlayback.forget("@${s.id}:1")
            cdn.stop(0)
        }
    }
}
