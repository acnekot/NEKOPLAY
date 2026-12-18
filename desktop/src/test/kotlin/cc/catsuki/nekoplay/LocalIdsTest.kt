package cc.catsuki.nekoplay

import kotlinx.coroutines.runBlocking
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

class LocalIdsTest {
    @Test fun collisionUsesFileAndMigrationIsIdempotent() = runBlocking<Unit> {
        TestEnv.init()
        Store.init()
        val a = File(Plat.impl.filesDir, "Aa.mp3")
        val b = File(Plat.impl.filesDir, "BB.mp3")
        assertEquals(a.path.hashCode(), b.path.hashCode())
        val old = "local:" + Integer.toHexString(a.path.hashCode())
        val first = Track(old, "a", "", "", 5000, null, src = a.toURI().toString())
        val second = first.copy(title = "b", src = b.toURI().toString())
        val ids = LocalIds()
        val x = ids.register(b.path)
        val y = ids.register(a.path)
        assertNotEquals(x, y)
        assertEquals(y, ids.register(File(a.parentFile, "./Aa.mp3").path))
        assertEquals(minOf(x, y), ids.track(first.copy(src = null)).id)
        val queue = listOf(first, second)
        val prev = Engine.state.value
        val favorites = LocalLib.liked.value
        val lists = LocalLib.lists.value
        val songs = Stats.songs.value
        val recent = Store.recentEntries.value
        val lib = LocalLib.dump()
        val dl = Downloads.items.value
        val savedDownloads = Plat.prefs("downloads").getString("list", null)
        try {
            LocalLib.liked.value = listOf(second)
            LocalLib.lists.value = listOf(LocalLib.LocalList("lpl:225", "test", queue, 1))
            Stats.songs.value = mapOf(old to Stats.Song(second, 2, 35), x to Stats.Song(second.copy(id = x), 1, 10))
            Store.restoreRecentEntries(listOf(RecentEntry(first, 1234, "day")))
            Engine.state.value = PlayState(queue, 1, queueGen = 225)
            QueueHistory.record(QueueSrc.HOME, queue, 1, gen = 225)
            LyricOffset.set(old, 125)
            Downloads.setItems(listOf(DlItem(first, a.path, "mp3", 42, 1)))
            repeat(2) { ids.migrate() }
            Store.awaitWrites()
            assertEquals(listOf(x), LocalLib.liked.value.map { it.id })
            assertTrue(x in Store.likedIds.value)
            assertEquals(listOf(y, x), LocalLib.lists.value.single().tracks.map { it.id })
            assertEquals(Stats.Song(second.copy(id = x), 3, 45), Stats.songs.value[x])
            assertEquals(RecentEntry(first.copy(id = y), 1234, "day"), Store.recentEntries.value.single())
            assertEquals(x, Engine.state.value.current?.id)
            assertEquals(listOf(y, x), Store.restoreQueue()!!.first.map { it.id })
            assertEquals(listOf(y, x), QueueHistory.entries.value.first().tracks.map { it.id })
            assertEquals(125L, LyricOffset.song(minOf(x, y)))
            assertTrue(Downloads.has(y))
        } finally {
            LyricOffset.set(minOf(x, y), 0)
            QueueHistory.clear()
            LocalLib.restore(lib)
            LocalLib.liked.value = favorites; LocalLib.lists.value = lists
            Stats.songs.value = songs; Stats.flushSync()
            Store.restoreRecentEntries(recent); Store.reloadLiked()
            Plat.prefs("downloads").edit().putString("list", savedDownloads).apply()
            Downloads.setItems(dl)
            Engine.state.value = prev
            Store.saveQueue(prev.queue, prev.index, Engine.position.value)
            Store.awaitWrites()
        }
    }
}
