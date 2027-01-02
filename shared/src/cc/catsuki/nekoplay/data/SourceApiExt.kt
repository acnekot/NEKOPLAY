package cc.catsuki.nekoplay

import org.json.JSONArray
import org.json.JSONObject

/**
 * SourceApi 的 9.6.48 扩展能力封装：独立歌词搜索、精品歌单、MV 筛选、近期热评/音乐人评论、
 * 专辑/歌单/播客播放记录、播客与节目详情、声音收藏、一起听统计与表情。
 */
suspend fun SourceApi.searchLyric(pid: String, q: String, page: Int = 1): List<Track> {
    val s = Plugins.get(pid)?.takeIf { Plugins.on(pid) && it.start() } ?: return emptyList()
    if (s.has("searchLyric")) return Plugins.tracksOf(pid, s.call("searchLyric", q, page))
    @Suppress("UNCHECKED_CAST")
    return Plugins.search(pid, q, "lyric", page) as? List<Track> ?: emptyList()
}

suspend fun SourceApi.highqualityTags(): List<String> {
    val s = BrowseSource.resolve("highqualityTags") ?: return emptyList()
    val a = s.call("highqualityTags") as? JSONArray ?: return emptyList()
    return (0 until a.length()).map { a.optString(it) }.filter { it.isNotEmpty() }
}

suspend fun SourceApi.highqualityPlaylists(
    cat: String = "全部",
    limit: Int = 30,
    before: Long = 0L,
): Triple<List<Playlist>, Boolean, Long> {
    val s = BrowseSource.resolve("highqualityPlaylists") ?: return Triple(emptyList(), false, 0L)
    val r = s.call("highqualityPlaylists", cat, limit, before) as? JSONObject ?: return Triple(emptyList(), false, 0L)
    val items = Plugins.arr(r.opt("items")).map { Plugins.playlist(s.id, it) }
    return Triple(items, r.optBoolean("more"), r.optLong("lasttime", 0L))
}

suspend fun SourceApi.mvAll(
    area: String = "全部",
    type: String = "全部",
    order: String = "上升最快",
    offset: Int = 0,
    limit: Int = 30,
): Pair<List<Mv>, Boolean> {
    val s = BrowseSource.resolve("mvAll") ?: return emptyList<Mv>() to false
    val r = s.call("mvAll", area, type, order, offset, limit) as? JSONObject ?: return emptyList<Mv>() to false
    return Plugins.arr(r.opt("items")).map { Plugins.mvOf(s.id, it) } to r.optBoolean("more")
}

suspend fun SourceApi.mvFirst(area: String = "", limit: Int = 30): List<Mv> {
    val s = BrowseSource.resolve("mvFirst") ?: return emptyList()
    return Plugins.arr(s.call("mvFirst", area, limit)).map { Plugins.mvOf(s.id, it) }
}

suspend fun SourceApi.mvExclusive(offset: Int = 0, limit: Int = 30): Pair<List<Mv>, Boolean> {
    val s = BrowseSource.resolve("mvExclusive") ?: return emptyList<Mv>() to false
    val r = s.call("mvExclusive", offset, limit) as? JSONObject ?: return emptyList<Mv>() to false
    return Plugins.arr(r.opt("items")).map { Plugins.mvOf(s.id, it) } to r.optBoolean("more")
}

suspend fun SourceApi.recentHotComments(songId: String, limit: Int = 20): List<Comment> {
    val pid = Plugins.pidOfOrNull(songId) ?: return emptyList()
    val r = Plugins.callFor(songId, "recentHotComments", Plugins.raw(songId), limit)
    return Plugins.arr(r).map { Plugins.commentOf(pid, it) }
}

suspend fun SourceApi.musicianComments(songId: String, limit: Int = 20): List<Comment> {
    val pid = Plugins.pidOfOrNull(songId) ?: return emptyList()
    val r = Plugins.callFor(songId, "musicianComments", Plugins.raw(songId), limit)
    return Plugins.arr(r).map { Plugins.commentOf(pid, it) }
}

suspend fun SourceApi.recentAlbums(pid: String, limit: Int = 50): List<Album> {
    val s = Plugins.get(pid)?.takeIf { Plugins.on(pid) && it.start() && it.has("recentAlbums") } ?: return emptyList()
    return Plugins.arr(s.call("recentAlbums", limit)).map { Plugins.album(pid, it) }
}

suspend fun SourceApi.recentPlaylists(pid: String, limit: Int = 50): List<Playlist> {
    val s = Plugins.get(pid)?.takeIf { Plugins.on(pid) && it.start() && it.has("recentPlaylists") } ?: return emptyList()
    return Plugins.arr(s.call("recentPlaylists", limit)).map { Plugins.playlist(pid, it) }
}

suspend fun SourceApi.recentRadios(pid: String, limit: Int = 50): List<Radio> {
    val s = Plugins.get(pid)?.takeIf { Plugins.on(pid) && it.start() && it.has("recentRadios") } ?: return emptyList()
    return Plugins.arr(s.call("recentRadios", limit)).map { Plugins.radioOf(pid, it) }
}

suspend fun SourceApi.radioDetail(rid: String): Radio? {
    val pid = Plugins.pidOfOrNull(rid) ?: return null
    val o = Plugins.callFor(rid, "radioDetail", Plugins.raw(rid)) as? JSONObject ?: return null
    return Plugins.radioOf(pid, o)
}

suspend fun SourceApi.programDetail(id: String): Track? {
    val pid = Plugins.pidOfOrNull(id) ?: return null
    val o = Plugins.callFor(id, "programDetail", Plugins.raw(id)) as? JSONObject ?: return null
    return Plugins.track(pid, o)
}

suspend fun SourceApi.collectVoice(id: String, on: Boolean) {
    Plugins.callFor(id, "collectVoice", Plugins.raw(id), on)
        ?: throw SourceError("这个音源不支持收藏声音", ErrCode.UNSUPPORTED)
}

suspend fun SourceApi.togetherStats(pid: String, roomId: String): Pair<Long, Int>? {
    val s = Plugins.get(pid)?.takeIf { Plugins.on(pid) && it.start() && it.has("togetherStats") } ?: return null
    val o = s.call("togetherStats", roomId) as? JSONObject ?: return null
    return o.optLong("duration", 0L) to o.optInt("count", 0)
}

suspend fun SourceApi.togetherEmoticons(pid: String): List<String> {
    val s = Plugins.get(pid)?.takeIf { Plugins.on(pid) && it.start() && it.has("togetherEmoticons") } ?: return emptyList()
    val a = s.call("togetherEmoticons") as? JSONArray ?: return emptyList()
    return (0 until a.length()).mapNotNull { i ->
        val v = a.opt(i)
        when (v) {
            is JSONObject -> v.optString("name").ifEmpty { v.optString("text") }.ifEmpty { v.optString("id") }
            else -> v?.toString()
        }?.takeIf { it.isNotEmpty() && it != "null" }
    }
}
