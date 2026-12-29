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
    /** 取更新日志单独记，不算在 [hits] 里；默认取不到 */
    private val logHits = CopyOnWriteArrayList<String>()
    private var log: (String) -> MockResponse? = { null }
    private val root get() = "http://127.0.0.1:${server.port}"

    @BeforeTest fun setUp() { TestEnv.init(); server = MockWebServer().apply { start() } }
    @AfterTest fun tearDown() { server.shutdown() }

    /** reply：(路径, 这个路径第几次被请求) → 响应；null 按 404 */
    private fun serve(reply: (String, Int) -> MockResponse?) {
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val p = request.path!!
                if ("CHANGELOG.md" in p) { logHits += p; return log(p) ?: MockResponse().setResponseCode(404) }
                hits += p
                return reply(p, hits.count { it == p }) ?: MockResponse().setResponseCode(404)
            }
        }
    }

    /** 请求收到了，一个字节没回就断开：就是「unexpected end of stream on https://api.github.com/...」 */
    private fun cut() = MockResponse().setSocketPolicy(SocketPolicy.DISCONNECT_AFTER_REQUEST)
    private fun ok(body: Any) = MockResponse().setBody(body.toString())
    private fun hitsOf(prefix: String) = hits.count { it.startsWith(prefix) }

    private fun source(mirrors: List<String> = emptyList(), version: String = "0.8.6", changes: List<Change> = emptyList()) = UpdateSource(
        OkHttpClient(), UpdateSource.Local(version, OLD, 1_000L, changes), { names -> names.firstOrNull { it.endsWith(".msi") } },
        mirrors, "$root/api/", "$root/web/", gapMs = 1L,
    )
    private fun check(beta: Boolean, src: UpdateSource = source()) = runBlocking { src.check(if (beta) UpdChannel.BETA else UpdChannel.STABLE) }
    private fun canary(src: UpdateSource = source()) = runBlocking { src.check(UpdChannel.CANARY) }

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

    /** 三条线路都要带上本平台安装包的增量包，别的平台的不要 */
    @Test fun patchesComeWithThePackage() {
        val name = "a.msi.from-0123456789ab.patch"
        val more = JSONObject().put("name", name).put("size", 3).put("browser_download_url", "https://example.invalid/p").put("digest", "sha256:$SUM")
        serve { _, _ -> ok(release("v0.8.7").apply { getJSONArray("assets").put(more).put(JSONObject(more.toString()).put("name", "a.deb.from-0123456789ab.patch")) }) }
        fun one(i: Updater.Info) = i.asset!!.patches.single().let { listOf(it.name, it.url, it.size, it.sha256) }
        assertEquals(listOf(name, "https://example.invalid/p", 3L, SUM), one(check(false)))
        serve { p, _ ->
            when {
                p == "/web/releases/latest" -> MockResponse().setResponseCode(302).setHeader("Location", "$root/web/releases/tag/v0.8.7")
                p.endsWith("SHA256SUMS") -> ok("$SUM  a.msi\n$SUM  $name\n$SUM  a.deb.from-0123456789ab.patch\n")
                else -> cut()
            }
        }
        assertEquals(listOf(name, "$root/web/releases/download/v0.8.7/$name", 0L, SUM), one(check(false)))
        serve { p, _ -> if (p.endsWith("canary.json")) ok(list(build(3, 7_000L, files = arrayOf(name, "a.msi", "a.deb.from-0123456789ab.patch")))) else null }
        assertEquals(listOf("canary-20261226.3_$name", "$root/web/releases/download/canary/canary-20261226.3_$name", 9L, SUM), one(canary()))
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
        assertEquals(listOf("*修了 A & B"), lines(i.changes))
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

    // ---------- 更新摘要 ----------

    private fun lines(l: List<Change>?) = l?.map { it.kind.sign + it.text }

    @Test fun betaListsEveryVersionInBetween() {
        val text = "# 更新日志\n## [未发布]\n### 新增\n- 没发的\n## [0.9.0] - 2027\n### 新增\n- 九\n## [0.8.7]\n### 移除\n- 七\n### 修复\n- 修\n## [0.8.6]\n- 六\n"
        serve { p, _ -> if (p == "/api/releases/latest") ok(release("v0.9.0")) else null }
        log = { p -> if (p == "/api/contents/CHANGELOG.md?ref=v0.9.0") ok(text) else null }
        assertEquals(listOf("+九", "-七", "*修"), lines(check(false).changes), "落后两版，两版都列；没发布的不列")
        // 接口取不到更新日志，走 github.com
        log = { p -> if (p == "/web/raw/v0.9.0/CHANGELOG.md") ok(text) else MockResponse().setResponseCode(403) }
        assertEquals(3, check(false).changes.size)
        // 都取不到：用说明里写的，照样能更新
        log = { null }
        serve { p, _ -> if (p == "/api/releases/latest") ok(release("v0.9.0").put("body", "### 新增\n- 说明里的\n\n---\n\n- 校验")) else null }
        val i = check(false)
        assertTrue(i.found); assertNotNull(i.asset); assertEquals(listOf("+说明里的"), lines(i.changes))
        // 已是最新时不去取
        logHits.clear(); serve { _, _ -> ok(release("v0.8.6")) }; check(false); assertEquals(0, logHits.size)
    }

    @Test fun nightlyLeavesOutWhatThisBuildHas() {
        val had = ChangeLog.parse("### 新增\n- 旧的\n")
        val a = release("v0.8.6-nightly.20261225.2").put("body", "### 新增\n- 新的\n- **旧的**\n")
        val b = release("v0.8.6-nightly.20261225.1", sha = OLD, at = "2026-12-23T00:00:00Z").put("body", "### 新增\n- 旧的\n- 更早的\n")
        val z = release("v0.8.6-nightly.20261224.1", at = "2026-12-22T00:00:00Z").put("body", "### 新增\n- 更早的\n")
        serve { _, _ -> ok(JSONArray().put(a).put(b).put(z)) }
        val i = check(true, source(changes = had))
        assertEquals(listOf("+新的"), lines(i.changes)); assertEquals(0, logHits.size, "同一个版本号不用另外取更新日志")
        assertEquals("v0.8.6-nightly.20261224.1" to "v0.8.6-nightly.20261225.1", i.mine?.from to i.mine?.to)
        assertEquals(listOf("+旧的"), lines(i.mine?.list), "本机这一版只列比上一个 Nightly 多出来的")
        // 列表里没有上一个，比不出来，交给随包带的
        serve { _, _ -> ok(JSONArray().put(a).put(b)) }
        assertNull(check(true, source(changes = had)).mine)
    }

    @Test fun canaryReadsTheChangelogOfThatCommit() {
        val had = ChangeLog.parse("### 新增\n- 旧的\n")
        serve { p, _ -> if (p.endsWith("canary.json")) ok(list(build(3, 7_000L), build(2, 6_000L), build(1, 1_000L, sha = OLD))) else null }
        log = { p -> if (p == "/api/contents/CHANGELOG.md?ref=$NEW") ok("## [未发布]\n### 移除\n- 去的\n### 新增\n- 旧的\n- 新的\n## [0.8.6]\n- 六\n") else null }
        assertEquals(listOf("-去的", "+新的"), lines(canary(source(changes = had)).changes))
        // 更新日志没写新东西，或者取不到：列提交标题
        log = { ok("## [未发布]\n### 新增\n- 旧的\n") }
        assertEquals(listOf("~第 3 版", "~第 2 版"), lines(canary(source(changes = had)).changes))
        log = { null }
        val i = canary(source(changes = had))
        assertEquals(listOf("~第 3 版", "~第 2 版"), lines(i.changes))
        assertEquals(listOf("~第 1 版"), lines(i.mine?.list)); assertNull(i.mine?.from); assertEquals("v0.8.6-canary.20261226.1", i.mine?.to)
    }

    // ---------- Canary ----------

    private fun build(n: Int, time: Long, sha: String = NEW, check: String = "pass", version: String = "0.8.6", vararg files: String = arrayOf("x.msi", "a.deb")) = JSONObject()
        .put("id", "20261226.$n").put("tag", "v$version-canary.20261226.$n").put("version", version).put("commit", sha).put("time", time)
        .put("check", check).put("notes", "- 第 $n 版")
        .put("files", JSONArray(files.map { JSONObject().put("name", "canary-20261226.${n}_$it").put("size", 9).put("sha256", SUM) }))
    private fun list(vararg b: JSONObject) = JSONObject().put("format", 1).put("builds", JSONArray(b.toList()))

    /** 打包流程建的那个 Release：不是预发布、不是 Latest，里面塞满了各平台的安装包 */
    private fun canaryRelease() = JSONObject().put("tag_name", "canary").put("prerelease", false).put("draft", false).put("target_commitish", "main")
        .put("created_at", "2026-12-26T09:00:00Z").put("published_at", "2026-12-26T09:00:00Z").put("html_url", "https://github.com/acnekot/NEKOPLAY/releases/tag/canary")
        .put("body", "说明\n<!-- canary.json ${list(build(1, 5_000L)).toString().replace("<", "\\u003c").replace(">", "\\u003e")} -->")
        .put("assets", JSONArray().put(JSONObject().put("name", "canary-20261226.1_x.msi").put("size", 9).put("browser_download_url", "https://example.invalid/c.msi")))

    @Test fun canaryReadsItsOwnList() {
        serve { p, _ -> if (p == "/web/releases/download/canary/canary.json") ok(list(build(3, 7_000L, check = "running"), build(2, 6_000L), build(1, 900L))) else null }
        val i = canary()
        assertTrue(i.found); assertEquals("v0.8.6-canary.20261226.3", i.title); assertEquals(UpdCheck.RUNNING, i.check); assertEquals(NEW, i.commit)
        assertEquals("$root/web/releases/download/canary/canary-20261226.3_x.msi", i.url); assertEquals(SUM, i.asset?.sha256); assertEquals(9L, i.asset?.size)
        assertEquals("$root/web/releases/tag/canary", i.page)
        assertEquals("- 第 3 版\n- 第 2 版", i.notes, "比本机新的几版都列上，更旧的不列")
        assertEquals(1, hits.size)
    }

    @Test fun canaryKnowsWhatIsNewer() {
        fun found(b: JSONObject, version: String = "0.8.6"): Boolean {
            serve { p, _ -> if (p.endsWith("canary.json")) ok(list(b)) else null }
            return canary(source(version = version)).found
        }
        assertTrue(found(build(1, 1_001L)))
        assertFalse(found(build(1, 999L)), "提交比本机的旧")
        assertFalse(found(build(1, 5_000L, sha = OLD)), "就是本机这一版")
        assertTrue(found(build(1, 999L, version = "0.8.7")))
        assertFalse(found(build(1, 5_000L), version = "0.8.7"), "版本号更低，安卓装不回去")
    }

    @Test fun canaryFallsBackToOlderBuildApiAndMirror() {
        // 最新一版没有本平台的包
        serve { p, _ -> if (p.endsWith("canary.json")) ok(list(build(2, 6_000L, files = arrayOf("a.deb")), build(1, 5_000L))) else null }
        assertEquals("v0.8.6-canary.20261226.1", canary().title)
        serve { p, _ -> if (p.endsWith("canary.json")) ok(list(build(2, 6_000L, files = arrayOf("a.deb")))) else null }
        assertEquals(UpdateSource.MSG_NO_CANARY_HERE, assertFailsWith<SourceError> { canary() }.message)
        // github.com 不通，或者清单正在替换：从接口读说明里的那份
        for (bad in listOf(cut(), MockResponse().setResponseCode(404))) {
            serve { p, _ -> if (p == "/api/releases/tags/canary") ok(canaryRelease()) else bad }
            val i = canary()
            assertEquals("v0.8.6-canary.20261226.1", i.title); assertEquals("$root/web/releases/download/canary/canary-20261226.1_x.msi", i.url)
        }
        serve { _, _ -> null }
        assertEquals(UpdateSource.MSG_NO_CANARY, assertFailsWith<SourceError> { canary() }.message)
        // 镜像只提示，不给下载地址
        serve { p, _ -> if (p.startsWith("/mirror/")) ok(list(build(1, 5_000L))) else cut() }
        val m = canary(source(listOf("$root/mirror/")))
        assertTrue(m.found); assertNull(m.asset); assertNull(m.url); assertNull(m.check); assertEquals("$root/web/releases/tag/canary", m.page)
        for (s in listOf(UpdateSource.MSG_NO_RELEASE, UpdateSource.MSG_NO_NIGHTLY, UpdateSource.MSG_NO_CANARY, UpdateSource.MSG_NO_CANARY_HERE) + UpdCheck.entries.map { it.label }) {
            assertTrue(I18nDict.en.containsKey(s) && I18nDict.ja.containsKey(s), s)
        }
    }

    @Test fun canaryListIsNotTrusted() {
        val evil = build(9, 9_000L, files = arrayOf("a.msi")).apply { getJSONArray("files").getJSONObject(0).put("name", "../../evil/x.msi") }
        val noSum = build(8, 8_000L).apply { getJSONArray("files").getJSONObject(0).put("sha256", "x") }
        serve { p, _ -> if (p.endsWith("canary.json")) ok(list(evil, noSum, build(7, 7_000L, sha = "main"), build(1, 5_000L))) else null }
        assertEquals("v0.8.6-canary.20261226.1", canary().title)
    }

    /** 三个通道互不串：同一个仓库里三种包都有，各走各的，每条备用线路也一样 */
    @Test fun channelsNeverMix() {
        val all = JSONArray().put(canaryRelease()).put(release("v0.8.6-nightly.20261225.1")).put(release("v0.8.7"))
        fun site(p: String): MockResponse? = when {
            p.startsWith("/api/releases?") -> ok(all)
            p == "/api/releases/latest" -> ok(release("v0.8.7"))
            p == "/api/releases/tags/canary" -> ok(canaryRelease())
            p == "/web/releases/latest" -> MockResponse().setResponseCode(302).setHeader("Location", "$root/web/releases/tag/v0.8.7")
            p == "/web/releases.atom" -> ok(feed(entry("canary", NEW), entry("v0.8.6-nightly.20261225.1", NEW), entry("v0.8.7", null)))
            p == "/web/releases/download/canary/canary.json" -> ok(list(build(1, 5_000L)))
            p.endsWith("SHA256SUMS") -> ok("$SUM  a.msi")
            else -> null
        }
        fun titles() = listOf(check(false).title, check(true).title, canary().title)
        val want = listOf("v0.8.7", "v0.8.6-nightly.20261225.1", "v0.8.6-canary.20261226.1")
        serve { p, _ -> site(p) }; assertEquals(want, titles(), "都通")
        serve { p, _ -> if (p.startsWith("/api/")) MockResponse().setResponseCode(429) else site(p) }; assertEquals(want, titles(), "接口被限流")
        serve { p, _ -> if (p.startsWith("/web/")) MockResponse().setResponseCode(403) else site(p) }; assertEquals(want, titles(), "github.com 被拦")
    }

    /** 已经装出去的老版本挑 Nightly 的两种写法，都不能挑中 Canary，哪怕它排在最前、时间最新 */
    @Test fun oldAppsNeverSeeCanary() {
        val list = listOf(canaryRelease(), release("v0.8.6-nightly.20261225.1"), release("v0.8.6"))
        // 0.6.8 到 0.8.0：列表里第一个预发布
        assertEquals("v0.8.6-nightly.20261225.1", list.firstOrNull { it.optBoolean("prerelease") }?.optString("tag_name"))
        // 0.8.1 起：发布时间最新的预发布，没有本平台的包时放宽
        assertEquals("v0.8.6-nightly.20261225.1", Updater.newestPrerelease(list)?.optString("tag_name"))
        assertNull(Updater.nightlyFor(listOf(canaryRelease())) { it.firstOrNull() })
        // 发布订阅那条路：标签不像版本号的条目直接丢掉
        assertEquals(emptyList(), UpdateSource.parseFeed(feed(entry("canary", NEW))))
    }

    /** 从 Canary 切回 Nightly：发布得晚，但代码比本机旧，不能「更新」回去 */
    @Test fun switchingBackToBetaNeverGoesBackwards() {
        fun nightly(created: String) = release("v0.8.6-nightly.20261226.1", at = "2026-12-26T09:00:00Z").put("created_at", created)
        serve { p, _ -> if (p.startsWith("/api/releases?")) ok(JSONArray().put(nightly("1970-01-01T00:10:00Z"))) else null }
        assertFalse(check(true).found, "提交时间 600 秒，本机是 1000 秒")
        serve { p, _ -> if (p.startsWith("/api/releases?")) ok(JSONArray().put(nightly("1970-01-01T00:20:00Z"))) else null }
        assertTrue(check(true).found)
        // 走发布订阅时看说明里写的提交时间
        for ((at, want) in listOf("1970-01-01T00:10:00Z" to false, "1970-01-01T00:20:00Z" to true)) {
            val e = entry("v0.8.6-nightly.20261226.1", NEW).replace(" 标题&lt;/p", " 标题（提交于 $at）。&lt;/p")
            serve { p, _ -> if (p == "/web/releases.atom") ok(feed(e)) else if (p.endsWith("SHA256SUMS")) ok("$SUM  a.msi") else cut() }
            assertEquals(want, check(true).found, at)
        }
    }

    @Test fun channelIsRememberedAndOldAppsReadItAsBeta() {
        TestEnv.init()
        val prefs = Plat.prefs("update")
        val keep = Updater.channel
        try {
            for (on in UpdChannel.entries) { Updater.use(on); Updater.load(); assertEquals(on, Updater.channel) }
            assertTrue(prefs.getBoolean("nightly", false), "老版本只认这个开关")
            prefs.edit().putBoolean("nightly", false).apply(); Updater.load()
            assertEquals(UpdChannel.STABLE, Updater.channel, "在老版本里关掉了 Nightly")
        } finally { Updater.use(keep) }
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
