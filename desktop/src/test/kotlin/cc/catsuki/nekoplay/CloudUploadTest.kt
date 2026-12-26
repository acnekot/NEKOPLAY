package cc.catsuki.nekoplay

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asSkiaBitmap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.jetbrains.skia.EncodedImageFormat
import org.jetbrains.skia.Image
import org.json.JSONObject
import java.io.File
import java.util.concurrent.TimeUnit
import kotlin.random.Random
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** 尝鲜功能：云盘上传——文件流式发出、句柄只能用一次、点了才传、失败和取消（设了 SHOT_DIR 时存图） */
@OptIn(ExperimentalTestApi::class)
class CloudUploadTest {
    private lateinit var web: MockWebServer
    private lateinit var src: JsSource
    private lateinit var songs: List<Track>
    private val dir by lazy { File(Plat.impl.cacheDir, "cloud-up-test").apply { mkdirs() } }
    private var oldList = emptyList<Track>()
    private var oldLang = I18n.AUTO

    private fun plugin() = """
        // @id _cloud_src
        // @name 测试音乐
        // @type source
        // @version 1.0.0
        // @api 4
        // @permissions storage, network, lan
        nk.register({
          async account() { return { uid: '1', name: '我' }; },
          async cloudUpload(f) {
            nk.store.set('last', f);
            if (f.title === '已经有了') return { existed: true };
            const r = await nk.http({ url: '${web.url("/up")}', headers: { 'Content-Type': f.mime, 'Content-MD5': f.md5 }, bodyFile: f.handle });
            if (r.status !== 200) throw new Error('文件上传失败（' + r.status + '）');
            return { id: 'x' };
          },
          async replay() { return (await nk.http({ url: '${web.url("/again")}', bodyFile: nk.store.get('last').handle })).status; },
        });
    """.trimIndent()

    @BeforeTest fun init() {
        TestEnv.init()
        oldLang = Plat.prefs("ui").getString("lang", I18n.AUTO) ?: I18n.AUTO; I18n.set(I18n.ZH_CN)
        web = MockWebServer().apply { start() }
        runBlocking { src = Plugins.importAll(plugin()); PluginStore.refresh().join() }
        Labs.set("cloudUp", true)
        songs = listOf("第一首", "已经有了", "第三首").mapIndexed { i, n ->
            val f = File(dir, "歌 $i.flac").apply { writeBytes(Random(i).nextBytes(200_000 + i)) }
            Track("local:up$i", n, "歌手", "专辑", 180_000, null, src = f.toURI().toString())
        }
        oldList = LocalMusic.list.value; LocalMusic.list.value = songs
    }

    @AfterTest fun reset() {
        CloudUpload.items.value.keys.forEach { CloudUpload.cancel(it) }
        LocalMusic.list.value = oldList
        Labs.set("cloudUp", false); I18n.set(oldLang)
        runBlocking { Plugins.delete(src.id); PluginStore.drop(src.id).join() }
        web.shutdown(); dir.deleteRecursively()
    }

    private fun await(id: String, vararg want: CloudUpload.State): CloudUpload.Item {
        repeat(200) { CloudUpload.items.value[id]?.takeIf { it.state in want }?.let { return it }; Thread.sleep(25) }
        error("没等到 ${want.toList()}，现在是 ${CloudUpload.items.value[id]}")
    }

    @Test fun md5OfFileMatchesBytes() {
        for (n in listOf(0, 1, 55, 56, 63, 64, 65, 119, 120, 65_535, 65_536, 65_537, 200_001)) {
            val b = Random(n).nextBytes(n); val f = File(dir, "md5.bin").apply { writeBytes(b) }
            assertEquals(Hash.md5(b), Hash.md5(f), "$n 字节")
        }
        assertEquals("d41d8cd98f00b204e9800998ecf8427e", Hash.md5(""))
    }

    @Test fun sendsTheFileAndTakesTheHandleBack() {
        web.enqueue(MockResponse().setBody("{}"))
        val f = CloudUpload.fileOf(songs[0])!!
        CloudUpload.add(src.id, songs[0])
        await(songs[0].id, CloudUpload.State.DONE)
        val r = web.takeRequest(3, TimeUnit.SECONDS)!!
        assertContentEquals(f.readBytes(), r.body.readByteArray())
        assertEquals("audio/flac", r.getHeader("Content-Type")!!.substringBefore(';')); assertEquals(Hash.md5(f), r.getHeader("Content-MD5"))
        val sent = JSONObject(src.storeRaw("last")!!)
        assertEquals("第一首", sent.getString("title")); assertEquals(f.length(), sent.getLong("size")); assertEquals("歌 0.flac", sent.getString("name"))
        assertFalse(dir.path in sent.toString(), "插件拿不到文件在哪")
        // 传完句柄就作废，插件留着也读不到文件
        assertFailsWith<SourceError> { runBlocking { src.call("replay") } }
        assertNull(web.takeRequest(200, TimeUnit.MILLISECONDS))
    }

    @Test fun existedFailedAndMissing() {
        CloudUpload.add(src.id, songs[1]); await(songs[1].id, CloudUpload.State.EXISTED)
        web.enqueue(MockResponse().setResponseCode(403))
        CloudUpload.add(src.id, songs[0])
        assertTrue("403" in await(songs[0].id, CloudUpload.State.FAILED).error)
        CloudUpload.fileOf(songs[2])!!.delete()
        CloudUpload.add(src.id, songs[2])
        assertEquals("文件不在了", await(songs[2].id, CloudUpload.State.FAILED).error)
    }

    @Test fun cancelDropsTheConnection() {
        web.enqueue(MockResponse().setBody("{}").setHeadersDelay(4, TimeUnit.SECONDS)) // 比下面等的 2 秒长；再长服务关不掉
        CloudUpload.add(src.id, songs[0]); CloudUpload.add(src.id, songs[2])
        assertTrue(web.takeRequest(3, TimeUnit.SECONDS) != null)
        assertEquals(CloudUpload.State.WAITING, CloudUpload.items.value[songs[2].id]?.state, "一次只传一首")
        web.enqueue(MockResponse().setBody("{}"))
        CloudUpload.cancel(songs[0].id)
        await(songs[2].id, CloudUpload.State.DONE)
        assertNull(CloudUpload.items.value[songs[0].id])
        repeat(80) { if (src.pendingAsync == 0) return; Thread.sleep(25) }
        error("取消后请求还挂着")
    }

    @Test fun onlyLocalFilesWhenOnAndLoggedIn() {
        assertTrue(CloudUpload.canUpload(songs[0]))
        assertFalse(CloudUpload.canUpload(songs[0].copy(src = "dav:/a.flac")))
        assertFalse(CloudUpload.canUpload(songs[0].copy(src = null)))
        assertTrue(trackItems(Nav(), songs[0]).any { it.first == "cloudUpload" })
        Labs.set("cloudUp", false)
        assertFalse(CloudUpload.canUpload(songs[0]))
        assertTrue(trackItems(Nav(), songs[0]).none { it.first == "cloudUpload" })
    }

    private fun ComposeUiTest.shot(name: String) {
        val out = System.getenv("SHOT_DIR") ?: return
        Image.makeFromBitmap(onNodeWithTag("page").captureToImage().asSkiaBitmap()).use { img ->
            img.encodeToData(EncodedImageFormat.PNG)!!.use { File(out).mkdirs(); File(out, "$name.png").writeBytes(it.bytes) }
        }
    }

    @Test fun nothingIsSentUntilTheButtonIsPressed() = runComposeUiTest {
        web.enqueue(MockResponse().setBody("{}"))
        val nav = Nav()
        setContent {
            CompositionLocalProvider(LocalPal provides Light, LocalNav provides nav) {
                Box(Modifier.size(412.dp, 560.dp).testTag("page").background(Light.page)) { CloudUploadPage() }
            }
        }
        waitForIdle()
        assertEquals(3, onAllNodesWithText("上传").fetchSemanticsNodes().size)
        assertTrue(CloudUpload.items.value.isEmpty()); assertEquals(0, web.requestCount)
        onAllNodesWithText("上传")[0].performClick()
        waitUntil(timeoutMillis = 5_000) { onAllNodesWithText("已上传").fetchSemanticsNodes().isNotEmpty() }
        onAllNodesWithText("上传")[0].performClick()
        waitUntil(timeoutMillis = 5_000) { CloudUpload.items.value[songs[1].id]?.state == CloudUpload.State.EXISTED }
        waitForIdle(); shot("cloud-upload")
        assertEquals(1, web.requestCount)
    }

    @Test fun cloudPageHasTheUploadButton() = runComposeUiTest {
        val nav = Nav().apply { push(Page.Detail("cloud", "cloud", "云盘")) }
        setContent {
            CompositionLocalProvider(LocalPal provides Light, LocalNav provides nav) {
                Box(Modifier.size(412.dp, 560.dp).testTag("page").background(Light.page)) { DetailPage(nav.stack.last() as Page.Detail) }
            }
        }
        waitForIdle(); shot("cloud-page")
        onAllNodesWithText("上传")[0].performClick()
        assertEquals(Page.CloudUp, nav.stack.last())
    }
}
