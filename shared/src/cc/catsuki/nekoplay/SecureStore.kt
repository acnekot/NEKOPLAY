package cc.catsuki.nekoplay

import org.json.JSONArray
import org.json.JSONObject

/**
 * 插件的设备凭证存储（#57 secureStorage）：放进系统密钥库（Windows DPAPI、macOS 钥匙串、
 * Linux Secret Service、Android Keystore、iOS 钥匙串），每个插件各管各的。
 * 不进备份、配置快照和账号迁移，卸载插件时一起删掉；换设备要重新配对。
 */
internal object SecureStore {
    const val MAX_KEYS = 32
    const val MAX_VALUE = 16 * 1024
    private val keyName = Regex("[A-Za-z0-9_.-]{1,64}")

    val available: Boolean get() = Plat.impl.sourceSessionVault != null
    private fun vault() = Plat.impl.sourceSessionVault ?: throw SourceError("这台设备没有可用的系统密钥库")

    private fun slot(pid: String, key: String) = "plugin-secure:$pid:$key"
    private fun indexSlot(pid: String) = "plugin-secure:$pid#index"
    private fun index(pid: String): MutableList<String> {
        val raw = runCatching { vault().read(indexSlot(pid)) }.getOrNull() ?: return mutableListOf()
        val a = runCatching { JSONArray(raw) }.getOrNull() ?: return mutableListOf()
        return (0 until a.length()).map { a.optString(it) }.filter { keyName.matches(it) }.toMutableList()
    }
    private fun saveIndex(pid: String, keys: List<String>) =
        vault().write(indexSlot(pid), if (keys.isEmpty()) null else JSONArray(keys).toString())

    private fun checkKey(key: String) = key.also { if (!keyName.matches(it)) throw SourceError("键名只能用字母、数字和 _ . -，最长 64 个字符") }

    fun get(pid: String, key: String): String? = vault().read(slot(pid, checkKey(key)))

    fun set(pid: String, key: String, value: String?): Unit = synchronized(this) {
        checkKey(key)
        if (value == null) return remove(pid, key)
        if (value.length > MAX_VALUE) throw SourceError("值太长（最多 $MAX_VALUE 个字符）")
        val keys = index(pid)
        if (key !in keys && keys.size >= MAX_KEYS) throw SourceError("最多存 $MAX_KEYS 项")
        vault().write(slot(pid, key), value)
        if (key !in keys) saveIndex(pid, keys + key)
    }

    fun remove(pid: String, key: String): Unit = synchronized(this) {
        checkKey(key)
        vault().write(slot(pid, key), null)
        val keys = index(pid)
        if (keys.remove(key)) saveIndex(pid, keys)
    }

    fun keys(pid: String): List<String> = index(pid)

    /** 卸载插件时调用；系统密钥库不可用时什么也不做 */
    fun clear(pid: String): Unit = synchronized(this) {
        if (!available) return
        index(pid).forEach { k -> runCatching { vault().write(slot(pid, k), null) } }
        runCatching { saveIndex(pid, emptyList()) }
    }

    /** 插件调用入口：op = get / set / remove / keys */
    fun call(s: JsSource, op: String, o: JSONObject): Any = when (op) {
        "secGet" -> get(s.id, o.optString("key"))?.let { JSONObject.quote(it) } ?: "null"
        "secSet" -> { set(s.id, o.optString("key"), if (o.isNull("value")) null else o.optString("value")); "true" }
        "secDel" -> { remove(s.id, o.optString("key")); "true" }
        else -> JSONArray(keys(s.id))
    }
}
