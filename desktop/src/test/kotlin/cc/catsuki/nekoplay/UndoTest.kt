package cc.catsuki.nekoplay

import cc.catsuki.nekoplay.mix.MixPair
import cc.catsuki.nekoplay.mix.MixPlanner
import cc.catsuki.nekoplay.mix.MixPreset
import cc.catsuki.nekoplay.mix.MixSet
import cc.catsuki.nekoplay.mix.MixStyle
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** 撤销：撤销和生效只会发生一个；清空待播、本机歌单删歌、恢复默认都能原样放回去 */
class UndoTest {
    private fun t(i: Int) = Track("undo$i", "歌 $i", "歌手", "专辑", 200_000, null)

    @BeforeTest fun setUp() { TestEnv.init(); Undo.undo() }
    @AfterTest fun tearDown() { Undo.undo() }

    @Test fun undoAndCommitAreExclusive() {
        val log = ArrayList<String>()
        Undo.offer("a", commit = { log += "commit a" }) { log += "undo a" }
        Undo.undo(); Undo.undo(); Undo.settle()
        assertEquals(listOf("undo a"), log, "撤销过就不再生效，连点也只撤一次")

        // 又来一件：前一件当场算数，只剩后一件能撤销
        Undo.offer("b", commit = { log += "commit b" }) { log += "undo b" }
        Undo.offer("c", commit = { log += "commit c" }) { log += "undo c" }
        Undo.undo()
        assertEquals(listOf("undo a", "commit b", "undo c"), log)
    }

    @Test fun commitsWhenTimeIsUp() {
        val done = java.util.concurrent.CountDownLatch(1)
        var undone = false
        Undo.offer("a", commit = { done.countDown() }) { undone = true }
        Thread.sleep(Undo.WINDOW_MS - 1_500)
        assertEquals(1L, done.count, "时间没到不能生效")
        assertEquals(true, done.await(10, java.util.concurrent.TimeUnit.SECONDS))
        assertNull(Undo.pending.value)
        Undo.undo()
        assertEquals(false, undone, "已经生效的不能再撤销")
    }

    @Test fun clearUpcomingComesBack() {
        val saved = Engine.state.value
        try {
            val q = (0 until 6).map { t(it) }
            Engine.state.value = PlayState(q, 2)
            val nav = Nav()
            clearUpcoming(nav)
            assertEquals(listOf(q[2]), Engine.state.value.queue)
            // 清空后又加了一首，还切到了它
            Engine.enqueue(t(9))
            Engine.state.value = Engine.state.value.copy(index = 1)
            Undo.undo()
            assertEquals(listOf(q[0], q[1], q[2], t(9), q[3], q[4], q[5]), Engine.state.value.queue)
            assertEquals(t(9), Engine.state.value.current, "正在放的那首不变")

            // 换过整张列表就不能再把旧的塞回来
            Engine.state.value = PlayState(q, 0)
            clearUpcoming(nav)
            Engine.state.value = PlayState(listOf(t(7), t(8)), 0, queueGen = 5)
            Undo.undo()
            assertEquals(listOf(t(7), t(8)), Engine.state.value.queue)
        } finally { Engine.state.value = saved }
    }

    @Test fun localPlaylistRemoveComesBackInPlace() {
        Store.init()
        val before = LocalLib.dump()
        try {
            val l = LocalLib.create("撤销")
            val q = (0 until 5).map { t(it) }
            LocalLib.add(l.id, q)
            removeFromPlaylist(Nav(), l.id, listOf(q[1], q[3]))
            assertEquals(listOf(q[0], q[2], q[4]), LocalLib.get(l.id)!!.tracks)
            LocalLib.add(l.id, listOf(t(9)))
            Undo.undo()
            assertEquals(q + t(9), LocalLib.get(l.id)!!.tracks, "放回原来的位置，期间加的歌还在")
        } finally { LocalLib.restore(before) }
    }

    @Test fun resetsGiveBackWhatWasThere() {
        PlayerLayout.load(); FmDockLayout.load(); HomeLayout.init(); AnimStyle.load(); MixPlanner.load()
        val original = PlayerLayout.reset(false)
        try {
            PlayerLayout.move(false, PlayerLayout.phone.values.flatten().first(), "hide")
            val mine = PlayerLayout.phone
            PlayerLayout.reset(false)()
            assertEquals(mine, PlayerLayout.phone)
        } finally { original() }

        FmDockLayout.reset(); FmDockLayout.shift("play", 1)
        val dock = FmDockLayout.shown()
        FmDockLayout.reset()(); assertEquals(dock, FmDockLayout.shown())
        FmDockLayout.reset()

        HomeLayout.reset(); HomeLayout.toggle(1); HomeLayout.moveTo(0, 2); HomeLayout.pickCont(1)
        val home = HomeLayout.items.toList()
        val back0 = HomeLayout.reset(); assertEquals(0, HomeLayout.cont)
        back0(); assertEquals(home, HomeLayout.items.toList()); assertEquals(1, HomeLayout.cont)
        HomeLayout.init(); assertEquals(1, HomeLayout.cont, "重启后还是选好的样式")
        HomeLayout.reset()

        AnimStyle.reset(); AnimStyle.pageBaseMs = 610; AnimStyle.set(2); MotionEffects.playerSlide = false
        val back = AnimStyle.reset()
        assertEquals(320, AnimStyle.pageBaseMs); assertEquals(true, MotionEffects.playerSlide)
        back()
        assertEquals(610, AnimStyle.pageBaseMs); assertEquals(2, AnimStyle.style); assertEquals(false, MotionEffects.playerSlide)
        AnimStyle.reset()

        val q = listOf(t(1), t(2), t(3))
        MixPlanner.savePair(q[0].id, q[1].id, MixPair(MixStyle(), 90_000, 2_000))
        val links = MixSet.links(q)
        val undo = MixSet.snapshot(q)
        MixSet.applyAll(q, MixStyle.of(MixPreset.RISE)); undo()
        assertEquals(links, MixSet.links(q))
        MixSet.resetAll(q); undo()
        assertEquals(links, MixSet.links(q))
        MixSet.resetAll(q)
    }
}
