package cc.catsuki.nekoplay

import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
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
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/** 断网：播放原地等、恢复后从原处接着放；下载等网络回来重来；后台保持跟着下载走 */
class NetWaitTest {
    private class FakeAudio : Audio {
        class Opened(val id: String, val at: Long, val play: Boolean)
        override var listener: Audio.Listener? = null
        val opened = CopyOnWriteArrayList<Opened>()
        override fun open(url: String?, cacheKey: String, startMs: Long, autoplay: Boolean, meta: Track) {
            opened += Opened(meta.id, startMs, autoplay); position = startMs; idle = false
        }
        override fun play() {}
        override fun pause() { isPlaying = false }
        override fun seek(ms: Long) { position = ms }
        @Volatile override var isPlaying = false
        @Volatile override var idle = true
        @Volatile override var position = 0L
        override val buffered = 0L
        override fun isCached(key: String) = false
        override fun cacheBytes() = 0L
        override fun clearCache() {}
        override var volume = 1f
        override fun applyFx(fx: Fx) {}
    }

    private val fake = FakeAudio()
    private val server = MockWebServer()
    private lateinit var real: PlatImpl
    /** 取地址的接口通不通 */
    @Volatile private var up = true

    @BeforeTest fun setUp() = runBlocking {
        TestEnv.init(); QueueSlots.reset()
        real = Plat.impl
        Plat.impl = object : PlatImpl by real { override val audio: Audio = fake }
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest) =
                if (up) MockResponse().setBody("ok") else MockResponse().setSocketPolicy(SocketPolicy.DISCONNECT_AFTER_REQUEST)
        }
        server.start()
        // 插件自己把网络错误换了说法：本体不能靠错误文字认
        Plugins.importAll(
            """
            // @id _netwait
            // @name 断网测试
            // @version 1.0.0
            // @permissions network, lan
            nk.register({
              async stream(id) {
                if (id.startsWith('gone')) return { error: '没有版权' };
                try { await nk.http({ url: '${server.url("/api")}' }); } catch (e) { throw new Error('暂时打不开'); }
                // 播放用假内核，不会真去打开；下载要真的能下
                const from = id.startsWith('d') ? '${server.url("/a")}' : 'http://audio.invalid';
                return { url: from + '/' + id + '.mp3', ext: 'mp3', kbps: 320, level: 'exhigh' };
              },
            });
            """.trimIndent(),
        )
        onNet(true)
        // 上一个测试存下的队列会在 Engine.init 时恢复并去打开，先清掉
        Store.init(); Store.saveQueue(emptyList(), 0, 0); Store.awaitWrites()
        withContext(Dispatchers.Main) { Store.init(); Engine.init(); Engine.error.value = null; Engine.notice.value = null }
    }

    @AfterTest fun tearDown() = runBlocking {
        onNet(true)
        withContext(Dispatchers.Main) { Engine.playList(listOf(Track("bye", "", "", "", 1000, null, src = "file:///nonexistent/bye.mp3")), 0); Engine.pause() }
        Plugins.delete("_netwait"); Plat.impl = real; server.shutdown()
    }

    private fun onNet(on: Boolean) = PluginLife.onNetwork(on, if (on) "wifi" else "none", if (on) "nw" else "")
    private fun song(id: String) = Track(Plugins.wrap("_netwait", id), "歌$id", "A", "Al", 200_000L, null)
    private suspend fun ui(block: () -> Unit) = withContext(Dispatchers.Main) { block() }
    private suspend fun opened(n: Int) = withTimeout(15_000) { while (fake.opened.size < n) delay(10) }
    private suspend fun until(what: String, cond: () -> Boolean) =
        try { withTimeout(15_000) { while (!cond()) delay(10) } } catch (e: Exception) { throw AssertionError("等不到：$what（${Engine.state.value.copy(queue = emptyList())}，${Engine.error.value}）", e) }

    /** 放到 [at] 时断了 */
    private suspend fun cutAt(at: Long, network: Boolean = true) {
        ui { fake.isPlaying = true; fake.position = at; fake.listener!!.onPlaying(true); Engine.pollPosition() }
        ui { fake.isPlaying = false; fake.idle = true; fake.listener!!.onError("CONNECTION_FAILED", network); fake.listener!!.onBuffering(false); fake.listener!!.onPlaying(false) }
    }

    @Test fun lostMidSongComesBackAtTheSamePlace() = runBlocking<Unit> {
        ui { Engine.playList(listOf(song("m1"), song("m2")), 0) }
        opened(1)
        val heard = Store.recentEntries.value.first()
        up = false; onNet(false)
        cutAt(83_000)
        val s = Engine.state.value
        assertEquals(0, s.index, "断网不跳歌"); assertTrue(s.loading && s.want, "要显示成正在等"); assertTrue(Engine.isBusy)
        assertNotNull(Engine.notice.value, "要告诉用户在等网络")
        delay(1_500)
        assertEquals(1, fake.opened.size, "没网时不会打开别的"); assertTrue(Engine.state.value.loading)
        up = true; onNet(true)
        opened(2)
        assertEquals(song("m1").id, fake.opened[1].id); assertEquals(83_000, fake.opened[1].at); assertTrue(fake.opened[1].play)
        assertEquals(heard, Store.recentEntries.value.first(), "接着放不算又听了一次")
        assertEquals(null, Engine.error.value)
    }

    @Test fun nextSongWaitsWhenItsAddressCannotBeFetched() = runBlocking<Unit> {
        ui { Engine.playList(listOf(song("n1"), song("n2")), 0) }
        opened(1)
        // 换到没取过地址的歌时接口不通，设备以为自己有网
        up = false
        SourcePlayback.forget(song("n2").id)
        ui { fake.listener!!.onEnded() }
        until("等网络") { NetWait.down("_netwait") && Engine.state.value.let { it.index == 1 && it.loading } && Engine.notice.value != null }
        up = true
        opened(2)
        assertEquals(song("n2").id, fake.opened[1].id); assertTrue(fake.opened[1].play)
    }

    @Test fun pausingWhileWaitingStaysPaused() = runBlocking<Unit> {
        ui { Engine.playList(listOf(song("p1"), song("p2")), 0) }
        opened(1)
        onNet(false); cutAt(40_000)
        ui { Engine.halt() }
        assertFalse(Engine.state.value.loading); assertFalse(Engine.isBusy)
        onNet(true); delay(800)
        assertEquals(1, fake.opened.size, "按了暂停，网络回来不能自己出声")
        ui { assertTrue(Engine.systemPlay(), "播放器里没有这首，要由 Engine 接手") }
        opened(2)
        assertEquals(40_000, fake.opened[1].at); assertTrue(fake.opened[1].play)
        // 停着的时候断网：不等、不跳歌
        ui { fake.listener!!.onPlaying(true); Engine.halt() }
        ui { fake.idle = true; fake.listener!!.onError("CONNECTION_FAILED", true) }
        delay(300)
        assertEquals(2, fake.opened.size); assertEquals(0, Engine.state.value.index); assertFalse(Engine.state.value.want)
    }

    @Test fun brokenSongStillSkipsAndMissingSongStillReports() = runBlocking<Unit> {
        ui { Engine.playList(listOf(song("b1"), song("b2"), song("gone")), 0) }
        opened(1)
        cutAt(10_000, network = false)
        opened(2)
        assertEquals(song("b2").id, fake.opened[1].id, "歌坏了照旧跳到下一首")
        ui { Engine.next() }
        until("说明放不了") { Engine.error.value?.startsWith("无法播放") == true }
        assertFalse(Engine.state.value.loading, "没有版权不是网络问题，不等")
    }

    @Test fun expiredAddressIsFetchedAgain() = runBlocking<Unit> {
        ui { Engine.playList(listOf(song("x1"), song("x2")), 0) }
        opened(1)
        val keep = Engine.staleMs
        try {
            Engine.staleMs = 200; delay(400)
            cutAt(90_000, network = false)
            opened(2)
            assertEquals(song("x1").id, fake.opened[1].id, "放久了地址失效：重新取，不跳歌"); assertEquals(90_000, fake.opened[1].at)
            Engine.staleMs = 60_000
            cutAt(90_000, network = false); opened(3)
            assertEquals(song("x2").id, fake.opened[2].id, "刚取的地址还是放不了，就是歌的问题")
        } finally { Engine.staleMs = keep }
    }

    @Test fun earlyEndWithoutNetworkIsNotTheEnd() = runBlocking<Unit> {
        ui { Engine.playList(listOf(song("e1"), song("e2")), 0) }
        opened(1)
        ui { fake.isPlaying = true; fake.position = 60_000; fake.listener!!.onPlaying(true); Engine.pollPosition() }
        onNet(false)
        ui { fake.isPlaying = false; fake.listener!!.onEnded() }
        assertEquals(0, Engine.state.value.index); assertTrue(Engine.state.value.loading)
        onNet(true); opened(2)
        assertEquals(60_000, fake.opened[1].at)
    }

    @Test fun retryKeepsItsPace() {
        val r = NetRetry(maxMs = 540_000)
        fun wait(now: Long, offline: Boolean = false, id: String = "a", pos: Long = 0) = assertIs<NetRetry.Step.Wait>(r.next(id, pos, offline, now))
        assertEquals(NetRetry.Step.Wait(1_000, true), wait(1_000))
        assertEquals(listOf(2_000L, 4_000L, 8_000L), listOf(2_000L, 4_000L, 8_000L).map { wait(it).ms })
        assertEquals(NetRetry.Step.Skip, r.next("a", 0, false, 20_000), "说是有网却一直打不开：先试试别的")
        assertFalse(wait(21_000, id = "b").first, "跳过去的那首也打不开，还是同一次断网")
        repeat(10) { wait(30_000L + it, id = "b") }
        assertEquals(NetRetry.MAX_WAIT_MS, wait(31_000, id = "b").ms)
        assertEquals(NetRetry.Step.GiveUp, r.next("b", 0, false, 541_000)); assertEquals(NetRetry.Step.GiveUp, r.next("b", 0, false, 542_000))
        assertTrue(wait(543_000, id = "b", pos = 60_000).first, "中间放出去一截：是新的一次")
        r.reset()
        repeat(12) { wait(600_000L + it, offline = true) }
        r.kicked()
        assertEquals(1_000, wait(700_000).ms, "网络刚回来从头算")
    }

    @Test fun downloadStartsOverAfterTheConnectionDrops() = runBlocking<Unit> {
        val t = song("d1"); val body = ByteArray(300_000) { it.toByte() }
        val asked = CopyOnWriteArrayList<String?>()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse = when {
                !request.path!!.endsWith(".mp3") -> MockResponse().setBody("ok")
                else -> {
                    val range = request.getHeader("Range"); asked += range
                    val from = range?.substringAfter('=')?.substringBefore('-')?.toInt() ?: 0
                    // 第一次断在一半；d2 那台服务器不认「从中间开始」，给的还是整首
                    if (asked.size == 1) MockResponse().setBody(Buffer().write(body)).setSocketPolicy(SocketPolicy.DISCONNECT_DURING_RESPONSE_BODY)
                    else if (from == 0 || "d2" in request.path!!) MockResponse().setBody(Buffer().write(body))
                    else MockResponse().setResponseCode(206).setHeader("Content-Range", "bytes $from-${body.size - 1}/${body.size}").setBody(Buffer().write(body, from, body.size - from))
                }
            }
        }
        try {
            Downloads.download(t, 1)
            withTimeout(5_000) { SyncHold.state.first { it?.transfer == true } }
            withTimeout(15_000) { Downloads.runOne(t, 1, Downloads.requestOf(t.id)!!) }
            assertEquals(2, asked.size); assertTrue(asked[1]!!.removePrefix("bytes=").removeSuffix("-").toInt() > 0, "从断开的地方接着下：$asked"); assertTrue(Downloads.failed.value.isEmpty(), "${Downloads.failed.value}")
            assertTrue(File(Downloads.items.value.first { it.track.id == t.id }.path).readBytes().contentEquals(body))
            withTimeout(5_000) { SyncHold.state.first { it == null } }
            asked.clear()
            val whole = song("d2")
            Downloads.download(whole, 1)
            withTimeout(15_000) { Downloads.runOne(whole, 1, Downloads.requestOf(whole.id)!!) }
            assertEquals(2, asked.size); assertTrue(File(Downloads.items.value.first { it.track.id == whole.id }.path).readBytes().contentEquals(body), "不能接的就从头，不拼出坏文件")
            Downloads.delete(whole.id)
            // 服务器明说没有：不用等
            val gone = song("gone")
            Downloads.download(gone, 1)
            withTimeout(900) { Downloads.runOne(gone, 1, Downloads.requestOf(gone.id)!!) }
            assertEquals("没有版权", Downloads.failed.value[gone.id]?.third)
        } finally { Downloads.cancelAll(); Downloads.clearFailed(); Downloads.delete(t.id) }
    }

    @Test fun pauseEndsEarlyWhenTheNetworkOrTheUserComesBack() = runBlocking<Unit> {
        suspend fun woken(before: () -> Unit, after: () -> Unit): Boolean {
            before()
            val w = async(Dispatchers.Default, CoroutineStart.UNDISPATCHED) { NetWait.pause(3_000) }
            after()
            return w.await()
        }
        try {
            assertTrue(woken({ onNet(false) }, { onNet(true) }))
            assertTrue(woken({ AppLife.foreground.value = false }, { AppLife.foreground.value = true }), "回到前台马上再试")
            assertTrue(woken({}, { PluginLife.onNetwork(true, "cellular", "n4") }), "换了网络马上再试")
            assertFalse(NetWait.pause(50))
        } finally { AppLife.foreground.value = true }
    }
}
