package cc.catsuki.nekoplay

import kotlinx.coroutines.runBlocking
import java.io.File
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** 尝鲜功能：动态封面的取地址、下载和缓存（放视频要在手机上看） */
class MotionCoverTest {
    private lateinit var src: JsSource
    private val got = ArrayList<String>()

    private fun plugin() = """
        // @id _motion_src
        // @name 测试音乐
        // @type source
        // @version 1.0.0
        // @api 4
        // @permissions storage
        nk.register({
          async dynamicCover(id) {
            nk.store.set('asked', (nk.store.get('asked') || 0) + 1);
            return id === 'none' ? null : { url: (id === 'plain' ? 'http' : 'https') + '://v.example.com/' + id + '.mp4' };
          },
        });
    """.trimIndent()

    @BeforeTest fun init() {
        TestEnv.init(); MotionCovers.clear()
        MotionCovers.fetch = { got += it; if (it.endsWith("bad.mp4")) throw SourceError("断网", ErrCode.NETWORK); ByteArray(100) { 7 } }
        runBlocking { src = Plugins.importAll(plugin()) }
        PluginExtV4.writeStore(src.id, "asked", null) // 存储按插件 id 留着，上一个用例的次数要清掉
    }

    @AfterTest fun reset() {
        MotionCovers.useRealFetch(); MotionCovers.clear()
        runBlocking { Plugins.delete(src.id) }
    }

    private fun id(raw: String) = "@${src.id}:$raw"
    private fun asked() = PluginExtV4.readStoreFloat(src.id, "asked").toInt()

    @Test fun downloadedOnceThenReused() = runBlocking {
        val f = assertNotNull(MotionCovers.file(id("a")))
        assertContentEquals(ByteArray(100) { 7 }, f.readBytes())
        assertEquals(f, MotionCovers.file(id("a")))
        assertEquals(listOf("https://v.example.com/a.mp4"), got); assertEquals(1, asked())
        assertEquals(listOf(f.name), f.parentFile.list()!!.toList(), "不留半截文件")
    }

    @Test fun songsWithoutOneAreAskedOnce() = runBlocking {
        repeat(2) { assertNull(MotionCovers.file(id("none"))) }
        assertEquals(1, asked())
        assertNull(MotionCovers.file(id("plain")), "只收 https")
        assertTrue(got.isEmpty())
        repeat(2) { assertTrue(runCatching { MotionCovers.file(id("bad")) }.isFailure) }
        assertEquals(2, got.size, "网络出错下次再试")
        assertNull(MotionCovers.file("local:x"))
    }

    @Test fun oldestGoFirstWhenFull() {
        runBlocking { listOf("a", "b", "c").forEach { MotionCovers.file(id(it)) } }
        val dir = File(Plat.impl.cacheDir, "motion")
        val names = listOf("a", "b", "c").map { Hash.md5(id(it)) + ".mp4" }
        names.forEachIndexed { i, n -> File(dir, n).setLastModified(1_000_000L * (i + 1)) }
        MotionCovers.trim(File(dir, names[2]), max = 200)
        assertEquals(setOf(names[1], names[2]), dir.list()!!.toSet())
    }

    @Test fun notOfferedOnDesktop() {
        assertFalse(Plat.impl.supportsLoopVideo)
        assertFalse(Labs.list.any { it.id == MotionCovers.LAB })
    }
}
