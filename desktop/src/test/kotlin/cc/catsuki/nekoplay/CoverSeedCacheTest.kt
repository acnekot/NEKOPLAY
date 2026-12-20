package cc.catsuki.nekoplay

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okio.Buffer
import org.jetbrains.skia.EncodedImageFormat
import org.jetbrains.skia.Surface
import java.net.InetAddress
import java.util.concurrent.TimeUnit
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class CoverSeedCacheTest {
    @Test fun sharedLoadAndSeparateAlgorithms() = runBlocking {
        val cache = CoverSeedCache(2)
        var calls = 0
        val result = List(8) { async { cache.get("a", 0) { calls++; delay(10); 42 } } }.awaitAll()
        assertEquals(List(8) { 42 }, result)
        assertEquals(1, calls)
        assertEquals(43, cache.get("a", 1) { 43 })
        assertEquals(42, cache.get("a", 0) { error("cache miss") })
        assertEquals(44, cache.get("b", 0) { 44 })
        assertEquals(45, cache.get("a", 1) { 45 })
    }

    @Test fun unrelatedCoversWithTheSameHashCanLoadTogether() = runBlocking {
        val cache = CoverSeedCache(2)
        val blocked = CompletableDeferred<Unit>()
        val first = async(start = CoroutineStart.UNDISPATCHED) { cache.get("Aa", 0) { blocked.await(); 1 } }
        val second = async(start = CoroutineStart.UNDISPATCHED) { cache.get("BB", 0) { 2 } }
        try {
            assertEquals("Aa".hashCode(), "BB".hashCode())
            assertEquals(2, withTimeoutOrNull(3000) { second.await() }, "一个慢封面不应阻塞另一张封面")
        } finally { blocked.complete(Unit) }
        assertEquals(1, first.await())
        assertEquals(2, second.await())
    }

    @Test fun aClosedPageDoesNotCancelAnotherPagesColorRequest() = runBlocking {
        val cache = CoverSeedCache(2)
        val entered = CompletableDeferred<Unit>()
        val resume = CompletableDeferred<Unit>()
        val player = async { cache.get("song", 0) { entered.complete(Unit); resume.await(); 53 } }
        entered.await()
        val comments = async(start = CoroutineStart.UNDISPATCHED) { cache.get("song", 0) { error("重复取色") } }
        player.cancelAndJoin()
        resume.complete(Unit)
        assertEquals(53, comments.await())
    }

    private fun artwork(width: Int, height: Int) = Surface.makeRasterN32Premul(width, height).use { surface ->
        surface.canvas.clear(0xff2255dd.toInt())
        surface.makeImageSnapshot().use { it.encodeToData(EncodedImageFormat.PNG)!!.use { data -> data.bytes } }
    }

    @Test fun aBackgroundPreviewCanDecodeBytesWithoutTheCacheDirectory() = runBlocking {
        TestEnv.init()
        val previous = Plat.impl
        try {
            Plat.impl = object : PlatImpl by previous {
                override val cacheDir: java.io.File get() = error("预览图片不应写临时文件")
            }
            val preview = Bg.decodeBytes(artwork(32, 16))
            assertEquals(32, preview.width)
            assertEquals(16, preview.height)
            val strip = assertNotNull(Plat.impl.decodeImage(artwork(256, 1), 64))
            assertEquals(64, strip.width)
            assertEquals(1, strip.height)
        } finally { Plat.impl = previous }
    }

    @Test fun usesSourceThumbnailAndHeadersAndCachesOnlySuccessfulColors() = runBlocking {
        TestEnv.init()
        val before = MediaHeaders.override
        val server = MockWebServer()
        server.start(InetAddress.getByName("127.0.0.1"), 0)
        try {
            val url = server.url("/covers/large/sky.png").newBuilder().host("127.0.0.1").build()
            val art = artwork(24, 24)
            MediaHeaders.override = listOf(MediaHeaders.Rule(listOf(url.host), mapOf("Referer" to "https://music.example/"),
                MediaHeaders.Image("/large/", "/{s}/", null, null, listOf(80, 160, 256), true)))
            server.enqueue(MockResponse().setResponseCode(503))
            server.enqueue(MockResponse().setBody(Buffer().write(art)))
            assertNull(Monet.fromCover(url.toString()))
            val first = assertNotNull(server.takeRequest(3, TimeUnit.SECONDS))
            assertEquals("/covers/80/sky.png", first.path)
            assertEquals("https://music.example/", first.getHeader("Referer"))
            val color = assertNotNull(Monet.fromCover(url.toString()))
            assertEquals(color, Monet.fromCover(url.toString()))
            assertEquals(2, server.requestCount)
        } finally {
            MediaHeaders.override = before
            server.shutdown()
        }
    }

    @Test fun sharedFailureCanBeRetriedWithoutSerialRequests() = runBlocking {
        val cache = CoverSeedCache(2)
        val blocked = CompletableDeferred<Unit>()
        var calls = 0
        val requests = List(6) {
            async(start = CoroutineStart.UNDISPATCHED) { cache.get("retry", 0) { calls++; blocked.await(); null } }
        }
        blocked.complete(Unit)
        assertEquals(List<Int?>(6) { null }, requests.awaitAll())
        assertEquals(1, calls)
        assertEquals(14, cache.get("retry", 0) { 14 })
    }

    @Test fun retryAfterFailure() = runBlocking {
        val cache = CoverSeedCache(2)
        assertNull(cache.get("a", 0) { null })
        assertEquals(12, cache.get("a", 0) { 12 })
    }
}
