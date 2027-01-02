package cc.catsuki.nekoplay

import okhttp3.OkHttpClient
import org.json.JSONArray
import org.json.JSONObject

data class Track(
    val id: String,
    val title: String,
    val artist: String,
    val album: String,
    val durationMs: Long,
    val cover: String?,
    val artists: List<Pair<String, String>> = emptyList(), // (id, 名字)
    val albumId: String = "",
    val src: String? = null, // 本地音乐：文件地址（file:// 或 content://），网易云的歌为 null
    val vip: Boolean = false, // 需要会员 / 付费才能放整首
) {
    val local get() = src != null
    fun toJson() = JSONObject().put("id", id).put("t", title).put("a", artist).put("al", album).put("d", durationMs).put("c", cover ?: "")
        .put("ar", JSONArray(artists.map { JSONArray().put(it.first).put(it.second) })).put("alid", albumId).apply { if (src != null) put("src", src); if (vip) put("v", true) }
    companion object {
        fun fromJson(o: JSONObject) = Track(o.getString("id"), o.optString("t"), o.optString("a"), o.optString("al"), o.optLong("d"), o.optString("c").ifEmpty { null },
            o.optJSONArray("ar")?.let { a -> (0 until a.length()).map { a.getJSONArray(it).let { x ->
                x.getString(0) to x.getString(1) } } } ?: emptyList(), o.optString("alid"), o.optString("src").ifEmpty { null }, o.optBoolean("v"))
    }
}

/**
 * 列表行标识：「序号:ID」。同一个列表里 ID 可能重复（插件返回的结果、加了两次的歌），只用 ID 会让列表崩溃；
 * 序号和 ID 之间必须有分隔符，不然第 1 行 ID 23 和第 12 行 ID 3 拼出来都是「123」（0.7.0「列表偶发崩溃」）
 */
fun rowKey(index: Int, id: String): String = "$index:$id"

data class Artist(val id: String, val name: String, val pic: String?, val brief: String, val songs: Int, val albums: Int, val hot: List<Track>, val followed: Boolean = false)
data class Album(val id: String, val name: String, val pic: String?, val size: Int, val year: String, val artist: String = "")
data class User(val uid: String, val name: String, val avatar: String?, val bg: String?, val signature: String, val level: Int, val listened: Int, val follows: Int, val fans: Int,
    val followed: Boolean = false, val createDays: Int = 0, val listenedLabel: String = "", val listenedUnit: String = "")
/** 自己的会员：名字（黑胶 VIP 等）、会员等级、到期时间（毫秒），没有的项是 0 */
data class VipInfo(val name: String, val level: Int, val expireAt: Long)

/** creator / creatorAvatar：创建者昵称和头像（曲库列表的副信息和封面右下角的小头像），插件不给时为空 */
data class Playlist(
    val id: String, val name: String, val count: Int, val cover: String?, val liked: Boolean = false, val mine: Boolean = true, val desc: String = "",
    val creator: String = "", val creatorAvatar: String? = null,
)
data class Profile(val uid: String, val name: String, val avatar: String)
/**
 * 编辑页用的自己资料。birthday 是毫秒（0 没填），province / city 是行政区划代码，region 是插件给的地区名，
 * createTime 注册时间（毫秒），fields 是能改的那几项（name / signature / gender / birthday / region）
 */
data class ProfileInfo(
    val name: String, val avatar: String?, val signature: String, val gender: Int,
    val uid: String = "", val birthday: Long = 0, val province: Int = 0, val city: Int = 0, val region: String = "",
    val createTime: Long = 0, val level: Int = 0, val ipLocation: String = "",
    val fields: Set<String> = setOf("name", "signature", "gender"),
)
/** 地区选择器的一项：省和它下面的市（直辖市下面是区） */
data class Region(val code: Int, val name: String, val cities: List<Region> = emptyList())
data class Comment(val id: Long, val user: String, val uid: String, val avatar: String?, val content: String, val liked: Int, val time: Long, val reply: String?, val replies: Int = 0,
    val likedByMe: Boolean = false)
data class Mv(val id: String, val name: String, val cover: String?, val artist: String, val durationMs: Long, val plays: Long)
data class Radio(val id: String, val name: String, val pic: String?, val desc: String, val count: Int)
data class LyricData(val lrc: String, val tr: String?, val yrc: String?)
data class UserBrief(val uid: String, val name: String, val avatar: String?, val signature: String)
/** trial：只能放试听片段时给用户看的提示 */
data class Stream(val url: String, val format: String, val kbps: Int, val level: String, val trial: String? = null)
open class SourceError(msg: String, val code: String = ErrCode.FAILED) : Exception(msg)
/** 要的歌手（以后也可以是别的东西）确实不存在：id 无效、已下架，或这个 id 是普通用户 */
class GoneError(msg: String) : SourceError(msg, ErrCode.NOT_FOUND)
/** 关注 / 粉丝列表里的一项：普通用户进用户页，[artist] 为 true 的进歌手页 */
data class FollowItem(val id: String, val name: String, val avatar: String?, val signature: String, val artist: Boolean = false)
/** 关注 / 粉丝的一页：[cursor] 是插件给的下一页游标，原样传回去 */
data class FollowChunk(val items: List<FollowItem>, val more: Boolean, val cursor: Any? = null)

/** 旧名兼容：早期只接一个音源时叫 Ncm / NcmError，现在是所有音源插件的统一调用层 */
@Deprecated("改用 SourceError", ReplaceWith("SourceError"))
typealias NcmError = SourceError
@Deprecated("改用 SourceApi", ReplaceWith("SourceApi"))
typealias Ncm = SourceApi

/**
 * 在线功能的统一入口。本体不带任何音源：这里的每个方法都转给插件——
 * 带 id 的（播放、歌词、歌单、专辑、歌手、评论……）交给 id 所属的插件，
 * 不带 id 的（日推、FM、推荐歌单、账号……）交给提供这个功能的插件（优先主插件，见 Plugins.main）。
 * 名字沿用 SourceApi 是为了少改界面代码；网易云本身也只是一个插件（plugins/netease.js）。
 */
/** 风格日推的一组风格（曲风、情绪…）：tags 是 (id, 名字) */
data class StyleGroup(val id: String, val name: String, val tags: List<Pair<String, String>>)
/** 账号当前选的风格：一组里的几个标签 */
data class StylePick(val group: String, val tags: List<String>)

object SourceApi {
    val http: OkHttpClient = Http.client
    fun init() {}

    /** 音质档位（从低到高），选中的拿不到时依次往下降 */
    val LEVELS = listOf("standard", "higher", "exhigh", "lossless", "hires")
    /** 选择音质时显示的档位名 + 说明（统一按音质分档，不写文件格式，见 AudioQuality） */
    val LEVEL_LABELS: List<String> get() = AudioQuality.NAMES.indices.map { AudioQuality.label(it) }
    fun pic(u: String?): String? = if (u.isNullOrEmpty()) null else u.replace("http:", "https:").substringBefore('?')

    /** 有没有可用的在线插件 */
    val available get() = Plugins.enabledSources.isNotEmpty()
    /** 主插件登录了没有 */
    val loggedIn get() = Plugins.main()?.let { PluginStore.accounts.value.containsKey(it.id) } ?: false

    private suspend fun need(cap: String, what: String): JsSource = Plugins.provider(cap) ?: throw SourceError("没有提供「$what」的插件：到 设置 → 插件 导入", ErrCode.NOT_FOUND)
    private suspend fun browse(cap: String, what: String): JsSource =
        BrowseSource.resolve(cap) ?: throw SourceError("没有提供「$what」的插件：到 设置 → 插件 导入", ErrCode.NOT_FOUND)
    private suspend fun mainCall(fn: String, vararg a: Any?): Any? { val m = Plugins.main() ?: return null; return if (running(m).has(fn)) m.call(fn, *a) else null }
    /** 脚本没跑起来（订阅更新正在替换等）算这次没查成，不能当成没登录、没有内容 */
    private suspend fun running(m: JsSource): JsSource { if (!m.start()) throw SourceError("音源「${m.name}」加载失败", ErrCode.FAILED); return m }
    private fun arr(v: Any?) = Plugins.arr(v)
    private fun tracks(pid: String, v: Any?) = Plugins.tracksOf(pid, v)

    // ---------- 歌曲 ----------
    /** 按 id 取歌曲详情：按插件分组，插件没实现 details 的跳过 */
    suspend fun details(ids: List<String>): List<Track> {
        val by = HashMap<String, Track>()
        ids.filter { Plugins.isPlugin(it) }.groupBy { Plugins.pidOf(it) }.forEach { (pid, l) ->
            val s = Plugins.get(pid)?.takeIf { Plugins.on(pid) && it.start() && it.has("details") } ?: return@forEach
            runCatching { tracks(pid, s.call("details", JSONArray(l.map { Plugins.raw(it) }))) }.getOrNull()?.forEach { by[it.id] = it }
        }
        return ids.mapNotNull { by[it] }
    }
    suspend fun stream(id: String, quality: Int): Stream = Plugins.stream(id, quality)
    suspend fun lyric(id: String): Pair<String, String?> = Plugins.lyric(id).let { it.lrc to it.tr }
    suspend fun lyricFull(id: String): LyricData = Plugins.lyric(id)
    suspend fun lyricRaw(id: String): LyricData = Plugins.lyricRaw(id)
    suspend fun like(id: String, like: Boolean) = Plugins.like(id, like)

    // ---------- 账号 ----------
    suspend fun profile(): Profile? {
        val m = Plugins.main() ?: return null
        val a = (if (running(m).has("account")) m.call("account") else null) as? JSONObject ?: return null
        return Profile(Plugins.wrap(m.id, a.opt("uid") ?: a.optString("name")), a.optString("name"), a.optString("avatar").takeIf { it.isNotEmpty() && it != "null" } ?: "")
    }
    suspend fun uid(): String = profile()?.uid ?: throw SourceError("请先登录", ErrCode.LOGIN)
    /** 主插件账号下的歌单，第一个是「我喜欢」 */
    suspend fun playlists(): List<Playlist> { val m = Plugins.main() ?: throw SourceError("请先导入插件", ErrCode.NOT_FOUND); return Plugins.myPlaylists(m.id).sortedByDescending { it.liked } }
    suspend fun logout() { runCatching { mainCall("logout") }; Plugins.main()?.id?.let { PluginStore.drop(it).join() }; PluginStore.refresh().join() }
    // ---------- 歌单 / 专辑 / 歌手 / 用户 ----------
    suspend fun playlistTracks(id: String): List<Track> = Plugins.playlistTracks(id)
    suspend fun album(id: String): Pair<Album, List<Track>> = Plugins.album(id)
    suspend fun artist(id: String): Artist = Plugins.artist(id)
    suspend fun artistAlbums(id: String): List<Album> = artistAlbumsPage(id, 0, 60).first
    /** 歌手的专辑分页 → (这一页, 还有没有更多) */
    suspend fun artistAlbumsPage(id: String, offset: Int, limit: Int = 60): Pair<List<Album>, Boolean> {
        val r = Plugins.callFor(id, "artistAlbums", Plugins.raw(id), offset, limit) as? JSONObject ?: return emptyList<Album>() to false
        return arr(r.opt("items")).map { Plugins.album(Plugins.pidOf(id), it) } to r.optBoolean("more")
    }
    suspend fun user(uid: String): User = (Plugins.callFor(uid, "user", Plugins.raw(uid)) as? JSONObject)?.let { Plugins.userOf(Plugins.pidOf(uid), it) }
        ?: throw SourceError("这个音源没有用户主页", ErrCode.UNSUPPORTED)
    /** 自己的资料（编辑页用）：昵称、头像、签名、性别（0 保密 / 1 男 / 2 女），插件给了的话还有生日、地区等 */
    suspend fun profileInfo(uid: String): ProfileInfo? {
        val o = Plugins.callFor(uid, "profileInfo") as? JSONObject ?: return null
        fun str(k: String) = o.optString(k).takeIf { it.isNotEmpty() && it != "null" } ?: ""
        val fields = o.optJSONArray("fields")?.let { a -> (0 until a.length()).map { a.optString(it) }.toSet() }
        return ProfileInfo(
            str("name"), str("avatar").ifEmpty { null }, str("signature"), o.optInt("gender"),
            uid = str("uid"), birthday = o.optLong("birthday"), province = o.optInt("province"), city = o.optInt("city"),
            region = str("region"), createTime = o.optLong("createTime"), level = o.optInt("level"), ipLocation = str("ipLocation"),
            fields = fields ?: setOf("name", "signature", "gender"),
        )
    }
    /** 地区选择器的省市表；插件没有就是空的 */
    suspend fun regions(uid: String): List<Region> {
        fun of(o: JSONObject?): Region? = o?.let { r ->
            Region(r.optString("code").toIntOrNull() ?: return null, r.optString("name"), arr(r.opt("cities")).mapNotNull { of(it) })
        }
        return arr(Plugins.callFor(uid, "regions")).mapNotNull { of(it) }
    }
    /** 某个音源当前登录的账号（曲库个人资料切到非主音源时用）；没登录是 null */
    suspend fun accountOf(pid: String): Profile? {
        val s = Plugins.get(pid) ?: return null
        val a = (if (s.start() && s.has("account")) s.call("account") else null) as? JSONObject ?: return null
        return Profile(Plugins.wrap(pid, a.opt("uid") ?: a.optString("name")), a.optString("name"), a.optString("avatar").takeIf { it.isNotEmpty() && it != "null" } ?: "")
    }
    /** 自己的会员信息；不是会员或插件没实现时是 null */
    suspend fun vipInfo(uid: String): VipInfo? {
        val o = Plugins.callFor(uid, "vipInfo") as? JSONObject ?: return null
        val name = o.optString("name").takeIf { it.isNotBlank() && it != "null" } ?: return null
        return VipInfo(name, o.optInt("level"), o.optLong("expireAt"))
    }
    /** 改资料：只传这次改的那几项（name / signature / gender / birthday / province + city），没传的插件照原样保留 */
    suspend fun updateProfile(uid: String, change: Map<String, Any>) {
        val o = JSONObject(); change.forEach { (k, v) -> o.put(k, v) }
        Plugins.callFor(uid, "updateProfile", o) ?: throw SourceError("这个音源不支持改资料", ErrCode.UNSUPPORTED)
    }
    /** 换头像：jpg 图片的 base64 */
    suspend fun avatarUpload(uid: String, jpegBase64: String) {
        Plugins.callFor(uid, "avatarUpload", jpegBase64) ?: throw SourceError("这个音源不支持换头像", ErrCode.UNSUPPORTED)
    }
    suspend fun userPlaylists(uid: String): List<Playlist> = arr(Plugins.callFor(uid, "userPlaylists", Plugins.raw(uid))).map { Plugins.playlist(Plugins.pidOf(uid), it) }
    /** 用户的关注（[fans] 为 false）或粉丝（true）分页；插件没有 userFollows / userFans 时报不支持 */
    suspend fun userFollows(uid: String, fans: Boolean, offset: Int, limit: Int = 30, cursor: Any? = null): FollowChunk {
        val fn = if (fans) "userFans" else "userFollows"
        val r = Plugins.callFor(uid, fn, Plugins.raw(uid), offset, limit, cursor) ?: run {
            if (Plugins.ofOrNull(uid)?.has(fn) == true) return FollowChunk(emptyList(), false)
            throw SourceError(if (fans) "这个音源没有粉丝列表" else "这个音源没有关注列表", ErrCode.UNSUPPORTED)
        }
        val pid = Plugins.pidOf(uid)
        return when (r) {
            is JSONObject -> FollowChunk(arr(r.opt("items")).map { Plugins.followOf(pid, it) }.filter { it.id.isNotEmpty() }, r.optBoolean("more"), r.opt("cursor")?.takeIf { it != JSONObject.NULL })
            else -> FollowChunk(arr(r).map { Plugins.followOf(pid, it) }.filter { it.id.isNotEmpty() }, false)
        }
    }

    // ---------- 发现（支持在发现页手动切换音源；未切换时沿用主插件优先） ----------
    private suspend fun listFrom(cap: String, what: String, vararg a: Any?): Pair<String, Any?> { val s = need(cap, what); return s.id to s.call(cap, *a) }
    private suspend fun browseList(cap: String, what: String, vararg a: Any?): Pair<String, Any?> {
        val s = browse(cap, what)
        return s.id to s.call(cap, *a)
    }
    suspend fun daily(): List<Track> = listFrom("daily", "每日推荐").let { (p, v) -> tracks(p, v) }
    /** 私人 FM：插件给了电台模式（fmModes）时，把选中的模式 id 传给 fm(mode)；没选或插件没有模式就照旧调 fm() */
    suspend fun fm(): List<Track> {
        val s = need("fm", "私人 FM")
        val mode = FmModes.selected(s.id)?.takeIf { s.has("fmModes") }
        return tracks(s.id, if (mode != null) s.call("fm", mode) else s.call("fm"))
    }
    /** 提供私人 FM 的插件有哪些电台模式：[{id, name}]，插件没实现 fmModes 就是空的 */
    suspend fun fmModes(): Pair<String, List<FmMode>>? {
        val s = Plugins.provider("fm") ?: return null
        if (!s.has("fmModes")) return s.id to emptyList()
        val l = arr(runCatching { s.call("fmModes") }.getOrNull()).map { j -> FmMode(j.optString("id"), j.optString("name"), j.optString("desc")) }
            .filter { it.id.isNotEmpty() && it.name.isNotEmpty() }.distinctBy { it.id }
        return s.id to l
    }
    suspend fun fmTrash(id: String) { Plugins.callFor(id, "fmTrash", Plugins.raw(id)) }
    suspend fun toplists(): List<Playlist> = browseList("toplists", "排行榜").let { (p, v) -> arr(v).map { Plugins.playlist(p, it) } }
    suspend fun recPlaylists(): List<Playlist> = browseList("recPlaylists", "推荐歌单").let { (p, v) -> arr(v).map { Plugins.playlist(p, it) } }
    suspend fun categories(): List<String> = (browse("categories", "歌单分类").call("categories") as? JSONArray)?.let { a -> (0 until a.length()).map { a.optString(it) } } ?: emptyList()
    suspend fun square(cat: String, offset: Int): Pair<List<Playlist>, Boolean> {
        val s = browse("square", "歌单广场"); val r = s.call("square", cat, offset) as? JSONObject ?: JSONObject()
        return arr(r.opt("items")).map { Plugins.playlist(s.id, it) } to r.optBoolean("more")
    }
    /** 新碟：ALL / ZH / EA / KR / JP */
    suspend fun newAlbums(area: String, offset: Int): List<Album> = browseList("newAlbums", "新碟", area, offset).let { (p, v) -> arr(v).map { Plugins.album(p, it) } }
    /** 新歌速递：0 全部 / 7 华语 / 96 欧美 / 8 日本 / 16 韩国 */
    suspend fun newSongs(area: Int): List<Track> = browseList("newSongs", "新歌速递", area).let { (p, v) -> tracks(p, v) }
    suspend fun historyDates(): List<String> = (need("historyDates", "历史日推").call("historyDates") as? JSONArray)?.let { a -> (0 until a.length()).map { a.optString(it) } } ?: emptyList()
    suspend fun historySongs(date: String): List<Track> = listFrom("historySongs", "历史日推", date).let { (p, v) -> tracks(p, v) }
    // 风格日推：主插件把风格分成几组（曲风、情绪、场景…），一次只能选同一组里的几个标签，选择存在账号上
    suspend fun dailyStyles(): List<StyleGroup> =
        arr(need("dailyStyleSongs", "风格日推").call("dailyStyles")).map(::styleGroup).filter { it.id.isNotEmpty() && it.tags.isNotEmpty() }
    suspend fun dailyStyleSongs(): Pair<List<Track>, StylePick?> {
        val s = need("dailyStyleSongs", "风格日推"); val r = s.call("dailyStyleSongs") as? JSONObject ?: JSONObject()
        val pick = r.optJSONObject("picked")?.let { o -> StylePick(o.optString("group"), o.optJSONArray("tags")?.let { a -> (0 until a.length()).map { a.optString(it) } }.orEmpty()) }
        return tracks(s.id, r) to pick?.takeIf { it.group.isNotEmpty() && it.tags.isNotEmpty() }
    }
    suspend fun setDailyStyle(group: String, tags: List<String>) { need("dailyStyleSongs", "风格日推").call("setDailyStyle", group, JSONArray(tags)) }
    private fun styleGroup(o: JSONObject) = StyleGroup(o.optString("id"), o.optString("name"), arr(o.opt("tags")).map { it.optString("id") to it.optString("name") }.filter { it.first.isNotEmpty() })
    /** 心动模式：从歌单（一般是「我喜欢」）里以 [seed] 为起点挑歌，夹着相似推荐 */
    suspend fun heartbeat(seed: String, playlist: String): List<Track> = heartbeatWithRec(seed, playlist).first
    /** 同上，另外给出哪些是推荐进来的（不在歌单里，插件在曲目上标 rec: true） */
    suspend fun heartbeatWithRec(seed: String, playlist: String): Pair<List<Track>, Set<String>> {
        val s = Plugins.ofOrNull(seed)?.takeIf { it.start() && it.has("heartbeat") } ?: throw SourceError("当前音源不支持心动模式", ErrCode.UNSUPPORTED)
        val v = s.call("heartbeat", Plugins.raw(seed), Plugins.raw(playlist))
        val l = tracks(s.id, v)
        val rec = arr(v).mapIndexedNotNull { i, o -> if (o.optBoolean("rec")) l.getOrNull(i)?.id else null }.toSet()
        return l to rec
    }
    suspend fun simiSongs(id: String): List<Track> = tracks(Plugins.pidOf(id), Plugins.callFor(id, "simiSongs", Plugins.raw(id)))
    suspend fun simiArtists(id: String): List<Artist> = arr(Plugins.callFor(id, "simiArtists", Plugins.raw(id))).map { Plugins.artistOf(Plugins.pidOf(id), it) }
    /** 歌曲百科（曲风、语种、BPM、获奖、简介…）；音源没实现 songWiki 时返回 null */
    suspend fun songWiki(id: String): SongWiki? {
        val r = Plugins.callFor(id, "songWiki", Plugins.raw(id)) as? JSONObject ?: return null
        val entries = arr(r.opt("items")).mapNotNull { o ->
            val title = o.optString("title").trim().take(40)
            val vs = o.optJSONArray("values")?.let { a -> (0 until a.length()).map { a.optString(it).trim() } }.orEmpty().filter { it.isNotEmpty() && it != "null" }.take(30)
            val text = o.optString("text").trim().takeIf { it != "null" }.orEmpty().take(4000)
            if (title.isEmpty() || (vs.isEmpty() && text.isEmpty())) null else WikiEntry(title, vs, text)
        }
        val url = r.optString("url").takeIf { it.startsWith("https://") || it.startsWith("http://") }
        return SongWiki(entries, url)
    }
    fun hasSongWiki(id: String): Boolean = Plugins.ofOrNull(id)?.has("songWiki") == true
    suspend fun simiPlaylists(songId: String): List<Playlist> = arr(Plugins.callFor(songId, "simiPlaylists", Plugins.raw(songId))).map { Plugins.playlist(Plugins.pidOf(songId), it) }

    // ---------- 搜索（搜索页用当前选的来源；这里给联想词和热搜） ----------
    private suspend fun searchPlugin(cap: String): JsSource? = SearchSource.plugin?.let { Plugins.get(it) }?.takeIf { it.start() && it.has(cap) } ?: Plugins.provider(cap)
    suspend fun suggest(q: String): List<String> = (searchPlugin("suggest")?.call("suggest", q) as? JSONArray)?.let { a -> (0 until a.length()).map { a.optString(it) } } ?: emptyList()
    suspend fun hotSearch(): List<String> = (searchPlugin("hotSearch")?.call("hotSearch") as? JSONArray)?.let { a -> (0 until a.length()).map { a.optString(it) } } ?: emptyList()
    /** 默认搜索建议词（展示词 to 实际搜索词），音源未实现时返回 null */
    suspend fun defaultSearchKeyword(): Pair<String, String>? {
        val o = searchPlugin("defaultSearchKeyword")?.call("defaultSearchKeyword") as? JSONObject ?: return null
        val show = o.optString("show").trim()
        val kw = o.optString("keyword").trim().ifEmpty { show }
        return if (show.isNotEmpty() || kw.isNotEmpty()) show.ifEmpty { kw } to kw else null
    }
    /** 播客声音搜索（对应网易云 9.6.48 searchVoices） */
    suspend fun searchVoices(pid: String, q: String, page: Int = 1): List<Radio> {
        val s = Plugins.get(pid)?.takeIf { Plugins.on(pid) && it.start() && it.has("searchVoices") } ?: return emptyList()
        return arr(s.call("searchVoices", q, page)).map { Plugins.radioOf(pid, it) }
    }

    // ---------- 评论 ----------
    /** 歌曲评论：hot=true 热门，false 最新 → (评论, 总数) */
    suspend fun comments(id: String, hot: Boolean, offset: Int, before: Long = 0): Pair<List<Comment>, Int> {
        val r = Plugins.callFor(id, "comments", Plugins.raw(id), hot, offset, before) as? JSONObject ?: return emptyList<Comment>() to 0
        return arr(r.opt("items")).map { Plugins.commentOf(Plugins.pidOf(id), it) } to r.optInt("total")
    }
    /** 楼层回复 → (回复, 下一页游标，-1 = 没有更多) */
    suspend fun commentFloor(songId: String, parent: Long, cursor: Long = -1): Pair<List<Comment>, Long> {
        val r = Plugins.callFor(songId, "commentFloor", Plugins.raw(songId), parent, cursor) as? JSONObject ?: return emptyList<Comment>() to -1
        return arr(r.opt("items")).map { Plugins.commentOf(Plugins.pidOf(songId), it) } to r.optLong("next", -1)
    }
    suspend fun commentLike(songId: String, cid: Long, on: Boolean) { Plugins.callFor(songId, "commentLike", Plugins.raw(songId), cid, on) }
    /** 发评论；replyTo 不为空时是回复某条评论 */
    suspend fun commentPost(songId: String, content: String, replyTo: Long?) {
        Plugins.callFor(songId, "commentPost", Plugins.raw(songId), content, replyTo) ?: throw SourceError("这个音源不支持评论", ErrCode.UNSUPPORTED)
    }

    // ---------- 歌单管理 / 收藏关注 ----------
    suspend fun createPlaylist(name: String, private: Boolean): String {
        val m = Plugins.provider("createPlaylist") ?: throw SourceError("当前插件不支持建歌单", ErrCode.UNSUPPORTED)
        return Plugins.wrap(m.id, m.call("createPlaylist", name, private))
    }
    suspend fun deletePlaylist(id: String) { Plugins.callFor(id, "deletePlaylist", Plugins.raw(id)); PlaylistTrash.forget(id) }
    /** 自建歌单的名称、封面、简介（编辑页用） */
    suspend fun playlistInfo(id: String): PlaylistInfo? {
        val o = Plugins.callFor(id, "playlistInfo", Plugins.raw(id)) as? JSONObject ?: return null
        return PlaylistInfo(o.optString("name"), o.optString("cover").ifEmpty { null }, o.optString("desc"))
    }
    /** 改歌单名称和简介 */
    suspend fun updatePlaylist(id: String, name: String, desc: String) {
        Plugins.callFor(id, "updatePlaylist", Plugins.raw(id), JSONObject().put("name", name).put("desc", desc))
    }
    /** 换歌单封面：jpg 图片的 base64 */
    suspend fun playlistCover(id: String, jpegBase64: String) { Plugins.callFor(id, "playlistCover", Plugins.raw(id), jpegBase64) }
    /** 把歌单曲目顺序同步到账号：ids 是完整的新顺序 */
    suspend fun reorderPlaylist(pid: String, ids: List<String>) {
        Plugins.callFor(pid, "reorderPlaylist", Plugins.raw(pid), JSONArray(ids.filter { Plugins.pidOf(it) == Plugins.pidOf(pid) }.map { Plugins.raw(it) }))
    }
    /** 往歌单加 / 删歌：op = add / del */
    suspend fun playlistTracks(pid: String, op: String, ids: List<String>) {
        // 刚从这张歌单删掉、还没同步的歌又加回来：取消那次删除就行
        val rest = if (op == "add") PlaylistTrash.beforeAdd(pid, ids) else ids
        if (rest.isEmpty() && ids.isNotEmpty()) return
        Plugins.callFor(pid, "editPlaylist", Plugins.raw(pid), op, JSONArray(rest.filter { Plugins.pidOf(it) == Plugins.pidOf(pid) }.map { Plugins.raw(it) }))
            ?: throw SourceError("这个歌单不支持修改", ErrCode.UNSUPPORTED)
    }
    suspend fun subscribePlaylist(id: String, sub: Boolean) { Plugins.callFor(id, "subscribePlaylist", Plugins.raw(id), sub) }
    suspend fun playlistSubscribed(id: String): Boolean = Plugins.callFor(id, "playlistSubscribed", Plugins.raw(id)) == true
    suspend fun followArtist(id: String, on: Boolean) { Plugins.callFor(id, "followArtist", Plugins.raw(id), on) }
    suspend fun followUser(uid: String, on: Boolean) { Plugins.callFor(uid, "followUser", Plugins.raw(uid), on) }
    suspend fun subAlbum(id: String, on: Boolean) { Plugins.callFor(id, "subAlbum", Plugins.raw(id), on) }
    suspend fun subAlbums(): List<Album> { val m = Plugins.main() ?: return emptyList(); return arr(mainCall("subAlbums")).map { Plugins.album(m.id, it) } }
    suspend fun subArtists(): List<Artist> { val m = Plugins.main() ?: return emptyList(); return arr(mainCall("subArtists")).map { Plugins.artistOf(m.id, it) } }
    /** 听歌排行：week=true 最近一周，false 所有时间 → (歌, 次数或分数) */
    suspend fun playRecord(uid: String, week: Boolean): List<Pair<Track, Int>> {
        val pid = Plugins.pidOf(uid)
        return arr(Plugins.callFor(uid, "playRecord", Plugins.raw(uid), week)).map { Plugins.track(pid, it.optJSONObject("track") ?: JSONObject()) to it.optInt("count") }
    }
    /** → (今天是否已签到, 提示文字) */
    suspend fun signin(): Pair<Boolean, String> { val r = mainCall("signin") as? JSONObject ?: return false to "当前插件没有签到"; return r.optBoolean("done") to r.optString("message") }
    suspend fun scrobbleStart(id: String) = runCatching { Plugins.callFor(id, "scrobbleStart", Plugins.raw(id)) }
    suspend fun scrobble(id: String, seconds: Long) = runCatching { Plugins.callFor(id, "scrobble", Plugins.raw(id), seconds) }
    /** 账号里的最近播放（手机、电脑、网页上听过的都算），新的在前；[pid] 是音源插件 id */
    suspend fun recentPlays(pid: String, limit: Int = 300): List<RecentEntry> {
        val s = Plugins.get(pid)?.takeIf { Plugins.on(pid) && it.start() && it.has("recentPlays") } ?: throw SourceError("这个音源没有最近播放", ErrCode.UNSUPPORTED)
        return arr(s.call("recentPlays", limit)).map { o ->
            // day 由 [accountRecent] 按本机时区补上，这里不碰 Store
            RecentEntry(Plugins.track(pid, o), o.optLong("playedAt"), device = o.optString("device").takeIf { it != "null" }.orEmpty().take(20))
        }.sortedByDescending { it.playedAt }
    }
    /** 副歌起止；音源没有这个功能时是空的 */
    suspend fun songChorus(id: String): List<ChorusSpan> {
        if (Plugins.ofOrNull(id)?.has("songChorus") != true) return emptyList()
        return arr(Plugins.callFor(id, "songChorus", Plugins.raw(id))).mapNotNull { o ->
            val a = o.optLong("start", -1)
            if (a < 0) null else ChorusSpan(a, maxOf(a, o.optLong("end")))
        }.sortedBy { it.start }.take(8)
    }
    /** 动态封面的视频地址；这首歌没有、音源不支持时是 null */
    suspend fun dynamicCover(id: String): String? {
        val o = Plugins.callFor(id, "dynamicCover", Plugins.raw(id)) as? JSONObject ?: return null
        return o.optString("url").takeIf { it.startsWith("https://", ignoreCase = true) }
    }
    /** 云盘：自己上传的歌 */
    suspend fun cloud(): List<Track> { val m = Plugins.main() ?: return emptyList(); return tracks(m.id, mainCall("cloud")) }

    // ---------- MV / 电台 ----------
    suspend fun artistMvs(id: String): List<Mv> = arr(Plugins.callFor(id, "artistMvs", Plugins.raw(id))).map { Plugins.mvOf(Plugins.pidOf(id), it) }
    suspend fun recMvs(): List<Mv> = browseList("recMvs", "推荐 MV").let { (p, v) -> arr(v).map { Plugins.mvOf(p, it) } }
    suspend fun topMvs(): List<Mv> = browseList("topMvs", "MV 排行").let { (p, v) -> arr(v).map { Plugins.mvOf(p, it) } }
    suspend fun mvUrl(id: String): String = Plugins.callFor(id, "mvUrl", Plugins.raw(id))?.toString() ?: throw SourceError("拿不到 MV 地址", ErrCode.NOT_FOUND)
    suspend fun hotRadios(offset: Int): List<Radio> = browseList("hotRadios", "播客电台", offset).let { (p, v) -> arr(v).map { Plugins.radioOf(p, it) } }
    /** 电台节目：每期节目背后是一首「歌」 */
    suspend fun radioPrograms(rid: String): List<Track> = tracks(Plugins.pidOf(rid), Plugins.callFor(rid, "radioPrograms", Plugins.raw(rid)))

    // ---------- 9.6.48 扩展能力：批量权限预检 / 共享歌单协作 / 播客倍速同步 ----------
    /** 批量查询曲目音质与播放权限（按所在音源插件分组调用） */
    suspend fun songPrivileges(ids: List<String>): Map<String, SongPrivilege> {
        val out = LinkedHashMap<String, SongPrivilege>()
        ids.filter { Plugins.isPlugin(it) }.groupBy { Plugins.pidOf(it) }.forEach { (pid, group) ->
            val s = Plugins.get(pid)?.takeIf { Plugins.on(pid) && it.start() && it.has("songPrivileges") } ?: return@forEach
            val rawIds = JSONArray(group.map { Plugins.raw(it) })
            arr(s.call("songPrivileges", rawIds)).forEach { o ->
                val rawId = o.optString("id").ifEmpty { o.optLong("id").takeIf { it > 0 }?.toString().orEmpty() }
                if (rawId.isEmpty()) return@forEach
                val fullId = Plugins.wrap(pid, rawId)
                out[fullId] = SongPrivilege(
                    id = fullId,
                    fee = o.optInt("fee"),
                    st = o.optInt("st"),
                    maxBr = o.optInt("maxbr"),
                    playMaxLevel = o.optString("playMaxLevel"),
                    downloadMaxLevel = o.optString("downloadMaxLevel"),
                    playable = o.optBoolean("playable", true),
                )
            }
        }
        return out
    }

    /** 共享歌单协作者列表 */
    suspend fun sharedPlaylistContributors(id: String): List<UserBrief> {
        val pid = Plugins.pidOf(id)
        return arr(Plugins.callFor(id, "sharedPlaylistContributors", Plugins.raw(id))).map { Plugins.userBriefOf(pid, it) }
    }

    /** 邀请协作者加入共享歌单 */
    suspend fun sharedPlaylistInvite(id: String, userIds: List<String>) {
        val raw = JSONArray(userIds.map { Plugins.raw(it) }.filter { it.isNotBlank() })
        Plugins.callFor(id, "sharedPlaylistInvite", Plugins.raw(id), raw)
            ?: throw SourceError("这个音源不支持共享歌单邀请", ErrCode.UNSUPPORTED)
    }

    /** 退出共享歌单 */
    suspend fun sharedPlaylistQuit(id: String) {
        Plugins.callFor(id, "sharedPlaylistQuit", Plugins.raw(id))
            ?: throw SourceError("这个音源不支持退出共享歌单", ErrCode.UNSUPPORTED)
    }

    /** 读取指定音源插件保存的播客播放倍速；不支持时返回 null */
    suspend fun podcastSpeed(pid: String): Float? {
        val s = Plugins.get(pid)?.takeIf { Plugins.on(pid) && it.start() && it.has("podcastSpeed") } ?: return null
        return (s.call("podcastSpeed") as? Number)?.toFloat()?.takeIf { it.isFinite() && it > 0f }
    }

    /** 将播客播放倍速同步回指定音源插件 */
    suspend fun setPodcastSpeed(pid: String, speed: Float): Float? {
        val s = Plugins.get(pid)?.takeIf { Plugins.on(pid) && it.start() && it.has("setPodcastSpeed") } ?: return null
        return (s.call("setPodcastSpeed", speed.toDouble()) as? Number)?.toFloat()
    }
}

/** 曲目批量音质与版权权限预检结果 */
data class SongPrivilege(
    val id: String,
    val fee: Int = 0,
    val st: Int = 0,
    val maxBr: Int = 0,
    val playMaxLevel: String = "",
    val downloadMaxLevel: String = "",
    val playable: Boolean = true,
)

/** 歌曲百科的一项：标题 + 若干短值（标签、语种…）或一段长文字（简介） */
class PlaylistInfo(val name: String, val cover: String?, val desc: String)

class WikiEntry(val title: String, val values: List<String>, val text: String)
class SongWiki(val entries: List<WikiEntry>, val url: String?)
