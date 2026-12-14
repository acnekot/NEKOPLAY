package cc.catsuki.nekoplay

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class CrossResumeTest {
    private val sampleTrack = Track("p:42", "Night Drive", "Synth", "Neon", 240_000L, null)

    @Test
    fun roundTripsDeviceStateJson() {
        val dev = HandoffDevice("d1", "iPad Pro", "ios", sampleTrack, 83_000L, true, 1_700_000_000L)
        val encoded = CrossResume.encodeState(mapOf(dev.id to dev))
        val decoded = CrossResume.decodeState(encoded)
        assertEquals(1, decoded.size)
        val got = decoded["d1"]!!
        assertEquals("iPad Pro", got.name)
        assertEquals(83_000L, got.posMs)
        assertEquals("Night Drive", got.track?.title)
    }

    @Test
    fun picksLatestEnabledOtherDeviceNewerThanLocal() {
        val d1 = HandoffDevice("d1", "Phone", "android", sampleTrack, 10_000L, false, 100L)
        val d2 = HandoffDevice("d2", "iPad", "ios", sampleTrack, 50_000L, true, 200L)
        val self = HandoffDevice("me", "PC", "desktop", sampleTrack, 20_000L, false, 300L)
        val all = listOf(d1, d2, self)

        assertEquals("d2", CrossResume.pickCandidate("me", all, emptySet(), "", 50L)?.id)
        assertEquals("d1", CrossResume.pickCandidate("me", all, setOf("d2"), "", 50L)?.id)
        assertEquals("d1", CrossResume.pickCandidate("me", all, emptySet(), "d2:200", 50L)?.id)
        assertNull(CrossResume.pickCandidate("me", all, emptySet(), "", 250L))
    }
}
