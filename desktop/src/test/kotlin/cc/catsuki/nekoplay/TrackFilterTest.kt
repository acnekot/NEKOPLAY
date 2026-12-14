package cc.catsuki.nekoplay

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class TrackFilterTest {
    private fun t(id: String, title: String, artist: String, album: String, artists: List<Pair<String, String>> = emptyList()) =
        Track(id, title, artist, album, 0L, null, artists)

    private val list = listOf(
        t("1", "Lemon", "米津玄師", "STRAY SHEEP"),
        t("2", "HYP3R☆0V3RD053", "Vanxia / F3!N", "78Records"),
        t("3", "打上花火", "DAOKO / 米津玄師", "打上花火", listOf("a" to "DAOKO", "b" to "米津玄師")),
    )

    @Test fun emptyQueryKeepsEverything() {
        assertEquals(listOf(0, 1, 2), TrackFilter.indices(list, "  "))
    }

    @Test fun matchesTitleArtistAlbumIgnoringCase() {
        assertEquals(listOf(0), TrackFilter.indices(list, "lemon"))
        assertEquals(listOf(1), TrackFilter.indices(list, "vanxia"))
        assertEquals(listOf(0), TrackFilter.indices(list, "stray"))
        assertEquals(listOf(0, 2), TrackFilter.indices(list, "米津"))
    }

    @Test fun everyWordMustMatchSomewhere() {
        assertEquals(listOf(2), TrackFilter.indices(list, "米津 花火"))
        assertTrue(TrackFilter.indices(list, "米津 vanxia").isEmpty())
        assertTrue(TrackFilter.match(list[1], "f3!n 78records"))
    }

    @Test fun matchTextWorksForArtistAlbumsAndMvs() {
        assertTrue(TrackFilter.matchText("STRAY SHEEP", "2020", query = "sheep 2020"))
        assertTrue(!TrackFilter.matchText("BOOTLEG", "2017", query = "2020"))
    }

    @Test fun adaptivePageSearchRoutingAndReset() {
        assertTrue(Page.Detail("pl", "1", "歌单").supportsPageSearch())
        assertTrue(Page.Artist("a1", "米津玄師").supportsPageSearch())
        assertTrue(Page.Album("al1", "STRAY SHEEP").supportsPageSearch())
        assertTrue(!(null as Page?).supportsPageSearch())
        assertTrue(!Page.Settings.supportsPageSearch())
        assertTrue(!Page.Search.supportsPageSearch())

        val nav = Nav()
        nav.push(Page.Artist("a1", "米津玄師"))
        nav.togglePageFilter()
        nav.pageFilterQuery = "lemon"
        assertTrue(nav.pageFilterOn)
        // 返回先收起页内搜索，再退出页面
        assertTrue(nav.back())
        assertTrue(!nav.pageFilterOn)
        assertEquals("", nav.pageFilterQuery)
        assertEquals(1, nav.stack.size)

        // 切页自动重置页内搜索
        nav.togglePageFilter()
        nav.pageFilterQuery = "abc"
        nav.push(Page.Search)
        assertTrue(!nav.pageFilterOn)
        assertEquals("", nav.pageFilterQuery)
    }
}
