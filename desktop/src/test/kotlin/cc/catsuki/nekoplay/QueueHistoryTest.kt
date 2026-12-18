package cc.catsuki.nekoplay

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Density
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.test.runTest
import org.jetbrains.skia.EncodedImageFormat
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** 历史播放和队列来源（#106） */
class QueueHistoryTest {
    private fun tracks(tag: String, n: Int) = (1..n).map { Track("$tag$it", "$tag 歌 $it", "歌手", "专辑", 180_000, null) }
    private val pl = QueueSrc("d", "p1", "我喜欢的音乐", sub = "liked")
    private val album = QueueSrc("album", "a1", "DIGITAL TWIN")

    @Test fun recordDedupeAndResume() {
        TestEnv.init()
        QueueHistory.clear()
        QueueHistory.record(pl, tracks("p", 5), 0, now = 1)
        var list = QueueHistory.record(album, tracks("a", 3), 1, prevIndex = 3, now = 2)
        assertEquals(listOf(album.key, pl.key), list.map { it.src.key }, "新的在前")
        assertEquals(3, list[1].index, "换走之前播到第几首写回旧那条")
        // 再放一次同一张歌单：只留一条，挪到最前
        list = QueueHistory.record(pl, tracks("p", 6), 2, prevIndex = 0, now = 3)
        assertEquals(listOf(pl.key, album.key), list.map { it.src.key })
        assertEquals(6, list[0].tracks.size)
        assertEquals(0, list[1].index)
        assertEquals(pl, QueueHistory.current.value)
    }

    @Test fun playbackFlagsDoNotCancelPendingWrite() = runTest {
        TestEnv.init()
        QueueHistory.clear()
        val q = tracks("sync", 3)
        QueueHistory.record(pl, q, 0, gen = 225)
        val changed = PlayState(q, 1, loading = true, queueGen = 225)
        val saved = mutableListOf<Int>()
        QueueHistory.watch(flow {
            emit(changed)
            delay(1000)
            emit(changed.copy(playing = true, loading = false))
            delay(2100)
            assertEquals(listOf(1), saved)
        }) { saved.add(QueueHistory.entries.value.first().index) }
    }

    @Test fun limits() {
        TestEnv.init()
        QueueHistory.clear()
        repeat(QueueHistory.MAX + 5) { QueueHistory.record(QueueSrc("album", "a$it", "A$it"), tracks("x$it", 1), 0) }
        assertEquals(QueueHistory.MAX, QueueHistory.entries.value.size)
        assertEquals("a${QueueHistory.MAX + 4}", QueueHistory.entries.value.first().src.id)
        val big = QueueHistory.record(pl, tracks("b", QueueHistory.MAX_TRACKS + 50), QueueHistory.MAX_TRACKS + 10)
        assertEquals(QueueHistory.MAX_TRACKS, big.first().tracks.size)
        assertEquals(QueueHistory.MAX_TRACKS - 1, big.first().index)
        // 空队列不记
        assertEquals(big, QueueHistory.record(album, emptyList(), 0))
        QueueHistory.remove(pl.key)
        assertNull(QueueHistory.current.value)
        assertTrue(QueueHistory.entries.value.none { it.src.key == pl.key })
    }

    @Test fun sourceFromPageRoundTrip() {
        val pages = listOf(Page.Detail("pl", "9", "歌单 9", "c"), Page.Album("7", "专辑 7", null), Page.Artist("3", "歌手 3"), Page.Local, Page.History)
        for (p in pages) {
            val s = QueueSrc.fromPage(p)
            assertEquals(p, s.page(), "来源要能跳回原来的页面")
            assertEquals(s, QueueSrc.fromJson(s.toJson()))
        }
        assertEquals(QueueSrc.DAILY, QueueSrc.fromPage(Page.Detail("daily", "", "每日推荐", null)))
        assertEquals(QueueSrc.HOME, QueueSrc.fromPage(null))
        assertEquals("歌单：歌单 9", QueueSrc.fromPage(pages[0]).label())
        assertEquals("专辑：专辑 7", QueueSrc.fromPage(pages[1]).label())
        val j = pl.pluginJson()
        assertEquals("playlist", j.getString("kind")); assertEquals("liked", j.getString("listKind")); assertEquals("歌单：我喜欢的音乐", j.getString("label"))
        assertEquals("daily", QueueSrc.DAILY.pluginJson().getString("kind"))
    }

    @Test fun snapshotHasSource() {
        TestEnv.init()
        QueueHistory.clear()
        QueueHistory.record(album, tracks("a", 2), 0)
        val o = PlayerSnapshot.json(queue = false)
        if (!Engine.state.value.fm) assertEquals("album", o.getJSONObject("queueSource").getString("kind"))
    }

    /**
     * 换新列表时播放器的新队列可能比 record 先同步过来；以前会把新歌写进上一张列表，
     * 历史播放里每张卡片看到的都是同一串歌。识曲、插件不经 Ctl.playList 换的队列也一样不能写进去。
     */
    @Test fun syncOnlyTouchesTheSameQueue() {
        TestEnv.init()
        QueueHistory.clear()
        val p = tracks("p", 5); val a = tracks("a", 3)
        QueueHistory.record(pl, p, 0, gen = 7)
        // 新队列（下一次整队替换）先到：不动歌单那条
        assertFalse(QueueHistory.sync(PlayState(a, 1, queueGen = 8)))
        assertEquals(p, QueueHistory.entries.value.single().tracks)
        assertFalse(QueueHistory.owns(PlayState(a, 1, queueGen = 8)), "别的队列在放时不显示旧来源")
        QueueHistory.record(album, a, 1, gen = 8)
        assertEquals(listOf(a, p), QueueHistory.entries.value.map { it.tracks }, "每张卡片是自己的歌")
        // 同一次替换里加歌、换歌照常同步
        val more = a + tracks("x", 1)
        assertTrue(QueueHistory.sync(PlayState(more, 2, queueGen = 8)))
        assertEquals(more, QueueHistory.entries.value.first().tracks)
        assertEquals(2, QueueHistory.entries.value.first().index)
        assertEquals(p, QueueHistory.entries.value[1].tracks)
    }

    @Test fun tapSelectedCardOpensItsPage() {
        TestEnv.init()
        val e = QueueEntry(album, tracks("a", 3), 0, 0)
        val nav = Nav().apply { queue = true; player = true }
        var picked = 0
        openHistory(nav, e, selected = false) { picked++ }
        assertEquals(1, picked, "没选中时只是选中")
        assertTrue(nav.queue)
        openHistory(nav, e, selected = true) { picked++ }
        assertEquals(1, picked)
        assertFalse(nav.queue); assertFalse(nav.player)
        assertEquals(album.page(), nav.stack.last(), "再点一下打开专辑页")
        // 没有页面可回的来源（首页）再点也只是选中
        val home = Nav()
        openHistory(home, QueueEntry(QueueSrc.HOME, tracks("h", 1), 0, 0), selected = true) { picked++ }
        assertEquals(2, picked); assertTrue(home.stack.isEmpty())
    }

    /** 两个页签各渲染一遍，设了 SHOT_DIR 时存图 */
    @Test fun renders() {
        TestEnv.init()
        QueueHistory.clear()
        QueueHistory.record(pl, tracks("p", 8), 2)
        QueueHistory.record(album, tracks("a", 12), 4)
        val saved = Engine.state.value
        Engine.state.value = PlayState(tracks("a", 12), 4)
        try { for (tab in 0..1) {
            val nav = Nav().apply { queue = true }
            val scene = ImageComposeScene(412 * 2, 860 * 2, Density(2f)) {
                CompositionLocalProvider(LocalPal provides Dark, LocalNav provides nav) {
                    Box(Modifier.fillMaxSize().background(Dark.page)) { QueueSheet(tab) }
                }
            }
            try {
                var img = scene.render(0)
                repeat(30) { img = scene.render((it + 1) * 50_000_000L) }
                System.getenv("SHOT_DIR")?.let { File(it).apply { mkdirs() }.resolve("queue-$tab.png").writeBytes(img.encodeToData(EncodedImageFormat.PNG)!!.bytes) }
            } finally { scene.close() }
        } } finally { Engine.state.value = saved }
    }
}
