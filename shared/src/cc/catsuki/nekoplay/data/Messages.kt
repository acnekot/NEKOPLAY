package cc.catsuki.nekoplay

import androidx.compose.runtime.mutableStateMapOf
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject

/** 私信里的一个人；[uid] 带插件前缀，能直接进用户主页 */
data class DmPeer(val uid: String, val name: String, val avatar: String?)

/** 会话列表的一行。[folder] 不为空时这一行是个文件夹（官方号消息这类），点开是另一个列表，[inside] 是里面的会话；里面的不在外面再列一遍 */
data class DmThread(val peer: DmPeer, val text: String, val time: Long, val unread: Int, val folder: String = "", val inside: List<DmThread> = emptyList())

/** 一张图；[w]、[h] 是平台给的原始大小，不知道是 0 */
data class DmPic(val url: String, val w: Int = 0, val h: Int = 0, val gif: Boolean = false)

/** 一条私信里带的东西：歌、歌单这些能在应用里打开的，图片、视频，或者要交给别的插件打开的卡片 */
sealed interface DmCard {
    data class Song(val track: Track) : DmCard
    data class Pl(val pl: Playlist) : DmCard
    data class Al(val album: Album) : DmCard
    data class Who(val artist: Artist) : DmCard
    data class Station(val radio: Radio) : DmCard
    data class Clip(val mv: Mv) : DmCard
    data class Pic(val pic: DmPic, val sticker: Boolean) : DmCard

    /** 对方发的视频；[id] 点开时才拿去换播放地址，[w]、[h] 不知道是 0 */
    data class Video(val id: String, val name: String, val cover: String?, val ms: Long, val w: Int, val h: Int) : DmCard

    /** 网页（活动通知这类）：点了用系统浏览器打开；[url] 为空时只显示，打不开 */
    data class Link(val title: String, val sub: String, val cover: String?, val url: String) : DmCard

    /** 点了交给插件 [plugin] 的 [action]（要在它的 opens 里声明过），[value] 原样传过去，空的表示认不出、打不开；[name] 是没装时给用户看的插件名 */
    data class Open(val plugin: String, val action: String, val name: String, val title: String, val button: String, val value: String, val cover: String? = null) : DmCard
}

/** [emojis] 是正文里要换成图的表情：「[大笑]」→ 图片地址；[debug] 只有消息类型和字段名，没有内容 */
data class DmMsg(val id: String, val mine: Boolean, val text: String, val time: Long, val card: DmCard? = null,
    val emojis: Map<String, String> = emptyMap(), val debug: String = "")

/** 传到平台上、还没发给任何人的一张图；[ref] 是插件自己认的东西，原样传回去 */
class DmUpload(internal val ref: Any)

/** [next] 是下一页从第几条开始；插件没说是 -1，按这一页的条数往后数 */
class DmPage<T>(val items: List<T>, val more: Boolean, val next: Int = -1)

/**
 * 音源账号的私信（设置 → 尝鲜功能 → 私信）。本体不认识任何平台的格式，都由音源插件实现：
 * messageThreads(offset, limit)、messages(uid, before, limit)、sendMessage(uid, text)（没有就只能看），
 * 可选 messageContacts()、shareMessage(uid, kind, id, text)、messageVideo(id)、sendCard(uid, card)，
 * 发图片用的 uploadImage(image)、sendImage(uid, ref)（两个都有才算支持），
 * 以及 messageFolder(id)（会话列表里的文件夹）、markRead(uid, time)（告诉平台看过了）。
 *
 * 图片、视频和网页只认音源插件在 media 里声明过的域名。只有用户在界面上点了发送才会调 [send]、[share]、[uploadImage] 和 [sendImage]，一次只发给一个人，失败不自动重发；内容只在内存里，不落盘、不进调试记录（见 [PRIVATE_FNS]）。
 */
object Messages {
    const val LAB = "messages"

    /** 参数或返回值里有私信内容的插件方法：调试模式也不记正文 */
    val PRIVATE_FNS = setOf("messageThreads", "messages", "sendMessage", "messageContacts", "shareMessage", "messageVideo", "sendCard", "uploadImage", "sendImage", "messageFolder", "markRead")
    const val MAX_TEXT = 1000
    private const val REFRESH_MS = 3 * 60_000L
    private const val MAX_TELL = 3

    /** 能用私信的音源：开关开着、插件支持、登录着 */
    fun sources(accounts: Map<String, String> = PluginStore.accounts.value): List<JsSource> =
        if (!Labs.on(LAB)) emptyList() else Plugins.enabledSources.filter { it.has("messageThreads") && it.id in accounts }

    /** 能给这个人发私信吗（用户主页上的按钮） */
    fun canWrite(uid: String, accounts: Map<String, String> = PluginStore.accounts.value) =
        Plugins.isPlugin(uid) && sources(accounts).any { it.id == Plugins.pidOf(uid) && it.has("sendMessage") }

    /** 打开着的对话能不能回复：音源没有 sendMessage 的只能看。插件还没跑起来时当能回，免得输入框闪一下 */
    fun canReply(uid: String): Boolean = Plugins.get(Plugins.pidOf(uid))?.let { it.caps.isEmpty() || it.has("sendMessage") } ?: true

    /** [id] 这首歌或这张歌单能用私信发出去吗：要是登录着的那个音源自己的 */
    fun canShare(id: String, accounts: Map<String, String> = PluginStore.accounts.value) =
        Plugins.isPlugin(id) && sources(accounts).any { it.id == Plugins.pidOf(id) && it.has("shareMessage") }

    /** 能给这个人发图片吗 */
    fun canSendImage(uid: String, accounts: Map<String, String> = PluginStore.accounts.value) =
        canWrite(uid, accounts) && Plugins.get(Plugins.pidOf(uid))?.let { it.has("uploadImage") && it.has("sendImage") } == true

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

    /** 只留 https、域名在音源插件 media 里声明过的地址；别的当没有 */
    internal fun safeUrl(pid: String, url: String): String? {
        if (!url.startsWith("https://", ignoreCase = true) || url.length > 2000) return null
        val host = PluginNet.hostOf(url).lowercase().ifEmpty { return null }
        return url.takeIf { Plugins.get(pid)?.media.orEmpty().any { it.matches(host) } }
    }

    private fun picOf(pid: String, o: JSONObject?): DmPic? = o?.let { safeUrl(pid, it.str("url")) }
        ?.let { DmPic(it, o.optInt("w").coerceAtLeast(0), o.optInt("h").coerceAtLeast(0), o.optBoolean("gif")) }

    private fun mediaOf(pid: String, o: JSONObject): DmCard? =
        o.optJSONObject("video")?.takeIf { it.str("id").isNotEmpty() }?.let {
            DmCard.Video(it.str("id"), it.str("name").take(80), safeUrl(pid, it.str("cover")), it.optLong("ms"), it.optInt("w").coerceAtLeast(0), it.optInt("h").coerceAtLeast(0))
        }
            ?: picOf(pid, o.optJSONObject("sticker"))?.let { DmCard.Pic(it, true) }
            ?: picOf(pid, o.optJSONObject("image"))?.let { DmCard.Pic(it, false) }
            ?: o.optJSONObject("link")?.takeIf { it.str("title").isNotEmpty() }?.let {
                DmCard.Link(it.str("title").take(80), it.str("sub").take(80), safeUrl(pid, it.str("cover")), safeUrl(pid, it.str("url")).orEmpty())
            }

    internal fun msgOf(pid: String, o: JSONObject): DmMsg {
        val open = o.optJSONObject("open")
        val card = o.optJSONObject("song")?.let { Plugins.track(pid, it) }?.takeIf { it.id.isNotEmpty() }?.let { DmCard.Song(it) }
            ?: o.optJSONObject("playlist")?.let { Plugins.playlist(pid, it) }?.takeIf { it.id.isNotEmpty() }?.let { DmCard.Pl(it) }
            ?: o.optJSONObject("album")?.let { Plugins.album(pid, it) }?.takeIf { it.id.isNotEmpty() }?.let { DmCard.Al(it) }
            ?: o.optJSONObject("artist")?.let { Plugins.artistOf(pid, it) }?.takeIf { it.id.isNotEmpty() }?.let { DmCard.Who(it) }
            ?: o.optJSONObject("radio")?.let { Plugins.radioOf(pid, it) }?.takeIf { it.id.isNotEmpty() }?.let { DmCard.Station(it) }
            ?: o.optJSONObject("mv")?.let { Plugins.mvOf(pid, it) }?.takeIf { it.id.isNotEmpty() }?.let { DmCard.Clip(it) }
            ?: mediaOf(pid, o)
            ?: open?.takeIf { it.str("plugin").isNotEmpty() && it.str("action").isNotEmpty() }?.let {
                DmCard.Open(it.str("plugin"), it.str("action"), it.str("name").ifEmpty { it.str("plugin") }.take(20), it.str("title").take(40),
                    it.str("button").ifEmpty { "打开" }.take(12), it.str("value").take(2000), safeUrl(pid, it.str("cover")))
            }
        val time = o.optLong("time")
        return DmMsg(o.str("id").ifEmpty { "$time:${o.str("text").hashCode()}" }, o.optBoolean("mine"), o.str("text"), time, card,
            o.optJSONObject("emojis")?.let { e -> e.keys().asSequence().take(20).mapNotNull { k -> safeUrl(pid, e.str(k))?.let { k to it } }.toMap() }.orEmpty(), o.str("debug").take(2000))
    }

    private fun threadOf(pid: String, o: JSONObject): DmThread? {
        val peer = peerOf(pid, o.optJSONObject("user")) ?: return null
        val folder = o.str("folder")
        return DmThread(peer, o.str("text"), o.optLong("time"), o.optInt("unread").coerceAtLeast(0), folder,
            if (folder.isEmpty()) emptyList() else threadsOf(pid, o))
    }
    /** 同一个人只留一行 */
    private fun threadsOf(pid: String, v: Any?): List<DmThread> = items(v).mapNotNull { threadOf(pid, it) }.distinctBy { it.peer.uid }

    suspend fun threads(pid: String, offset: Int = 0, limit: Int = 30): DmPage<DmThread> {
        val r = call(pid, "messageThreads", offset, limit)
        val l = threadsOf(pid, r)
        if (offset == 0) unread[pid] = l.sumOf { left(it) }
        return DmPage(l, (r as? JSONObject)?.optBoolean("more") == true, (r as? JSONObject)?.optInt("next", -1) ?: -1)
    }

    /** 文件夹里的会话，[id] 是 [DmThread.folder]；一次给全，不翻页 */
    suspend fun folder(pid: String, id: String): List<DmThread> = threadsOf(pid, call(pid, "messageFolder", id))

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
        once { call(Plugins.pidOf(uid), "sendMessage", Plugins.raw(uid), t) }
    }

    /** 把一首歌（[kind] 是 song）或一张歌单（playlist）分享给一个人，[text] 是附的一句话，可以空 */
    suspend fun share(uid: String, kind: String, id: String, text: String = "") {
        val pid = Plugins.pidOf(uid)
        if (Plugins.pidOf(id) != pid) throw SourceError("只能发同一个音源的歌和歌单", ErrCode.INVALID)
        once { call(pid, "shareMessage", Plugins.raw(uid), kind, Plugins.raw(id), text.trim().take(MAX_TEXT)) }
    }

    /** 插件请用户发的卡片（一起听邀请这类）：[card] 是什么、怎么发由音源插件认 */
    suspend fun sendCard(uid: String, card: JSONObject) = once { call(Plugins.pidOf(uid), "sendCard", Plugins.raw(uid), card) }

    /** 发图片的第一步：把 [jpeg] 传到平台上，这时还没有发给任何人 */
    @OptIn(kotlin.io.encoding.ExperimentalEncodingApi::class)
    suspend fun uploadImage(uid: String, jpeg: ByteArray, w: Int, h: Int): DmUpload {
        val o = JSONObject().put("base64", kotlin.io.encoding.Base64.encode(jpeg)).put("w", w).put("h", h)
        val ref = call(Plugins.pidOf(uid), "uploadImage", o)?.takeIf { it != JSONObject.NULL } ?: throw SourceError("平台没有收下这张图片")
        return DmUpload(ref)
    }

    /** 第二步：把传好的图发给一个人 */
    suspend fun sendImage(uid: String, up: DmUpload) = once { call(Plugins.pidOf(uid), "sendImage", Plugins.raw(uid), up.ref) }

    /** 只试一次；没等到回应时不知道发没发成，照实说 */
    private suspend fun once(block: suspend () -> Unit) {
        try { block() } catch (e: SourceError) {
            val m = e.message.orEmpty()
            throw if ("超时" in m || "网络错误" in m) SourceError("没收到回应，可能已经发出去了，先看看对话再决定要不要重发", ErrCode.TIMEOUT) else e
        }
    }

    /** 视频消息的播放地址，点开时才问 */
    suspend fun videoUrl(uid: String, id: String): String {
        val pid = Plugins.pidOf(uid)
        return safeUrl(pid, call(pid, "messageVideo", id)?.toString().orEmpty()) ?: throw SourceError("这个视频放不了，到官方 App 里看", ErrCode.NOT_FOUND)
    }

    /** 最近联系的人：插件没有单独的接口就用会话列表里的 */
    suspend fun contacts(pid: String): List<DmPeer> {
        val s = source(pid)
        val own = if (!s.start() || !s.has("messageContacts")) emptyList()
        else runCatching { items(call(pid, "messageContacts")).mapNotNull { peerOf(pid, it) } }.getOrDefault(emptyList())
        return own.ifEmpty { if (s.has("messageThreads")) threads(pid).items.filter { it.folder.isEmpty() }.map { it.peer } else emptyList() }.distinctBy { it.uid }
    }

    // ---------- 未读 ----------
    /** 每个音源有几条没看；只在打开曲库、会话列表时问，不在后台轮询 */
    val unread = mutableStateMapOf<String, Int>()
    /** 在这里看过的会话：看过的最后一条时间。平台那边还没清掉未读时，列表上不再标 */
    private val seen = mutableStateMapOf<String, Long>()
    private val askedAt = HashMap<String, Long>()

    /** 这个会话还剩几条没看；文件夹是里面加起来的 */
    fun left(t: DmThread): Int = if (t.folder.isNotEmpty()) t.inside.sumOf { left(it) } else if ((seen[t.peer.uid] ?: 0L) >= t.time) 0 else t.unread

    /** 看过了和 [uid] 的对话，最后一条是 [time]；[had] 是进来前标着的条数 */
    fun markSeen(uid: String, time: Long, had: Int = 0) {
        if (time <= (seen[uid] ?: 0L)) return
        seen[uid] = time
        val pid = Plugins.pidOf(uid)
        unread[pid]?.let { unread[pid] = (it - had).coerceAtLeast(0) }
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    /** 已经告诉过平台看到哪一条了，和没成过几次 */
    private val told = HashMap<String, Long>()
    private val toldBad = HashMap<String, Int>()
    private val telling = HashSet<String>()

    /**
     * 告诉平台和 [uid] 的对话看到 [time] 这一条了，别的设备上也不再标未读。只在对话开着、内容已经显示出来时调；
     * 离开对话也照样送完。没成不打扰用户，下次读到消息时再试，一个对话最多三次。插件没有 markRead 就什么也不做。
     */
    fun tellRead(uid: String, time: Long) {
        synchronized(told) { if (time <= (told[uid] ?: 0L) || (toldBad[uid] ?: 0) >= MAX_TELL || !telling.add(uid)) return }
        scope.launch {
            val ok = runCatching { source(Plugins.pidOf(uid)).let { s -> if (s.start() && s.has("markRead")) s.call("markRead", Plugins.raw(uid), time) } }.isSuccess
            synchronized(told) { telling -= uid; if (ok) { told[uid] = time; toldBad -= uid } else toldBad[uid] = (toldBad[uid] ?: 0) + 1 }
        }
    }

    /** 顺带刷新未读数，离上次不到三分钟就不问；问不到不打扰用户 */
    suspend fun refreshUnread(pid: String, now: Long = System.currentTimeMillis()) {
        if (now - (askedAt[pid] ?: 0L) < REFRESH_MS) return
        askedAt[pid] = now
        runCatching { threads(pid) }.exceptionOrNull()?.let { if (it is kotlinx.coroutines.CancellationException) { askedAt.remove(pid); throw it } }
    }

    fun reset() {
        Outbox.reset(); unread.clear(); seen.clear(); askedAt.clear()
        synchronized(told) { told.clear(); toldBad.clear() }
    }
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
