package cc.catsuki.nekoplay

import kotlinx.coroutines.runBlocking
import java.net.HttpURLConnection
import java.net.URI
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** 电脑版 CD 播放：光盘 ID、目录解析、CD-Text、本机 WAV 地址、MusicBrainz 结果挑选 */
class CdTest {
    @BeforeTest fun setup() = TestEnv.init()

    /** libdiscid 自带测试（test_put.c）的例子：1–22 轨 */
    private val toc22 = listOf(150, 9700, 25887, 39297, 53795, 63735, 77517, 94877, 107270, 123552, 135522, 148422, 161197, 174790, 192022, 205545, 218010, 228700, 239590, 255470, 266932, 288750)
    private val doc = CdToc(1, 22, toc22.map { it - 150 }, 303602 - 150)

    @Test fun musicBrainzDiscId() {
        assertEquals("xUp1F2NkfP8s8jaeFn_Av3jNEI4-", CdId.musicBrainz(doc))
        assertEquals("1+22+303602+" + toc22.joinToString("+"), CdId.tocParam(doc))
    }

    @Test fun enhancedCdSkipsDataTrack() {
        // 增强型 CD：第 3 轨是电脑数据，音乐到它前面 11400 扇区结束
        val t = CdToc(1, 3, listOf(0, 20000, 60000), 90000, data = setOf(3))
        assertEquals(listOf(1, 2), t.audio)
        assertEquals(60000 - CdToc.GAP, t.end(2))
        assertEquals(60000 - CdToc.GAP, t.audioLeadout)
        assertEquals("1+2+48750+150+20150", CdId.tocParam(t))
        assertEquals(20000 * 1000L / 75, t.durationMs(1))
    }

    @Test fun windowsTocParsed() {
        val b = ByteArray(804)
        b[2] = 1; b[3] = 3
        fun put(i: Int, ctrl: Int, track: Int, lba: Int) {
            val a = lba + 150; val o = 4 + i * 8
            b[o + 1] = (0x10 or ctrl).toByte(); b[o + 2] = track.toByte()
            b[o + 5] = (a / 75 / 60).toByte(); b[o + 6] = (a / 75 % 60).toByte(); b[o + 7] = (a % 75).toByte()
        }
        put(0, 0, 1, 0); put(1, 0, 2, 13000); put(2, 4, 3, 40000); put(3, 0, 0xAA, 70000)
        val t = assertNotNull(CdWin.parseToc(b))
        assertEquals(listOf(0, 13000, 40000), t.starts)
        assertEquals(70000, t.leadout)
        assertEquals(setOf(3), t.data)
    }

    @Test fun macFullTocParsed() {
        val b = ByteArray(4 + 11 * 4)
        fun put(i: Int, ctrl: Int, point: Int, lba: Int) {
            val a = lba + 150; val o = 4 + i * 11
            b[o] = 1; b[o + 1] = (0x10 or ctrl).toByte(); b[o + 3] = point.toByte()
            b[o + 8] = (a / 75 / 60).toByte(); b[o + 9] = (a / 75 % 60).toByte(); b[o + 10] = (a % 75).toByte()
        }
        put(0, 0, 0xA2, 50000); put(1, 0, 1, 0); put(2, 0, 2, 20000); put(3, 0, 0xA0, 0)
        val t = assertNotNull(CdMac.fullToc(b))
        assertEquals(1, t.first); assertEquals(2, t.last); assertEquals(listOf(0, 20000), t.starts); assertEquals(50000, t.leadout)
    }

    @Test fun macPlistFallbackDropsLeadIn() {
        val xml = """<dict><key>Sessions</key><array><dict><key>Leadout Block</key><integer>30150</integer><key>Track Array</key><array>
            <dict><key>Data</key><false/><key>Point</key><integer>1</integer><key>Start Block</key><integer>150</integer></dict>
            <dict><key>Data</key><false/><key>Point</key><integer>2</integer><key>Start Block</key><integer>10150</integer></dict>
            </array></dict></array></dict>"""
        val t = assertNotNull(CdMac.parsePlist(xml))
        assertEquals(listOf(0, 10000), t.starts); assertEquals(30000, t.leadout)
    }

    private fun pack(type: Int, track: Int, seq: Int, text: ByteArray): ByteArray =
        ByteArray(18).also { it[0] = type.toByte(); it[1] = track.toByte(); it[2] = seq.toByte(); text.copyInto(it, 4, 0, minOf(12, text.size)) }

    @Test fun cdTextTitlesAndGbk() {
        // 专辑名「Hits」+ 第 1 轨「One」+ 第 2 轨「Two」，第二个包接着上一个包写；歌手是 GBK 编码的「张三」，第 1 轨同上（制表符）
        val all = "Hits\u0000One\u0000Two\u0000".toByteArray()
        val gbk = "张三".toByteArray(charset("GBK"))
        val perf = gbk + byteArrayOf(0) + byteArrayOf(9, 0)
        val raw = pack(0x80, 0, 0, all.copyOfRange(0, 12)) + pack(0x80, 2, 1, all.copyOfRange(12, all.size)) + pack(0x81, 0, 2, perf)
        val t = assertNotNull(CdTextParse.parse(raw))
        assertEquals("Hits", t.album)
        assertEquals("One", t.titles[1]); assertEquals("Two", t.titles[2])
        assertEquals("张三", t.artist); assertEquals("张三", t.performers[1])
        val a = CdMeta.fromText(t, CdToc(1, 2, listOf(0, 1000), 2000))
        assertEquals(CdSong("One", "张三"), a.tracks[1]); assertEquals("cdtext", a.from)
    }

    @Test fun latinCdTextStaysLatin() = assertEquals("Café", CdTextParse.decode("Café".toByteArray(Charsets.ISO_8859_1), 0, false))

    @Test fun localWavServesRanges() {
        val pcm = object : CdPcm {
            override val bytes = 10_000L
            override fun read(off: Long, buf: ByteArray, len: Int): Int {
                if (off >= bytes) return -1
                val n = minOf(len.toLong(), bytes - off).toInt()
                for (i in 0 until n) buf[i] = ((off + i) % 251).toByte()
                return n
            }
        }
        val url = CdServer.url("test-1") { pcm }
        assertTrue(url.startsWith("http://127.0.0.1:"))
        val full = (URI(url).toURL().openConnection() as HttpURLConnection).run { inputStream.use { it.readBytes() } }
        assertEquals(44 + 10_000, full.size)
        assertEquals("RIFF", full.copyOfRange(0, 4).decodeToString()); assertEquals("data", full.copyOfRange(36, 40).decodeToString())
        val c = URI(url).toURL().openConnection() as HttpURLConnection
        c.setRequestProperty("Range", "bytes=1044-1047")
        assertEquals(206, c.responseCode)
        assertEquals("bytes 1044-1047/10044", c.getHeaderField("Content-Range"))
        assertEquals((1000 until 1004).map { (it % 251).toByte() }, c.inputStream.use { it.readBytes() }.toList())
        val bad = URI(url.replace("test-1", "nope")).toURL().openConnection() as HttpURLConnection
        assertEquals(404, bad.responseCode)
    }

    @Test fun rangeParsing() {
        assertEquals(100L to 199L, CdServer.parseRange("bytes=100-199", 1000))
        assertEquals(900L to 999L, CdServer.parseRange("bytes=-100", 1000))
        assertEquals(10L to 999L, CdServer.parseRange("bytes=10-", 1000))
        assertNull(CdServer.parseRange("items=1-2", 1000))
    }

    private val mbJson = """{"id":"x","releases":[
        {"id":"r-other","title":"Other","artist-credit":[{"name":"Nobody","joinphrase":""}],"cover-art-archive":{"front":true},
         "media":[{"position":1,"track-count":5,"discs":[],"tracks":[]}]},
        {"id":"r1","title":"滚石香港黄金十年","date":"1999-05-01","artist-credit":[{"name":"杜德伟","joinphrase":" & "},{"name":"Band","joinphrase":""}],
         "cover-art-archive":{"front":false},"release-group":{"id":"rg1"},
         "media":[{"position":1,"track-count":2,"discs":[{"id":"DISC"}],"tracks":[
            {"position":1,"title":"跟着我一辈子","recording":{"title":"跟着我一辈子"}},
            {"position":2,"title":"","recording":{"title":"情火"},"artist-credit":[{"name":"杜德伟","joinphrase":""}]}]}]}]}"""

    @Test fun musicBrainzPickAndCover() {
        val toc = CdToc(1, 2, listOf(0, 20000), 40000)
        val (a, covers) = assertNotNull(CdMeta.parseMb(mbJson, "DISC", toc))
        assertEquals("滚石香港黄金十年", a.title); assertEquals("杜德伟 & Band", a.artist); assertEquals("1999", a.year)
        assertEquals(CdSong("跟着我一辈子", "杜德伟 & Band"), a.tracks[1]); assertEquals(CdSong("情火", "杜德伟"), a.tracks[2])
        assertEquals(listOf("https://coverartarchive.org/release-group/rg1/front-500"), covers)
    }

    @Test fun lookupCachesAndFallsBackToCdText() = runBlocking {
        val toc = CdToc(1, 2, listOf(0, 20000), 40000)
        val id = CdId.musicBrainz(toc)
        CdMeta.forget(id)
        val oldFetch = CdMeta.fetch; val oldExists = CdMeta.exists; val oldBorrow = CdMeta.borrowCover
        try {
            var calls = 0
            CdMeta.exists = { true }
            CdMeta.borrowCover = { "https://example.com/borrowed.jpg" }
            // 查不到：用 CD-Text，借一张封面，不存缓存
            CdMeta.fetch = { calls++; null }
            val text = CdText("Hits", "Band", mapOf(1 to "One"))
            val a = assertNotNull(CdMeta.lookup(CdDisc("E:", toc, text), id))
            assertEquals("cdtext", a.from); assertEquals("https://example.com/borrowed.jpg", a.cover)
            assertNull(CdMeta.cached(id))
            // 查到了：用 MusicBrainz 的，存起来，下次不联网
            CdMeta.fetch = { calls++; mbJson.replace("DISC", id) }
            val b = assertNotNull(CdMeta.lookup(CdDisc("E:", toc, text), id))
            assertEquals("musicbrainz", b.from); assertEquals("https://coverartarchive.org/release-group/rg1/front-500", b.cover)
            val before = calls
            assertEquals(b, CdMeta.lookup(CdDisc("E:", toc, null), id))
            assertEquals(before, calls)
        } finally { CdMeta.fetch = oldFetch; CdMeta.exists = oldExists; CdMeta.borrowCover = oldBorrow; CdMeta.forget(id) }
    }

    @Test fun tracksUsePlaceholdersUntilNamed() {
        val toc = CdToc(1, 3, listOf(0, 7500, 15000), 22500, data = setOf(3))
        val list = CdLib.tracks("ID", toc, null)
        assertEquals(2, list.size)
        assertEquals(listOf("cd:ID:1", "cd:ID:2"), list.map { it.id })
        assertEquals(CdLib.placeholder(1), list[0].title)
        assertEquals("cd:ID:2", list[1].src)
        assertEquals(100_000L, list[0].durationMs)
        val named = CdLib.tracks("ID", toc, CdAlbum("A", "B", mapOf(2 to CdSong("Two", "C")), "https://x/c.jpg"))
        assertEquals("Two", named[1].title); assertEquals("C", named[1].artist); assertEquals("B", named[0].artist); assertEquals("https://x/c.jpg", named[0].cover)
    }
}
