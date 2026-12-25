package cc.catsuki.nekoplay

import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import okhttp3.mockwebserver.SocketPolicy
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** 检查更新的重试和备用线路：/api/ 当 api.github.com，/web/ 当 github.com，/mirror/ 当第三方镜像 */
class UpdateSourceTest {
    private lateinit var server: MockWebServer
    private val hits = CopyOnWriteArrayList<String>()
    private val root get() = "http://127.0.0.1:${server.port}"

    @BeforeTest fun setUp() { TestEnv.init(); server = MockWebServer().apply { start() } }
    @AfterTest fun tearDown() { server.shutdown() }

    /** reply：(路径, 这个路径第几次被请求) → 响应；null 按 404 */
    private fun serve(reply: (String, Int) -> MockResponse?) {
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val p = request.path!!
                hits += p
                return reply(p, hits.count { it == p }) ?: MockResponse().setResponseCode(404)
            }
        }
    }

    /** 请求收到了，一个字节没回就断开：就是「unexpected end of stream on https://api.github.com/...」 */
    private fun cut() = MockResponse().setSocketPolicy(SocketPolicy.DISCONNECT_AFTER_REQUEST)
    private fun ok(body: Any) = MockResponse().setBody(body.toString())
    private fun hitsOf(prefix: String) = hits.count { it.startsWith(prefix) }

    private fun source(mirrors: List<String> = emptyList(), version: String = "0.8.6") = UpdateSource(
        OkHttpClient(), UpdateSource.Local(version, OLD, 1_000L), { names -> names.firstOrNull { it.endsWith(".msi") } },
        mirrors, "$root/api/", "$root/web/", gapMs = 1L,
    )
    private fun check(beta: Boolean, src: UpdateSource = source()) = runBlocking { src.check(beta) }

    private fun release(tag: String, sha: String = NEW, msi: Boolean = true, at: String = "2026-12-24T09:54:04Z") = JSONObject()
        .put("tag_name", tag).put("prerelease", '-' in tag).put("published_at", at).put("target_commitish", sha)
        .put("body", "说明").put("html_url", "https://github.com/acnekot/NEKOPLAY/releases/tag/$tag")
        .put("assets", JSONArray().apply {
            put(JSONObject().put("name", "a.deb").put("size", 1).put("browser_download_url", "https://example.invalid/a.deb"))
            if (msi) put(JSONObject().put("name", "a.msi").put("size", 7).put("browser_download_url", "https://example.invalid/a.msi").put("digest", "sha256:$SUM"))
        })

    private fun entry(tag: String, sha: String?) = """<entry><id>x</id><updated>2026-12-24T09:54:28Z</updated>
        <link rel="alternate" type="text/html" href="https://github.com/acnekot/NEKOPLAY/releases/tag/$tag"/><title>NEKOPLAY $tag</title>
        <content type="html">&lt;h3&gt;修复&lt;/h3&gt;&lt;ul&gt;&lt;li&gt;修了 A &amp;amp; B&lt;/li&gt;&lt;/ul&gt;""" +
        (sha?.let { "&lt;p&gt;测试版，构建自 &lt;a href=&quot;https://github.com/acnekot/NEKOPLAY/commit/$it&quot;&gt;&lt;tt&gt;x&lt;/tt&gt;&lt;/a&gt; 标题&lt;/p&gt;" } ?: "") +
        "</content></entry>"
    private fun feed(vararg e: String) = "<feed><updated>2026-12-24T09:38:27Z</updated>${e.joinToString("")}</feed>"

    @Test fun retriesAfterConnectionIsCut() {
        serve { _, n -> if (n < 3) cut() else ok(release("v0.8.7")) }
        val i = check(false)
        assertTrue(i.found); assertEquals("v0.8.7", i.title)
        assertEquals(7L, i.asset?.size); assertEquals(SUM, i.asset?.sha256)
        assertEquals(3, hits.size)
    }

    @Test fun retriesTruncatedAndNonJsonAnswers() {
        serve { _, n ->
            when (n) {
                1 -> ok("<html>请先登录网络</html>")
                2 -> ok("x".repeat(20_000)).setSocketPolicy(SocketPolicy.DISCONNECT_DURING_RESPONSE_BODY)
                else -> ok(release("v0.8.6"))
            }
        }
        assertFalse(check(false).found)
        assertEquals(3, hits.size)
    }

    @Test fun allLinesDownGivesReadableChineseError() {
        serve { _, _ -> cut() }
        val e = assertFailsWith<SourceError> { check(true, source(listOf("$root/mirror/"))) }
        assertEquals(UpdateSource.MSG_NET, e.message); assertEquals(ErrCode.NETWORK, e.code)
        assertEquals(3, hitsOf("/api/")); assertEquals(3, hitsOf("/web/")); assertEquals(1, hitsOf("/mirror/"))
        for (m in listOf(UpdateSource.MSG_NET, UpdateSource.MSG_LIMIT, UpdateSource.MSG_SERVER, UpdateSource.MSG_NO_RELEASE)) {
            assertNotNull(I18nUpdateDict.en[m], m); assertNotNull(I18nUpdateDict.ja[m], m)
        }
    }

    @Test fun rateLimitIsNotRetriedButOtherLineIsUsed() {
        serve { p, _ ->
            when {
                p.startsWith("/api/") -> MockResponse().setResponseCode(403).setBody("""{"message":"API rate limit exceeded"}""")
                p == "/web/releases/latest" -> MockResponse().setResponseCode(302).setHeader("Location", "$root/web/releases/tag/v0.8.6")
                else -> null
            }
        }
        val i = check(false)
        assertFalse(i.found); assertEquals("v0.8.6", i.title)
        assertEquals(listOf("/api/releases/latest", "/web/releases/latest"), hits.toList(), "已是最新时不用再查校验值")
    }

    @Test fun rateLimitedEverywhereSaysSo() {
        serve { p, _ -> if (p.startsWith("/api/")) MockResponse().setResponseCode(429) else cut() }
        val e = assertFailsWith<SourceError> { check(false) }
        assertEquals(UpdateSource.MSG_LIMIT, e.message); assertEquals(ErrCode.LIMIT, e.code)
        assertEquals(1, hitsOf("/api/"))
        // 代理拦下来的 403 不是限流，也不重试
        hits.clear(); serve { p, _ -> if (p.startsWith("/api/")) MockResponse().setResponseCode(403).setBody("Forbidden by proxy") else cut() }
        assertEquals(UpdateSource.MSG_NET, assertFailsWith<SourceError> { check(false) }.message)
        assertEquals(1, hitsOf("/api/"))
        hits.clear(); serve { p, _ -> if (p.startsWith("/api/")) MockResponse().setResponseCode(502) else cut() }
        assertEquals(UpdateSource.MSG_SERVER, assertFailsWith<SourceError> { check(false) }.message)
        assertEquals(3, hitsOf("/api/"))
    }

    @Test fun missingReleaseIsFinal() {
        serve { _, _ -> null }
        val e = assertFailsWith<SourceError> { check(false) }
        assertEquals(ErrCode.NOT_FOUND, e.code); assertEquals(1, hits.size)
    }

    @Test fun webLineTakesChecksumsFromGithub() {
        serve { p, _ ->
            when (p) {
                "/web/releases/latest" -> MockResponse().setResponseCode(302).setHeader("Location", "$root/web/releases/tag/v0.8.7")
                "/web/releases/download/v0.8.7/SHA256SUMS" -> ok("${"1".repeat(64)}  a.deb\n$SUM  NEKOPLAY-1.8.7.msi\n")
                else -> cut()
            }
        }
        val i = check(false)
        assertTrue(i.found); assertEquals("v0.8.7", i.title)
        assertEquals("NEKOPLAY-1.8.7.msi", i.asset?.name); assertEquals(SUM, i.asset?.sha256); assertEquals(0L, i.asset?.size)
        assertEquals("$root/web/releases/download/v0.8.7/NEKOPLAY-1.8.7.msi", i.url)
        assertEquals("$root/web/releases/tag/v0.8.7", i.page)
    }

    @Test fun noChecksumMeansNoInAppInstall() {
        for (bad in listOf(cut(), MockResponse().setResponseCode(500), ok("<html>not sums</html>"))) {
            hits.clear()
            serve { p, _ ->
                when {
                    p == "/web/releases/latest" -> MockResponse().setResponseCode(302).setHeader("Location", "$root/web/releases/tag/v0.8.7")
                    p.endsWith("SHA256SUMS") -> bad
                    else -> cut()
                }
            }
            val i = check(false)
            assertTrue(i.found); assertNull(i.asset); assertNull(i.url)
            assertEquals("$root/web/releases/tag/v0.8.7", i.page)
        }
    }

    @Test fun feedPicksNewestNightlyWithThisPlatform() {
        serve { p, _ ->
            when {
                // 同一天的 .10 排在 .9 后面；.10 没有本平台的包
                p == "/web/releases.atom" -> ok(feed(entry("v0.8.6-nightly.20261224.9", NEW), entry("v0.8.6-nightly.20261224.10", NEW), entry("v0.8.7", null)))
                p.endsWith(".10/SHA256SUMS") -> ok("$SUM  a.deb")
                p.endsWith(".9/SHA256SUMS") -> ok("$SUM  a.msi")
                else -> cut()
            }
        }
        val i = check(true)
        assertTrue(i.found); assertEquals("v0.8.6-nightly.20261224.9", i.title); assertEquals(SUM, i.asset?.sha256)
        assertEquals(listOf(true to "修复", false to "• 修了 A & B"), noteLines(i.notes).take(2))
    }

    /** 版本指纹用的提交号：接口和发布订阅给的是同一个；分支名、镜像给的都不算 */
    @Test fun commitComesFromGitHubOnly() {
        serve { _, _ -> ok(release("v0.8.7")) }
        assertEquals(NEW, check(false).commit)
        serve { _, _ -> ok(release("v0.8.7", sha = "main")) }
        assertNull(check(false).commit)
        serve { p, _ -> if (p == "/web/releases.atom") ok(feed(entry("v0.8.6-nightly.20261224.9", NEW))) else if (p.endsWith("SHA256SUMS")) ok("$SUM  a.msi") else cut() }
        assertEquals(NEW, check(true).commit)
        serve { p, _ -> if (p.startsWith("/mirror/")) ok(release("v0.8.7")) else cut() }
        assertNull(check(false, source(listOf("$root/mirror/"))).commit)
    }

    @Test fun feedKnowsWhenAlreadyLatest() {
        serve { p, _ -> if (p == "/web/releases.atom") ok(feed(entry("v0.8.6-nightly.20261224.4", OLD), entry("v0.8.6-nightly.20261224.3", NEW))) else cut() }
        assertFalse(check(true).found, "最新的就是本机这个提交打的")
        assertEquals(0, hits.count { it.endsWith("SHA256SUMS") })
        // 认不出是哪个提交打的：宁可报失败，也不乱说有没有更新
        serve { p, _ -> if (p == "/web/releases.atom") ok(feed(entry("v0.8.6-nightly.20261224.4", null))) else cut() }
        assertEquals(UpdateSource.MSG_NET, assertFailsWith<SourceError> { check(true) }.message)
    }

    @Test fun mirrorOnlyHintsAndNeverInstalls() {
        serve { p, _ -> if (p.startsWith("/mirror/")) ok(release("v0.8.7").put("html_url", "https://evil.example/")) else cut() }
        val i = check(false, source(listOf("$root/mirror/")))
        assertTrue(i.found); assertEquals("v0.8.7", i.title)
        assertNull(i.asset); assertNull(i.url); assertEquals("", i.notes)
        assertEquals("$root/web/releases/tag/v0.8.7", i.page)
        // 镜像可能是旧缓存：它说没有新版本不算数
        serve { p, _ -> if (p.startsWith("/mirror/")) ok(release("v0.8.6")) else cut() }
        assertFailsWith<SourceError> { check(false, source(listOf("$root/mirror/"))) }
        // 标签不像版本号的不认，不会拼进页面地址
        serve { p, _ -> if (p.startsWith("/mirror/")) ok(release("9.9.9/../../evil")) else cut() }
        assertFailsWith<SourceError> { check(false, source(listOf("$root/mirror/"))) }
    }

    @Test fun nightlyAsksForSmallPageFirst() {
        val few = JSONArray().put(release("v0.8.6-nightly.20261224.4")).put(release("v0.8.6"))
        serve { p, _ -> if (p == "/api/releases?per_page=30") ok(few) else null }
        assertEquals("v0.8.6-nightly.20261224.4", check(true).title)
        assertEquals(listOf("/api/releases?per_page=30"), hits.toList())
        // 最近 30 个都没有本平台的包才多要
        hits.clear()
        val none = (1..30).map { release("v0.8.6-nightly.20261224.$it", msi = false) }
        serve { p, _ ->
            when (p) {
                "/api/releases?per_page=30" -> ok(JSONArray(none))
                "/api/releases?per_page=100" -> ok(JSONArray(none + release("v0.8.6-nightly.20261220.1", at = "2026-12-20T00:00:00Z")))
                else -> null
            }
        }
        val i = check(true)
        assertEquals("v0.8.6-nightly.20261220.1", i.title); assertNotNull(i.asset)
        assertEquals(2, hits.size)
    }

    @Test fun mirrorPrefixesFollowRouteSetting() {
        assertEquals(emptyList(), UpdateMirror.prefixes(UpdateMirror.DIRECT))
        assertEquals("https://ghproxy.net/", UpdateMirror.prefixes("ghproxy.net").first())
        assertEquals(UpdateMirror.all.map { it.prefix }, UpdateMirror.prefixes(UpdateMirror.AUTO))
    }

    private companion object {
        val OLD = "a".repeat(40)
        val NEW = "b".repeat(40)
        val SUM = "0123456789abcdef".repeat(4)
    }
}
