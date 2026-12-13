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

        LocalLib.removeMany(pl.id, listOf("l3", "l4"))
        assertEquals(listOf("l2", "l1"), LocalLib.lists.value.first { it.id == pl.id }.tracks.map { it.id })

        LocalLib.delete(pl.id)
    }
}
