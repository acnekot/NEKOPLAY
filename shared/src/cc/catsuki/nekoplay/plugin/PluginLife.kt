package cc.catsuki.nekoplay

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONObject
import kotlin.random.Random

/**
 * 插件生命周期通知（#57 events.lifecycle）：前后台切换、网络变化、插件被停用或卸载。
 * 插件导出 onLifecycle(e) 或 nk.on('onLifecycle', fn) 接收，e.type 为
 * foreground / background / network / disable / uninstall。
 * 只发给已经在跑的插件：不为一次前后台切换把闲置插件拉起来。
 */
object PluginLife {
    const val EVENT = "onLifecycle"
    /** 停用 / 卸载前给插件收尾的时间 */
    @kotlin.concurrent.Volatile var farewellMs = 1500L

    /** 网络状态：平台在网络变化时调 [onNetwork]；id 用来区分「换了一个网络」 */
    /** [blocked]：网络是好的，但系统不让本应用用（安卓在后台或省电时会这样） */
    data class Net(val online: Boolean, val kind: String, val id: String = "", val blocked: Boolean = false)
    val network = MutableStateFlow(Net(true, "unknown"))

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var started = false

    fun start() {
        synchronized(this) { if (started) return; started = true }
        scope.launch { AppLife.foreground.drop(1).collect { if (it) PluginSessions.kick(); emit(JSONObject().put("type", if (it) "foreground" else "background")) } }
    }

    /**
     * 平台报告网络状态；第一次报告只作为基准，之后有变化才通知插件。
     * [moves]：这个平台上 [id] 变了就是换到了另一个网络，旧网络上的连接很快会断，长连接要马上重开（电脑的 id 随地址变，不算）
     */
    fun onNetwork(online: Boolean, kind: String, id: String = "", blocked: Boolean = false, moves: Boolean = false) {
        val n = Net(online, kind, if (online) id else "", blocked && !online)
        val old = synchronized(this) { network.value.also { network.value = n } }
        if (old.kind == "unknown" || old == n) return
        if (online) PluginSessions.kick(moved = moves && old.online && old.id != n.id)
        emit(JSONObject().put("type", "network").put("online", online).put("kind", kind).put("blocked", n.blocked))
    }

    fun emit(payload: JSONObject) = Plugins.emitRunning(EVENT, payload)

    /** 停用 / 卸载前通知插件；没在跑或没接这个事件就直接返回 */
    suspend fun farewell(s: JsSource, type: String) {
        if (!s.isRunning || !s.has(EVENT)) return
        withTimeoutOrNull(farewellMs) { runCatching { s.call(EVENT, JSONObject().put("type", type)) } }
    }
}

/**
 * 设备身份（#57 device.identity）：每个插件拿到的设备 ID 不同（由本机随机密钥和插件 id 算出），
 * 重启后不变；本机密钥只存在 prefs "device"，不进备份和配置快照。
 */
object DeviceIdentity {
    private val kv by lazy { Plat.prefs("device") }

    private fun secret(): String = synchronized(this) {
        kv.getString("secret", null)?.takeIf { it.length == 64 } ?: Sha.hex(Random.nextBytes(32)).also { kv.edit().putString("secret", it).apply() }
    }

    fun idFor(pid: String): String = Sha.hex(Sha.hmac("sha256", secret().encodeToByteArray(), "nekoplay-device:$pid".encodeToByteArray())).take(32)

    val name: String get() = kv.getString("name", null)?.takeIf { it.isNotBlank() } ?: Plat.impl.deviceName().ifBlank { Plat.impl.name }

    fun json(pid: String): JSONObject = JSONObject().put("id", idFor(pid)).put("name", name).put("platform", Plat.impl.name).put("app", APP_VERSION)
}
