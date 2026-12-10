package cc.catsuki.nekoplay

import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import kotlin.test.Test
import kotlin.test.assertEquals

/** meta.i18n：头注释 @name:en 等按界面语言挑，订阅条目的 i18n 同理；没有对应语言用原文 */
class PluginI18nTest {
    private val script = """
        // @id _i18n_test
        // @name 桌面歌词
        // @name:en Desktop Lyrics
        // @name:ZH-tw 桌面歌詞
        // @desc 在桌面上显示歌词
        // @desc:ja デスクトップに歌詞を表示
        // @type feature
        // @version 1.0.0
        // @api 4
        // @permissions storage
        // @details 第一段
        // @details 第二段
        // @details:en First
        // @details:en Second
        nk.registerFeature({});
    """.trimIndent()

    @Test fun headerPicksActiveLanguage() {
        val m = PluginI18n.meta(script)
        assertEquals("桌面歌词", m["name"])
        assertEquals("Desktop Lyrics", PluginI18n.pick(m, "name", "en"))
        assertEquals("桌面歌詞", PluginI18n.pick(m, "name", "zh-TW"))
        assertEquals("桌面歌词", PluginI18n.pick(m, "name", "zh-CN"))
        assertEquals("桌面歌词", PluginI18n.pick(m, "name", "ja"))
        assertEquals("デスクトップに歌詞を表示", PluginI18n.pick(m, "desc", "ja"))
        assertEquals("在桌面上显示歌词", PluginI18n.pick(m, "desc", "en"))
        assertEquals("First\nSecond", PluginI18n.details(script, "en"))
        assertEquals("第一段\n第二段", PluginI18n.details(script, "ja"))
        assertEquals("feature", m["type"])
    }

    /** 主语言兜底：@name:zh 对 zh-CN / zh-TW 都生效，完整语言优先 */
    @Test fun baseLanguageFallback() {
        val m = mapOf("name" to "x", "name:zh" to "中", "name:zh-tw" to "繁")
        assertEquals("繁", PluginI18n.pick(m, "name", "zh-TW"))
        assertEquals("中", PluginI18n.pick(m, "name", "zh-CN"))
        assertEquals("x", PluginI18n.pick(m, "name", "en"))
    }

    @Test fun subscriptionItems() {
        val i18n = PluginI18n.fromJson(JSONObject("""{"EN": {"name": "Demo", "desc": ""}, "ja": {"desc": "説明"}, "bad": 1}"""))
        assertEquals(setOf("en", "ja"), i18n.keys)
        val item = PluginSubs.Item("d", "示例", "1", "", "说明", "u", "s", details0 = "详情", i18n = i18n)
        assertEquals(PluginI18n.pickSub(i18n, "name", "示例"), item.name)  // 跟着当前界面语言
        assertEquals("Demo", PluginI18n.pickSub(i18n, "name", "示例", "en"))
        assertEquals("说明", PluginI18n.pickSub(i18n, "desc", "说明", "en"))
        assertEquals("説明", PluginI18n.pickSub(i18n, "desc", "说明", "ja"))
    }

    /** 装上以后名字 / 简介跟着界面语言变，权限确认框里的名字也一样 */
    @Test fun installedPluginFollowsLanguage() = runBlocking<Unit> {
        TestEnv.init()
        val s = Plugins.importAll(script)
        try {
            val lang = I18n.active
            assertEquals(PluginI18n.pick(s.meta, "name", lang), s.name)
            assertEquals(s.name, PluginPerms.inspect(script).name)
            assertEquals(PluginI18n.details(script, lang), s.details)
            assertEquals("_i18n_test", s.id)
        } finally { Plugins.delete(s.id) }
    }
}
