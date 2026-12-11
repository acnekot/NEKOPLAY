package cc.catsuki.nekoplay

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals

/** #94 曲目信息没有时长时，用播放内核读到的总时长补上（当前曲目 + 本地音乐列表） */
class DurationFillTest {
    @BeforeTest fun setUp() { TestEnv.init() }

    private class FakeAudio : Audio {
        override var listener: Audio.Listener? = null
        @Volatile var openedId: String? = null
        @Volatile var dur = 0L
        override fun open(url: String?, cacheKey: String, startMs: Long, autoplay: Boolean, meta: Track) { openedId = meta.id }
        override fun play() {}
        override fun pause() {}
        override fun seek(ms: Long) {}
        override val isPlaying = false
        override val idle get() = openedId == null
        override val position = 0L
        override val buffered = 0L
        override val duration get() = dur
        override fun isCached(key: String) = false
        override fun cacheBytes() = 0L
        override fun clearCache() {}
        override var volume = 1f
        override fun applyFx(fx: Fx) {}
    }

    @Test fun missingDurationIsFilledFromDecoder() = runBlocking {
        val real = Plat.impl
        val fake = FakeAudio()
        Plat.impl = object : PlatImpl by real { override val audio: Audio = fake }
        try {
            Store.init(); Engine.init()
            val noDur = Track("local:94", "10", "未知歌手", "Music", 0, null, src = "file:///nonexistent/10.mp3")
            val known = Track("local:95", "11", "未知歌手", "Music", 200_000, null, src = "file:///nonexistent/11.mp3")
            LocalMusic.list.value = listOf(noDur, known)

            withContext(Dispatchers.Main) { Engine.playList(listOf(noDur, known), 0) }
            withTimeout(5000) { while (fake.openedId != noDur.id || Engine.state.value.loading) delay(10) }

            // 内核还没读到时长：保持 0，不乱填
            withContext(Dispatchers.Main) { Engine.pollPosition() }
            assertEquals(0L, Engine.state.value.current?.durationMs)

            fake.dur = 187_000
            withContext(Dispatchers.Main) { Engine.pollPosition() }
            assertEquals(187_000L, Engine.state.value.current?.durationMs)
            assertEquals(200_000L, Engine.state.value.queue[1].durationMs, "已有时长的曲目不动")
            assertEquals(187_000L, LocalMusic.byId(noDur.id)?.durationMs, "本地音乐列表里也补上")

            // 已经有时长后，内核再报别的值也不覆盖
            fake.dur = 1
            withContext(Dispatchers.Main) { Engine.pollPosition() }
            assertEquals(187_000L, Engine.state.value.current?.durationMs)
        } finally {
            Plat.impl = real
            LocalMusic.list.value = emptyList()
        }
    }
}
