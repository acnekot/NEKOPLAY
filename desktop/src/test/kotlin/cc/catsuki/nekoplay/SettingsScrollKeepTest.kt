package cc.catsuki.nekoplay

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.asSkiaBitmap
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.hasScrollToNodeAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.unit.dp
import org.jetbrains.skia.EncodedImageFormat
import org.jetbrains.skia.Image
import java.io.File
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * #365：设置里点进下一级再返回，上一级停在离开时的位置；多级各记各的；
 * 返回按钮、返回键 / 手势（都走 Nav.pop / back / pageBack）、手机和宽屏都一样；离开设置再进来从顶上开始。
 */
@OptIn(ExperimentalTestApi::class)
class SettingsScrollKeepTest {
    private var oldLang = I18n.AUTO
    private var oldWide = false

    @BeforeTest fun init() {
        TestEnv.init()
        oldLang = Plat.prefs("ui").getString("lang", I18n.AUTO) ?: I18n.AUTO
        I18n.set(I18n.ZH_CN)
        oldWide = Screen.wide
    }

    @AfterTest fun reset() { I18n.set(oldLang); Screen.wide = oldWide }

    @Test fun keysCoverAllStackPages() {
        val sub = Page.SetSub("play")
        assertEquals("0:Settings", PageStates.keyFor(listOf(Page.Settings), Page.Settings))
        assertEquals("1:${Page.SetSub("play")}", PageStates.keyFor(listOf(Page.Settings, sub), sub))
        assertEquals("0:Search", PageStates.keyFor(listOf(Page.Search), Page.Search), "搜索页也应保留滚动与状态")
        assertEquals("0:PluginMgr", PageStates.keyFor(listOf(Page.PluginMgr), Page.PluginMgr), "独立页面也应按层记录状态")
        assertNotNull(PageStates.keyFor(listOf(Page.Settings, Page.PluginMgr), Page.PluginMgr), "从设置点进来的插件页要记")
        assertNull(PageStates.keyFor(listOf(Page.Settings), sub), "不在栈里没有键")
        // 同一页在不同层各记各的
        val twice = listOf(Page.Settings, Page.SetSub("look"), Page.SetSub("bgcolor"), Page.SetSub("look"))
        assertEquals("3:${Page.SetSub("look")}", PageStates.keyFor(twice, Page.SetSub("look")))
    }

    @Test fun poppedPagesAreForgotten() {
        val deep = listOf(Page.Settings, Page.SetSub("play"), Page.VolumeNorm)
        val saved = PageStates.live(deep)
        assertEquals(3, saved.size)
        assertEquals(setOf("2:${Page.VolumeNorm}"), PageStates.stale(saved, deep.dropLast(1)))
        assertEquals(saved, PageStates.stale(saved, emptyList()), "离开设置全部删掉")
        // 换了一页推到同一层，旧的那份也删掉
        assertEquals(setOf("1:${Page.SetSub("play")}"), PageStates.stale(saved - "2:${Page.VolumeNorm}", listOf(Page.Settings, Page.SetSub("look"))))
    }

    /** 手机：子页面层（返回栏、边缘滑返都在这层里） */
    @Composable private fun Phone(nav: Nav) = Host(nav) {
        val sub = remember { Animatable(0f) }
        // 和 Root.kt 一样：栈空了整层收走（这里不放动画，直接到位）
        val inSub = nav.stack.isNotEmpty()
        LaunchedEffect(inSub) { sub.snapTo(if (inSub) 1f else 0f) }
        SubLayer(sub, 412f)
    }

    /** 宽屏：内容区只画栈顶一页，和 Wide.kt 一样用 AnimatedContent 切页 */
    @Composable private fun Wide(nav: Nav) = Host(nav) {
        AnimatedContent(nav.stack.lastOrNull(), label = "wideTest") { k -> if (k != null) PageContent(k) }
    }

    @Composable private fun Host(nav: Nav, content: @Composable () -> Unit) {
        CompositionLocalProvider(LocalPal provides Light, LocalNav provides nav) {
            ProvidePageStates(nav) {
                Box(Modifier.size(412.dp, 520.dp).testTag("page").background(Light.page)) { content() }
            }
        }
    }

    private fun ComposeUiTest.top(text: String): Offset =
        onNodeWithText(text).fetchSemanticsNode().layoutInfo.coordinates.positionInRoot()

    private fun ComposeUiTest.shown(text: String) = onAllNodes(hasText(text)).fetchSemanticsNodes().any { n ->
        val y = n.layoutInfo.coordinates.positionInRoot().y
        n.layoutInfo.isPlaced && y >= 0f && y < 520f * density.density
    }

    private fun ComposeUiTest.scrollTo(text: String) {
        // 播放页里还有横着滚的选项条，只找竖着滚的整页列表
        onNode(hasScrollToNodeAction() and SemanticsMatcher.keyIsDefined(SemanticsProperties.VerticalScrollAxisRange)).performScrollToNode(hasText(text)); waitForIdle()
    }

    private fun ComposeUiTest.shot(name: String) {
        val dir = System.getenv("SHOT_DIR") ?: return
        Image.makeFromBitmap(onNodeWithTag("page").captureToImage().asSkiaBitmap()).use { img ->
            img.encodeToData(EncodedImageFormat.PNG)!!.use { File(dir).mkdirs(); File(dir, "$name.png").writeBytes(it.bytes) }
        }
    }

    private fun ComposeUiTest.walk(nav: Nav, back: Nav.() -> Unit, tag: String) {
        nav.push(Page.Settings); waitForIdle()
        assertTrue(shown("本地用户"), "一开始在顶上")
        scrollTo("关于")
        val homeAt = top("关于")
        assertFalse(shown("本地用户"), "滚下去了")
        shot("$tag-1-home-scrolled")

        nav.push(Page.SetSub("play")); waitForIdle()
        scrollTo("上一首直接切歌")
        val playAt = top("上一首直接切歌")

        nav.push(Page.VolumeNorm); waitForIdle()
        back(nav); waitForIdle()
        assertEquals(Page.SetSub("play"), nav.stack.last())
        assertEquals(playAt, top("上一首直接切歌"), "第二级回到原来的位置")
        shot("$tag-2-play-restored")

        back(nav); waitForIdle()
        assertEquals(Page.Settings, nav.stack.last())
        assertEquals(homeAt, top("关于"), "设置首页回到原来的位置，屏幕内的偏移也一样")
        assertFalse(shown("本地用户"))
        shot("$tag-3-home-restored")

        // 再点进同一页是新的一页，从顶上开始
        nav.push(Page.SetSub("play")); waitForIdle()
        assertTrue(shown("音质"), "重新点进来的子页从顶上开始")
        back(nav); waitForIdle()
        assertEquals(homeAt, top("关于"))

        // 离开设置再进来，从顶上开始
        back(nav); waitForIdle()
        assertTrue(nav.stack.isEmpty())
        nav.push(Page.Settings); waitForIdle()
        assertTrue(shown("本地用户"), "离开设置再进来从顶上开始")
    }

    @Test fun phoneBackKeyAndGesture() = runComposeUiTest {
        Screen.wide = false
        val nav = Nav()
        setContent { Phone(nav) }
        waitForIdle()
        walk(nav, { back() }, "phone")
    }

    @Test fun phoneBackButton() = runComposeUiTest {
        Screen.wide = false
        val nav = Nav()
        setContent { Phone(nav) }
        waitForIdle()
        walk(nav, { pageBack() }, "phone-btn")
    }

    @Test fun wideBackButton() = runComposeUiTest {
        Screen.wide = true
        val nav = Nav()
        setContent { Wide(nav) }
        waitForIdle()
        walk(nav, { pageBack() }, "wide")
    }

    @Test fun wideEdgeSwipePops() = runComposeUiTest {
        Screen.wide = true
        val nav = Nav()
        setContent { Wide(nav) }
        waitForIdle()
        walk(nav, { pop() }, "wide-pop")
    }
}
