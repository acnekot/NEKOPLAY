package cc.catsuki.nekoplay

import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

/** #57：队列项 ID 与带回执的播放命令 */
class PlayerSessionTest {
    private class FakeAudio : Audio {
        override var listener: Audio.Listener? = null
        @Volatile var playing = false
        @Volatile var open = false
        @Volatile var pos = 0L
        override fun open(url: String?, cacheKey: String, startMs: Long, autoplay: Boolean, meta: Track) { open = true; pos = startMs; if (autoplay) play() else playing = false }
        override fun play() { playing = true; listener?.onPlaying(true) }
        override fun pause() { if (playing) { playing = false; listener?.onPlaying(false) } }
        override fun seek(ms: Long) { pos = ms }
        override val isPlaying get() = playing
        override val idle get() = !open
        override val position get() = pos
        override val buffered = 0L
        override fun isCached(key: String) = false
        override fun cacheBytes() = 0L
        override fun clearCache() {}
        override var volume = 1f
        override fun applyFx(fx: Fx) {}
    }
    private lateinit var real: PlatImpl
    private val fake = FakeAudio()

    @BeforeTest fun setUp() {
        TestEnv.init(); real = Plat.impl
        Plat.impl = object : PlatImpl by real { override val audio: Audio = fake }
        Store.init(); Engine.init()
    }
    @AfterTest fun tearDown() { Plugins.delete("_e57"); kotlinx.coroutines.runBlocking(kotlinx.coroutines.Dispatchers.Main) { Engine.pause() }; fake.listener = null; Plat.impl = real }

    @Test fun itemIdsSurviveEditsAndTellDuplicatesApart() {
        var n = 0
        val fresh = { "n${n++}" }
        val ids = QueueItems.remap(emptyList(), emptyList(), listOf("a", "b", "a"), fresh)
        assertEquals(listOf("n0", "n1", "n2"), ids)
        // 删掉中间、在前面插一首：保留的项 ID 不变
        assertEquals(listOf("n3", "n0", "n2"), QueueItems.remap(listOf("a", "b", "a"), ids, listOf("c", "a", "a"), fresh))
        // 移动：同曲目就近配对，ID 跟着走
        assertEquals(listOf("n1", "n2", "n0"), QueueItems.remap(listOf("a", "b", "a"), ids, listOf("b", "a", "a"), fresh))
        assertEquals(listOf("n2", "n1", "n0").toSet(), QueueItems.remap(listOf("a", "b", "a"), ids, listOf("a", "a", "b"), fresh).toSet())
    }

    private val script = """
        // @id _e57
        // @name e57
        // @type feature
        // @version 1.0.0
        // @api 4
        // @permissions storage, player.control
        nk.registerFeature({
          snap() { return nk.player.snapshot({ queue: true }); },
          async run(c) { return await nk.player.execute(c); },
        });
    """.trimIndent()

    private fun t(i: Int) = JSONObject().put("id", "loc57_$i").put("title", "T$i").put("artist", "A").put("duration", 180000).put("src", "file:///nonexistent/57_$i.mp3")
    private fun tracks(vararg i: Int) = JSONArray(i.map { t(it) })
    private fun items(s: JSONObject) = s.getJSONArray("items").let { a -> (0 until a.length()).map { a.getString(it) } }
    private fun titles(s: JSONObject) = s.getJSONArray("queue").let { a -> (0 until a.length()).map { a.getJSONObject(it).getString("title") } }

    @Test fun commandsCheckExpectationsAndReportWhatHappened() = runBlocking<Unit> {
        val s = Plugins.importAll(script)
        // 先让本机认识这几首本地歌（插件传的是本体 id，本体按已知曲目补全文件地址）
        Engine.playList(listOf(0, 1, 2, 9).map { Track("loc57_$it", "T$it", "A", "", 180_000, null, src = "file:///nonexistent/57_$it.mp3") }, 0); Engine.pause()
        val r = s.call("run", JSONObject().put("op", "replace").put("tracks", tracks(0, 1, 0, 2)).put("index", 1).put("position", 5000).put("play", false)) as JSONObject
        assertTrue(r.getBoolean("ok"), r.toString())
        var snap = s.call("snap") as JSONObject
        assertEquals(listOf("T0", "T1", "T0", "T2"), titles(snap))
        val ids = items(snap)
        assertEquals(4, ids.toSet().size)              // 重复的 T0 也有各自的 ID
        assertEquals(ids[1], snap.getString("itemId"))
        assertTrue(snap.getString("sessionId").length == 16)
        assertFalse(snap.getBoolean("playing"))

        // 期望的队列修订号不对：冲突，不执行
        val qrev = snap.getLong("queueRev")
        val c = s.call("run", JSONObject().put("op", "remove").put("item", ids[3]).put("expect", JSONObject().put("queueRev", qrev - 1))) as JSONObject
        assertEquals("conflict", c.getString("reason"))
        assertEquals(4, (s.call("snap") as JSONObject).getInt("queueSize"))

        // 移除第二个 T0（按项 ID，不是按曲目）
        val rm = s.call("run", JSONObject().put("op", "remove").put("item", ids[2]).put("expect", JSONObject().put("queueRev", qrev))) as JSONObject
        assertTrue(rm.getBoolean("ok")); assertEquals(qrev + 1, rm.getLong("queueRev"))
        snap = s.call("snap") as JSONObject
        assertEquals(listOf("T0", "T1", "T2"), titles(snap)); assertEquals(listOf(ids[0], ids[1], ids[3]), items(snap))
        assertEquals(ids[1], snap.getString("itemId"))

        // 插到当前后面、移动、不能删正在放的
        assertTrue((s.call("run", JSONObject().put("op", "add").put("tracks", tracks(9)).put("after", "current")) as JSONObject).getBoolean("ok"))
        snap = s.call("snap") as JSONObject
        assertEquals(listOf("T0", "T1", "T9", "T2"), titles(snap)); assertEquals(1, snap.getInt("index"))
        assertTrue((s.call("run", JSONObject().put("op", "move").put("item", ids[1]).put("to", 3)) as JSONObject).getBoolean("ok"))
        snap = s.call("snap") as JSONObject
        assertEquals(listOf("T0", "T9", "T2", "T1"), titles(snap)); assertEquals(3, snap.getInt("index")); assertEquals(ids[1], snap.getString("itemId"))
        assertEquals("invalid", (s.call("run", JSONObject().put("op", "remove").put("item", ids[1])) as JSONObject).getString("reason"))
        assertEquals("not_found", (s.call("run", JSONObject().put("op", "playItem").put("item", "nope")) as JSONObject).getString("reason"))

        // 当前项期望不符：切歌不执行
        val other = items(snap)[0]
        assertEquals("conflict", (s.call("run", JSONObject().put("op", "next").put("expect", JSONObject().put("item", other))) as JSONObject).getString("reason"))
        // 播放指定项（同一首歌的另一项），等到真的开始
        val p = s.call("run", JSONObject().put("op", "playItem").put("item", other).put("position", 1000).put("wait", true)) as JSONObject
        assertTrue(p.getBoolean("ok"), p.toString()); assertTrue(p.getBoolean("settled"))
        snap = s.call("snap") as JSONObject
        assertEquals(other, snap.getString("itemId")); assertTrue(snap.getBoolean("playing"))
        assertTrue((s.call("run", JSONObject().put("op", "pause")) as JSONObject).getBoolean("ok"))
        assertFalse((s.call("snap") as JSONObject).getBoolean("playing"))
        assertEquals("invalid", (s.call("run", JSONObject().put("op", "fly")) as JSONObject).getString("reason"))
        assertNotEquals(0L, (s.call("snap") as JSONObject).getLong("rev"))
    }
}
