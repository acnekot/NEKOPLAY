package cc.catsuki.nekoplay

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.runComposeUiTest
import androidx.compose.ui.unit.dp
import cc.catsuki.nekoplay.ui.player.SLEEP_TITLE
import cc.catsuki.nekoplay.ui.player.sleepSheet
import kotlin.math.abs
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/** 底部面板：都能往下拉收起、右上角都有 ×；列表滚过的那次按下不带走面板；单选菜单行尾打勾；「定时关闭」一个叫法 */
@OptIn(ExperimentalTestApi::class)
class PanelPullTest {
    private val nav = Nav()
    private var lang = ""
    private var keep = PlayState()
    private var wide = false
    private var style = 0
    private val songs = (0 until 60).map { Track("pp$it", "第 $it 首", "白鹭", "专辑", 186_000, null) }

    private val floorOf = Comment(101, "晚风不等人", "u101", "", "前奏一出来就想起那年夏天的海边。", 1286, 0, null, 26)

    @BeforeTest fun setUp() {
        TestEnv.init(); Store.init(); Undo.settle(); Remote.reset()
        keep = Engine.state.value; wide = Screen.wide; style = PlayerLayout.style
        Screen.wide = false; SpPanel.dismiss(); YtmPanel.open = false
        lang = Plat.prefs("ui").getString("lang", I18n.AUTO) ?: I18n.AUTO
        I18n.set(I18n.ZH_CN)
        Engine.state.value = PlayState(songs, 0, queueGen = -5)
    }

    @AfterTest fun tearDown() {
        SpPanel.dismiss(); YtmPanel.open = false; PlayerLayout.setStyle(style); Features.set("sleep", true)
        Engine.state.value = keep; Screen.wide = wide; I18n.set(lang)
    }

    /** 手机上从底部弹出来的每一种 */
    private enum class Kind { MENU, SONG_MENU, QUEUE, COMMENTS, DEVICES, SLEEP, SP_QUEUE, SHARE, YTM_QUEUE, FLOOR }

    private fun open(k: Kind) {
        when (k) {
            Kind.MENU -> qualitySheet(nav)
            Kind.SONG_MENU -> trackActions(nav, songs[3])
            Kind.QUEUE -> nav.queue = true
            Kind.COMMENTS -> nav.comments = songs[0]
            Kind.DEVICES -> nav.devices = true
            Kind.SLEEP -> sleepSheet(nav)
            Kind.SP_QUEUE -> SpPanel.queue = true
            Kind.SHARE -> nav.share = songs[0]
            Kind.YTM_QUEUE -> YtmPanel.open = true
            Kind.FLOOR -> { nav.comments = songs[0]; nav.floor = CommentFloor(songs[0], floorOf, mutableStateOf(false)) }
        }
    }

    private fun isOpen(k: Kind): Boolean = when (k) {
        Kind.MENU, Kind.SONG_MENU, Kind.SLEEP -> nav.sheet != null
        Kind.QUEUE -> nav.queue
        Kind.COMMENTS -> nav.comments != null
        Kind.DEVICES -> nav.devices
        Kind.SP_QUEUE -> SpPanel.queue
        Kind.SHARE -> nav.share != null
        Kind.YTM_QUEUE -> YtmPanel.open
        Kind.FLOOR -> nav.floor != null
    }

    @Composable private fun Stage(k: Kind) {
        val st by Now.state.collectAsState()
        CompositionLocalProvider(LocalPal provides Dark, LocalNav provides nav) {
            Box(Modifier.size(412.dp, 760.dp).background(Dark.page).testTag("box")) {
                when (k) {
                    Kind.MENU, Kind.SONG_MENU, Kind.SLEEP -> ActionSheet()
                    Kind.QUEUE -> QueueSheet()
                    Kind.COMMENTS -> CommentSheet()
                    Kind.DEVICES -> DevicePanel(false)
                    Kind.SP_QUEUE -> Box(Modifier.fillMaxSize()) { SpQueuePanel(st, 40.dp, 0.dp) }
                    Kind.SHARE -> SharePanel(false)
                    Kind.YTM_QUEUE -> PlayerOverlay()
                    Kind.FLOOR -> CommentFloorSheet(false)
                }
            }
        }
    }

    private fun each(kinds: List<Kind>, run: ComposeUiTest.(Kind) -> Unit) {
        for (k in kinds) {
            nav.player = k in listOf(Kind.SLEEP, Kind.SP_QUEUE, Kind.YTM_QUEUE)
            PlayerLayout.setStyle(when (k) { Kind.SLEEP, Kind.SP_QUEUE -> 4; Kind.YTM_QUEUE -> 3; else -> 0 })
            runComposeUiTest {
                setContent { Stage(k) }
                settle(); runOnIdle { open(k) }; settle()
                assertTrue(isOpen(k), "$k 打开了")
                run(k)
                runOnIdle { nav.sheet = null; nav.queue = false; nav.floor = null; nav.comments = null; nav.devices = false; nav.share = null; SpPanel.dismiss(); YtmPanel.open = false }
            }
        }
    }

    private fun ComposeUiTest.settle() { waitForIdle(); mainClock.advanceTimeBy(900); waitForIdle() }
    private fun ComposeUiTest.closeBox(): Rect = onNodeWithContentDescription("关闭面板").fetchSemanticsNode().boundsInRoot
    /** 标题那一行上、× 左边的空处 */
    private fun ComposeUiTest.title(): Offset = closeBox().let { Offset(it.left - 40f, it.center.y) }

    /** 按住从 [from] 竖着拖 [dy]，停一下再松手：按距离算，不算甩 */
    private fun ComposeUiTest.pull(from: Offset, dy: Float) {
        onNodeWithTag("box").performTouchInput {
            down(from)
            repeat(15) { moveBy(Offset(0f, dy / 15), 30) }
            advanceEventTime(400)
            up()
        }
        settle()
    }

    @Test fun everyPanelPullsDownAndHasACloseButton() = each(Kind.entries) { k ->
        val at = closeBox()
        assertTrue(at.right > 412f - 24f, "$k 的 × 在右上角：$at")
        pull(title(), 30f)
        assertTrue(isOpen(k), "$k 拉得不够，弹回去")
        assertTrue(abs(closeBox().top - at.top) < 1f, "$k 回到原位")
        pull(title(), 420f)
        assertFalse(isOpen(k), "$k 拉下去就收起")
        runOnIdle { open(k) }; settle()
        assertTrue(abs(closeBox().top - at.top) < 1f, "$k 再打开时在原位")
        onNodeWithContentDescription("关闭面板").performClick(); settle()
        assertFalse(isOpen(k), "$k 点 × 收起")
    }

    @Test fun flickClosesFromAShortDistance() = each(listOf(Kind.MENU, Kind.QUEUE, Kind.COMMENTS)) { k ->
        val from = title()
        onNodeWithTag("box").performTouchInput { down(from); repeat(4) { moveBy(Offset(0f, 22f), 10) }; up() }
        settle()
        assertFalse(isOpen(k), "$k 往下甩一下就收起")
    }

    /** 列表滚过以后，同一次按下里拉到顶也不带走面板；松开再拉一次才收 */
    @Test fun listScrollsFirstThenPanelFollows() = each(listOf(Kind.QUEUE, Kind.YTM_QUEUE, Kind.SP_QUEUE, Kind.SONG_MENU)) { k ->
        // YT Music 的队列半开时只占下面一截，拖短一点，别按到标题上
        val short = k == Kind.YTM_QUEUE
        val at = Offset(150f, if (short) 620f else 560f); val down = if (short) 135f else 195f
        pull(Offset(150f, 720f), if (short) -80f else -160f)
        assertTrue(isOpen(k), "$k 往上滚")
        pull(at, down)
        assertTrue(isOpen(k), "$k 从中间滚回顶上，面板留着")
        if (k == Kind.SONG_MENU) assertTrue(closeBox().top > 100f, "滚列表不会把菜单展开")
        pull(at, down)
        assertFalse(isOpen(k), "$k 列表已经在最上面，再拉就收起")
    }

    /** 能展开的面板：标题往上拖展开，往下先收回原来的高度，再拖才关 */
    @Test fun expandThenStepBackDown() = each(listOf(Kind.SONG_MENU, Kind.SP_QUEUE)) { k ->
        val y = closeBox().top
        pull(title(), -80f)
        val high = closeBox().top
        assertTrue(high < y - 60f, "$k 展开了：$y → $high")
        pull(title(), 190f)
        assertTrue(isOpen(k)); assertTrue(abs(closeBox().top - y) < 1f, "$k 先收回原来的高度")
        pull(title(), 300f)
        assertFalse(isOpen(k))
    }

    /** 评论的回复面板一打开就是展开的高度；往下先收矮，再拖才关，下次打开还是展开的 */
    @Test fun floorPanelOpensExpanded() = each(listOf(Kind.FLOOR)) { k ->
        val y = closeBox().top
        assertTrue(y in 760f * (1f - SHEET_FULL)..760f * (1f - SHEET_FULL) + 40f, "一打开就接近满屏：$y")
        pull(title(), 190f)
        assertTrue(isOpen(k)); assertTrue(closeBox().top > y + 150f, "先收矮一截：$y → ${closeBox().top}")
        pull(title(), 300f)
        assertFalse(isOpen(k), "再拖就关掉")
        runOnIdle { open(k) }; settle()
        assertTrue(abs(closeBox().top - y) < 1f, "再打开还是展开的高度")
    }

    @Test fun wideMenuClosesWithTheSameButton() = runComposeUiTest {
        setContent {
            CompositionLocalProvider(LocalPal provides Dark, LocalNav provides nav) { Box(Modifier.size(1000.dp, 700.dp).testTag("box")) { ActionSheet(wide = true) } }
        }
        runOnIdle { trackActions(nav, songs[2]) }; settle()
        pull(title(), 300f)
        assertNotNull(nav.sheet, "居中的弹窗不能拉")
        onNodeWithContentDescription("关闭面板").performClick(); settle()
        assertEquals(null, nav.sheet)
    }

    @Test fun pickedItemIsTickedAtTheEnd() = runComposeUiTest {
        setContent { Stage(Kind.MENU) }
        runOnIdle { qualitySheet(nav) }; settle()
        val s = assertNotNull(nav.sheet)
        assertEquals(listOf(SourceApi.LEVEL_LABELS[Engine.quality]), s.items.filter { it.on }.map { it.label })
        assertTrue(s.items.none { it.label.startsWith("✓") || it.label.startsWith(" ") })
        onNodeWithText(trKnown(s.items.single { it.on }.label)).assertIsSelected()
        val tick = onNodeWithText("✓", useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
        assertTrue(tick.left > 360f, "勾在行尾：$tick")
        onAllNodesWithText("取消").assertCountEquals(0); onAllNodesWithText("完成").assertCountEquals(0)
        onAllNodesWithContentDescription("关闭面板").assertCountEquals(1)
    }

    @Test fun sleepTimerHasOneNameAndFollowsTheSwitch() {
        assertEquals("定时关闭", SLEEP_TITLE)
        fun inMore(): Boolean { playerMore(nav, songs[0]); return assertNotNull(nav.sheet).items.any { it.label.startsWith("定时关闭") } }
        assertTrue(inMore())
        Sleep.start(30)
        Features.set("sleep", false)
        assertFalse(inMore(), "功能关掉后「更多」里不显示")
        assertFalse(Sleep.active, "没有地方能取消了，正在跑的定时一起停")
        Features.set("sleep", true)
        assertTrue(inMore())
        for (d in listOf(I18nDict.en, I18nDict.ja)) assertTrue("定时器" !in d && "睡眠定时器" !in d && SLEEP_TITLE in d)
    }
}
