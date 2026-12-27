package cc.catsuki.nekoplay

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Density
import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.runBlocking
import org.jetbrains.skia.EncodedImageFormat
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.InetSocketAddress
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** 一个音源并进另一个（头注释 @replaces）：旧插件停用或删掉后，用它存过的歌由新插件接手 */
class PluginReplacesTest {
    private val real by lazy { TestEnv.init(); Plat.impl }
    private var lang = ""
    private var server: HttpServer? = null
    private val ids = listOf("_src_old", "_src_new", "netease", "netease_beta")

    @BeforeTest fun setUp() {
        TestEnv.init(); check(real === Plat.impl); Store.init()
        lang = Plat.prefs("ui").getString("lang", I18n.AUTO) ?: I18n.AUTO
        I18n.set(I18n.ZH_CN)
    }
    @AfterTest fun tearDown() {
        ids.forEach { Plugins.delete(it) }
        PluginSubs.urls.filter { "127.0.0.1" in it }.forEach { PluginSubs.remove(it) }; server?.stop(0)
        I18n.set(lang); Plat.impl = real
    }

    private fun script(id: String, extra: String = "") = """
        // @id $id
        // @name 音源$id
        // @type source
        // @version 1.0.0
        // @api 4
        $extra
        nk.register({
          track(id) { return { id, title: '$id 的 ' + id }; },
          stream(id) { return { url: 'https://cdn.example.test/$id/' + id + '.mp3' }; },
        });
    """.trimIndent()

    @Test fun oldTracksGoToTheNewPluginOnlyWhenTheOldOneIsNotInUse() = runBlocking<Unit> {
        val id = "@_src_old:5"
        val ref = JSONObject().put("kind", "plugin").put("plugin", "_src_old").put("id", "5")
        suspend fun url() = SourcePlayback.resolve(id, 0, MediaPurpose.PLAYBACK).also { SourcePlayback.forget(id) }.stream?.url
        Plugins.importAll(script("_src_new", "// @replaces _src_old, _src_older"))
        assertEquals("_src_new" to "5", Plugins.pidOf(id) to Plugins.raw(id), "没装旧的：归新的")
        assertEquals("_src_new", Plugins.pidOf("@_src_older:1"))
        assertEquals("https://cdn.example.test/_src_new/5.mp3", url())
        Plugins.importAll(script("_src_old"))
        assertEquals("_src_old", Plugins.pidOf(id), "旧的还在用：照旧用旧的")
        assertEquals("https://cdn.example.test/_src_old/5.mp3", url())
        Plugins.set("_src_old", false)
        assertEquals("_src_new", Plugins.pidOf(id), "旧的关着：归新的")
        assertEquals("@_src_new:5", TrackRefs.resolve(ref).getJSONObject("track").getString("id"))
        Plugins.set("_src_new", false)
        assertEquals("_src_old", Plugins.pidOf(id), "新的也关着：不改")
        Plugins.set("_src_new", true); Plugins.delete("_src_old")
        assertEquals("音源_src_new", Plugins.sourceName(id))
        assertEquals("_src_new", Plugins.pidOf("@_src_new:5"))
    }

    @Test fun mergedPluginsAreNotOfferedButStillUpdate() = runBlocking<Unit> {
        fun item(id: String, v: String) = JSONObject().put("id", id).put("name", id).put("version", v).put("url", "$id.js")
        val index = JSONObject().put("name", "测试").put("plugins", JSONArray(listOf(item("_src_new", "1.0.0").put("replaces", JSONArray(listOf("_src_old"))), item("_src_old", "1.1.0"))))
        val s = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0); server = s
        s.createContext("/") { ex -> val b = index.toString().toByteArray(); ex.sendResponseHeaders(200, b.size.toLong()); ex.responseBody.use { it.write(b) } }
        s.start()
        PluginSubs.load(); PluginSubs.add("http://127.0.0.1:${s.address.port}/index.json"); PluginSubs.refresh()
        assertTrue(PluginSubs.offered.any { it.id == "_src_new" }); assertTrue(PluginSubs.offered.none { it.id == "_src_old" })
        Plugins.importAll(script("_src_old"))
        assertEquals(listOf("1.1.0"), PluginSubs.updates.filter { it.id == "_src_old" }.map { it.version }, "装着旧的照样能更新")
        assertEquals("1.1.0", PluginSubs.itemOf("_src_old")?.version)
    }

    private fun shot(name: String, w: Int, h: Int, page: @Composable () -> Unit) {
        val dir = System.getenv("SHOT_DIR") ?: return
        UiScene(w * 2, h * 2, Density(2f)) {
            CompositionLocalProvider(LocalPal provides Dark, LocalNav provides Nav()) { Box(Modifier.fillMaxSize().background(Dark.page)) { page() } }
        }.use {
            for (i in 0..150) { it.render(i * 16L).close(); Thread.sleep(8) }
            val png = it.render(2_600L).use { img -> img.encodeToData(EncodedImageFormat.PNG)!!.bytes }
            File(dir).mkdirs(); File(dir, "$name.png").writeBytes(png)
        }
    }

    /** 官方的网易云 2.0 和停更的 Beta 在真实插件环境里走一遍搬迁；插件目录的找法同 [PluginRepoTest]，没有或还没到 2.0 就跳过 */
    @Test fun neteaseTakesOverFromBeta() = runBlocking<Unit> {
        val dir = System.getenv("NEKOPLAY_PLUGINS_DIR")?.takeIf { it.isNotBlank() }?.let(::File)
            ?: listOf("NEKOPLAY_PLUGINS", "nekoplay_plugins").map { File(TestEnv.repo.parentFile, it) }.firstOrNull { File(it, "index.json").isFile }
        val text = dir?.let { File(it, "netease.js") }?.takeIf { it.isFile }?.readText().orEmpty()
        if ("@replaces netease_beta" !in text) { println("PluginReplacesTest：插件目录里没有接手 Beta 的网易云，跳过"); return@runBlocking }
        val vault = mutableMapOf<String, String>()
        Plat.impl = object : PlatImpl by real {
            override val sourceSessionVault = object : SourceSessionVault {
                override fun read(key: String) = vault[key]
                override fun write(key: String, value: String?) { if (value == null) vault.remove(key) else vault[key] = value }
            }
        }
        // 都换成连不上的地址：这里只看本机这一段，不真的联网
        fun offline(s: String) = s.replace("https://interface", "https://127.0.0.1:1/interface").replace("https://music.163.com", "https://127.0.0.1:1")
        val main = Plugins.importAll(offline(text))
        // 删插件不清它存的东西，别的测试登录过的要先去掉
        listOf("cookie", "transport", "allowTrial", "route", "playTransport", "playRoute", "vipFrom", "loginCard", "vipCard").forEach { main.writeStoreRaw(it, null) }
        main.close().join()
        val beta = Plugins.importAll(offline(File(dir, "netease_beta.js").readText()))
        assertEquals("netease_beta", Plugins.pidOf("@netease_beta:5"))
        beta.writeStoreRaw("cookie", "\"MUSIC_U=abc; __csrf=def\"")
        val r = Plugins.dispatchPageAction(beta.id, "moveOver")!!
        assertTrue("登录已经搬过去" in r.optString("toast"), r.toString())
        assertEquals("\"MUSIC_U=abc; __csrf=def\"", main.storeRaw("cookie"))
        shot("beta-page", 412, 860) { PluginPageScreen("netease_beta") }
        Plugins.delete("netease_beta")
        assertEquals("netease" to "5", Plugins.pidOf("@netease_beta:5") to Plugins.raw("@netease_beta:5"))
        // 设置 → 播放 只留一个入口，选项都在插件自己的设置页，登录账号和会员账号各一块
        if ("setPlayTransport" !in text) return@runBlocking
        assertEquals(listOf("账号和接口"), PluginExtV4.settingsOf(main).map { it.title })
        shot("settings-play", 412, 1500) { SettingsPage("play") }
        shot("netease-page", 412, 660) { PluginPageScreen("netease") }
        // 不出图时没人画这一页，自己画一次
        assertTrue("登录账号" in Plugins.renderPage("netease", JSONObject()).toString())
        assertEquals("\"login\"", main.storeRaw("vipFrom"), "没扫过码的沿用登录账号")
        Plugins.dispatchPageAction("netease", "setTransport", JSONObject().put("value", "weapi"))
        Plugins.dispatchPageAction("netease", "setVipFrom", JSONObject().put("value", "own"))
        assertEquals("\"weapi\"" to "\"auto\"", main.storeRaw("transport") to main.storeRaw("playTransport"), "两块互不带动")
        vault["netease:vip"] = JSONObject().put("credential", JSONObject().put("cookie", "MUSIC_U=vip")).toString()
        main.writeStoreRaw("playRoute", JSONObject().put("eapi", JSONObject().put("until", System.currentTimeMillis() + 120_000).put("n", 1).put("why", "net")).toString())
        main.close().join()
        main.writeStoreRaw("loginCard", """{"name":"好奇猫a","avatar":"${System.getenv("SHOT_AVATAR").orEmpty()}"}""")
        main.writeStoreRaw("vipCard", """{"name":"会员小号","avatar":""}""")
        shot("netease-page-own", 412, 760) { PluginPageScreen("netease") }
        shot("netease-page-wide", 900, 700) { PluginPageScreen("netease") }
        Plugins.dispatchPageAction("netease", "setVipFrom", JSONObject().put("value", "login"))
        shot("netease-page-named", 412, 660) { PluginPageScreen("netease") }
    }
}
