package cc.catsuki.nekoplay

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.PointerButton
import androidx.compose.ui.input.pointer.PointerButtons
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.jetbrains.skia.EncodedImageFormat
import java.io.File
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** 长按、右键和菜单在哪里都一样：右键等于长按、菜单开头固定、歌单和专辑都有菜单、「更多」里显示已关注 */
class MenuUnifyTest {
    private val keepState = Engine.state.value
    private val keepPls = Store.playlists.value
    private val t = Track("mu1", "风停在海边", "南岸乐队", "海", 222_000, null, artists = listOf("a1" to "南岸乐队"), albumId = "77")
    private val local = Track("mu2", "录音棚小样", "我", "", 60_000, null, src = "file:///tmp/none.mp3")

    @AfterTest fun tearDown() {
        TestEnv.init()
        Engine.state.value = keepState; Store.playlists.value = keepPls
        Plugins.delete("_menu"); PluginStore.drop("_menu"); Screen.wide = false; AppTheme.set(0)
    }

    private fun onMain(run: suspend () -> Unit) = runBlocking(Dispatchers.Main) { run() }

    private class Mouse(val scene: ImageComposeScene) {
        private var time = 0L
        fun frame(n: Int = 1) = repeat(n) { scene.render(time * 1_000_000).close(); time += 16 }
        fun move(at: Offset) { scene.sendPointerEvent(PointerEventType.Move, at, timeMillis = time); frame(20) }
        fun click(at: Offset, right: Boolean = false) {
            val b = if (right) PointerButton.Secondary else PointerButton.Primary
            scene.sendPointerEvent(PointerEventType.Press, at, timeMillis = time, buttons = PointerButtons(isPrimaryPressed = !right, isSecondaryPressed = right), button = b); frame(2)
            scene.sendPointerEvent(PointerEventType.Release, at, timeMillis = time, buttons = PointerButtons(), button = b); frame(4)
        }
        fun save(f: File) = f.writeBytes(scene.render(time * 1_000_000).encodeToData(EncodedImageFormat.PNG)!!.bytes)
    }

    private fun scene(nav: Nav, w: Int = 600, h: Int = 300, content: @Composable () -> Unit, run: Mouse.() -> Unit) {
        val s = ImageComposeScene(w, h, Density(1f)) {
            CompositionLocalProvider(LocalPal provides Dark, LocalNav provides nav) { Box(Modifier.fillMaxSize().background(Dark.page)) { content() } }
        }
        try { Mouse(s).apply { frame(3); run() } } finally { s.close() }
    }

    @Test fun everyTrackMenuStartsTheSameWay() = onMain {
        TestEnv.init()
        val nav = Nav()
        fun labels() = assertNotNull(nav.sheet).items.map { it.label }
        val head = listOf("下一首播放", "加入播放队列", "添加到歌单…", "加入「我喜欢」", "下载…", "歌手：南岸乐队", "专辑：海")
        trackActions(nav, t)
        assertEquals(head, labels().take(7))
        trackActions(nav, t, fromPl = "lpl:x", onPinTop = {}, onManage = {})
        assertEquals(head + listOf("置顶", "排序与多选"), labels().take(9), "歌单里多出来的两项排在固定的后面")
        trackActions(nav, local)
        assertEquals(head.take(3), labels().take(3), "本地歌没有歌手页和专辑页，前三项一样")
        playerMore(nav, t)
        assertEquals(head - setOf("添加到歌单…", "加入「我喜欢」", "下载…"), labels().take(4))
        assertEquals("添加到歌单", nav.sheet!!.head!!.actions.first().label, "「更多」里它是大按钮，叫法一样")
    }

    @Test fun rightClickIsLongPress() = onMain {
        TestEnv.init()
        var taps = 0; var outer = 0; var inner = 0; var plain = 0
        scene(Nav(), content = {
            Column(Modifier.press(onLong = { outer++ }) { taps++ }) {
                Box(Modifier.size(100.dp).press(onLong = { inner++ }) { taps++ })
                Box(Modifier.size(100.dp).press { plain++ })
            }
        }) {
            click(Offset(50f, 50f), right = true)
            assertEquals(1, inner); assertEquals(0, outer, "里面的接住了，外面不再弹一次")
            click(Offset(50f, 150f), right = true)
            assertEquals(1, outer, "里面没有菜单时用外面那一行的")
            assertEquals(0, taps + plain, "右键不算点击")
            click(Offset(50f, 150f))
            assertEquals(1, plain)
        }
    }

    @Test fun hoveringARowShowsMore() = onMain {
        TestEnv.init()
        val nav = Nav(); var taps = 0
        scene(nav, content = {
            Column(Modifier.padding(horizontal = 20.dp)) {
                TrackRow(t, false, onLong = { trackActions(nav, t) }) { taps++ }
                ListRow({ Cover(null, 56.dp, "歌单") }, "歌单", "12 首", onLong = { nav.toast = "menu" }) { taps++ }
            }
        }) {
            move(Offset(300f, 32f))
            click(Offset(565f, 32f))
            assertEquals(t.title, nav.sheet?.title, "点行尾的「…」出菜单")
            move(Offset(300f, 100f))
            click(Offset(572f, 100f))
            assertEquals("menu", nav.toast)
            assertEquals(0, taps, "没有顺带播放或打开")
            click(Offset(200f, 100f))
            assertEquals(1, taps)
        }
    }

    private val script = """
        // @id _menu
        // @name 测试音源
        // @version 1.0.0
        let out = false;
        nk.register({
          setOut(v) { out = v; },
          async account() { return out ? null : { uid: '9', name: 'me' }; },
          async myPlaylists() { return [
            { id: 'L', name: '我喜欢', count: 3, liked: true, mine: true }, { id: 'M', name: '自己建的', count: 3, mine: true }, { id: 'F', name: '收藏的', count: 3 },
          ]; },
          async artist(id) { return { id, name: '歌手' + id, followed: id === 'yes' }; },
          async followArtist(id, on) {},
          async subscribePlaylist(id, on) {},
          async deletePlaylist(id) {},
          async updatePlaylist(id) {},
          async playlist(id) { return [1, 2, 3].map(i => ({ id: id + i, title: '歌' + i, artist: '甲', duration: 1000 })); },
        });
    """.trimIndent()

    /** 导入后后台会自己刷新账号和歌单。让脚本给出测试要的状态，刷新什么时候落地结果都一样，不和它抢着写 */
    private suspend fun source(): JsSource = Plugins.importAll(script).also { Plugins.awaitRefresh(); PluginStore.refresh().join() }
    private suspend fun logOut(s: JsSource) { s.call("setOut", true); PluginStore.refresh().join() }

    @Test fun playlistMenuFollowsThePlaylistNotThePage() = onMain {
        TestEnv.init()
        val s = source(); val pid = s.id
        val nav = Nav()
        fun menu(id: String): List<String> { playlistActions(nav, Playlist("@$pid:$id", id, 3, null, mine = false)); return nav.sheet!!.items.map { it.label } }
        assertEquals(listOf("播放", "加入播放队列"), menu("L"), "「我喜欢」不能删也不能取消收藏")
        assertEquals(listOf("播放", "加入播放队列", "编辑歌单", "删除歌单"), menu("M"), "从哪里长按自己的歌单都能编辑")
        assertEquals(listOf("播放", "加入播放队列", "取消收藏"), menu("F"))
        assertEquals(listOf("播放", "加入播放队列", "收藏"), menu("X"), "没收藏过的能直接收藏")
        logOut(s)
        assertEquals(listOf("播放", "加入播放队列"), menu("X"), "没登录时没有收藏")

        // 整张加入队列：接在后面，顺序不变，正在放的不动
        Engine.state.value = PlayState(listOf(t), 0)
        menu("X"); nav.sheet!!.items[1].run()
        withTimeout(10_000) { while (Engine.state.value.queue.size < 4) delay(20) }
        assertEquals(listOf("风停在海边", "歌1", "歌2", "歌3"), Engine.state.value.queue.map { it.title })
        assertEquals(0, Engine.state.value.index)
    }

    @Test fun moreShowsWhetherTheArtistIsFollowed() = onMain {
        TestEnv.init()
        val s = source(); val pid = s.id
        val song = Track("@$pid:s", "歌", "甲", "", 1000, null, artists = listOf("@$pid:yes" to "甲", "@$pid:no" to "乙"))
        val nav = Nav()
        playerMore(nav, song)
        val (yes, no) = nav.sheet!!.items.mapNotNull { it.chip }
        withTimeout(10_000) { while (!yes.on()) delay(20) }
        assertEquals("已关注", yes.onLabel); assertFalse(no.on())
        no.run(); assertTrue(no.on(), "点了马上变成已关注")
        logOut(s)
        playerMore(nav, song)
        assertNull(nav.sheet!!.items.firstNotNullOfOrNull { it.chip }, "没登录时没有关注按钮")
    }

    /** 出图：行尾「…」和悬停底色、按钮悬停、歌单菜单、歌曲菜单、「更多」 */
    @Test fun shots() {
        val out = File(System.getenv("SHOT_DIR") ?: return).apply { mkdirs() }
        onMain {
            TestEnv.init()
            I18n.set(I18n.ZH_CN)
            val pid = source().id
            val songs = listOf("风停在海边" to "南岸乐队", "雨后的街角" to "林间", "夜航船" to "白鹭").mapIndexed { i, (a, b) ->
                Track("@$pid:s$i", a, b, "海", 200_000L + i * 7000, null, artists = listOf("@$pid:${if (i == 1) "yes" else "no"}" to b), albumId = "@$pid:7")
            }
            val pl = Playlist("@$pid:X", "周末随便听", 36, null, mine = false)
            Engine.state.value = PlayState(songs, 0)
            val nav = Nav()
            val list = @Composable {
                Column(Modifier.padding(horizontal = 24.dp, vertical = 12.dp)) {
                    songs.forEachIndexed { i, s -> TrackRow(s, i == 0, onLong = { trackActions(nav, s) }) {} }
                    ListRow({ Cover(null, 56.dp, pl.name) }, pl.name, "36 首", onLong = { playlistActions(nav, pl) }) {}
                    ActionRow { PrimaryBar("播放", NIcons.play) {} }
                }
            }
            scene(nav, 640, 360, list) {
                move(Offset(300f, 110f)); save(File(out, "row-hover.png"))
                move(Offset(300f, 240f)); save(File(out, "list-hover.png"))
                move(Offset(80f, 310f)); save(File(out, "button-hover.png"))
            }
            Screen.wide = true
            suspend fun menu(name: String, open: () -> Unit) {
                open(); delay(400)
                scene(nav, 640, 720, { ActionSheet(wide = true) }) { frame(40); save(File(out, "$name.png")) }
                nav.sheet = null
            }
            menu("menu-song") { trackActions(nav, songs[1]) }
            menu("menu-more") { playerMore(nav, songs[1]) }
            menu("menu-playlist") { playlistActions(nav, pl) }
        }
    }
}
