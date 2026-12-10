package cc.catsuki.nekoplay

import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.test.fail

/** features.levels：能力等级、nk.host.has('名字@2') / level()，以及 @requires 缺能力时拒绝安装 */
class PluginFeatureLevelTest {
    @AfterTest fun reset() { PluginFeatures.levelsOverride = null }

    private fun plugin(id: String, requires: String?, body: String = "nk.registerFeature({});") = """
        // @id $id
        // @name $id
        // @type feature
        // @version 1.0.0
        // @api 4
        // @permissions storage
        ${requires?.let { "// @requires $it" } ?: ""}
        $body
    """.trimIndent()

    @Test fun parseAndMissing() {
        PluginFeatures.levelsOverride = mapOf("bus" to 3)
        val have = listOf("bus", "timer")
        assertEquals("bus" to 2, PluginFeatures.parse(" bus@2 "))
        assertEquals("bus" to 1, PluginFeatures.parse("bus@x"))
        assertEquals(3, PluginFeatures.level("bus", have))
        assertEquals(1, PluginFeatures.level("timer", have))
        assertEquals(0, PluginFeatures.level("lan.serve", have))
        assertEquals(listOf("bus@4", "lan.serve", "nope"), PluginFeatures.missing(listOf("bus@3", "bus@4", "timer", "lan.serve", "nope"), have))
        assertTrue(PluginFeatures.needsNewerHost("bus@4"))
        assertTrue(PluginFeatures.needsNewerHost("nope"))
        assertFalse(PluginFeatures.needsNewerHost("lan.serve"))  // 本体认得，只是这台设备没有
        val text = PluginFeatures.missingText(listOf("bus@4", "lan.serve"))
        assertTrue("更新的 NEKOPLAY" in text && "bus@4" in text && "这台设备不支持" in text && "lan.serve" in text, text)
    }

    @Test fun jsProbe() = runBlocking<Unit> {
        TestEnv.init()
        PluginFeatures.levelsOverride = mapOf("bus" to 2)
        val s = Plugins.importAll(plugin("_lvl_js", null, """
            nk.registerFeature({ probe() { return JSON.stringify({
              b1: nk.host.has('bus'), b2: nk.host.has('bus@2'), b3: nk.host.has('bus@3'), lb: nk.host.level('bus'),
              lt: nk.host.level('timer'), ln: nk.host.level('nope'), hn: nk.host.has('nope@1'), me: nk.host.has('features.levels') }); } });
        """.trimIndent()))
        try {
            val o = JSONObject(s.call("probe") as String)
            assertTrue(o.getBoolean("b1")); assertTrue(o.getBoolean("b2")); assertFalse(o.getBoolean("b3"))
            assertEquals(2, o.getInt("lb")); assertEquals(1, o.getInt("lt")); assertEquals(0, o.getInt("ln"))
            assertFalse(o.getBoolean("hn")); assertTrue(o.getBoolean("me"))
        } finally { Plugins.delete(s.id) }
    }

    @Test fun requiresBlocksInstall() = runBlocking<Unit> {
        TestEnv.init()
        val ok = Plugins.importAll(plugin("_lvl_ok", "timer, bus@1"))
        try { assertEquals(listOf("timer", "bus@1"), ok.requires); assertTrue(ok.missingFeatures.isEmpty()) } finally { Plugins.delete(ok.id) }
        try {
            Plugins.importAll(plugin("_lvl_bad", "timer, bus@9, made.up"))
            fail("缺能力的插件不能装上")
        } catch (e: SourceError) {
            assertEquals(ErrCode.UNSUPPORTED, e.code)
            assertTrue("bus@9" in (e.message ?: "") && "made.up" in (e.message ?: ""), e.message)
        }
        assertEquals(null, Plugins.get("_lvl_bad"), "装失败要回滚")
        assertEquals(listOf("storage.secure"), PluginSubs.Item("x", "x", "1", "", "", "u", "s", requires = listOf("storage.secure")).requires)
    }

    /** 导出文件里的 levels 和代码一致；等级只能从 2 起写（1 是默认，不用写） */
    @Test fun exportedLevels() {
        assertTrue(PluginFeatures.LEVELS.all { (k, v) -> k in PluginFeatures.BASE || PluginFeatures.CONDITIONAL.any { it.name == k } })
        assertTrue(PluginFeatures.LEVELS.values.all { it >= 2 })
        val doc = JSONObject(java.io.File("../docs/plugin-features.json").readText())
        assertEquals(PluginFeatures.LEVELS, doc.getJSONObject("levels").toMap().mapValues { (it.value as Number).toInt() })
    }
}
