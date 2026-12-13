package cc.catsuki.nekoplay

import cc.catsuki.nekoplay.mix.MixEq
import cc.catsuki.nekoplay.mix.MixPair
import cc.catsuki.nekoplay.mix.MixPlanner
import cc.catsuki.nekoplay.mix.MixPreset
import cc.catsuki.nekoplay.mix.MixSet
import cc.catsuki.nekoplay.mix.MixStyle
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** 整单混音：预设导出再导入要一模一样；整单套用保留拖过的出入点；调性 / 速度判断 */
class MixSetTest {
    private fun t(n: Int) = Track("mixset-$n", "Song $n", "Artist $n", "Album", 180_000L + n, null)

    @Test fun exportParseRoundTrip() {
        TestEnv.init(); MixPlanner.load()
        val q = listOf(t(1), t(2), t(3))
        val custom = MixPair(MixStyle.of(MixPreset.SWAP, 16), 120_000, 4_000)
        MixPlanner.savePair(q[0].id, q[1].id, custom)
        MixPlanner.savePair(q[1].id, q[2].id, null)
        val p = MixSet.parse(MixSet.export("set", q).toString(2))
        assertEquals("set", p.name)
        assertEquals(q, p.tracks)
        assertEquals(custom, p.links[0])
        // 没单独设置的段写成导出时的默认风格
        assertEquals(MixPair(MixPlanner.style), p.links[1])
        // 换台设备：先清掉，再只导入过渡
        MixSet.resetAll(q)
        assertNull(MixPlanner.pair(q[0].id, q[1].id))
        MixSet.applyLinks(p)
        assertEquals(custom, MixPlanner.pair(q[0].id, q[1].id))
        MixSet.resetAll(q)
    }

    @Test fun applyAllKeepsCuePoints() {
        TestEnv.init(); MixPlanner.load()
        val q = listOf(t(4), t(5), t(6))
        MixPlanner.savePair(q[0].id, q[1].id, MixPair(MixStyle(), 90_000, 2_000))
        MixSet.applyAll(q, MixStyle.of(MixPreset.RISE))
        val a = MixPlanner.pair(q[0].id, q[1].id)!!
        assertEquals(MixPreset.RISE, a.style.preset); assertEquals(MixEq.SWAP, a.style.eq)
        assertEquals(90_000L, a.outStart); assertEquals(2_000L, a.inStart)
        assertEquals(MixPreset.RISE, MixPlanner.pair(q[1].id, q[2].id)!!.style.preset)
        MixSet.resetAll(q)
        assertTrue(MixSet.links(q).all { it == null })
    }

    @Test fun rejectsBadPresets() {
        assertFailsWith<IllegalArgumentException> { MixSet.parse("hello") }
        assertFailsWith<IllegalArgumentException> { MixSet.parse("""{"type":"nekoplay.mix","v":1,"tracks":[]}""") }
        assertFailsWith<IllegalArgumentException> { MixSet.parse("""{"type":"nekoplay.skin","tracks":[{"id":"a"}]}""") }
    }

    @Test fun keyAndTempo() {
        assertEquals(true, MixSet.keyOk("8A", "8A"))
        assertEquals(true, MixSet.keyOk("8A", "8B"))
        assertEquals(true, MixSet.keyOk("12B", "1B"))
        assertEquals(false, MixSet.keyOk("8A", "9B"))
        assertEquals(false, MixSet.keyOk("5B", "3A"))
        assertNull(MixSet.keyOk(null, "3A"))
        assertTrue(MixSet.tempoOk(5f)); assertTrue(!MixSet.tempoOk(9f)); assertTrue(!MixSet.tempoOk(null))
    }
}
