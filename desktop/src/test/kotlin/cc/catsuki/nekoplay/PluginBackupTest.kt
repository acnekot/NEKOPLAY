package cc.catsuki.nekoplay

import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.TimeUnit
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** 插件底座 · 备份绑定与登录数据同步（#55）：插件只触发、搬运密文、看结果 */
class PluginBackupTest {
    private val server = MockWebServer()
    private val ids = listOf("_k55_sync", "_k55_other", "_k55_src")

    @BeforeTest fun setUp() {
        TestEnv.init(); Backup.load()
        Plat.prefs("davmusic").edit().clear().apply(); DavMusic.load()
        Backup.unbind(); Backup.url = "https://dav.example.com/old/"; Backup.user = "me"; Backup.pass = "pw"; Backup.cryptPass = ""; Backup.withLogin = false; Backup.save()
        PluginBackup.minGapMs = 60_000L
    }
    @AfterTest fun tearDown() {
        ids.forEach { Plugins.delete(it) }
        Backup.unbind(); Backup.url = ""; Backup.user = ""; Backup.pass = ""; Backup.save()
        server.shutdown()
    }

    private fun plugin(id: String, perms: String, type: String = "feature", body: String = SYNC) = """
        // @id $id
        // @name $id
        // @type $type
        // @version 1.0.0
        // @api 4
        // @permissions $perms
        $body
    """.trimIndent()

    private companion object {
        const val SYNC = """
            nk.registerFeature({
              async pair(u) { return await nk.net.pair(u); },
              async bind(u, t) { return await nk.backup.bind({ url: u, token: t }); },
              async upload() { return await nk.backup.upload(); },
              state() { return nk.backup.state(); },
              unbind() { nk.backup.unbind(); return true; },
              async exp() { return await nk.credentials.export(); },
              async imp(env) { return await nk.credentials.import(env); },
            });
        """
    }

    private suspend fun waitAsk(pid: String): HostAsk.Req = withTimeout(5000) {
        while (true) { HostAsk.queue.firstOrNull { it.pid == pid }?.let { return@withTimeout it }; delay(10) }
        @Suppress("UNREACHABLE_CODE") error("")
    }
    private suspend fun until(cond: () -> Boolean) = withTimeout(5000) { while (!cond()) delay(10) }

    @Test fun pairedServerBecomesTheBackupTarget() = runBlocking<Unit> {
        server.enqueue(MockResponse().setResponseCode(201)); server.start()
        val base = server.url("/dav/").toString()
        val s = Plugins.importAll(plugin("_k55_sync", "storage, network, lan, backup"))
        assertEquals(false, (s.call("state") as JSONObject).getBoolean("bound"))
        // 没配对不能绑
        assertFailsWith<SourceError> { s.call("bind", base, "tok") }.also { assertTrue("配对" in it.message!!, it.message) }
        val p = async { s.call("pair", base) }; HostAsk.submit(waitAsk(s.id), JSONObject()); assertEquals(true, p.await())
        // 用户拒绝绑定：什么都不变
        val no = async { s.call("bind", base, "tok") }; HostAsk.cancel(waitAsk(s.id))
        assertEquals(false, (no.await() as JSONObject).getBoolean("ok"))
        assertEquals("https://dav.example.com/old/", Backup.url)

        val yes = async { s.call("bind", base, "tok-1") }
        val q = waitAsk(s.id); assertTrue(server.hostName in q.text); HostAsk.submit(q, JSONObject())
        val st = yes.await() as JSONObject
        assertTrue(st.getBoolean("ok")); assertTrue(st.getBoolean("bound")); assertFalse(st.has("token"))
        assertEquals(base, Backup.url); assertEquals("", Backup.user); assertEquals("_k55_sync", Backup.boundBy)

        // 插件替用户上传：Bearer 令牌，内容按备份页设置（这里不带账号登录）
        Plat.prefs("plugin__k55_src").edit().putString("cookie", "\"SECRET-COOKIE\"").apply()
        val up = s.call("upload") as JSONObject
        assertTrue(up.getBoolean("ok"), up.toString())
        val req = server.takeRequest(5, TimeUnit.SECONDS)!!
        assertEquals("PUT", req.method); assertEquals("/dav/nekoplay-backup.json", req.path)
        assertEquals("Bearer tok-1", req.getHeader("Authorization"))
        val body = req.body.readUtf8()
        assertTrue("\"ui\"" in body); assertFalse("SECRET-COOKIE" in body)
        // 一分钟内只能触发一次
        assertEquals("too_soon", (s.call("upload") as JSONObject).getString("reason"))

        // 别的插件不能用这个绑定，也看不到地址
        val other = Plugins.importAll(plugin("_k55_other", "storage, network, backup"))
        val os = other.call("state") as JSONObject
        assertFalse(os.getBoolean("bound")); assertFalse(os.getBoolean("available")); assertFalse(os.has("host"))
        assertFailsWith<SourceError> { other.call("upload") }

        // 收回 backup 权限 → 解除绑定，原来的 WebDAV 设置还原
        PluginPerms.set(s.id, "backup", false)
        assertEquals("", Backup.boundBy); assertEquals("https://dav.example.com/old/", Backup.url); assertEquals("me", Backup.user); assertEquals("pw", Backup.pass)
        assertFailsWith<SourceError> { s.call("state") }
    }

    @Test fun unpairingTheServerUnbindsBackup() = runBlocking<Unit> {
        server.start()
        val base = server.url("/").toString()
        val s = Plugins.importAll(plugin("_k55_sync", "storage, network, lan, backup"))
        val p = async { s.call("pair", base) }; HostAsk.submit(waitAsk(s.id), JSONObject()); p.await()
        val b = async { s.call("bind", base, "") }; HostAsk.submit(waitAsk(s.id), JSONObject()); b.await()
        assertEquals("_k55_sync", Backup.boundBy)
        PluginSessions.unpair(s.id, base)
        assertEquals("", Backup.boundBy); assertEquals("https://dav.example.com/old/", Backup.url)
    }

    @Test fun credentialsMoveAsCiphertextOnly() = runBlocking<Unit> {
        val src = Plugins.importAll(plugin("_k55_src", "storage", "source", """
            nk.register({ search() { return []; }, stream() { return { url: '' }; }, setCookie(c) { nk.store.set('cookie', c); return true; } });
        """.trimIndent()))
        src.call("setCookie", "MUSIC_U=SECRET-COOKIE")
        val s = Plugins.importAll(plugin("_k55_sync", "storage, credentials.sync"))
        assertFailsWith<SourceError> { Plugins.importAll(plugin("_k55_other", "storage")).call("exp") }

        val e = async { s.call("exp") }
        val q = waitAsk(s.id)
        assertEquals(listOf("plugin__k55_src", "pw"), q.fields.map { it.key })
        HostAsk.submit(q, JSONObject().put("plugin__k55_src", true).put("pw", "short"))
        assertNotNull(q.error); assertTrue(HostAsk.queue.contains(q))       // 密码太短：留在弹窗里重填
        HostAsk.submit(q, JSONObject().put("plugin__k55_src", true).put("pw", "correct horse"))
        val out = e.await() as JSONObject
        assertTrue(out.getBoolean("ok")); assertEquals(listOf("_k55_src"), out.getJSONArray("accounts").let { a -> (0 until a.length()).map { a.getString(it) } })
        val env = out.getJSONObject("envelope")
        assertFalse("SECRET" in out.toString()); assertEquals(CredSync.KIND, env.getString("kind"))

        // 换一台设备：登录状态清掉，再导入（插件把密文原样带回来，字符串也行）
        Plat.prefs("plugin__k55_src").edit().clear().apply()
        assertNull(src.storeRaw("cookie"))
        val i = async { s.call("imp", env.toString()) }
        val pw = waitAsk(s.id)
        HostAsk.submit(pw, JSONObject().put("pw", "wrong password"))
        assertNotNull(pw.error)
        HostAsk.submit(pw, JSONObject().put("pw", "correct horse"))
        until { HostAsk.queue.any { it.pid == s.id && it !== pw } }
        val pick = waitAsk(s.id)
        assertEquals(listOf("plugin__k55_src"), pick.fields.map { it.key })
        HostAsk.submit(pick, JSONObject().put("plugin__k55_src", true))
        val res = i.await() as JSONObject
        assertTrue(res.getBoolean("ok"), res.toString())
        assertEquals("\"MUSIC_U=SECRET-COOKIE\"", src.storeRaw("cookie"))
        assertFalse("SECRET" in res.toString())

        // 本机没装的音源：跳过并说明
        val fake = Backup.seal(JSONObject().put("v", 1).put("kind", CredSync.KIND).put("plugin_nope", JSONObject().put("k", "v")), "correct horse").put("kind", CredSync.KIND)
        val i2 = async { s.call("imp", fake) }
        HostAsk.submit(waitAsk(s.id), JSONObject().put("pw", "correct horse"))
        val r2 = i2.await() as JSONObject
        assertEquals("nothing", r2.getString("reason")); assertEquals("nope", r2.getJSONArray("skipped").getString(0))
        // 不是登录数据包：直接拒绝，不弹窗
        assertFailsWith<SourceError> { s.call("imp", JSONObject().put("ui", JSONObject())) }
        assertTrue(HostAsk.queue.none { it.pid == s.id })
        Unit.also { JSONArray() }
    }
}
