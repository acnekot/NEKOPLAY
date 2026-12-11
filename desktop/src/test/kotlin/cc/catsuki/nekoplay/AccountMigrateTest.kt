package cc.catsuki.nekoplay

import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.json.JSONObject
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** 逐账号凭据迁移（#57）：本体弹窗逐个勾选，用接收设备公钥加密；插件只搬密文 */
class AccountMigrateTest {
    private val ids = listOf("_a57_sync", "_a57_raw", "_a57_native")
    /** native 插件存的缓存内容。带空格：密文是 base64，不会碰巧拼出它（以前用 "big"，随机密文偶尔含这三个字母） */
    private val BIG = "big cache"

    @BeforeTest fun setUp() { TestEnv.init(); Plat.prefs("davmusic").edit().clear().apply(); DavMusic.load() }
    @AfterTest fun tearDown() {
        ids.forEach { Plugins.delete(it) }
        HostAsk.queue.toList().forEach { HostAsk.cancel(it) }
    }

    private fun plugin(id: String, perms: String, type: String, body: String) = """
        // @id $id
        // @name $id
        // @type $type
        // @version 1.0.0
        // @api 4
        // @permissions $perms
        $body
    """.trimIndent()

    private val sync = plugin("_a57_sync", "storage, accounts.migrate", "feature", """
        nk.registerFeature({
          async list() { return await nk.accounts.list(); },
          async me() { return await nk.accounts.recipient(); },
          async exp(sel, to) { return await nk.accounts.exportEncrypted(sel, to); },
          async imp(env) { return await nk.accounts.importEncrypted(env); },
        });
    """.trimIndent())
    // 没有自己的导出钩子：本体整份搬它的存储
    private val raw = plugin("_a57_raw", "storage", "source", """
        nk.register({ search() { return []; }, stream() { return { url: '' }; }, setCookie(c) { nk.store.set('cookie', c); return true; },
          verifyCredentials() { return { ok: nk.store.get('cookie') === 'RAW-SECRET' }; } });
    """.trimIndent())
    // 自己定格式：导出只给 token，导入时自己写回；验证失败时要求重新登录
    private val native = plugin("_a57_native", "storage", "source", """
        nk.register({ search() { return []; }, stream() { return { url: '' }; }, setCookie(c) { nk.store.set('token', c); nk.store.set('cache', 'big cache'); return true; },
          profile() { return { name: '小猫' }; },
          exportCredentials() { return { format: 'native-v1', token: nk.store.get('token') }; },
          importCredentials(p) { nk.store.set('token', p.token); return { ok: true }; },
          verifyCredentials() { return nk.store.get('token') === 'NATIVE-SECRET' ? { ok: true } : { ok: false, message: '令牌过期' }; } });
    """.trimIndent())

    private suspend fun waitAsk(pid: String, not: HostAsk.Req? = null): HostAsk.Req = withTimeout(5000) {
        while (true) { HostAsk.queue.firstOrNull { it.pid == pid && it !== not }?.let { return@withTimeout it }; delay(10) }
        @Suppress("UNREACHABLE_CODE") error("")
    }
    private fun states(r: JSONObject) = r.getJSONArray("results").let { a -> (0 until a.length()).associate { a.getJSONObject(it).let { o -> o.getString("id") to o.getString("state") } } }

    @Test fun recipientKeyIsStableAndBoxesOnlyOpenOnThatDevice() {
        val a = AccountMigrate.recipient(); val b = AccountMigrate.recipient()
        assertEquals(a.getString("key"), b.getString("key")); assertEquals(AccountMigrate.RECIPIENT, a.getString("kind"))
        assertEquals(16, a.getString("fp").length)
        val other = X25519.publicKey(X25519.newPrivate())
        val box = DeviceBox.seal("hi".encodeToByteArray(), other).put("kind", AccountMigrate.KIND)
        val s = runBlocking { Plugins.importAll(sync) }
        val e = assertFailsWith<Exception> { runBlocking { s.call("imp", box) } }
        assertTrue("另一台设备" in (e.message ?: ""), e.message)
        assertFailsWith<Exception> { runBlocking { s.call("imp", JSONObject().put("kind", "other")) } }
        assertTrue(HostAsk.queue.none { it.pid == s.id }, "不认识的数据不弹窗")
    }

    @Test fun accountsMoveOneByOneAndAreVerified() = runBlocking<Unit> {
        val r = Plugins.importAll(raw); val n = Plugins.importAll(native)
        r.call("setCookie", "RAW-SECRET"); n.call("setCookie", "NATIVE-SECRET")
        val s = Plugins.importAll(sync)
        val list = s.call("list") as org.json.JSONArray
        val byId = (0 until list.length()).associate { list.getJSONObject(it).let { o -> o.getString("id") to o } }
        assertEquals("storage", byId.getValue("plugin:_a57_raw").getString("migrate"))
        assertEquals("native", byId.getValue("plugin:_a57_native").getString("migrate"))
        assertEquals("小猫", byId.getValue("plugin:_a57_native").getString("user"))
        assertFalse("SECRET" in list.toString())

        val me = s.call("me") as JSONObject
        // 用户取消：插件什么都拿不到
        val no = async { s.call("exp", null, me) }; HostAsk.cancel(waitAsk(s.id))
        assertEquals("cancelled", (no.await() as JSONObject).getString("reason"))

        val e = async { s.call("exp", org.json.JSONArray().put("plugin:_a57_native"), me.toString()) }
        val q = waitAsk(s.id)
        assertTrue(me.getString("fp") in q.text, "弹窗要显示接收设备指纹")
        assertTrue(q.fields.first { it.key == "plugin:_a57_native" }.on && !q.fields.first { it.key == "plugin:_a57_raw" }.on, "插件点名的默认勾上")
        HostAsk.submit(q, JSONObject())
        assertTrue(HostAsk.queue.contains(q), "一个都不选不能导出")
        HostAsk.submit(q, JSONObject().put("plugin:_a57_native", true).put("plugin:_a57_raw", true))
        val out = e.await() as JSONObject
        assertTrue(out.getBoolean("ok"), out.toString())
        assertFalse("SECRET" in out.toString()); assertFalse(BIG in out.toString())
        val env = out.getJSONObject("envelope")
        assertEquals(AccountMigrate.KIND, env.getString("kind"))
        val plain = DeviceBox.open(env, Plat.prefs("device").getString("xkey", null)!!.chunked(2).map { it.toInt(16).toByte() }.toByteArray())
        assertFalse(BIG in plain.decodeToString(), "native 账号只带插件自己导出的内容")

        // 换一台设备：登录状态清掉，再导入
        Plat.prefs("plugin__a57_raw").edit().clear().apply(); Plat.prefs("plugin__a57_native").edit().clear().apply()
        val i = async { s.call("imp", env.toString()) }
        val pick = waitAsk(s.id)
        assertEquals(setOf("plugin:_a57_raw", "plugin:_a57_native"), pick.fields.map { it.key }.toSet())
        HostAsk.submit(pick, JSONObject().put("plugin:_a57_raw", true).put("plugin:_a57_native", true))
        val res = i.await() as JSONObject
        assertEquals(mapOf("plugin:_a57_raw" to "restored", "plugin:_a57_native" to "restored"), states(res), res.toString())
        assertEquals("\"RAW-SECRET\"", Plugins.get("_a57_raw")!!.storeRaw("cookie"))
        assertEquals("\"NATIVE-SECRET\"", Plugins.get("_a57_native")!!.storeRaw("token"))
        assertNull(Plugins.get("_a57_native")!!.storeRaw("cache"))
        assertFalse("SECRET" in res.toString())

        // 本机没装：unsupported；只勾一个：另一个 skipped
        Plugins.delete("_a57_raw")
        val i2 = async { s.call("imp", env) }
        val p2 = waitAsk(s.id)
        HostAsk.submit(p2, JSONObject().put("plugin:_a57_native", false))
        assertEquals(mapOf("plugin:_a57_raw" to "unsupported", "plugin:_a57_native" to "skipped"), states(i2.await() as JSONObject))
    }

    @Test fun staleTokenNeedsRelogin() = runBlocking<Unit> {
        val n = Plugins.importAll(native); n.call("setCookie", "OLD")
        val s = Plugins.importAll(sync)
        val e = async { s.call("exp", null, s.call("me")) }
        HostAsk.submit(waitAsk(s.id), JSONObject().put("plugin:_a57_native", true))
        val env = (e.await() as JSONObject).getJSONObject("envelope")
        val i = async { s.call("imp", env) }
        HostAsk.submit(waitAsk(s.id), JSONObject().put("plugin:_a57_native", true))
        val res = i.await() as JSONObject
        assertEquals("relogin_required", states(res)["plugin:_a57_native"])
        assertEquals("令牌过期", res.getJSONArray("results").getJSONObject(0).getString("message"))
    }

    @Test fun noPermissionNoAccounts() = runBlocking<Unit> {
        val s = Plugins.importAll(sync.replace("storage, accounts.migrate", "storage"))
        assertFailsWith<Exception> { s.call("list") }
        assertFailsWith<Exception> { s.call("me") }
    }
}
