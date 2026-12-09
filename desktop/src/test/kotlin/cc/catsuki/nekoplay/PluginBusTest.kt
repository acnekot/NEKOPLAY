package cc.catsuki.nekoplay

import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

/** 插件底座 · 插件间消息（#55 bus） */
class PluginBusTest {
    @BeforeTest fun setUp() { TestEnv.init() }
    @AfterTest fun tearDown() { listOf("_u55_a", "_u55_b", "_u55_c").forEach { Plugins.delete(it) } }

    private fun plugin(id: String, body: String) = """
        // @id $id
        // @name 插件$id
        // @type feature
        // @version 1.2.0
        // @api 4
        // @permissions storage
        $body
    """.trimIndent()

    private val sender = plugin("_u55_a", """
        nk.registerFeature({
          async send(to, topic, data) { return await nk.bus.send(to, topic, data); },
          peers() { return nk.bus.peers(); },
          has() { return nk.host.has('bus'); },
        });
    """.trimIndent())
    private val receiver = plugin("_u55_b", """
        nk.registerFeature({
          onPluginMessage(m) { if (m.topic === 'fail') throw new Error('不行'); return { from: m.from, fromName: m.fromName, echo: m.data }; },
        });
    """.trimIndent())
    private val deaf = plugin("_u55_c", "nk.registerFeature({ ping() { return 1; } });")

    @Test fun pluginsTalkAndOnlyWillingOnesListen() = runBlocking<Unit> {
        val a = Plugins.importAll(sender); Plugins.importAll(receiver); Plugins.importAll(deaf)
        assertEquals(true, a.call("has"))
        val peers = a.call("peers") as JSONArray
        assertEquals(listOf("_u55_b"), (0 until peers.length()).map { peers.getJSONObject(it).getString("id") })
        assertEquals("1.2.0", peers.getJSONObject(0).getString("version"))

        val r = a.call("send", "_u55_b", "hello", JSONObject().put("n", 1)) as JSONObject
        assertEquals("_u55_a", r.getString("from")); assertEquals("插件_u55_a", r.getString("fromName")); assertEquals(1, r.getJSONObject("echo").getInt("n"))
        assertEquals("纯文字", (a.call("send", "_u55_b", "t", "纯文字") as JSONObject).getString("echo"))

        assertFailsWith<SourceError> { a.call("send", "_u55_b", "fail", null) }.also { assertTrue("不行" in it.message!!, it.message) }
        assertFailsWith<SourceError> { a.call("send", "_u55_c", "hello", null) }.also { assertTrue("不接收" in it.message!!, it.message) }
        assertFailsWith<SourceError> { a.call("send", "_u55_a", "hello", null) }
        assertFailsWith<SourceError> { a.call("send", "_u55_b", "", null) }
        assertFailsWith<SourceError> { a.call("send", "_u55_b", "big", "x".repeat(PluginBus.MAX_DATA + 1)) }
        // 停用的插件收不到
        Plugins.set("_u55_b", false); kotlinx.coroutines.delay(300)   // 停用时异步关闭插件，等它关完
        assertFailsWith<SourceError> { a.call("send", "_u55_b", "hello", null) }.also { assertTrue("没有启用" in it.message!!, it.message) }
        Plugins.set("_u55_b", true); kotlinx.coroutines.delay(300)
        // 限频
        val e = runCatching { repeat(PluginBus.RATE + 1) { a.call("send", "_u55_b", "spam", it) } }.exceptionOrNull()
        assertTrue(e?.message?.contains("太频繁") == true, e?.message)
    }
}
