package cc.catsuki.nekoplay

import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject

/** 一轨的歌名和歌手 */
data class CdSong(val title: String, val artist: String)

/**
 * 一张 CD 的专辑信息。[from]：musicbrainz（按光盘 ID 查到）/ cdtext（盘里刻的）；
 * [tracks] 的键是 CD 上的轨号，没查到的轨不在里面。
 */
data class CdAlbum(val title: String, val artist: String, val tracks: Map<Int, CdSong>, val cover: String? = null, val from: String = "", val year: String = "") {
    fun toJson(): JSONObject = JSONObject().put("t", title).put("a", artist).put("c", cover ?: "").put("f", from).put("y", year)
        .put("tr", JSONArray(tracks.entries.sortedBy { it.key }.map { (n, s) -> JSONArray().put(n).put(s.title).put(s.artist) }))

    companion object {
        fun fromJson(o: JSONObject) = CdAlbum(
            o.optString("t"), o.optString("a"),
            o.optJSONArray("tr")?.let { a -> (0 until a.length()).associate { a.getJSONArray(it).let { x -> x.getInt(0) to CdSong(x.optString(1), x.optString(2)) } } }.orEmpty(),
            o.optString("c").ifEmpty { null }, o.optString("f"), o.optString("y"),
        )
    }
}

/**
 * CD 的专辑信息、封面：
 * 1. 按 MusicBrainz 光盘 ID 查（查不到时按 TOC 模糊匹配同一张专辑的其他版本），封面来自 Cover Art Archive；
 * 2. 查不到就用盘里刻的 CD-Text；
 * 3. 有了专辑名但没封面时，到已启用的音源插件里搜同名专辑借一张封面。
 * 查到的结果按光盘 ID 存在 prefs「cd」里，下次放同一张盘不用再联网。歌词走 [LyricSources] 的多音源匹配。
 */
object CdMeta {
    private val kv get() = Plat.prefs("cd")
    private val ua = "NEKOPLAY/$APP_VERSION ( https://github.com/acnekot/NEKOPLAY )"

    /** 网络请求：返回正文，404 返回 null；测试里换掉 */
    internal var fetch: (String) -> String? = { url ->
        SourceApi.http.newCall(Request.Builder().url(url).header("User-Agent", ua).header("Accept", "application/json").build()).execute().use { r ->
            when {
                r.code == 404 -> null
                !r.isSuccessful -> throw SourceError("MusicBrainz ${r.code}")
                else -> r.body?.string()
            }
        }
    }

    /** 封面地址能不能打开（Cover Art Archive 没封面时 404）；测试里换掉 */
    internal var exists: (String) -> Boolean = { url ->
        runCatching { SourceApi.http.newCall(Request.Builder().url(url).header("User-Agent", ua).build()).execute().use { it.isSuccessful } }.getOrDefault(false)
    }

    /** 插件里借封面；测试里换掉 */
    internal var borrowCover: suspend (CdAlbum) -> String? = { a -> withTimeoutOrNull(15_000) { pluginCover(a) } }

    fun cached(discId: String): CdAlbum? = runCatching { kv.getString(discId, null)?.let { CdAlbum.fromJson(JSONObject(it)) } }.getOrNull()

    fun forget(discId: String) { kv.edit().remove(discId).apply() }

    /** 查这张盘的信息（会联网，放后台调）；都查不到返回 CD-Text 或 null */
    suspend fun lookup(disc: CdDisc, discId: String): CdAlbum? {
        cached(discId)?.let { return it }
        val text = disc.text?.takeIf { !it.empty }?.let { fromText(it, disc.toc) }
        val mb = runCatching { musicBrainz(discId, disc.toc) }.logFailure("CdMeta.musicBrainz").getOrNull()
        var album = mb ?: text ?: return null
        if (album.cover == null && album.title.isNotBlank()) album = album.copy(cover = runCatching { borrowCover(album) }.getOrNull())
        // 只有查到了才存：联网失败、只有 CD-Text 时下次再试
        if (mb != null) kv.edit().putString(discId, album.toJson().toString()).apply()
        return album
    }

    fun fromText(t: CdText, toc: CdToc): CdAlbum = CdAlbum(
        t.album.trim(), t.artist.trim(),
        toc.audio.mapNotNull { n -> t.titles[n]?.trim()?.takeIf { it.isNotEmpty() }?.let { n to CdSong(it, t.performers[n]?.trim()?.ifEmpty { null } ?: t.artist.trim()) } }.toMap(),
        from = "cdtext",
    )

    private fun musicBrainz(discId: String, toc: CdToc): CdAlbum? {
        val url = "https://musicbrainz.org/ws/2/discid/$discId?toc=${CdId.tocParam(toc)}&cdstubs=no&inc=artist-credits+recordings+release-groups&fmt=json"
        val body = fetch(url) ?: return null
        val pick = parseMb(body, discId, toc) ?: return null
        val cover = pick.second.firstOrNull { exists(it) }
        return pick.first.copy(cover = cover)
    }

    private fun credit(a: JSONArray?): String = a?.let { (0 until it.length()).joinToString("") { i -> it.getJSONObject(i).let { c -> c.optString("name") + c.optString("joinphrase") } } }.orEmpty()

    /**
     * 从查到的发行版里挑一张：碟片里有这个光盘 ID 的优先，其次轨数一样的，再其次有封面的。
     * 返回专辑信息和按优先顺序排好的候选封面地址（这个发行版自己的、同专辑其他版本的）。
     */
    internal fun parseMb(json: String, discId: String, toc: CdToc): Pair<CdAlbum, List<String>>? {
        val rels = JSONObject(json).optJSONArray("releases") ?: return null
        val audio = toc.audio
        var best: Triple<JSONObject, JSONObject, Int>? = null
        for (i in 0 until rels.length()) {
            val r = rels.getJSONObject(i)
            val media = r.optJSONArray("media") ?: continue
            val front = r.optJSONObject("cover-art-archive")?.optBoolean("front") == true
            for (j in 0 until media.length()) {
                val m = media.getJSONObject(j)
                val discs = m.optJSONArray("discs")
                val hasDisc = discs != null && (0 until discs.length()).any { discs.getJSONObject(it).optString("id") == discId }
                val count = m.optJSONArray("tracks")?.length() ?: m.optInt("track-count")
                val score = (if (hasDisc) 4 else 0) + (if (count == audio.size) 2 else 0) + (if (front) 1 else 0)
                if (!hasDisc && count != audio.size) continue
                if (best == null || score > best.third) best = Triple(r, m, score)
            }
        }
        val (r, m) = best ?: return null
        val artist = credit(r.optJSONArray("artist-credit"))
        val tracks = m.optJSONArray("tracks") ?: JSONArray()
        val songs = (0 until minOf(tracks.length(), audio.size)).associate { i ->
            val t = tracks.getJSONObject(i)
            val title = t.optString("title").ifEmpty { t.optJSONObject("recording")?.optString("title").orEmpty() }
            audio[i] to CdSong(title, credit(t.optJSONArray("artist-credit")).ifEmpty { artist })
        }
        val covers = buildList {
            val id = r.optString("id")
            if (r.optJSONObject("cover-art-archive")?.optBoolean("front") == true) add("https://coverartarchive.org/release/$id/front-500")
            r.optJSONObject("release-group")?.optString("id")?.takeIf { it.isNotEmpty() }?.let { add("https://coverartarchive.org/release-group/$it/front-500") }
        }
        return CdAlbum(r.optString("title"), artist, songs, null, "musicbrainz", r.optString("date").take(4)) to covers
    }

    /** 在音源插件里搜「专辑名 歌手」，专辑名对得上的第一首歌的封面 */
    private suspend fun pluginCover(a: CdAlbum): String? {
        val q = listOf(a.title, a.artist).filter { it.isNotBlank() }.joinToString(" ")
        for (s in Plugins.enabledSources.filter { it.start() && it.has("search") && "track" in it.searchTypes }) {
            val hits = (runCatching { Plugins.search(s.id, q, "track") }.getOrNull() as? List<*>).orEmpty().filterIsInstance<Track>().take(10)
            hits.firstOrNull { it.cover != null && LyricMatch.sim(it.album, a.title) >= .8 }?.let { return it.cover }
        }
        return null
    }
}
