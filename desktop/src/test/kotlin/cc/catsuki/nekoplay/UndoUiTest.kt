package cc.catsuki.nekoplay

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.runComposeUiTest
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import org.jetbrains.skia.EncodedImageFormat
import java.io.File
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

/** 撤销条能点、编辑到一半离开会问；设了 SHOT_DIR 时存几张图 */
@OptIn(ExperimentalTestApi::class)
class UndoUiTest {
    private val nav = Nav()
    private var lang = ""
    private var backup = "{}"

    @BeforeTest fun setUp() {
        TestEnv.init(); Store.init(); Undo.undo()
        backup = LocalLib.dump()
        lang = Plat.prefs("ui").getString("lang", I18n.AUTO) ?: I18n.AUTO
        I18n.set(I18n.ZH_CN)
    }

    @AfterTest fun tearDown() { Undo.undo(); LocalLib.restore(backup); I18n.set(lang) }

    private fun list(): LocalLib.LocalList {
        val names = listOf("夜航船" to "白鹭", "雨后的街角" to "林间", "风停在海边" to "南岸乐队", "晚风信箱" to "陈小树", "海盐汽水" to "七月", "长夏" to "白鹭")
        val l = LocalLib.create("周末晚上")
        LocalLib.add(l.id, names.mapIndexed { i, (n, a) -> Track("uu$i", n, a, "专辑", (186 + i * 17) * 1000L, null) })
        return LocalLib.get(l.id)!!
    }

    @Composable private fun Stage(body: @Composable () -> Unit) {
        CompositionLocalProvider(LocalPal provides Dark, LocalNav provides nav) {
            Box(Modifier.fillMaxSize().background(Dark.page)) {
                body()
                ActionSheet()
                UndoBar(Modifier.align(Alignment.BottomCenter).padding(bottom = 90.dp, start = 18.dp, end = 18.dp))
            }
        }
    }

    private fun ComposeUiTest.stage(body: @Composable () -> Unit) = setContent { Stage(body) }

    @Test fun undoBarPutsTheSongBack() = runComposeUiTest {
        val l = list()
        stage { DetailPage(Page.Detail("lpl", l.id, l.name)) }
        waitForIdle()
        runOnIdle { removeFromPlaylist(nav, l.id, listOf(l.tracks[1])) }
        waitUntil(timeoutMillis = 3_000) { Undo.pending.value != null }
        waitForIdle()
        assertEquals(5, LocalLib.get(l.id)!!.tracks.size)
        onNodeWithText("撤销").performClick()
        waitForIdle()
        assertEquals(l.tracks, LocalLib.get(l.id)!!.tracks)
        assertNull(Undo.pending.value)
    }

    @Test fun leavingAnEditedPlaylistAsksFirst() = runComposeUiTest {
        val l = list()
        var closed = 0
        stage { PlaylistEditView(Page.Detail("lpl", l.id, l.name), onManage = {}) { closed++ } }
        waitForIdle()
        fun rename(to: String) { onAllNodes(hasSetTextAction()).onFirst().performTextReplacement(to); waitForIdle() }

        rename("改了名")
        runOnIdle { nav.back() }
        waitForIdle()
        assertEquals(0, closed, "有改动时先问")
        assertEquals("要保存改动吗？", assertNotNull(nav.sheet).title)
        onNodeWithContentDescription("关闭面板").performClick(); waitForIdle()
        assertEquals(0, closed); onNodeWithText("改了名").assertExists("关掉就接着改")

        runOnIdle { nav.back() }; waitForIdle()
        onNodeWithText("不保存").performClick(); waitForIdle()
        assertEquals(1, closed); assertEquals("周末晚上", LocalLib.get(l.id)!!.name)

        rename("周末晚上"); runOnIdle { nav.back() }; waitForIdle()
        assertEquals(2, closed, "改回原样就不用问"); assertNull(nav.sheet)
    }

    @Test fun shots() {
        val dir = System.getenv("SHOT_DIR")?.let { File(it).apply { mkdirs() } }
        val l = list()
        val page = Page.Detail("lpl", l.id, l.name)
        fun shot(name: String, before: () -> Unit, body: @Composable () -> Unit) {
            val s = ImageComposeScene(824, 1784, Density(2f)) { Stage(body) }
            try {
                fun pump(from: Long, to: Long) { var t = from; while (t <= to) { s.render(t * 1_000_000); Thread.sleep(8); t += 16 } }
                pump(0, 800); before(); pump(816, 2_000)
                val img = s.render(2_016_000_000)
                dir?.let { File(it, "undo-$name.png").writeBytes(img.encodeToData(EncodedImageFormat.PNG)!!.bytes) }
            } finally { s.close(); nav.sheet = null; nav.queue = false; Undo.undo() }
        }
        shot("remove", { removeFromPlaylist(nav, l.id, listOf(l.tracks[1])) }) { DetailPage(page) }
        shot("leave", { askSave(nav, {}, {}) }) { PlaylistEditView(page, onManage = {}) {} }
        val saved = Engine.state.value
        try {
            Engine.state.value = PlayState(l.tracks, 1)
            nav.queue = true
            shot("queue", { clearUpcoming(nav) }) { QueueSheet() }
        } finally { Engine.state.value = saved }
        shot("confirm", { confirmDanger(nav, "删除下载的文件？", "删除", "夜航船") {} }) { DetailPage(page) }
    }
}
