package cc.catsuki.nekoplay

import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.json.JSONArray
import org.json.JSONObject
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** 生命周期通知、设备身份、二维码（#57） */
class PluginLifeTest {
    private val ids = listOf("_l57_a", "_l57_b")

    @BeforeTest fun setUp() { TestEnv.init(); Plugins.load(); PluginLife.farewellMs = 1500L; AppLife.foreground.value = true }
    @AfterTest fun tearDown() {
        ids.forEach { Plugins.delete(it); Plat.prefs("plugin_$it").edit().clear().apply() }
        HostAsk.queue.toList().forEach { HostAsk.cancel(it) }
        AppLife.foreground.value = true
    }

    private fun plugin(id: String) = """
        // @id $id
        // @name $id
        // @type feature
        // @version 1.0.0
        // @api 4
        // @permissions storage
        const got = [];
        nk.on('onLifecycle', (e) => { got.push(e.type + (e.kind ? ':' + e.kind : '')); nk.store.set('last', e.type); });
        nk.registerFeature({
          got() { return got; },
          me() { return nk.device.identity(); },
          async show(t) { return await nk.ui.qr.show(t, { code: 'ABC-123' }); },
          async read() { return await nk.ui.qr.read(); },
          close() { nk.ui.qr.close(); return true; },
        });
    """.trimIndent()

    private suspend fun until(cond: suspend () -> Boolean) = withTimeout(5000) { while (!cond()) delay(20) }
    private suspend fun waitAsk(pid: String): HostAsk.Req = withTimeout(5000) {
        while (true) { HostAsk.queue.firstOrNull { it.pid == pid }?.let { return@withTimeout it }; delay(10) }
        @Suppress("UNREACHABLE_CODE") error("")
    }
    private suspend fun got(s: JsSource) = (s.call("got") as JSONArray).let { a -> (0 until a.length()).map { a.getString(it) } }

    @Test fun runningPluginsHearForegroundAndNetworkChanges() = runBlocking<Unit> {
        val a = Plugins.importAll(plugin("_l57_a"))
        val b = Plugins.importAll(plugin("_l57_b")); b.close().join()
        AppLife.foreground.value = false
        until { "background" in got(a) }
        AppLife.foreground.value = true
        until { "foreground" in got(a) }

        PluginLife.onNetwork(true, "wifi", "n1")       // 第一次报告只当基准（之前是 unknown 时）
        PluginLife.onNetwork(true, "wifi", "n1")       // 没变化不通知
        PluginLife.onNetwork(false, "none")
        until { "network:none" in got(a) }
        PluginLife.onNetwork(true, "cellular", "n2")
        until { "network:cellular" in got(a) }
        assertEquals(1, got(a).count { it == "network:none" })
        assertFalse(b.isRunning, "没在跑的插件不为生命周期通知被拉起来")
    }

    @Test fun disableAndUninstallGetAChanceToSayGoodbye() = runBlocking<Unit> {
        val a = Plugins.importAll(plugin("_l57_a"))
        assertTrue(a.isRunning)
        Plugins.set("_l57_a", false)
        until { !a.isRunning }
        assertEquals("\"disable\"", a.storeRaw("last"))

        Plugins.set("_l57_a", true)
        val a2 = Plugins.get("_l57_a")!!
        until { a2.isRunning }
        Plugins.delete("_l57_a")
        assertNull(Plugins.get("_l57_a"), "卸载后马上从列表里消失")
        until { !a2.isRunning }
        assertEquals("\"uninstall\"", Plat.prefs("plugin__l57_a").getString("last", null))
    }

    @Test fun eachPluginGetsItsOwnStableDeviceId() = runBlocking<Unit> {
        val a = Plugins.importAll(plugin("_l57_a")); val b = Plugins.importAll(plugin("_l57_b"))
        val ia = a.call("me") as JSONObject; val ib = b.call("me") as JSONObject
        assertEquals(32, ia.getString("id").length); assertTrue(ia.getString("id").all { it in "0123456789abcdef" })
        assertNotEquals(ia.getString("id"), ib.getString("id"), "不同插件拿到的设备 id 不同")
        assertEquals(ia.getString("id"), (a.call("me") as JSONObject).getString("id"))
        assertEquals(ia.getString("id"), DeviceIdentity.idFor("_l57_a"))
        assertEquals("desktop", ia.getString("platform")); assertTrue(ia.getString("name").isNotBlank())
    }

    @Test fun qrCodesAreShownAndRead() = runBlocking<Unit> {
        val s = Plugins.importAll(plugin("_l57_a"))
        val shown = async { s.call("show", "nekoplay://pair?c=xyz") }
        val q = waitAsk(s.id)
        val f = q.fields.single()
        assertEquals("qr", f.kind); assertEquals("nekoplay://pair?c=xyz", f.value); assertEquals("ABC-123", f.label); assertEquals("", q.cancel)
        HostAsk.submit(q, JSONObject())
        assertEquals(true, shown.await())

        // 插件自己关掉（比如对方已经扫码配对成功）
        val again = async { s.call("show", "x") }
        waitAsk(s.id); s.call("close")
        assertEquals(false, again.await())

        val read = async { s.call("read") }
        val r = waitAsk(s.id)
        assertEquals("qrread", r.fields.single().kind)
        HostAsk.submit(r, JSONObject().put("v", "  "))
        assertTrue(r.error != null, "空的不收")
        HostAsk.submit(r, JSONObject().put("v", " ABC-123 "))
        assertEquals("ABC-123", read.await())
    }

    @Test fun desktopReadsQrCodesFromImages() {
        val m = com.google.zxing.qrcode.QRCodeWriter().encode("nekoplay://pair?c=42", com.google.zxing.BarcodeFormat.QR_CODE, 300, 300)
        val img = java.awt.image.BufferedImage(m.width, m.height, java.awt.image.BufferedImage.TYPE_INT_RGB)
        for (x in 0 until m.width) for (y in 0 until m.height) img.setRGB(x, y, if (m[x, y]) 0 else 0xFFFFFF)
        val out = java.io.ByteArrayOutputStream(); javax.imageio.ImageIO.write(img, "png", out)
        assertEquals("nekoplay://pair?c=42", DesktopNet.qrText(out.toByteArray()))
        assertNull(DesktopNet.qrText(ByteArray(10)))
    }
}
