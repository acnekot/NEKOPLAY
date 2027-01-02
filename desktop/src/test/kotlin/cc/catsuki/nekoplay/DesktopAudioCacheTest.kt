package cc.catsuki.nekoplay

import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okio.Buffer
import java.io.File
import java.nio.file.Files
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** 桌面端音频磁盘缓存测试：落盘命中、扩展名识别、LRU 淘汰、清空防回写与失败清理 */
class DesktopAudioCacheTest {
    private lateinit var root: File
    private lateinit var server: MockWebServer
    private val http = OkHttpClient()

    @BeforeTest fun setUp() {
        root = Files.createTempDirectory("neko-audio-cache-test").toFile()
        server = MockWebServer().apply { start() }
    }

    @AfterTest fun tearDown() {
        runCatching { server.shutdown() }
        runCatching { root.deleteRecursively() }
    }

    @Test fun fetchesCachesAndClearsAudioFiles() {
        val cache = DesktopAudioCache(root, maxBytes = 64 * 1024L, trimTargetBytes = 32 * 1024L, http = { http })
        val payload = ByteArray(1024) { (it % 251).toByte() }
        server.enqueue(MockResponse().setBody(Buffer().write(payload)).addHeader("Content-Type", "audio/flac"))

        val f = cache.fetchSync(server.url("/track/stream?id=1").toString(), "song:1:lossless")
        assertNotNull(f)
        assertTrue(f.name.endsWith(".flac"))
        assertTrue(cache.isCached("song:1:lossless"))
        assertEquals(1024L, cache.cacheBytes())
        assertEquals(f.absolutePath, cache.cachedFile("song:1:lossless")?.absolutePath)

        // HTTP 失败不留残余 .part 文件
        server.enqueue(MockResponse().setResponseCode(404))
        assertNull(cache.fetchSync(server.url("/missing.mp3").toString(), "song:2:standard"))
        assertFalse(cache.isCached("song:2:standard"))

        cache.clear()
        assertFalse(cache.isCached("song:1:lossless"))
        assertEquals(0L, cache.cacheBytes())
    }

    @Test fun evictsLeastRecentlyUsedWhenExceedingLimit() {
        val cache = DesktopAudioCache(root, maxBytes = 2500L, trimTargetBytes = 2000L, http = { http })
        val chunk = ByteArray(1000) { 7 }

        server.enqueue(MockResponse().setBody(Buffer().write(chunk)))
        val f1 = assertNotNull(cache.fetchSync(server.url("/a.mp3").toString(), "k1"))
        f1.setLastModified(1_000_000L)

        server.enqueue(MockResponse().setBody(Buffer().write(chunk)))
        val f2 = assertNotNull(cache.fetchSync(server.url("/b.mp3").toString(), "k2"))
        f2.setLastModified(2_000_000L)

        // 触发 k1 命中，刷新其最近使用时间，使其晚于 k2
        assertNotNull(cache.cachedFile("k1"))
        f2.setLastModified(1_000_000L)

        server.enqueue(MockResponse().setBody(Buffer().write(chunk)))
        assertNotNull(cache.fetchSync(server.url("/c.mp3").toString(), "k3"))

        // 总量 3000 > 2500，应优先淘汰最久未用的 k2，保留刚访问过的 k1 与新写入的 k3
        assertFalse(cache.isCached("k2"), "最久未访问的 k2 应被优先淘汰")
        assertTrue(cache.isCached("k1"), "刚命中的 k1 应保留")
        assertTrue(cache.isCached("k3"), "新写入的 k3 应保留")
        assertEquals(2000L, cache.cacheBytes())
    }

    @Test fun staleGenerationAfterClearDoesNotWriteBack() {
        val cache = DesktopAudioCache(root, maxBytes = 64 * 1024L, http = { http })
        cache.clear()
        server.enqueue(MockResponse().setBody(Buffer().write(ByteArray(512) { 1 })))
        // 传入清空前的旧代数 gen=0，应放弃写回
        assertNull(cache.fetchSync(server.url("/old.mp3").toString(), "k_old", gen = 0))
        assertFalse(cache.isCached("k_old"))
        assertEquals(0L, cache.cacheBytes())
    }
}
