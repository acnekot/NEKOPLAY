package cc.catsuki.nekoplay

import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** #57：本地曲目引用与接力事务（两台设备在同一个测试进程里扮演） */
class HandoffTxTest {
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
    private val dir = File(System.getProperty("java.io.tmpdir"), "nk57tx").apply { mkdirs() }
    private lateinit var songs: List<Track>

    @BeforeTest fun setUp() {
        TestEnv.init(); real = Plat.impl
        Plat.impl = object : PlatImpl by real { override val audio: Audio = fake }
        Store.init(); Engine.init()
        songs = (0..2).map { i ->
            val f = File(dir, "s$i.mp3").apply { writeBytes(ByteArray(1000 + i)) }
            Track("local:tx$i", "歌$i", "歌手", "专辑", 200_000L + i, null, src = f.toURI().toString())
        }
        LocalMusic.list.value = songs
        HandoffTx.ttlMs = 60_000L
    }
    @AfterTest fun tearDown() {
        runBlocking(Dispatchers.Main) { Engine.pause() }; fake.listener = null; HostAsk.queue.toList().forEach { HostAsk.cancel(it) }
        Plugins.delete("_t57"); LocalMusic.list.value = emptyList(); Plat.impl = real; dir.deleteRecursively() }

    private val script = """
        // @id _t57
        // @name t57
        // @type feature
        // @version 1.0.0
        // @api 4
        // @permissions storage, player.control
        nk.registerFeature({
          refs() { return nk.player.snapshot({ queue: true }).queue.map(t => nk.player.refOf(t)); },
          snap() { return nk.player.snapshot({ queue: false }); },
          async resolve(r) { return await nk.player.resolveTrack(r); },
          async prep(o) { return await nk.player.handoff.prepareTx(o); },
          async freeze(o) { return await nk.player.handoff.freeze(o); },
          async commit(o) { return await nk.player.handoff.commit(o); },
          async abort(o) { return await nk.player.handoff.abort(o); },
          async status(id, role) { return await nk.player.handoff.status(id, role); },
          async takeover(o) { return await nk.player.handoff.takeover(o); },
        });
    """.trimIndent()

    private suspend fun main(f: () -> Unit) = withContext(Dispatchers.Main) { f() }
    private suspend fun until(cond: () -> Boolean) = withTimeout(5000) { while (!cond()) delay(20) }

    @Test fun localTracksTravelWithoutPaths() = runBlocking<Unit> {
        val s = Plugins.importAll(script)
        main { Engine.playList(songs, 0) }; main { Engine.pause() }
        val refs = s.call("refs") as JSONArray
        val r0 = refs.getJSONObject(0)
        assertEquals("local", r0.getString("kind")); assertEquals(1000L, r0.getLong("size"))
        assertFalse(r0.toString().contains(dir.name))           // 不带路径
        val ok = s.call("resolve", r0) as JSONObject
        assertTrue(ok.getBoolean("ok")); assertTrue(ok.getBoolean("exact")); assertEquals("local:tx0", ok.getJSONObject("track").getString("id"))
        val miss = s.call("resolve", JSONObject(r0.toString()).put("title", "没有这首")) as JSONObject
        assertEquals("no_local_copy", miss.getString("reason"))
        File(dir, "s1.mp3").delete()
        assertEquals("unreadable", (s.call("resolve", refs.getJSONObject(1)) as JSONObject).getString("reason"))
    }

    @Test fun handoffIsPreparedFrozenAndCommittedOnce() = runBlocking<Unit> {
        val s = Plugins.importAll(script)
        // 「原设备」：在放第二首，进度 42 秒
        main { Engine.playList(songs, 1) }; until { Engine.state.value.playing }
        main { Engine.seek(42_000L) }
        val refs = s.call("refs") as JSONArray
        val item = (s.call("snap") as JSONObject).getString("itemId")

        // 「目标」准备：只检查当前曲目，不动自己的队列
        val before = Engine.state.value.queue
        val p = s.call("prep", JSONObject().put("tracks", refs).put("index", 1)) as JSONObject
        assertTrue(p.getBoolean("ok"), p.toString())
        val tx = p.getString("txId")
        assertTrue(Engine.state.value.queue === before); assertTrue(Engine.state.value.playing)
        assertEquals("prepared", (s.call("status", tx, "target") as JSONObject).getString("state"))

        // 「原设备」冻结：期望不符就冲突，不停
        assertEquals("conflict", (s.call("freeze", JSONObject().put("txId", tx).put("expect", JSONObject().put("item", "nope"))) as JSONObject).getString("reason"))
        assertTrue(Engine.state.value.playing)
        val f = s.call("freeze", JSONObject().put("txId", tx).put("expect", JSONObject().put("item", item))) as JSONObject
        assertTrue(f.getBoolean("ok")); assertTrue(f.getBoolean("wasPlaying")); assertEquals(42_000L, f.getLong("position")); assertEquals(1, f.getInt("index"))
        assertFalse(Engine.state.value.playing)
        assertEquals(f.toString(), (s.call("freeze", JSONObject().put("txId", tx)) as JSONObject).toString())   // 重复冻结返回同一结果

        // 「目标」提交：按最终快照，原来在放就接着放
        main { Engine.playList(listOf(songs[2]), 0) }; main { Engine.pause() }   // 目标设备原本在听别的
        val c = s.call("commit", JSONObject().put("txId", tx).put("snapshot", f)) as JSONObject
        assertTrue(c.getBoolean("ok"), c.toString()); assertEquals("committed", c.getString("state"))
        val st = Engine.state.value
        assertEquals(listOf("local:tx0", "local:tx1", "local:tx2"), st.queue.map { it.id }); assertEquals(1, st.index); assertTrue(st.playing)
        assertEquals(42_000L, fake.pos)
        assertEquals(c.toString(), (s.call("commit", JSONObject().put("txId", tx).put("snapshot", f)) as JSONObject).toString())
        assertEquals("too_late", (s.call("abort", JSONObject().put("txId", tx).put("role", "target")) as JSONObject).getString("reason"))
        assertEquals("unknown", (s.call("status", "ffff", "") as JSONObject).getString("state"))
    }

    @Test fun pausedSessionsStayPausedAndExpiredOnesCannotCommit() = runBlocking<Unit> {
        val s = Plugins.importAll(script)
        // 先等真的放起来再暂停，免得暂停落在加载中被「打开后自动播放」盖掉
        main { Engine.playList(songs, 0) }; until { Engine.state.value.playing }
        main { Engine.pause() }; until { !Engine.state.value.playing }
        val refs = s.call("refs") as JSONArray
        val tx = (s.call("prep", JSONObject().put("tracks", refs).put("index", 0)) as JSONObject).getString("txId")
        val f = s.call("freeze", JSONObject().put("txId", tx)) as JSONObject
        assertFalse(f.getBoolean("wasPlaying"))
        val c = s.call("commit", JSONObject().put("txId", tx).put("snapshot", f)) as JSONObject
        assertTrue(c.getBoolean("ok"), c.toString()); assertFalse(Engine.state.value.playing)

        HandoffTx.ttlMs = 5_000L
        val tx2 = (s.call("prep", JSONObject().put("tracks", refs).put("index", 0).put("ttl", 5_000)) as JSONObject).getString("txId")
        assertEquals("prepared", (s.call("status", tx2, "target") as JSONObject).getString("state"))
        // 取消后不能再提交
        assertTrue((s.call("abort", JSONObject().put("txId", tx2)) as JSONObject).getBoolean("ok"))
        assertEquals("aborted", (s.call("commit", JSONObject().put("txId", tx2).put("snapshot", f)) as JSONObject).getString("reason"))
        // 准备不了的歌：明确原因
        val bad = s.call("prep", JSONObject().put("tracks", JSONArray().put(JSONObject().put("kind", "plugin").put("plugin", "nope").put("id", "1"))).put("index", 0)) as JSONObject
        assertEquals("plugin_missing", bad.getString("reason"))
    }

    @Test fun takeoverAsksFirst() = runBlocking<Unit> {
        val s = Plugins.importAll(script)
        main { Engine.playList(songs, 0) }; main { Engine.pause() }
        val refs = s.call("refs") as JSONArray
        val no = async { s.call("takeover", JSONObject().put("tracks", refs).put("index", 2).put("position", 5000)) }
        val q = withTimeout(5000) { while (HostAsk.queue.none { it.pid == s.id }) delay(10); HostAsk.queue.first { it.pid == s.id } }
        HostAsk.cancel(q)
        assertEquals("cancelled", (no.await() as JSONObject).getString("reason"))
        assertEquals(0, Engine.state.value.index)
        val yes = async { s.call("takeover", JSONObject().put("tracks", refs).put("index", 2).put("position", 5000)) }
        HostAsk.submit(withTimeout(5000) { while (HostAsk.queue.none { it.pid == s.id }) delay(10); HostAsk.queue.first { it.pid == s.id } }, JSONObject())
        assertTrue((yes.await() as JSONObject).getBoolean("ok"))
        assertEquals(2, Engine.state.value.index); assertTrue(Engine.state.value.playing)
    }
}
