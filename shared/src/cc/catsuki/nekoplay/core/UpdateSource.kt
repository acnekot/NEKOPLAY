package cc.catsuki.nekoplay

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.io.IOException
import java.util.concurrent.TimeUnit

/**
 * 查最新版本的线路，前一条不通才换下一条：
 * 1. api.github.com：版本、说明、大小和 SHA-256 都有
 * 2. github.com：Beta 看 releases/latest 跳到哪个标签，Nightly 看发布订阅（releases.atom）；
 *    SHA-256 取自这一版自己发布的 SHA256SUMS，同样直连 GitHub。接口被限流（按 IP 计数，共用代理时常见）时也走得通
 * 3. 第三方镜像：只用来知道「有新版本」。说明、下载地址、校验值一概不用，页面地址自己拼，引导去 GitHub 看；
 *    镜像说没有新版本也不算数（可能是旧缓存）
 * Canary 另走一套：github.com 上的 canary.json → 接口（Release 说明里有同样一份）→ 镜像（同样只用来知道有新版本），见 [CanaryFeed]。
 * 断流、超时、5xx、返回内容不完整会隔一会儿重试；404、限流这类重试没用的直接换线路。
 */
internal class UpdateSource(
    http: OkHttpClient,
    private val local: Local,
    private val pick: (List<String>) -> String?,
    private val mirrors: List<String> = emptyList(),
    private val api: String = "https://api.github.com/repos/$REPO/",
    private val web: String = "https://github.com/$REPO/",
    private val gapMs: Long = 1000L,
) {
    /** 本机这一版；changes 是随包带的更新日志，用来从新版本的说明里去掉本机已经有的 */
    class Local(val version: String, val commit: String, val commitTime: Long, val changes: List<Change> = emptyList())

    /** 发布订阅里的一条：sha 是说明最后「构建自」的提交（打包流程写的），认不出就是 null；built 是说明里写的提交时间，0 = 没写 */
    class Entry(val tag: String, val time: Long, val sha: String?, val notes: String, val built: Long = 0L)

    private class Miss(msg: String, code: String, val again: Boolean) : SourceError(msg, code)

    // 有备用线路可换，单次等待比平时短一点
    private val client = http.newBuilder().connectTimeout(8, TimeUnit.SECONDS).readTimeout(12, TimeUnit.SECONDS)
        .callTimeout(40, TimeUnit.SECONDS).build()
    private val noRedirect = client.newBuilder().followRedirects(false).followSslRedirects(false).build()

    private val quick = client.newBuilder().callTimeout(6, TimeUnit.SECONDS).build()

    suspend fun check(on: UpdChannel): Updater.Info = withContext(Dispatchers.IO) {
        if (on == UpdChannel.CANARY) return@withContext canary()
        val beta = on == UpdChannel.BETA
        try {
            withChanges(viaApi(api, beta, TRIES))
        } catch (first: Miss) {
            if (first.code == ErrCode.NOT_FOUND) throw first
            orNull { withChanges(if (beta) feedNightly() else pageRelease()) } ?: viaMirror(beta) ?: throw first
        }
    }

    // ---------- 请求和重试 ----------

    private suspend fun <T> get(url: String, tries: Int = TRIES, c: OkHttpClient = client, accept: String = "application/vnd.github+json", read: (Response) -> T): T {
        val t0 = System.currentTimeMillis()
        val req = Request.Builder().url(url).header("User-Agent", "NEKOPLAY/${local.version}")
            .apply { if (api in url) header("Accept", accept) }.build()
        var n = 1
        while (true) {
            val miss = try {
                return c.newCall(req).execute().use { r -> failOf(r)?.let { throw it }; read(r) }
            } catch (e: Miss) {
                e
            } catch (e: IOException) {
                Debug.swallowed("检查更新 $url", e)
                Miss(MSG_NET, ErrCode.NETWORK, true)
            } catch (e: JSONException) {
                // 登录网关、代理的提示页会回 200 的网页
                Debug.swallowed("检查更新 $url", e)
                Miss(MSG_NET, ErrCode.NETWORK, true)
            }
            if (!miss.again || n >= tries || System.currentTimeMillis() - t0 > RETRY_WITHIN_MS) throw miss
            delay(gapMs * n)
            n++
        }
    }

    private fun failOf(r: Response): Miss? = when {
        r.code in 200..399 -> null
        r.code == 404 -> Miss(MSG_NO_RELEASE, ErrCode.NOT_FOUND, false)
        r.code == 429 || (r.code == 403 && limited(r)) -> Miss(MSG_LIMIT, ErrCode.LIMIT, false)
        r.code == 408 || r.code >= 500 -> Miss(MSG_SERVER, ErrCode.NETWORK, true)
        else -> Miss(MSG_NET, ErrCode.NETWORK, false)
    }

    /** 403 也可能是代理或防火墙拦的，GitHub 限流会在头或正文里写明 */
    private fun limited(r: Response) = r.header("x-ratelimit-remaining") == "0" || r.header("Retry-After") != null ||
        r.body?.string().orEmpty().contains("rate limit", ignoreCase = true)

    private suspend fun <T> orNull(block: suspend () -> T): T? = try { block() } catch (_: Miss) { null }

    // ---------- 更新摘要 ----------

    /**
     * 新版本里本机还没有的改动。Nightly 的说明就是整节「未发布」，同一个版本号时减掉本机随包带的就够；
     * 跨了版本号、或者是 Canary（清单里只有提交标题），去取那一版的 CHANGELOG.md。取不到就用说明里写的，不耽误更新
     */
    private suspend fun withChanges(i: Updater.Info): Updater.Info {
        if (!i.found) return i
        val base = bare(i.title).substringBefore('-')
        val pre = '-' in i.title
        val canary = i.check != null
        val all = if (pre && !canary && base == local.version && i.notes.isNotBlank()) i.changes
        else changelog(if (canary) i.commit.orEmpty() else i.title)?.let { ChangeLog.between(it, local.version, base, pre) }
        val left = ChangeLog.minus(all ?: i.changes, local.changes)
        // Canary 只改了用户看不见的东西时，至少列出提交标题
        return i.with(changes = if (canary) left.ifEmpty { i.changes } else left)
    }

    private suspend fun changelog(ref: String): String? {
        val ok = { r: Response -> text(r).takeIf { "## [" in it } ?: throw JSONException("not a changelog") }
        return orNull { get(api + "contents/CHANGELOG.md?ref=$ref", 1, quick, "application/vnd.github.raw+json", ok) }
            ?: orNull { get(web + "raw/$ref/CHANGELOG.md", 1, quick, read = ok) }
    }

    /** 本机这一版在 [all]（新的在前）里时，它比上一版多了什么；[full]：每一版的说明是从上个版本号攒到现在的，要减掉上一版的 */
    private fun mineIn(all: List<Entry>, full: Boolean): ChangeSet? {
        val n = all.indexOfFirst { local.commit.length >= 7 && it.sha?.startsWith(local.commit) == true }.takeIf { it >= 0 } ?: return null
        val prev = all.getOrNull(n + 1)?.takeIf { bare(it.tag).substringBefore('-') == local.version }
        val now = ChangeLog.parse(all[n].notes)
        val list = if (full) ChangeLog.minus(now, ChangeLog.parse((prev ?: return null).notes)) else now
        return if (list.isEmpty()) null else ChangeSet(prev?.let { "v" + bare(it.tag) }, "v" + bare(all[n].tag), list)
    }

    // ---------- 1. 接口 ----------

    private suspend fun viaApi(base: String, beta: Boolean, tries: Int): Updater.Info {
        val list = if (beta) nightlies(base, tries) else emptyList()
        val o = if (beta) nightlyOf(list) else get(base + "releases/latest", tries) { JSONObject(text(it)) }
        val tag = o.optString("tag_name")
        if (!TAG.matches(tag)) throw Miss(MSG_NET, ErrCode.NETWORK, false)
        val time = Updater.epoch(o.optString("published_at").ifEmpty { o.optString("created_at") })
        // Release 的 created_at 是标签所指提交的时间
        val found = if (beta) newNightly(tag, time, o.optString("target_commitish"), Updater.epoch(o.optString("created_at"))) else PluginSubs.newer(bare(tag), local.version)
        val asset = Updater.assetOf(o, pick)
        // 手动建的发布这里可能是分支名，认不出就不带
        val commit = o.optString("target_commitish").takeIf { VersionPrint.key(it) != null }
        val past = list.filter { it.optBoolean("prerelease") && !it.optBoolean("draft") }
            .map { Entry(it.optString("tag_name"), Updater.epoch(it.optString("published_at")), it.optString("target_commitish"), it.optString("body")) }
            .sortedByDescending { it.time }
        return Updater.Info(found, "v" + bare(tag), o.optString("body").take(NOTES_MAX), asset?.url, o.optString("html_url"), asset, commit, mine = mineIn(past, true))
    }

    /** 先只要最近一页（100 条有 4 MB 多，慢网下最容易断）；里面没有本平台的包时才往前翻 */
    private suspend fun nightlies(base: String, tries: Int): List<JSONObject> {
        val list = page(base, PAGE, tries)
        val enough = list.size < PAGE || list.any { it.optBoolean("prerelease") && Updater.assetOf(it, pick) != null }
        return if (enough) list else page(base, PAGE_MAX, tries)
    }

    private fun nightlyOf(list: List<JSONObject>) = Updater.nightlyFor(list, pick) ?: throw Miss(MSG_NO_NIGHTLY, ErrCode.NOT_FOUND, false)

    private suspend fun page(base: String, size: Int, tries: Int): List<JSONObject> = get(base + "releases?per_page=$size", tries) { r ->
        JSONArray(text(r)).let { a -> (0 until a.length()).map { a.getJSONObject(it) } }
    }

    private fun text(r: Response) = r.body?.string().orEmpty()

    /**
     * 这个 Nightly 比本机新吗：同一个提交打的不算；版本号一样时比提交时间（built），没有才拿发布时间凑合。
     * nightly 等测试过了才发，发布时间会晚很多；只看发布时间的话，从 Canary 切回来会被「更新」到更旧的代码。
     */
    private fun newNightly(tag: String, time: Long, sha: String, built: Long): Boolean {
        val base = bare(tag).substringBefore('-')
        return when {
            sha.length >= 7 && local.commit.length >= 7 && sha.startsWith(local.commit.take(7)) -> false
            PluginSubs.newer(base, local.version) -> true
            base == local.version -> local.commitTime == 0L || if (built > 0L) built > local.commitTime else time > local.commitTime + 120
            else -> false
        }
    }

    // ---------- 2. github.com ----------

    private suspend fun pageRelease(): Updater.Info {
        val tag = get(web + "releases/latest", c = noRedirect) { it.header("Location").orEmpty().substringAfter("/releases/tag/", "") }
        if (!TAG.matches(tag)) throw Miss(MSG_NET, ErrCode.NETWORK, false)
        val found = PluginSubs.newer(bare(tag), local.version)
        return webInfo(found, tag, "", if (found) sums(tag)?.let { assetIn(tag, it) } else null)
    }

    private suspend fun feedNightly(): Updater.Info {
        val list = get(web + "releases.atom") { r -> parseFeed(text(r)).ifEmpty { throw JSONException("not a release feed") } }
            .filter { '-' in it.tag }
            .sortedWith { a, b -> if (PluginSubs.newer(bare(a.tag), bare(b.tag))) -1 else if (PluginSubs.newer(bare(b.tag), bare(a.tag))) 1 else 0 }
        for (e in list) {
            // 版本号一样又认不出是哪个提交打的，没法判断新旧，不乱报
            if (e.sha == null && bare(e.tag).substringBefore('-') == local.version) break
            if (!newNightly(e.tag, e.time, e.sha.orEmpty(), e.built)) return webInfo(false, e.tag, e.notes, null, e.sha).with(mine = mineIn(list, true))
            val sums = sums(e.tag) ?: return webInfo(true, e.tag, e.notes, null, e.sha)
            // 这一版没有本平台的包（nightly 不打 iOS、某个平台打包失败）：看前一版
            val asset = assetIn(e.tag, sums) ?: continue
            return webInfo(true, e.tag, e.notes, asset, e.sha)
        }
        throw Miss(MSG_NET, ErrCode.NETWORK, false)
    }

    private fun webInfo(found: Boolean, tag: String, notes: String, asset: Updater.Asset?, commit: String? = null) =
        Updater.Info(found, "v" + bare(tag), notes, asset?.url, web + "releases/tag/$tag", asset, commit)

    /** 这一版的 SHA256SUMS（文件名 → 校验值）。没有这个文件返回空表；拿不到返回 null，这时不在应用里装，去网页下 */
    private suspend fun sums(tag: String): Map<String, String>? = try {
        get(web + "releases/download/$tag/SHA256SUMS") { r -> parseSums(text(r)).ifEmpty { throw JSONException("not a checksum list") } }
    } catch (e: Miss) { if (e.code == ErrCode.NOT_FOUND) emptyMap() else null }

    /** 大小记 0（未知）：下载时按响应头显示进度，装之前靠 SHA-256 核对 */
    private fun assetIn(tag: String, sums: Map<String, String>): Updater.Asset? = pick(sums.keys.toList())?.let { n ->
        val file = { name: String, patches: List<Updater.Asset> -> Updater.Asset(name, web + "releases/download/$tag/$name", 0L, sums[name], patches) }
        file(n, sums.keys.filter { UpdateDelta.fits(n, it) }.map { file(it, emptyList()) })
    }

    // ---------- Canary ----------

    private suspend fun canary(): Updater.Info {
        val file = web + "releases/download/${CanaryFeed.TAG}/${CanaryFeed.FILE}"
        val builds = try {
            get(file) { CanaryFeed.parse(text(it)) }
        } catch (first: Miss) {
            // 清单正在替换时会有一瞬间 404，说明里的那份还在
            try {
                get(api + "releases/tags/${CanaryFeed.TAG}") { CanaryFeed.fromBody(JSONObject(text(it)).optString("body")) }
            } catch (e: Miss) {
                if (e.code == ErrCode.NOT_FOUND) throw Miss(MSG_NO_CANARY, ErrCode.NOT_FOUND, false)
                return canaryMirror(file) ?: throw first
            }
        }
        val past = builds.map { Entry(it.tag, it.time, it.commit, it.notes) }
        return withChanges(canaryInfo(builds)).with(mine = mineIn(past, false))
    }

    /** 带本平台安装包的最新一版；说明把比本机新的几版都列上 */
    private fun canaryInfo(builds: List<CanaryFeed.Build>): Updater.Info {
        val b = builds.firstOrNull { pick(it.files.map { f -> f.name }) != null } ?: throw Miss(MSG_NO_CANARY_HERE, ErrCode.NOT_FOUND, false)
        val file = b.files.first { it.name == pick(b.files.map { f -> f.name }) }
        val toAsset = { f: CanaryFeed.PkgFile, patches: List<Updater.Asset> ->
            Updater.Asset(f.name, web + "releases/download/${CanaryFeed.TAG}/${f.name}", f.size, f.sha256, patches)
        }
        val asset = toAsset(file, b.files.filter { UpdateDelta.fits(file.name, it.name) }.map { toAsset(it, emptyList()) })
        val notes = builds.filter { it.time <= b.time && newCanary(it) }.ifEmpty { listOf(b) }.joinToString("\n") { it.notes }
        return Updater.Info(newCanary(b), b.tag, notes.take(NOTES_MAX), asset.url, canaryPage, asset, b.commit, b.check)
    }

    /** 每一版都写着提交时间，直接比；版本号更低的不算，安卓装不回去 */
    private fun newCanary(b: CanaryFeed.Build): Boolean = when {
        PluginSubs.newer(b.version, local.version) -> true
        b.version != local.version || b.commit == local.commit -> false
        else -> b.time > local.commitTime
    }

    private val canaryPage get() = web + "releases/tag/${CanaryFeed.TAG}"

    private suspend fun canaryMirror(file: String): Updater.Info? {
        for (m in mirrors) {
            val i = orNull { canaryInfo(get(m + file, 1) { CanaryFeed.parse(text(it)) }) } ?: continue
            return if (i.found) Updater.Info(true, i.title, "", null, canaryPage) else null
        }
        return null
    }

    // ---------- 3. 镜像 ----------

    private suspend fun viaMirror(beta: Boolean): Updater.Info? {
        for (m in mirrors) {
            val i = orNull { viaApi(m + api, beta, 1) } ?: continue
            return if (i.found) webInfo(true, i.title, "", null) else null
        }
        return null
    }

    companion object {
        const val REPO = "acnekot/NEKOPLAY"
        const val MSG_NET = "连不上 GitHub，检查网络或代理后再试"
        const val MSG_LIMIT = "GitHub 接口请求太频繁，过一会儿再试"
        const val MSG_SERVER = "GitHub 暂时出错，过一会儿再试"
        const val MSG_NO_RELEASE = "还没有发布过 Beta 版"
        const val MSG_NO_NIGHTLY = "还没有发布过 Nightly 版"
        const val MSG_NO_CANARY = "还没有发布过 Canary 版"
        const val MSG_NO_CANARY_HERE = "Canary 还没有这个平台的安装包"
        private const val TRIES = 3
        /** 一条线路已经耗了这么久就不再重试，换下一条 */
        private const val RETRY_WITHIN_MS = 15_000L
        private const val PAGE = 30
        private const val PAGE_MAX = 100
        /** 说明整份留着比对用，页面上只显示几条 */
        private const val NOTES_MAX = 60_000
        private val TAG = Regex("""v?\d+(\.\d+){1,3}(-[\w.]+)?""")

        private fun bare(tag: String) = tag.removePrefix("v")

        private val entryRe = Regex("""<entry>([\s\S]*?)</entry>""")
        private val tagRe = Regex("""/releases/tag/([^"<\s]+)"""")
        private val timeRe = Regex("""<updated>([^<]+)</updated>""")
        private val contentRe = Regex("""<content[^>]*>([\s\S]*?)</content>""")
        private val builtAtRe = Regex("""构建自[^\n]*（提交于 (\d{4}-\d\d-\d\dT[\d:]+Z)）""")
        private val builtRe = Regex("""构建自[^\n]*?/commit/([0-9a-f]{40})""")

        fun parseFeed(xml: String): List<Entry> = entryRe.findAll(xml).mapNotNull { m ->
            val s = m.groupValues[1]
            val tag = tagRe.find(s)?.groupValues?.get(1)?.takeIf { TAG.matches(it) } ?: return@mapNotNull null
            val html = unescape(contentRe.find(s)?.groupValues?.get(1).orEmpty())
            Entry(
                tag, Updater.epoch(timeRe.find(s)?.groupValues?.get(1).orEmpty()), builtRe.find(html)?.groupValues?.get(1), notesOf(html),
                Updater.epoch(builtAtRe.find(html)?.groupValues?.get(1).orEmpty()),
            )
        }.toList()

        /** 订阅里的说明是 HTML，换回更新页认得的「## 标题」「- 列表」 */
        private fun notesOf(html: String): String = unescape(
            html.replace(Regex("<h[1-6][^>]*>"), "\n## ").replace(Regex("<li[^>]*>"), "\n- ")
                .replace(Regex("<br[^>]*>|</(p|li|h[1-6])>"), "\n").replace(Regex("<[^>]+>"), ""),
        ).lines().map { it.trim() }.filter { it.isNotEmpty() && it != "-" }.joinToString("\n").take(NOTES_MAX)

        private fun unescape(s: String) =
            s.replace("&lt;", "<").replace("&gt;", ">").replace("&quot;", "\"").replace("&#39;", "'").replace("&amp;", "&")

        private val sumRe = Regex("""^([0-9a-fA-F]{64}) [ *]([\w.+-]+)$""")

        fun parseSums(text: String): Map<String, String> = text.lineSequence().mapNotNull { sumRe.find(it.trim()) }
            .associate { it.groupValues[2] to it.groupValues[1].lowercase() }
    }
}
