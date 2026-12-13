package cc.catsuki.nekoplay

import cc.catsuki.nekoplay.mix.MixCurves
import cc.catsuki.nekoplay.mix.MixFilter
import cc.catsuki.nekoplay.mix.MixLines
import cc.catsuki.nekoplay.mix.MixPreset
import cc.catsuki.nekoplay.mix.MixStyle
import org.json.JSONObject
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** 手动拉曲线：取样出来的点和原曲线贴得上、拖点有边界、存取一致、播放真的按拉过的点算 */
class MixCustomTest {
    private val base = MixStyle.of(MixPreset.SWAP, 16)

    @Test fun sampleFollowsShape() {
        for (id in MixLines.ALL) {
            val s = if (id == MixLines.FILTER) base.copy(filter = MixFilter.RISE) else base
            val l = MixLines.sample(s, id)
            assertTrue(l.pts.size in 2..8, "id $id has ${l.pts.size} points")
            assertEquals(0f, l.pts.first().t); assertEquals(1f, l.pts.last().t)
            for (k in 0..100) {
                val t = k / 100f
                val want = MixLines.value(MixCurves.frame(s, t), id)
                assertTrue(abs(l.at(t) - want) < 0.06f, "id $id at $t: ${l.at(t)} vs $want")
            }
        }
    }

    @Test fun moveClampsAndMarksCustom() {
        val pts = MixLines.line(base, MixLines.OUT_VOL).pts
        val first = MixLines.move(base, MixLines.OUT_VOL, 0, 0.5f, 2f)
        assertEquals(MixPreset.CUSTOM, first.preset)
        val p0 = MixLines.line(first, MixLines.OUT_VOL).pts[0]
        assertEquals(0f, p0.t); assertEquals(1f, p0.v)
        if (pts.size > 2) {
            val mid = MixLines.move(base, MixLines.OUT_VOL, 1, 5f, 0.3f)
            val q = MixLines.line(mid, MixLines.OUT_VOL).pts
            assertTrue(q[1].t < q[2].t, "middle point must stay left of its right neighbour")
        }
        // 只动了一条线，别的线照旧按类型算
        assertNull(first.curves?.lines?.get(MixLines.IN_VOL))
        assertNull(MixLines.reset(first, MixLines.VOL).curves)
    }

    @Test fun jsonRoundTrip() {
        val s = MixLines.move(MixLines.move(base, MixLines.IN_BASS, 0, 0f, 0.4f), MixLines.OUT_VOL, 0, 0f, 0.8f)
        val back = MixStyle.from(JSONObject(s.json().toString()))
        assertEquals(s.curves?.lines?.keys, back?.curves?.lines?.keys)
        assertEquals(0.4f, back!!.curves!!.lines[MixLines.IN_BASS]!!.pts[0].v, 0.001f)
        // 没拉过的风格不写曲线字段，旧版本也读得了
        assertTrue(!base.json().has("c"))
    }

    @Test fun playbackUsesPoints() {
        val s = MixLines.move(base, MixLines.OUT_VOL, 0, 0f, 0.25f)
        assertEquals(0.25f, MixCurves.frame(s, 0f).outGain, 0.001f)
        val bass = MixLines.move(base, MixLines.IN_BASS, 0, 0f, 1f)
        assertEquals(0f, MixCurves.frame(bass, 0f).inLow, 0.001f)
        // 没开滤波时拉滤波线不起作用
        val f = MixLines.move(base, MixLines.FILTER, 0, 0f, 1f)
        assertEquals(0f, MixCurves.frame(f, 0f).outHp)
        val rise = MixLines.move(base.copy(filter = MixFilter.RISE), MixLines.FILTER, 0, 0f, 1f)
        assertTrue(MixCurves.frame(rise, 0f).outHp > 1000f)
    }
}
