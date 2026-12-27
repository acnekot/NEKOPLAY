package cc.catsuki.nekoplay

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.runComposeUiTest
import kotlinx.coroutines.runBlocking
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** 搜索页的类型那一排：还没搜过、清空、重新进来、换音源、关掉音源时都要和音源支持的类型一致 */
@OptIn(ExperimentalTestApi::class)
class SearchTabsTest {
    private val all = listOf("综合", "单曲", "专辑", "歌手", "歌单", "用户", "歌词")
    private val visit = mutableIntStateOf(0)
    private var others = emptyList<String>()
    private var lang = ""
    private var history = ""

    @BeforeTest fun setUp() {
        TestEnv.init()
        others = Plugins.enabledSources.map { it.id }
        others.forEach { Plugins.set(it, false) }
        lang = Plat.prefs("ui").getString("lang", I18n.AUTO) ?: I18n.AUTO
        history = Plat.prefs("ui").getString("history", "") ?: ""
        Plat.prefs("ui").edit().putString("history", "").apply()
        I18n.set(I18n.ZH_CN)
        // 和刚启动时一样：还没点过来源
        SearchSource.key = ""
    }

    @AfterTest fun tearDown() {
        Plugins.preferredHomeId = { "" }
        listOf("tabsa", "tabsb").forEach { if (Plugins.get(it) != null) Plugins.delete(it) }
        others.forEach { Plugins.set(it, true) }
        SearchSource.key = ""
        Plat.prefs("ui").edit().putString("history", history).apply()
        I18n.set(lang)
    }

    private fun source(id: String, name: String, types: String) = runBlocking {
        Plugins.importAll(
            """
            // @id $id
            // @name $name
            // @version 1.0.0
            // @api 4
            // @search $types
            const asked = [];
            nk.register({
              search(q, type) { asked.push(type); return { items: type === 'track' ? [{ id: 't', title: '$name 的歌', artist: '南岸乐队', album: '海', duration: 200000 }] : [] }; },
              asked() { return asked.slice().sort(); },
            });
            """.trimIndent(),
        )
    }

    private fun asked(s: JsSource) = runBlocking { s.call("asked") }.toString().filter { it.isLetter() || it == ',' }

    private fun ComposeUiTest.page() {
        val nav = Nav()
        setContent {
            CompositionLocalProvider(LocalPal provides Dark, LocalNav provides nav) {
                Box(Modifier.fillMaxSize().background(Dark.page)) { key(visit.intValue) { SearchPage() } }
            }
        }
        waitForIdle()
    }

    private fun ComposeUiTest.assertTabs(vararg shown: String) = all.forEach {
        if (it in shown) onNodeWithText(it).assertExists("该有「$it」") else onNodeWithText(it).assertDoesNotExist()
    }

    private fun ComposeUiTest.search(text: String) {
        onNode(hasSetTextAction()).performTextReplacement(text)
        onNode(hasSetTextAction()).performImeAction()
    }

    private fun ComposeUiTest.awaitText(text: String) =
        waitUntil(timeoutMillis = 10_000) { onAllNodes(hasText(text)).fetchSemanticsNodes().isNotEmpty() }

    @Test fun tabsAreThereBeforeTheFirstSearch() = runComposeUiTest {
        val a = source("tabsa", "音源甲", "track,album,artist,playlist,user,lyric")
        page()
        assertTabs(*all.toTypedArray())

        search("夏夜"); awaitText("音源甲 的歌")
        assertEquals("album,artist,playlist,track,user", asked(a), "默认就是综合")
        assertTabs(*all.toTypedArray())

        onNode(hasSetTextAction()).performTextReplacement(""); waitForIdle()
        assertTabs(*all.toTypedArray())

        runOnIdle { visit.intValue++ }; waitForIdle()
        assertTabs(*all.toTypedArray())
    }

    @Test fun withoutSourcesOnlyLocalPlaylistsCanBeSearched() = runComposeUiTest {
        assertNull(SearchSource.plugin)
        page()
        assertTabs("歌单")
        search("夏夜"); awaitText("NO RESULTS")
        assertTabs("歌单")
    }

    @Test fun tabsFollowTheChosenSource() = runComposeUiTest {
        val a = source("tabsa", "音源甲", "track,album,artist,playlist,user,lyric")
        val b = source("tabsb", "音源乙", "track,album,artist,playlist")
        Plugins.preferredHomeId = { "tabsb" }
        page()
        assertEquals("tabsb", SearchSource.plugin, "没点过时用首页来源")
        assertTabs("综合", "单曲", "专辑", "歌手", "歌单")

        onNodeWithText("音源甲").performClick(); waitForIdle()
        assertTabs(*all.toTypedArray())

        // 先选了歌词，再换到不支持歌词的音源：回到综合，不会去搜一个没有的类型
        onNodeWithText("歌词").performClick(); waitForIdle()
        onNodeWithText("音源乙").performClick(); waitForIdle()
        assertTabs("综合", "单曲", "专辑", "歌手", "歌单")
        search("夏夜"); awaitText("音源乙 的歌")
        assertEquals("album,artist,playlist,track", asked(b))
        assertEquals("", asked(a))

        // 正在用的音源被关掉：换成还开着的那个
        runOnIdle { Plugins.set("tabsb", false) }; waitForIdle()
        assertEquals("tabsa", SearchSource.plugin)
        assertTabs(*all.toTypedArray())
    }
}
