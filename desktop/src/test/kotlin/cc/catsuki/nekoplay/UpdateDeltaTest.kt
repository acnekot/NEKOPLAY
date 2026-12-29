package cc.catsuki.nekoplay

import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import okhttp3.mockwebserver.SocketPolicy
import okio.Buffer
import java.io.File
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** 应用内更新先走增量、不成改下完整的包：假装本机装着样本里的旧安装包，从本机起的假服务器下载 */
class UpdateDeltaTest {
    private val sample = File(TestEnv.repo, "desktop/src/test/resources/patch")
    private val old = File(sample, "old.apk"); private val new = File(sample, "new.apk")
    private val patch = File(sample, "sample.patch").readBytes()
    private val sum = UpdateDownload.sha256Of(new)
    private val patchName = "$NAME.from-${UpdateDownload.sha256Of(old).take(12)}.patch"

    private lateinit var server: MockWebServer
    private lateinit var keep: PlatImpl
    private val hits = CopyOnWriteArrayList<String>()
    private val given = CopyOnWriteArrayList<ByteArray>()
    private var patchReply: () -> MockResponse = { MockResponse().setBody(Buffer().write(patch)) }

    private inner class Phone(
        private val real: PlatImpl, override val installedPackage: File?, private val signed: Boolean,
        private val apply: (File, String, File, File, File, () -> Unit) -> Unit,
    ) : PlatImpl by real {
        override fun applyUpdatePatch(base: File, baseSha: String, patch: File, out: File, work: File, alive: () -> Unit) = apply(base, baseSha, patch, out, work, alive)
        override fun signedLikeInstalled(f: File) = signed
        override fun installUpdate(f: File): String? { given += f.readBytes(); return null }
    }

    @BeforeTest fun setUp() {
        TestEnv.init()
        keep = Plat.impl
        dir().deleteRecursively()
        server = MockWebServer()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                hits += request.path!!.substringAfterLast('/')
                return if (request.path!!.endsWith(".patch")) patchReply() else MockResponse().setBody(Buffer().write(new.readBytes()))
            }
        }
        server.start()
    }

    @AfterTest fun tearDown() {
        UpdateDownload.preview(null)
        Plat.impl = keep
        server.shutdown()
        dir().deleteRecursively()
    }

    private fun dir() = File(Plat.impl.cacheDir, "update")

    private fun update(
        base: File? = old, signed: Boolean = true, name: String = patchName, patchSum: String? = null, sha: String? = sum,
        apply: (File, String, File, File, File, () -> Unit) -> Unit = { b, s, p, o, w, a -> UpdatePatch.apply(b, s, p, o, w, a) },
    ): UpdateDownload.State {
        Plat.impl = Phone(keep, base, signed, apply)
        val url = "http://127.0.0.1:${server.port}/"
        val p = Updater.Asset(name, url + name, patch.size.toLong(), patchSum)
        val a = Updater.Asset(NAME, url + NAME, new.length(), sha, listOf(p))
        UpdateDownload.start(Updater.Info(true, "v9.9.9", "", a.url, "", a))
        val until = System.currentTimeMillis() + 30_000
        while (System.currentTimeMillis() < until) {
            val s = UpdateDownload.state
            if (s is UpdateDownload.State.Failed || (s is UpdateDownload.State.Ready && given.isNotEmpty())) return s
            Thread.sleep(10)
        }
        error("等了 30 秒还没有结果：${UpdateDownload.state}")
    }

    private fun assertInstalled(vararg requests: String) {
        assertContentEquals(new.readBytes(), given.single(), "交给系统的一定是完整、没改过的安装包")
        assertEquals(requests.toList(), hits.toList())
        assertEquals(1, dir().listFiles()!!.size, "临时文件要清掉：${dir().list()!!.toList()}")
    }

    @Test fun downloadsOnlyThePatch() {
        assertTrue(update() is UpdateDownload.State.Ready)
        assertInstalled(patchName)
    }

    @Test fun noPatchForThisVersion() {
        update(name = "$NAME.from-000000000000.patch")
        assertInstalled(NAME)
    }

    @Test fun platformWithoutInstalledPackage() {
        update(base = null)
        assertInstalled(NAME)
    }

    @Test fun patchCannotBeDownloaded() {
        patchReply = { MockResponse().setResponseCode(404) }
        update()
        assertInstalled(patchName, NAME)
    }

    @Test fun connectionDropsHalfway() {
        patchReply = { MockResponse().setBody(Buffer().write(patch)).setSocketPolicy(SocketPolicy.DISCONNECT_DURING_RESPONSE_BODY) }
        update()
        assertInstalled(patchName, NAME)
    }

    @Test fun damagedPatch() {
        val bad = patch.copyOf().also { it[patch.size / 2] = (it[patch.size / 2] + 1).toByte() }
        patchReply = { MockResponse().setBody(Buffer().write(bad)) }
        update()
        assertInstalled(patchName, NAME)
    }

    @Test fun patchChecksumMismatch() {
        update(patchSum = "0".repeat(64), apply = { _, _, _, _, _, _ -> error("校验没过就不该拼") })
        assertInstalled(patchName, NAME)
    }

    @Test fun rebuiltPackageIsWrong() {
        update(apply = { _, _, _, o, _, _ -> o.writeBytes(new.readBytes().also { it[100] = (it[100] + 1).toByte() }) })
        assertInstalled(patchName, NAME)
    }

    @Test fun signatureDiffers() {
        update(signed = false)
        assertInstalled(patchName, NAME)
    }

    @Test fun notEnoughSpaceOrMemory() {
        update(apply = { b, s, p, o, w, a -> UpdatePatch.apply(b, s, p, o, w, a, free = { 0L }) })
        assertInstalled(patchName, NAME)
        given.clear(); hits.clear(); UpdateDownload.preview(null); dir().deleteRecursively()
        update(apply = { _, _, _, _, w, _ -> w.writeText("x"); throw OutOfMemoryError() })
        assertInstalled(patchName, NAME)
    }

    /** 没有官方校验值就没法确认拼得对不对，不走增量 */
    @Test fun needsTheOfficialChecksum() {
        update(sha = null)
        assertInstalled(NAME)
    }

    /** 完整的包上次已经下了一大半，接着下比重新下增量包还省 */
    @Test fun continuesAnAlmostFinishedDownload() {
        dir().mkdirs()
        File(dir(), UpdateDownload.fileName("v9.9.9", "$NAME.part")).writeBytes(new.readBytes().copyOf(new.length().toInt() - 100))
        update()
        assertInstalled(NAME)
    }

    @Test fun cancelWhileRebuilding() {
        Plat.impl = keep
        var stopped = false
        val started = java.util.concurrent.CountDownLatch(1)
        val done = java.util.concurrent.CountDownLatch(1)
        Plat.impl = Phone(keep, old, true) { _, _, _, _, w, alive ->
            w.writeText("x"); started.countDown()
            try { while (true) { alive(); Thread.sleep(5) } } catch (e: kotlinx.coroutines.CancellationException) { stopped = true; throw e } finally { done.countDown() }
        }
        val url = "http://127.0.0.1:${server.port}/"
        val a = Updater.Asset(NAME, url + NAME, new.length(), sum, listOf(Updater.Asset(patchName, url + patchName, patch.size.toLong(), null)))
        UpdateDownload.start(Updater.Info(true, "v9.9.9", "", a.url, "", a))
        assertTrue(started.await(20, java.util.concurrent.TimeUnit.SECONDS))
        UpdateDownload.cancel()
        assertTrue(done.await(20, java.util.concurrent.TimeUnit.SECONDS)); assertTrue(stopped)
        val until = System.currentTimeMillis() + 10_000
        while (dir().list()!!.isNotEmpty() && System.currentTimeMillis() < until) Thread.sleep(10)
        assertEquals(emptyList(), dir().list()!!.toList())
        assertNull(UpdateDownload.state); assertEquals(listOf(patchName), hits.toList(), "取消了就停下，不接着下完整的包")
    }

    private companion object { const val NAME = "NEKOPLAY-android-arm64.apk" }
}
