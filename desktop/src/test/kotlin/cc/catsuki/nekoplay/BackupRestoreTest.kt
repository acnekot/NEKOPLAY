package cc.catsuki.nekoplay

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.runDesktopComposeUiTest
import cc.catsuki.nekoplay.ui.settings.BackupPage
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.QueueDispatcher
import okhttp3.mockwebserver.RecordedRequest
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** 从网盘恢复：先下载、再确认、点了才动本机（恢复没有撤销）；上传和写入不跟着页面走，离开也做完 */
@OptIn(ExperimentalTestApi::class)
class BackupRestoreTest {
    private val server = MockWebServer()
    private val ui get() = Plat.prefs("ui")

    @BeforeTest fun setUp() {
        TestEnv.init(); Store.init(); server.start()
        Backup.load(); Backup.url = server.url("/dav/").toString(); Backup.user = ""; Backup.pass = ""; Backup.cryptPass = ""; Backup.withLogin = false; Backup.save()
        ui.edit().putString("_restore", "本机").putString("lang", I18n.ZH_CN).apply(); I18n.load()
    }

    @AfterTest fun tearDown() {
        server.shutdown()
        Backup.url = ""; Backup.save()
        ui.edit().remove("_restore").remove("lang").apply(); I18n.load()
    }

    private fun backup(extra: JSONObject.() -> Unit = {}) =
        JSONObject().put("v", 1).put("at", 1_766_000_000_000L).put("ui", JSONObject().put("_restore", "网盘").put("lang", I18n.ZH_CN)).apply(extra)

    @Test fun downloadLeavesThisDeviceAlone() = runBlocking {
        server.enqueue(MockResponse().setBody(backup().toString()))
        val root = Backup.download()
        assertEquals("网盘", root.getJSONObject("ui").getString("_restore"))
        assertEquals("本机", ui.getString("_restore", null), "只下载，还没写入")
        // 加密过的先解开；口令不对、不是配置文件都在确认之前就报错
        server.enqueue(MockResponse().setBody(Backup.seal(backup(), "pw").toString()))
        assertTrue(Backup.download("pw").has("ui"))
        server.enqueue(MockResponse().setBody(Backup.seal(backup(), "pw").toString()))
        assertFailsWith<Exception> { Backup.download("错的") }
        server.enqueue(MockResponse().setBody("{\"v\":1}"))
        assertFailsWith<Exception> { Backup.download() }
        assertEquals("本机", ui.getString("_restore", null))
    }

    @Test fun restoreButtonAsksFirst() = runDesktopComposeUiTest(412, 892) {
        val nav = Nav()
        setContent { CompositionLocalProvider(LocalPal provides Light, LocalNav provides nav) { Box(Modifier.fillMaxSize().background(Light.page)) { BackupPage() } } }
        server.enqueue(MockResponse().setBody(backup().toString()))
        onNodeWithText("从网盘恢复").performClick()
        waitUntil(timeoutMillis = 5_000) { nav.sheet != null }
        val sheet = assertNotNull(nav.sheet)
        assertTrue(Regex("恢复 \\d\\d-\\d\\d \\d\\d:\\d\\d 的备份？").matches(sheet.title), "写明是哪天的备份：${sheet.title}")
        assertEquals("会覆盖本机现在的设置", sheet.sub)
        val go = sheet.items.single()
        assertTrue(go.danger && go.label == "恢复并覆盖")
        nav.sheet = null; waitForIdle() // 点了取消
        assertEquals("本机", ui.getString("_restore", null), "取消就什么都不变")
        assertNull(nav.toast)

        // 备份里带着登录凭证时要说出来；点确认才写入
        server.enqueue(MockResponse().setBody(backup { put("davmusic", JSONObject().put("user", "neko")) }.toString()))
        onNodeWithText("从网盘恢复").performClick()
        waitUntil(timeoutMillis = 5_000) { nav.sheet != null }
        val again = assertNotNull(nav.sheet)
        assertEquals("会覆盖本机现在的设置，包括里面带的账号登录凭证", again.sub)
        nav.sheet = null; again.items.single().run()
        waitUntil(timeoutMillis = 5_000) { ui.getString("_restore", null) == "网盘" && nav.toast != null }
        assertTrue(nav.toast!!.startsWith("已恢复"), nav.toast)
    }

    /** 点了确认就离开这一页：没有撤销，写到一半停下比不恢复还糟，要写完 */
    @Test fun leavingRightAfterConfirmStillFinishes() = runDesktopComposeUiTest(412, 892) {
        val nav = Nav()
        var open by mutableStateOf(true)
        setContent { CompositionLocalProvider(LocalPal provides Light, LocalNav provides nav) { Box(Modifier.fillMaxSize().background(Light.page)) { if (open) BackupPage() } } }
        val recents = JSONArray().put(RecentEntry(Track("bk1", "雨后的街角", "林间", "专辑", 1000L, null), 1_766_000_000_000L).toJson())
        server.enqueue(MockResponse().setBody(backup { put("recents", recents) }.toString()))
        onNodeWithText("从网盘恢复").performClick()
        waitUntil(timeoutMillis = 5_000) { nav.sheet != null }
        val go = assertNotNull(nav.sheet).items.single()
        nav.sheet = null; go.run(); open = false
        waitForIdle()
        waitUntil(timeoutMillis = 5_000) { nav.toast != null }
        assertTrue(nav.toast!!.startsWith("已恢复"), nav.toast)
        assertEquals("网盘", ui.getString("_restore", null))
        assertTrue(Store.recents.value.any { it.id == "bk1" }, "最近播放也写进来了")
    }

    /** 还在下载就离开：当作不恢复了，不弹确认框，也不报失败 */
    @Test fun leavingWhileDownloadingJustStops() = runDesktopComposeUiTest(412, 892) {
        val nav = Nav()
        var open by mutableStateOf(true)
        setContent { CompositionLocalProvider(LocalPal provides Light, LocalNav provides nav) { Box(Modifier.fillMaxSize().background(Light.page)) { if (open) BackupPage() } } }
        server.enqueue(MockResponse().setBody(backup().toString()).setBodyDelay(400, TimeUnit.MILLISECONDS))
        onNodeWithText("从网盘恢复").performClick()
        assertNotNull(server.takeRequest(5, TimeUnit.SECONDS))
        open = false; waitForIdle()
        Thread.sleep(900); waitForIdle()
        assertNull(nav.sheet); assertNull(nav.toast)
        assertEquals("本机", ui.getString("_restore", null))
    }

    /** 上传到一半离开：照样传完、提示结果，不误报失败；没传完就回来，看得到还在处理，也不会又传一次 */
    @Test fun leavingWhileUploadingStillFinishes() = runDesktopComposeUiTest(412, 892) {
        val nav = Nav()
        var open by mutableStateOf(true)
        setContent { CompositionLocalProvider(LocalPal provides Light, LocalNav provides nav) { Box(Modifier.fillMaxSize().background(Light.page)) { if (open) BackupPage() } } }
        val reply = CountDownLatch(1)
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse { reply.await(10, TimeUnit.SECONDS); return MockResponse().setResponseCode(201) }
        }
        Backup.last = 0
        onNodeWithText("备份到网盘").performClick()
        assertEquals("PUT", assertNotNull(server.takeRequest(5, TimeUnit.SECONDS)).method)
        open = false; waitForIdle()
        assertNull(nav.toast, "还没传完，先别说成败")
        open = true; waitForIdle()
        onNodeWithText("处理中…").performClick()
        reply.countDown()
        waitUntil(timeoutMillis = 5_000) { nav.toast != null }
        assertEquals("已备份", nav.toast)
        assertTrue(Backup.last > 0, "记下了备份时间")
        onNodeWithText("备份到网盘").assertExists()
        assertEquals(1, server.requestCount)

        // 真的失败了也要说，哪怕人已经离开
        server.dispatcher = QueueDispatcher().apply { enqueueResponse(MockResponse().setResponseCode(507)) }
        nav.toast = null
        onNodeWithText("备份到网盘").performClick(); open = false; waitForIdle()
        waitUntil(timeoutMillis = 5_000) { nav.toast != null }
        assertEquals("备份失败：HTTP 507", nav.toast)
    }
}
