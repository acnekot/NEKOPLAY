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
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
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
import kotlin.test.assertTrue

/** 尝鲜功能：最近播放里能切到账号那一份（设了 SHOT_DIR 时存图） */
@OptIn(ExperimentalTestApi::class)
class RecentCloudTest {
    private lateinit var src: JsSource
    private var oldLang = I18n.AUTO

    private fun plugin() = """
        // @id _recent_src
        // @name 测试音乐
        // @type source
        // @version 1.0.0
        // @api 4
        // @permissions storage
        const t = (id, title, artist, h, device) => ({ id, title, artist, album: '专辑', duration: 200000, playedAt: Date.now() - h * 3600000, device });
        nk.register({
          async account() { return { uid: '1', name: '我' }; },
          async recentPlays(limit) {
            if (nk.store.get('fail')) throw new Error('网络断了');
            return [t('2', '昨天在电脑上听的', '乙', 30, '电脑'), t('1', '刚在手机上听的', '甲', 0, 'iPhone')];
          },
        });
    """.trimIndent()

    @BeforeTest fun init() {
        TestEnv.init()
        oldLang = Plat.prefs("ui").getString("lang", I18n.AUTO) ?: I18n.AUTO; I18n.set(I18n.ZH_CN)
        runBlocking { src = Plugins.importAll(plugin()); PluginStore.refresh().join() }
        Labs.set("recent", true)
    }

    @AfterTest fun reset() {
        Labs.set("recent", false); I18n.set(oldLang)
        runBlocking { Plugins.delete(src.id); PluginStore.drop(src.id).join() }
    }

    @Test fun parsesNewestFirstWithDevice() = runBlocking {
        val l = accountRecent(src.id)
        assertEquals(listOf("刚在手机上听的", "昨天在电脑上听的"), l.map { it.track.title })
        assertEquals("iPhone", l[0].device)
        assertTrue(l.all { it.day.isNotEmpty() && it.track.id.startsWith("@_recent_src:") })
        assertTrue(recentLabel(l[0])!!.endsWith(" · iPhone"))
        assertEquals(null, recentLabel(RecentEntry(l[0].track)))
    }

    @Test fun tabsNeedTheSwitchAndALogin() {
        assertEquals(listOf(src.id), recentSources().map { it.id })
        assertTrue(recentSources(emptyMap()).isEmpty(), "没登录就没有")
        Labs.set("recent", false)
        assertTrue(recentSources().isEmpty(), "开关关着就没有")
    }

    private fun ComposeUiTest.show(nav: Nav) {
        setContent {
            CompositionLocalProvider(LocalPal provides Light, LocalNav provides nav) {
                Box(Modifier.size(412.dp, 760.dp).testTag("page").background(Light.page)) { DetailPage(nav.stack.last() as Page.Detail) }
            }
        }
        waitForIdle()
    }

    private fun ComposeUiTest.shot(name: String) {
        val dir = System.getenv("SHOT_DIR") ?: return
        Image.makeFromBitmap(onNodeWithTag("page").captureToImage().asSkiaBitmap()).use { img ->
            img.encodeToData(EncodedImageFormat.PNG)!!.use { File(dir).mkdirs(); File(dir, "$name.png").writeBytes(it.bytes) }
        }
    }

    @Test fun switchToTheAccountList() = runComposeUiTest {
        val nav = Nav().apply { push(Page.Detail("recent", "recent", "最近播放")) }
        show(nav)
        onNodeWithText("本机记录 · 按天划分").assertExists()
        onNodeWithText("测试音乐").performClick()
        waitUntil(timeoutMillis = 5_000) { onAllNodesWithText("刚在手机上听的").fetchSemanticsNodes().isNotEmpty() }
        onNodeWithText("账号记录 · 按天划分").assertExists()
        assertEquals(1, nav.stack.count { it is Page.Detail }, "换标签不多压一页")
        shot("recent-account")
        onNodeWithText("本机").performClick(); waitForIdle()
        onNodeWithText("本机记录 · 按天划分").assertExists()
    }

    @Test fun failureCanBeRetried() = runComposeUiTest {
        PluginExtV4.writeStore(src.id, "fail", true)
        val nav = Nav().apply { push(Page.Detail("recent", src.id, "最近播放")) }
        show(nav)
        waitUntil(timeoutMillis = 5_000) { onAllNodesWithText("重试").fetchSemanticsNodes().isNotEmpty() }
        PluginExtV4.writeStore(src.id, "fail", null)
        onNodeWithText("重试").performClick()
        waitUntil(timeoutMillis = 5_000) { onAllNodesWithText("刚在手机上听的").fetchSemanticsNodes().isNotEmpty() }
    }

    @Test fun plainPageWhenOff() = runComposeUiTest {
        Labs.set("recent", false)
        show(Nav().apply { push(Page.Detail("recent", "recent", "最近播放")) })
        onNodeWithText("测试音乐").assertDoesNotExist()
    }
}
