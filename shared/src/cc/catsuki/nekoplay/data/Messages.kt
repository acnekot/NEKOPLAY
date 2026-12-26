package cc.catsuki.nekoplay

import androidx.compose.runtime.mutableStateMapOf
import org.json.JSONArray
import org.json.JSONObject

/** 私信里的一个人；[uid] 带插件前缀，能直接进用户主页 */
data class DmPeer(val uid: String, val name: String, val avatar: String?)

/** 会话列表的一行 */
data class DmThread(val peer: DmPeer, val text: String, val time: Long, val unread: Int)

/** 一条私信里带的东西：歌、歌单、专辑，或者要交给别的插件打开的卡片 */
sealed interface DmCard {
    data class Song(val track: Track) : DmCard
    data class Pl(val pl: Playlist) : DmCard
    data class Al(val album: Album) : DmCard

    /** 点了交给插件 [plugin] 的 [action]（要在它的 opens 里声明过），[value] 原样传过去；[name] 是没装时给用户看的插件名 */
    data class Open(val plugin: String, val action: String, val name: String, val title: String, val button: String, val value: String) : DmCard
}

data class DmMsg(val id: String, val mine: Boolean, val text: String, val time: Long, val card: DmCard? = null)

class DmPage<T>(val items: List<T>, val more: Boolean)

/**
 * 音源账号的私信（设置 → 尝鲜功能 → 私信）。本体不认识任何平台的格式，都由音源插件实现：
 * messageThreads(offset, limit)、messages(uid, before, limit)、sendMessage(uid, text)，可选 messageContacts()。
 *
 * 只有用户在界面上点了发送才会调 [send]，一次只发给一个人，失败不自动重发；内容只在内存里，不落盘、不进调试记录（见 [PRIVATE_FNS]）。
 */
object Messages {
    const val LAB = "messages"

    /** 参数或返回值里有私信内容的插件方法：调试模式也不记正文 */
    val PRIVATE_FNS = setOf("messageThreads", "messages", "sendMessage", "messageContacts")
    const val MAX_TEXT = 1000
    private const val REFRESH_MS = 3 * 60_000L

    /** 能用私信的音源：开关开着、插件支持、登录着 */
    fun sources(accounts: Map<String, String> = PluginStore.accounts.value): List<JsSource> =
        if (!Labs.on(LAB)) emptyList() else Plugins.enabledSources.filter { it.has("messageThreads") && it.id in accounts }

    /** 能给这个人发私信吗（用户主页上的按钮） */
    fun canWrite(uid: String, accounts: Map<String, String> = PluginStore.accounts.value) =
        Plugins.isPlugin(uid) && sources(accounts).any { it.id == Plugins.pidOf(uid) && it.has("sendMessage") }

    private fun source(pid: String): JsSource =
        Plugins.get(pid)?.takeIf { Plugins.on(pid) } ?: throw SourceError("需要「${Plugins.nameOf(pid)}」插件：到 设置 → 插件 导入或打开", ErrCode.NOT_FOUND)

    private suspend fun call(pid: String, fn: String, vararg args: Any?): Any? {
        val s = source(pid)
        if (!s.start() || !s.has(fn)) throw SourceError("这个音源没有私信", ErrCode.UNSUPPORTED)
        return s.call(fn, *args)
    }

    private fun JSONObject.str(k: String) = if (isNull(k)) "" else optString(k)
    private fun items(v: Any?): List<JSONObject> = Plugins.arr((v as? JSONObject)?.opt("items") ?: v)

    internal fun peerOf(pid: String, o: JSONObject?): DmPeer? {
        val uid = Plugins.wrap(pid, o?.opt("uid")).ifEmpty { return null }
        return DmPeer(uid, o!!.str("name").ifEmpty { Plugins.raw(uid) }, o.str("avatar").ifEmpty { null })
    }

    internal fun msgOf(pid: String, o: JSONObject): DmMsg {
        val open = o.optJSONObject("open")
        val card = o.optJSONObject("song")?.let { Plugins.track(pid, it) }?.takeIf { it.id.isNotEmpty() }?.let { DmCard.Song(it) }
            ?: o.optJSONObject("playlist")?.let { Plugins.playlist(pid, it) }?.takeIf { it.id.isNotEmpty() }?.let { DmCard.Pl(it) }
            ?: o.optJSONObject("album")?.let { Plugins.album(pid, it) }?.takeIf { it.id.isNotEmpty() }?.let { DmCard.Al(it) }
            ?: open?.takeIf { it.str("plugin").isNotEmpty() && it.str("action").isNotEmpty() }?.let {
                DmCard.Open(it.str("plugin"), it.str("action"), it.str("name").ifEmpty { it.str("plugin") }.take(20), it.str("title").take(40),
                    it.str("button").ifEmpty { "打开" }.take(12), it.str("value").take(2000))
            }
        val time = o.optLong("time")
        return DmMsg(o.str("id").ifEmpty { "$time:${o.str("text").hashCode()}" }, o.optBoolean("mine"), o.str("text"), time, card)
    }

    suspend fun threads(pid: String, offset: Int = 0, limit: Int = 30): DmPage<DmThread> {
        val r = call(pid, "messageThreads", offset, limit)
        val l = items(r).mapNotNull { o ->
            val peer = peerOf(pid, o.optJSONObject("user")) ?: return@mapNotNull null
            DmThread(peer, o.str("text"), o.optLong("time"), o.optInt("unread").coerceAtLeast(0))
        }
        if (offset == 0) unread[pid] = l.sumOf { left(it) }
        return DmPage(l, (r as? JSONObject)?.optBoolean("more") == true)
    }

    /** 和一个人的对话，新的在前；[before] 是已经有的最早一条的时间，0 表示从最新的开始 */
    suspend fun history(uid: String, before: Long = 0, limit: Int = 30): DmPage<DmMsg> {
        val pid = Plugins.pidOf(uid)
        val r = call(pid, "messages", Plugins.raw(uid), before, limit)
        return DmPage(items(r).map { msgOf(pid, it) }.sortedByDescending { it.time }, (r as? JSONObject)?.optBoolean("more") == true)
    }

    /** 发一条文字；没收到回应时说清楚可能已经发出去了，由用户决定要不要再发 */
    suspend fun send(uid: String, text: String) {
        val t = text.trim().take(MAX_TEXT)
        if (t.isEmpty()) throw SourceError("先写点什么", ErrCode.INVALID)
        try { call(Plugins.pidOf(uid), "sendMessage", Plugins.raw(uid), t) }
        catch (e: SourceError) {
            val m = e.message.orEmpty()
            throw if ("超时" in m || "网络错误" in m) SourceError("没收到回应，可能已经发出去了，先看看对话再决定要不要重发", ErrCode.TIMEOUT) else e
        }
    }

    /** 最近联系的人：插件没有单独的接口就用会话列表里的 */
    suspend fun contacts(pid: String): List<DmPeer> {
        val s = source(pid)
        val own = if (!s.start() || !s.has("messageContacts")) emptyList()
        else runCatching { items(call(pid, "messageContacts")).mapNotNull { peerOf(pid, it) } }.getOrDefault(emptyList())
        return own.ifEmpty { if (s.has("messageThreads")) threads(pid).items.map { it.peer } else emptyList() }.distinctBy { it.uid }
    }

    // ---------- 未读 ----------
    /** 每个音源有几条没看；只在打开曲库、会话列表时问，不在后台轮询 */
    val unread = mutableStateMapOf<String, Int>()
    /** 在这里看过的会话：看过的最后一条时间。平台那边还没清掉未读时，列表上不再标 */
    private val seen = mutableStateMapOf<String, Long>()
    private val askedAt = HashMap<String, Long>()

    /** 这个会话还剩几条没看 */
    fun left(t: DmThread): Int = if ((seen[t.peer.uid] ?: 0L) >= t.time) 0 else t.unread

    /** 看过了和 [uid] 的对话，最后一条是 [time]；[had] 是进来前标着的条数 */
    fun markSeen(uid: String, time: Long, had: Int = 0) {
        if (time <= (seen[uid] ?: 0L)) return
        seen[uid] = time
        val pid = Plugins.pidOf(uid)
        unread[pid]?.let { unread[pid] = (it - had).coerceAtLeast(0) }
    }

    /** 顺带刷新未读数，离上次不到三分钟就不问；问不到不打扰用户 */
    suspend fun refreshUnread(pid: String, now: Long = System.currentTimeMillis()) {
        if (now - (askedAt[pid] ?: 0L) < REFRESH_MS) return
        askedAt[pid] = now
        runCatching { threads(pid) }.exceptionOrNull()?.let { if (it is kotlinx.coroutines.CancellationException) { askedAt.remove(pid); throw it } }
    }

    fun reset() { unread.clear(); seen.clear(); askedAt.clear() }
}

/**
 * 插件能打开的东西（opens）：注册对象里写 opens: [{ id, visibleWhen }]，私信里的卡片点了就调它的 onAction(id, { value })。
 * 只认声明过的；没装、关着、开关没开时告诉用户差哪一步，不替用户打开。
 */
object PluginOpens {
    /** READY 能打开；MISSING 没装；OFF 装了但关着或版本太旧；SWITCH 插件自己的开关没开 */
    enum class State { READY, MISSING, OFF, SWITCH }

    private fun decl(s: JsSource, id: String): JSONObject? {
        val a = s.contrib.optJSONArray("opens") ?: JSONArray()
        return (0 until a.length()).mapNotNull { a.optJSONObject(it) }.firstOrNull { it.optString("id") == id }
    }

    fun state(c: DmCard.Open): State {
        val s = Plugins.get(c.plugin) ?: return State.MISSING
        val d = decl(s, c.action)
        return when {
            !Plugins.on(s.id) || d == null -> State.OFF
            !PluginBridge.shown(s.id, d.optString("visibleWhen")) -> State.SWITCH
            else -> State.READY
        }
    }

    /** 开关在哪一页设置：visibleWhen 里提到的那一项所在的分区；找不到是 null */
    fun switchSection(c: DmCard.Open): String? {
        val s = Plugins.get(c.plugin) ?: return null
        val cond = decl(s, c.action)?.optString("visibleWhen").orEmpty()
        return PluginExtV4.settingsOf(s).firstOrNull { "\$store.${it.key}" in cond }?.section
    }

    suspend fun run(c: DmCard.Open): JSONObject? =
        if (state(c) != State.READY) null else Plugins.dispatchMenuAction(c.plugin, c.action, JSONObject().put("value", c.value))
}
