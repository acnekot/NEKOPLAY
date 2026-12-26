package cc.catsuki.nekoplay

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Density
import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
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
    /** 假装断网：不回话，直接断开 */
    @Volatile private var down = false
    /** 过多久才回 */
    @Volatile private var slow = 0L
    private val songs = listOf("夜航船" to "白鹭", "雨后的街角" to "林间", "风停在海边" to "南岸乐队").mapIndexed { i, (n, a) -> Track("${100 + i}", n, a, "专辑", 200_000L, null) }

    private fun pluginDir(): File? = System.getenv("NEKOPLAY_PLUGINS_DIR")?.takeIf { it.isNotBlank() }?.let(::File)
        ?: listOf("NEKOPLAY_PLUGINS", "nekoplay_plugins").map { File(TestEnv.repo.parentFile, it) }.firstOrNull { File(it, "index.json").isFile }

    private var lang = ""
    private var wide = false
    private var style = 0

    @BeforeTest fun setUp() {
        TestEnv.init(); Store.init(); Remote.reset(); QueueSlots.reset()
        keep = Engine.state.value; wide = Screen.wide; style = PlayerLayout.style
        lang = Plat.prefs("ui").getString("lang", I18n.AUTO) ?: I18n.AUTO
        I18n.set(I18n.ZH_CN)
        // 只数插件带来的条目，本体自己有几个尝鲜功能不影响
        Labs.testList = emptyList()
    }
    @AfterTest fun tearDown() {
        Labs.testList = null
        Plugins.delete("listen_together"); Plugins.delete("netease"); PluginSubs.urls.filter { "127.0.0.1" in it }.forEach { PluginSubs.remove(it) }; server?.stop(0)
        QueueSlots.reset(); Engine.state.value = keep; Engine.error.value = null; Screen.wide = wide; PlayerLayout.setStyle(style); I18n.set(lang)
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
            Thread.sleep(slow)
            if (down) { ex.close(); return@createContext }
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
        s.executor = java.util.concurrent.Executors.newCachedThreadPool { Thread(it).apply { isDaemon = true } }
        s.start()
        return s.address.port
    }

    private fun texts(n: JSONObject): List<String> = listOf("text", "title", "label").mapNotNull { n.optString(it).ifEmpty { null } } +
        (n.optJSONArray("children")?.let { a -> (0 until a.length()).flatMap { texts(a.getJSONObject(it)) } } ?: emptyList())

    private fun shot(name: String, w: Int, h: Int, page: @Composable () -> Unit) {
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

    /** 播放列表面板：[style] 是播放页样式（0 经典、3 YT Music、4 Spotify），w 大于 900 是电脑的宽屏 */
    private fun panel(name: String, style: Int = 0, w: Int = 412, h: Int = 860, view: String? = null, pal: Pal = Dark) {
        PlayerLayout.setStyle(style); Screen.wide = w > 900
        val player = w > 900 || style != 0
        val nav = Nav().apply { this.player = player }
        val s = UiScene(w * 2, h * 2, Density(2f)) {
            CompositionLocalProvider(LocalPal provides pal, LocalNav provides nav) {
                Box(Modifier.fillMaxSize().background(pal.page)) { if (player) PlayerOverlay(); if (w <= 900) QueueSheet() }
            }
        }
        s.use {
            var t = 0L
            fun pump(ms: Long) { val end = t + ms; while (t < end) { it.render(t).close(); Thread.sleep(6); t += 16 } }
            pump(500)
            when { w > 900 -> nav.side = 2; style == 4 -> SpPanel.queue = true; style == 3 -> YtmPanel.open = true; else -> nav.queue = true }
            pump(1_000); if (view != null) QueueView.show(view, QueueSlots.active); pump(1_200)
            val png = it.render(t).use { img -> img.encodeToData(EncodedImageFormat.PNG)!!.bytes }
            System.getenv("SHOT_DIR")?.let { d -> File(d).mkdirs(); File(d, "$name.png").writeBytes(png) }
        }
        SpPanel.dismiss(); YtmPanel.open = false
    }

    @Test fun hostAndJoinInRealRuntime() = runBlocking<Unit> {
        val dir = pluginDir()?.takeIf { File(it, "listen_together.js").isFile } ?: run { println("ListenTogetherTest：插件目录里没有 listen_together.js，跳过"); return@runBlocking }
        val base = "http://127.0.0.1:${serve()}"
        val ncm = File(dir, "netease.js").readText().replace("https://interface.music.163.com", base).replace("`https://music.163.com", "`$base").replace("@permissions network, storage", "@permissions network, storage, lan")
        // 还没装：尝鲜功能那一页列着，点了去安装；装上以后换成开关
        PluginSubs.load(); PluginSubs.add("$base/index.json"); PluginSubs.refresh()
        assertEquals(0 to 1, labsCount())
        shot("together-labs-install", 412, 400) { SettingsPage("labs") }
        val source = Plugins.importAll(ncm)
        val s = Plugins.importAll(File(dir, "listen_together.js").readText())
        assertEquals(0 to 1, labsCount())
        PluginExtV4.writeStore(s.id, "together", true)
        assertEquals(1 to 1, labsCount())
        val room = QueueSlots.keyOf(s.id, "room")
        assertEquals(listOf(room), PluginQueues.shown().map { it.key })
        shot("together-labs-on", 412, 400) { SettingsPage("labs") }
        suspend fun act(a: String, v: String? = null) = (s.call("onAction", a, JSONObject().put("value", v ?: JSONObject.NULL)) as? JSONObject)?.optString("toast").orEmpty()
        suspend fun page() = texts(s.call("render", JSONObject()) as JSONObject).joinToString("\n")

        Engine.state.value = PlayState(songs, 1, playing = false, queueGen = -9)
        assertTrue("登录" in act("create"))
        panel("together-idle", view = room)
        source.call("setCookie", "MUSIC_U=abc; __csrf=def")
        assertEquals("房间开好了，把邀请发给朋友", act("create"))
        assertEquals(room, QueueSlots.active); assertEquals("101", Engine.state.value.current?.id)
        assertEquals(listOf("100", "101", "102"), (0 until list.length()).map { list.getString(it) })
        val cmd = JSONObject(calls.first { "play/command" in it.first }.second.getString("commandInfo"))
        assertEquals("GOTO" to 101, cmd.getString("commandType") to cmd.getInt("targetSongId"))
        delay(1_500)
        page().let { assertTrue("房间开着" in it && "朋友也能控制" in it, it) }
        Engine.state.value = Engine.state.value.copy(playing = true, want = true, loading = false)
        panel("together-host"); panel("together-host-ytm", style = 3); panel("together-host-spotify", style = 4)
        for ((n, st) in listOf("" to 0, "-cover" to 1, "-disc" to 2, "-ytm" to 3, "-spotify" to 4)) panel("together-wide$n", style = st, w = 1280, h = 760)
        lights(s, room)
        // 私信邀请（一起听 0.2.0、网易云 1.11.0 起）：人由用户在本体弹窗里挑，点了发送才发
        if ("私信邀请" in page()) {
            PluginStore.refresh().join()
            val asked = async(Dispatchers.Default) { act("invite") }
            withTimeout(5_000) { while (HostAsk.queue.isEmpty()) delay(20) }
            assertTrue(calls.none { "msg/private" in it.first })
            HostAsk.submit(HostAsk.queue.first(), JSONObject().put("to", "2002").put("toName", "小林"))
            assertEquals("邀请已经发给 小林", asked.await())
            val dm = calls.single { it.first == "/api/msg/private/send" }.second
            assertEquals("text" to "[2002]", dm.getString("type") to dm.getString("userIds"))
            assertTrue("roomId=room_test_1&inviterId=1001" in dm.getString("msg"))
        }
        // 切回自己的列表：房间那份停着往下走，自己换了列表也不进房间
        val sent = calls.size
        act("mine")
        assertTrue(QueueSlots.own); assertTrue(QueueSlots.parked(room)!!.playing)
        Engine.state.value = Engine.state.value.copy(queue = songs.reversed(), index = 0, loading = false, playing = false, want = false)
        delay(1_500)
        page().let { assertTrue("你在听自己的列表" in it, it) }
        assertEquals(listOf("100", "101", "102"), (0 until list.length()).map { list.getString(it) })
        assertTrue(calls.drop(sent).none { "list/command/report" in it.first }, calls.drop(sent).joinToString { it.first })
        panel("together-away-mine"); panel("together-away-room", view = room); panel("together-away-wide", w = 1280, h = 760, view = room)
        assertEquals("房间已结束", act("leave")); delay(300)
        assertTrue(QueueSlots.own); assertEquals("102", Engine.state.value.current?.id); assertEquals(null, QueueSlots.parked(room))

        // 跟听：房间里放着第三首；测试机没有播放内核，正好看「本机放不了」怎么说
        calls.clear()
        command = JSONObject().put("commandInfo", JSONObject().put("commandType", "GOTO").put("playStatus", "PLAY").put("progress", 5_000).put("targetSongId", 102).put("clientSeq", 3))
            .put("userId", 2002).put("serverSeq", System.currentTimeMillis())
        assertEquals("已经进房", act("join", "https://st.music.163.com/listen-together/share/?songId=1&roomId=room_test_1&inviterId=2002"))
        assertEquals("102", Engine.state.value.current?.id); assertEquals(room, QueueSlots.active)
        page().let { assertTrue("「风停在海边」本机放不了" in it, it) }
        panel("together-guest")
        assertEquals("已退出房间", act("leave"))
    }

    /** 三种同步状态：绿在线、黄连接中、红掉线带原因；掉线时歌接着放，网络回来马上接上 */
    private suspend fun lights(s: JsSource, room: String) {
        suspend fun page() = texts(s.call("render", JSONObject()) as JSONObject).joinToString("\n")
        if ("在线" !in page()) return   // 一起听 0.3.0 起
        suspend fun light(tone: String) = withTimeout(15_000) { while (QueueSlots.state.value.info[room]?.status?.tone != tone) delay(30) }
        suspend fun wake() = s.call("onLifecycle", JSONObject().put("type", "network").put("online", true).put("kind", "wifi"))
        light("ok")
        withTimeout(5_000) { while (SyncHold.state.value != SyncHold.Hold("一起听", "在线")) delay(20) }
        panel("sync-1-green"); panel("sync-1-green-light", pal = Light)
        down = true; light("bad")
        page().let { assertTrue("连不上网易云，请检查网络或 VPN" in it && "歌照常放" in it, it) }
        assertTrue(Engine.state.value.playing, "掉线不停")
        panel("sync-3-red"); panel("sync-3-red-light", pal = Light)
        for ((n, st) in listOf("ytm" to 3, "spotify" to 4)) panel("sync-3-red-$n", style = st)
        panel("sync-3-red-wide", w = 1280, h = 760)
        panel("sync-3-red-mine", view = QueueSlots.OWN)
        down = false; slow = 6_000
        val back = CoroutineScope(Dispatchers.Default).async { wake() }
        light("busy"); panel("sync-2-yellow", w = 412); slow = 0
        back.await(); light("ok")
        assertTrue(Engine.state.value.playing)
    }
}
