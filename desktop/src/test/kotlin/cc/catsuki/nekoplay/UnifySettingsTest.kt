package cc.catsuki.nekoplay

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.pointer.PointerButton
import androidx.compose.ui.input.pointer.PointerButtons
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import cc.catsuki.nekoplay.ui.settings.DevPage
import cc.catsuki.nekoplay.ui.settings.FxPage
import cc.catsuki.nekoplay.ui.settings.StatsPage
import cc.catsuki.nekoplay.ui.settings.VSlider
import org.jetbrains.skia.EncodedImageFormat
import java.io.File
import kotlin.math.abs
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** 设置行、滑条、快捷键、滚轮和失败重试的统一规则（设了 SHOT_DIR 时存图） */
class UnifySettingsTest {
    @BeforeTest fun init() { TestEnv.init(); Boot.initFast() }

    @AfterTest fun tearDown() { AppTheme.set(0) }

    private class Rig(w: Int, h: Int, val nav: Nav, dp: Float, content: @Composable () -> Unit) {
        val s = ImageComposeScene(w, h, Density(dp)) {
            NekoTheme { CompositionLocalProvider(LocalNav provides nav) { Box(Modifier.fillMaxSize().background(c.page)) { content() } } }
        }
        private var t = 0L
        fun run(ms: Long) { val end = t + ms; while (t < end) { s.render(t * 1_000_000); Thread.sleep(16); t += 16 } }
        fun mouse(type: PointerEventType, x: Float, y: Float, down: Boolean) =
            s.sendPointerEvent(type, Offset(x, y), buttons = PointerButtons(isPrimaryPressed = down), button = if (type == PointerEventType.Move) null else PointerButton.Primary)
        fun click(x: Float, y: Float) { mouse(PointerEventType.Press, x, y, true); run(40); mouse(PointerEventType.Release, x, y, false); run(60) }
        fun touch(type: PointerEventType, x: Float, y: Float) { s.sendPointerEvent(type, Offset(x, y), type = PointerType.Touch) }
        fun shot(name: String) {
            val dir = System.getenv("SHOT_DIR") ?: return
            File(dir).mkdirs()
            File(dir, "$name.png").writeBytes(s.render(t * 1_000_000).encodeToData(EncodedImageFormat.PNG)!!.bytes)
        }
    }

    private fun rig(w: Int = 400, h: Int = 300, nav: Nav = Nav(), dp: Float = 1f, content: @Composable () -> Unit, body: Rig.() -> Unit) {
        val r = Rig((w * dp).toInt(), (h * dp).toInt(), nav, dp, content)
        try { r.run(120); r.body() } finally { r.s.close() }
    }

    @Test fun wholeSwitchRowTogglesOnce() {
        var on by mutableStateOf(false)
        var n = 0
        rig(content = { SwitchRow("无缝播放", null, on) { on = it; n++ } }) {
            click(40f, 28f)
            assertEquals(true to 1, on to n, "点文字也能切换")
            click(374f, 28f)
            assertEquals(false to 2, on to n, "点开关本身只切一次")
        }
    }

    @Test fun disabledSwitchRowIgnoresTaps() {
        var n = 0
        rig(content = { SwitchRow("无缝播放", null, false, enabled = false) { n++ } }) { click(40f, 28f); click(374f, 28f); assertEquals(0, n) }
    }

    @Test fun actRowRunsOnlyFromItsButton() {
        var n = 0
        rig(content = { ActRow("清空请求记录", null, null, "清空") { n++ } }) {
            click(40f, 28f); assertEquals(0, n, "整行不能点，免得误清")
            click(375f, 28f); assertEquals(1, n)
        }
    }

    @Test fun equalizerNeedsHoldOnTouchButNotWithMouse() {
        var v by mutableStateOf(0f)
        rig(content = { Box(Modifier.padding(20.dp).size(32.dp, 200.dp)) { VSlider(v, -12f..12f, Modifier.size(32.dp, 200.dp), {}) { v = it } } }) {
            // 手指一碰就划：是在滚页面，不改
            touch(PointerEventType.Press, 36f, 60f); run(32); touch(PointerEventType.Move, 36f, 160f); run(32); touch(PointerEventType.Release, 36f, 160f); run(32)
            assertEquals(0f, v)
            // 按住 0.3 秒再拖
            touch(PointerEventType.Press, 36f, 120f); run(420); touch(PointerEventType.Move, 36f, 20f); run(32); touch(PointerEventType.Release, 36f, 20f); run(32)
            assertTrue(v > 11.5f, "按住后拖到顶：$v")
            click(36f, 219f)
            assertTrue(v < -11.5f, "鼠标按下立刻生效：$v")
        }
    }

    @Test fun ctrlFSearchesThePageFirstAndKeepsIt() {
        val keep = Keys.nav
        val n = Nav()
        Keys.nav = n
        try {
            n.push(Page.Stats); Keys.handleCtrl(Key.F, true)
            assertEquals(listOf(Page.Stats, Page.Search), n.stack.toList(), "没有页内搜索的页直接去全站，来时的页还在")
            Keys.handleCtrl(Key.F, true)
            assertEquals(2, n.stack.size, "已经在搜索页不再叠一层")
            n.back()
            val album = Page.Album("1", "a", null)
            n.push(album); Keys.handleCtrl(Key.F, true)
            assertTrue(n.pageFilterOn && n.stack.last() == album, "专辑页里先开页内搜索")
            Keys.handleCtrl(Key.F, true)
            assertEquals(Page.Search, n.stack.last(), "再按一次去全站")
            n.back()
            assertEquals(album, n.stack.last(), "返回能回到专辑页")
        } finally { Keys.nav = keep }
    }

    @Test fun mouseSideButtonGoesBackWithoutClicking() {
        var back = 0; var clicks = 0
        rig(content = { Box(Modifier.fillMaxSize().mouseBack(onBack = { back++ })) { Box(Modifier.fillMaxSize().press { clicks++ }) } }) {
            s.sendPointerEvent(PointerEventType.Press, Offset(50f, 50f), buttons = PointerButtons(isBackPressed = true), button = PointerButton.Back); run(32)
            s.sendPointerEvent(PointerEventType.Release, Offset(50f, 50f), buttons = PointerButtons(), button = PointerButton.Back); run(32)
            assertEquals(1 to 0, back to clicks)
            click(50f, 50f)
            assertEquals(1 to 1, back to clicks, "左键照常点")
        }
    }

    @Test fun wheelChangesVolume() {
        val keep = Vol.v
        try {
            Vol.set(.5f)
            rig(content = { VolumeBar() }) {
                fun roll(d: Float) { s.sendPointerEvent(PointerEventType.Scroll, Offset(40f, 12f), scrollDelta = Offset(0f, d)); run(16) }
                mouse(PointerEventType.Move, 40f, 12f, false); run(16)
                roll(-1f); assertTrue(abs(Vol.v - .55f) < 1e-3f, "往上滚一格加 5%：${Vol.v}")
                roll(1f); roll(1f); assertTrue(abs(Vol.v - .45f) < 1e-3f, "往下滚减小：${Vol.v}")
            }
        } finally { Vol.set(keep) }
    }

    @Test fun failedPageOffersRetry() {
        var n = 0
        rig(content = { LoadFail("连不上", Modifier.padding(20.dp)) { n++ } }) {
            click(40f, 62f)
            assertEquals(1, n)
        }
        var tail = 0
        rig(content = { ListTail("连不上", busy = false, empty = true, more = false, Modifier.padding(20.dp)) { tail++ } }) { click(40f, 62f); assertEquals(1, tail) }
    }

    @Test fun pagesRender() {
        val dev = Debug.dev
        val keepLang = Plat.prefs("ui").getString("lang", I18n.AUTO) ?: I18n.AUTO
        I18n.set(I18n.ZH_CN)
        try {
            Debug.saveDev(true)
            rig(412, 760, dp = 2f, content = { SettingsPage("play") }) { run(200); shot("set-play") }
            rig(412, 760, dp = 2f, content = { SettingsPage("about") }) { run(200); shot("set-about") }
            rig(412, 760, dp = 2f, content = { DevPage() }) { run(200); shot("set-dev") }
            rig(412, 760, dp = 2f, content = { FxPage() }) { run(200); shot("fx") }
            rig(412, 500, dp = 2f, content = { StatsPage() }) { run(200); shot("stats-empty") }
            rig(412, 420, dp = 2f, content = { PlaylistsPage(Page.Playlists("none", "", "相关歌单")) }) { run(300); shot("fail-retry") }
            AppTheme.set(2)
            rig(412, 420, dp = 2f, content = { NewAlbumsPage() }) { run(300); shot("chips-spotify") }
        } finally { Debug.saveDev(dev); I18n.set(keepLang) }
    }
}
