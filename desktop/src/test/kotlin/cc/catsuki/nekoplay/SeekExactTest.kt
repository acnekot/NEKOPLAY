package cc.catsuki.nekoplay

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** iOS 跳转后歌词和声音错开（#360） */
class SeekExactTest {
    @Test fun onlyFormatsWithoutTimeTableNeedExactTiming() {
        for (e in listOf("flac", "mp3", "aac", "FLAC")) assertTrue(SeekExact.estimated(e), e)
        for (e in listOf("m4a", "mp4", "wav", "", null)) assertFalse(SeekExact.estimated(e), "$e")
    }

    @Test fun seekStep() {
        // 已经是精确的，或者格式本身带时间表：照常跳
        assertEquals(SeekExact.Step.SEEK, SeekExact.onSeek(exact = true, ext = "flac", cached = false))
        assertEquals(SeekExact.Step.SEEK, SeekExact.onSeek(exact = false, ext = "m4a", cached = true))
        // 还没下完，或者这首不进缓存：先跳过去听着，准备好再换
        assertEquals(SeekExact.Step.SEEK_THEN_SWAP, SeekExact.onSeek(exact = false, ext = "flac", cached = false))
        // 已经下完：现在就换
        assertEquals(SeekExact.Step.SWAP, SeekExact.onSeek(exact = false, ext = "mp3", cached = true))
    }

    @Test fun reportsTargetUntilSeekFinishes() {
        val h = SeekHold()
        assertEquals(30_000, h.read(30_000, 0))
        val id = h.begin(120_000, now = 100)
        assertTrue(h.pending)
        // 系统还在报旧位置，或者刚换上新的一份报 0
        assertEquals(120_000, h.read(30_050, 150))
        assertEquals(120_000, h.read(0, 300))
        h.end(id)
        assertEquals(120_040, h.read(120_040, 400))
    }

    @Test fun onlyLastSeekCounts() {
        val h = SeekHold()
        val a = h.begin(60_000, 0)
        val b = h.begin(90_000, 50)
        // 前一次被后一次打断时系统也会回调一次「没跳完」
        h.end(a)
        assertEquals(90_000, h.read(10_000, 60))
        h.end(b)
        assertEquals(90_010, h.read(90_010, 80))
    }

    @Test fun letsGoWhenSystemNeverAnswersOrTrackChanges() {
        val h = SeekHold(maxMs = 8_000)
        h.begin(60_000, 0)
        assertEquals(60_000, h.read(1_000, 8_000))
        assertEquals(1_000, h.read(1_000, 8_001))
        val id = h.begin(70_000, 10_000)
        h.cancel()
        assertEquals(500, h.read(500, 10_001))
        h.end(id)
        assertEquals(700, h.read(700, 10_002))
    }
}
