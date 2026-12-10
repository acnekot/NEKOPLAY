package cc.catsuki.nekoplay

import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONArray
import org.json.JSONObject

/**
 * 插件之间互发消息（#55 bus）：比如同步插件问音源插件「这个账号还有效吗」，不用每次都给本体加接口。
 * 收消息的插件自己导出 onPluginMessage({ from, fromName, topic, data }) 才算接收，返回值原样交回发送方；
 * from 由本体填写，接收方按它决定信不信。没有额外权限：插件只能拿到对方愿意回的东西。
 */
object PluginBus {
    const val MAX_DATA = 256 shl 10
    const val MAX_TOPIC = 64
    const val TIMEOUT_MS = 15_000L
    /** 每个发送方 10 秒内最多 50 条 */
    const val RATE = 50
    private const val WINDOW_MS = 10_000L
    private val sent = HashMap<String, ArrayDeque<Long>>()

    fun peers(s: JsSource): JSONArray = JSONArray(Plugins.enabled.filter { it.id != s.id && it.has("onPluginMessage") }
        .map { JSONObject().put("id", it.id).put("name", it.name).put("version", it.version) })

    private fun rate(id: String) = synchronized(sent) {
        val now = System.currentTimeMillis()
        val q = sent.getOrPut(id) { ArrayDeque() }
        while (q.isNotEmpty() && now - q.first() > WINDOW_MS) q.removeFirst()
        if (q.size >= RATE) throw SourceError("插件「$id」发消息太频繁（10 秒内最多 $RATE 条）", ErrCode.LIMIT)
        q.addLast(now)
    }

    /** 返回 JSON 数组，第一项是对方的返回值 */
    suspend fun send(s: JsSource, o: JSONObject): String {
        val to = o.optString("to")
        val topic = o.optString("topic")
        if (topic.isEmpty() || topic.length > MAX_TOPIC) throw SourceError("topic 要是 1–$MAX_TOPIC 个字的字符串", ErrCode.INVALID)
        val data = o.opt("data") ?: JSONObject.NULL
        if (data.toString().length > MAX_DATA) throw SourceError("消息太大（上限 ${MAX_DATA shr 10}KB）", ErrCode.LIMIT)
        if (to == s.id) throw SourceError("不能给自己发消息", ErrCode.INVALID)
        rate(s.id)
        val t = Plugins.enabled.firstOrNull { it.id == to } ?: throw SourceError("插件 $to 没有安装或没有启用", ErrCode.NOT_FOUND)
        if (!t.start() || !t.has("onPluginMessage")) throw SourceError("插件「${t.name}」不接收消息", ErrCode.UNSUPPORTED)
        val msg = JSONObject().put("from", s.id).put("fromName", s.name).put("topic", topic).put("data", data)
        val r = withTimeoutOrNull(TIMEOUT_MS) { t.call("onPluginMessage", msg) } ?: return JSONArray().put(JSONObject.NULL).toString()
        return JSONArray().put(r).toString()
    }
}
