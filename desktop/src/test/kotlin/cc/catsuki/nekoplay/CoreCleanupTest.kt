package cc.catsuki.nekoplay

import cc.catsuki.nekoplay.mix.MixPair
import cc.catsuki.nekoplay.mix.MixPlanner
import cc.catsuki.nekoplay.mix.MixStyle
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class CoreCleanupTest {
    private fun track(i: Int) = Track("@test:$i", "song$i", "artist", "", 1000, null)
    private fun temp() = Files.createTempDirectory("neko-core").toFile()

    @Test fun historyPagesPreserveOlderDaysAndReuseUntouchedFiles() {
        TestEnv.init()
        val root = temp()
        val dir = File(root, "recent-pages")
        val entries = List(301) { RecentEntry(track(it), 1000L, if (it < 101) "2026-12-01" else "2026-11-30") }
        val archive = RecentPages.Archive(dir)
        archive.save(RecentPages.of(entries), nextWriteVersion())
        val old = dir.list().orEmpty().filter { it.startsWith("202611-") }
        assertEquals(2, old.size)
        val first = archive.read()!!
        assertEquals(301, first.size)
        val updated = first.prepend(RecentEntry(track(100), 2000L, "2026-12-01"))
        archive.save(updated, nextWriteVersion())
        assertEquals(old.toSet(), dir.list().orEmpty().filter { it.startsWith("202611-") }.toSet())
        val restored = archive.read()!!
        assertEquals(301, restored.size)
        assertEquals(2000L, restored.first().playedAt)
        assertEquals(entries.last(), restored.last())
        assertEquals(1, restored.count { it.track == track(100) })
    }

    @Test fun savedQueueChangesCursorWithoutRewritingTracks() = runBlocking<Unit> {
        TestEnv.init(); Store.init()
        val original = Store.restoreQueue()
        val q = List(2301, ::track)
        try {
            Store.saveQueue(q, 0, 0); Store.awaitWrites()
            val file = Store.tracksFile("queue")
            assertTrue(file.setLastModified(1000000000000L))
            val stamp = file.lastModified()
            Store.saveQueue(q, 2300, 234); Store.awaitWrites()
            assertEquals(stamp, file.lastModified())
            assertEquals(Triple(q, 2300, 234L), Store.restoreQueue())
            Store.saveQueue(q.drop(1), 1, 0); Store.awaitWrites()
            assertEquals(q.drop(1), Store.restoreQueue()!!.first)
        } finally {
            Store.saveQueue(original?.first.orEmpty(), original?.second ?: 0, original?.third ?: 0)
            Store.awaitWrites()
        }
    }

    @Test fun queueArchiveUpgradesEmbeddedTracksAndKeepsFullQueue() {
        val root = temp()
        val src = QueueSrc.HOME
        val legacy = JSONObject().put("s", src.toJson()).put("t", JSONArray().put(track(0).toJson()))
        File(root, "queue_history.json").writeText(JSONObject().put("list", JSONArray().put(legacy)).toString())
        val archive = QueueArchive(root)
        assertEquals(track(0), archive.read().second.single().tracks.single())
        val row = QueueEntry(src, List(3001, ::track), 2500, 12)
        archive.write(nextWriteVersion(), src, listOf(row))
        val files = File(root, "queue_history").list()!!.toList()
        archive.write(nextWriteVersion(), src, listOf(row.copy(index = 3000)))
        assertEquals(files, File(root, "queue_history").list()!!.toList())
        val saved = QueueArchive(root).read().second.single()
        assertEquals(track(3000), saved.tracks[saved.index])
    }

    @Test fun remotePagesAndLegacyReplaceKeepAbsoluteSelection() {
        val q = List(2501, ::track)
        val pages = remotePages(q, 2499, false, true).toList()
        assertEquals(6, pages.size)
        assertEquals(listOf(0, 500, 1000, 1500, 2000, 2500), pages.map { it.getInt("offset") })
        assertEquals(1, pages.map { it.getString("transfer") }.distinct().size)
        assertEquals(q.size, pages.sumOf { it.getJSONArray("tracks").length() })
        assertTrue(pages.all { it.getInt("index") == 2499 })
        val legacy = remotePages(q, 2499, false, false).single()
        assertEquals("replace", legacy.getString("op"))
        assertEquals(2501, legacy.getJSONArray("tracks").length())
        var parsed = 0
        val lazy = RemoteTracks(q.size) { parsed++; q[it] }
        assertEquals(track(2499), lazy[2499])
        assertEquals(REMOTE_PAGE, parsed)
    }

    @Test fun searchAndCarPlayDoNotLoseLateSelections() {
        val mine = List(65) { Playlist("lpl:$it", "Jazz $it", 2, null) }
        assertEquals(mine, myPlaylists("jazz", mine + mine))
        for (index in listOf(0, 99, 100, 2499, 2500)) {
            val base = queueWindowStart(2501, index, 100)
            assertTrue(index in base until base + 100)
            assertTrue(base >= 0 && base + 100 <= 2501)
        }
    }

    @Test fun shuffleScalesWithQueueAndSkipsRecentItems() {
        EngineHistory.clear()
        try {
            repeat(300) { EngineHistory.push(it, 300) }
            assertEquals(300, EngineHistory.size())
            repeat(500) { assertFalse(EngineHistory.pickNextShuffle(301, 300) in 296..300) }
            repeat(300) { assertEquals(299 - it, EngineHistory.popValid(301, 300)) }
            assertEquals(1, EngineHistory.pickNextShuffle(2, 0))
        } finally { EngineHistory.clear() }
    }

    @Test fun deepScanReusesHeadersAndDropsMissingFiles() {
        val root = temp()
        val dir = File(root, "sub/".repeat(19)).apply { mkdirs() }
        val song = File(dir, "A - Title.mp3").apply { writeText("abc") }
        val cache = File(root, "durations.json")
        runCatching { Files.createSymbolicLink(File(dir, "cycle").toPath(), root.toPath()) }
        var calls = 0
        fun scan() = DesktopLibrary.scan(root, cache) { calls++; 1000L }
        assertEquals("Title", scan().single().title)
        assertEquals(1000L, scan().single().durationMs)
        assertEquals(1, calls)
        song.appendText("changed")
        scan()
        assertEquals(2, calls)
        song.delete()
        assertTrue(scan().isEmpty())
    }

    @Test fun customMixSettingsAreNotEvicted() {
        TestEnv.init(); MixPlanner.load()
        val pair = MixPair(MixStyle(), 12000, 2000)
        val keys = List(1005) { "cleanup$it" to "cleanupNext" }
        try {
            MixPlanner.savePairs(keys.associateWith { pair })
            MixPlanner.load()
            assertEquals(pair, MixPlanner.pair("cleanup0", "cleanupNext"))
        } finally { MixPlanner.savePairs(keys.associateWith { null }) }
    }

    @Test fun concurrentLegacyRequestsShareOneResolution() = runBlocking<Unit> {
        TestEnv.init(); Store.init()
        val source = Plugins.importAll("""
            // @id _shared_stream
            // @name shared
            // @type source
            // @version 1.0.0
            // @api 3
            let n = 0;
            nk.register({ search() { return []; }, async stream() { n++; await nk.sleep(120); return { url: 'https://example.org/' + n }; }, count() { return n; } });
        """.trimIndent())
        try {
            val id = "@${source.id}:one"
            val results = List(10) { i -> async { SourcePlayback.resolve(id, 3, if (i % 2 == 0) MediaPurpose.PRELOAD else MediaPurpose.PLAYBACK) } }.awaitAll()
            assertEquals(1, (source.call("count") as Number).toInt())
            assertTrue(results.all { it.stream?.url == "https://example.org/1" })
            SourcePlayback.forget(id)
            assertNotNull(SourcePlayback.resolve(id, 3, MediaPurpose.PLAYBACK).stream)
            assertEquals(2, (source.call("count") as Number).toInt())
        } finally { Plugins.delete(source.id) }
    }
}
