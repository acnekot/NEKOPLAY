package cc.catsuki.nekoplay

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.json.JSONObject
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** 插件开的播放队列（player.queues）和自己的列表分开放、来回切换 */
class QueueSlotsTest {
    private val pid = "slottest"
    private val key = "slottest/room"
    private var keep = PlayState()
    private fun tracks(tag: String, n: Int) = (1..n).map { Track("$tag$it", "$tag 歌 $it", "歌手", "专辑", 60_000, null) }
    private val mine = tracks("m", 4)
    private val room = tracks("r", 3)

    @BeforeTest fun setUp() { TestEnv.init(); Store.init(); Remote.reset(); QueueSlots.reset(); QueueHistory.clear(); keep = Engine.state.value }
    @AfterTest fun tearDown() { Plugins.delete(pid); QueueSlots.reset(); Engine.state.value = keep; Engine.error.value = null }

    private suspend fun plugin(): JsSource = Plugins.importAll("""
        // @id $pid
        // @name 测试
        // @type feature
        // @version 1.0.0
        // @api 4
        // @permissions player.control, storage
        // @requires player.queues
        nk.registerFeature({
          queues: [{ id: 'room', title: '房间', visibleWhen: '${'$'}store.on' }],
          render(ctx) { return { type: 'text', text: ctx.route }; },
          onAction(a, p) { return a === 'own' ? nk.player.snapshot({ slot: '@own' }) : a === 'snap' ? nk.player.snapshot({ slot: 'room' }) : nk.player.execute(Object.assign({ slot: 'room' }, p)); },
        });
    """.trimIndent())
    private suspend fun JsSource.run(op: String, vararg kv: Pair<String, Any?>) =
        call("onAction", "run", JSONObject().put("op", op).apply { kv.forEach { (k, v) -> put(k, v) } }) as JSONObject
    private suspend fun JsSource.snap() = call("onAction", "snap", JSONObject()) as JSONObject
    private fun json(l: List<Track>) = PluginBridge.tracksJson(l)

    /** 播放器的回调（放不了就跳下一首）都在主线程；在主线程上一口气走完，中间不会插进来改状态 */
    private fun onMain(body: () -> Unit) = runBlocking<Unit> { withContext(Dispatchers.Main) { body() } }

    @Test fun parkedQueueWalksByTime() {
        val q = ParkedQueue(room, 0, 50_000, at = 1_000, playing = true)
        assertEquals(1 to 5_000L, q.advanced(16_000).let { it.index to it.position }, "放完这首进下一首")
        assertEquals(0 to 10_000L, q.advanced(1_000 + 10_000 + 60_000 * 2 + 10_000).let { it.index to it.position }, "到底从头再来")
        assertEquals(0 to 50_000L, q.copy(playing = false).advanced(99_000).let { it.index to it.position }, "停着就不走")
        assertEquals(0 to 5_000L, q.copy(mode = Mode.LOOP_ONE).advanced(16_000).let { it.index to it.position })
        assertEquals(0, q.copy(tracks = room.map { it.copy(durationMs = 0) }).advanced(999_000).index, "不知道多长就不往下猜")
        assertEquals(ParkedQueue(at = 5), ParkedQueue().advanced(5))
    }

    @Test fun openFromCurrentKeepsPlaying() = onMain {
        Engine.state.value = PlayState(mine, 2, playing = true, want = true, queueGen = 7)
        QueueSlots.openFromCurrent(key, locked = false)
        assertEquals(key, QueueSlots.active)
        assertTrue(Engine.state.value.playing, "声音不断")
        assertEquals(mine, Engine.state.value.queue)
        assertFalse(QueueSlots.parked(QueueSlots.OWN)!!.playing)
        // 在这份里加歌、换歌，自己的那份不变
        Engine.editQueue(mine + room, 2)
        assertEquals(mine, QueueSlots.parked(QueueSlots.OWN)!!.tracks)
        // 关掉：这首在自己的列表里，接着放
        QueueSlots.close(key)
        assertTrue(QueueSlots.own); assertTrue(Engine.state.value.playing)
        assertEquals(mine to 2, Engine.state.value.let { it.queue to it.index }); assertEquals(7, Engine.state.value.queueGen, "历史播放还认得这是自己的列表")
    }

    @Test fun switchingKeepsBothLists() = onMain {
        Engine.state.value = PlayState(mine, 1, queueGen = 3, mode = Mode.LOOP_ONE); Engine.position.value = 12_000
        QueueSlots.open(key, locked = true)
        QueueSlots.edit(key) { it.copy(tracks = room).jump(0, 5_000, System.currentTimeMillis(), true) }
        QueueSlots.use(key)
        assertEquals(room to 0, Engine.state.value.let { it.queue to it.index }); assertTrue(Engine.state.value.want, "对方在放，切过来就出声")
        assertTrue(Engine.position.value in 5_000..8_000)
        assertFalse(QueueHistory.owns(Engine.state.value))
        Engine.state.value = Engine.state.value.copy(playing = true) // 测试机上放不出声，当作已经在放
        QueueSlots.use(QueueSlots.OWN)
        Engine.state.value.let { assertEquals(mine to 1, it.queue to it.index); assertEquals(Mode.LOOP_ONE, it.mode); assertEquals(3, it.queueGen); assertFalse(it.want) }
        assertEquals(12_000, Engine.position.value)
        assertTrue(QueueSlots.parked(key)!!.playing, "房间那份接着往下走")
        QueueSlots.use(key); QueueSlots.close(key)
        assertEquals(mine to 1, Engine.state.value.let { it.queue to it.index }); assertEquals(12_000, Engine.position.value); assertNull(QueueSlots.parked(key))
    }

    @Test fun pickingAnotherListLeavesLockedQueue() = onMain {
        Engine.state.value = PlayState(mine, 0, queueGen = 1)
        QueueSlots.open(key, locked = true); QueueSlots.edit(key) { it.copy(tracks = room, index = 0) }; QueueSlots.use(key)
        // 加到队列：进自己的那份，正在听的不变
        Ctl.enqueue(room[2].copy(id = "x")); Ctl.enqueueNext(room[2].copy(id = "y"))
        assertEquals(listOf("m1", "y", "m2", "m3", "m4", "x"), QueueSlots.parked(QueueSlots.OWN)!!.tracks.map { it.id }); assertEquals(room, Engine.state.value.queue)
        Ctl.playList(tracks("n", 2), 1)
        assertTrue(QueueSlots.own); assertEquals("n2", Engine.state.value.current?.id); assertEquals(room, QueueSlots.parked(key)!!.tracks)
        // 没锁的那种：点了别的列表就换进这份里，自己的不动，也不记进历史播放
        QueueSlots.close(key); QueueHistory.clear(); QueueSlots.openFromCurrent(key, locked = false)
        Ctl.playList(mine, 0)
        assertEquals(key, QueueSlots.active); assertEquals(listOf("n1", "n2"), QueueSlots.parked(QueueSlots.OWN)!!.tracks.map { it.id }); assertTrue(QueueHistory.entries.value.isEmpty())
    }

    @Test fun pluginCommandsNeverTouchOwnQueue() = runBlocking<Unit> {
        val s = plugin()
        assertTrue(PluginQueues.shown().none { it.pid == pid }, "开关关着不露出来")
        PluginExtV4.writeStore(pid, "on", true)
        assertEquals(listOf(key to "房间"), PluginQueues.shown().map { it.key to it.title })
        val own = PlayState(mine, 1, queueGen = 5)
        Engine.state.value = own
        assertFalse(s.snap().getBoolean("open")); assertEquals("closed", s.run("play").getString("reason"))
        s.run("openQueue", "locked" to true, "use" to false)
        assertTrue(s.run("replace", "tracks" to json(room), "index" to 1, "position" to 3_000).getBoolean("ok"))
        val snap = s.snap()
        assertTrue(snap.getBoolean("open") && !snap.getBoolean("active") && snap.getBoolean("playing")); assertEquals("r2", snap.getJSONObject("track").getString("id")); assertTrue(snap.getLong("position") in 3_000..20_000)
        val items = snap.getJSONArray("items")
        assertTrue(s.run("add", "tracks" to json(tracks("z", 1)), "after" to "current").getBoolean("ok"))
        assertEquals("not_found", s.run("playItem", "item" to items.getString(0)).getString("reason"), "列表变了，旧的项编号认不出来")
        assertTrue(s.run("playItem", "item" to s.snap().getJSONArray("items").getString(3)).getBoolean("ok")); s.run("pause"); s.run("seek", "position" to 9_000)
        QueueSlots.parked(key)!!.let { assertEquals(listOf("r1", "r2", "z1", "r3"), it.tracks.map { t -> t.id }); assertEquals(3, it.index); assertEquals(9_000, it.position); assertFalse(it.playing) }
        assertEquals("empty", ParkedQueue().let { QueueSlots.edit(key) { _ -> it }; s.run("play").getString("reason") })
        assertEquals(own, Engine.state.value, "自己在听的一点没动")
        assertTrue(s.run("useQueue").getBoolean("ok")); assertEquals(key, QueueSlots.active); assertTrue(s.snap().getBoolean("active"))
        assertTrue(s.run("replace", "tracks" to json(room), "index" to 0, "play" to false).getBoolean("ok"))
        assertEquals(key, QueueSlots.active, "插件换自己那份里的歌，不算用户点了别的"); assertEquals(room, Engine.state.value.queue)
        s.run("closeQueue"); assertEquals(mine to 1, Engine.state.value.let { it.queue to it.index })
        assertEquals("invalid", (s.call("onAction", "run", JSONObject().put("op", "play").put("slot", "other")) as JSONObject).getString("reason"))
    }

    @Test fun steppedQueueWaitsForPlugin() = runBlocking<Unit> {
        val real = Plat.impl
        val audio = object : Audio by real.audio { override var listener: Audio.Listener? = null }
        Plat.impl = object : PlatImpl by real { override val audio: Audio = audio }
        try { Engine.init(); stepped(audio) } finally { Plat.impl = real }
    }
    private suspend fun stepped(audio: Audio) {
        val s = plugin()
        Engine.state.value = PlayState(mine, 1, playing = true, want = true, queueGen = 2)
        s.run("openQueue", "from" to "current", "apart" to true, "advance" to "plugin")
        assertTrue(QueueSlots.stepped); assertTrue(Engine.state.value.playing, "声音不断")
        // 正在用插件这份时，用户自己的列表也读得到
        val own = s.call("onAction", "own", JSONObject()) as JSONObject
        assertEquals(4, own.getJSONArray("queue").length()); assertFalse(own.getBoolean("active"))
        // 换列表不打断：正在放的那首对得上才换
        assertEquals("conflict", s.run("swap", "tracks" to json(room), "index" to 0).getString("reason"))
        val mixed = room + mine[1]
        assertTrue(s.run("swap", "tracks" to json(mixed), "index" to 3).getBoolean("ok"))
        assertEquals(mixed.map { it.id } to 3, Engine.state.value.let { it.queue.map { t -> t.id } to it.index }); assertTrue(Engine.state.value.playing)
        // 放完停住，等插件
        audio.listener!!.onEnded()
        assertEquals(3, Engine.state.value.index); s.snap().let { assertTrue(it.getBoolean("ended")); assertFalse(it.getBoolean("playing")); assertTrue(it.getBoolean("want"), "不是用户按的暂停") }
        Engine.seek(0); assertFalse(s.snap().getBoolean("ended"))
        // 放不了也停住，不跳下一首
        Engine.state.value = Engine.state.value.copy(want = true); audio.listener!!.onError("坏了")
        assertEquals(3, Engine.state.value.index); assertFalse(Engine.state.value.want); assertTrue(s.snap().getBoolean("failed"))
        // 加到队列：进这份；在别处点一张列表：回到自己的，这份不被换掉
        Ctl.enqueue(tracks("z", 1)[0]); assertEquals("z1", Engine.state.value.queue.last().id)
        Ctl.playList(tracks("n", 2), 1)
        assertTrue(QueueSlots.own); assertFalse(QueueSlots.stepped); assertEquals(5, QueueSlots.parked(key)!!.tracks.size); assertEquals("n2", Engine.state.value.current?.id)
        // 停着时也能换列表
        val parked = QueueSlots.parked(key)!!
        assertTrue(s.run("swap", "tracks" to json(listOf(parked.current!!)), "index" to 0).getBoolean("ok")); assertEquals(1, QueueSlots.parked(key)!!.tracks.size)
    }

    @Test fun statusLightAndBackgroundHold() = runBlocking<Unit> {
        val front = AppLife.foreground.value; val idle = SyncHold.idleMs
        suspend fun hold(want: SyncHold.Hold?) = kotlinx.coroutines.withTimeout(5_000) { while (SyncHold.state.value != want) kotlinx.coroutines.delay(20) }
        try {
            val p = plugin()
            assertEquals("closed", p.run("queueStatus", "tone" to "ok", "text" to "在线", "live" to true).getString("reason"), "没开队列不能报")
            Engine.state.value = PlayState(mine, 0, playing = false)
            p.run("openQueue", "from" to "current")
            assertEquals("invalid", p.run("queueStatus", "tone" to "purple").getString("reason"))
            hold(null)
            assertTrue(p.run("queueStatus", "tone" to "ok", "text" to "在线", "live" to true).getBoolean("ok"))
            assertEquals(QueueSlots.Status("ok", "在线", true), QueueSlots.state.value.info[key]?.status)
            hold(SyncHold.Hold("房间", "在线"))
            // 切回自己的列表，状态还在
            QueueSlots.use(QueueSlots.OWN); p.run("queueStatus", "tone" to "bad", "text" to "掉线", "live" to true)
            hold(SyncHold.Hold("房间", "掉线"))
            // 在后台又没在放：到时间就放开；开始放歌或回到前台再保持
            SyncHold.idleMs = 150; AppLife.foreground.value = false
            hold(null)
            Engine.state.value = Engine.state.value.copy(playing = true); hold(SyncHold.Hold("房间", "掉线"))
            kotlinx.coroutines.delay(400); assertEquals("掉线", SyncHold.state.value?.text, "在放歌就不限时间")
            Engine.state.value = Engine.state.value.copy(playing = false); hold(null)
            AppLife.foreground.value = true; hold(SyncHold.Hold("房间", "掉线"))
            p.run("closeQueue"); hold(null)
        } finally { AppLife.foreground.value = front; SyncHold.idleMs = idle }
    }
}
