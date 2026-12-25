package cc.catsuki.nekoplay

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.unit.Density
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.jetbrains.skia.EncodedImageFormat
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import kotlin.math.abs
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** 播放设备面板（#107）：投放设备由插件报、点选转给插件；远端音量要声明才有；三种状态都能渲染 */
class DevicePanelTest {
    @BeforeTest fun setUp() { TestEnv.init(); Remote.reset(); Remote.notice.value = null; CastTargets.devices.value = emptyList() }
    @AfterTest fun tearDown() {
        AudioOut.reportOutputs(emptyList()); AudioOut.update(AudioOut.Route()); AudioOut.chooser = null
        Plugins.delete("_cast107"); Plugins.delete("_r107"); Plugins.delete("_r107k"); Remote.reset(); Remote.notice.value = null; CastTargets.devices.value = emptyList()
    }

    private val castPlugin = """
        // @id _cast107
        // @name cast107
        // @type feature
        // @version 1.0.0
        // @api 4
        // @permissions storage
        nk.registerFeature({
          async castDevices() {
            const on = nk.store.get('on');
            return [{ id: 'tv', name: '客厅电视', sub: 'DLNA', active: on === 'tv' }, { id: 'spk', name: '小米音箱', active: on === 'spk' },
                    { id: '', name: '没有 id' }, { id: 'x', name: '' }];
          },
          async onCast(e) {
            if (e.id === 'spk') return { ok: false, message: '音箱没有回应' };
            nk.store.set('on', e.id); return { ok: true, toast: '已投到 ' + e.id };
          },
        });
    """.trimIndent()

    private suspend fun until(cond: () -> Boolean) = withTimeout(5000) { while (!cond()) delay(10) }

    @Test fun parseDropsBadEntries() {
        val a = JSONArray().put(JSONObject().put("id", "a").put("name", "甲")).put(JSONObject().put("id", "a").put("name", "重复"))
            .put(JSONObject().put("name", "没 id")).put(JSONObject().put("id", "b").put("name", "  "))
        assertEquals(listOf("甲"), CastTargets.parse("p", a).map { it.name })
        assertEquals(listOf("甲"), CastTargets.parse("p", JSONObject().put("devices", a)).map { it.name })
        assertTrue(CastTargets.parse("p", "nope").isEmpty())
        val many = JSONArray().apply { repeat(40) { put(JSONObject().put("id", "d$it").put("name", "D$it")) } }
        assertEquals(CastTargets.MAX_PER_PLUGIN, CastTargets.parse("p", many).size)
    }

    @Test fun castDevicesComeFromPluginsAndSelectGoesBack() = runBlocking<Unit> {
        Plugins.importAll(castPlugin)
        assertTrue(CastTargets.available)
        CastTargets.refresh()
        until { !CastTargets.searching.value && CastTargets.devices.value.isNotEmpty() }
        assertEquals(listOf("客厅电视", "小米音箱"), CastTargets.devices.value.map { it.name })
        assertFalse(CastTargets.devices.value.any { it.active })
        CastTargets.select(CastTargets.devices.value.first())
        until { CastTargets.devices.value.firstOrNull { it.id == "tv" }?.active == true }
        assertEquals("已投到 tv", Remote.notice.value)
        CastTargets.select(CastTargets.devices.value.first { it.id == "spk" })
        until { Remote.notice.value == "音箱没有回应" }
        Plugins.get("_cast107")!!.close().join()
        assertTrue(CastTargets.devices.value.isEmpty(), "插件关掉后它报的设备撤掉")
    }

    private val remotePlugin = """
        // @id _r107
        // @name r107
        // @type feature
        // @version 1.0.0
        // @api 4
        // @permissions player.remote
        nk.registerFeature({
          async reg(o) { return await nk.player.session.registerProvider(o); },
          onRemoteCommand(c) { nk.store.set('last', c); return { ok: true }; },
        });
    """.trimIndent()

    @Test fun remoteVolumeNeedsDeclaredOp() = runBlocking<Unit> {
        val s = Plugins.importAll(remotePlugin)
        s.call("reg", JSONObject().put("name", "默认"))
        s.call("reg", JSONObject().put("name", "能调音量").put("ops", JSONArray().put("play").put("volume"))
            .put("snapshot", JSONObject().put("volume", .3)))
        val (plain, vol) = Remote.sessions.value
        assertFalse("volume" in plain.ops, "省略 ops 时不算支持音量")
        assertFalse(DeviceVolume.supported(plain))
        assertTrue(DeviceVolume.supported(vol)); assertEquals(.3f, DeviceVolume.value(vol), .001f)
        DeviceVolume.set(vol, .8f, done = true)
        until { s.storeRaw("last")?.contains("volume") == true }
        assertEquals(.8, JSONObject(s.storeRaw("last")!!).getDouble("volume"), .001)
        assertEquals(.8f, Remote.sessions.value.first { it.key == vol.key }.volume, .001f, "先在本机记下新音量")
        assertTrue(DeviceVolume.supported(null), "本机总能调")
    }

    /** 控制别的设备时，Ctrl + ↑ / ↓ 调的是那台，本机音量不动；那台不支持时提示，也不去动本机的 */
    @Test fun volumeKeysFollowTheControlledDevice() = runBlocking<Unit> {
        val s = Plugins.importAll(remotePlugin.replace("_r107", "_r107k")) // 换个 id：插件的存储删了还在，别和上一条测试抢 last
        s.call("reg", JSONObject().put("name", "不能调"))
        s.call("reg", JSONObject().put("name", "能调音量").put("ops", JSONArray().put("play").put("volume"))
            .put("snapshot", JSONObject().put("volume", .3)))
        val (plain, vol) = Remote.sessions.value
        val keepNav = Keys.nav; val keepVol = Vol.v
        try {
            Keys.nav = Nav(); Vol.set(.5f)
            Remote.select(vol.key)
            assertTrue(Keys.handleCtrl(Key.DirectionUp, true)); assertTrue(Keys.handleCtrl(Key.DirectionUp, true))
            assertEquals(.4f, DeviceVolume.value(Remote.active.value), .001f, "连按两下加两格")
            until { s.storeRaw("last")?.let { JSONObject(it).optDouble("volume") }?.let { it > .39 } == true }
            assertEquals(.5f, Vol.v, .001f)
            // 连着调很多下：命令不乱序，那台设备最后停在最新的音量上
            repeat(30) { i ->
                for (k in 1..8) DeviceVolume.set(Remote.active.value, (i % 2) * .5f + k * .05f, true)
                val want = (i % 2) * .5 + .4
                until { abs(JSONObject(s.storeRaw("last")!!).optDouble("volume") - want) < .001 }
                delay(20)
                assertEquals(want, JSONObject(s.storeRaw("last")!!).optDouble("volume"), .001, "第 $i 轮")
            }
            Remote.select(plain.key); Remote.notice.value = null
            Keys.handleCtrl(Key.DirectionDown, true)
            assertTrue(Remote.notice.value.orEmpty().contains("不能调"), "${Remote.notice.value}")
            assertEquals(.5f, Vol.v, .001f)
            Remote.select(null)
            Keys.handleCtrl(Key.DirectionDown, true); assertEquals(.45f, Vol.v, .001f, "切回本机又调本机的")
        } finally { Keys.nav = keepNav; Vol.set(keepVol) }
    }

    /** 有设备 / 没设备 / 远端已断开，各渲染一张；设了 SHOT_DIR 时存图 */
    @Test fun renders() = runBlocking<Unit> {
        fun shot(name: String) {
            val nav = Nav().apply { devices = true }
            val scene = ImageComposeScene(412 * 2, 860 * 2, Density(2f)) {
                CompositionLocalProvider(LocalPal provides Dark, LocalNav provides nav) {
                    Box(Modifier.fillMaxSize().background(Dark.page)) { DevicePanel(false) }
                }
            }
            try {
                var img = scene.render(0)
                repeat(30) { img = scene.render((it + 1) * 50_000_000L) }
                System.getenv("SHOT_DIR")?.let { File(it).apply { mkdirs() }.resolve("devices-$name.png").writeBytes(img.encodeToData(EncodedImageFormat.PNG)!!.bytes) }
            } finally { scene.close() }
        }
        shot("none")
        val s = Plugins.importAll(remotePlugin)
        s.call("reg", JSONObject().put("name", "客厅电脑").put("ops", JSONArray().put("play").put("volume")).put("snapshot", JSONObject().put("volume", .6)))
        val cast = Plugins.importAll(castPlugin)
        cast.call("onCast", JSONObject().put("id", "tv"))
        CastTargets.refresh()
        until { !CastTargets.searching.value && CastTargets.devices.value.size == 2 }
        shot("list")
        val sid = Remote.sessions.value.single().sid
        Remote.select(Remote.sessions.value.single().key)
        Remote.update(s, sid, JSONObject().put("connected", false).put("error", "网络断了"))
        shot("offline")
    }

    private val speaker = AudioOut.Route(AudioOut.LOCAL, "", "2")
    private val buds = AudioOut.Route(AudioOut.BLUETOOTH, "SPACE TRAVEL 2 ULTRA", "41")

    /** 系统输出（安卓）：点哪一路就交给平台去切，切完平台再报新的当前输出；只剩扬声器时不算「外接」 */
    @Test fun systemOutputsPickAndReport() {
        val picked = mutableListOf<AudioOut.Route>()
        AudioOut.chooser = { picked += it; AudioOut.update(it) }
        AudioOut.reportOutputs(listOf(speaker, buds)); AudioOut.update(buds)
        assertTrue(AudioOut.external, "走蓝牙算外接输出")
        AudioOut.choose(speaker)
        assertEquals(listOf(speaker), picked)
        assertEquals(speaker, AudioOut.route)
        assertFalse(AudioOut.external)
        AudioOut.chooser = null
        AudioOut.choose(buds)
        assertEquals(speaker, AudioOut.route, "平台没接上时点了也不变")
    }

    /** 蓝牙耳机在出声 / 切回扬声器，各渲染一张（深浅色）；设了 SHOT_DIR 时存图 */
    @Test fun rendersSystemOutputs() {
        val keepLang = Plat.prefs("ui").getString("lang", I18n.AUTO) ?: I18n.AUTO
        I18n.set(I18n.ZH_CN)
        fun shot(name: String, pal: Pal) {
            val nav = Nav().apply { devices = true }
            val scene = ImageComposeScene(412 * 2, 860 * 2, Density(2f)) {
                CompositionLocalProvider(LocalPal provides pal, LocalNav provides nav) {
                    Box(Modifier.fillMaxSize().background(pal.page)) { DevicePanel(false) }
                }
            }
            try {
                var img = scene.render(0)
                repeat(30) { img = scene.render((it + 1) * 50_000_000L) }
                System.getenv("SHOT_DIR")?.let { File(it).apply { mkdirs() }.resolve("devices-$name.png").writeBytes(img.encodeToData(EncodedImageFormat.PNG)!!.bytes) }
            } finally { scene.close() }
        }
        try {
            AudioOut.reportOutputs(listOf(speaker, buds))
            for ((pal, mode) in listOf(Dark to "dark", Light to "light")) {
                AudioOut.update(buds); shot("bt-$mode", pal)
                AudioOut.update(speaker); shot("speaker-$mode", pal)
            }
        } finally { I18n.set(keepLang) }
    }
}
