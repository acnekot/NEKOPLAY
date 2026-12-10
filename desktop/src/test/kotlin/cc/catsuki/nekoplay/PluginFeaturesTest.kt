package cc.catsuki.nekoplay

import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** docs/plugin-features.json 由 [PluginFeatures] 生成；不一致时带 UPDATE_FEATURES=1 重跑这个测试 */
class PluginFeaturesTest {
    private val file = File("../docs/plugin-features.json")

    @Test fun noDuplicatesAndSnapshotsAreSubsets() {
        val names = PluginFeatures.BASE + PluginFeatures.CONDITIONAL.map { it.name }
        assertEquals(names.size, names.toSet().size, "能力名重复：${names.groupBy { it }.filterValues { it.size > 1 }.keys}")
        PluginFeatures.SNAPSHOTS.forEach { (k, v) -> assertTrue(PluginFeatures.BASE.containsAll(v), "$k 里有现在没有的能力") }
        assertTrue(PluginFeatures.CONDITIONAL.all { c -> c.platforms.all { it in listOf("desktop", "android", "ios") } })
    }

    @Test fun exportedFileIsUpToDate() {
        val text = PluginFeatures.exportText()
        org.json.JSONObject(text) // 必须是合法 JSON
        if (System.getenv("UPDATE_FEATURES") == "1") file.writeText(text)
        assertEquals(text, file.takeIf { it.exists() }?.readText()?.replace("\r\n", "\n"), "docs/plugin-features.json 过期了：带 UPDATE_FEATURES=1 重跑 PluginFeaturesTest")
    }
}
