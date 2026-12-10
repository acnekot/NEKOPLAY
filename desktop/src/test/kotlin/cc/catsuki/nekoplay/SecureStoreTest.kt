package cc.catsuki.nekoplay

import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue

class SecureStoreTest {
    private fun withVault(test: suspend (MutableMap<String, String>) -> Unit) = runBlocking<Unit> {
        TestEnv.init()
        val real = Plat.impl
        // 卸载插件时在后台线程清理，测试线程同时在遍历：假密钥库要能并发读写
        val data: MutableMap<String, String> = java.util.concurrent.ConcurrentHashMap()
        Plat.impl = object : PlatImpl by real {
            override val sourceSessionVault = object : SourceSessionVault {
                override fun read(key: String) = data[key]
                override fun write(key: String, value: String?) { if (value == null) data.remove(key) else data[key] = value }
            }
        }
        try { test(data) } finally { Plat.impl = real }
    }

    @Test fun keysArePerPluginAndLimited() = withVault { data ->
        SecureStore.set("a", "token", "secret-a")
        SecureStore.set("b", "token", "secret-b")
        assertEquals("secret-a", SecureStore.get("a", "token"))
        assertEquals("secret-b", SecureStore.get("b", "token"))
        assertEquals(listOf("token"), SecureStore.keys("a"))
        assertFailsWith<SourceError> { SecureStore.set("a", "../x", "v") }
        assertFailsWith<SourceError> { SecureStore.set("a", "big", "x".repeat(SecureStore.MAX_VALUE + 1)) }
        repeat(SecureStore.MAX_KEYS - 1) { SecureStore.set("a", "k$it", "v") }
        assertFailsWith<SourceError> { SecureStore.set("a", "one-more", "v") }
        SecureStore.set("a", "token", "updated")
        assertEquals("updated", SecureStore.get("a", "token"))
        SecureStore.set("a", "token", null)
        assertNull(SecureStore.get("a", "token"))
        SecureStore.clear("a")
        assertEquals(emptyList(), SecureStore.keys("a"))
        assertTrue(data.keys.none { it.startsWith("plugin-secure:a") })
        assertEquals("secret-b", SecureStore.get("b", "token"))
    }

    @Test fun pluginApiAndUninstall() = withVault { data ->
        assertTrue("storage.secure" in PluginBridge.features())
        val s = Plugins.importAll(
            """
            // @id _secure_store_test
            // @name _secure_store_test
            // @type feature
            // @version 1.0.0
            // @api 4
            // @permissions storage
            nk.registerFeature({
              async put(v) { await nk.secureStorage.set('deviceToken', v); return await nk.secureStorage.get('deviceToken'); },
              async list() { return await nk.secureStorage.keys(); },
              async missing() { return await nk.secureStorage.get('nope'); },
            });
            """.trimIndent()
        )
        assertEquals("t-1", s.call("put", "t-1"))
        assertEquals("[\"deviceToken\"]", s.call("list").toString())
        assertNull(s.call("missing"))
        Plugins.delete(s.id)
        repeat(50) { if (data.keys.any { it.startsWith("plugin-secure:${s.id}") }) delay(20) }
        assertTrue(data.keys.none { it.startsWith("plugin-secure:${s.id}") })
    }
}
