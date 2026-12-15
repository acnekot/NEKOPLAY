package cc.catsuki.nekoplay

import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** 选择歌手弹窗的头像缓存：同一位歌手只请求一次、记到磁盘、取不到时给空串（显示占位头像） */
class ArtistPicsTest {
    private val calls = AtomicInteger()
    private var clock = 1_000_000L

    @BeforeTest fun setUp() {
        TestEnv.init(); ArtistPics.reset(); calls.set(0)
        ArtistPics.now = { clock }
        ArtistPics.fetch = { id ->
            calls.incrementAndGet(); delay(50)
            when {
                id.endsWith(":boom") -> throw SourceError("网络错误")
                id.endsWith(":none") -> null
                else -> "https://img.example/$id.jpg"
            }
        }
    }
    @AfterTest fun tearDown() { ArtistPics.max = 400; ArtistPics.reset() }

    @Test fun concurrentCallsFetchOnce() = runBlocking {
        val r = (1..5).map { async { ArtistPics.get("@t:1") } }.awaitAll()
        assertEquals(List(5) { "https://img.example/@t:1.jpg" }, r)
        assertEquals(1, calls.get())
        assertEquals("https://img.example/@t:1.jpg", ArtistPics.peek("@t:1"))
    }

    @Test fun savedToDiskSurvivesRestart() = runBlocking {
        ArtistPics.get("@t:2")
        ArtistPics.forgetMemory()
        assertEquals("https://img.example/@t:2.jpg", ArtistPics.peek("@t:2"))
        ArtistPics.get("@t:2")
        assertEquals(1, calls.get())
    }

    @Test fun noPicIsRememberedForADay() = runBlocking {
        assertEquals("", ArtistPics.get("@t:none"))
        assertEquals("", ArtistPics.get("@t:none"))
        assertEquals(1, calls.get())
        clock += 25 * 3600_000L
        assertNull(ArtistPics.peek("@t:none"))
        ArtistPics.get("@t:none")
        assertEquals(2, calls.get())
    }

    @Test fun failureIsNotSavedAndRetriedLater() = runBlocking {
        assertEquals("", ArtistPics.get("@t:boom"))
        assertEquals("", ArtistPics.get("@t:boom"))
        assertEquals(1, calls.get())
        ArtistPics.forgetMemory()
        assertNull(ArtistPics.peek("@t:boom"))
        clock += 11 * 60_000L
        ArtistPics.get("@t:boom")
        assertEquals(2, calls.get())
    }

    @Test fun localArtistsAreNotFetched() = runBlocking {
        assertEquals("", ArtistPics.get(""))
        assertEquals("", ArtistPics.get("local:singer"))
        assertEquals(0, calls.get())
    }

    @Test fun notedPicNeedsNoRequest() = runBlocking {
        ArtistPics.note("@t:3", "https://img.example/known.jpg")
        assertEquals("https://img.example/known.jpg", ArtistPics.get("@t:3"))
        assertEquals(0, calls.get())
    }

    @Test fun diskKeepsNewestEntries() = runBlocking {
        ArtistPics.max = 3
        for (i in 1..5) { clock += 1000; ArtistPics.get("@t:cap$i") }
        ArtistPics.forgetMemory()
        assertNull(ArtistPics.peek("@t:cap1")); assertNull(ArtistPics.peek("@t:cap2"))
        assertEquals("https://img.example/@t:cap5.jpg", ArtistPics.peek("@t:cap5"))
        assertEquals("https://img.example/@t:cap3.jpg", ArtistPics.peek("@t:cap3"))
    }
}
