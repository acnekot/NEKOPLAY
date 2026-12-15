package cc.catsuki.nekoplay

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.flow.MutableStateFlow

/** 调试模式：记下最近的接口请求，出错时把真实返回（状态码、类型、内容开头）显示出来 */
object Debug {
    data class Req(val at: Long, val path: String, val code: Int, val ms: Long, val type: String, val body: String)
    var on by mutableStateOf(false)
    val reqs = MutableStateFlow<List<Req>>(emptyList())
    /** 开发者选项已解锁（关于页连点版本号 [UNLOCK_TAPS] 下）：设置 → 高级里多出「开发者选项」入口 */
    var dev by mutableStateOf(false); private set
    fun load() {
        val kv = Plat.prefs("ui")
        on = kv.getBoolean("debug", false); dev = kv.getBoolean("dev", false)
    }
    fun set(v: Boolean) { on = v; Plat.prefs("ui").edit().putBoolean("debug", v).apply() }
    fun saveDev(v: Boolean) { dev = v; taps = 0; lastTap = 0L; Plat.prefs("ui").edit().putBoolean("dev", v).apply() }

    const val UNLOCK_TAPS = 7
    /** 两次点击间隔超过这么久就重新数 */
    const val TAP_GAP_MS = 1500L
    private var taps = 0
    private var lastTap = 0L
    /** 关于页点一下版本号：返回还差几下（0 = 这一下刚解锁，-1 = 早就解锁了） */
    fun unlockTap(now: Long = System.currentTimeMillis()): Int {
        if (dev) return -1
        taps = if (now - lastTap !in 0..TAP_GAP_MS) 1 else taps + 1
        lastTap = now
        if (taps < UNLOCK_TAPS) return UNLOCK_TAPS - taps
        saveDev(true)
        return 0
    }
    fun log(path: String, code: Int, ms: Long, type: String, body: String) {
        if (!on) return
        reqs.value = (listOf(Req(System.currentTimeMillis(), path, code, ms, type, redact(body.take(4000)).take(2000))) + reqs.value).take(80)
    }
    /** 凭据字段打码：JSON 里的 "token": "…"、Cookie / Authorization 头、URL 参数里的 token=… 只留前 4 位 */
    private val SECRET_KEYS = "(?:[a-z_-]*token|cookie|set-cookie|authorization|password|passwd|secret|session(?:id)?|sid|csrf|ticket|music_u|musicu|uin)"
    private val jsonSecret = Regex("(\"$SECRET_KEYS\"\\s*:\\s*)(\"[^\"]*\"|\\[[^\\]]*\\])", RegexOption.IGNORE_CASE)
    /** Authorization 头：认证方式（Basic / Bearer…）后面整段都是凭据 */
    private val authHeader = Regex("((?<![a-z0-9-])(?:proxy-)?authorization\\s*[:=]\\s*)(?:([a-z]+)\\s+)?([^\\s\",;&]+)", RegexOption.IGNORE_CASE)
    /** Cookie / Set-Cookie 头：每一项的值都打码，不管 Cookie 叫什么名字 */
    private val cookieHeader = Regex("((?<![a-z0-9-])(?:set-)?cookie\\s*:\\s*)([^\\r\\n\"]*)", RegexOption.IGNORE_CASE)
    private val cookiePair = Regex("([^=;\\s]+=)([^;]*)")
    private val kvSecret = Regex("((?<![a-z0-9])$SECRET_KEYS\\s*[=:]\\s*)([^&;,\\s\"]+)", RegexOption.IGNORE_CASE)
    private fun mask(v: String): String {
        val quoted = v.length > 1 && v.startsWith("\"") && v.endsWith("\"")
        val t = v.trim('"')
        val m = if (t.length <= 4) "***" else t.take(4) + "***"
        return if (quoted) "\"$m\"" else m
    }
    fun redact(s: String): String {
        if (s.isEmpty()) return s
        val j = jsonSecret.replace(s) { val v = it.groupValues[2]; it.groupValues[1] + if (v.startsWith("[")) "[***]" else mask(v) }
        val a = authHeader.replace(j) { m -> m.groupValues[1] + m.groupValues[2].let { if (it.isEmpty()) "" else "$it " } + "***" }
        val c = cookieHeader.replace(a) { m -> m.groupValues[1] + cookiePair.replace(m.groupValues[2]) { p -> p.groupValues[1] + "***" } }
        // 上面两步已经打过码的值不再重复处理
        return kvSecret.replace(c) { if ("***" in it.groupValues[2]) it.value else it.groupValues[1] + mask(it.groupValues[2]) }
    }
    /** 被吞掉的异常（落盘、读缓存这类失败了也不该打断用户的地方）：总是打印一行，调试模式下还会出现在请求记录里 */
    fun swallowed(where: String, e: Throwable) {
        val type = e::class.simpleName ?: "Throwable"
        println("NEKOPLAY [$where] $type: ${redact(e.message ?: "")}")
        log("! $where", -1, 0, type, e.message ?: "")
    }
    /** 拼到错误信息后面的真实数据（调试模式才有） */
    fun detail(path: String, code: Int, type: String, body: String): String =
        if (!on) "" else "\n[$path] HTTP $code · ${type.ifEmpty { "无类型" }} · ${body.length} 字节\n" +
            redact(body.take(800)).take(400).replace(Regex("\\s+"), " ").ifEmpty { "（空响应）" }
}

/** runCatching 的失败记一笔再继续：`runCatching { … }.logFailure("Store.recents")`，取消异常不记 */
fun <T> Result<T>.logFailure(where: String): Result<T> = onFailure { if (it !is kotlinx.coroutines.CancellationException) Debug.swallowed(where, it) }
