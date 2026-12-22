package cc.catsuki.nekoplay

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.runBlocking
import org.jetbrains.skia.EncodedImageFormat
import java.io.File
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** 歌词来源：在各个音源里找同一首歌、按歌名歌手时长打分、每首歌记住选的来源；设了 SHOT_DIR 时存面板截图 */
class LyricSourcesTest {
    @BeforeTest fun setUp() { TestEnv.init() }
    @AfterTest fun tearDown() {
        listOf("lyra", "lyrb", "lyrc").forEach { runCatching { Plugins.delete(it) } }
        lyricCandidatesOverride = null; lyricSearchOverride = null
    }

    private fun src(id: String, name: String, songs: String, lyrics: String, search: String = "track") = """
        // @id $id
        // @name $name
        // @type source
        // @version 1.0.0
        // @search $search
        const SONGS = $songs;
        const LYRICS = $lyrics;
        nk.register({
          async search(q, type, page) { return SONGS.filter(s => q.split(' ').some(w => s.title.includes(w))); },
          async lyric(id) { return LYRICS[id] || { lrc: '' }; },
        });
    """.trimIndent()

    private val own = src(
        "lyra", "甲音源",
        "[{id: 'a1', title: '晴天', artist: '周杰伦', duration: 269000}]",
        "{ a1: { lrc: '[00:01.00]故事的小黄花' } }",
    )
    private val other = src(
        "lyrb", "乙音源",
        "[{id: 'b0', title: '晴天 (伴奏)', artist: '某人', duration: 120000}, {id: 'b1', title: '晴天', artist: '周杰伦', duration: 270000}]",
        "{ b1: { lrc: '[00:01.00]故事的小黄花', tr: '[00:01.00]The little yellow flower', yrc: '[1000,2000](1000,500,0)故事(1500,500,0)的小黄花' } }",
    )
    private val noLyric = src("lyrc", "丙音源", "[{id: 'c1', title: '晴天', artist: '周杰伦', duration: 269000}]", "{}")

    @Test fun scoresSameSongAboveOthers() {
        val want = Track("@lyra:a1", "晴天", "周杰伦", "", 269_000, null)
        val same = Track("x", "晴天", "周杰伦", "", 270_000, null)
        val live = Track("y", "晴天 (Live)", "周杰伦 / 五月天", "", 280_000, null)
        val cover = Track("z", "晴天", "某人", "", 120_000, null)
        val other = Track("w", "七里香", "周杰伦", "", 299_000, null)
        assertTrue(LyricMatch.score(want, same) > .95)
        assertTrue(LyricMatch.score(want, live) >= LyricMatch.MIN, "括号里的版本说明和合唱歌手不该让它对不上")
        assertTrue(LyricMatch.score(want, cover) < LyricMatch.score(want, live))
        assertTrue(LyricMatch.score(want, other) < LyricMatch.MIN, "别的歌不能用")
        assertEquals("故事的小黄花", LyricMatch.firstLine(LyricData("[00:00.00]作词：周杰伦\n[00:01.00]故事的小黄花", null, null)))
    }

    @Test fun aggregatesAcrossSources() = runBlocking {
        Plugins.importAll(own); Plugins.importAll(other); Plugins.importAll(noLyric)
        val t = Track("@lyra:a1", "晴天", "周杰伦", "", 269_000, null)
        val list = LyricSources.candidates(t)
        assertEquals(listOf("lyra", "lyrb"), list.map { it.pid }.filter { it.startsWith("lyr") }, "自己的音源排第一，没有歌词的音源不列出来")
        assertTrue(list[0].own)
        val b = list.first { it.pid == "lyrb" }
        assertEquals("@lyrb:b1", b.track.id, "要挑对上的那首，跳过伴奏")
        assertTrue(b.words && b.translated)
        assertEquals("故事的小黄花", b.preview)

        val found = LyricSources.search("晴天", t)
        assertTrue(found.any { it.track.id == "@lyrc:c1" } && found.all { it.lyric == null }, "手动搜的结果先不取歌词")
        assertNull(LyricSources.load(found.first { it.track.id == "@lyrc:c1" }), "没有歌词的结果选不了")
    }

    @Test fun pickIsRememberedAndUsedByCache() = runBlocking {
        Plugins.importAll(own); Plugins.importAll(other)
        val id = "@lyra:a1"
        assertNull(LyricCache.get(id).first().tr, "默认用歌曲自己的歌词")
        LyricPick.set(id, "@lyrb:b1")
        assertTrue(LyricCache.isDropped(id), "换了来源就丢掉缓存，让界面重新取")
        val lines = LyricCache.get(id)
        assertTrue(lines.first().words != null && lines.first().tr != null, "换成逐字 + 翻译的那份")
        assertTrue(!LyricCache.isDropped(id))
        assertEquals("@lyrb:b1", Plat.prefs("lyricPick").getString(id, null), "选择按歌曲存下来")
        LyricPick.set(id, null)
        assertNull(LyricPick.of(id))
        assertNull(LyricCache.get(id).first().tr, "恢复默认")
        // 选的来源拿不到歌词时退回自己的
        LyricPick.set(id, "@lyrb:none")
        assertEquals("故事的小黄花", LyricCache.get(id).first().text)
        LyricPick.set(id, null)
    }

    @Test fun shots() {
        val dir = System.getenv("SHOT_DIR") ?: return
        Boot.initFast()
        val out = File(dir).apply { mkdirs() }
        val t = Track("@lyra:a1", "晴天", "周杰伦", "叶惠美", 269_000, null)
        fun cand(pid: String, name: String, id: String, title: String, artist: String, d: LyricData?, own: Boolean = false) =
            LyricCandidate(pid, name, Track(id, title, artist, "", 269_000, null), d, 1.0, own)
        val words = LyricData("[00:01.00]故事的小黄花", "[00:01.00]The little yellow flower", "[1000,2000](1000,500,0)故事的小黄花")
        val plain = LyricData("[00:01.00]故事的小黄花", null, null)
        lyricCandidatesOverride = {
            listOf(
                cand("netease", "网易云音乐", "1", "晴天", "周杰伦", words, own = true),
                cand("qqmusic", "QQ 音乐", "@qqmusic:x", "晴天", "周杰伦", words.copy(tr = null)),
                cand("kugou", "酷狗音乐（概念版）", "@kugou:y", "晴天", "周杰伦", plain),
            )
        }
        lyricSearchOverride = { _, _ ->
            listOf(
                cand("qqmusic", "QQ 音乐", "@qqmusic:x", "晴天", "周杰伦", null),
                cand("qqmusic", "QQ 音乐", "@qqmusic:x2", "晴天 (Live)", "周杰伦", null),
                cand("kugou", "酷狗音乐（概念版）", "@kugou:y", "晴天", "周杰伦", null),
            )
        }
        for (dark in listOf(false, true)) {
            ThemePref.set(if (dark) 2 else 1)
            for ((name, q) in listOf("sources" to null, "search" to "晴天 周杰伦")) {
                val s = ImageComposeScene(412 * 2, 900 * 2, Density(2f)) {
                    NekoTheme {
                        CompositionLocalProvider(LocalNav provides Nav()) {
                            Column(Modifier.fillMaxSize().background(c.sheet).padding(top = 12.dp)) {
                                T(tr("歌词来源"), 17, w = 800, modifier = Modifier.padding(horizontal = 18.dp))
                                T("晴天 · 周杰伦", 13, c.s, modifier = Modifier.padding(start = 18.dp, end = 18.dp, bottom = 10.dp))
                                LyricSourcePanel(t, q)
                            }
                        }
                    }
                }
                var time = 0L
                repeat(30) { s.render(time); time += 50_000_000L }
                File(out, "${if (dark) "dark" else "light"}-$name.png").writeBytes(s.render(time).encodeToData(EncodedImageFormat.PNG)!!.bytes)
                s.close()
            }
        }
        ThemePref.set(0)
    }
}
