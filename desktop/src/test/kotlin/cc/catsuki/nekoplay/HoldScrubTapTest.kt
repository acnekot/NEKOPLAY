package cc.catsuki.nekoplay

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.runBlocking
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** 装了长按快进快退插件时，切歌按钮的点击不漏给外层（#377）：迷你播放条整条能点开播放页 */
class HoldScrubTapTest {
    private lateinit var plugin: JsSource
    private lateinit var saved: PlayState

    @BeforeTest fun setUp() {
        TestEnv.init()
        saved = Engine.state.value
        plugin = runBlocking { Plugins.importAll(
            """
            // @id _test_scrub
            // @name Test Scrub
            // @type feature
            // @feature scrub
            // @version 1.0.0
            // @api 3
            nk.registerFeature({ manifest() { return { type: 'feature', feature: 'scrub' }; }, config() { return { holdMs: 240 }; } });
            """.trimIndent(),
        ) }
        assertTrue(Plugins.hasScrubPlugin)
    }

    @AfterTest fun tearDown() { ScrubController.stop(); Plugins.delete(plugin.id); Engine.state.value = saved }

    private fun ImageComposeScene.tap(at: Offset, holdMs: Long = 0) {
        render(0)
        sendPointerEvent(PointerEventType.Press, at); render(16_000_000)
        if (holdMs > 0) { Thread.sleep(holdMs); render(500_000_000) }
        sendPointerEvent(PointerEventType.Release, at); render(600_000_000)
    }

    /** 外层能点，里面放一个切歌按钮；返回（外层, 按钮）各收到几次 */
    private fun nested(at: Offset, holdMs: Long = 0): Pair<Int, Int> {
        var outer = 0; var inner = 0
        val s = ImageComposeScene(200, 100, Density(1f)) {
            CompositionLocalProvider(LocalPal provides Light) {
                Box(Modifier.fillMaxSize().press { outer++ }) { Box(Modifier.size(50.dp).holdScrub(1) { inner++ }) }
            }
        }
        try { s.tap(at, holdMs) } finally { s.close() }
        return outer to inner
    }

    @Test fun tapStaysInsideTheButton() {
        assertEquals(0 to 1, nested(Offset(25f, 25f)), "点按钮只切歌")
        assertEquals(1 to 0, nested(Offset(150f, 50f)), "点别处照常进播放页")
    }

    @Test fun holdStaysInsideTheButton() = assertEquals(0 to 0, nested(Offset(25f, 25f), holdMs = 500), "长按快进后松手，不切歌也不进播放页")

    @Test fun miniBarSkipsWithoutOpeningPlayer() {
        Engine.state.value = PlayState(listOf(Track("mini377", "风停在海边", "南岸乐队", "海", 200_000, null)), 0)
        // 迷你条右边三个按钮，从右往左：下一首、播放、上一首
        for ((name, x, opens) in listOf(Triple("下一首", 390 - 26f, false), Triple("上一首", 390 - 110f, false), Triple("歌名", 100f, true))) {
            val nav = Nav()
            val s = ImageComposeScene(390, 60, Density(1f)) { CompositionLocalProvider(LocalPal provides Light, LocalNav provides nav) { Box(Modifier.fillMaxSize(), Alignment.BottomCenter) { MiniBar() } } }
            try { s.tap(Offset(x, 34f)) } finally { s.close() }
            if (opens) assertTrue(nav.player, "点$name 应当打开播放页") else assertFalse(nav.player, "点$name 不该打开播放页")
        }
    }
}
