package cc.catsuki.nekoplay

import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.jupiter.api.Assumptions.assumeTrue
import java.io.File
import java.net.HttpURLConnection
import java.net.InetSocketAddress
import java.net.URL
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/** 投放转码：设备不收原格式时转成它收的 MP3 / WAV / L16；nk.lan.stats 看设备有没有来取歌 */
class LanTranscodeTest {
    @Test fun formatsAreMatchedLikeDevicesWriteThem() {
        assertTrue(LanCast.accepts(listOf("audio/mp3", "audio/x-wav"), "audio/mpeg"))
        assertTrue(LanCast.accepts(listOf("audio/x-flac"), "audio/flac"))
        assertFalse(LanCast.accepts(listOf("audio/mpeg"), "audio/flac"))
        assertTrue(LanCast.accepts(listOf("*"), "audio/flac"))
        assertTrue(LanCast.accepts(listOf("audio/*"), "audio/ogg"))
        // 不知道设备收什么：原样给
        assertTrue(LanCast.accepts(emptyList(), "audio/flac"))
        assertEquals(listOf("mp3", "wav", "l16"), LanCast.targetsFor(listOf("audio/L16;rate=44100;channels=2", "audio/wav", "audio/mpeg")))
        assertEquals(listOf("mp3"), LanCast.targetsFor(listOf("audio/x-mp3")))
        assertEquals(emptyList(), LanCast.targetsFor(listOf("audio/flac", "audio/mp4")))
    }

    @Test fun mp3AndLpcmCarryTheirDlnaProfile() {
        assertTrue("DLNA.ORG_PN=MP3;" in LanServer.dlnaHeaders("audio/mpeg"))
        assertTrue("DLNA.ORG_PN=LPCM;" in LanServer.dlnaHeaders("audio/L16;rate=44100;channels=2"))
        assertEquals(LanServer.DLNA_HEADERS, LanServer.dlnaHeaders("audio/flac"))
    }

    @Test fun wavBecomesBigEndianL16WithoutHeader() {
        val pcm = ByteArray(44100 * 4) { (it % 251).toByte() }
        val wav = File.createTempFile("wav-test", ".wav").apply { writeBytes(wavOf(pcm)) }
        try {
            assertEquals(44L, MpvTranscode.dataOffset(wav))
            val l16 = MpvTranscode.toL16(wav)
            try {
                val out = l16.readBytes()
                assertEquals(pcm.size, out.size)
                for (i in pcm.indices step 2) { assertEquals(pcm[i], out[i + 1]); assertEquals(pcm[i + 1], out[i]) }
            } finally { l16.delete() }
        } finally { wav.delete() }
    }

    private fun wavOf(pcm: ByteArray): ByteArray = ByteBuffer.allocate(44 + pcm.size).order(ByteOrder.LITTLE_ENDIAN).apply {
        put("RIFF".toByteArray()); putInt(36 + pcm.size); put("WAVE".toByteArray())
        put("fmt ".toByteArray()); putInt(16); putShort(1); putShort(2); putInt(44100); putInt(44100 * 4); putShort(4); putShort(16)
        put("data".toByteArray()); putInt(pcm.size); put(pcm)
    }.array()

    /** 本机装了 libmpv 和 ffmpeg 时才跑：FLAC 真转成 MP3 和 WAV */
    @Test fun mpvTurnsFlacIntoMp3AndWav() {
        assumeTrue(MpvLib.lib != null, "no libmpv")
        val ff = listOf("/usr/bin/ffmpeg", "/usr/local/bin/ffmpeg", "/opt/homebrew/bin/ffmpeg").firstOrNull { File(it).exists() }
        assumeTrue(ff != null, "no ffmpeg")
        val f = File(System.getProperty("java.io.tmpdir"), "cast-src.flac")
        val p = ProcessBuilder(ff, "-loglevel", "error", "-y", "-f", "lavfi", "-i", "sine=f=440:d=5", "-ac", "2", f.absolutePath).redirectErrorStream(true).start()
        assertTrue(p.waitFor() == 0, p.inputStream.bufferedReader().readText())
        val wav = assertNotNull(MpvTranscode.transcode(f.toURI().toString(), "wav"))
        assertTrue(MpvTranscode.valid(wav, "wav") && wav.length() > 5 * 44100 * 4 - 8192, "wav ${wav.length()}")
        wav.delete()
        // 播放内核没带 MP3 编码器时返回 null（调用方会换 WAV），带了就要是像样的 MP3
        MpvTranscode.transcode(f.toURI().toString(), "mp3")?.let { mp3 -> assertTrue(MpvTranscode.valid(mp3, "mp3")); mp3.delete() }
        f.delete()
    }

    // ---------- 经插件接口走一遍 ----------
    private val flac = Random(5).nextBytes(64_000)
    private val cdn = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
        createContext("/") { ex ->
            ex.responseHeaders.add("Content-Type", "audio/flac")
            ex.sendResponseHeaders(200, flac.size.toLong())
            ex.responseBody.use { it.write(flac) }
        }
        start()
    }
    private val base = "http://127.0.0.1:${cdn.address.port}"
    private val source = """
        // @id _lan_tc_src
        // @name _lan_tc_src
        // @type source
        // @version 1.0.0
        // @api 2
        nk.register({ search() { return []; }, stream(id) { return { url: '$base/song.flac', ext: 'flac' }; } });
    """.trimIndent()
    private val caster = """
        // @id _lan_tc_caster
        // @name caster
        // @type feature
        // @version 1.0.0
        // @api 4
        // @permissions lan.serve
        nk.registerFeature({
          serve(o) { return nk.lan.serve(o.t, { peer: '127.0.0.1', accept: o.accept }); },
          stats(u) { return nk.lan.stats(u); },
          stop(u) { return nk.lan.stop(u); },
        });
    """.trimIndent()

    private fun get(url: String): Int = (URL(url).openConnection() as HttpURLConnection).run { val c = responseCode; runCatching { inputStream.readBytes() }; disconnect(); c }

    @Test fun deviceThatTakesTheFormatGetsItAsIsAndStatsCountRequests() = runBlocking {
        TestEnv.init()
        val s = Plugins.importAll(source); val c = Plugins.importAll(caster)
        val track = PluginBridge.trackJson(Track("@${s.id}:1", "歌", "歌手", "专辑", 5_000, null))
        try {
            val r = c.call("serve", JSONObject().put("t", track).put("accept", JSONArray(listOf("audio/x-flac", "audio/mpeg")))) as JSONObject
            assertEquals("audio/flac", r.getString("mime")); assertFalse(r.has("transcoded"))
            val url = r.getString("url")
            val before = c.call("stats", url) as JSONObject
            assertEquals(0, before.getInt("hits"))
            assertEquals(200, get(url))
            val after = c.call("stats", url) as JSONObject
            assertEquals(1, after.getInt("hits"))
            assertTrue(after.getLong("bytes") >= 0)
            c.call("stop", url)
            assertEquals(null, c.call("stats", url))
            // 设备只收 MP3：有播放内核时转码；没有时说清楚这个平台转不了，不把 FLAC 硬塞过去
            val mp3 = runCatching { c.call("serve", JSONObject().put("t", track).put("accept", JSONArray(listOf("audio/mpeg")))) as JSONObject }
            if (MpvLib.lib == null) {
                assertTrue(mp3.exceptionOrNull()?.message.orEmpty().contains("不能转码"), mp3.exceptionOrNull()?.message)
            } else {
                // 假 CDN 给的是随机字节，解不出来：要报转码失败，而不是投一个坏文件
                assertTrue(mp3.isFailure || mp3.getOrNull()?.optString("transcoded") == "mp3")
            }
        } finally {
            c.call("stop", null); Plugins.delete(c.id); Plugins.delete(s.id); SourcePlayback.forget("@${s.id}:1"); cdn.stop(0)
        }
    }

    @Test fun nothingTheDeviceTakesIsReportedPlainly() = runBlocking {
        TestEnv.init()
        val s = Plugins.importAll(source.replace("_lan_tc_src", "_lan_tc_src2")); val c = Plugins.importAll(caster.replace("_lan_tc_caster", "_lan_tc_caster2"))
        val track = PluginBridge.trackJson(Track("@${s.id}:1", "歌", "歌手", "专辑", 5_000, null))
        try {
            val e = runCatching { c.call("serve", JSONObject().put("t", track).put("accept", JSONArray(listOf("audio/mp4")))) }.exceptionOrNull()
            assertTrue(e?.message.orEmpty().contains("MP3 / WAV"), e?.message)
        } finally {
            c.call("stop", null); Plugins.delete(c.id); Plugins.delete(s.id); SourcePlayback.forget("@${s.id}:1"); cdn.stop(0)
        }
    }

    @Test fun trackRefsFromRemoteCommandsCanBeServed() = runBlocking {
        TestEnv.init()
        val s = Plugins.importAll(source.replace("_lan_tc_src", "_lan_tc_src3")); val c = Plugins.importAll(caster.replace("_lan_tc_caster", "_lan_tc_caster3"))
        try {
            // 投放时在列表里点歌，本体发给插件的是曲目引用 {kind:'plugin', plugin, id}
            val ref = JSONObject().put("kind", "plugin").put("plugin", s.id).put("id", "1").put("title", "引用的歌")
            val r = c.call("serve", JSONObject().put("t", ref)) as JSONObject
            assertEquals("引用的歌", r.getString("title"))
            assertContentEquals(flac, URL(r.getString("url")).readBytes())
        } finally {
            c.call("stop", null); Plugins.delete(c.id); Plugins.delete(s.id); SourcePlayback.forget("@${s.id}:1"); cdn.stop(0)
        }
    }
}
