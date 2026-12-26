package cc.catsuki.nekoplay

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Density
import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.jetbrains.skia.EncodedImageFormat
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.InetSocketAddress
import java.net.URLDecoder
import java.util.concurrent.CopyOnWriteArrayList
import javax.crypto.Cipher
import javax.crypto.spec.SecretKeySpec
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * 「一起听」在真实插件环境（QuickJS + 插件间消息 + 本体网络）里走一遍开房和进房，服务器换成本机的假网易云。
 * 同步规则由插件仓的 listen-together-test.mjs 细测，这里只看 Node 测不到的：加密结果、响应头时间、快照字段、页面画得出来。
 * 插件目录的找法同 [PluginRepoTest]，没有就跳过。设了 SHOT_DIR 时存页面截图。
 */
class ListenTogetherTest {
    private val calls = CopyOnWriteArrayList<Pair<String, JSONObject>>()
    private var server: HttpServer? = null
    private var keep = PlayState()
    private var list = JSONArray()
    private var command: JSONObject? = null
    private val songs = listOf("夜航船" to "白鹭", "雨后的街角" to "林间", "风停在海边" to "南岸乐队").mapIndexed { i, (n, a) -> Track("${100 + i}", n, a, "专辑", 200_000L, null) }

    private fun pluginDir(): File? = System.getenv("NEKOPLAY_PLUGINS_DIR")?.takeIf { it.isNotBlank() }?.let(::File)
        ?: listOf("NEKOPLAY_PLUGINS", "nekoplay_plugins").map { File(TestEnv.repo.parentFile, it) }.firstOrNull { File(it, "index.json").isFile }

    @BeforeTest fun setUp() { TestEnv.init(); Store.init(); keep = Engine.state.value }
    @AfterTest fun tearDown() {
        Plugins.delete("listen_together"); Plugins.delete("netease"); PluginSubs.urls.filter { "127.0.0.1" in it }.forEach { PluginSubs.remove(it) }; server?.stop(0); Engine.state.value = keep; Engine.error.value = null
    }

    private fun eapi(params: String): Pair<String, JSONObject> {
        val c = Cipher.getInstance("AES/ECB/PKCS5Padding").apply { init(Cipher.DECRYPT_MODE, SecretKeySpec("e82ckenh8dichen8".toByteArray(), "AES")) }
        val (path, json, sum) = c.doFinal(params.chunked(2).map { it.toInt(16).toByte() }.toByteArray()).decodeToString().split("-36cd479b6b5-")
        assertEquals(Hash.md5("nobody${path}use${json}md5forencrypt".encodeToByteArray()), sum)
        return path to JSONObject(json)
    }

    private fun user(id: Int, name: String) = JSONObject().put("userId", id).put("nickname", name)
    private fun answer(path: String, body: JSONObject): JSONObject {
        val room = JSONObject().put("roomId", "room_test_1").put("creatorId", 1001).put("roomUsers", JSONArray(listOf(user(1001, "好奇猫"), user(2002, "小林"))))
        val data = when (path.substringAfter("listen/together/")) {
            "status/get" -> JSONObject().put("inRoom", calls.any { "create" in it.first || "accept" in it.first }).put("roomInfo", room)
            "room/create", "play/invitation/accept" -> JSONObject().put("roomInfo", room)
            "sync/list/command/report" -> { list = JSONObject(body.getString("playlistParam")).getJSONArray("displayList"); JSONObject() }
            "sync/playlist/get" -> JSONObject().put("playlist", JSONObject().put("displayList", JSONObject().put("result", list))).put("playCommand", command ?: JSONObject.NULL)
            else -> JSONObject()
        }
        return JSONObject().put("code", 200).put("data", data)
    }

    private fun serve(): Int {
        val s = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0); server = s
        s.createContext("/") { ex ->
            val form = ex.requestBody.readBytes().decodeToString().split('&').associate { it.substringBefore('=') to URLDecoder.decode(it.substringAfter('='), "UTF-8") }
            val url = ex.requestURI.path
            val out = when {
                url.startsWith("/eapi/") -> eapi(form.getValue("params")).let { (p, b) -> assertEquals("/api/" + url.removePrefix("/eapi/"), p); calls += p to b; answer(p, b) }
                url == "/index.json" -> JSONObject().put("name", "测试").put("plugins", JSONArray(listOf(JSONObject().put("id", "listen_together").put("name", "一起听").put("type", "feature").put("version", "0.1.0").put("url", "x.js").put("labs", true))))
                "nuser/account" in url -> JSONObject().put("code", 200).put("profile", user(1001, "好奇猫"))
                "song/detail" in url -> JSONObject().put("code", 200).put("songs", JSONArray(songs.map { t ->
                    JSONObject().put("id", t.id.toInt()).put("name", t.title).put("dt", t.durationMs).put("ar", JSONArray(listOf(JSONObject().put("id", 1).put("name", t.artist)))).put("al", JSONObject().put("id", 1).put("name", t.album)) }))
                "song/enhance" in url -> JSONObject().put("code", 200).put("data", JSONArray())
                else -> answer(url, JSONObject())
            }.toString().toByteArray()
            ex.sendResponseHeaders(200, out.size.toLong()); ex.responseBody.use { it.write(out) }
        }
        s.start()
        return s.address.port
    }

    private fun texts(n: JSONObject): List<String> = listOf("text", "title", "label").mapNotNull { n.optString(it).ifEmpty { null } } +
        (n.optJSONArray("children")?.let { a -> (0 until a.length()).flatMap { texts(a.getJSONObject(it)) } } ?: emptyList())

    private fun shot(name: String, w: Int, h: Int, page: @Composable () -> Unit = { PluginPageScreen("listen_together") }) {
        val s = UiScene(w * 2, h * 2, Density(2f)) {
            CompositionLocalProvider(LocalPal provides Dark, LocalNav provides Nav()) { Box(Modifier.fillMaxSize().background(Dark.page)) { page() } }
        }
        s.use {
            for (i in 0..120) { it.render(i * 16L).close(); Thread.sleep(8) }
            val png = it.render(2_000L).use { img -> img.encodeToData(EncodedImageFormat.PNG)!!.bytes }
            assertTrue(png.size > 1_000)
            System.getenv("SHOT_DIR")?.let { d -> File(d).mkdirs(); File(d, "$name.png").writeBytes(png) }
        }
    }

    @Test fun hostAndJoinInRealRuntime() = runBlocking<Unit> {
        val dir = pluginDir()?.takeIf { File(it, "listen_together.js").isFile } ?: run { println("ListenTogetherTest：插件目录里没有 listen_together.js，跳过"); return@runBlocking }
        val base = "http://127.0.0.1:${serve()}"
        val ncm = File(dir, "netease.js").readText().replace("https://interfacepc.music.163.com", base).replace("`https://music.163.com", "`$base").replace("@permissions network, storage", "@permissions network, storage, lan")
        // 还没装：尝鲜功能那一页列着，点了去安装；装上以后换成开关
        PluginSubs.load(); PluginSubs.add("$base/index.json"); PluginSubs.refresh()
        assertEquals(0 to 1, labsCount())
        shot("together-labs-install", 412, 400) { SettingsPage("labs") }
        val source = Plugins.importAll(ncm)
        val s = Plugins.importAll(File(dir, "listen_together.js").readText())
        assertEquals(0 to 1, labsCount())
        PluginExtV4.writeStore(s.id, "together", true)
        assertEquals(1 to 1, labsCount()); assertEquals(listOf("together"), PluginBridge.entries("nav").filter { it.pid == s.id }.map { it.id })
        shot("together-labs-on", 412, 400) { SettingsPage("labs") }
        suspend fun act(a: String, v: String? = null) = (s.call("onAction", a, JSONObject().put("value", v ?: JSONObject.NULL)) as? JSONObject)?.optString("toast").orEmpty()
        suspend fun page() = texts(s.call("render", JSONObject()) as JSONObject).joinToString("\n")

        Engine.state.value = PlayState(songs, 1, playing = false, queueGen = -9)
        assertTrue("登录" in act("create"))
        shot("together-idle", 412, 520)
        source.call("setCookie", "MUSIC_U=abc; __csrf=def")
        assertEquals("房间开好了，把邀请发给朋友", act("create"))
        assertEquals(listOf("100", "101", "102"), (0 until list.length()).map { list.getString(it) })
        val cmd = JSONObject(calls.first { "play/command" in it.first }.second.getString("commandInfo"))
        assertEquals("GOTO" to 101, cmd.getString("commandType") to cmd.getInt("targetSongId"))
        delay(1_500)
        page().let { assertTrue("房间开着" in it && "朋友也能控制" in it, it) }
        shot("together-host", 412, 760)
        assertEquals("房间已结束", act("leave"))

        // 跟听：房间里放着第三首；测试机没有播放内核，正好看「本机放不了」怎么说
        calls.clear()
        command = JSONObject().put("commandInfo", JSONObject().put("commandType", "GOTO").put("playStatus", "PLAY").put("progress", 5_000).put("targetSongId", 102).put("clientSeq", 3))
            .put("userId", 2002).put("serverSeq", System.currentTimeMillis())
        assertEquals("已经进房", act("join", "https://st.music.163.com/listen-together/share/?songId=1&roomId=room_test_1&inviterId=2002"))
        assertEquals("102", Engine.state.value.current?.id)
        page().let { assertTrue("「风停在海边」本机放不了" in it, it) }
        shot("together-guest", 412, 760)
        assertEquals("已退出房间", act("leave"))
    }
}
