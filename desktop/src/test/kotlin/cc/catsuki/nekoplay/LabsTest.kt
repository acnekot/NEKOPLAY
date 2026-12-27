package cc.catsuki.nekoplay

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asSkiaBitmap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.hasScrollToNodeAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.runBlocking
import org.jetbrains.skia.EncodedImageFormat
import org.jetbrains.skia.Image
import java.io.File
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** 设置 → 尝鲜功能：默认全关、记得住、插件能往里加、一项都没有时不露出入口（设了 SHOT_DIR 时存图） */
@OptIn(ExperimentalTestApi::class)
class LabsTest {
    private val lang get() = Plat.prefs("ui").getString("lang", I18n.AUTO) ?: I18n.AUTO
    private var oldLang = I18n.AUTO
    private var oldSubs = emptyList<String>()

    @BeforeTest fun init() {
        TestEnv.init(); oldLang = lang; I18n.set(I18n.ZH_CN)
        Labs.testList = listOf(Labs.Lab("_a", "最近播放"), Labs.Lab("_b", "云盘上传", cap = "_noSuchCap"), Labs.Lab("_c", "这台设备没有") { false })
        Labs.load()
        // 尝鲜功能那一页会去拉官方订阅，里面也有尝鲜插件，拉没拉到会让条数时多时少：测试里先不订阅
        PluginSubs.load(); oldSubs = PluginSubs.urls; oldSubs.forEach(PluginSubs::remove)
    }

    @AfterTest fun reset() {
        listOf("_a", "_b", "_c").forEach { Labs.set(it, false) }
        Labs.testList = null; I18n.set(oldLang); oldSubs.forEach(PluginSubs::add)
    }

    private fun plugin() = """
        // @id _labs_p
        // @name 一个插件
        // @type feature
        // @version 1.0.0
        // @api 4
        // @permissions storage
        nk.registerFeature({
          settings: [{ section: 'labs', key: 'tryIt', type: 'switch', title: '插件里的新功能', default: false }],
          entries: [{ id: 'new', title: '新页面', where: ['nav'], visibleWhen: '${'$'}store.tryIt' }, { id: 'old', title: '旧页面', where: ['nav'] }],
          actions: [{ id: 'act', title: '新动作', visibleWhen: '${'$'}store.tryIt' }],
        });
    """.trimIndent()

    @Test fun offByDefaultAndRemembered() {
        assertEquals(listOf("_a", "_b"), Labs.list.map { it.id }, "不支持的平台不列出来")
        assertFalse(Labs.on("_a"))
        Labs.set("_a", true); Labs.set("_c", true)
        assertTrue(Labs.on("_a")); assertFalse(Labs.on("_c"), "不支持的平台打不开")
        Labs.load()
        assertTrue(Labs.on("_a"), "重启后还记得")
        Labs.set("_a", false); Labs.load()
        assertFalse(Labs.on("_a"))
    }

    @Test fun pluginSwitchControlsItsEntries() = runBlocking {
        val s = Plugins.importAll(plugin())
        try {
            fun nav() = PluginBridge.entries("nav").filter { it.pid == s.id }.map { it.id }
            fun acts() = PluginBridge.actions("track").filter { it.pid == s.id }.map { it.id }
            assertEquals(0 to 3, labsCount())
            assertEquals(listOf("old"), nav()); assertTrue(acts().isEmpty())
            PluginExtV4.writeStore(s.id, "tryIt", true)
            assertEquals(1 to 3, labsCount())
            assertEquals(listOf("new", "old"), nav()); assertEquals(listOf("act"), acts())
        } finally { Plugins.delete(s.id) }
        Labs.testList = emptyList()
        assertNull(labsCount(), "一项都没有")
    }

    private fun ComposeUiTest.page(nav: Nav, sec: String?, name: String? = null) {
        setContent {
            CompositionLocalProvider(LocalPal provides Light, LocalNav provides nav) {
                Box(Modifier.size(412.dp, 760.dp).testTag("page").background(Light.page)) { SettingsPage(sec) }
            }
        }
        waitForIdle(); if (name != null) shot(name)
    }

    private fun ComposeUiTest.shot(name: String) {
        val dir = System.getenv("SHOT_DIR") ?: return
        Image.makeFromBitmap(onNodeWithTag("page").captureToImage().asSkiaBitmap()).use { img ->
            img.encodeToData(EncodedImageFormat.PNG)!!.use { File(dir).mkdirs(); File(dir, "$name.png").writeBytes(it.bytes) }
        }
    }

    @Test fun rowOpensThePage() = runComposeUiTest {
        val nav = Nav()
        page(nav, null)
        onNode(hasScrollToNodeAction()).performScrollToNode(hasText("尝鲜功能"))
        waitForIdle(); shot("labs-entry")
        onNodeWithText("尝鲜功能").performClick()
        waitForIdle()
        assertEquals(Page.SetSub("labs"), nav.stack.last())
    }

    @Test fun switchesWorkAndHintWhenThePluginIsTooOld() = runComposeUiTest {
        val nav = Nav()
        page(nav, "labs")
        onNodeWithText("最近播放").performClick(); waitForIdle()
        assertTrue(Labs.on("_a")); assertNull(nav.toast)
        shot("labs-page")
        onNodeWithText("云盘上传").performClick(); waitForIdle()
        assertTrue(Labs.on("_b"), "没有插件支持也能先打开")
        assertEquals("要先更新音源插件才能用", nav.toast)
    }

    @Test fun optionsShowOnlyWhileTheFeatureIsOn() = runComposeUiTest {
        Labs.testList = null
        try {
            val nav = Nav()
            page(nav, "labs")
            val before = labsCount()!!
            onNodeWithText("只显示起点").assertDoesNotExist()
            onNodeWithText("副歌标记").performClick(); waitForIdle()
            assertFalse(Labs.on(Chorus.START_ONLY), "默认关")
            onNodeWithText("只显示起点").performClick(); waitForIdle()
            assertTrue(Labs.on(Chorus.START_ONLY)); shot("labs-chorus")
            assertEquals(before.first + 1 to before.second, labsCount(), "小选项不算一个功能")
            onNodeWithText("副歌标记").performClick(); waitForIdle()
            assertFalse(Labs.on(Chorus.START_ONLY))
            onNodeWithText("只显示起点").assertDoesNotExist()
        } finally { Labs.set(Chorus.LAB, false); Labs.set(Chorus.START_ONLY, false) }
    }

    @Test fun hiddenWhenEmpty() = runComposeUiTest {
        Labs.testList = emptyList()
        page(Nav(), null)
        onNode(hasScrollToNodeAction()).performScrollToNode(hasText("关于"))
        waitForIdle()
        onNodeWithText("尝鲜功能").assertDoesNotExist()
    }
}
