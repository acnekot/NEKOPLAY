package cc.catsuki.nekoplay

import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** 投放会话（#143）：cast:true 自动切过去、本机停下；设备报不出进度时不推算；结束时说清楚 */
class RemoteCastTest {
    private var paused = 0
    private val oldStarted = Remote.castStarted

    @BeforeTest fun setUp() {
        TestEnv.init(); Remote.reset(); Remote.notice.value = null
        paused = 0; Remote.castStarted = { paused++ }
    }
    @AfterTest fun tearDown() { Plugins.delete("_c143"); Remote.reset(); Remote.notice.value = null; Remote.castStarted = oldStarted }

    private val src = """
        // @id _c143
        // @name c143
        // @type feature
        // @version 1.0.0
        // @api 4
        // @permissions player.remote
        nk.registerFeature({
          async reg(o) { return await nk.player.session.registerProvider(o); },
          async upd(sid, o) { return await nk.player.session.update(sid, o); },
          async del(sid, msg) { return await nk.player.session.unregister(sid, { message: msg }); },
          onRemoteCommand(c) { return { ok: true }; },
        });
    """.trimIndent()

    private fun snap(playing: Boolean, pos: Long, known: Boolean = true) = JSONObject()
        .put("track", JSONObject().put("title", "甲").put("artist", "A").put("duration", 200_000))
        .put("playing", playing).put("position", pos).put("duration", 200_000).put("positionKnown", known)

    @Test fun castSessionTakesOverTheUiAndStopsLocalPlayback() = runBlocking<Unit> {
        assertEquals(3, PluginFeatures.LEVELS["player.remote"])
        val s = Plugins.importAll(src)
        s.call("reg", JSONObject().put("name", "小米音箱").put("cast", true).put("ops", org.json.JSONArray().put("play").put("pause").put("seek")).put("snapshot", snap(true, 5_000)))
        val a = Remote.active.value
        assertTrue(a != null && a.cast, "投放会话注册后直接切过去")
        assertEquals(1, paused, "本机停下不出声")
        assertTrue(Now.posKnown.value)
        assertEquals("甲", Now.state.value.current?.title)
        assertTrue(Now.position.value >= 5_000)
    }

    @Test fun unknownPositionIsNotExtrapolated() = runBlocking<Unit> {
        val s = Plugins.importAll(src)
        val sid = s.call("reg", JSONObject().put("name", "小米音箱").put("cast", true).put("snapshot", snap(true, 5_000))) as String
        s.call("upd", sid, JSONObject().put("snapshot", snap(true, 0, known = false)))
        assertFalse(Now.posKnown.value)
        Thread.sleep(300)
        assertEquals(0L, Now.position.value, "拿不到可靠进度时不往前推")
        // 不写 positionKnown 的快照沿用上次
        s.call("upd", sid, JSONObject().put("snapshot", JSONObject().put("playing", false)))
        assertFalse(Now.posKnown.value)
        s.call("upd", sid, JSONObject().put("snapshot", snap(false, 42_000)))
        assertTrue(Now.posKnown.value)
        assertEquals(42_000L, Now.position.value)
    }

    @Test fun endingACastSaysSoAndSwitchesBack() = runBlocking<Unit> {
        val s = Plugins.importAll(src)
        val sid = s.call("reg", JSONObject().put("name", "小米音箱").put("cast", true).put("snapshot", snap(true, 0))) as String
        s.call("del", sid, "设备停止了播放")
        assertFalse(Now.remote)
        assertEquals("设备停止了播放：小米音箱", Remote.notice.value)
        // 不给说明时用默认的
        val sid2 = s.call("reg", JSONObject().put("name", "小米音箱").put("cast", true).put("snapshot", snap(true, 0))) as String
        s.call("del", sid2, "")
        assertEquals(tr("投放已结束") + "：小米音箱", Remote.notice.value)
    }

    @Test fun servedUrlMapsBackOnlyForItsOwner() {
        assertEquals(null, LanCast.servedTrack("nobody", "http://192.168.1.2:1234/x"))
    }
}
