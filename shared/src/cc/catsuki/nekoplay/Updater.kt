package cc.catsuki.nekoplay

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject

/**
 * 检查更新：
 * - 正式版（默认）：GitHub Release 的最新正式版，版本号比本机新就提示，下载对应平台的安装包
 * - 测试版 nightly：GitHub Pre-release 预发布包，直接下载对应平台的安装包（不再经由 Actions / nightly.link）
 * 安卓和桌面在应用里直接下载、核对大小和 SHA-256 后调起安装（见 [UpdateDownload]），iOS 仍然打开网页。
 */
object Updater {
    private const val REPO = "acnekot/NEKOPLAY"

    /** 本平台的安装包：size 是 GitHub 记录的字节数（0 = 未知），sha256 来自资产的 digest（老的发布没有就是 null） */
    class Asset(val name: String, val url: String, val size: Long, val sha256: String?)

    /** found：有更新；url：下载地址；page：网页（看说明 / 手动下载）；asset：应用内下载用的安装包信息 */
    class Info(val found: Boolean, val title: String, val notes: String, val url: String?, val page: String, val asset: Asset? = null)

    private val prefs by lazy { Plat.prefs("update") }
    var nightly by mutableStateOf(false); private set
    var autoOn by mutableStateOf(true); private set
    var skipped by mutableStateOf(""); private set
    var checking by mutableStateOf(false); private set
    var latest by mutableStateOf<Info?>(null); private set
    var dialog by mutableStateOf<Info?>(null)
    var error by mutableStateOf<String?>(null); private set
    /** 上次检查成功的时间（毫秒，0 = 没检查过），更新页显示「上次检查 · 几分钟前」 */
    var lastAt by mutableStateOf(0L); private set

    fun load() {
        nightly = prefs.getBoolean("nightly", false)
        autoOn = prefs.getBoolean("auto", true)
        skipped = prefs.getString("skip", "") ?: ""
        lastAt = prefs.getLong("last", 0L)
        UpdateMirror.load()
    }
    fun setAuto(v: Boolean) { autoOn = v; prefs.edit().putBoolean("auto", v).apply() }
    fun skip(title: String) { skipped = title; dialog = null; prefs.edit().putString("skip", title).apply() }
    fun useNightly(v: Boolean) { nightly = v; latest = null; error = null; prefs.edit().putBoolean("nightly", v).apply() }

    /** 测试 / 截图用：直接摆出某个检查结果，不联网 */
    internal fun preview(info: Info?, err: String? = null, busy: Boolean = false, beta: Boolean = nightly, at: Long = lastAt) {
        latest = info; error = err; checking = busy; nightly = beta; lastAt = at
    }

    /** 本机这一版的说明：正式版只显示版本号，测试版带上提交号 */
    val current: String get() = APP_VERSION + (BuildMeta.COMMIT.takeIf { it.length >= 7 }?.let { " · " + it.take(7) } ?: "")

    private suspend fun api(path: String): String = withContext(Dispatchers.IO) {
        SourceApi.http.newCall(Request.Builder().url("https://api.github.com/repos/$REPO/$path").header("Accept", "application/vnd.github+json").build()).execute().use { r ->
            if (r.code == 404) throw SourceError("还没有发布过正式版", ErrCode.NOT_FOUND)
            if (r.code == 403) throw SourceError("GitHub 接口请求太频繁，过一会儿再试", ErrCode.LIMIT)
            if (!r.isSuccessful) throw SourceError("GitHub 返回 HTTP ${r.code}", ErrCode.NETWORK)
            r.body?.string() ?: ""
        }
    }

    /** 本平台该下哪个文件：按文件名挑 */
    private fun pick(names: List<String>): String? {
        val n = names.map { it.lowercase() }
        val i = when (Plat.impl.name) {
            "android" -> return pickAndroid(names, Plat.impl.cpuAbis())
            "ios" -> n.indexOfFirst { it.endsWith(".ipa") }
            else -> return pickDesktop(names, System.getProperty("os.name").orEmpty(), System.getProperty("os.arch").orEmpty())
        }
        return i.takeIf { it >= 0 }?.let { names[it] }
    }

    /** 安卓按本机首选 ABI 挑 apk：64 位挑 arm64，只支持 32 位的旧手机挑 armv7；不知道 ABI 时照旧先挑 arm64 */
    internal fun pickAndroid(names: List<String>, abis: List<String>): String? {
        val n = names.map { it.lowercase() }
        val apk = { tag: List<String> -> n.indexOfFirst { s -> s.endsWith(".apk") && tag.any { it in s } }.takeIf { it >= 0 } }
        val arm64 = listOf("arm64", "aarch64"); val armv7 = listOf("armv7", "armeabi")
        val first = abis.firstOrNull()?.lowercase().orEmpty()
        val i = when {
            "arm64" in first -> apk(arm64) ?: apk(armv7)
            "armeabi" in first -> apk(armv7)
            else -> apk(arm64)
        } ?: n.indexOfFirst { it.endsWith(".apk") }.takeIf { it >= 0 }
        return i?.let { names[it] }
    }

    /** 桌面端按系统挑包；macOS 再按本机架构挑 Intel（x64）或 Apple 芯片（arm64）的 dmg */
    internal fun pickDesktop(names: List<String>, osName: String, arch: String): String? {
        val n = names.map { it.lowercase() }
        val os = osName.lowercase()
        val i = when {
            "win" in os -> n.indexOfFirst { it.endsWith(".msi") }.takeIf { it >= 0 } ?: n.indexOfFirst { it.endsWith(".exe") }
            "mac" in os -> {
                val intelTag = { s: String -> "-x64" in s || "x86_64" in s || "intel" in s }
                val armTag = { s: String -> "-arm64" in s || "aarch64" in s }
                if (arch.lowercase() in listOf("x86_64", "amd64", "x64")) n.indexOfFirst { it.endsWith(".dmg") && intelTag(it) }
                // 以前的版本只有一个不带架构的 dmg，那是 Apple 芯片版
                else n.indexOfFirst { it.endsWith(".dmg") && armTag(it) }.takeIf { it >= 0 }
                    ?: n.indexOfFirst { it.endsWith(".dmg") && !intelTag(it) }
            }
            else -> n.indexOfFirst { it.endsWith(".deb") }
        }
        return i.takeIf { it >= 0 }?.let { names[it] }
    }

    private fun pickAsset(o: JSONObject): String? = assetOf(o)?.url

    /** 本平台的安装包（名字、下载地址、大小、SHA-256） */
    private fun assetOf(o: JSONObject): Asset? {
        val assets = o.optJSONArray("assets") ?: JSONArray()
        val names = (0 until assets.length()).map { assets.getJSONObject(it).optString("name") }
        val n = pick(names) ?: return null
        return toAsset((0 until assets.length()).map { assets.getJSONObject(it) }.first { it.optString("name") == n })
    }

    /** GitHub 资产 → Asset；digest 形如 "sha256:<64 位十六进制>"，别的格式当没有 */
    internal fun toAsset(a: JSONObject): Asset? {
        val url = a.optString("browser_download_url").takeIf { it.isNotEmpty() } ?: return null
        val sha = a.optString("digest").lowercase().takeIf { it.startsWith("sha256:") }?.removePrefix("sha256:")
            ?.takeIf { it.length == 64 && it.all { c -> c in '0'..'9' || c in 'a'..'f' } }
        return Asset(a.optString("name"), url, a.optLong("size", 0L).coerceAtLeast(0L), sha)
    }

    suspend fun check(): Info {
        checking = true; error = null
        try {
            val info = if (nightly) checkNightly() else checkRelease()
            lastAt = System.currentTimeMillis()
            latest = info; prefs.edit().putLong("last", lastAt).apply()
            return info
        } catch (e: Exception) { error = e.message; throw e } finally { checking = false }
    }

    private suspend fun checkRelease(): Info {
        val o = JSONObject(api("releases/latest"))
        val tag = o.optString("tag_name").removePrefix("v")
        val asset = assetOf(o)
        return Info(PluginSubs.newer(tag, APP_VERSION), "v$tag", o.optString("body").take(1500), asset?.url, o.optString("html_url"), asset)
    }

    private suspend fun checkNightly(): Info {
        val arr = JSONArray(api("releases?per_page=100"))
        val list = (0 until arr.length()).map { arr.getJSONObject(it) }
        val o = nightlyFor(list) ?: throw SourceError("还没有发布过预发布版", ErrCode.NOT_FOUND)
        val tag = o.optString("tag_name").removePrefix("v")
        val baseVer = tag.substringBefore('-')
        val pubTime = epoch(o.optString("published_at").ifEmpty { o.optString("created_at") })
        val sha = o.optString("target_commitish")
        val sameCommit = sha.length >= 7 && BuildMeta.COMMIT.length >= 7 && sha.startsWith(BuildMeta.COMMIT.take(7))
        val found = when {
            sameCommit -> false
            PluginSubs.newer(baseVer, APP_VERSION) -> true
            baseVer == APP_VERSION -> BuildMeta.COMMIT_TIME == 0L || (pubTime > 0L && pubTime > BuildMeta.COMMIT_TIME + 120)
            else -> false
        }
        val asset = assetOf(o)
        return Info(found, "v$tag", o.optString("body").take(1500), asset?.url, o.optString("html_url"), asset)
    }

    /**
     * 本平台该升到的预发布版：取带本平台安装包的最新一个。自动 nightly 不打 iOS、某个平台打包失败时，
     * 最新那个里没有本平台的包，这时退回上一个有包的；一个都没有才用最新的（只能去网页看）。
     */
    internal fun nightlyFor(list: List<JSONObject>): JSONObject? = newestPrerelease(list.filter { pickAsset(it) != null }) ?: newestPrerelease(list)

    /**
     * 最新的预发布版。GitHub 的 releases 列表不按发布时间排：同一天的 nightly 里 .13 会排在 .9 后面，
     * 取第一个就永远停在 .9。这里按发布时间取最新，时间一样再按标签里的数字比。
     */
    internal fun newestPrerelease(list: List<JSONObject>): JSONObject? = list
        .filter { it.optBoolean("prerelease") && !it.optBoolean("draft") }
        .maxWithOrNull(
            compareBy<JSONObject> { epoch(it.optString("published_at").ifEmpty { it.optString("created_at") }) }
                .then { a, b ->
                    val x = a.optString("tag_name").removePrefix("v"); val y = b.optString("tag_name").removePrefix("v")
                    when { PluginSubs.newer(x, y) -> 1; PluginSubs.newer(y, x) -> -1; else -> 0 }
                },
        )

    /** "2026-11-20T17:44:00Z" / "+08:00" → 秒（不依赖 java.time，iOS 也能用） */
    internal fun epoch(iso: String): Long {
        val m = Regex("""(\d{4})-(\d\d)-(\d\d)T(\d\d):(\d\d):(\d\d)(?:\.\d+)?(Z|[+-]\d\d:\d\d)?""").find(iso) ?: return 0
        val g = m.groupValues
        var y = g[1].toLong(); val mo = g[2].toLong(); val d = g[3].toLong()
        if (mo <= 2) y -= 1
        val era = y / 400; val yoe = y - era * 400
        val doy = (153 * (if (mo > 2) mo - 3 else mo + 9) + 2) / 5 + d - 1
        val days = era * 146097 + yoe * 365 + yoe / 4 - yoe / 100 + doy - 719468
        var sec = days * 86400 + g[4].toLong() * 3600 + g[5].toLong() * 60 + g[6].toLong()
        g[7].takeIf { it.length == 6 }?.let { z -> val off = z.substring(1, 3).toLong() * 3600 + z.substring(4).toLong() * 60; sec -= if (z[0] == '+') off else -off }
        return sec
    }

    /** 启动时自动检查：默认开启，10 分钟内不重复请求，已跳过的版本不再弹窗，出错不打扰 */
    suspend fun autoCheck(): Info? {
        load()
        if (!autoOn) return null
        if (System.currentTimeMillis() - prefs.getLong("last", 0) < 10 * 60_000L) return null
        val info = runCatching { check() }.getOrNull()?.takeIf { it.found && it.title != skipped } ?: return null
        dialog = info
        return info
    }
}
