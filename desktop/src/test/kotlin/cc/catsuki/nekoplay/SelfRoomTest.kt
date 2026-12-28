package cc.catsuki.nekoplay

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.unit.Density
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.jetbrains.skia.EncodedImageFormat
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * 「一起听」的自建房间在真实插件环境里走一遍：配对、开房、长连接、把列表交上去、朋友改列表、掉线、进房。
 * 中转服务换成本机的假服务器，只回这几步要的消息；同步规则由插件仓的 self-room-test.mjs 细测。
 * 插件目录的找法同 [PluginRepoTest]，没有或者插件还没有自建房间就跳过。设了 SHOT_DIR 时存页面截图。
 */
class SelfRoomTest {
    private val pid = "listen_together"
    private val server = MockWebServer()
    private val socks = CopyOnWriteArrayList<WebSocket>()
    private val got = CopyOnWriteArrayList<JSONObject>()
    private var list = JSONArray()
    private var cur: JSONObject? = null
    private var rev = 1
    private var me = "m1"
    private var keep = PlayState()
    private var lang = ""
    private var wide = false
    private var style = 0
    private var perm = "all"
    private var vote: JSONObject? = null
    private var role2 = "member"
    private val chat = JSONArray()
    /** 免费额度用完：什么都回 429 */
    @Volatile private var full = false
    private val dir = File(System.getProperty("java.io.tmpdir"), "nk-self-room")
    private lateinit var songs: List<Track>
    private lateinit var real: PlatImpl
    private val fake = FakeAudio()

    /** 假播放内核：打开就能放，进度按时间走 */
    private class FakeAudio : Audio {
        override var listener: Audio.Listener? = null
        @Volatile private var playing = false
        @Volatile private var open = false
        @Volatile private var base = 0L
        @Volatile private var since = 0L
        /** 打开、暂停、拖动的经过：看声音断没断 */
        val trail = CopyOnWriteArrayList<String>()
        override fun open(url: String?, cacheKey: String, startMs: Long, autoplay: Boolean, meta: Track) { trail += "open $startMs"; open = true; playing = false; base = startMs; if (autoplay) play() }
        override fun play() { if (!playing) { since = System.currentTimeMillis(); playing = true }; listener?.onPlaying(true) }
        override fun pause() { trail += "pause"; base = position; if (playing) { playing = false; listener?.onPlaying(false) } }
        override fun seek(ms: Long) { trail += "seek $ms"; base = ms; since = System.currentTimeMillis() }
        override val isPlaying get() = playing
        override val idle get() = !open
        override val position get() = if (playing) base + System.currentTimeMillis() - since else base
        override val buffered = 0L
        override fun isCached(key: String) = false
        override fun cacheBytes() = 0L
        override fun clearCache() {}
        override var volume = 1f
        override fun applyFx(fx: Fx) {}
    }

    private fun pluginDir(): File? = System.getenv("NEKOPLAY_PLUGINS_DIR")?.takeIf { it.isNotBlank() }?.let(::File)
        ?: listOf("NEKOPLAY_PLUGINS", "nekoplay_plugins").map { File(TestEnv.repo.parentFile, it) }.firstOrNull { File(it, "index.json").isFile }

    @BeforeTest fun setUp() {
        TestEnv.init(); real = Plat.impl
        Plat.impl = object : PlatImpl by real { override val audio: Audio = fake }
        Store.init(); Remote.reset(); QueueSlots.reset(); Engine.init()
        dir.mkdirs()
        songs = listOf("夜航船" to "白鹭", "雨后的街角" to "林间", "风停在海边" to "南岸乐队").mapIndexed { i, (n, a) ->
            Track("local:self$i", n, a, "专辑", 200_000L, null, src = File(dir, "s$i.mp3").apply { writeBytes(ByteArray(1000 + i)) }.toURI().toString())
        }
        LocalMusic.list.value = songs
        Updater.setAuto(false); Remote.notice.value = null; keep = Engine.state.value; wide = Screen.wide; style = PlayerLayout.style
        lang = Plat.prefs("ui").getString("lang", I18n.AUTO) ?: I18n.AUTO
        I18n.set(I18n.ZH_CN)
        server.dispatcher = object : Dispatcher() { override fun dispatch(request: RecordedRequest) = answer(request) }
        server.start()
    }
    @AfterTest fun tearDown() {
        runBlocking(Dispatchers.Main) { Engine.pause() }; fake.listener = null
        Plugins.delete(pid); server.shutdown(); LocalMusic.list.value = emptyList(); Plat.impl = real; dir.deleteRecursively()
        QueueSlots.reset(); Engine.state.value = keep; Engine.error.value = null; Screen.wide = wide; PlayerLayout.setStyle(style); I18n.set(lang)
    }

    // ---------- 假的中转服务 ----------
    private fun state() = JSONObject().put("rev", ++rev).put("lrev", rev).put("mode", "all").put("gap", 1500).put("cur", cur ?: JSONObject.NULL)
        .put("perm", perm).put("vote", vote ?: JSONObject.NULL)
    private fun members() = JSONArray(listOf(JSONObject().put("id", "m1").put("name", "好奇猫").put("role", "owner"), JSONObject().put("id", "m2").put("name", "小林").put("role", role2)))
    private fun json(o: JSONObject) = MockResponse().setHeader("content-type", "application/json").setBody(o.toString())
    private fun answer(r: RecordedRequest): MockResponse {
        val path = r.path.orEmpty()
        return when {
            full -> MockResponse().setResponseCode(429).setBody("error code: 1027")
            path == "/v1/health" -> json(JSONObject().put("ok", true).put("v", 1).put("ready", true))
            path == "/v1/rooms" && r.getHeader("Authorization") == "Bearer room-key-12345" -> json(JSONObject().put("ok", true).put("code", "ABCDEFGH2345").put("token", "t1"))
            path == "/v1/rooms" -> json(JSONObject().put("ok", false).put("why", "key").put("message", "开房口令不对")).setResponseCode(403)
            r.getHeader("Upgrade").equals("websocket", true) -> MockResponse().withWebSocketUpgrade(object : WebSocketListener() {
                override fun onOpen(webSocket: WebSocket, response: Response) { socks += webSocket }
                override fun onMessage(webSocket: WebSocket, text: String) = hear(webSocket, text)
                override fun onClosing(webSocket: WebSocket, code: Int, reason: String) { webSocket.close(code, null) }
            })
            else -> json(JSONObject().put("ok", true))
        }
    }
    private fun hear(ws: WebSocket, text: String) {
        if (text == "ping") { ws.send("pong"); return }
        val m = JSONObject(text); got += m
        val now = System.currentTimeMillis()
        fun tell(what: String, by: String = me) { ws.send(JSONObject().put("t", what).put("now", now).put("state", state()).put("by", by).put("re", m.opt("id")).apply { if (what == "list") put("list", list) }.toString()) }
        when (m.getString("t")) {
            "hello" -> ws.send(JSONObject().put("t", "welcome").put("v", 1).put("can", JSONArray(listOf("list", "modes", "roles", "vote", "shuffle", "chat"))).put("chat", chat).put("me", me).put("role", if (me == "m1") "owner" else "member").put("token", "t1")
                .put("now", now).put("state", state()).put("list", list).put("members", members()).toString())
            "time" -> ws.send(JSONObject().put("t", "time").put("c", m.get("c")).put("s", now).toString())
            "do" -> when (m.getString("op")) {
                "add" -> { add(m.getJSONArray("items")); tell("list") }
                "go" -> { cur = at(m.getString("k"), m.optLong("pos"), m.optBoolean("playing", true)); tell("state") }
                "seek" -> { cur = at(cur!!.getString("k"), m.getLong("pos"), cur!!.getBoolean("playing")); tell("state") }
                "end" -> ws.close(4001, "ended")
                "perm" -> { perm = m.getString("perm"); tell("state") }
                "role" -> { role2 = m.getString("role"); ws.send(JSONObject().put("t", "members").put("members", members()).toString()) }
                "vote" -> { vote = ballot(m.getString("what"), me); tell("state") }
                "say" -> talk(ws, me, m.getString("text"))
                else -> tell("state")
            }
        }
    }
    private fun ballot(what: String, by: String) = JSONObject().put("what", what).put("by", JSONArray(listOf(by))).put("need", 2).put("until", System.currentTimeMillis() + 45_000)
    private fun talk(ws: WebSocket, who: String, text: String, sys: String = "") {
        val m = JSONObject().put("id", chat.length() + 1).put("at", System.currentTimeMillis()).put("who", who).put("name", if (who == "m1") "好奇猫" else "小林").apply { if (sys.isEmpty()) put("text", text) else put("sys", sys) }
        chat.put(m); ws.send(JSONObject().put("t", "chat").put("m", m).toString())
    }
    private fun at(k: String, pos: Long, playing: Boolean) = JSONObject().put("k", k).put("pos", pos).put("at", System.currentTimeMillis()).put("playing", playing)
    private fun add(items: JSONArray) { for (i in 0 until items.length()) list.put(JSONObject(items.getJSONObject(i).toString()).put("k", "k${list.length() + 1}").put("by", me)); if (cur == null) cur = at("k1", 0, true) }
    private fun push(what: String) = socks.last().send(JSONObject().put("t", what).put("now", System.currentTimeMillis()).put("state", state()).put("by", "m2").apply { if (what == "list") put("list", list) }.toString())

    // ---------- 页面 ----------
    private suspend fun JsSource.page() = allText()
    private suspend fun JsSource.act(a: String, v: String? = null, more: JSONObject = JSONObject()) = (call("onAction", a, more.put("value", v ?: JSONObject.NULL)) as? JSONObject)?.optString("toast").orEmpty()
    private suspend fun until(what: String, cond: suspend () -> Boolean) = try { withTimeout(15_000) { while (!cond()) delay(40) } } catch (e: Exception) { throw AssertionError("等不到：$what", e) }
    private suspend fun <T> asked(v: JSONObject?, more: JSONObject? = null, block: suspend () -> T): T {
        val r = CoroutineScope(Dispatchers.Default).async { block() }
        for (x in listOfNotNull(v, more)) { until("弹窗") { HostAsk.queue.isNotEmpty() || r.isCompleted }; if (r.isCompleted) break; HostAsk.submit(HostAsk.queue.first(), x); delay(60) }
        return r.await()
    }

    /** 整个应用跑起来，打开 [pages] 那几页（空的是曲库），存一张图。w 大于 900 是电脑的宽屏；[queue] 打开播放列表 */
    private fun shot(name: String, vararg pages: Page, w: Int = 412, h: Int = 860, pal: Pal = Dark, queue: Boolean = false) {
        val s = UiScene(w * 2, h * 2, Density(2f)) { NekoTheme { CompositionLocalProvider(LocalPal provides pal) { Root() } } }
        s.use {
            var t = 0L
            fun pump(ms: Long) { val end = t + ms; while (t < end) { it.render(t).close(); Thread.sleep(6); t += 16 } }
            pump(300)
            if (Onboard.showing) Onboard.finish()
            val nav = QueueHistory.nav!!
            nav.tab = 1; pages.forEach(nav::push)
            pump(1_200); if (queue) if (w > 900) nav.side = 2 else nav.queue = true
            pump(1_800)
            val png = it.render(t).use { img -> img.encodeToData(EncodedImageFormat.PNG)!!.bytes }
            assertTrue(png.size > 1_000)
            System.getenv("SHOT_DIR")?.let { d -> File(d).mkdirs(); File(d, "$name.png").writeBytes(png) }
        }
    }
    private val home = Page.PluginPage(pid)
    private fun inRoom(tab: String = "") = Page.PluginPage(pid, if (tab.isEmpty()) "room" else "room/$tab")

    @Test fun selfHostedRoomInRealRuntime() = runBlocking<Unit> {
        val js = pluginDir()?.let { File(it, "listen_together.js") }?.takeIf { it.isFile }?.readText()
        if (js == null || "nk.ui.float" !in js) { println("SelfRoomTest：插件还没有自建房间，跳过"); return@runBlocking }
        // 假服务器在本机：测试里多给局域网权限
        val s = Plugins.importAll(js.replace("player.control, network", "player.control, network, lan"))
        PluginExtV4.writeStore(pid, "together", true)
        val key = QueueSlots.keyOf(pid, "room"); val base = "http://127.0.0.1:${server.port}"
        withContext(Dispatchers.Main) { Engine.playList(songs, 1) }
        until("开始放") { Engine.state.value.playing && Engine.ready }
        s.page().let { assertTrue("还没填地址和口令" in it && "网易云音乐" !in it, it) }
        shot("self-0-library"); shot("self-1-home", home); s.act("side", "ncm"); shot("self-1-home-ncm", home); s.act("side", "self")

        assertTrue("能连上" in asked(JSONObject().put("v", base), JSONObject().put("v", "room-key-12345")) { s.act("server") })
        assertTrue("\n开房间\n" in s.pageText()); shot("self-2-home-ready", home)
        // 声音在放的时候开房：不断，照着现在的列表交上去
        fake.trail.clear()
        assertEquals("房间开好了，把邀请发给朋友", asked(JSONObject()) { s.act("createSelf") })
        assertEquals(key, QueueSlots.active); assertTrue(QueueSlots.stepped); assertEquals(3, Engine.state.value.queue.size)
        until("报现在放的歌") { got.any { it.optString("op") == "go" } }
        assertEquals("k2", got.first { it.optString("op") == "go" }.getString("k"))
        got.first { it.optString("op") == "add" }.getJSONArray("items").getJSONObject(1).let {
            assertEquals(setOf("title", "artist", "album", "dur", "cover", "src"), it.keySet()); assertEquals("雨后的街角", it.getString("title"))
        }
        until("亮绿灯") { QueueSlots.state.value.info[key]?.status?.tone == "ok" }
        s.page().let { assertTrue("2 人 · 正在一起听" in it && "结束房间" in it && "小林" in it, it) }
        assertTrue(Engine.state.value.playing && fake.trail.none { it == "pause" || it.startsWith("open") }, "开房声音断了：${fake.trail} ${Engine.state.value.let { listOf(it.playing, it.loading, it.want, it.index) }} ${QueueSlots.state.value.info[key]}"); assertTrue(got.none { it.toString().contains("file:") || it.toString().contains(dir.name) }, "本机路径不发出去")
        until("悬浮窗") { PluginFloats.shown(null)?.let { it.title == "雨后的街角" && it.sub == "2 人" && it.tone == "ok" } == true }
        chats(s)

        // 离开房间页：悬浮窗浮在别的页面上，播放列表里多一个标签
        shot("self-6-float"); shot("self-6-float-light", pal = Light); shot("self-6-float-page", Page.Local); shot("self-6-float-wide", w = 1280, h = 760)
        FloatPref.fold(true); shot("self-6-float-small"); FloatPref.fold(false); shot("self-6-queue", queue = true); shot("self-6-home", home)

        // 正在放的这首从头放：告诉房间一起从头，不会被拉回去
        if ("function restart(" in js) {
            until("放过开头") { fake.position > 4_000 && !Engine.state.value.loading }
            got.clear(); fake.trail.clear(); withContext(Dispatchers.Main) { Engine.playAt(Engine.state.value.index) }
            // 打开得慢报的是换到这首，快到看不出来就是拖回开头，结果一样
            withTimeoutOrNull(10_000) { while (cur!!.getLong("pos") > 3_000 || got.none { it.optString("op") in setOf("go", "seek") }) delay(40) }
            assertTrue(cur!!.getString("k") == "k2" && cur!!.getLong("pos") < 3_000, "房间没有从头：$cur ${got.map { it.toString().take(160) }} ${fake.trail}")
            delay(3_000); assertTrue(fake.position < 9_000 && fake.trail.none { it.startsWith("seek") && it.substringAfter(' ').toLong() > 9_000 }, "被拉回去了：${fake.trail}")
        }

        // 朋友加了一首：接在后面，正在放的不断
        add(JSONArray(listOf(JSONObject().put("title", "山外小站").put("artist", "晚钟").put("album", "").put("dur", 180_000).put("cover", "").put("src", JSONObject().put("p", "qqmusic").put("id", "x9"))))); push("list")
        until("多一首") { Engine.state.value.queue.size == 4 }
        assertEquals("山外小站", Engine.state.value.queue.last().title); assertTrue(Engine.state.value.playing); assertEquals("local:self1", Engine.state.value.current?.id)
        // 轮到本机没有的歌：不出声，写明原因
        cur = at("k4", 0, true); push("state")
        until("写明放不了") { "「山外小站」" in s.page() && "等下一首" in s.page() }
        until("停在这首、不出声") { Engine.state.value.let { !it.playing && it.index == 3 } }
        shot("self-7-missing", home, inRoom("list"))

        // 掉线：额度用完写明恢复时间
        full = true; socks.last().close(1001, "going away")
        until("亮红灯") { QueueSlots.state.value.info[key]?.status?.tone == "bad" && "免费额度用完了" in s.page() }
        shot("self-8-quota", home, inRoom("list")); shot("self-8-quota-float"); full = false
        s.act("leave"); until("退出") { QueueSlots.own && PluginFloats.items.isEmpty() }

        // 进朋友的房间；房主改成只有管理员能控制：普通成员看到投票按钮
        me = "m2"; role2 = "member"; cur = at("k1", 5_000, true)
        assertEquals("已经进房", s.act("join", "来听歌 $base/r/ABCDEFGH2345"))
        until("进房") { "好奇猫 的房间" in s.page() && Engine.state.value.queue.size == 4 }
        until("用本机的同一首跟上") { Engine.state.value.let { it.playing && it.current?.id == "local:self0" } && kotlin.math.abs(fake.position - (5_000 + System.currentTimeMillis() - cur!!.getLong("at"))) < 1_000 }
        perm = "role"; push("state"); until("投票按钮") { "投票切歌" in s.page() }
        assertTrue("列表循环" !in s.page()); assertTrue(s.act("vote", more = JSONObject().put("what", "next")).startsWith("已投票"))
        until("票数") { "投票切歌：1/2" in s.page() }; shot("self-9-member", home, inRoom("list"))
        assertEquals("已退出房间", s.act("leave")); until("回到自己的列表") { QueueSlots.own }
    }

    /** 房间页的几个标签：聊天、歌单、成员、更多 */
    private suspend fun chats(s: JsSource) {
        talk(socks.last(), "m2", "", "join"); assertEquals("", s.act("say", "这首好听")); until("自己的话") { chat.length() == 2 }
        talk(socks.last(), "m2", "刚到家，正好赶上"); talk(socks.last(), "m2", "下一首想听《风停在海边》，已经在列表里了")
        until("数新的") { "聊天 2" in s.pageText("room/list") }
        shot("self-3-list", home, inRoom("list")); s.pageText("room/chat").let { assertTrue("刚到家，正好赶上" in it && "小林 进来了" in it && "这首好听" in it, it) }
        shot("self-3-chat", home, inRoom("chat")); shot("self-3-chat-light", home, inRoom("chat"), pal = Light); shot("self-3-chat-wide", home, inRoom("chat"), w = 1280, h = 760)
        s.act("perm", "role"); until("改了权限") { perm == "role" }
        val r = CoroutineScope(Dispatchers.Default).async { s.act("admins") }
        until("弹窗") { HostAsk.queue.isNotEmpty() }; HostAsk.cancel(HostAsk.queue.first()); r.await()
        role2 = "admin"; push("state"); socks.last().send(JSONObject().put("t", "members").put("members", members()).toString())
        until("管理员") { "小林\n管理员" in s.page() }
        vote = ballot("next", "m2"); push("state"); until("投票") { "投票切歌：1/2，小林 发起" in s.page() && "同意切歌" in s.page() }
        shot("self-4-people", home, inRoom("people")); shot("self-4-list-wide", home, inRoom("list"), w = 1280, h = 760)
        vote = null; perm = "all"; push("state"); shot("self-5-more", home, inRoom("more"))
    }
}
