package cc.catsuki.nekoplay

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.DesktopComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.runDesktopComposeUiTest
import androidx.compose.ui.unit.dp
import org.json.JSONObject
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** 设置 → 外观 → 留白：只动电脑宽屏，切了马上生效，存得下来，也跟着配置导出 */
class RoomTest {
    private var keep = 0
    private var wide = false
    private var roomy = false
    private var play = PlayState()

    @BeforeTest fun setUp() {
        TestEnv.init(); Store.init()
        keep = UiPref.room; wide = Screen.wide; roomy = Screen.roomy; play = Engine.state.value
    }

    @AfterTest fun tearDown() {
        UiPref.room = keep; UiPref.save()
        Screen.wide = wide; Screen.roomy = roomy; Engine.state.value = play
    }

    @Test fun onlyDesktopWideChanges() {
        for (lv in Room.NAMES.indices) for (big in listOf(true, false)) assertEquals(Room.TIGHT, Room.of(lv, desktop = false, roomy = big), "手机、平板第 $lv 档")
        assertEquals(Room.TIGHT, Room.of(0, desktop = true, roomy = true), "默认档和以前一样")
        assertEquals(Room.TIGHT, Room.of(0, desktop = true, roomy = false))
        val pages = Room.NAMES.indices.map { Room.of(it, desktop = true, roomy = true) }
        pages.zipWithNext { a, b -> assertTrue(b.page > a.page && b.track > a.track && b.list > a.list && b.sec > a.sec && b.bar > a.bar) }
    }

    @Test fun smallWindowKeepsRowHeights() {
        for (lv in 1..Room.NAMES.lastIndex) {
            val big = Room.of(lv, desktop = true, roomy = true); val small = Room.of(lv, desktop = true, roomy = false)
            assertTrue(small.page > Room.TIGHT.page && small.page < big.page)
            assertEquals(listOf(Room.TIGHT.track, Room.TIGHT.list, Room.TIGHT.side, Room.TIGHT.bar), listOf(small.track, small.list, small.side, small.bar))
        }
    }

    @Test fun contentPagesCenterAndSettingsStay() {
        val base = Room.of(2, desktop = true, roomy = true)
        val list = Page.Detail("pl", "1", "歌单")
        assertEquals(base.page + 34.dp, Room.forPage(list, base, 1048.dp).page, "1280 宽的窗口：和主页一样限宽居中")
        assertEquals(base.page, Room.forPage(list, base, 728.dp).page, "放不下最大宽度时只留档位的边距")
        for (pg in listOf(Page.Settings, Page.SetSub("look"), Page.Fm, Page.CoverFlow)) assertEquals(Room.TIGHT, Room.forPage(pg, base, 1048.dp), "$pg 有自己的排版")
        assertEquals(Room.TIGHT, Room.forPage(list, Room.TIGHT, 1600.dp), "紧凑档的歌单页照旧铺满")
    }

    @Test fun savedAndExported() {
        UiPref.room = 3; UiPref.save()
        UiPref.room = 0; UiPref.load()
        assertEquals(3, UiPref.room)
        val ui = ConfigSnapshot.build(setOf("settings")).snapshot.getJSONObject("data").getJSONObject("settings").getJSONObject("ui")
        assertTrue("room" in ui.keySet(), "配置快照里要有留白档位")
        assertTrue("room" in Backup.prefsJson("ui").let { JSONObject(it.toString()) }.keySet(), "备份里也要有")
        Plat.prefs("ui").edit().putInt("room", 9).apply()
        UiPref.load()
        assertEquals(Room.NAMES.lastIndex, UiPref.room, "别处导入的越界值收回到最后一档")
    }

    /** 整个宽屏布局跑起来，在歌单页上来回切档 */
    @OptIn(ExperimentalTestApi::class)
    @Test fun switchingMovesTheListAtOnce() {
        val before = LocalLib.dump()
        try {
            val l = LocalLib.create("雨天专属"); LocalLib.add(l.id, (1..8).map { Track("room$it", "测试歌 $it", "歌手", "专辑", 180_000, null) })
            Engine.state.value = PlayState(listOf(Track("roomcur", "正在放的", "歌手", "专辑", 180_000, null)), 0)
            Screen.wide = true; Screen.roomy = true; UiPref.room = 0
            val nav = Nav().apply { push(Page.Detail("lpl", l.id, l.name)) }
            runDesktopComposeUiTest(1280, 740) {
                setContent { CompositionLocalProvider(LocalPal provides Dark, LocalNav provides nav) { WideLayout() } }
                val tight = row()
                assertEquals(64f, tight.second)
                runOnIdle { UiPref.room = 2 }
                val mid = row()
                assertEquals(72f, mid.second)
                assertEquals(53.5f, mid.first - tight.first, 1f, "左边距从 18 变成 40，再加居中的 31.5（侧栏旁有 5 宽的拖动条）")
                runOnIdle { UiPref.room = 0 }
                assertEquals(tight, row(), "切回紧凑和原来一样")
            }
        } finally { LocalLib.restore(before) }
    }

    /** 第一首歌名的左边位置，和两行之间的距离 */
    @OptIn(ExperimentalTestApi::class)
    private fun DesktopComposeUiTest.row(): Pair<Float, Float> {
        waitForIdle()
        val a = onNodeWithText("测试歌 1").getUnclippedBoundsInRoot(); val b = onNodeWithText("测试歌 2").getUnclippedBoundsInRoot()
        return a.left.value to b.top.value - a.top.value
    }
}
