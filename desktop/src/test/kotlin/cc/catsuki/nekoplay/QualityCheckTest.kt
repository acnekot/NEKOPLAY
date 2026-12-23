package cc.catsuki.nekoplay

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** 切音质：只认同档缓存、拿不到时提醒回退到哪一档、流量音质 / 本地文件说明为什么没变 */
class QualityCheckTest {
    private class FakeAudio(private val cached: Set<String> = emptySet()) : Audio {
        override var listener: Audio.Listener? = null
        val opened = java.util.concurrent.CopyOnWriteArrayList<String>()
        override fun open(url: String?, cacheKey: String, startMs: Long, autoplay: Boolean, meta: Track) { opened += cacheKey }
        override fun play() {}
        override fun pause() {}
        override fun seek(ms: Long) {}
        override val isPlaying = false
        override val idle = true
        override val position = 0L
        override val buffered = 0L
        override fun isCached(key: String) = key in cached
        override fun cacheBytes() = 0L
        override fun clearCache() {}
        override var volume = 1f
        override fun applyFx(fx: Fx) {}
    }

    @Test fun fallbackMessageOnlyWhenLower() {
        val keep = I18n.active
        try {
            I18n.set(I18n.ZH_CN)
            assertEquals("音质已回退：无损 → 极高", QualityCheck.message(AudioQuality.LOSSLESS, AudioQuality.EXHIGH))
            assertEquals("音质已回退：Hi-Res → 无损", QualityCheck.message(AudioQuality.HIRES, AudioQuality.LOSSLESS))
            assertNull(QualityCheck.message(AudioQuality.LOSSLESS, AudioQuality.LOSSLESS))
            assertNull(QualityCheck.message(AudioQuality.LOSSLESS, AudioQuality.HIRES), "拿到的比选的还高不用提醒")
            assertNull(QualityCheck.message(AudioQuality.LOSSLESS, null), "认不出档位的在线歌不乱报")
            assertEquals("本地文件，音质不能切换", QualityCheck.message(AudioQuality.LOSSLESS, AudioQuality.EXHIGH, QualityCheck.Kind.LOCAL))
            assertNull(QualityCheck.message(AudioQuality.LOSSLESS, AudioQuality.LOSSLESS, QualityCheck.Kind.DOWNLOADED))
            assertEquals("正在用流量，按流量音质播放：极高", QualityCheck.cellMessage(AudioQuality.EXHIGH))
            I18n.set(I18n.EN)
            assertEquals("Quality fell back: Lossless → Very High", QualityCheck.message(AudioQuality.LOSSLESS, AudioQuality.EXHIGH))
        } finally { I18n.set(keep) }
    }

    @Test fun manualSwitchOnlyUsesSameLevelCache() {
        val a = FakeAudio(setOf("42_lossless"))
        // 平时播放：选极高也能用已缓存的无损（省流量）
        assertEquals("lossless", EngineCache.cachedLevel("42", AudioQuality.EXHIGH, a, null)?.first)
        // 手动切到极高：不能再命中无损缓存，不然看起来切不动
        assertNull(EngineCache.exactLevel("42", AudioQuality.EXHIGH, a, null))
        assertEquals("lossless", EngineCache.exactLevel("42", AudioQuality.LOSSLESS, a, null)?.first)
    }

    @Test fun engineExplainsWhyQualityDidNotChange() = runBlocking {
        val real = Plat.impl
        val keep = I18n.active
        var metered = false
        val fake = FakeAudio()
        Plat.impl = object : PlatImpl by real {
            override val audio: Audio = fake
            override fun metered() = metered
        }
        try {
            I18n.set(I18n.ZH_CN)
            Store.init(); Engine.init()
            val t = Track("loc-q", "T", "A", "Al", 1000, null, src = "file:///nonexistent/q.mp3")
            suspend fun waitOpened(n: Int) = withTimeout(5000) { while (fake.opened.size < n) kotlinx.coroutines.delay(10) }
            suspend fun waitNotice() = withTimeout(5000) { while (Engine.notice.value == null) kotlinx.coroutines.delay(10) }
            withContext(Dispatchers.Main) { Engine.notice.value = null; Engine.changeCellQuality(-1); Engine.prepare(listOf(t), 0, 0) }
            // init 可能先恢复了别的测试留下的队列，按 prepare 之后的次数算
            withTimeout(5000) { while (Engine.state.value.loading || fake.opened.lastOrNull() == null) kotlinx.coroutines.delay(10) }
            val base = fake.opened.size

            // 本地文件：重载后说明音质不能切换
            withContext(Dispatchers.Main) { Engine.changeQuality(AudioQuality.HIRES) }
            waitOpened(base + 1); waitNotice()
            assertEquals("本地文件，音质不能切换", Engine.notice.value)

            // 用着流量又设了流量音质：不重载，直接说按流量音质播放
            metered = true
            withContext(Dispatchers.Main) { Engine.notice.value = null; Engine.qualityCell = AudioQuality.EXHIGH; Engine.changeQuality(AudioQuality.LOSSLESS) }
            assertEquals("正在用流量，按流量音质播放：极高", Engine.notice.value)
            kotlinx.coroutines.delay(200)
            assertEquals(base + 1, fake.opened.size, "实际档位没变，不该重新打开")
        } finally {
            withContext(Dispatchers.Main) { Engine.qualityCell = -1; Engine.notice.value = null }
            Plat.impl = real
            I18n.set(keep)
        }
    }
}
