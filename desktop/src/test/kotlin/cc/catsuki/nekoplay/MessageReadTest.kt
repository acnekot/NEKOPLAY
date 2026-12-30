package cc.catsuki.nekoplay

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asSkiaBitmap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.runBlocking
import org.jetbrains.skia.EncodedImageFormat
import org.jetbrains.skia.Image
import org.json.JSONArray
import java.io.File
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** 私信的已读和会话列表里的文件夹（官方号消息）。设了 SHOT_DIR 时存图 */
@OptIn(ExperimentalTestApi::class)
class MessageReadTest {
    private lateinit var src: JsSource
    private var lang = I18n.AUTO
    private var wide = false

    /** read 记着平台上看过哪些；calls 是每次告诉平台的 [uid, time] */
    private val source = """
        // @id _dmr_src
        // @name 测试音乐
        // @type source
        // @version 1.0.0
        // @api 4
        // @permissions storage
        const H = 3600000, now = Date.now(), P = (uid, name) => ({ uid, name, avatar: null });
        const get = (k) => nk.store.get(k) || [];
        const row = (uid, name, text, ago, unread) => ({ user: P(uid, name), text, time: now - ago, unread: get('read').includes(uid) ? 0 : unread });
        const inside = () => [row('101', '音乐人小助手', '十二月的作品数据出来了', H, 3), row('102', '活动小助手', '年终活动开始报名', 9 * H, 3), row('103', '会员小助手', '会员日提醒', 70 * H, 0)];
        nk.register({
          async account() { return { uid: '1', name: '我' }; },
          async messageThreads(offset) {
            if (offset === 5) return { items: [], more: true, next: 8 };
            if (offset === 8) return { items: [row('4', '阿澈', '周末见', 90 * H, 0)], more: false, next: 9 };
            const l = inside();
            return { items: [{ user: P('8', '官方号消息'), text: l[0].text, time: l[0].time, unread: 99, folder: 'F', items: l }, row('2', '小林', '在听什么', 2 * H, 2), row('3', '南岸', '好听', 30 * H, 0)], more: true, next: 5 };
          },
          async messageFolder(id) { return { items: id === 'F' ? inside() : [], more: false }; },
          async messages(uid) { return { items: [{ id: 'b' + uid, mine: true, time: now - H, text: '收到' }, { id: 'a' + uid, mine: false, time: now - 2 * H, text: '说给 ' + uid }], more: false }; },
          async markRead(uid, time) {
            nk.store.set('calls', get('calls').concat([[uid, time]]));
            if (nk.store.get('bad')) throw new Error('网络断了');
            nk.store.set('read', get('read').concat(uid)); return true;
          },
        });
    """.trimIndent()

    @BeforeTest fun init() {
        TestEnv.init(); wide = Screen.wide
        lang = Plat.prefs("ui").getString("lang", I18n.AUTO) ?: I18n.AUTO; I18n.set(I18n.ZH_CN)
        runBlocking { src = Plugins.importAll(source); PluginStore.refresh().join() }
        for (k in listOf("read", "calls", "bad")) PluginExtV4.writeStore(src.id, k, null)
        Messages.reset(); PageMemo.clear(); Labs.set(Messages.LAB, true)
    }

    @AfterTest fun reset() {
        Labs.set(Messages.LAB, false); Messages.reset(); Screen.wide = wide; I18n.set(lang)
        Plugins.delete(src.id)
        runBlocking { PluginStore.drop(src.id).join() }
    }

    private fun calls(): List<Pair<String, Long>> = src.storeRaw("calls")?.takeIf { it != "null" }?.let { JSONArray(it) }?.let { a ->
        (0 until a.length()).map { a.getJSONArray(it) }.map { it.getString(0) to it.getLong(1) }
    } ?: emptyList()

    private fun ComposeUiTest.show(nav: Nav, w: Int = 412, h: Int = 760, dark: Boolean = false) {
        Screen.wide = w > 900
        val pal = if (dark) Dark else Light
        setContent {
            CompositionLocalProvider(LocalPal provides pal, LocalNav provides nav) {
                Box(Modifier.size(w.dp, h.dp).testTag("page").background(pal.page)) {
                    when (val p = nav.stack.last()) { is Page.Inbox -> InboxPage(p); is Page.Chat -> ChatPage(p); else -> Box(Modifier.fillMaxSize()) }
                }
            }
        }
        waitForIdle()
    }
    private fun ComposeUiTest.shot(name: String) {
        val dir = System.getenv("SHOT_DIR") ?: return
        waitForIdle()
        Image.makeFromBitmap(onNodeWithTag("page").captureToImage().asSkiaBitmap()).use { img ->
            img.encodeToData(EncodedImageFormat.PNG)!!.use { File(dir).mkdirs(); File(dir, "$name.png").writeBytes(it.bytes) }
        }
    }
    private fun ComposeUiTest.sees(t: String) = waitUntil(timeoutMillis = 8_000) { onAllNodesWithText(t).fetchSemanticsNodes().isNotEmpty() }

    @Test fun folderIsCountedOnce() = runBlocking {
        val p = Messages.threads(src.id)
        assertEquals(listOf("F", "", ""), p.items.map { it.folder }); assertEquals(5, p.next)
        assertEquals(3, p.items[0].inside.size)
        assertEquals(6, Messages.left(p.items[0]), "文件夹的条数是里面加起来的，不用插件给的那个")
        assertEquals(8, Messages.unread[src.id])
        assertEquals(listOf("小林", "南岸"), Messages.contacts(src.id).map { it.name }, "文件夹不是一个人，不能选它发私信")
    }

    @Test fun openingAFolderAndReadingOne() = runComposeUiTest {
        val nav = Nav().apply { push(Page.Inbox(src.id)) }
        show(nav)
        sees("阿澈"); shot("dmr-inbox")
        onAllNodesWithText("音乐人小助手").assertCountEquals(0)
        onNodeWithText("官方号消息").performClick()
        sees("活动小助手"); shot("dmr-folder")
        assertTrue(calls().isEmpty(), "只打开文件夹不算看过里面的")
        onNodeWithText("音乐人小助手").performClick()
        sees("说给 101")
        waitUntil(timeoutMillis = 8_000) { calls().isNotEmpty() }
        assertEquals(listOf("101"), calls().map { it.first }, "只告诉平台打开的这一个")
        nav.pop(); waitForIdle(); sees("会员小助手"); shot("dmr-folder-read")
        nav.pop(); waitForIdle(); sees("小林")
        waitUntil(timeoutMillis = 8_000) { Messages.unread[src.id] == 5 }
        // 换一次会话（重启应用）：平台已经清掉了，不会又标出来
        Messages.reset(); PageMemo.clear()
        assertEquals(3, runBlocking { Messages.left(Messages.threads(src.id).items[0]) })
    }

    @Test fun coveredChatIsNotRead() = runComposeUiTest {
        val nav = Nav().apply { player = true; push(Page.Chat(DmPeer("@_dmr_src:2", "小林", null), 1, 2)) }
        show(nav)
        sees("说给 2"); waitForIdle()
        assertTrue(calls().isEmpty(), "播放页盖着的时候不算看过")
    }

    @Test fun tellingFailsQuietlyAndStops() {
        PluginExtV4.writeStore(src.id, "bad", true)
        fun tell(t: Long, n: Int) {
            Messages.tellRead("@_dmr_src:2", t)
            val end = System.currentTimeMillis() + 5_000
            while (calls().size < n && System.currentTimeMillis() < end) Thread.sleep(20)
            Thread.sleep(150); assertEquals(n, calls().size)
        }
        tell(5, 1); tell(5, 2); tell(6, 3); tell(7, 3)
        PluginExtV4.writeStore(src.id, "bad", null); Messages.reset()
        tell(7, 4); tell(7, 4); tell(6, 4); tell(8, 5)
        assertNull(Messages.unread[src.id])
    }

    @Test fun wideAndDark() = runComposeUiTest {
        show(Nav().apply { push(Page.Inbox(src.id)) }, 1000, 620, dark = true)
        sees("阿澈"); shot("dmr-inbox-wide")
    }
}
