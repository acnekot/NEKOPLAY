package cc.catsuki.nekoplay

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.InternalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.Density
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** 主窗口快捷键：按键按真实次序走一遍（窗口 → 输入框 → 窗口兜底） */
@OptIn(InternalComposeUiApi::class, ExperimentalComposeUiApi::class)
class WindowKeysTest {
    private val keepState = Engine.state.value
    private val keepNav = Keys.nav
    private val nav = Nav()
    private var quits = 0

    @BeforeTest fun setUp() {
        TestEnv.init()
        Keys.nav = nav
        Screen.wide = false; PlayerLayout.setStyle(0); YtmPanel.open = false; SpPanel.dismiss()
        Engine.state.value = PlayState(queue = listOf(Track("k1", "Lament Rain", "Ashrount", "A", 165_000, null)), index = 0)
    }

    @AfterTest fun tearDown() {
        Keys.nav = keepNav; Engine.state.value = keepState
        Screen.wide = false; PlayerLayout.setStyle(0); YtmPanel.open = false; SpPanel.dismiss()
    }

    private fun key(k: Key, ctrl: Boolean = false, meta: Boolean = false) = KeyEvent(k, KeyEventType.KeyDown, isCtrlPressed = ctrl, isMetaPressed = meta)

    /** 没有输入框时按一下 */
    private fun press(k: Key, ctrl: Boolean = false, meta: Boolean = false, mac: Boolean = false): Boolean {
        val e = key(k, ctrl, meta)
        return WindowKeys.preview(e, mac, quit = { quits++ }) || WindowKeys.bubble(e)
    }

    @Test fun ctrlQTogglesTheQueueAndNeverQuits() {
        assertTrue(press(Key.Q, ctrl = true)); assertTrue(nav.queue, "窄窗口：打开队列面板")
        assertTrue(press(Key.Q, ctrl = true)); assertFalse(nav.queue, "再按一次关掉")

        Screen.wide = true
        press(Key.Q, ctrl = true); assertEquals(2, nav.side, "宽窗口：右侧队列栏")
        press(Key.Q, ctrl = true); assertEquals(0, nav.side)
        nav.side = 1; press(Key.Q, ctrl = true); assertEquals(2, nav.side, "从歌词栏切到队列栏")
        // 评论盖着队列栏时，先让评论让开，而不是把看不见的队列关掉
        nav.comments = Engine.state.value.current
        press(Key.Q, ctrl = true); assertTrue(nav.comments == null && nav.side == 2)
        assertEquals(0, quits)
    }

    /** Spotify、YT Music 样式的播放页各有自己的队列面板；歌词页盖在上面时先让开 */
    @Test fun ctrlQOpensThePlayersOwnQueue() {
        nav.player = true
        PlayerLayout.setStyle(4); nav.lyrics = true
        press(Key.Q, ctrl = true); assertTrue(SpPanel.queue && !nav.lyrics && !nav.queue)
        press(Key.Q, ctrl = true); assertFalse(SpPanel.queue)
        PlayerLayout.setStyle(3); nav.lyrics = true
        press(Key.Q, ctrl = true); assertTrue(YtmPanel.level == 1 && !nav.lyrics && !nav.queue)
        press(Key.Q, ctrl = true); assertEquals(0, YtmPanel.level)
        // 分享面板盖着的时候：只让它让开，下面开着的队列和歌词留着
        YtmPanel.open = true; nav.share = Engine.state.value.current
        press(Key.Q, ctrl = true); assertTrue(nav.share == null && YtmPanel.open)
        YtmPanel.open = false; nav.lyrics = true; nav.share = Engine.state.value.current
        press(Key.D, ctrl = true); assertTrue(nav.share == null && nav.lyrics)
        assertTrue(nav.player)
    }

    /** 宽屏播放页：封面沉浸、YT Music、Spotify 的评论和队列在同一块里，按 Ctrl+Q 评论让开；经典和唱片各有各的位置 */
    @Test fun ctrlQInTheWidePlayer() {
        Screen.wide = true; nav.player = true
        val song = Engine.state.value.current
        for (style in PlayerLayout.STYLES.indices) {
            val name = PlayerLayout.STYLES[style]
            PlayerLayout.setStyle(style); nav.side = 0; nav.comments = song
            press(Key.Q, ctrl = true); assertEquals(2, nav.side, name)
            assertEquals(style in listOf(0, 2), nav.comments != null, "$name：评论在不在")
            press(Key.Q, ctrl = true); assertEquals(0, nav.side, name)
            nav.comments = song; nav.side = 2
            if (style !in listOf(0, 2)) { press(Key.Q, ctrl = true); assertTrue(nav.side == 2 && nav.comments == null, "$name：队列本来就开着、只是被评论盖住，露出来就好") }
        }
        // 分享面板盖住整页，先让开
        nav.side = 2; nav.share = song
        press(Key.Q, ctrl = true); assertTrue(nav.share == null && nav.side == 2)
        assertTrue(nav.player && !nav.queue && !SpPanel.queue)
    }

    /** Spotify 样式的宽屏播放页平时放的是卡片，Ctrl+D 开关展开的那一整块歌词 */
    @Test fun ctrlDExpandsLyricsInTheWideSpotifyPlayer() {
        Screen.wide = true; nav.player = true; PlayerLayout.setStyle(4)
        press(Key.D, ctrl = true); assertEquals(WideView.LYRICS, nav.wideView())
        press(Key.D, ctrl = true); assertEquals(WideView.MAIN, nav.wideView())
        // 队列、评论、分享面板盖在上面时先让开
        nav.side = 2; press(Key.D, ctrl = true); assertEquals(WideView.LYRICS, nav.wideView()); assertEquals(0, nav.side)
        nav.comments = Engine.state.value.current; press(Key.D, ctrl = true); assertEquals(WideView.LYRICS, nav.wideView())
        nav.share = Engine.state.value.current; press(Key.D, ctrl = true); assertTrue(nav.share == null && nav.wideView() == WideView.LYRICS)
        assertTrue(nav.player)
        // 不在播放页时开关的是主界面右边的歌词栏
        nav.player = false; nav.lyrics = false
        press(Key.D, ctrl = true); assertTrue(nav.side == 1 && !nav.lyrics && !nav.player)
    }

    @Test fun onlyMacCommandQQuits() {
        press(Key.Q, meta = true, mac = true); assertEquals(1, quits)
        press(Key.Q, ctrl = true, mac = true); assertEquals(1, quits, "Mac 上的 Ctrl+Q 也是队列"); assertTrue(nav.queue)
    }

    @Test fun ctrlDShowsLyricsInEitherLayout() {
        assertTrue(press(Key.D, ctrl = true)); assertTrue(nav.player && nav.lyrics, "窄窗口：打开播放页的歌词")
        press(Key.D, ctrl = true); assertTrue(nav.player && !nav.lyrics, "再按一次回封面")
        press(Key.D, ctrl = true); assertTrue(nav.lyrics)
        assertEquals(0, nav.side, "不留下拉宽窗口才冒出来的歌词栏")
        nav.player = false; nav.lyrics = false
        Screen.wide = true
        press(Key.D, ctrl = true); assertEquals(1, nav.side); assertFalse(nav.player)
        press(Key.D, ctrl = true); assertEquals(0, nav.side)
        // 没有歌：什么都不打开，也不留状态
        Engine.state.value = PlayState()
        press(Key.D, ctrl = true); assertEquals(0, nav.side)
        Screen.wide = false
        press(Key.D, ctrl = true); assertFalse(nav.player || nav.lyrics)
    }

    @Test fun typingKeepsCtrlArrowsForTheCaret() {
        var text by mutableStateOf(TextFieldValue("lament rain", TextRange(11)))
        val focus = FocusRequester()
        val scene = ImageComposeScene(400, 200, Density(1f)) {
            Column {
                BasicTextField(text, { text = it }, Modifier.focusRequester(focus))
                LaunchedEffect(Unit) { focus.requestFocus() }
            }
        }
        val vol = Vol.v
        try {
            var frame = 0L
            fun draw(n: Int = 3) = repeat(n) { scene.render(frame++ * 16_000_000L) }
            fun type(k: Key): Boolean {
                val e = key(k, ctrl = true)
                return (WindowKeys.preview(e, false, quit = { quits++ }) || scene.sendKeyEvent(e) || WindowKeys.bubble(e)).also { draw() }
            }
            draw(10)
            val before = Engine.state.value
            assertTrue(type(Key.DirectionLeft)); assertEquals(7, text.selection.start, "光标按词往左跳")
            assertTrue(type(Key.DirectionRight)); assertEquals(11, text.selection.start)
            type(Key.DirectionUp); type(Key.DirectionDown)
            assertEquals(before, Engine.state.value, "不切歌"); assertEquals(vol, Vol.v, "不调音量")
            // 别的组合键打字时照样管用
            assertTrue(type(Key.D)); assertTrue(nav.lyrics)
        } finally { scene.close(); Vol.set(vol) }
    }

    /** 焦点不在输入框里：Ctrl + 方向键照旧切歌、调音量 */
    @Test fun ctrlArrowsStillControlPlayback() {
        val vol = Vol.v
        try {
            Vol.set(.5f)
            assertTrue(press(Key.DirectionUp, ctrl = true)); assertEquals(.55f, Vol.v, .001f)
            assertTrue(press(Key.DirectionDown, ctrl = true)); assertEquals(.5f, Vol.v, .001f)
            Engine.state.value = PlayState()
            assertTrue(press(Key.DirectionRight, ctrl = true)); assertTrue(press(Key.DirectionLeft, ctrl = true))
        } finally { Vol.set(vol) }
    }
}
