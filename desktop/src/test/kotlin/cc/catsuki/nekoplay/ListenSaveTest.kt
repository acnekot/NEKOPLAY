package cc.catsuki.nekoplay

import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ListenSaveTest {
    private val onlineTrack = Track("p:1", "Song", "Artist", "Album", 200_000L, null)
    private val localTrack = Track("local:1", "Local", "Artist", "Album", 200_000L, null, src = "/tmp/a.mp3")

    @BeforeTest
    fun setUp() {
        TestEnv.init()
        ListenSave.setFree(false)
        ListenSave.setVip(false)
        ListenSave.updateFrequentOnly(false)
    }

    @Test
    fun respectsTierTogglesAndExclusions() {
        assertFalse(ListenSave.shouldSave(onlineTrack, restricted = false, isVipQuality = false, playCount = 5, alreadyDownloaded = false))

        ListenSave.setFree(true)
        assertTrue(ListenSave.shouldSave(onlineTrack, restricted = false, isVipQuality = false, playCount = 1, alreadyDownloaded = false))
        assertFalse(ListenSave.shouldSave(onlineTrack, restricted = false, isVipQuality = true, playCount = 1, alreadyDownloaded = false))
        assertFalse(ListenSave.shouldSave(onlineTrack, restricted = true, isVipQuality = false, playCount = 5, alreadyDownloaded = false))
        assertFalse(ListenSave.shouldSave(onlineTrack, restricted = false, isVipQuality = false, playCount = 5, alreadyDownloaded = true))
        assertFalse(ListenSave.shouldSave(localTrack, restricted = false, isVipQuality = false, playCount = 5, alreadyDownloaded = false))

        ListenSave.setVip(true)
        assertTrue(ListenSave.shouldSave(onlineTrack, restricted = false, isVipQuality = true, playCount = 1, alreadyDownloaded = false))
    }

    @Test
    fun frequentOnlyRequiresMinimumPlayCount() {
        ListenSave.setFree(true)
        ListenSave.updateFrequentOnly(true)
        assertFalse(ListenSave.shouldSave(onlineTrack, restricted = false, isVipQuality = false, playCount = 2, alreadyDownloaded = false))
        assertTrue(ListenSave.shouldSave(onlineTrack, restricted = false, isVipQuality = false, playCount = 3, alreadyDownloaded = false))
    }
}
