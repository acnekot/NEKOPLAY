package cc.catsuki.nekoplay

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONArray
import org.json.JSONObject

/**
 * 本体弹窗（#55）：插件要用户确认、输入或选择时，由本体画弹窗，标题上始终写明是哪个插件。
 * 配对服务器、接备份、导入导出登录数据这些敏感操作也走这里，密码这类字段只在本体里用，不交给插件。
 * 每个插件同一时间只能有一个弹窗在等回答；5 分钟没人理当作取消。
 */
object HostAsk {
    const val TIMEOUT_MS = 5 * 60_000L
    const val MAX_TITLE = 80
    const val MAX_TEXT = 1000
    const val MAX_ITEMS = 50
    private const val MAX_CARD = 2000

    /** kind：text 文字、password 密码、check 开关、choice 单选（[options] 为可选项，value 为选中的 id）、people 挑一个人（hint 为音源插件 id） */
    class Field(val key: String, val kind: String, val label: String = "", val sub: String = "", val value: String = "", val on: Boolean = false,
        val options: List<Pair<String, String>> = emptyList(), val hint: String = "")

    class Req(val pid: String, val title: String, val text: String, val fields: List<Field>, val ok: String, val cancel: String, val danger: Boolean,
        val check: (suspend (JSONObject) -> String?)?, val own: Boolean = false) {
        internal val done = CompletableDeferred<JSONObject?>()
        /** check 返回的错误（比如密码不对），显示在弹窗里让用户再试 */
        var error by mutableStateOf<String?>(null)
        var busy by mutableStateOf(false)
        val from: String get() = Plugins.get(pid)?.name ?: pid
    }

    val queue = mutableStateListOf<Req>()

    /** 弹窗并等用户回答（[own] 表示是用户自己在本体里点出来的，标题上只写音源名）：取消或超时返回 null；确定返回各字段的值（check 为布尔，其余为字符串） */
    suspend fun ask(pid: String, title: String, text: String = "", fields: List<Field> = emptyList(), ok: String = "确定", cancel: String = "取消",
        danger: Boolean = false, own: Boolean = false, check: (suspend (JSONObject) -> String?)? = null): JSONObject? {
        val r = synchronized(this) {
            if (queue.any { it.pid == pid }) throw SourceError("插件「${Plugins.get(pid)?.name ?: pid}」已经有一个弹窗在等回答", ErrCode.BUSY)
            Req(pid, title.take(MAX_TITLE), text.take(MAX_TEXT), fields.take(MAX_ITEMS), ok, cancel, danger, check, own).also { queue += it }
        }
        try { return withTimeoutOrNull(TIMEOUT_MS) { r.done.await() } }
        finally { synchronized(this) { queue.remove(r) } }
    }

    /** 界面回答：values 为 null 表示取消 */
    fun cancel(r: Req) = finish(r, null)
    /** 回答后马上从队列拿掉（界面立刻关），等待方随后醒来 */
    private fun finish(r: Req, v: JSONObject?) { synchronized(this) { queue.remove(r) }; r.done.complete(v) }
    suspend fun submit(r: Req, values: JSONObject) {
        val c = r.check
        if (c == null) { finish(r, values); return }
        r.busy = true; r.error = null
        val err = try { c(values) } catch (e: Throwable) { e.message ?: e.toString() }
        r.busy = false
        if (err == null) finish(r, values) else r.error = err
    }

    /** 插件被关掉或删除：它的弹窗一起取消 */
    fun dropAll(pid: String) { synchronized(this) { queue.filter { it.pid == pid } }.forEach { cancel(it) } }

    // ---------- 给插件用的三种通用弹窗（nk.ui.confirm / prompt / choose） ----------
    suspend fun confirm(pid: String, o: JSONObject): Boolean =
        ask(pid, o.optString("title"), o.optString("text"), ok = o.optString("ok").ifEmpty { "确定" }.take(12), danger = o.optBoolean("danger")) != null

    suspend fun prompt(pid: String, o: JSONObject): String? = ask(pid, o.optString("title"), o.optString("text"),
        listOf(Field("v", if (o.optBoolean("password")) "password" else "text", value = o.optString("value").take(MAX_TEXT), hint = o.optString("hint").take(MAX_TITLE))),
        ok = o.optString("ok").ifEmpty { "确定" }.take(12))?.optString("v")

    /** 单选返回 id，多选返回 id 数组；取消返回 null */
    // ---------- 二维码（#57 ui.qr） ----------
    const val MAX_QR = 1024
    /** 显示二维码，用户点「完成」返回 true；取消、超时、插件调 close 返回 false */
    suspend fun qrShow(pid: String, o: JSONObject): Boolean {
        val text = o.optString("text").ifEmpty { throw SourceError("二维码内容不能为空", ErrCode.INVALID) }
        if (text.length > MAX_QR) throw SourceError("二维码内容太长（最多 $MAX_QR 个字符）", ErrCode.LIMIT)
        return ask(pid, o.optString("title").ifEmpty { tr("扫码配对") }, o.optString("text2").ifEmpty { o.optString("sub") },
            listOf(Field("qr", "qr", label = o.optString("code").take(MAX_TITLE), value = text)), ok = "完成", cancel = "") != null
    }
    /** 读配对码：输入文字，或在支持的平台从图片识别二维码；取消返回 null */
    suspend fun qrRead(pid: String, o: JSONObject): String? =
        ask(pid, o.optString("title").ifEmpty { tr("输入配对码") }, o.optString("text"),
            listOf(Field("v", "qrread", hint = o.optString("hint").ifEmpty { tr("配对码或二维码里的内容") }.take(MAX_TITLE))), ok = "确定") { v ->
            if (v.optString("v").isBlank()) tr("请输入配对码，或从图片识别二维码") else null
        }?.optString("v")?.trim()?.take(MAX_QR)

    // ---------- 私信（messages.compose） ----------
    /**
     * 把 [o] 的 text 用 source 这个音源的账号发给用户挑的人。带了 card、音源又会发卡片时默认发卡片，用户能改成发文字；
     * 卡片没发出去不会自己换成文字再发。
     * 私信这个尝鲜功能开着时点了发送弹窗就收起，在后台发，没发成的留在和对方的对话里；没开时用户看不到对话，弹窗等到有结果才关。
     * 名单和发送都在本体里，插件只知道发没发成、对方叫什么
     */
    suspend fun compose(pid: String, o: JSONObject): JSONObject {
        fun fail(reason: String, msg: String) = JSONObject().put("ok", false).put("reason", reason).put("message", msg)
        val text = o.optString("text").trim().ifEmpty { throw SourceError("compose 缺少 text", ErrCode.INVALID) }
        if (text.length > Messages.MAX_TEXT) throw SourceError("私信太长（最多 ${Messages.MAX_TEXT} 个字）", ErrCode.LIMIT)
        val src = Plugins.enabledSources.firstOrNull { it.id == o.optString("source") } ?: return fail("not_found", "没有这个音源插件，或者没启用")
        if (!src.start() || !src.has("sendMessage")) return fail("unsupported", "「${src.name}」还不能发私信，先更新这个插件")
        if (src.id !in PluginStore.accounts.value) return fail("login_required", "先登录「${src.name}」")
        var sending = false
        val chat = Messages.sources().any { it.id == src.id }
        val card = o.optJSONObject("card")?.takeIf { src.has("sendCard") && it.toString().length <= MAX_CARD }
        val ways = listOf("card" to "${tr("发卡片")}：${o.optString("cardText").take(MAX_TITLE)}", "text" to "${tr("发文字")}：$text")
        val how = if (card == null) emptyList() else listOf(Field("as", "choice", value = "card", options = ways))
        val r = ask(pid, o.optString("title").ifEmpty { tr("发私信") }, if (card == null) text else "", how + Field("to", "people", hint = src.id), ok = "发送") { v ->
            val to = v.optString("to")
            if (to.isEmpty()) return@ask tr("先选一个人")
            if (chat) return@ask null
            sending = true
            try { if (card != null && v.optString("as") == "card") Messages.sendCard(to, card) else Messages.send(to, text); null }
            catch (e: SourceError) { sending = false; e.message ?: tr("发送失败") }
        }
        // 正在发的时候关掉弹窗：发没发成说不准
        if (r == null) return if (sending) fail("unknown", "可能已经发出去了，看看和对方的对话") else fail("cancelled", "")
        if (chat) {
            val asCard = card != null && r.optString("as") == "card"
            // 平台自己的卡片长什么样本体不知道，先按插件给的字画一张差不多的
            val look = if (!asCard) null else DmCard.Open(pid, "", "", o.optString("cardTitle").ifEmpty { o.optString("title") }.take(40), "", "-")
            val done = CompletableDeferred<DmOut?>()
            Outbox.add(r.optString("to"), if (asCard) DmWhat.Card(card!!) else DmWhat.Text(text), if (asCard) o.optString("cardText").take(MAX_TITLE) else text, look, end = done)
            val end = done.await() ?: return fail("cancelled", "")
            if (end.step == DmOut.Step.UNKNOWN) return fail("unknown", "没收到回应，可能已经发出去了，看看和对方的对话")
            if (end.step != DmOut.Step.SENT) return fail("failed", "没有发出：${end.error}。到和对方的私信里处理")
        }
        return JSONObject().put("ok", true).put("name", r.optString("toName")).put("as", if (card == null) "text" else r.optString("as"))
    }

    /**
     * 用户点了「私信给好友」：挑一个人、可以附一句话，点发送才发。[card] 是歌或者歌单；选好人时先调 [onGo]，发完返回对方的名字和结果，
     * 用户取消是 null
     */
    suspend fun share(card: DmCard, title: String, onGo: (String) -> Unit = {}): Pair<String, DmOut>? {
        val (kind, id) = when (card) {
            is DmCard.Song -> "song" to card.track.id
            is DmCard.Pl -> "playlist" to card.pl.id
            else -> throw SourceError("这个不能用私信分享", ErrCode.INVALID)
        }
        val fields = listOf(Field("to", "people", hint = Plugins.pidOf(id)), Field("msg", "text", hint = tr("附一句话，可以不写")))
        val r = ask(Plugins.pidOf(id), tr("私信给好友"), title, fields, ok = "发送", own = true) { v -> if (v.optString("to").isEmpty()) tr("先选一个人") else null } ?: return null
        val name = r.optString("toName")
        val say = r.optString("msg").trim()
        val done = CompletableDeferred<DmOut?>()
        Outbox.add(r.optString("to"), DmWhat.Share(kind, id, say), say, card, end = done)
        onGo(name)
        return done.await()?.let { name to it }
    }

    suspend fun choose(pid: String, o: JSONObject): Any? {
        val items = o.optJSONArray("items") ?: JSONArray()
        val opts = (0 until minOf(items.length(), MAX_ITEMS)).mapNotNull { i ->
            items.optJSONObject(i)?.let { it.optString("id").ifEmpty { null }?.let { id -> Triple(id, it.optString("label").ifEmpty { id }.take(MAX_TITLE), it.optString("sub").take(MAX_TITLE)) } }
        }
        if (opts.isEmpty()) throw SourceError("choose 至少要有一个选项（{ id, label }）", ErrCode.INVALID)
        val sel = o.optJSONArray("selected")?.let { a -> (0 until a.length()).map { a.optString(it) }.toSet() } ?: emptySet()
        val multi = o.optBoolean("multi")
        val fields = if (multi) opts.map { (id, l, s) -> Field(id, "check", l, s, on = id in sel) }
            else listOf(Field("choice", "choice", value = opts.firstOrNull { it.first in sel }?.first ?: opts[0].first, options = opts.map { it.first to it.second }))
        val r = ask(pid, o.optString("title"), o.optString("text"), fields, ok = o.optString("ok").ifEmpty { "确定" }.take(12)) ?: return null
        return if (multi) JSONArray(opts.map { it.first }.filter { r.optBoolean(it) }) else r.optString("choice")
    }
}
