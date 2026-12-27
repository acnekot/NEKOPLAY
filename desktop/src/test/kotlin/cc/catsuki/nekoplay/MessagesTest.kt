package cc.catsuki.nekoplay

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asSkiaBitmap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import org.jetbrains.skia.EncodedImageFormat
import org.jetbrains.skia.Image
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** 尝鲜功能：私信、插件请用户挑人发私信（messages.compose）、私信里的卡片交给插件打开（opens）。设了 SHOT_DIR 时存图 */
@OptIn(ExperimentalTestApi::class)
class MessagesTest {
    private lateinit var src: JsSource
    private lateinit var feat: JsSource
    private var lang = I18n.AUTO
    private var wide = false

    private val source = """
        // @id _dm_src
        // @name 测试音乐
        // @type source
        // @version 1.0.0
        // @api 4
        // @permissions storage
        const H = 3600000, now = Date.now(), P = (uid, name) => ({ uid, name, avatar: null });
        const song = { id: '7', title: '夜航船', artist: '白鹭', album: '专辑', duration: 200000 };
        const invite = { plugin: '_dm_feat', action: 'join', name: '一起听', title: '一起听邀请', button: '进房', value: 'https://example.com/?room=R1' };
        const chat = [
          { id: 'm6', mine: false, time: now - 60000, text: '来和我一起听歌，点开就能进房：https://example.com/?room=R1', open: invite },
          { id: 'm5', mine: true, time: now - 120000, text: '好听，下班路上循环了一路' },
          { id: 'm4', mine: false, time: now - 180000, text: '这首你肯定喜欢', song },
          { id: 'm3', mine: false, time: now - 3 * H, text: '', playlist: { id: '9', name: '雨天开车听', count: 42 } },
          { id: 'm2', mine: true, time: now - 3 * H - 60000, text: '最近在听什么' },
          { id: 'm1', mine: false, time: now - 26 * H, text: '在吗' },
        ];
        const sent = () => nk.store.get('sent') || [];
        nk.register({
          async account() { return { uid: '1', name: '我' }; },
          async messageThreads(offset) {
            if (nk.store.get('fail')) throw new Error('网络断了');
            if (offset) return { items: [{ user: P('5', '第二页的人'), text: '早', time: now - 90 * H, unread: 0 }], more: false };
            return { items: [
              { user: P('2', '小林'), text: '[一起听邀请]', time: now - 60000, unread: 2 },
              { user: P('3', '南岸'), text: '[单曲] 风停在海边 听听这个', time: now - 5 * H, unread: 1 },
              { user: P('4', '阿澈'), text: '周末见', time: now - 50 * H, unread: 0 },
            ], more: true };
          },
          async messages(uid, before) {
            const mine = sent().filter((x) => x.uid === uid).map((x, i) => ({ id: 's' + i, mine: true, time: x.time, text: x.text }));
            if (before) return { items: [{ id: 'm0', mine: false, time: now - 80 * H, text: '最早的一条' }], more: false };
            return { items: [...(uid === '2' ? chat : []), ...mine], more: uid === '2' };
          },
          async sendMessage(uid, text) {
            nk.store.set('tries', (nk.store.get('tries') || 0) + 1);
            while (nk.store.get('hold')) await new Promise((r) => setTimeout(r, 30));
            if (nk.store.get('refuse') && text !== '第二条') throw new Error(nk.store.get('refuse'));
            nk.store.set('sent', sent().concat({ uid, text, time: Date.now() }));
            return true;
          },
          async sendCard(uid, card) {
            nk.store.set('tries', (nk.store.get('tries') || 0) + 1);
            if (nk.store.get('refuse')) throw new Error(nk.store.get('refuse'));
            nk.store.set('cards', (nk.store.get('cards') || []).concat([[uid, card.type, card.roomId]]));
            return true;
          },
          async messageContacts() { return [P('2', '小林'), P('1', '我')]; },
          async userFollows(uid, offset) { return { items: offset ? [P('8', '山茶')] : [P('3', '南岸'), P('2', '小林'), P('6', '白鹭现场')], more: !offset }; },
        });
    """.trimIndent()

    private val feature = """
        // @id _dm_feat
        // @name 一起听
        // @type feature
        // @version 1.0.0
        // @api 4
        // @permissions storage
        nk.registerFeature({
          settings: [{ section: 'labs', key: 'on', type: 'switch', title: '一起听', default: false }],
          opens: [{ id: 'join', visibleWhen: '${'$'}store.on' }],
          async onAction(a, p) {
            if (a === 'join') { nk.store.set('joined', p.value); return { toast: '已经进房' }; }
            if (a === 'invite') return nk.messages.compose({ source: '_dm_src', title: '私信邀请', text: '来和我一起听歌，点开就能进房：https://example.com/?room=R1' });
            if (a === 'card') return nk.messages.compose({ source: '_dm_src', title: '私信邀请', text: '来和我一起听歌，点开就能进房：https://example.com/?room=R1',
              card: { type: 'together', roomId: 'R1' }, cardTitle: '加入一起听', cardText: '我的耳机分你一半，和我一起听歌吧~' });
            if (a === 'bad') return nk.messages.compose({ source: p.value, text: 'x' });
            return {};
          },
        });
    """.trimIndent()

    @BeforeTest fun init() {
        TestEnv.init(); wide = Screen.wide
        lang = Plat.prefs("ui").getString("lang", I18n.AUTO) ?: I18n.AUTO; I18n.set(I18n.ZH_CN)
        runBlocking { src = Plugins.importAll(source); feat = Plugins.importAll(feature); PluginStore.refresh().join() }
        for (k in listOf("sent", "cards", "tries", "refuse", "fail", "hold")) PluginExtV4.writeStore(src.id, k, null)
        Messages.reset(); PageMemo.clear(); Labs.set(Messages.LAB, true)
    }

    @AfterTest fun reset() {
        Labs.set(Messages.LAB, false); Messages.reset(); Screen.wide = wide; I18n.set(lang); Debug.on = false; Debug.reqs.value = emptyList()
        HostAsk.dropAll(feat.id); Plugins.delete(feat.id); Plugins.delete(src.id)
        runBlocking { PluginStore.drop(src.id).join() }
    }

    private fun stored(k: String): String = src.storeRaw(k) ?: "null"
    private fun tries() = stored("tries").toIntOrNull() ?: 0
    private fun sentTo(): List<Pair<String, String>> = stored("sent").takeIf { it != "null" }?.let { JSONArray(it) }?.let { a ->
        (0 until a.length()).map { a.getJSONObject(it) }.map { it.getString("uid") to it.getString("text") }
    } ?: emptyList()

    @Test fun parsesThreadsAndMessages() = runBlocking {
        val t = Messages.threads(src.id)
        assertEquals(listOf("小林", "南岸", "阿澈"), t.items.map { it.peer.name })
        assertEquals("@_dm_src:2", t.items[0].peer.uid)
        assertTrue(t.more)
        assertEquals(3, Messages.unread[src.id])
        Messages.markSeen(t.items[0].peer.uid, t.items[0].time, 2)
        assertEquals(1, Messages.unread[src.id])
        assertEquals(0, Messages.left(t.items[0]), "看过了就不再标，平台那边晚点才清也一样")
        assertEquals(2, Messages.left(t.items[0].copy(time = t.items[0].time + 1)), "又来了新的要接着标")

        val m = Messages.history("@_dm_src:2").items
        assertEquals(listOf("m6", "m5", "m4", "m3", "m2", "m1"), m.map { it.id })
        assertEquals("@_dm_src:7", (m[2].card as DmCard.Song).track.id)
        assertEquals("雨天开车听", (m[3].card as DmCard.Pl).pl.name)
        assertEquals("https://example.com/?room=R1", (m[0].card as DmCard.Open).value)
        assertEquals(m.map { it.id } + "m0", mergeChat(m, Messages.history("@_dm_src:2", 5).items + m.take(2)).map { it.id })
    }

    @Test fun needsTheSwitchAndALogin() {
        assertEquals(listOf(src.id), Messages.sources().map { it.id })
        assertTrue(Messages.sources(emptyMap()).isEmpty())
        assertTrue(Messages.canWrite("@_dm_src:2"))
        Labs.set(Messages.LAB, false)
        assertTrue(Messages.sources().isEmpty())
        assertFalse(Messages.canWrite("@_dm_src:2"))
    }

    @Test fun failedSendIsNeverRepeated() = runBlocking<Unit> {
        assertFailsWith<SourceError> { Messages.send("@_dm_src:2", "  ") }
        assertEquals(0, tries())
        PluginExtV4.writeStore(src.id, "refuse", "对方的设置不接收你的私信")
        assertTrue("不接收" in assertFailsWith<SourceError> { Messages.send("@_dm_src:2", "在吗") }.message.orEmpty())
        assertEquals(1, tries())
        PluginExtV4.writeStore(src.id, "refuse", "网络错误：连接断了")
        assertTrue("可能已经发出去了" in assertFailsWith<SourceError> { Messages.send("@_dm_src:2", "在吗") }.message.orEmpty())
        assertEquals(2, tries())
    }

    @Test fun debugLogKeepsNoContent() = runBlocking {
        Debug.on = true; Debug.reqs.value = emptyList()
        Messages.threads(src.id); Messages.history("@_dm_src:2"); Messages.contacts(src.id); Messages.send("@_dm_src:3", "只给你看的话")
        val all = Debug.reqs.value
        assertTrue(all.any { "messages" in it.path } && all.any { "sendMessage" in it.path })
        for (s in listOf("小林", "在吗", "夜航船", "只给你看的话", "room=R1")) assertTrue(all.none { s in it.body || s in it.path }, "调试记录里不该有 $s")
    }

    private fun JsSource.act(a: String, v: String? = null) = CoroutineScope(Dispatchers.Default).async { call("onAction", a, JSONObject().put("value", v ?: JSONObject.NULL)) as? JSONObject }

    @Test fun composeWaitsForTheUser() = runBlocking {
        // 私信开关没开：用户看不到对话，弹窗等到有结果才关，原因写在弹窗里
        Labs.set(Messages.LAB, false)
        fun ask(): HostAsk.Req { while (true) { HostAsk.queue.firstOrNull { it.pid == feat.id }?.let { return it }; Thread.sleep(20) } }
        val a = feat.act("invite"); val r = ask()
        assertEquals("people" to src.id, r.fields.single().let { it.kind to it.hint })
        assertTrue("room=R1" in r.text, "要发的字用户看得到")
        HostAsk.submit(r, JSONObject().put("to", "")); assertEquals("先选一个人", r.error)
        HostAsk.cancel(r)
        assertEquals("cancelled", a.await()!!.optString("reason")); assertEquals(0, tries(), "没点发送就什么也不发")

        val b = feat.act("invite"); val r2 = ask()
        PluginExtV4.writeStore(src.id, "refuse", "对方的设置不接收你的私信")
        HostAsk.submit(r2, JSONObject().put("to", "@_dm_src:2").put("toName", "小林")); assertTrue("不接收" in r2.error.orEmpty()); assertEquals(1, tries())
        PluginExtV4.writeStore(src.id, "refuse", null)
        HostAsk.submit(r2, JSONObject().put("to", "@_dm_src:2").put("toName", "小林"))
        val out = b.await()!!
        assertEquals(true to "小林", out.optBoolean("ok") to out.optString("name"))
        assertEquals(listOf("2" to "来和我一起听歌，点开就能进房：https://example.com/?room=R1"), sentTo())
        assertFalse(out.toString().contains("@_dm_src"), "插件拿不到对方的用户号")
        assertEquals("not_found", feat.act("bad", "no_such").await()!!.optString("reason"))
        assertEquals("not_found", feat.act("bad", feat.id).await()!!.optString("reason"), "只能用音源插件发")
    }

    @Test fun opensOnlyWhatIsDeclaredAndOn() = runBlocking {
        val card = DmCard.Open("_dm_feat", "join", "一起听", "一起听邀请", "进房", "x1")
        assertEquals(PluginOpens.State.SWITCH, PluginOpens.state(card)); assertEquals("labs", PluginOpens.switchSection(card))
        assertEquals(null, PluginOpens.run(card)); assertEquals(null, feat.storeRaw("joined"))
        PluginExtV4.writeStore(feat.id, "on", true)
        assertEquals(PluginOpens.State.READY, PluginOpens.state(card))
        assertEquals("已经进房", PluginOpens.run(card)?.optString("toast")); assertTrue("x1" in feat.storeRaw("joined").orEmpty())
        assertEquals(PluginOpens.State.OFF, PluginOpens.state(card.copy(action = "invite")), "没声明过的动作不给调")
        assertEquals(PluginOpens.State.MISSING, PluginOpens.state(card.copy(plugin = "_nope")))
    }

    // ---------- 界面 ----------
    private fun ComposeUiTest.show(nav: Nav, w: Int = 412, h: Int = 760, dark: Boolean = false, body: @Composable () -> Unit) {
        Screen.wide = w > 900
        val pal = if (dark) Dark else Light
        setContent {
            CompositionLocalProvider(LocalPal provides pal, LocalNav provides nav) { Box(Modifier.size(w.dp, h.dp).testTag("page").background(pal.page)) { body() } }
        }
        waitForIdle()
    }
    @Composable private fun Top(nav: Nav) = when (val p = nav.stack.last()) {
        is Page.Inbox -> InboxPage(p)
        is Page.Chat -> ChatPage(p)
        is Page.SetSub -> SettingsPage(p.sec)
        else -> Box(Modifier.fillMaxSize())
    }
    private fun ComposeUiTest.shot(name: String) {
        val dir = System.getenv("SHOT_DIR") ?: return
        Image.makeFromBitmap(onNodeWithTag("page").captureToImage().asSkiaBitmap()).use { img ->
            img.encodeToData(EncodedImageFormat.PNG)!!.use { File(dir).mkdirs(); File(dir, "$name.png").writeBytes(it.bytes) }
        }
    }
    private fun ComposeUiTest.sees(t: String, sub: Boolean = false) = waitUntil(timeoutMillis = 8_000) { onAllNodesWithText(t, sub).fetchSemanticsNodes().isNotEmpty() }

    @Test fun readsAndSends() = runComposeUiTest {
        PluginExtV4.writeStore(feat.id, "on", true)
        val nav = Nav().apply { push(Page.Inbox(src.id)) }
        show(nav) { Top(nav) }
        sees("第二页的人"); shot("dm-inbox")
        onNodeWithText("小林").performClick()
        sees("最早的一条"); sees("进房"); shot("dm-chat")
        onAllNodesWithText("example.com", true).assertCountEquals(0)
        onAllNodesWithText("来和我一起听歌，点开就能进房").assertCountEquals(1)
        onNodeWithText("进房").performClick()
        waitUntil(timeoutMillis = 5_000) { "room=R1" in feat.storeRaw("joined").orEmpty() }
        waitUntil(timeoutMillis = 5_000) { nav.toast == "已经进房" }
        onNode(hasSetTextAction()).performTextInput("我来啦")
        waitForIdle(); shot("dm-chat-typing")
        assertEquals(0, tries(), "打字不发")
        onNodeWithContentDescription("发送").performClick()
        waitUntil(timeoutMillis = 5_000) { sentTo() == listOf("2" to "我来啦") }
        sees("我来啦"); waitForIdle()
        onAllNodesWithText("我来啦").assertCountEquals(1)
        nav.pop(); waitForIdle(); sees("南岸")
        assertEquals(1, Messages.unread[src.id])
    }

    /** 音源没有 sendMessage（QQ 音乐）：能看，没有输入框，也没有「发私信」 */
    @Test fun readOnlySourceHasNoInput() = runComposeUiTest {
        val ro = runBlocking { Plugins.importAll(source.replace("_dm_src", "_dm_ro").replace("async sendMessage(", "async other(")).also { PluginStore.refresh().join() } }
        try {
            assertTrue(Messages.sources().any { it.id == ro.id }); assertFalse(Messages.canWrite("@_dm_ro:2")); assertTrue(Messages.canReply("@_dm_src:2"))
            val nav = Nav().apply { push(Page.Chat(DmPeer("@_dm_ro:2", "小林", null))) }
            show(nav, dark = true) { Top(nav) }
            sees("好听，下班路上循环了一路"); sees("只能看，回复到官方 App"); shot("dm-chat-readonly")
            onAllNodes(hasSetTextAction()).assertCountEquals(0)
        } finally { Plugins.delete(ro.id); runBlocking { PluginStore.drop(ro.id).join() } }
    }

    @Test fun missingStepsAreExplained() = runComposeUiTest {
        val nav = Nav().apply { push(Page.Chat(DmPeer("@_dm_src:2", "小林", null))) }
        show(nav) { Top(nav) }
        sees("要先在设置里打开：一起听"); shot("dm-chat-switch-off")
        onNodeWithText("去打开").performClick(); waitForIdle()
        assertEquals(Page.SetSub("labs"), nav.stack.last())
        shot("dm-labs")
    }

    @Test fun failureCanBeRetried() = runComposeUiTest {
        PluginExtV4.writeStore(src.id, "fail", true)
        val nav = Nav().apply { push(Page.Inbox(src.id)) }
        show(nav) { Top(nav) }
        sees("重试"); PluginExtV4.writeStore(src.id, "fail", null)
        onNodeWithText("重试").performClick(); sees("小林")
    }

    @Test fun pickAFriendAndSend() = runComposeUiTest {
        val nav = Nav()
        show(nav, dark = true) { HostAskDialog() }
        val out = feat.act("invite")
        sees("山茶"); onAllNodesWithText("我").assertCountEquals(0)
        onAllNodesWithText("小林").assertCountEquals(1)
        shot("dm-invite-pick")
        onNodeWithText("发送").performClick(); waitForIdle()
        assertEquals(null, HostAsk.queue.single().error); assertEquals(0, tries(), "没选人时发送点不了")
        onNode(hasSetTextAction()).performTextInput("白"); waitForIdle()
        onAllNodesWithText("小林").assertCountEquals(0)
        onNodeWithText("白鹭现场").performClick(); waitForIdle(); shot("dm-invite-picked")
        assertEquals(0, tries(), "选了人还没发")
        onNodeWithText("发送").performClick()
        waitUntil(timeoutMillis = 5_000) { HostAsk.queue.isEmpty() }
        waitUntil(timeoutMillis = 5_000) { sentTo().map { it.first } == listOf("6") }
        assertEquals("白鹭现场", runBlocking { out.await() }!!.optString("name"))
    }

    @Test fun inviteAsACard() = runComposeUiTest {
        val nav = Nav()
        show(nav) { HostAskDialog() }
        val out = feat.act("card")
        sees("山茶"); sees("发卡片：我的耳机分你一半，和我一起听歌吧~")
        onNodeWithText("南岸").performClick(); waitForIdle(); shot("dm-invite-card")
        PluginExtV4.writeStore(src.id, "refuse", "对方的设置不接收你的私信")
        onNodeWithText("发送").performClick()
        val no = runBlocking { out.await() }!!
        assertEquals("failed", no.optString("reason")); assertTrue("不接收" in no.optString("message")); assertTrue(HostAsk.queue.isEmpty(), "点了发送弹窗就收起")
        assertEquals(1, tries()); assertTrue(sentTo().isEmpty(), "卡片没发出去，不会自己换成文字")
        PluginExtV4.writeStore(src.id, "refuse", null)
        val left = Outbox.boxes.getValue("@_dm_src:3").items.single()
        assertEquals("我的耳机分你一半，和我一起听歌吧~" to "加入一起听", left.msg.text to (left.msg.card as DmCard.Open).title)
        Outbox.retry(left)
        waitUntil(timeoutMillis = 5_000) { stored("cards") == """[["3","together","R1"]]""" }; assertTrue(sentTo().isEmpty()); assertEquals(2, tries())
        val again = feat.act("card")
        sees("山茶"); onNodeWithText("发文字：", true).performClick(); onNodeWithText("小林").performClick(); onNodeWithText("发送").performClick()
        assertEquals("text", runBlocking { again.await() }!!.optString("as")); assertEquals(1, sentTo().size)
    }

    @Test fun wideScreen() = runComposeUiTest {
        PluginExtV4.writeStore(feat.id, "on", true)
        val nav = Nav().apply { push(Page.Chat(DmPeer("@_dm_src:2", "小林", null))) }
        show(nav, 1000, 700, dark = true) { Top(nav) }
        sees("进房"); shot("dm-chat-wide")
    }

    @Test fun libraryRow() = runComposeUiTest {
        val nav = Nav()
        show(nav, h = 120) { InboxRow() }
        sees("私信"); sees("3"); shot("dm-library-row")
        onNodeWithText("私信").performClick()
        assertEquals(Page.Inbox(src.id), nav.stack.last())
    }

    // ---------- 先显示，再发 ----------
    private fun ComposeUiTest.write(t: String) { onNode(hasSetTextAction()).performTextInput(t); waitForIdle(); onNodeWithContentDescription("发送").performClick(); waitForIdle() }
    private fun ComposeUiTest.order(vararg t: String) = t.map { x -> onAllNodesWithText(x).fetchSemanticsNodes().single().boundsInRoot.top }.let { assertEquals(it.sorted(), it, "从上到下应该是 ${t.toList()}") }

    @Test fun showsFirstAndSendsInOrder() = runComposeUiTest {
        PluginExtV4.writeStore(src.id, "hold", true)
        val nav = Nav().apply { push(Page.Inbox(src.id)); push(Page.Chat(DmPeer("@_dm_src:2", "小林", null))) }
        show(nav) { Top(nav) }
        sees("在吗"); write("第一条"); write("第二条"); write("第三条")
        order("第一条", "第二条", "第三条"); onAllNodesWithContentDescription("正在发送").assertCountEquals(3)
        waitUntil(timeoutMillis = 5_000) { tries() == 1 }; assertTrue(sentTo().isEmpty()); shot("dm-out-sending")
        // 离开再回来还在
        nav.pop(); waitForIdle(); nav.push(Page.Chat(DmPeer("@_dm_src:2", "小林", null))); waitForIdle()
        sees("在吗"); order("第一条", "第二条", "第三条")
        PluginExtV4.writeStore(src.id, "hold", null)
        waitUntil(timeoutMillis = 8_000) { sentTo().map { it.second } == listOf("第一条", "第二条", "第三条") }
        waitUntil(timeoutMillis = 8_000) { Outbox.boxes.getValue("@_dm_src:2").items.isEmpty() }; waitForIdle()
        order("第一条", "第二条", "第三条"); onAllNodesWithContentDescription("正在发送").assertCountEquals(0)
        assertEquals(3, tries()); shot("dm-out-sent")
    }

    @Test fun failedOneStaysAndWaitsForTheUser() = runComposeUiTest {
        PluginExtV4.writeStore(src.id, "refuse", "对方的设置不接收你的私信")
        val nav = Nav().apply { push(Page.Inbox(src.id)); push(Page.Chat(DmPeer("@_dm_src:2", "小林", null))) }
        show(nav) { Top(nav) }
        sees("在吗"); write("第一条"); sees("没有发出：对方的设置不接收你的私信"); write("第二条")
        waitUntil(timeoutMillis = 8_000) { Outbox.boxes.getValue("@_dm_src:2").items.size == 1 }; waitForIdle()
        order("第一条", "第二条"); assertEquals(2, tries()); shot("dm-out-failed")
        nav.pop(); sees("有消息没发出去"); shot("dm-out-inbox")
        nav.push(Page.Chat(DmPeer("@_dm_src:2", "小林", null))); sees("没有发出：对方的设置不接收你的私信")
        onNodeWithText("第一条").performClick(); waitForIdle()
        assertEquals(listOf("重新发送", "复制", "删除"), nav.sheet!!.items.map { it.label }); assertEquals(2, tries(), "点开菜单不会重发")
        PluginExtV4.writeStore(src.id, "refuse", null)
        nav.sheet!!.items.first().run()
        waitUntil(timeoutMillis = 8_000) { sentTo().map { it.second } == listOf("第二条", "第一条") }
        waitUntil(timeoutMillis = 8_000) { Outbox.boxes.getValue("@_dm_src:2").items.isEmpty() }; waitForIdle()
        onAllNodesWithText("第一条").assertCountEquals(1); order("第二条", "第一条")
    }

    @Test fun sameWordsTwiceAreTwoMessages() {
        fun srv(id: String, time: Long, text: String = "哈") = DmMsg(id, true, text, time)
        val u = "@_dm_src:2"
        val now = System.currentTimeMillis()
        PluginExtV4.writeStore(src.id, "refuse", "网络错误：断了")
        val old = srv("old", now - 1000)
        repeat(2) { Outbox.add(u, DmWhat.Text("哈"), "哈", known = setOf("old")) }
        val end = System.currentTimeMillis() + 5_000
        while (Outbox.boxes.getValue(u).items.any { it.step != DmOut.Step.UNKNOWN }) { assertTrue(System.currentTimeMillis() < end); Thread.sleep(20) }
        Outbox.settle(u, listOf(old), now); assertEquals(2, Outbox.boxes.getValue(u).items.size, "以前的那条不算")
        repeat(2) { Outbox.settle(u, listOf(old, srv("a", now + 10)), now) }; assertEquals(1, Outbox.boxes.getValue(u).items.size, "一条只认一次")
        Outbox.settle(u, listOf(old, srv("a", now + 10), srv("b", now + 20)), now); assertTrue(Outbox.boxes.getValue(u).items.isEmpty())
        assertEquals(setOf("a", "b"), Outbox.boxes.getValue(u).alias.keys)
    }

    @Test fun waitingOneCanBeTakenBack() {
        PluginExtV4.writeStore(src.id, "hold", true)
        val a = Outbox.add("@_dm_src:2", DmWhat.Text("第一条"), "第一条")
        val b = Outbox.add("@_dm_src:2", DmWhat.Text("第三条"), "第三条")
        val end = System.currentTimeMillis() + 5_000
        while (tries() == 0) { assertTrue(System.currentTimeMillis() < end); Thread.sleep(20) }
        assertFalse(Outbox.remove(a), "已经在发的收不回来"); assertTrue(Outbox.remove(b))
        PluginExtV4.writeStore(src.id, "hold", null)
        while (sentTo().isEmpty()) { assertTrue(System.currentTimeMillis() < end); Thread.sleep(20) }
        Thread.sleep(300); assertEquals(listOf("第一条"), sentTo().map { it.second }); assertEquals(1, tries())
    }
}
