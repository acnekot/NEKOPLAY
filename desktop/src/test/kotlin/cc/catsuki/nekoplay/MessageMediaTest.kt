package cc.catsuki.nekoplay

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asSkiaBitmap
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.UriHandler
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import coil3.ImageLoader
import coil3.SingletonImageLoader
import coil3.annotation.DelicateCoilApi
import coil3.asImage
import coil3.decode.DataSource
import coil3.intercept.Interceptor
import coil3.request.ErrorResult
import coil3.request.ImageResult
import coil3.request.SuccessResult
import kotlinx.coroutines.runBlocking
import org.jetbrains.skia.Bitmap
import org.jetbrains.skia.Canvas
import org.jetbrains.skia.EncodedImageFormat
import org.jetbrains.skia.Image
import org.jetbrains.skia.Paint
import org.jetbrains.skia.Rect
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.Base64
import java.util.Calendar
import java.util.concurrent.ConcurrentHashMap
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** 私信里的图片、动图、视频、表情、卡片，还有把歌和歌单私信给好友。图片全是现画的色块；设了 SHOT_DIR 时存图 */
@OptIn(ExperimentalTestApi::class, DelicateCoilApi::class)
class MessageMediaTest {
    private lateinit var src: JsSource
    private var lang = I18n.AUTO
    private var wide = false
    private val keep = Engine.state.value
    private val asked = ConcurrentHashMap<String, Int>()
    @Volatile private var broken = true

    private val source = """
        // @id _dmm_src
        // @name 测试音乐
        // @type source
        // @version 1.0.0
        // @api 4
        // @permissions storage
        const H = 3600000, now = Date.now(), I = (n) => 'https://img.example.com/' + n + '.jpg', P = (uid, name) => ({ uid, name, avatar: I('face' + uid) });
        const friend = [
          { id: 'a1', mine: true, time: now - 60000, text: '哈哈哈[多多笑哭]这也行[没见过的]', emojis: { '[多多笑哭]': I('emo1') } },
          { id: 'a2', mine: false, time: now - 90000, text: '[多多笑哭]', emojis: { '[多多笑哭]': I('emo1') } },
          { id: 'a3', mine: false, time: now - 120000, text: '', video: { id: 'video:v1', name: '', cover: I('sea'), ms: 83000, w: 1280, h: 720 }, debug: 'type=9 {video:{vid:string}}' },
          { id: 'a4', mine: false, time: now - 150000, text: '', image: { url: I('cat'), w: 900, h: 1200 }, debug: 'type=16 {picInfo:{url:url}}' },
          { id: 'a5', mine: true, time: now - 160000, text: '', sticker: { url: I('sticker'), w: 240, h: 240 } },
        ];
        const cards = [
          { id: 'b1', mine: false, time: now - 60000, text: '', song: { id: '7', title: '夜航船', artist: '白鹭', cover: I('c1'), duration: 200000 } },
          { id: 'b2', mine: false, time: now - 70000, text: '', playlist: { id: '9', name: '雨天开车听', cover: I('c2'), creator: '南岸' } },
          { id: 'b3', mine: false, time: now - 80000, text: '', album: { id: '10', name: '灯塔', cover: I('c3'), artist: '白鹭' } },
          { id: 'b4', mine: false, time: now - 90000, text: '', artist: { id: '11', name: '白鹭', cover: I('c4') } },
          { id: 'b5', mine: false, time: now - 95000, text: '', radio: { id: '12', name: '深夜散步', cover: I('c5'), desc: '每周一期' } },
          { id: 'b6', mine: false, time: now - 99000, text: '', mv: { id: '13', name: '夜航船 现场', artist: '白鹭', cover: I('c6') } },
        ];
        const day = (y, m, d, h, i) => new Date(y, m - 1, d, h, i).getTime();
        const official = [
          { id: 'c1', mine: false, time: day(2021, 5, 3, 9, 5), text: '看看今年都听了什么', link: { title: '年度报告', cover: I('c2'), url: 'https://www.example.com/report?y=1' }, debug: 'type=12 {promotionUrl:{url:url}}' },
          { id: 'c2', mine: false, time: day(2021, 5, 2, 20, 30), text: '有一份礼物等你领', link: { title: '领礼物', cover: I('c3'), url: 'https://evil.test/x' } },
          { id: 'c3', mine: false, time: day(2020, 10, 24, 0, 5), text: '「南岸」编辑了共享歌单，快去看看', playlist: { id: '9', name: '一起存歌', cover: I('c4'), creator: '南岸' } },
          { id: 'c4', mine: false, time: day(2020, 10, 23, 12, 0), text: '[这条要到官方 App 里看]', debug: 'type=99 {foo:string}' },
        ];
        const join = (id, mine, h, value) => ({ id, mine, time: now - h * H, text: '我的耳机分你一半，和我一起听歌吧~',
          open: { plugin: '_dmm_feat', action: 'join', name: '一起听', title: '加入一起听', button: '进房', value, cover: I(mine ? 'c1' : 'c4') } });
        const invites = [
          Object.assign(join('d1', true, 1, 'x'), { text: '来和我一起听歌，点开就能进房：https://example.com/?room=R1', open: Object.assign(join('', true, 1, 'x').open, { title: '一起听邀请', cover: '' }) }),
          join('d2', false, 2, 'https://example.com/?room=R1'), join('d3', true, 3, 'x'), join('d4', false, 4, ''),
        ];
        nk.register({
          media: [{ hosts: ['example.com'], headers: { Referer: 'https://www.example.com/' } }],
          async account() { return { uid: '1', name: '我' }; },
          async messageThreads() { return { items: [], more: false }; },
          async messages(uid) {
            const mine = (nk.store.get('images') || []).filter((x) => x[0] === uid).map((x, i) => ({ id: 'img' + i, mine: true, time: now + 1000 + i, text: '', image: { url: I('cat'), w: 900, h: 1200 } }));
            return { items: uid === '2' ? mine.concat(friend) : uid === '3' ? cards : uid === '4' ? official : uid === '5' ? invites : [], more: false }; },
          async sendMessage() { return true; },
          async shareMessage(uid, kind, id, text) {
            nk.store.set('tries', (nk.store.get('tries') || 0) + 1);
            if (nk.store.get('refuse')) throw new Error(nk.store.get('refuse'));
            nk.store.set('shared', (nk.store.get('shared') || []).concat([[uid, kind, id, text]]));
            return true;
          },
          async uploadImage(x) {
            nk.store.set('uploads', (nk.store.get('uploads') || 0) + 1);
            while (nk.store.get('slow')) await new Promise((r) => setTimeout(r, 30));
            if (nk.store.get('noUpload')) throw new Error(nk.store.get('noUpload'));
            return { doc: 'D1', w: x.w, h: x.h, jpg: x.base64.startsWith('/9j/') };
          },
          async sendImage(uid, ref) {
            nk.store.set('imgTries', (nk.store.get('imgTries') || 0) + 1);
            if (nk.store.get('refuse')) throw new Error(nk.store.get('refuse'));
            nk.store.set('images', (nk.store.get('images') || []).concat([[uid, ref.doc, ref.w + 'x' + ref.h, String(ref.jpg)]]));
            return true;
          },
          async messageVideo(id) { return id === 'video:v1' ? 'https://v.example.com/a.mp4' : id === 'out' ? 'https://evil.test/a.mp4' : null; },
          async messageContacts() { return [P('2', '小林'), P('3', '南岸')]; },
          async userFollows() { return { items: [P('6', '白鹭现场')], more: false }; },
        });
    """.trimIndent()

    private val colors = listOf(0xFF5B8FB9, 0xFFB6533C, 0xFF6A994E, 0xFFE0A458, 0xFF7B5EA7, 0xFF3D405B).map { it.toInt() }

    /** 现画一张：斜着分两半的色块，比例照文件名 */
    private fun paint(name: String): Bitmap {
        val (w, h) = when { name == "cat" -> 450 to 600; name == "sea" -> 640 to 360; name == "nosize" -> 600 to 300; else -> 240 to 240 }
        val b = Bitmap(); b.allocN32Pixels(w, h)
        val i = Math.floorMod(name.hashCode(), colors.size)
        val cv = Canvas(b)
        cv.clear(if (name.startsWith("emo") || name == "sticker") 0 else colors[i])
        val p = Paint().apply { color = colors[(i + 2) % colors.size] }
        if (name.startsWith("emo") || name == "sticker") {
            cv.drawCircle(w / 2f, h / 2f, w * .46f, p)
            p.color = 0xFFFFFFFF.toInt()
            cv.drawCircle(w * .34f, h * .42f, w * .07f, p); cv.drawCircle(w * .66f, h * .42f, w * .07f, p)
            cv.drawRect(Rect.makeXYWH(w * .3f, h * .62f, w * .4f, h * .08f), p)
        } else cv.drawRect(Rect.makeXYWH(0f, h * .6f, w.toFloat(), h * .4f), p)
        b.setImmutable()
        return b
    }

    @BeforeTest fun init() {
        TestEnv.init(); wide = Screen.wide
        lang = Plat.prefs("ui").getString("lang", I18n.AUTO) ?: I18n.AUTO; I18n.set(I18n.ZH_CN)
        SingletonImageLoader.setUnsafe { ctx ->
            ImageLoader.Builder(ctx).components {
                add(object : Interceptor {
                    override suspend fun intercept(chain: Interceptor.Chain): ImageResult {
                        val name = chain.request.data.toString().substringAfterLast('/').substringBefore('.')
                        asked.merge(name, 1, Int::plus)
                        if (name == "broken" && broken) return ErrorResult(null, chain.request, IllegalStateException("404"))
                        return SuccessResult(paint(name).asImage(), chain.request, DataSource.NETWORK)
                    }
                })
            }.build()
        }
        runBlocking { src = Plugins.importAll(source); PluginStore.refresh().join() }
        for (k in listOf("shared", "tries", "refuse", "uploads", "noUpload", "slow", "imgTries", "images")) PluginExtV4.writeStore(src.id, k, null)
        Messages.reset(); PageMemo.clear(); Labs.set(Messages.LAB, true)
    }

    @AfterTest fun reset() {
        Labs.set(Messages.LAB, false); Messages.reset(); Screen.wide = wide; I18n.set(lang); Engine.state.value = keep
        HostAsk.dropAll(src.id); Plugins.delete(src.id); SingletonImageLoader.reset()
        runBlocking { PluginStore.drop(src.id).join() }
    }

    private fun images() = stored("images")
    private fun shared() = stored("shared")
    private fun stored(key: String): List<List<String>> = src.storeRaw(key)?.takeIf { it != "null" }?.let { JSONArray(it) }?.let { a ->
        (0 until a.length()).map { a.getJSONArray(it) }.map { x -> (0 until x.length()).map { x.getString(it) } }
    } ?: emptyList()
    private val song = Track("@_dmm_src:7", "夜航船", "白鹭", "专辑", 200_000, null)
    private fun msg(o: String) = Messages.msgOf(src.id, JSONObject(o))

    @Test fun onlyDeclaredHosts() {
        assertEquals("https://a.example.com/x.jpg", Messages.safeUrl(src.id, "https://a.example.com/x.jpg"))
        for (u in listOf("http://a.example.com/x.jpg", "https://evil.test/x.jpg", "https://example.com.evil.test/", "https://evil.test/?u=https://example.com/", "file:///etc/hosts", "")) {
            assertEquals(null, Messages.safeUrl(src.id, u), u)
        }
        assertEquals(null, msg("""{"id":"1","text":"[图片]","image":{"url":"https://evil.test/a.jpg"}}""").card)
        assertEquals("", (msg("""{"id":"1","link":{"title":"活动","url":"https://evil.test/a"}}""").card as DmCard.Link).url)
        assertTrue(msg("""{"id":"1","text":"[大笑]","emojis":{"[大笑]":"https://evil.test/a.png"}}""").emojis.isEmpty())
        val v = msg("""{"id":"1","video":{"id":"v","ms":1000,"w":-5,"h":7}}""").card as DmCard.Video
        assertEquals(Triple("v", 0, 7), Triple(v.id, v.w, v.h))
    }

    @Test fun videoAddressIsAskedOnTap() = runBlocking<Unit> {
        assertEquals("https://v.example.com/a.mp4", Messages.videoUrl("@_dmm_src:2", "video:v1"))
        for (id in listOf("out", "none")) assertTrue("官方 App" in assertFailsWith<SourceError> { Messages.videoUrl("@_dmm_src:2", id) }.message.orEmpty())
    }

    @Test fun shareIsNeverRepeated() = runBlocking<Unit> {
        Messages.share("@_dmm_src:2", "song", "@_dmm_src:7", " 听听 ")
        assertEquals(listOf(listOf("2", "song", "7", "听听")), shared())
        PluginExtV4.writeStore(src.id, "refuse", "网络错误：连接断了")
        assertTrue("可能已经发出去了" in assertFailsWith<SourceError> { Messages.share("@_dmm_src:2", "song", "@_dmm_src:7") }.message.orEmpty())
        assertEquals("2", src.storeRaw("tries"))
        assertFailsWith<SourceError> { Messages.share("@_dmm_src:2", "song", "@other:7") }
        assertEquals("2", src.storeRaw("tries"), "别的音源的歌不会发出去")
    }

    @Test fun onlyItsOwnSongs() {
        assertTrue(Messages.canShare("@_dmm_src:7"))
        assertFalse(Messages.canShare("@_dmm_src:7", emptyMap()), "没登录")
        assertFalse(Messages.canShare("@other:7")); assertFalse(Messages.canShare("local:1")); assertFalse(Messages.canShare("lpl:1"))
        val nav = Nav()
        assertTrue(trackItems(nav, song).any { it.first == "dmShare" })
        playlistActions(nav, Playlist("@_dmm_src:9", "雨天开车听", 3, null))
        assertTrue(nav.sheet!!.items.any { it.label == "私信给好友" })
        Labs.set(Messages.LAB, false)
        assertFalse(trackItems(nav, song).any { it.first == "dmShare" }, "开关关着就没有")
    }

    @Test fun timeHasHoursInEveryYear() {
        fun at(y: Int, mo: Int, d: Int, h: Int, mi: Int) = Calendar.getInstance().apply { clear(); set(y, mo - 1, d, h, mi) }.timeInMillis
        val now = at(2026, 12, 27, 3, 0)
        assertEquals("今天 00:05", chatTime(at(2026, 12, 27, 0, 5), now))
        assertEquals("昨天 14:25", chatTime(at(2026, 12, 26, 14, 25), now))
        assertEquals("12-25 23:00", chatTime(at(2026, 12, 25, 23, 0), now))
        assertEquals("2024-08-20 13:07", chatTime(at(2024, 8, 20, 13, 7), now))
        assertEquals("昨天 23:59", chatTime(at(2025, 12, 31, 23, 59), at(2026, 1, 1, 0, 1)))
    }

    @Test fun boxesAndPieces() {
        val max = DpSize(220.dp, 260.dp)
        assertEquals(DpSize(195.dp, 260.dp), picBox(900, 1200, max))
        assertEquals(DpSize(100.dp, 50.dp), picBox(100, 50, max), "小图不放大")
        assertEquals(DpSize(160.dp, 160.dp), picBox(0, 0, max))
        assertTrue(picBox(100, 9000, max).height <= 260.dp)
        assertEquals(listOf("a" to false, "[x]" to true, "[x]" to true, "b[y" to false), splitEmojis("a[x][x]b[y", listOf("[x]")))
    }

    @Test fun gifFramesPlayInOrder() {
        val gif = Base64.getDecoder().decode("R0lGODlhBAACAJEAAP8AAAAA/wAAAP///yH/C05FVFNDQVBFMi4wAwEAAAAh+QQEDAAAACwAAAAABAACAAACBQQIECBQACH5BAQMAAAALAAAAAAEAAIAAAIFTJgwYVIAOw==")
        val f = DesktopPlat().framesOf(gif, 160)
        assertEquals(listOf(120, 120), f.map { it.second })
        assertEquals(listOf(1f to 0f, 0f to 1f), f.map { (b, _) -> b.toPixelMap()[3, 1].let { it.red to it.blue } })
    }

    // ---------- 界面 ----------
    private val opened = ArrayList<String>()

    private fun ComposeUiTest.show(nav: Nav, w: Int = 412, h: Int = 892, dark: Boolean = false, body: @Composable () -> Unit) {
        Screen.wide = w > 900
        val pal = if (dark) Dark else Light
        val uri = object : UriHandler { override fun openUri(uri: String) { opened += uri } }
        setContent {
            CompositionLocalProvider(LocalPal provides pal, LocalNav provides nav, LocalUriHandler provides uri) {
                Box(Modifier.size(w.dp, h.dp).testTag("page").background(pal.page)) { body() }
            }
        }
        waitForIdle()
    }
    @Composable private fun Top(nav: Nav) = when (val p = nav.stack.last()) {
        is Page.Chat -> ChatPage(p)
        is Page.ChatPic -> ChatPicPage(p.pic)
        else -> Box(Modifier.fillMaxSize())
    }
    private fun ComposeUiTest.shot(name: String) {
        val dir = System.getenv("SHOT_DIR") ?: return
        Image.makeFromBitmap(onNodeWithTag("page").captureToImage().asSkiaBitmap()).use { img ->
            img.encodeToData(EncodedImageFormat.PNG)!!.use { File(dir).mkdirs(); File(dir, "$name.png").writeBytes(it.bytes) }
        }
    }
    private fun ComposeUiTest.sees(t: String, sub: Boolean = false) = waitUntil(timeoutMillis = 8_000) { onAllNodesWithText(t, sub).fetchSemanticsNodes().isNotEmpty() }
    private fun chat(uid: String, name: String) = Nav().apply { push(Page.Chat(DmPeer("@_dmm_src:$uid", name, "https://img.example.com/face$uid.jpg"))) }

    @Test fun picturesVideosAndEmojis() = runComposeUiTest {
        val nav = chat("2", "小林")
        show(nav) { Top(nav) }
        sees("01:23"); waitForIdle(); shot("dm-media")
        sees("没见过的", true)
        onNodeWithContentDescription("图片").performTouchInput { longClick() }; waitForIdle()
        assertEquals(listOf("复制排查信息"), nav.sheet!!.items.map { it.label })
        onNodeWithContentDescription("图片").performClick(); waitForIdle()
        assertEquals("https://img.example.com/cat.jpg", (nav.stack.last() as Page.ChatPic).pic.url)
        shot("dm-picture"); nav.pop(); waitForIdle()
        onNodeWithContentDescription("视频").performClick(); waitForIdle()
        assertEquals("video:v1", (nav.stack.last() as Page.ChatVideo).video.id)
    }

    @Test fun darkChat() = runComposeUiTest {
        val nav = chat("2", "小林")
        show(nav, dark = true) { Top(nav) }
        sees("01:23"); waitForIdle(); shot("dm-media-dark")
    }

    @Test fun brokenPictureCanBeRetried() = runComposeUiTest {
        show(Nav(), 300, 300) { ChatPicture(DmPic("https://img.example.com/broken.jpg", 300, 200), false, null) { opened += "zoom" } }
        sees("没加载出来，点一下重试"); assertEquals(1, asked["broken"], "失败了不会自己一直试")
        broken = false
        onNodeWithContentDescription("图片").performClick()
        waitUntil(timeoutMillis = 5_000) { onAllNodesWithText("没加载出来，点一下重试").fetchSemanticsNodes().isEmpty() }
        assertTrue(opened.isEmpty())
        onNodeWithContentDescription("图片").performClick(); assertEquals(listOf("zoom"), opened)
    }

    @Test fun everyKindOfShare() = runComposeUiTest {
        val nav = chat("3", "南岸")
        show(nav) { Top(nav) }
        sees("歌单 · 南岸"); sees("歌手"); sees("电台 · 每周一期"); sees("MV · 白鹭"); waitForIdle(); shot("dm-shares")
        for ((t, page) in listOf(
            "雨天开车听" to Page.Detail::class, "灯塔" to Page.Album::class, "深夜散步" to Page.Detail::class, "夜航船 现场" to Page.Mv::class,
        )) {
            onNodeWithText(t).performClick(); waitForIdle()
            assertEquals(page, nav.stack.last()::class); nav.pop(); waitForIdle()
        }
    }

    @Test fun officialNotices() = runComposeUiTest {
        val nav = chat("4", "官方小助手")
        show(nav) { Top(nav) }
        sees("2020-10-24 00:05"); sees("2021-05-03 09:05"); sees("歌单 · 南岸"); waitForIdle(); shot("dm-official")
        assertTrue(opened.isEmpty(), "不点不打开")
        onNodeWithText("年度报告").performClick(); waitForIdle()
        assertEquals(listOf("https://www.example.com/report?y=1"), opened)
        onNodeWithText("领礼物").performClick(); waitForIdle()
        assertEquals(1, opened.size, "不认识的网站不打开"); assertTrue("官方 App" in nav.toast.orEmpty())
        onNodeWithText("一起存歌").performClick(); waitForIdle()
        assertEquals("@_dmm_src:9", (nav.stack.last() as Page.Detail).id)
    }

    @Test fun invitesLookLikeCards() = runComposeUiTest {
        val feat = runBlocking {
            Plugins.importAll("// @id _dmm_feat\n// @name 一起听\n// @type feature\n// @version 1.0.0\n// @api 4\nnk.registerFeature({ opens: [{ id: 'join' }], async onAction(a, p) { return { toast: p.value }; } });")
        }
        try {
            val nav = chat("5", "小林")
            show(nav) { Top(nav) }
            sees("没认出来，到官方 App 里点开"); waitForIdle(); shot("dm-invites")
            onAllNodesWithText("加入一起听").assertCountEquals(3)
            onAllNodesWithText("example.com", true).assertCountEquals(0)
            onAllNodesWithText("进房").assertCountEquals(1)
            onNodeWithText("进房").performClick()
            waitUntil(timeoutMillis = 5_000) { "room=R1" in nav.toast.orEmpty() }
        } finally { Plugins.delete(feat.id) }
    }

    @Test fun shareASongFromTheMenu() = runComposeUiTest {
        val nav = Nav()
        show(nav) { HostAskDialog() }
        trackItems(nav, song).first { it.first == "dmShare" }.second.run()
        sees("白鹭现场"); onAllNodesWithText("来自插件", true).assertCountEquals(0)
        onNodeWithText("发送").performClick(); waitForIdle(); assertTrue(shared().isEmpty(), "没选人发不了")
        onNodeWithText("南岸").performClick()
        onAllNodesWithText("附一句话，可以不写").assertCountEquals(1)
        onAllNodes(hasSetTextAction())[1].performTextInput("晚上听这个"); waitForIdle(); shot("dm-share-song")
        assertTrue(shared().isEmpty())
        onNodeWithText("发送").performClick()
        waitUntil(timeoutMillis = 5_000) { shared() == listOf(listOf("3", "song", "7", "晚上听这个")) }
        waitUntil(timeoutMillis = 5_000) { nav.toast == "已发给「南岸」" }
        assertTrue(HostAsk.queue.isEmpty())
    }

    @Test fun shareWhatIsPlaying() = runComposeUiTest {
        val nav = chat("2", "小林")
        show(nav) { Top(nav) }
        sees("01:23"); onAllNodesWithContentDescription("分享正在播放的歌").assertCountEquals(0)
        Engine.state.value = PlayState(listOf(song), 0)
        waitUntil(timeoutMillis = 5_000) { onAllNodesWithContentDescription("分享正在播放的歌").fetchSemanticsNodes().isNotEmpty() }
        shot("dm-chat-now")
        onAllNodesWithContentDescription("分享正在播放的歌").onFirst().performClick(); waitForIdle()
        assertTrue(shared().isEmpty(), "先问一下再发")
        nav.sheet!!.items.single { it.label == "发送这首歌" }.run()
        waitUntil(timeoutMillis = 5_000) { shared() == listOf(listOf("2", "song", "7", "")) }
        sees("夜航船")
    }

    // ---------- 发图片 ----------
    /** 现画一张当作用户选的图；[alpha] 时背景透明 */
    private fun photo(w: Int, h: Int, alpha: Boolean = false): ByteArray {
        val b = Bitmap(); b.allocN32Pixels(w, h)
        val cv = Canvas(b)
        cv.clear(if (alpha) 0 else colors[0])
        cv.drawRect(Rect.makeXYWH(0f, h * .62f, w.toFloat(), h * .38f), Paint().apply { color = colors[1] })
        cv.drawCircle(w * .7f, h * .28f, minOf(w, h) * .13f, Paint().apply { color = colors[3] })
        b.setImmutable()
        return Image.makeFromBitmap(b).use { i -> i.encodeToData(EncodedImageFormat.PNG)!!.use { it.bytes } }
    }

    /** 选图器换成直接给 [bytes] */
    private fun picking(bytes: () -> ByteArray, body: () -> Unit) {
        val real = Plat.impl
        Plat.impl = object : PlatImpl by real { @Composable override fun imagePicker(onPick: (ByteArray) -> Unit): () -> Unit = { onPick(bytes()) } }
        try { body() } finally { Plat.impl = real }
    }
    private fun ComposeUiTest.pickOne() { onNodeWithContentDescription("发图片").performClick(); sees("发给「小林」"); waitForIdle() }
    private fun ComposeUiTest.sendNow() = onAllNodesWithText("发送").onFirst().performClick()

    @Test fun pictureIsShrunkAndFlattened() {
        val d = ChatSend.prepare(photo(3200, 2400, alpha = true))!!
        assertEquals(1600 to 1200, d.img.width to d.img.height); assertFalse(d.gif)
        val back = Plat.impl.decodeImage(d.jpeg, 4000)!!
        assertEquals(1600 to 1200, back.width to back.height)
        assertTrue(back.toPixelMap()[5, 5].let { it.red > .95f && it.green > .95f && it.blue > .95f }, "透明的地方垫白底")
        assertEquals(300 to 200, ChatSend.prepare(photo(300, 200))!!.img.let { it.width to it.height }, "小图不放大")
        assertEquals(null, ChatSend.prepare("不是图片".toByteArray()))
    }

    @Test fun pictureNeedsBothSteps() {
        assertTrue(Messages.canSendImage("@_dmm_src:2")); assertFalse(Messages.canSendImage("@_dmm_src:2", emptyMap()), "没登录")
        assertFalse(Messages.canSendImage("@other:2"))
        assertTrue(Messages.PRIVATE_FNS.containsAll(listOf("uploadImage", "sendImage")), "图片内容不进调试记录")
    }

    private fun items() = Outbox.boxes["@_dmm_src:2"]?.items.orEmpty()

    @Test fun pictureShowsFirstThenUploads() = picking({ photo(900, 1200) }) {
        runComposeUiTest {
            val nav = chat("2", "小林")
            show(nav) { Top(nav) }
            sees("01:23"); shot("dm-pic-entry"); pickOne(); shot("dm-pic-preview")
            assertEquals(null, src.storeRaw("uploads"), "没点发送不上传")
            onNodeWithText("取消").performClick(); waitForIdle()
            onAllNodesWithText("发给「小林」").assertCountEquals(0); assertEquals(null, src.storeRaw("uploads")); assertTrue(items().isEmpty())
            PluginExtV4.writeStore(src.id, "slow", "1")
            pickOne(); sendNow(); waitForIdle()
            onAllNodesWithText("发给「小林」").assertCountEquals(0); sees("正在上传"); shot("dm-out-uploading")
            // 上传时能撤掉，什么都不会发出去
            onNodeWithText("正在上传").performClick(); waitForIdle()
            assertEquals(listOf("取消发送"), nav.sheet!!.items.map { it.label }); nav.sheet!!.items.single().run(); waitForIdle()
            PluginExtV4.writeStore(src.id, "slow", null)
            waitUntil(timeoutMillis = 5_000) { src.storeRaw("uploads") == "1" }; Thread.sleep(400)
            assertEquals(null, src.storeRaw("imgTries"))
            pickOne(); sendNow()
            waitUntil(timeoutMillis = 8_000) { images().size == 1 && items().isEmpty() }; waitForIdle()
            assertEquals(listOf(listOf("2", "D1", "900x1200", "true")), images()); assertEquals("1", src.storeRaw("imgTries"))
            onAllNodesWithContentDescription("图片").assertCountEquals(2); shot("dm-out-pic-sent")
        }
    }

    @Test fun pictureFailuresSayWhichStep() = picking({ photo(1200, 800) }) {
        runComposeUiTest {
            PluginExtV4.writeStore(src.id, "noUpload", "网络错误：连接断了")
            val nav = chat("2", "小林")
            show(nav) { Top(nav) }
            sees("01:23"); pickOne(); sendNow()
            sees("图片没传上去，没有发出：网络错误：连接断了", true); waitForIdle(); shot("dm-out-upload-failed")
            assertEquals("1", src.storeRaw("uploads"), "不自动重传"); assertEquals(null, src.storeRaw("imgTries"))
            PluginExtV4.writeStore(src.id, "noUpload", null); PluginExtV4.writeStore(src.id, "refuse", "对方的设置不接收你的私信")
            Outbox.retry(items().single())
            sees("图片传上去了，但没有发出：对方的设置不接收你的私信"); assertEquals("2", src.storeRaw("uploads")); assertEquals("1", src.storeRaw("imgTries"))
            PluginExtV4.writeStore(src.id, "refuse", "网络错误：连接断了")
            Outbox.retry(items().single())
            sees("没收到回应，可能已经发出去了"); waitForIdle(); shot("dm-out-unknown")
            assertEquals("2", src.storeRaw("uploads"), "传过的不重传"); assertEquals("2", src.storeRaw("imgTries"), "不自动重发")
        }
    }

    @Test fun wideDarkFailure() = picking({ photo(1200, 800) }) {
        runComposeUiTest {
            PluginExtV4.writeStore(src.id, "refuse", "对方的设置不接收你的私信")
            val nav = chat("2", "小林")
            show(nav, 1000, 760, dark = true) { Top(nav) }
            sees("01:23"); pickOne(); sendNow(); sees("但没有发出", true)
            Engine.state.value = PlayState(listOf(song), 0)
            Outbox.add("@_dmm_src:2", DmWhat.Share("song", song.id, "听听"), "听听", DmCard.Song(song))
            sees("没有发出：对方的设置不接收你的私信"); waitForIdle(); shot("dm-out-failed-wide")
        }
    }

    @Test fun animatedPictureIsFlagged() = picking({ Base64.getDecoder().decode("R0lGODlhBAACAJEAAP8AAAAA/wAAAP///yH/C05FVFNDQVBFMi4wAwEAAAAh+QQEDAAAACwAAAAABAACAAACBQQIECBQACH5BAQMAAAALAAAAAAEAAIAAAIFTJgwYVIAOw==") }) {
        runComposeUiTest {
            val nav = chat("2", "小林")
            show(nav) { Top(nav) }
            sees("01:23"); pickOne(); sees("动图发出去是静止的")
        }
    }
}
