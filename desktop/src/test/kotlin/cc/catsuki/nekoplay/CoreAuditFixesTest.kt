package cc.catsuki.nekoplay

import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** 核心修复回归测试：播放倍速、搜索扩展、WebDAV/CD 桥接与本地化 */
class CoreAuditFixesTest {
    private var keepLang = I18n.AUTO
    private val keepSpeed = Engine.speed

    @AfterTest fun tearDown() {
        runCatching { I18n.set(keepLang) }
        Engine.changeSpeed(keepSpeed)
        runCatching { Plugins.delete("_audit_core") }
        SearchSource.key = ""
    }

    @Test fun speedClampsAndFormats() {
        TestEnv.init()
        Engine.changeSpeed(1.5f)
        assertEquals(1.5f, Engine.speed)
        assertEquals("1.5×", formatSpeed(Engine.speed))
        Engine.changeSpeed(5f)
        assertEquals(2.0f, Engine.speed)
        Engine.changeSpeed(0.1f)
        assertEquals(0.5f, Engine.speed)
        assertEquals("1.0×", formatSpeed(1f))
        assertEquals("1.25×", formatSpeed(1.25f))
    }

    @Test fun menuIdsAndBridgePreserveDavAndCdSrc() = runBlocking {
        TestEnv.init()
        assertTrue("watchVideo" in PluginBridge.TRACK_MENU_IDS)
        assertTrue("speed" in PluginBridge.TRACK_MENU_IDS)
        val s = Plugins.importAll(
            """
            // @id _audit_core
            // @name 审计测试
            // @version 1.0.0
            // @api 4
            // @search track,voice
            nk.register({
              defaultSearchKeyword() { return { show: '推荐热词', keyword: '周杰伦' }; },
              searchVoices(q, page) { return page > 1 ? [] : [{ id: 'r1', name: '夜航播客', desc: '晚安电台', count: 12 }]; },
            });
            """.trimIndent(),
        )
        s.start()
        val dav = PluginBridge.trackFrom(s, JSONObject().put("id", "dav:/music/a.flac").put("title", "测试"))
        assertEquals("dav:/music/a.flac", dav.src)
        assertTrue(dav.local)

        SearchSource.key = s.id
        assertEquals("推荐热词" to "周杰伦", SourceApi.defaultSearchKeyword())
        val voices = SourceApi.searchVoices(s.id, "夜航", 1)
        assertEquals(1, voices.size)
        assertEquals("夜航播客", voices[0].name)
        val r = SearchRes(6).plus(voices, "voice", 1)
        assertEquals(1, r.radios.size)
        assertFalse(r.empty)
    }

    @Test fun dayLabelAndFmtTimeRespectI18n() {
        TestEnv.init()
        keepLang = Plat.prefs("ui").getString("lang", I18n.AUTO) ?: I18n.AUTO
        I18n.set(I18n.ZH_CN)
        assertEquals("更早记录", Store.dayLabel(""))
        assertEquals("1 小时 5 分", Stats.fmtTime(3900))
        assertEquals("3 分钟", Stats.fmtTime(180))
        assertEquals("45 秒", Stats.fmtTime(45))

        I18n.set(I18n.EN)
        assertEquals("Earlier", Store.dayLabel(""))
        assertEquals("1h 5m", Stats.fmtTime(3900))
        assertEquals("3 min", Stats.fmtTime(180))
        assertEquals("45s", Stats.fmtTime(45))
    }
}
