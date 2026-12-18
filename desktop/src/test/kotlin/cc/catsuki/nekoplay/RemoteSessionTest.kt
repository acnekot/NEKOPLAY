package cc.catsuki.nekoplay

import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.json.JSONArray
import org.json.JSONObject
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** 远端会话（#57）：选了远端后界面读远端、命令转给插件；断开时不发也不落到本机；插件关掉切回本机 */
class RemoteSessionTest {
    @BeforeTest fun setUp() { TestEnv.init(); Remote.reset(); Remote.notice.value = null }
    @AfterTest fun tearDown() { Plugins.delete("_r57"); Remote.reset(); Remote.notice.value = null }

    private fun plugin(perms: String) = """
        // @id _r57
        // @name r57
        // @type feature
        // @version 1.0.0
        // @api 4
        // @permissions $perms
        nk.registerFeature({
          async reg(o) { return await nk.player.session.registerProvider(o); },
          async upd(sid, o) { return await nk.player.session.update(sid, o); },
          async del(sid) { return await nk.player.session.unregister(sid); },
          async target() { return await nk.player.session.target(); },
          onRemoteCommand(c) {
            const l = nk.store.get('cmds') || []; l.push(c); nk.store.set('cmds', l);
            if (c.op === 'next') return { ok: true, snapshot: { itemId: 'b', playing: true, position: 0 } };
            if (c.op === 'seek') return { ok: false, message: '那边拒绝了' };
            return { ok: true };
          },
          onSessionTarget(e) { nk.store.set('sel', e); },
        });
    """.trimIndent()

    private val snap = JSONObject().put("queue", JSONArray()
        .put(JSONObject().put("title", "甲").put("artist", "A").put("duration", 200_000))
        .put(JSONObject().put("title", "乙").put("artist", "B").put("duration", 180_000)))
        .put("items", JSONArray().put("a").put("b")).put("itemId", "a").put("playing", true).put("position", 1000).put("mode", "shuffle")

    private suspend fun until(cond: () -> Boolean) = withTimeout(5000) { while (!cond()) delay(10) }
    private fun cmds(s: JsSource) = s.storeRaw("cmds")?.let { JSONArray(it) } ?: JSONArray()

    @Test fun remoteSessionDrivesTheUiAndReceivesCommands() = runBlocking<Unit> {
        val s = Plugins.importAll(plugin("player.remote"))
        val sid = s.call("reg", JSONObject().put("name", "客厅电脑").put("platform", "windows").put("snapshot", snap)) as String
        val r = Remote.sessions.value.single()
        assertEquals("客厅电脑", r.name); assertFalse(Now.remote, "注册了不等于选中")
        assertEquals("local", (s.call("target") as JSONObject).getString("kind"))
        val local = Engine.state.value

        Remote.select(r.key)
        assertTrue(Now.remote); assertEquals("甲", Now.state.value.current?.title); assertEquals(Mode.SHUFFLE, Now.state.value.mode); assertTrue(Now.isPlaying)
        until { s.storeRaw("sel")?.contains("true") == true }
        assertEquals(sid, (s.call("target") as JSONObject).getString("session"))
        val p0 = Now.position.value; delay(400)
        assertTrue(Now.position.value >= p0 + 300, "进度按采样点往前推：${Now.position.value}")

        Ctl.next()
        until { cmds(s).length() == 1 && Now.state.value.current?.title == "乙" }
        assertEquals("next", cmds(s).getJSONObject(0).getString("op")); assertEquals(sid, cmds(s).getJSONObject(0).getString("session"))
        Ctl.playAt(0); until { cmds(s).length() == 2 }
        assertEquals("a", cmds(s).getJSONObject(1).getString("item"))
        Ctl.enqueue(Track("@ncm:42", "丙", "C", "", 1000, null)); until { cmds(s).length() == 3 }
        val t = cmds(s).getJSONObject(2).getJSONArray("tracks").getJSONObject(0)
        assertEquals("plugin", t.getString("kind")); assertEquals("42", t.getString("id"))
        Ctl.seek(5000)
        assertTrue(Now.position.value in 5000..5500, "拖进度先在本机挪过去")
        until { Remote.notice.value == "那边拒绝了" }
        assertTrue(Engine.state.value === local, "远端命令不碰本机引擎")

        // 断开：保留目标，命令不发、不落到本机
        s.call("upd", sid, JSONObject().put("connected", false).put("error", "网络断了"))
        Remote.notice.value = null
        Ctl.toggle()
        assertTrue(Remote.notice.value!!.contains(tr("设备已断开，这次操作没有发出"))); assertEquals(r.key, Remote.active.value?.key)
        delay(200); assertEquals(4, cmds(s).length(), "断开后没有再发")
        assertTrue(Engine.state.value === local)
        Ctl.startFm(); assertTrue(Remote.notice.value!!.contains(tr("正在控制别的设备，切回本机后再用这个功能")))

        // 插件关掉：切回本机并提示
        Plugins.get("_r57")!!.close().join()
        assertNull(Remote.active.value); assertTrue(Remote.sessions.value.isEmpty()); assertFalse(Now.remote)
        assertTrue(Remote.notice.value!!.contains(tr("远端会话已关闭，已切回本机")))
    }

    @Test fun lateRemoteSelectionSurvivesSnapshotAndPaging() = runBlocking<Unit> {
        val s = Plugins.importAll(plugin("player.remote"))
        val queue = JSONArray(List(2501) { JSONObject().put("title", "Song$it") })
        val snapshot = JSONObject().put("queue", queue).put("index", 2304)
        Remote.register(s, JSONObject().put("name", "Test").put("snapshot", snapshot))
        val remote = Remote.sessions.value.single()
        assertEquals("Song2304", remote.state.current?.title)
        assertEquals("i2304", remote.items[2304])
        assertEquals(2501, remote.state.queue.size)
    }

    @Test fun unregisterAndPermission() = runBlocking<Unit> {
        assertFailsWith<Exception> { Plugins.importAll(plugin("storage")).call("reg", JSONObject().put("name", "x")) }
        Plugins.delete("_r57")
        val s = Plugins.importAll(plugin("player.remote"))
        assertFailsWith<Exception> { s.call("reg", JSONObject()) }
        val sid = s.call("reg", JSONObject().put("name", "手机").put("ops", JSONArray().put("play").put("pause"))) as String
        Remote.select(Remote.sessions.value.single().key)
        Ctl.next(); assertTrue(Remote.notice.value!!.contains(tr("这台设备不支持这个操作")))
        s.call("del", sid)
        assertNull(Remote.active.value); assertTrue(Remote.sessions.value.isEmpty())
    }
}
