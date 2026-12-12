package cc.catsuki.nekoplay

import cc.catsuki.nekoplay.mix.MixAnalysis
import cc.catsuki.nekoplay.mix.MixAudio
import cc.catsuki.nekoplay.mix.MixDeck
import cc.catsuki.nekoplay.mix.MixPair
import cc.catsuki.nekoplay.mix.MixPlanner
import cc.catsuki.nekoplay.mix.MixPreset
import cc.catsuki.nekoplay.mix.MixStyle
import cc.catsuki.nekoplay.mix.TrackAnalysis
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlin.math.abs
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** 两台模拟播放器（按真实时间走）拼成的 MixAudio：备好 → 过渡 → 中点交接 → 收尾，以及被打断的几种情况 */
class MixAudioTest {
    private class Deck : MixDeck {
        override var listener: Audio.Listener? = null
        var playing = false; var opened = false; var base = 0L; var at = 0.0; var rate = 1f
        var vol = 1f; var low = 0f; var hp = 0f; var leadNow = false; var gapless: Track? = null; var meta: Track? = null
        private fun now() = System.nanoTime() / 1e6
        override val position: Long get() = if (playing) base + ((now() - at) * rate).toLong() else base
        override fun open(url: String?, cacheKey: String, startMs: Long, autoplay: Boolean, meta: Track) {
            opened = true; base = startMs; at = now(); this.meta = meta; playing = autoplay; if (autoplay) listener?.onPlaying(true)
        }
        override fun clearOnline() { pause(); opened = false }
        override fun play() { if (!playing) { base = position; at = now(); playing = true; listener?.onPlaying(true) } }
        override fun pause() { if (playing) { base = position; playing = false; listener?.onPlaying(false) } }
        override fun seek(ms: Long) { base = ms; at = now() }
        override fun setRate(speed: Float, pitchLinked: Boolean) { base = position; at = now(); rate = speed }
        override val isPlaying get() = playing
        override val idle get() = !opened
        override val buffered = 0L
        override fun isCached(key: String) = false
        override fun cacheBytes() = 0L
        override fun clearCache() {}
        override var volume: Float get() = vol; set(v) { vol = v }
        override fun applyFx(fx: Fx) {}
        override fun queueNext(url: String?, cacheKey: String, meta: Track) { gapless = meta }
        override fun setMixFx(lowDb: Float, hpHz: Float, lpHz: Float) { low = lowDb; hp = hpHz }
        override fun setLead(lead: Boolean) { leadNow = lead }
    }

    private val t1 = Track("mixA", "A", "x", "", 10_000, null)
    private val t2 = Track("mixB", "B", "x", "", 10_000, null)
    private fun ana(bpm: Float) = TrackAnalysis(10_000, bpm, 0, 0, 0, 10_000, 46f, ByteArray(0), ByteArray(0), ByteArray(0), ByteArray(0))
    private val events = ArrayList<String>()
    private lateinit var a: Deck
    private lateinit var b: Deck
    private lateinit var mix: MixAudio

    @BeforeTest fun setUp() {
        TestEnv.init()
        MixPlanner.load()
        MixPlanner.enable(true)
        MixAnalysis.remember(t1.id, ana(120f)); MixAnalysis.remember(t2.id, ana(120f))
        // 等功率、一小节（120 BPM = 2 秒），上一首 3 秒处开始，下一首从 0.5 秒进
        MixPlanner.savePair(t1.id, t2.id, MixPair(MixStyle.of(MixPreset.FADE, 1), outStart = 3000, inStart = 500))
        a = Deck(); b = Deck()
        mix = MixAudio(arrayOf(a, b))
        mix.listener = object : Audio.Listener {
            override fun onPlaying(p: Boolean) { events += "playing $p" }
            override fun onBuffering(b: Boolean) {}
            override fun onAdvanced() { events += "advanced" }
            override fun onEnded() { events += "ended" }
            override fun onError(msg: String) { events += "error $msg" }
        }
    }
    @AfterTest fun tearDown() { MixPlanner.savePair(t1.id, t2.id, null); MixPlanner.enable(false) }

    private fun main(block: suspend () -> Unit) = runBlocking { withContext(Dispatchers.Main) { block() } }
    private suspend fun until(ms: Long, cond: () -> Boolean) { val end = System.currentTimeMillis() + ms; while (!cond() && System.currentTimeMillis() < end) delay(10); assertTrue(cond(), "timed out") }

    @Test fun crossfadeSwapsAtMidpointAndStopsTheOldDeck() = main {
        mix.open(null, "k1", 2000, true, t1)
        mix.queueNext("u2", "k2", t2)
        assertTrue(b.opened && !b.playing && b.base == 500L && b.vol == 0f, "next is ready on the other deck")
        until(2000) { b.playing }
        assertTrue(abs(a.position - 3000) < 120, "started at the cue point: ${a.position}")
        delay(500)
        // 等功率四分之一处：上一首 cos(π/8)≈0.92，下一首 sin(π/8)≈0.38
        assertTrue(a.vol in 0.8f..0.97f && b.vol in 0.25f..0.55f, "gains ${a.vol} ${b.vol}")
        assertFalse("advanced" in events)
        until(1200) { "advanced" in events }
        assertTrue(b.leadNow && !a.leadNow, "lead follows the new song")
        assertTrue(abs(mix.position - b.position) <= 1, "position follows the new deck")
        until(1500) { !a.opened }
        assertEquals(1f, b.vol)
        assertFalse(mix.transitioning)
        assertEquals(listOf("advanced"), events.filter { it != "playing true" })
    }

    @Test fun seekingBeforeTheSwapPutsTheNextSongBack() = main {
        mix.open(null, "k1", 2500, true, t1)
        mix.queueNext("u2", "k2", t2)
        until(1500) { b.playing }
        delay(200)
        mix.seek(1000)
        assertFalse(b.playing); assertEquals(500L, b.base); assertEquals(1f, a.vol); assertFalse(mix.transitioning)
        // 回到前面后再放到过渡点，还会再过渡一次
        until(2600) { b.playing }
        until(2500) { "advanced" in events }
    }

    @Test fun songEndingBeforeTheCueJumpsStraightIn() = main {
        mix.open(null, "k1", 9000, true, t1)
        mix.queueNext("u2", "k2", t2)
        a.listener?.onEnded()
        assertTrue(b.playing && b.leadNow && b.vol == 1f)
        assertEquals(listOf("advanced"), events.filter { it.startsWith("adv") || it == "ended" })
    }

    @Test fun mixOffFallsBackToGapless() = main {
        MixPlanner.enable(false)
        mix.open(null, "k1", 0, true, t1)
        mix.queueNext("u2", "k2", t2)
        assertEquals(t2, a.gapless); assertFalse(b.opened)
    }

    @Test fun planUsesBarsAndBeatGrid() {
        val oa = TrackAnalysis(200_000, 128f, 120, 0, 0, 196_000, 46f, ByteArray(0), ByteArray(0), ByteArray(0), ByteArray(0))
        val ia = TrackAnalysis(180_000, 126f, 250, 0, 900, 180_000, 46f, ByteArray(0), ByteArray(0), ByteArray(0), ByteArray(0))
        val p = MixPlanner.compute(oa, ia, 200_000, null, MixStyle(MixPreset.AUTO, bars = 8))
        val bar = 4 * 60_000f / 128
        assertEquals((8 * bar).toLong(), p.lenMs)
        // 起点落在小节线上，且过渡在声音结束前做完
        assertTrue(abs(((p.outStart - 120) % bar) ) < 2 || abs(((p.outStart - 120) % bar) - bar) < 2, "on a bar: ${p.outStart}")
        assertTrue(p.outStart + p.lenMs <= 196_000)
        assertTrue(p.inStart >= 900 && p.locked && abs(p.rateIn - 128f / 126f) < 1e-4)
        // 速度差太多：不对齐、不改速、用等功率
        val far = MixPlanner.compute(oa, TrackAnalysis(180_000, 90f, 0, 0, 0, 180_000, 46f, ByteArray(0), ByteArray(0), ByteArray(0), ByteArray(0)), 200_000, null, MixStyle())
        assertFalse(far.locked); assertEquals(1f, far.rateIn)
    }
}
