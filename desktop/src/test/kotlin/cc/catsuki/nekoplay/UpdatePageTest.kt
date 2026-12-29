package cc.catsuki.nekoplay

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.runComposeUiTest
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import org.jetbrains.skia.EncodedImageFormat
import java.io.File
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** 设置 → 软件更新：状态卡该显示哪一种、「几分钟前」，以及每种状态都画得出来（设了 SHOT_DIR 时深浅色都存图） */
class UpdatePageTest {
    @AfterTest fun tearDown() {
        Updater.preview(null, null, busy = false, beta = false, at = 0L)
        Updater.dialog = null
        UpdateDownload.preview(null)
        updAutoCheckOnOpen = true
    }

    private val asset = Updater.Asset("NEKOPLAY-windows-x64.msi", "https://github.com/acnekot/NEKOPLAY/releases/download/x/a.msi", 31_200_000, "0".repeat(64))
    private fun found(title: String = "v0.8.6") = Updater.Info(true, title, NOTES, asset.url, "https://github.com/acnekot/NEKOPLAY/releases", asset)
    private fun canary(check: UpdCheck, commit: String = "b7987441c1f65dddc6fa55b7a143f215368ad2d2") = Updater.Info(
        true, "v0.8.6-canary.20261226.1", "- 更新里加了 Canary (#320)\n- 修两条时好时坏的测试 (#317)", asset.url, "https://github.com/acnekot/NEKOPLAY/releases/tag/canary",
        asset, commit, check, changes = ChangeLog.parse(CANARY_LOG),
    )
    private val upToDate = Updater.Info(false, "v$APP_VERSION", "", null, "https://github.com/acnekot/NEKOPLAY/releases")

    @Test fun phaseFollowsCheckThenDownload() {
        assertEquals(UpdPhase.IDLE, updPhase(false, null, null, null))
        assertEquals(UpdPhase.CHECKING, updPhase(true, null, null, null))
        assertEquals(UpdPhase.CHECK_FAILED, updPhase(false, "HTTP 502", null, null))
        assertEquals(UpdPhase.LATEST, updPhase(false, null, upToDate, null))
        val f = found()
        assertEquals(UpdPhase.FOUND, updPhase(false, null, f, null))
        assertEquals(UpdPhase.DOWNLOADING, updPhase(false, null, f, UpdateDownload.State.Running(f.title, 1, 2)))
        assertEquals(UpdPhase.VERIFYING, updPhase(false, null, f, UpdateDownload.State.Verifying(f.title)))
        assertEquals(UpdPhase.READY, updPhase(false, null, f, UpdateDownload.State.Ready(f.title, File("a.msi"))))
        assertEquals(UpdPhase.DL_FAILED, updPhase(false, null, f, UpdateDownload.State.Failed(f.title, "x")))
        assertEquals(UpdPhase.FOUND, updPhase(false, null, f, UpdateDownload.State.Running("v0.8.5", 1, 2)), "别的版本的下载不算")
        assertEquals(UpdPhase.DOWNLOADING, updPhase(true, null, f, UpdateDownload.State.Running(f.title, 1, 2)), "下载中再点检查，卡片仍显示下载")
    }

    /** 界面上三个频道叫 Beta / Nightly / Canary，各语言一样；存进设置的常量名不能跟着改，不然老用户选好的频道会变 */
    @Test fun channelNames() {
        assertEquals(listOf("STABLE" to "Beta", "BETA" to "Nightly", "CANARY" to "Canary"), UpdChannel.entries.map { it.name to it.label })
        assertEquals(listOf("BETA", "NIGHTLY", "CANARY"), UpdChannel.entries.map { it.badge })
    }

    /** Beta 用大热力图、Nightly 用新旧对照、Canary 用金丝雀：有新版本按新版本算，没有就按选着的更新源 */
    @Test fun looksFollowTheChannel() {
        TestEnv.init()
        Updater.preview(null, on = UpdChannel.STABLE); assertEquals(UpdLook.ART, updLook(null))
        Updater.preview(null, on = UpdChannel.BETA); assertEquals(UpdLook.PAIR, updLook(null))
        assertEquals(UpdLook.ART, updLook(found("v0.9.0")), "选着 Nightly、升到带版本号的发布时用 Beta 那套")
        assertEquals(UpdLook.PAIR, updLook(found("v0.8.6-nightly.20261225.4")))
        assertEquals(UpdLook.BIRD, updLook(found("v0.8.6-canary.20261226.1")))
        Updater.preview(null, on = UpdChannel.CANARY); assertEquals(UpdLook.BIRD, updLook(null))
    }

    @Test fun agoText() {
        TestEnv.init()
        val keep = Plat.prefs("ui").getString("lang", I18n.AUTO) ?: I18n.AUTO
        I18n.set(I18n.ZH_CN)
        try {
            val now = 10_000_000_000L
            assertEquals("还没检查过", updAgo(0, now))
            assertEquals("刚刚", updAgo(now - 20_000, now))
            assertEquals("5 分钟前", updAgo(now - 5 * 60_000, now))
            assertEquals("3 小时前", updAgo(now - 3 * 3_600_000, now))
            assertEquals("2 天前", updAgo(now - 2 * 86_400_000, now))
        } finally { I18n.set(keep) }
    }

    @Test fun everyStateRenders() {
        TestEnv.init()
        updAutoCheckOnOpen = false
        val dir = System.getenv("SHOT_DIR")?.let { File(it).apply { mkdirs() } }
        val now = System.currentTimeMillis()
        val f = found("v0.8.6-nightly.20261223.1")
        val states: List<Pair<String, () -> Unit>> = listOf(
            "idle" to { Updater.preview(null, beta = false, at = 0L); UpdateDownload.preview(null) },
            "checking" to { Updater.preview(null, busy = true, beta = false, at = now - 3 * 3_600_000L) },
            "latest" to { Updater.preview(upToDate, beta = false, at = now - 5 * 60_000L) },
            "found" to { Updater.preview(f, beta = true, at = now - 20_000L); UpdateDownload.preview(null) },
            "downloading" to { Updater.preview(f, beta = true); UpdateDownload.preview(UpdateDownload.State.Running(f.title, 12_900_000, asset.size, "gh-proxy.com")) },
            "downloading-delta" to { UpdateDownload.preview(UpdateDownload.State.Running(f.title, 640_000, 1_120_000, "gh-proxy.com", delta = true)) },
            "ready" to { Updater.preview(f, beta = true); UpdateDownload.preview(UpdateDownload.State.Ready(f.title, File("a.msi"))) },
            "nightly-latest" to { Updater.preview(upToDate, on = UpdChannel.BETA, at = now - 5 * 60_000L); UpdateDownload.preview(null) },
            "beta-found" to { Updater.preview(found("v0.9.0"), on = UpdChannel.STABLE, at = now - 20_000L) },
            "canary-latest" to { Updater.preview(upToDate.with(mine = ChangeSet("v0.8.6-canary.20261226.2", "v0.8.6-canary.20261226.3", ChangeLog.parse(CANARY_LOG))), on = UpdChannel.CANARY, at = now - 5 * 60_000L) },
            "canary-running" to { Updater.preview(canary(UpdCheck.RUNNING), on = UpdChannel.CANARY, at = now - 20_000L); UpdateDownload.preview(null) },
            "canary-pass" to { Updater.preview(canary(UpdCheck.PASS, "78ca1e3a00000000000000000000000000000000"), on = UpdChannel.CANARY) },
            "canary-fail" to { Updater.preview(canary(UpdCheck.FAIL, "8141bb2ace7a151e4dbc9aae8780d6f3749c26d0"), on = UpdChannel.CANARY) },
            "dl-failed" to {
                Updater.preview(f, beta = true)
                UpdateDownload.preview(UpdateDownload.State.Failed(f.title, "下载失败（直连和 3 个镜像都试过了）：GitHub HTTP 502"))
            },
            "check-failed" to { Updater.preview(null, err = UpdateSource.MSG_NET, beta = false); UpdateDownload.preview(null) },
        )
        val keepLang = Plat.prefs("ui").getString("lang", I18n.AUTO) ?: I18n.AUTO
        I18n.set(I18n.ZH_CN)
        // 不存图时只画浅色、少跑几帧：全量单测里内存已经很满，这里只确认每种状态都画得出来
        val pals = if (dir != null) listOf("dark" to Dark, "light" to Light) else listOf("light" to Light)
        val ms = if (dir != null) 1_600L else 300L
        try {
            for ((tag, pal) in pals) {
                for ((name, setUp) in states) {
                    setUp()
                    shot(dir?.let { File(it, "$name-$tag.png") }, pal, ms) { UpdatePage() }
                    if (dir != null && "canary" in name) shot(File(dir, "$name-wide-$tag.png"), pal, ms, 1000) { UpdatePage() }
                }
                // 启动时弹出的更新提示
                Updater.preview(f, beta = true); UpdateDownload.preview(null); Updater.dialog = f
                shot(dir?.let { File(it, "dialog-$tag.png") }, pal, ms) { UpdateDialog(false) }
                Updater.preview(canary(UpdCheck.RUNNING), on = UpdChannel.CANARY); Updater.dialog = canary(UpdCheck.RUNNING)
                shot(dir?.let { File(it, "dialog-canary-$tag.png") }, pal, ms) { UpdateDialog(false) }
                Updater.dialog = null
            }
        } finally { I18n.set(keepLang) }
    }

    /** 更新内容先露几条，点开看全部；已是最新时显示这一版的变化 */
    @OptIn(ExperimentalTestApi::class)
    @Test fun changesFoldAndUnfold() = runComposeUiTest {
        TestEnv.init()
        updAutoCheckOnOpen = false
        val keepAnim = AnimStyle.style; AnimStyle.style = 3
        try {
            Updater.preview(found("v0.9.0"), on = UpdChannel.STABLE)
            setContent { CompositionLocalProvider(LocalPal provides Light, LocalNav provides Nav()) { Box(Modifier.size(412.dp, 1200.dp)) { UpdatePage() } } }
            onNodeWithText("→ v0.9.0").assertExists()
            onNodeWithText("- ${tr("去掉")} 1").assertExists()
            val last = "删除账号歌单时"
            onNodeWithText(last, substring = true).assertDoesNotExist()
            onNodeWithText(tr("展开全部 %d 条").replace("%d", "7")).performClick()
            onNodeWithText(last, substring = true).assertExists()
            runOnIdle { Updater.preview(upToDate, on = UpdChannel.STABLE) }
            waitForIdle()
            onNodeWithText(tr("这一版的变化")).assertExists()
        } finally { AnimStyle.style = keepAnim }
    }

    /** 小标不能盖住金丝雀：窄屏、宽屏、系统字体放大到两倍，已是最新、有新版、下载中，还有弹窗，都要留出空 */
    @OptIn(ExperimentalTestApi::class)
    @Test fun badgesStayClearOfTheBird() = runComposeUiTest {
        TestEnv.init()
        updAutoCheckOnOpen = false
        val keepWide = Screen.wide; val keepAnim = AnimStyle.style
        AnimStyle.style = 3
        val f = canary(UpdCheck.PASS)
        var w by mutableIntStateOf(320); var font by mutableFloatStateOf(1f); var dialog by mutableStateOf(false)
        val nav = Nav()
        try {
            setContent {
                CompositionLocalProvider(LocalPal provides Light, LocalNav provides nav, LocalDensity provides Density(1f, font)) {
                    Box(Modifier.size(w.dp, 760.dp)) { if (dialog) UpdateDialog(false) else UpdatePage() }
                }
            }
            val sizes = listOf(320 to 1f, 320 to 2f, 412 to 1f, 412 to 1.3f, 640 to 1f, 640 to 2f)
            for ((badge, inDialog) in listOf("UP TO DATE" to false, "NEW" to false, "DOWNLOADING" to false, "NEW" to true)) for ((cw, cf) in sizes) {
                runOnIdle {
                    Updater.preview(if (badge == "UP TO DATE") upToDate else f, on = UpdChannel.CANARY)
                    UpdateDownload.preview(if (badge == "DOWNLOADING") UpdateDownload.State.Running(f.title, 1, 2) else null)
                    Updater.dialog = f.takeIf { inDialog }
                    Screen.wide = cw == 640; w = cw; font = cf; dialog = inDialog
                }
                waitForIdle()
                val what = "${if (inDialog) "弹窗" else "更新页"} $badge，宽 $cw，字体 $cf 倍"
                // 有新版时本机这一版还有一张小的，挑大的那只；最上面一行格子是空的
                val bird = onAllNodesWithContentDescription(tr("版本指纹")).fetchSemanticsNodes().map { it.boundsInRoot }.maxBy { it.width }
                val head = bird.top + bird.height / PrintShape.CANARY.size
                for (s in listOf(badge, "CANARY")) {
                    val text = onNodeWithText(s, useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
                    assertTrue(text.width > 0f && text.right <= cw, "$what：$s 没画全 $text")
                    // 文字外面还有小标自己的内边距：上下 5、左右 9
                    assertTrue(head - text.bottom >= 5 + 8 || bird.left - text.right >= 9 + 8, "$what：$s 挨着金丝雀了，$text，$bird")
                }
            }
        } finally { Screen.wide = keepWide; AnimStyle.style = keepAnim }
    }

    /** 只画更新页本身（和设置页同样的列表边距），不带设置页其他内容 */
    @androidx.compose.runtime.Composable private fun UpdatePage() {
        val nav = LocalNav.current
        val scope = androidx.compose.runtime.rememberCoroutineScope()
        androidx.compose.foundation.lazy.LazyColumn(
            Modifier.fillMaxSize(),
            contentPadding = androidx.compose.foundation.layout.PaddingValues(start = 18.dp, end = 18.dp, top = 18.dp, bottom = 28.dp),
        ) { settingsUpdateSection(nav, scope) }
    }

    private fun shot(out: File?, pal: Pal, ms: Long, w: Int = 412, content: @androidx.compose.runtime.Composable () -> Unit) {
        val nav = Nav()
        val keepWide = Screen.wide; Screen.wide = w > 900
        val dens = 2f
        val s = ImageComposeScene((w * dens).toInt(), (892 * dens).toInt(), Density(dens)) {
            CompositionLocalProvider(LocalPal provides pal, LocalNav provides nav) {
                Box(Modifier.fillMaxSize().background(pal.page)) { content() }
            }
        }
        try {
            var t = 0L
            while (t <= ms) { s.render(t * 1_000_000); Thread.sleep(6); t += 16 }
            val img = s.render(t * 1_000_000)
            out?.writeBytes(img.encodeToData(EncodedImageFormat.PNG)!!.bytes)
        } finally { s.close(); Screen.wide = keepWide }
    }

    private companion object {
        const val NOTES = "### 新增\n- 设置里新增「软件更新」页：状态卡片、更新源切换、下载线路。\n- 私人 FM 支持电台模式。\n- 自建歌单可以编辑：改名、换封面、排序。\n" +
            "### 移除\n- 去掉「关于」页长按猫头变成频谱挂件的彩蛋，关于页的猫头只是图标。\n" +
            "### 修复\n- 歌词页收起封面时不再飞回。\n- iPad 画中画歌词闪退。\n- 删除账号歌单时，还没删完就按返回，删完会再多退一页。"
        const val CANARY_LOG = "### 新增\n- 更新源多一个「Canary」：代码一合进主线就打包发出，不等测试。\n### 移除\n- 软件更新里的「更新界面样式」选项。\n" +
            "### 变更\n- 三个更新频道改用统一的名字：Beta、Nightly、Canary。\n### 修复\n- 金丝雀的头不再被角标盖住。"
    }
}
