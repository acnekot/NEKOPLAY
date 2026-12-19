package cc.catsuki.nekoplay

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class TrackCoverPrefetchTest {
    private val tracks = List(40) { Track("$it", "Song", "Artist", "", 0L, "cover$it") }

    @Test fun followsVisibleRangeInEitherDirection() {
        assertEquals(listOf("cover2", "cover3", "cover4"), upcomingCovers(tracks, null, 0, 2, true).toList())
        assertEquals(listOf("cover3", "cover2", "cover1"), upcomingCovers(tracks, null, 5, 7, false).toList())
        assertTrue(upcomingCovers(tracks, null, 0, 1, false).isEmpty())
        assertTrue(upcomingCovers(tracks, null, 35, 40, true).isEmpty())
    }

    @Test fun filteredQueueSkipsBlankAndDuplicateCovers() {
        val list = tracks + tracks[2].copy(cover = null)
        assertEquals(listOf("cover9", "cover7"), upcomingCovers(list, listOf(5, 4, 3, 9, 40, 9, 7), 0, 3, true).toList())
        assertEquals(12, upcomingCovers(tracks, null, 1, 20, true).size)
    }
}
