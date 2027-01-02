package cc.catsuki.nekoplay

import kotlinx.coroutines.runBlocking
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class AuditBatch4Test {
    private val keepBrowseKey = BrowseSource.key
    private val keepState = Engine.state.value
    private val keepLiked = Store.likedIds.value

    @BeforeTest fun setUp() {
        TestEnv.init()
        BrowseSource.key = ""
        TrackPrivilegeCache.clear()
    }

    @AfterTest fun tearDown() {
        BrowseSource.key = keepBrowseKey
        TrackPrivilegeCache.clear()
        Engine.state.value = keepState
        Store.likedIds.value = keepLiked
        listOf("_b4_src_a", "_b4_src_b").forEach { if (Plugins.get(it) != null) Plugins.delete(it) }
    }

    private suspend fun installMockSource(id: String, name: String, body: String): JsSource {
        val code = """
            // @id $id
            // @name $name
            // @type source
            // @version 1.0.0
            // @api 4
            nk.register({
              searchTypes: ['track', 'lyric'],
              async search(q, type, page) { return []; },
              async stream(id, q) { return { url: 'https://example.com/' + id + '.mp3', format: 'mp3', kbps: 320 }; },
              $body
            });
        """.trimIndent()
        return Plugins.importAll(code)
    }

    @Test fun browseSourceSwitchesDiscoveryAnd9648Extensions() = runBlocking {
        installMockSource(
            "_b4_src_a",
            "音源甲",
            """
            async toplists() { return [{ id: '1', name: '甲热歌榜', count: 10 }]; },
            async searchLyric(q, p) { return [{ id: '101', title: '歌词命中-' + q, artist: '甲歌手', album: '', duration: 180000 }]; },
            async highqualityTags() { return ['华语', '摇滚']; },
            async highqualityPlaylists(cat, limit, before) { return { items: [{ id: 'hq1', name: cat + '精品', count: 5 }], more: true, lasttime: 999 }; },
            async mvAll(area, type, order, off, lim) { return { items: [{ id: 'mv1', name: area + 'MV', artist: 'A', duration: 60000 }], more: false }; },
            async mvFirst(area, lim) { return [{ id: 'mv2', name: '最新MV', artist: 'B', duration: 50000 }]; },
            async mvExclusive(off, lim) { return { items: [{ id: 'mv3', name: '独家MV', artist: 'C', duration: 70000 }], more: true }; },
            async recentHotComments(id, lim) { return [{ id: 1, user: '甲友', uid: '7', content: '近期热评', liked: 8, time: 1000 }]; },
            async musicianComments(id, lim) { return [{ id: 2, user: '音乐人', uid: '8', content: '空降评论', liked: 9, time: 2000 }]; },
            async recentAlbums(lim) { return [{ id: 'al1', name: '近期专辑', artist: 'A', count: 8, year: '2026' }]; },
            async recentPlaylists(lim) { return [{ id: 'pl1', name: '近期歌单', count: 12 }]; },
            async recentRadios(lim) { return [{ id: 'rd1', name: '近期播客', count: 6, desc: '好听' }]; },
            async radioDetail(id) { return { id: id, name: '播客详情', count: 20, desc: '简介' }; },
            async programDetail(id) { return { id: id, title: '节目一期', artist: '主播', album: '', duration: 90000 }; },
            async collectVoice(id, on) { return true; },
            async togetherStats(room) { return { duration: 3600, count: 15 }; },
            async togetherEmoticons() { return [{ name: '鼓掌' }, '比心']; },
            """.trimIndent(),
        )
        installMockSource(
            "_b4_src_b",
            "音源乙",
            """
            async toplists() { return [{ id: '2', name: '乙飙升榜', count: 20 }]; },
            """.trimIndent(),
        )
        assertTrue(BrowseSource.options("toplists").map { it.second }.containsAll(listOf("_b4_src_a", "_b4_src_b")))

        BrowseSource.key = "_b4_src_a"
        assertEquals("甲热歌榜", SourceApi.toplists().first().name)
        BrowseSource.key = "_b4_src_b"
        assertEquals("乙飙升榜", SourceApi.toplists().first().name)

        BrowseSource.key = "_b4_src_a"
        assertEquals("歌词命中-雨", SourceApi.searchLyric("_b4_src_a", "雨", 1).first().title)
        assertEquals(listOf("华语", "摇滚"), SourceApi.highqualityTags())
        val (hqItems, hqMore, hqLast) = SourceApi.highqualityPlaylists("摇滚")
        assertEquals("摇滚精品", hqItems.first().name)
        assertTrue(hqMore)
        assertEquals(999L, hqLast)
        assertEquals("华语MV", SourceApi.mvAll("华语").first.first().name)
        assertEquals("最新MV", SourceApi.mvFirst().first().name)
        assertEquals("独家MV", SourceApi.mvExclusive().first.first().name)
        assertEquals("近期热评", SourceApi.recentHotComments("@_b4_src_a:101").first().content)
        assertEquals("空降评论", SourceApi.musicianComments("@_b4_src_a:101").first().content)
        assertEquals("近期专辑", SourceApi.recentAlbums("_b4_src_a").first().name)
        assertEquals("近期歌单", SourceApi.recentPlaylists("_b4_src_a").first().name)
        assertEquals("近期播客", SourceApi.recentRadios("_b4_src_a").first().name)
        assertEquals("播客详情", SourceApi.radioDetail("@_b4_src_a:rd1")?.name)
        assertEquals("节目一期", SourceApi.programDetail("@_b4_src_a:pg1")?.title)
        SourceApi.collectVoice("@_b4_src_a:v1", true)
        assertEquals(3600L to 15, SourceApi.togetherStats("_b4_src_a", "r1"))
        assertEquals(listOf("鼓掌", "比心"), SourceApi.togetherEmoticons("_b4_src_a"))
    }

    @Test fun storeLikesBucketedPerSource() {
        Store.syncSourceLikes("_b4_src_a", setOf("@_b4_src_a:1", "@_b4_src_a:2"))
        Store.syncSourceLikes("_b4_src_b", setOf("@_b4_src_b:9"))
        assertTrue("@_b4_src_a:1" in Store.likedIds.value)
        assertTrue("@_b4_src_b:9" in Store.likedIds.value)

        Store.forgetSource("_b4_src_a")
        assertFalse("@_b4_src_a:1" in Store.likedIds.value)
        assertTrue("@_b4_src_b:9" in Store.likedIds.value, "退出或清理一个音源不得清空其它音源的喜欢集合")
    }

    @Test fun privilegeCachePrefetchesAndInvalidatesOnGenChange() = runBlocking {
        installMockSource(
            "_b4_src_a",
            "音源甲",
            """
            async songPrivileges(ids) {
              return ids.map((id) => ({ id: String(id), fee: id === '2' ? 4 : 0, st: id === '2' ? -200 : 0, playable: id !== '2' }));
            },
            """.trimIndent(),
        )
        val id1 = "@_b4_src_a:1"
        val id2 = "@_b4_src_a:2"
        TrackPrivilegeCache.prefetch(listOf(id1, id2, "local:abc"))
        assertFalse(TrackPrivilegeCache.isUnplayable(id1))
        assertTrue(TrackPrivilegeCache.isUnplayable(id2))
        assertNull(TrackPrivilegeCache.peek("local:abc"))

        InfoCache.wipe("_b4_src_a", notify = false)
        assertNull(TrackPrivilegeCache.peek(id2), "账号世代切换后权限缓存必须自动失效")
    }

    @Test fun refreshTracksMetaAndPatchQueueKeepQueueGen() = runBlocking {
        installMockSource(
            "_b4_src_a",
            "音源甲",
            """
            async details(ids) {
              return ids.map((id) => ({ id: String(id), title: '补全歌名', artist: '补全歌手', album: '新专', duration: 215000, cover: 'https://img/ok.jpg' }));
            },
            """.trimIndent(),
        )
        val bare = Track("@_b4_src_a:55", "旧歌名", "旧歌手", "", 0L, null)
        val refreshed = Store.refreshTracksMeta(listOf(bare))
        assertEquals("https://img/ok.jpg", refreshed.first().cover)
        assertEquals(215_000L, refreshed.first().durationMs)

        val genBefore = Engine.state.value.queueGen
        Engine.state.value = PlayState(queue = listOf(bare), index = 0, queueGen = genBefore)
        Engine.patchQueueMeta(refreshed.associateBy { it.id })
        assertEquals(genBefore, Engine.state.value.queueGen)
        assertEquals("https://img/ok.jpg", Engine.state.value.current?.cover)
        assertEquals(215_000L, Engine.state.value.current?.durationMs)
    }

    @Test fun nonPluginIdsNeverFallBackToNetease() {
        for (id in listOf("local:deadbeef", "dav:/music/a.flac", "cd:disc0:1", "lpl:123", "", "recent")) {
            assertNull(Plugins.pidOfOrNull(id), "非插件 id=$id 应返回 null")
            assertNull(Plugins.ofOrNull(id), "非插件 id=$id 的 ofOrNull 应返回 null")
        }
        assertNotNull(Plugins.pidOfOrNull("123456"))
        assertEquals("qqmusic", Plugins.pidOfOrNull("@qqmusic:abc"))
        assertEquals("kugou", Plugins.pidOfOrNull("kg:xyz"))
    }
}
