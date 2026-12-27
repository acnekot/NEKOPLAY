package cc.catsuki.nekoplay

import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** 跨音源找同一首歌：错的版本一个都不能自动放 */
class TrackMatchTest {
    private val ids = listOf("mtsrc", "mtsrc2", "mtfeat")
    private var local = emptyList<Track>()

    @BeforeTest fun setUp() { TestEnv.init(); Store.init(); local = LocalMusic.list.value }
    @AfterTest fun tearDown() { ids.forEach { Plugins.delete(it) }; LocalMusic.list.value = local }

    private fun t(title: String, artist: String = "周杰伦", sec: Int = 269, album: String = "叶惠美") = Track("x", title, artist, album, sec * 1000L, null)
    private fun level(a: Track, b: Track) = TrackMatch.judge(a, b).level

    @Test fun sameRecordingIsSure() {
        val pairs = listOf(
            t("晴天") to t("晴天", sec = 270),
            t("晴天") to t("晴天", sec = 268, album = "周杰伦精选"),
            t("晴天") to t("晴天 (电影《某某》主题曲)"),
            t("晴天 (Live)") to t("晴天 Live", album = "2004演唱会"),
            t("光年之外", "G.E.M. 邓紫棋", 235) to t("光年之外", "G.E.M.邓紫棋", 236),
            t("光年之外", "G.E.M. 邓紫棋", 235) to t("光年之外", "邓紫棋", 235),
            t("屋顶", "温岚/周杰伦", 319) to t("屋顶", "周杰伦、温岚", 320),
            t("说好不哭 (with 五月天阿信)", "周杰伦", 222) to t("说好不哭", "周杰伦/阿信", 222),
            t("Shape of You", "Ed Sheeran", 233) to t("Shape Of You", "Ed Sheeran", 234),
            t("Hello (Remastered 2011)", "A", 200) to t("Hello", "A", 200),
            t("告白气球", "周杰伦", 215) to t("告白气球 (Love Confession)", "周杰伦", 215),
            t("残酷な天使のテーゼ", "高橋洋子", 245) to t("残酷な天使のテーゼ", "高橋洋子", 246),
        )
        for ((a, b) in pairs) { assertEquals(TrackMatch.Level.SURE, level(a, b), "${a.title} / ${b.title} ${TrackMatch.judge(a, b)}"); assertEquals(TrackMatch.Level.SURE, level(b, a), "反过来也一样") }
    }

    @Test fun otherVersionsAreNeverSure() {
        val want = t("晴天")
        val wrong = listOf(
            "晴天 (Live)", "晴天(现场版)", "晴天 - Live at Taipei", "晴天 (伴奏)", "晴天 伴奏", "晴天 (Instrumental)", "晴天（DJ版）", "晴天 (DJ阿某 Remix)", "晴天 (0.8x)", "晴天 (加速版)", "晴天 (Sped Up)",
            "晴天 (Nightcore)", "晴天 (钢琴版)", "晴天 (吉他弹唱)", "晴天 (Acoustic)", "晴天 (Cover 周杰伦)", "晴天 (翻自 周杰伦)", "晴天 (原唱：周杰伦)", "晴天 (女声版)", "晴天 (男生版)", "晴天 (片段)", "晴天 (抖音版)",
            "晴天 (TV Size)", "晴天 (Demo)", "晴天 (2023版)", "晴天 (粤语版)", "晴天 (日文版)", "晴天 (AI)", "晴天 (八音盒)", "晴天 (合唱版)", "晴天 (串烧)", "晴天 (Karaoke Version)", "晴天 (Off Vocal)", "晴天 (清唱)",
        ).map { t(it) } + listOf(
            t("晴天", album = "无与伦比演唱会 Live CD"), t("晴天", album = "周杰伦歌曲伴奏"),   // 歌名没写，专辑名写了
            t("晴天", artist = "刘瑞琦"), t("晴天", artist = "周杰伦乐队"), t("晴天", artist = "刘瑞琦/周杰伦"), t("晴天", artist = ""),
            t("晴天", sec = 273), t("晴天", sec = 0), t("晴天娃娃"), t("雨天"), t("晴天 (某某某版)", sec = 271),
        )
        for (w in wrong) for ((a, b) in listOf(want to w, w to want)) assertTrue(level(a, b) != TrackMatch.Level.SURE, "${a.title}｜${a.artist}｜${a.album} / ${b.title}｜${b.artist}｜${b.album}")
        TrackMatch.judge(want, t("晴天 (伴奏)")).let { assertEquals(TrackMatch.Level.MAYBE to "version", it.level to it.why); assertTrue(it.score > .99, "歌词那套打分是满分，这里只算可能") }
        assertEquals("duration", TrackMatch.judge(want, t("晴天", sec = 275)).why)
        assertEquals(TrackMatch.Level.NONE, level(want, t("雨天")))
        assertEquals(TrackMatch.Level.NONE, level(want, t("晴天", sec = 400)))
        // 歌名本来就叫这个的，不会变成空的去匹配任何歌
        assertEquals(TrackMatch.Level.SURE, level(t("Live", "A", 200), t("Live", "A", 200)))
        assertEquals(TrackMatch.Level.NONE, level(t("Live", "A", 200), t("伴奏", "A", 200)))
    }

    private fun source(id: String, songs: String, playable: String = "true") = """
        // @id $id
        // @name $id
        // @type source
        // @version 1.0.0
        // @api 4
        // @search track
        const S = $songs;
        nk.register({
          track(id) { return S.find(s => s.id === id) || null; },
          search(q, type) { return S.filter(s => q.includes(s.title.split(' ')[0])); },
          stream(id) { return ($playable) ? { url: 'https://example.com/' + id + '.mp3' } : { url: 'https://example.com/t.mp3', trial: true, message: '只能试听' }; },
        });
    """.trimIndent()

    private suspend fun find(s: JsSource, ref: JSONObject) = s.call("find", ref) as JSONObject

    @Test fun findsPlayableCopyOnThisDevice() = runBlocking<Unit> {
        val f = Plugins.importAll("""
            // @id mtfeat
            // @name 找歌
            // @type feature
            // @version 1.0.0
            // @api 4
            // @permissions player.control
            // @requires player.matchTrack
            nk.registerFeature({ find(ref) { return nk.player.matchTrack(ref); } });
        """.trimIndent())
        Plugins.importAll(source("mtsrc", """[{ id: 'a1', title: '晴天', artist: '周杰伦', album: '叶惠美', duration: 269000 }, { id: 'v1', title: '会员歌', artist: '甲', album: '', duration: 200000 }]""", "id !== 'v1'"))
        Plugins.importAll(source("mtsrc2", """[{ id: 'b0', title: '晴天 (伴奏)', artist: '周杰伦', album: '', duration: 269000 }, { id: 'b1', title: '晴天', artist: '周杰伦', album: '精选', duration: 270000 },
            { id: 'b2', title: '会员歌', artist: '甲', album: '', duration: 200500 }, { id: 'b3', title: '夜曲 (Live)', artist: '周杰伦', album: '', duration: 226000 }]"""))
        fun ref(title: String, artist: String, ms: Long, plugin: String = "", id: String = "") = JSONObject().put("title", title).put("artist", artist).put("album", "").put("duration", ms)
            .apply { if (plugin.isNotEmpty()) put("kind", "plugin").put("plugin", plugin).put("id", id) }

        find(f, ref("晴天", "周杰伦", 269_000, "mtsrc", "a1")).let { assertEquals("same", it.getString("level")); assertEquals("@mtsrc:a1", it.getJSONObject("track").getString("id")); assertEquals("mtsrc", it.getString("via")) }
        // 对方的音源本机没有：在别的音源里找，伴奏排在前面也不要
        Plugins.set("mtsrc", false)
        find(f, ref("晴天", "周杰伦", 269_000, "mtsrc", "a1")).let { assertEquals("sure", it.getString("level")); assertEquals("@mtsrc2:b1", it.getJSONObject("track").getString("id")) }
        find(f, ref("晴天", "周杰伦", 269_000, "not_installed", "9")).let { assertEquals("sure", it.getString("level")) }
        // 原来的音源只能试听：换别的音源里能放整首的
        Plugins.set("mtsrc", true)
        find(f, ref("会员歌", "甲", 200_000, "mtsrc", "v1")).let { assertEquals("sure", it.getString("level")); assertEquals("@mtsrc2:b2", it.getJSONObject("track").getString("id")) }
        // 只有别的版本：不自动放，列出来给人挑
        find(f, ref("夜曲", "周杰伦", 226_000)).let {
            assertEquals("maybe", it.getString("level")); assertTrue(it.isNull("track")); assertEquals("version", it.getJSONArray("candidates").getJSONObject(0).getString("why"))
        }
        find(f, ref("没有这首", "谁", 100_000, "not_installed", "9")).let { assertEquals("none", it.getString("level")); assertEquals("plugin_missing", it.getString("reason")) }
        assertEquals("invalid", find(f, ref("", "谁", 1)).getString("reason"))
        // 本地音乐优先于去别的音源搜
        LocalMusic.list.value = listOf(Track("local:1", "晴天", "周杰伦", "叶惠美", 269_000, null, src = "file:///x.mp3"))
        find(f, ref("晴天", "周杰伦", 269_000)).let { assertEquals("sure", it.getString("level")); assertEquals("local:1", it.getJSONObject("track").getString("id")); assertEquals("", it.getString("via")) }
    }
}
