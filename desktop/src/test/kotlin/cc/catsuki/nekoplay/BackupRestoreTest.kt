package cc.catsuki.nekoplay

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.runDesktopComposeUiTest
import cc.catsuki.nekoplay.ui.settings.BackupPage
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.json.JSONObject
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** 从网盘恢复：先下载、再确认、点了才动本机（恢复没有撤销） */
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
}
