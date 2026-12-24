package cc.catsuki.nekoplay

import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** 四种队列共用的那套操作（QueueKit.kt、DragSort.kt）里不用画界面的部分 */
class QueueKitTest {
    private var keep = PlayState()
    private fun t(id: String) = Track(id, "歌 $id", "歌手", "专辑", 180_000, null)
    private val q = "abcdef".map { t(it.toString()) }
    private fun ids() = Engine.state.value.queue.joinToString("") { it.id }

    @BeforeTest fun setUp() { TestEnv.init(); keep = Engine.state.value; EngineHistory.clear(); Undo.settle() }
    @AfterTest fun tearDown() { Undo.settle(); Engine.state.value = keep; EngineHistory.clear() }

    @Test fun moveKeepsTheSongThatIsPlaying() {
        for (index in q.indices) for (from in q.indices) for (to in q.indices) {
            Engine.state.value = PlayState(q, index, queueGen = 3)
            val moved = Engine.moveInQueue(q, from, to)
            assertEquals(from != to, moved)
            assertEquals(q[index].id, Engine.state.value.current?.id, "第 $index 首在放，$from → $to")
            assertEquals(q[from].id, Engine.state.value.queue[to].id)
        }
        Engine.state.value = PlayState(q, 0)
        assertFalse(Engine.moveInQueue(q.toList().reversed(), 1, 2), "界面上看到的已经不是这份队列")
        assertFalse(Engine.moveInQueue(q, 1, 9))
        assertEquals("abcdef", ids())
    }

    @Test fun removeCanBeUndone() {
        Engine.state.value = PlayState(q, 2, queueGen = 5)
        EngineHistory.push(4)
        removeFromQueue(3, q[3])
        assertEquals("abcef", ids())
        assertEquals("已移出队列", assertNotNull(Undo.pending.value).text)
        // 撤销前又切到了下一首：还放回原来的位置，正在放的不变
        Engine.state.value = Engine.state.value.copy(index = 3)
        Undo.undo()
        assertEquals("abcdef", ids()); assertEquals("e", Engine.state.value.current?.id)
        assertEquals(4, EngineHistory.popValid(6, 0), "随机播放的「上一首」还指着原来那首")

        // 移前面的歌
        Engine.state.value = PlayState(q, 2, queueGen = 5)
        removeFromQueue(0, q[0]); assertEquals("c", Engine.state.value.current?.id)
        Undo.undo(); assertEquals("abcdef", ids()); assertEquals(2, Engine.state.value.index)
        // 正在放的、对不上的都不动
        removeFromQueue(2, q[2]); removeFromQueue(1, q[4])
        assertEquals("abcdef", ids()); assertNull(Undo.pending.value)
        // 换过整张列表就不往新列表里塞
        removeFromQueue(5, q[5])
        Engine.state.value = PlayState(listOf(t("x"), t("y")), 0, queueGen = 6)
        Undo.undo(); assertEquals("xy", ids())
    }

    @Test fun keysFollowTheSongs() {
        val dup = listOf(q[0], q[1], q[0], q[2])
        val keys = queueKeys(dup)
        assertEquals(4, keys.toSet().size)
        assertEquals(listOf(keys[0], keys[2], keys[3]), queueKeys(listOf(q[0], q[0], q[2])), "移走一首，别的行 key 不变")
        // 别的设备：按队列项编号，不解析曲目；编号对不上或重复就按位置
        var parsed = 0
        val r = RemoteTracks(3) { parsed++; q[it] }
        assertEquals(3, queueKeys(r, listOf("x", "y", "z")).toSet().size)
        assertEquals(3, queueKeys(r, listOf("x", "x", "z")).toSet().size)
        assertEquals(3, queueKeys(r, listOf("x")).toSet().size)
        assertEquals(3, queueKeys(r).toSet().size)
        assertEquals(0, parsed)
    }

    @Test fun orderWhileDragging() {
        for (from in 0..5) for (at in 0..5) {
            val o = SortOrder(from, at)
            assertEquals(PlaylistOrder.move(q, from, at), q.indices.map { q[o.orig(it)] }, "$from → $at")
            for (i in q.indices) assertEquals(i, o.orig(o.shown(i)))
        }
        assertTrue(q.indices.all { SortOrder.NONE.orig(it) == it && SortOrder.NONE.shown(it) == it })
    }

    @Test fun targetNeverBouncesBack() {
        // 行高不一样（混音页最后一行没有过渡）：换过去以后按新位置再算一次，不能又换回来
        for (mine in listOf(60f, 112f)) for (other in listOf(60f, 112f)) {
            val down = (0..200).map { it.toFloat() }.first { sortTarget(listOf(SortSlot(0, 0f, mine), SortSlot(1, mine, other)), 0, it, mine, 6f) == 1 }
            assertEquals(1, sortTarget(listOf(SortSlot(0, 0f, other), SortSlot(1, other, mine)), 1, down, mine, 6f), "$mine / $other")
        }
        val rows = (0..9).map { SortSlot(it, it * 64f, 64f) }
        assertEquals(3, sortTarget(rows, 3, 3 * 64f, 64f, 6f), "没动就不换")
        assertEquals(7, sortTarget(rows, 3, 7 * 64f, 64f, 6f), "一下拖很远，一次到位")
        assertEquals(0, sortTarget(rows, 3, 0f, 64f, 6f))
    }

    @Test fun openingAPageFromTheMenuPutsTheQueueAway() {
        val nav = Nav().apply { queue = true }
        nav.push(Page.Local)
        assertFalse(nav.queue, "播放列表盖在页面上面，不收起就看不到新开的页面")
    }
}
