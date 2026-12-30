package cc.catsuki.nekoplay

import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** 设置 → 首页与曲库 → 底栏：没改过和以前一样，放几个有上下限，怎么改都进得了设置 */
class NavItemsTest {
    @BeforeTest fun setUp() { TestEnv.init(); reset() }
    @AfterTest fun reset() {
        Plat.prefs("ui").edit().remove("nav_items").apply()
        NavItems.load(); AppTheme.set(0); UiPref.showTopBar = true; Screen.wide = false
    }

    private fun ids() = NavItems.shown.map { it.id }

    @Test fun tabBarKeepsItsLimits() {
        assertEquals(listOf("home", "library"), ids(), "没改过时和原来一样")
        assertEquals(NavItems.Refuse.HOME, NavItems.toggle("home"))
        assertEquals(NavItems.Refuse.MIN, NavItems.toggle("library"))
        assertNull(NavItems.toggle("search")); assertNull(NavItems.toggle("recent")); assertNull(NavItems.toggle("stats"))
        assertEquals(NavItems.Refuse.MAX, NavItems.toggle("local"), "最多 5 个")
        assertEquals(5, ids().size)
        val from = NavItems.listed.indexOfFirst { it.first == "stats" }
        NavItems.move(from, 0)
        assertEquals("stats", ids().first())
        NavItems.load()
        assertEquals("stats", ids().first(), "重启后顺序还在")
        val undo = NavItems.reset()
        assertEquals(listOf("home", "library"), ids()); undo(); assertEquals("stats", ids().first())
    }

    @Test fun settingsIsAlwaysReachable() {
        NavItems.toggle("search"); NavItems.toggle("library")
        assertEquals(listOf("home", "search"), ids(), "有顶栏时头像能进设置")
        UiPref.showTopBar = false
        assertEquals(listOf("home", "search", "settings"), ids(), "顶栏关着、曲库也没放，留一个设置")
        listOf("recent", "stats", "local").forEach { NavItems.toggle(it) }
        assertEquals(5, ids().size); assertTrue("settings" in ids() && "home" in ids())
        Plat.prefs("ui").edit().putString("nav_items", "乱七八糟,search:1,search:1").apply(); NavItems.load()
        assertTrue("home" in ids() && "settings" in ids(), "存坏了也进得了主页和设置")
    }

    @Test fun tabsSlideInBarOrder() {
        NavItems.toggle("search")
        NavItems.move(NavItems.listed.indexOfFirst { it.first == "library" }, 0)
        assertEquals(0, NavItems.tabPos(1)); assertEquals(1, NavItems.tabPos(0))
        NavItems.reset(); AppTheme.set(2)
        assertEquals(listOf("home", "search", "library"), ids(), "Spotify 主题默认带搜索")
        assertEquals(listOf(0, 1, 2), listOf(0, 2, 1).map { NavItems.tabPos(it) })
    }

    /** 装着的插件没了、换了外观主题：用不了的不显示，也不列出来；已经放进去的还列着，能关掉 */
    @Test fun unavailableEntriesAreHidden() {
        assertFalse(NavItems.listed.any { it.first == "explore" }, "探索只有 YT Music 主题有")
        AppTheme.set(3)
        assertEquals(listOf("home", "explore", "library"), ids(), "YT Music 主题默认带探索")
        NavItems.toggle("search"); AppTheme.set(0)
        assertEquals(listOf("home", "library", "search"), ids(), "换回来以后探索不显示")
        assertTrue(NavItems.listed.any { it.first == "explore" && it.second }, "还能在列表里关掉")
        assertNull(NavItems.toggle("explore")); assertFalse(NavItems.listed.any { it.first == "explore" })
    }

    @Test fun entriesOpenTheirPages() {
        val nav = Nav()
        for (e in NavItems.ALL.filter { it.ok() }) {
            NavItems.open(nav, e)
            val t = e.tab()
            if (t != null) { assertEquals(t, nav.tab, e.id); assertTrue(nav.stack.isEmpty(), e.id) } else assertEquals(listOf(e.page()), nav.stack.toList(), e.id)
        }
    }

    @Test fun everyIconParses() {
        for (e in NavItems.ALL) assertTrue(androidx.compose.ui.graphics.vector.PathParser().parsePathString(e.icon.substringAfter('|')).toNodes().size > 1, e.id)
    }
}
