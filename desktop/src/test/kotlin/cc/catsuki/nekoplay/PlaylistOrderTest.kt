package cc.catsuki.nekoplay

import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals

class PlaylistOrderTest {
    private fun track(id: String) = Track(id, "Song $id", "Artist $id", "Album $id", 180_000L, null)

    @BeforeTest
    fun setUp() {
        TestEnv.init()
    }

    @Test
    fun moveSwapsElementsAndIgnoresInvalidIndices() {
        val list = listOf(track("a"), track("b"), track("c"), track("d"))
        assertEquals(listOf("b", "c", "a", "d"), PlaylistOrder.move(list, 0, 2).map { it.id })
        assertEquals(listOf("a", "d", "b", "c"), PlaylistOrder.move(list, 3, 1).map { it.id })
        assertEquals(listOf("a", "b", "c", "d"), PlaylistOrder.move(list, 1, 1).map { it.id })
        assertEquals(listOf("a", "b", "c", "d"), PlaylistOrder.move(list, -1, 2).map { it.id })
        assertEquals(listOf("a", "b", "c", "d"), PlaylistOrder.move(list, 0, 9).map { it.id })
    }

    @Test
    fun saveOrderPinTopAndApplyPreserveNewTracksAtTop() {
        val plId = "test_pl_order_1"
        PlaylistOrder.clear(plId)
        val initial = listOf(track("1"), track("2"), track("3"))

        assertEquals(listOf("1", "2", "3"), PlaylistOrder.apply(plId, initial).map { it.id })

        PlaylistOrder.saveOrder(plId, listOf("3", "1", "2"))
        assertEquals(listOf("3", "1", "2"), PlaylistOrder.apply(plId, initial).map { it.id })

        // 新加入歌单的曲目排在最前，其余保持自定义顺序
        val withNew = initial + track("4")
        assertEquals(listOf("4", "3", "1", "2"), PlaylistOrder.apply(plId, withNew).map { it.id })

        // 置顶
        PlaylistOrder.pinTop(plId, "2", PlaylistOrder.apply(plId, withNew))
        assertEquals(listOf("2", "4", "3", "1"), PlaylistOrder.apply(plId, withNew).map { it.id })

        PlaylistOrder.clear(plId)
        assertEquals(listOf("1", "2", "3"), PlaylistOrder.apply(plId, initial).map { it.id })
    }

    @Test
    fun localLibReorderPinTopAndRemoveMany() {
        val pl = LocalLib.create("Test Reorder")
        val tracks = listOf(track("l1"), track("l2"), track("l3"), track("l4"))
        LocalLib.add(pl.id, tracks)
        assertEquals(listOf("l1", "l2", "l3", "l4"), LocalLib.lists.value.first { it.id == pl.id }.tracks.map { it.id })

        LocalLib.reorder(pl.id, listOf("l3", "l1", "l4", "l2"))
        assertEquals(listOf("l3", "l1", "l4", "l2"), LocalLib.lists.value.first { it.id == pl.id }.tracks.map { it.id })

        LocalLib.pinTop(pl.id, "l2")
        assertEquals(listOf("l2", "l3", "l1", "l4"), LocalLib.lists.value.first { it.id == pl.id }.tracks.map { it.id })

        LocalLib.removeMany(pl.id, setOf("l3", "l4"))
        assertEquals(listOf("l2", "l1"), LocalLib.lists.value.first { it.id == pl.id }.tracks.map { it.id })

        LocalLib.delete(pl.id)
    }

    @Test
    fun dragStepHandlesMultiRowSwapsAndRetainsRemainder() {
        val list = listOf(track("a"), track("b"), track("c"), track("d"))
        // 超过 2.1 行高度：一次连续下移两格，余量保持平滑
        val down = PlaylistOrder.dragStep(list, 0, 210f, 100f)
        assertEquals(listOf("b", "c", "a", "d"), down.list.map { it.id })
        assertEquals(2, down.index)
        assertEquals(10f, down.offsetY)
        assertEquals(true, down.moved)

        // 不足半行不换位
        val stay = PlaylistOrder.dragStep(list, 1, 40f, 100f)
        assertEquals(listOf("a", "b", "c", "d"), stay.list.map { it.id })
        assertEquals(1, stay.index)
        assertEquals(40f, stay.offsetY)
        assertEquals(false, stay.moved)

        // 向上跨越两格
        val up = PlaylistOrder.dragStep(list, 3, -170f, 100f)
        assertEquals(listOf("a", "d", "b", "c"), up.list.map { it.id })
        assertEquals(1, up.index)
        assertEquals(30f, up.offsetY)
        assertEquals(true, up.moved)
    }
}
