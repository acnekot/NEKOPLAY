package cc.catsuki.nekoplay

import cc.catsuki.nekoplay.DavMusic
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class DavTest {
    private lateinit var server: MockWebServer

    @BeforeTest fun setUp() { TestEnv.init(); server = MockWebServer().apply { start() } }
    @AfterTest fun tearDown() { server.shutdown() }

    private val multistatus = """<?xml version="1.0" encoding="utf-8"?>
        <D:multistatus xmlns:D="DAV:">
          <D:response><D:href>/music/</D:href><D:propstat><D:prop><D:resourcetype><D:collection/></D:resourcetype></D:prop></D:propstat></D:response>
          <D:response><D:href>/music/%E5%91%A8%E6%9D%B0%E4%BC%A6/</D:href><D:propstat><D:prop><D:resourcetype><D:collection/></D:resourcetype></D:prop></D:propstat></D:response>
          <D:response><D:href>/music/%E5%91%A8%E6%9D%B0%E4%BC%A6%20-%20%E6%99%B4%E5%A4%A9.flac</D:href><D:propstat><D:prop><D:resourcetype/><D:getcontentlength>1234</D:getcontentlength></D:prop></D:propstat></D:response>
          <D:response><D:href>/music/notes.txt</D:href><D:propstat><D:prop><D:resourcetype/></D:prop></D:propstat></D:response>
        </D:multistatus>"""

    @Test fun listsFoldersFirstAndOnlyAudio() = runBlocking {
        server.enqueue(MockResponse().setResponseCode(207).setBody(multistatus))
        DavMusic.save(server.url("/music").toString(), "neko", "p@ss word")
        val l = DavMusic.list(DavMusic.root)
        assertEquals(listOf("周杰伦", "周杰伦 - 晴天.flac"), l.map { it.name })
        assertTrue(l[0].dir)
        assertEquals(1234L, l[1].size)
        val req = server.takeRequest()
        assertEquals("PROPFIND", req.method)
        assertEquals("1", req.getHeader("Depth"))
        assertTrue(req.getHeader("Authorization")!!.startsWith("Basic "))
    }

    @Test fun trackSplitsArtistAndTitle() {
        DavMusic.save("https://pan.example.com/dav", "", "")
        val t = DavMusic.trackOf(DavMusic.Entry("周杰伦 - 晴天.flac", "/dav/%E4%B8%93%E8%BE%91/a.flac", false, 0))
        assertEquals("周杰伦", t.artist)
        assertEquals("晴天", t.title)
        assertEquals("专辑", t.album)
        assertEquals("dav:/dav/%E4%B8%93%E8%BE%91/a.flac", t.src)
        // 没有「 - 」的文件名：整个当歌名
        assertEquals("纯音乐", DavMusic.trackOf(DavMusic.Entry("纯音乐.mp3", "/x.mp3", false, 0)).title)
    }

    @Test fun playUrlCarriesEncodedCredentials() {
        DavMusic.save("https://pan.example.com:8443/dav", "neko@home", "p@ss word")
        assertEquals("https://neko%40home:p%40ss%20word@pan.example.com:8443/dav/a.flac", DavMusic.playUrl("dav:/dav/a.flac"))
        DavMusic.save("http://192.168.1.2:5244/dav", "", "")
        assertEquals("http://192.168.1.2:5244/dav/a.flac", DavMusic.playUrl("dav:/dav/a.flac"))
    }

    @Test fun percentDecodingKeepsPlusAndUtf8() {
        assertEquals("a+b 周", DavMusic.dec("a+b%20%E5%91%A8"))
        assertEquals("100%", DavMusic.dec("100%"))
    }

    /** 设置里的示例地址就是中文文件夹：怎么填都只列里面的东西，不把这个文件夹自己也列出来 */
    @Test fun folderNeverListsItself() = runBlocking {
        fun entry(href: String, dir: Boolean) = "<D:response><D:href>$href</D:href><D:propstat><D:prop><D:resourcetype>${if (dir) "<D:collection/>" else ""}</D:resourcetype></D:prop></D:propstat></D:response>"
        val enc = "/dav/%E9%9F%B3%E4%B9%90%20a"
        // 填的写法 to 服务器回的写法：编码、小写的编码、没编码、大小写不同
        for ((typed, href) in listOf("/dav/音乐 a" to enc, enc to enc, "/dav/%e9%9f%b3%e4%b9%90%20a/" to enc, "/dav/音乐 a/" to "/dav/音乐 a", "/DAV/音乐 a" to enc)) {
            DavMusic.save(server.url("/").toString().trimEnd('/') + typed, "", "")
            server.enqueue(MockResponse().setResponseCode(207).setBody("<D:multistatus xmlns:D=\"DAV:\">${entry("$href/", true)}${entry("$href/live/", true)}${entry("$href/a.mp3", false)}</D:multistatus>"))
            assertEquals(listOf("live", "a.mp3"), DavMusic.list(DavMusic.root).map { it.name }, "填 $typed，服务器回 $href")
            assertTrue(server.takeRequest().path!!.equals("$enc/", ignoreCase = true), "请求的地址都是编码过的")
        }
        DavMusic.save("", "", "")
    }

    @Test fun rootIsAlwaysEncodedOnce() {
        fun root(path: String): String { DavMusic.save("https://pan.example.com$path", "", ""); return DavMusic.root }
        assertEquals("/", root("")); assertEquals("/dav/", root("/dav/"))
        assertEquals("/dav/%E9%9F%B3%E4%B9%90/", root("/dav/音乐"))
        assertEquals("/dav/%E9%9F%B3%E4%B9%90/", root("/dav/%E9%9F%B3%E4%B9%90"), "已经编过的不再编一遍")
        assertEquals("/dav/100%25/a%20b+c/", root("/dav/100%/a b+c"))
        DavMusic.save("", "", "")
    }

    /** 接力到另一台设备：一台填中文、一台填编码过的地址，是同一个曲库 */
    @Test fun sameLibraryHoweverTheFolderIsTyped() {
        val song = DavMusic.trackOf(DavMusic.Entry("a.mp3", "/dav/%E9%9F%B3%E4%B9%90/live/a.mp3", false, 0))
        val refs = listOf("/dav/音乐", "/dav/%E9%9F%B3%E4%B9%90/").map { DavMusic.save("https://pan.example.com$it", "", ""); assertNotNull(TrackRefs.refOf(song), "填 $it") }
        assertEquals(listOf("live/a.mp3"), refs.map { it.getString("path") }.distinct())
        assertEquals(1, refs.map { it.getString("library") }.distinct().size)
        // 服务器给的路径没编码时也认得出
        assertEquals("live/%E6%99%B4.mp3", TrackRefs.refOf(DavMusic.trackOf(DavMusic.Entry("晴.mp3", "/dav/音乐/live/晴.mp3", false, 0)))?.getString("path"))
        DavMusic.save("", "", "")
    }
}
