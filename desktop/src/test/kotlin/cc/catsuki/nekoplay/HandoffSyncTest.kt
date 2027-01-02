package cc.catsuki.nekoplay

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import okhttp3.mockwebserver.SocketPolicy
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * #366：两台设备连同一个假 WebDAV，验证自动同步的读写规则——
 * 只同步不刷新本机时间、读失败不覆盖、断网不清空、同时写入两边都留下。
 */
class HandoffSyncTest {
    /** 只认 GET / PUT 的最小 WebDAV：可选给 ETag、可选认 If-Match，可以模拟断网和报错 */
    private class FakeDav : Dispatcher() {
        @Volatile var body: String? = null
        private val ver = AtomicInteger(0)
        @Volatile var etags = true
        @Volatile var down = false
        @Volatile var errorCode = 0
        /** 设了以后 GET 要等凑够这么多个才一起返回（让两台设备读到同一版） */
        @Volatile var getGate: CountDownLatch? = null
        val puts = AtomicInteger(0)

        override fun dispatch(request: RecordedRequest): MockResponse {
            if (down) return MockResponse().setSocketPolicy(SocketPolicy.DISCONNECT_AT_START)
            if (errorCode != 0) return MockResponse().setResponseCode(errorCode)
            return when (request.method) {
                "GET" -> {
                    val snap = synchronized(this) { body to ver.get() }
                    getGate?.let { it.countDown(); it.await(5, TimeUnit.SECONDS) }
                    val (b, v) = snap
                    if (b == null) MockResponse().setResponseCode(404)
                    else MockResponse().setBody(b).apply { if (etags) setHeader("ETag", "\"v$v\"") }
                }
                "PUT" -> synchronized(this) {
                    val ifMatch = request.getHeader("If-Match")
                    val ifNone = request.getHeader("If-None-Match")
                    if (etags && ifMatch != null && ifMatch != "\"v${ver.get()}\"") return MockResponse().setResponseCode(412)
                    if (etags && ifNone == "*" && body != null) return MockResponse().setResponseCode(412)
                    body = request.body.readUtf8()
                    ver.incrementAndGet()
                    puts.incrementAndGet()
                    MockResponse().setResponseCode(201)
                }
                else -> MockResponse().setResponseCode(405)
            }
        }

        fun stored(): Map<String, HandoffDevice> = body?.let { CrossResume.decodeState(it) } ?: emptyMap()
    }

    private lateinit var server: MockWebServer
    private lateinit var dav: FakeDav
    private val http = OkHttpClient.Builder().connectTimeout(2, TimeUnit.SECONDS).readTimeout(5, TimeUnit.SECONDS).retryOnConnectionFailure(false).build()
    private val song1 = Track("p:1", "First Light", "Synth", "Neon", 240_000L, null)
    private val song2 = Track("p:2", "Night Drive", "Synth", "Neon", 200_000L, null)

    @BeforeTest fun setUp() {
        dav = FakeDav()
        server = MockWebServer().apply { dispatcher = dav; start() }
    }

    @AfterTest fun tearDown() { server.shutdown() }

    private fun device() = HandoffSync(
        http = { http },
        endpoint = { HandoffSync.Endpoint(server.url("/dav/nekoplay-handoff.json").toString(), null) },
        backoffMs = { 20L },
    )

    private fun rec(id: String, name: String, t: Track, pos: Long, at: Long, playing: Boolean = false) =
        HandoffDevice(id, name, if (id == "pc") "desktop" else "android", t, pos, playing, at)

    private fun sync(d: HandoffSync, self: HandoffDevice?) = runBlocking { withContext(Dispatchers.IO) { d.sync(self) } }

    @Test
    fun pausedOnPcThenPhoneSeesNewerProgressAndBack() {
        val pc = device()
        val phone = device()
        // 电脑放到 1:30 暂停
        sync(pc, rec("pc", "PC", song1, 90_000L, at = 1_000L))
        // 手机打开：只恢复了旧曲目，没有新的播放活动（活动时间 500 < 1000），只读不写
        val seen = sync(phone, rec("phone", "Phone", song2, 10_000L, at = 500L))
        val fromPc = seen.devices["pc"]
        assertNotNull(fromPc)
        assertEquals(90_000L, fromPc.posMs)
        assertEquals("pc", CrossResume.pickCandidate("phone", seen.devices.values.toList(), emptySet(), "", 500L)?.id)
        // 手机第一次出现时会登记自己，但时间还是旧的，不会抢走电脑的续播提示
        assertEquals(500L, dav.stored()["phone"]?.updatedAt)

        // 手机续播并放到 2:00 后暂停：电脑那边再拉，能看到手机的新进度
        sync(phone, rec("phone", "Phone", song1, 120_000L, at = 2_000L))
        val back = sync(pc, rec("pc", "PC", song1, 90_000L, at = 1_000L))
        assertEquals(120_000L, back.devices["phone"]?.posMs)
        assertEquals("phone", CrossResume.pickCandidate("pc", back.devices.values.toList(), emptySet(), "", 1_000L)?.id)
        // 电脑这次没有新活动：没往服务器写，电脑那条还是 1:30
        assertEquals(90_000L, dav.stored()["pc"]?.posMs)
        assertEquals(1_000L, dav.stored()["pc"]?.updatedAt)
    }

    @Test
    fun syncWithoutActivityDoesNotWrite() {
        val pc = device()
        sync(pc, rec("pc", "PC", song1, 90_000L, at = 1_000L))
        val before = dav.puts.get()
        repeat(3) { assertTrue(!sync(pc, rec("pc", "PC", song1, 90_000L, at = 1_000L)).wrote) }
        assertEquals(before, dav.puts.get())
    }

    @Test
    fun offlineOrServerErrorNeverOverwritesRemote() {
        val pc = device()
        val phone = device()
        sync(pc, rec("pc", "PC", song1, 90_000L, at = 1_000L))
        val good = dav.body

        dav.down = true
        assertFailsWith<HandoffSync.SyncFailed> { sync(phone, rec("phone", "Phone", song2, 5_000L, at = 3_000L)) }
        dav.down = false
        dav.errorCode = 503
        assertFailsWith<HandoffSync.SyncFailed> { sync(phone, rec("phone", "Phone", song2, 5_000L, at = 3_000L)) }
        dav.errorCode = 0
        assertEquals(good, dav.body, "读失败时不能拿空记录覆盖远端")

        // 网络回来：重试一次就把手机写上，电脑那条还在
        sync(phone, rec("phone", "Phone", song2, 5_000L, at = 3_000L))
        assertEquals(setOf("pc", "phone"), dav.stored().keys)
        assertEquals(90_000L, dav.stored()["pc"]?.posMs)
    }

    @Test
    fun corruptRemoteFileIsNotReplaced() {
        dav.body = "{not json"
        assertFailsWith<HandoffSync.SyncFailed> { sync(device(), rec("pc", "PC", song1, 1L, at = 1L)) }
        assertEquals("{not json", dav.body)
    }

    @Test
    fun simultaneousWritesKeepBothDevicesWithEtag() = simultaneous(etags = true)

    @Test
    fun simultaneousWritesKeepBothDevicesWithoutEtag() = simultaneous(etags = false)

    private fun simultaneous(etags: Boolean) {
        dav.etags = etags
        val pc = device()
        val phone = device()
        sync(pc, rec("pc", "PC", song1, 10_000L, at = 1_000L))
        sync(phone, rec("phone", "Phone", song1, 20_000L, at = 1_100L))
        // 两台同时读到同一版再各自写
        dav.getGate = CountDownLatch(2)
        runBlocking {
            listOf(
                async(Dispatchers.IO) { pc.sync(rec("pc", "PC", song2, 30_000L, at = 5_000L, playing = true)) },
                async(Dispatchers.IO) { phone.sync(rec("phone", "Phone", song1, 40_000L, at = 5_100L)) },
            ).awaitAll()
        }
        dav.getGate = null
        // 没有 ETag 的服务器上，被盖掉的一方下次同步（哪怕没有新活动）会把自己补回去
        if (!etags) {
            sync(pc, rec("pc", "PC", song2, 30_000L, at = 5_000L, playing = true))
            sync(phone, rec("phone", "Phone", song1, 40_000L, at = 5_100L))
        }
        val got = dav.stored()
        assertEquals(30_000L, got["pc"]?.posMs, "电脑的进度被覆盖了")
        assertEquals(40_000L, got["phone"]?.posMs, "手机的进度被覆盖了")
        assertEquals(5_000L, got["pc"]?.updatedAt)
    }

    @Test
    fun olderRecordNeverReplacesNewerOne() {
        val phone = device()
        sync(phone, rec("phone", "Phone", song1, 60_000L, at = 9_000L))
        // 另一个装了同一 ID 的旧实例拿着更早的活动时间来写：不能把新的盖掉
        val stale = device()
        sync(stale, rec("phone", "Phone", song2, 1_000L, at = 4_000L))
        assertEquals(60_000L, dav.stored()["phone"]?.posMs)
    }

    @Test
    fun noCandidateWhenAlreadyAtSameSpot() {
        val list = listOf(rec("pc", "PC", song1, 90_000L, at = 1_000L))
        assertNull(CrossResume.pickCandidate("phone", list, emptySet(), "", 0L, localTrackId = "p:1", localPosMs = 91_000L))
        assertEquals("pc", CrossResume.pickCandidate("phone", list, emptySet(), "", 0L, localTrackId = "p:1", localPosMs = 30_000L)?.id)
    }

    @Test
    fun oldFilesWithoutSyncedAtStillDecode() {
        val old = """{"devices":[{"id":"pc","name":"PC","platform":"desktop","posMs":5,"playing":false,"updatedAt":7}]}"""
        assertEquals(7L, CrossResume.decodeStrict(old)?.get("pc")?.syncedAt)
        assertNull(CrossResume.decodeStrict("oops"))
    }
}
