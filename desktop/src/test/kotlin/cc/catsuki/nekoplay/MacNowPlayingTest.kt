package cc.catsuki.nekoplay

import com.sun.jna.Callback
import com.sun.jna.Function
import com.sun.jna.Memory
import com.sun.jna.Pointer
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** macOS 控制中心「正在播放」：要发布的状态、什么时候重发、封面 block 的内存布局（纯逻辑，不碰 MediaPlayer） */
class MacNowPlayingTest {
    private fun t(id: String, dur: Long = 200_000, cover: String? = "https://example.com/a.jpg") = Track(id, "歌$id", "歌手", "专辑", dur, cover)

    @Test fun infoFollowsCurrentTrack() {
        assertNull(MacNowPlaying.infoOf(PlayState(), 0))
        val st = PlayState(queue = listOf(t("1"), t("2")), index = 0, playing = true)
        val i = assertNotNull(MacNowPlaying.infoOf(st, 12_345))
        assertEquals("歌1", i.title)
        assertEquals(200_000, i.durationMs)
        assertEquals(12_345, i.positionMs)
        assertTrue(i.playing)
        assertTrue(i.canNext)
        assertTrue(i.canPrev)
    }

    @Test fun loadingIsNotPlayingAndSingleTrackCanOnlyRestart() {
        val st = PlayState(queue = listOf(t("1")), index = 0, playing = true, loading = true)
        val i = assertNotNull(MacNowPlaying.infoOf(st, 1_000))
        assertFalse(i.playing)
        assertFalse(i.canNext)
        assertFalse(i.canPrev)
        assertTrue(assertNotNull(MacNowPlaying.infoOf(st.copy(loading = false), 5_000)).canPrev)
        assertTrue(assertNotNull(MacNowPlaying.infoOf(st.copy(fm = true), 0)).canNext)
    }

    @Test fun unknownRemotePositionIsNotPublished() {
        val st = PlayState(queue = listOf(t("1")), index = 0, playing = true)
        assertEquals(0, assertNotNull(MacNowPlaying.infoOf(st, 99_000, posKnown = false)).positionMs)
        assertEquals(200_000, assertNotNull(MacNowPlaying.infoOf(st, 999_000)).positionMs)
    }

    @Test fun pushesOnChangeOrSeekOnly() {
        val st = PlayState(queue = listOf(t("1"), t("2")), index = 0, playing = true)
        val a = assertNotNull(MacNowPlaying.infoOf(st, 10_000))
        assertTrue(MacNowPlaying.needsPush(null, a, 0, 0))
        // 正常往前走：系统自己按速率推算，不用重发
        assertFalse(MacNowPlaying.needsPush(a, a.copy(positionMs = 11_000), 0, 1_000))
        // 拖了进度
        assertTrue(MacNowPlaying.needsPush(a, a.copy(positionMs = 60_000), 0, 1_000))
        // 暂停、换歌
        assertTrue(MacNowPlaying.needsPush(a, a.copy(playing = false), 0, 0))
        assertTrue(MacNowPlaying.needsPush(a, assertNotNull(MacNowPlaying.infoOf(st.copy(index = 1), 0)), 0, 0))
        // 暂停中位置不动
        val p = a.copy(playing = false)
        assertFalse(MacNowPlaying.needsPush(p, p, 0, 5_000))
    }

    private interface Sum : Callback { fun invoke(block: Pointer?, w: Double, h: Double): Pointer? }

    @Test fun globalBlockLayout() {
        var got = 0.0 to 0.0
        val fn = object : Sum { override fun invoke(block: Pointer?, w: Double, h: Double): Pointer? { got = w to h; return block } }
        val isa = Memory(8)
        val b = MacNowPlaying.globalBlock(isa, fn, "@24@?0{CGSize=dd}8")
        assertEquals(isa, b.getPointer(0))
        assertEquals((1 shl 28) or (1 shl 30), b.getInt(8))
        val desc = b.getPointer(24)
        assertEquals(32L, desc.getLong(8))
        assertEquals("@24@?0{CGSize=dd}8", desc.getPointer(16).getString(0, "US-ASCII"))
        // 照 block 的调用方式调 invoke：(block, CGSize) —— CGSize 两个 double 与两个 double 参数同样传
        val r = Function.getFunction(b.getPointer(16)).invokePointer(arrayOf(b, 600.0, 400.0))
        assertEquals(600.0 to 400.0, got)
        assertEquals(Pointer.nativeValue(b), Pointer.nativeValue(r))
    }

    @Test fun attachIsNoOpOffMac() {
        if (MacObjC.isMac) return
        MacNowPlaying.attach()()
    }
}
