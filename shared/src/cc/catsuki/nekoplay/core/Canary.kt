package cc.catsuki.nekoplay

import org.json.JSONException
import org.json.JSONObject

/** 更新源。显示的名字各语言一样，要改名只改 label；常量名会存进设置（[Updater.load]），不能跟着改，所以 Beta 频道仍叫 STABLE、Nightly 仍叫 BETA */
enum class UpdChannel(val label: String) {
    /** 带版本号标签的发布：GitHub Release 的 Latest，默认 */
    STABLE("Beta"),
    /** GitHub 预发布，每晚测试通过才发 */
    BETA("Nightly"),
    /** 先发后测：代码一合进主线就打包，测试结果随后补上，见 [CanaryFeed] */
    CANARY("Canary");

    /** 小标上的大写 */
    val badge: String get() = label.uppercase()
}

/** Canary 的测试跑成什么样 */
enum class UpdCheck(val label: String) { PASS("测试通过"), FAIL("测试没通过"), RUNNING("正在测试"), NONE("还没测试") }

/**
 * Canary 的清单 canary.json：打包流程（.github/scripts/canary.py）写在固定的 Release「canary」里，说明末尾的注释里有同样一份。
 * 这个 Release 不是预发布、不是 Latest、标签也不像版本号，所以别的更新源和老版本的应用都看不到它。
 */
internal object CanaryFeed {
    const val TAG = "canary"
    const val FILE = "canary.json"

    class PkgFile(val name: String, val size: Long, val sha256: String)

    /** time：提交时间（秒）；notes：和上一个 Canary 比多了哪些提交 */
    class Build(
        val tag: String, val version: String, val commit: String, val time: Long, val check: UpdCheck, val notes: String, val files: List<PkgFile>,
    )

    private val tagRe = Regex("""v\d+(\.\d+){1,3}-[\w.]+""")
    private val nameRe = Regex("""[\w.+-]+""")
    private val shaRe = Regex("""[0-9a-f]{64}""")
    private val embedRe = Regex("""<!-- canary\.json (\{.*?\}) -->""")

    /** 新的在前；不像样的条目丢掉，一条都没有当成内容不完整 */
    fun parse(text: String): List<Build> {
        val a = JSONObject(text).optJSONArray("builds") ?: throw JSONException("not a canary list")
        return (0 until a.length()).mapNotNull { i -> build(a.getJSONObject(i)) }.sortedByDescending { it.time }
            .ifEmpty { throw JSONException("empty canary list") }
    }

    /** 从 Release 说明里取 */
    fun fromBody(body: String): List<Build> = parse(embedRe.find(body)?.groupValues?.get(1) ?: throw JSONException("no canary list in body"))

    private fun build(o: JSONObject): Build? {
        val tag = o.optString("tag"); val commit = o.optString("commit"); val time = o.optLong("time", 0L)
        if (!tagRe.matches(tag) || VersionPrint.key(commit) == null || time <= 0L) return null
        val fs = o.optJSONArray("files") ?: return null
        val files = (0 until fs.length()).map { fs.getJSONObject(it) }
            .map { PkgFile(it.optString("name"), it.optLong("size", 0L).coerceAtLeast(0L), it.optString("sha256").lowercase()) }
            .filter { nameRe.matches(it.name) && shaRe.matches(it.sha256) }
        val check = UpdCheck.entries.firstOrNull { it.name.equals(o.optString("check"), ignoreCase = true) } ?: UpdCheck.NONE
        return Build(tag, tag.removePrefix("v").substringBefore('-'), commit, time, check, o.optString("notes"), files)
    }
}
