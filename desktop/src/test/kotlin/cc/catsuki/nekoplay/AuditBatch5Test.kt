package cc.catsuki.nekoplay

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import java.io.File
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFails
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class AuditBatch5Test {
    private val keepSkinId = SkinStore.activeId
    private val keepSkins = SkinStore.customs

    @BeforeTest fun setUp() {
        TestEnv.init()
    }

    @AfterTest fun tearDown() {
        SkinStore.activeId = keepSkinId
        SkinStore.customs = keepSkins
        listOf("_b5_a", "_b5_b").forEach { if (Plugins.get(it) != null) Plugins.delete(it) }
        Plat.prefs("plugins").edit().remove(SafeMode.DISABLE_ALL).apply()
    }

    @Test fun safeModeResetAndCleanupPreserveDevFlag() {
        Plat.prefs("ui").edit().putBoolean("dev", true).putInt("theme", 3).apply()
        Plat.prefs("fx").edit().putBoolean("on", true).apply()
        val qFile = File(File(Plat.impl.filesDir, "cache").apply { mkdirs() }, "queue.json")
        qFile.writeText("[]")
        Plat.prefs("store").edit().putInt("qi", 2).putLong("qp", 999L).apply()

        SafeMode.disablePlugins()
        assertTrue(Plat.prefs("plugins").getBoolean(SafeMode.DISABLE_ALL, false))

        SafeMode.clearQueue()
        assertFalse(qFile.exists())
        assertEquals(0, Plat.prefs("store").getInt("qi", 0))
        assertEquals(0L, Plat.prefs("store").getLong("qp", 0L))

        val tmp = File(Plat.impl.cacheDir, "_safe_mode_test.tmp").apply { writeText("x") }
        assertTrue(SafeMode.clearCache() >= 1)
        assertFalse(tmp.exists())

        SafeMode.resetSettings()
        assertTrue(Plat.prefs("ui").getBoolean("dev", false), "重置设置后应保留开发者解锁状态")
        assertEquals(0, Plat.prefs("ui").getInt("theme", 0))
        assertFalse(Plat.prefs("fx").getBoolean("on", false))
    }

    @Test fun netAddrNormalizesHostsAndBlocksPrivateNetworks() {
        assertEquals("example.com", NetAddr.host("https://user:pass@Example.COM:8443/a/b"))
        assertEquals("127.0.0.1", NetAddr.host("http://[::ffff:127.0.0.1]:8080/"))
        assertEquals("::1", NetAddr.host("http://[0:0:0:0:0:0:0:1]/x"))
        assertNull(NetAddr.host("https://中文.example.com/"))

        for (h in listOf(
            "localhost", "sub.localhost", "speaker.local", "nas.lan",
            "127.0.0.1", "127.1", "0x7f.1", "0177.0.0.1", "2130706433",
            "10.0.0.1", "172.16.5.9", "192.168.1.8", "169.254.1.1", "100.64.0.1",
            "::1", "fc00::1", "fd12:3456::1", "fe80::1",
        )) {
            assertTrue(NetAddr.isPrivate(h), "应判定 $h 为私网 / 本地地址")
        }
        for (h in listOf("8.8.8.8", "1.1.1.1", "music.163.com", "api.bilibili.com")) {
            assertFalse(NetAddr.isPrivate(h), "不应将公网地址 $h 误判为私网")
        }
    }

    @Test fun engineFadeImmediateAndGradualTransitions() = runBlocking {
        val fake = object : Audio {
            override var listener: Audio.Listener? = null
            override var isPlaying = false
            override val idle = false
            override val position = 0L
            override val buffered = 0L
            override var volume = 1f
            override fun open(url: String?, cacheKey: String, startMs: Long, autoplay: Boolean, meta: Track) {}
            override fun play() { isPlaying = true }
            override fun pause() { isPlaying = false }
            override fun seek(ms: Long) {}
            override fun isCached(key: String) = false
            override fun cacheBytes() = 0L
            override fun clearCache() {}
            override fun applyFx(fx: Fx) {}
        }
        Vol.set(1f, save = false)
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            val fade = EngineFade(scope) { fake }
            fade.set(0, null)
            fade.fadePlay()
            assertTrue(fake.isPlaying)
            assertEquals(1f, fake.volume)
            fade.fadePause()
            assertFalse(fake.isPlaying)

            fade.set(64, null)
            fade.prepareLoad(autoplay = true)
            assertTrue(fade.pendingRamp)
            assertEquals(0f, fake.volume)
            fade.startRampIn()
            assertFalse(fade.pendingRamp)
            delay(160)
            assertTrue(fake.volume > 0.9f, "淡入完成后音量应接近满音量，实际 ${fake.volume}")

            fake.isPlaying = true
            fade.fadePause()
            delay(160)
            assertFalse(fake.isPlaying, "淡出结束后播放器应暂停")
            assertEquals(1f, fake.volume, "暂停后音量应恢复以备下次播放")

            fade.prepareLoad(autoplay = true)
            fade.cancelImmediate()
            assertFalse(fade.pendingRamp)
            assertEquals(1f, fake.volume)
        } finally {
            scope.cancel()
        }
    }

    @Test fun pluginFilesIsolatesHandlesPerPluginAndRevokes() = runBlocking {
        val a = Plugins.importAll(
            """
            // @id _b5_a
            // @name A
            // @type feature
            // @version 1.0.0
            // @api 4
            nk.registerFeature({});
            """.trimIndent(),
        )
        val b = Plugins.importAll(
            """
            // @id _b5_b
            // @name B
            // @type feature
            // @version 1.0.0
            // @api 4
            nk.registerFeature({});
            """.trimIndent(),
        )
        val f = File(Plat.impl.cacheDir, "_pf_test.bin").apply { writeText("hello") }
        val handle = PluginFiles.grant(a, f)
        var revoked = 0
        PluginFiles.onRevoke(handle) { revoked++ }

        assertEquals(f.absolutePath, PluginFiles.open(a, handle).absolutePath)
        assertFails("其它插件不得打开非本插件的句柄") { PluginFiles.open(b, handle) }
        assertFails("伪造句柄不得打开") { PluginFiles.open(a, "f00000000") }

        PluginFiles.revoke(handle)
        assertEquals(1, revoked)
        assertFails("收回后原插件也不得再打开") { PluginFiles.open(a, handle) }

        var lateRevoked = 0
        PluginFiles.onRevoke(handle) { lateRevoked++ }
        assertEquals(1, lateRevoked, "已收回句柄注册回调应立即触发")
        f.delete()
    }

    @Test fun skinPackRoundTripAndSkinStoreCrud() {
        val pack = SkinPack(
            id = "_b5_skin",
            name = "测试皮肤",
            author = "QA",
            shell = SkinShell(sidebarPos = "right", sidebarWidthDp = 240f, miniBarPos = "floatBottom", miniBarMarginDp = 12f),
            nodes = mapOf("bar.mini" to SkinNodeStyle(visible = true, scale = 1.05f, alpha = 0.9f)),
            layers = listOf(SkinLayer(id = "tag1", page = "player", type = "text", text = "NEKO", textSize = 12f)),
        )
        val json = pack.toJson()
        val parsed = SkinPack.fromJson(JSONObject(json.toString()), builtin = false)
        assertEquals(pack.id, parsed.id)
        assertEquals(pack.name, parsed.name)
        assertEquals("right", parsed.shell.sidebarPos)
        assertEquals("floatBottom", parsed.shell.miniBarPos)
        assertEquals(12f, parsed.shell.miniBarMarginDp)
        assertEquals(1.05f, parsed.nodes["bar.mini"]?.scale)
        assertEquals("NEKO", parsed.layers.firstOrNull()?.text)
        assertFalse(parsed.paletteOnly)

        SkinStore.saveCustom(parsed)
        assertEquals(parsed.id, SkinStore.activeId)
        assertNotNull(SkinStore.all.firstOrNull { it.id == parsed.id })
        SkinStore.deleteCustom(parsed.id)
        assertEquals("", SkinStore.activeId)
        assertNull(SkinStore.all.firstOrNull { it.id == parsed.id })
    }

    @Test fun mvFullscreenBackLayerExitsFullscreenBeforePoppingPage() {
        val nav = Nav()
        val mv = Page.Mv("12345", "Test MV", "Artist")
        nav.push(mv)
        assertTrue(mv.isVideo())
        nav.videoFull = true
        val layer = NavLayer(mv, ownBar = true) { nav.videoFull = false }
        nav.layers += layer

        // 第一次返回仅退出全屏，不弹出 MV 页
        val step1 = nav.backStep()
        assertNotNull(step1)
        step1.invoke()
        assertFalse(nav.videoFull)
        assertEquals(mv, nav.stack.lastOrNull())

        // 全屏层注销后，第二次返回才弹出 MV 页
        nav.layers -= layer
        val step2 = nav.backStep()
        assertNotNull(step2)
        step2.invoke()
        assertTrue(nav.stack.isEmpty())
    }
}
