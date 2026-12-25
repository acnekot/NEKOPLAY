package cc.catsuki.nekoplay

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.runComposeUiTest
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import coil3.ImageLoader
import coil3.SingletonImageLoader
import coil3.network.okhttp.OkHttpNetworkFetcherFactory
import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.runBlocking
import org.jetbrains.skia.EncodedImageFormat
import org.jetbrains.skia.Paint
import org.jetbrains.skia.Surface
import java.io.File
import java.net.InetSocketAddress
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** 评论回复：默认点「N 条回复」弹出面板，设置里能换回就地展开；返回先关面板；面板里发的回复落在对的那一条上（设了 SHOT_DIR 时存图） */
class CommentFloorTest {
    private val pid = "floortest"
    private val track = Track("@$pid:t1", "风停在海边", "南岸乐队", "海", 222_000, null)
    private val keepLang = lazy { Plat.prefs("ui").getString("lang", I18n.AUTO) ?: I18n.AUTO }
    private lateinit var src: JsSource

    /** 出图用的头像：纯色底加个圆，本机起个小服务给界面加载 */
    private val avatars by lazy {
        val pngs = listOf(0xE2556B, 0x1E8FD8, 0xF2A541, 0x2BB673, 0x8E5BD8, 0x14B8A6).map { rgb ->
            Surface.makeRasterN32Premul(96, 96).run {
                canvas.clear((0xFF shl 24) or rgb)
                canvas.drawCircle(48f, 40f, 18f, Paint().apply { color = 0x77FFFFFF })
                makeImageSnapshot().encodeToData(EncodedImageFormat.PNG)!!.bytes
            }
        }
        SingletonImageLoader.setUnsafe { ctx -> ImageLoader.Builder(ctx).components { add(OkHttpNetworkFetcherFactory()) }.build() }
        HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
            createContext("/") { ex ->
                val b = pngs[(ex.requestURI.path.filter { it.isDigit() }.toIntOrNull() ?: 0) % pngs.size]
                ex.responseHeaders.add("Content-Type", "image/png"); ex.sendResponseHeaders(200, b.size.toLong()); ex.responseBody.use { it.write(b) }
            }
            start()
        }
    }
    private val avatarBase get() = if (System.getenv("SHOT_DIR") == null) "" else "http://127.0.0.1:${avatars.address.port}/"

    /** [signedIn]：导入插件后应用会在后台重新拿一次账号，插件自己报了账号，测试里的登录状态才不会半路被清掉 */
    private fun script(signedIn: Boolean) = """
        // @id $pid
        // @name 测试音源
        // @version 1.0.0
        // @api 4
        const now = Date.now(), min = 60000;
        const floors = [], posts = [];
        const c = (id, user, content, liked, ago, replies, reply) => ({ id, user, uid: 'u' + id, avatar: '$avatarBase' && '$avatarBase' + id + '.png', content, liked, time: now - ago * min, replies: replies || 0, reply: reply || null, likedByMe: false });
        const top = [
          c(101, '晚风不等人', '前奏一出来就想起那年夏天的海边，整个假期都在循环这首。', 1286, 60 * 26, 26),
          c(102, '阿屿', '副歌那句转音听了好多遍，现场版比录音室版还好听。', 734, 60 * 50, 3),
          c(103, '木星来信', '下班路上单曲循环，公交车窗外正好下雨。', 310, 60 * 80, 0),
          c(104, '七号月台', '第一次听是在朋友车里，后来就一直留在歌单里了。', 96, 60 * 100, 1),
        ];
        const at = '@晚风不等人：前奏一出来就想起那年夏天的海边，整个假期都在循环这首。';
        const names = ['橘子汽水', '南窗', '小满', '慢半拍', '云上的猫', '夜航'];
        const words = ['同感，一听就回到暑假了。', '那片海现在还去吗？', '去年又去了一次，日落还是一样好看。', '求问是哪里的海边。', '我是冬天听到的，感觉完全不一样。', '循环一整天了，停不下来。'];
        const page = (from) => words.map((w, i) => c(200 + from + i, names[i], w, 88 - from - i * 7, 60 * (20 - i), 0, i === 2 ? '@南窗：那片海现在还去吗？' : at));
        nk.register({
          account() { return $signedIn ? { uid: 'me', name: '我', avatar: '' } : null; },
          comments(id, hot, offset) { return { items: offset > 0 ? [] : top, total: 4 }; },
          commentFloor(id, parent, cursor) { floors.push([parent, cursor]); return cursor < 0 ? { items: page(0), next: 6 } : { items: page(6), next: -1 }; },
          commentPost(id, content, replyTo) { posts.push([content, replyTo]); return true; },
          floors() { return floors; },
          posts() { return posts; },
        });
    """.trimIndent()

    @BeforeTest fun setUp() {
        TestEnv.init()
        Boot.initFast()
        keepLang.value
        I18n.set(I18n.ZH_CN)
    }

    private fun load(signedIn: Boolean) { src = runBlocking { Plugins.importAll(script(signedIn)) } }

    @AfterTest fun tearDown() {
        if (avatarBase.isNotEmpty()) avatars.stop(0)
        Plugins.delete(pid)
        CommentBg.saveReply(0)
        I18n.set(keepLang.value)
        Store.profile.value = null
        Screen.wide = false
    }

    private fun asked(fn: String) = runBlocking { src.call(fn) }.toString().replace(" ", "")

    @Test fun choiceIsSavedAndDefaultsToPopup() {
        Plat.prefs("ui").edit().remove("commentReply").apply()
        CommentBg.load()
        assertTrue(CommentBg.replyPopup, "没选过时默认弹出面板")
        CommentBg.saveReply(1); CommentBg.reply = 0
        CommentBg.load()
        assertEquals(1, CommentBg.reply)
        Plat.prefs("ui").edit().putInt("commentReply", 9).apply()
        CommentBg.load()
        assertEquals(CommentBg.REPLY_MODES.lastIndex, CommentBg.reply, "存了越界的值时收回到范围里")
    }

    @OptIn(ExperimentalTestApi::class)
    @Test fun repliesFromPanelGoToTheRightComment() = runComposeUiTest {
        load(signedIn = true)
        CommentBg.saveReply(0)
        Store.profile.value = Profile("me", "我", "")
        val nav = Nav().apply { comments = track }
        setContent {
            CompositionLocalProvider(LocalNav provides nav, LocalPal provides Dark) {
                Box(Modifier.size(412.dp, 760.dp).testTag("box")) { CommentsBody(track) { nav.comments = null }; CommentFloorSheet(false) }
            }
        }
        fun shown(text: String) = onAllNodes(hasText(text)).fetchSemanticsNodes().isNotEmpty()
        // 发送键没有文字，按位置点：输入栏右下角
        fun send() = onNodeWithTag("box").performTouchInput { click(Offset(right - 32f, bottom - 30f)) }
        waitUntil(timeoutMillis = 10_000) { shown("26 条回复 ›") }
        onNodeWithText("26 条回复 ›").performClick()
        waitUntil(timeoutMillis = 10_000) { shown("同感，一听就回到暑假了。") }
        assertEquals(101L, nav.floor?.parent?.id)

        val field = onAllNodes(hasSetTextAction())
        field[1].performTextInput("给楼主的")
        send()
        waitUntil(timeoutMillis = 10_000) { asked("posts") == """[["给楼主的",101]]""" && shown("REPLIES · 27") }

        onNodeWithText("那片海现在还去吗？").performClick()
        waitUntil(timeoutMillis = 10_000) { shown("回复 @南窗") }
        field[1].performTextInput("给南窗的")
        send()
        waitUntil(timeoutMillis = 10_000) { asked("posts") == """[["给楼主的",101],["给南窗的",201]]""" }

        // 评论区被关掉时面板跟着收起，不会单独留在画面上
        runOnIdle { nav.comments = null }
        waitForIdle()
        assertNull(nav.floor)
    }

    private var clock = 0L
    private fun ImageComposeScene.pump(ms: Long) {
        val to = clock + ms
        // 每帧的图用完就关：宽屏一帧近 10 MB，攒着等回收会把内存吃光
        while (clock <= to) { render(clock * 1_000_000).close(); Thread.sleep(16); clock += 16 }
    }

    private fun ImageComposeScene.save(f: File) = render(clock * 1_000_000).use { f.writeBytes(it.encodeToData(EncodedImageFormat.PNG)!!.bytes) }

    private fun ImageComposeScene.tap(at: Offset) {
        sendPointerEvent(PointerEventType.Press, at, timeMillis = clock, type = PointerType.Touch); pump(48)
        sendPointerEvent(PointerEventType.Release, at, timeMillis = clock, type = PointerType.Touch); pump(160)
    }

    /** 整个界面里真的点一遍：手机、宽屏、播放页里的右栏，两种方式都开得出来，按返回一层一层退 */
    @Test fun opensFromTheRealScreen() {
        load(signedIn = false)
        val dir = System.getenv("SHOT_DIR")?.let { File(it).apply { mkdirs() } }
        val real = Plat.impl
        val phone = object : PlatImpl by real { override val name = "android" }
        val keep = Engine.state.value
        data class Case(val name: String, val mode: Int, val wide: Boolean, val dark: Boolean, val player: Boolean = false)
        // 平时只走三种布局，出图时再把深浅色都画一遍
        val cases = listOf(
            Case("phone-popup-dark", 0, false, true), Case("phone-popup-light", 0, false, false), Case("phone-inline-dark", 1, false, true),
            Case("desktop-popup-dark", 0, true, true), Case("desktop-popup-light", 0, true, false), Case("desktop-inline-dark", 1, true, true),
            Case("desktop-player-popup-dark", 0, true, true, player = true),
        ).filter { dir != null || (it.dark && it.name != "phone-inline-dark") }
        try {
            for (k in cases) {
                Plat.impl = if (k.wide) real else phone
                Screen.wide = k.wide
                ThemePref.set(if (k.dark) 2 else 1)
                CommentBg.saveReply(k.mode)
                Store.profile.value = null
                Engine.state.value = PlayState(listOf(track), 0)
                PlayerBus.openSeq.value = 0
                clock = 0L
                val w = if (k.wide) 1280 else 412; val h = if (k.wide) 800 else 892; val d = if (dir == null) 1f else if (k.wide) 1.5f else 2f
                val s = ImageComposeScene((w * d).toInt(), (h * d).toInt(), Density(d)) { NekoTheme { Root() } }
                try {
                    s.pump(200)
                    if (Onboard.showing) Onboard.finish()
                    val nav = assertNotNull(Keys.nav)
                    nav.stack.clear(); nav.floor = null
                    if (k.player) { PlayerBus.openSeq.value = 1; s.pump(900) }
                    nav.comments = track
                    s.pump(1_500)
                    // 第一条评论的「26 条回复」：正文下面往下找，点到为止
                    val x = if (k.player) w * .5f + 90f else if (k.wide) w - 380f + 95f else 90f
                    val before = asked("floors")
                    var y = 170f
                    while (asked("floors") == before && y < 330f) { s.tap(Offset(x * d, y * d)); y += 10f }
                    assertTrue(asked("floors") != before, "${k.name}：没点到「条回复」")
                    assertEquals(k.mode == 0, nav.floor != null, k.name)
                    if (dir != null) {
                        // 没登录时点到正文会提示登录，等提示收起再登录出图
                        s.pump(2_600)
                        Store.profile.value = Profile("me", "我", "")
                        s.pump(700)
                        s.save(File(dir, "${k.name}.png"))
                    }
                    if (k.mode == 0) {
                        assertTrue(DesktopPlat.back(), k.name); s.pump(300)
                        assertNull(nav.floor, "${k.name}：第一次返回关掉回复面板")
                        assertNotNull(nav.comments, "${k.name}：评论区还开着")
                    }
                    DesktopPlat.back(); s.pump(300)
                    assertNull(nav.comments, "${k.name}：再返回关掉评论区")
                } finally { s.close() }
            }
            if (dir != null) for (wide in listOf(false, true)) {
                Plat.impl = if (wide) real else phone
                Screen.wide = wide; CommentBg.saveReply(0); clock = 0L; PlayerBus.openSeq.value = 0
                ThemePref.set(2)
                val w = if (wide) 1280 else 412
                val s = ImageComposeScene(w, 3400, Density(1f)) { NekoTheme { Root() } }
                try {
                    s.pump(200)
                    Keys.nav?.let { it.stack.clear(); it.push(Page.Settings); it.push(Page.SetSub("layout")) }
                    s.pump(1_500)
                    s.save(File(dir, "settings-${if (wide) "desktop" else "phone"}.png"))
                } finally { s.close() }
            }
        } finally {
            Plat.impl = real; Screen.wide = false; ThemePref.set(0); Engine.state.value = keep; PlayerBus.openSeq.value = 0
        }
    }
}
