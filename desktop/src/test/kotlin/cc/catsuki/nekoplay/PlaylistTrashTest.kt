package cc.catsuki.nekoplay

import kotlinx.coroutines.runBlocking
import java.io.IOException
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** 账号歌单删歌：等撤销时间、关掉软件、断网、换账号、又加回来，都不能漏删、重复删或删错 */
class PlaylistTrashTest {
    private class Fake : PlaylistTrash.Remote {
        val lists = HashMap<String, MutableList<String>>()
        /** 每次真的发给音源的删除 */
        val calls = java.util.Collections.synchronizedList(ArrayList<List<String>>())
        @Volatile var who: String? = "me"
        @Volatile var offline = false
        /** 音源删掉了，但回应没收到 */
        @Volatile var loseReply = false
        @Volatile var refuse: String? = null
        fun now(playlist: String): List<String> = lists[playlist].orEmpty().toList()
        override fun account(playlist: String) = who
        override suspend fun tracks(playlist: String): List<String> { if (offline) throw IOException("offline"); return lists[playlist].orEmpty().toList() }
        override suspend fun delete(playlist: String, ids: List<String>) {
            if (offline) throw IOException("offline")
            calls += ids
            refuse?.let { throw SourceError(it) }
            lists[playlist]?.removeAll(ids)
            if (loseReply) { offline = true; throw IOException("reset") }
        }
        override fun changed(playlist: String, synced: Boolean) {}
    }

    private val pl = "x:1"
    private lateinit var net: Fake
    private lateinit var keep: PlaylistTrash.Remote

    @BeforeTest fun setUp() {
        TestEnv.init()
        java.io.File(Plat.impl.filesDir, "playlist_trash.json").delete()
        keep = PlaylistTrash.remote
        net = Fake().apply { lists[pl] = mutableListOf("a", "b", "c", "d") }
        PlaylistTrash.remote = net
        PlaylistTrash.retryMs = 600_000
        PlaylistTrash.reload()
    }

    @AfterTest fun tearDown() {
        PlaylistTrash.forget(pl); PlaylistTrash.reload()
        PlaylistTrash.remote = keep; PlaylistTrash.retryMs = 30_000
    }

    private fun waitUntil(what: String, ok: () -> Boolean) {
        val until = System.currentTimeMillis() + 5_000
        while (!ok()) { assertTrue(System.currentTimeMillis() < until, "等不到：$what"); Thread.sleep(10) }
    }

    @Test fun waitsForUndoThenDeletesOnce() = runBlocking {
        val undone = PlaylistTrash.remove(pl, listOf("a"))
        assertEquals(setOf("a"), PlaylistTrash.hidden(pl), "马上从歌单里消失")
        PlaylistTrash.flush()
        assertTrue(net.calls.isEmpty(), "还能撤销的时候，启动 / 联网的续删也不能动它")
        PlaylistTrash.undo(undone)
        PlaylistTrash.commit(undone); PlaylistTrash.flush()
        assertTrue(PlaylistTrash.hidden(pl).isEmpty()); assertTrue(net.calls.isEmpty(), "撤销了就不会删")

        val key = PlaylistTrash.remove(pl, listOf("b", "c"))
        PlaylistTrash.commit(key); PlaylistTrash.commit(key)
        waitUntil("删完") { PlaylistTrash.hidden(pl).isEmpty() }
        PlaylistTrash.flush()
        assertEquals(listOf(listOf("b", "c")), net.calls.toList(), "到时间只删一次")
        assertEquals(listOf("a", "d"), net.now(pl))
    }

    @Test fun survivesRestart() = runBlocking {
        PlaylistTrash.remove(pl, listOf("a", "b"))
        PlaylistTrash.reload() // 5 秒没到就关掉软件，再打开
        assertEquals(setOf("a", "b"), PlaylistTrash.hidden(pl), "重启后还是不显示")
        PlaylistTrash.flush()
        assertEquals(listOf("c", "d"), net.now(pl))
        PlaylistTrash.reload(); PlaylistTrash.flush()
        assertEquals(1, net.calls.size, "删完就不再删")
    }

    @Test fun offlineKeepsItAndRetries() = runBlocking {
        net.offline = true
        PlaylistTrash.retryMs = 40
        val key = PlaylistTrash.remove(pl, listOf("a"))
        var error: String? = null
        PlaylistTrash.commit(key) { error = it }
        Thread.sleep(150)
        assertEquals(setOf("a"), PlaylistTrash.hidden(pl)); assertEquals(null, error)
        net.offline = false
        waitUntil("联网后自己删掉") { PlaylistTrash.hidden(pl).isEmpty() }
        assertEquals(listOf(listOf("a")), net.calls.toList())
    }

    @Test fun lostReplyIsNotDeletedTwice() = runBlocking {
        net.loseReply = true
        PlaylistTrash.commit(PlaylistTrash.remove(pl, listOf("a", "b")))
        waitUntil("发出去了") { net.offline }
        net.loseReply = false; net.offline = false
        PlaylistTrash.reload(); PlaylistTrash.flush()
        assertEquals(1, net.calls.size, "那边其实已经删了，核对之后不再发")
        assertTrue(PlaylistTrash.hidden(pl).isEmpty())
    }

    @Test fun refusedComesBackWithReason() = runBlocking {
        net.refuse = "没有权限"
        var error: String? = null
        PlaylistTrash.commit(PlaylistTrash.remove(pl, listOf("a"))) { error = it }
        waitUntil("报错") { error != null }
        assertEquals("没有权限", error)
        assertTrue(PlaylistTrash.hidden(pl).isEmpty(), "删不掉就放回歌单")
        PlaylistTrash.flush(); assertEquals(1, net.calls.size)
    }

    @Test fun accountsDoNotMix() = runBlocking {
        PlaylistTrash.remove(pl, listOf("a"))
        PlaylistTrash.reload()
        net.who = null; PlaylistTrash.flush()
        assertEquals(setOf("a"), PlaylistTrash.hidden(pl), "没登录先留着")
        net.who = "someone else"; PlaylistTrash.flush()
        assertTrue(net.calls.isEmpty(), "换了账号不动那边的歌单")
        assertTrue(PlaylistTrash.hidden(pl).isEmpty())
    }

    @Test fun addingBackCancelsTheDelete() = runBlocking {
        val key = PlaylistTrash.remove(pl, listOf("a", "b"))
        assertEquals(listOf("z"), PlaylistTrash.beforeAdd(pl, listOf("a", "z")), "a 其实还在账号歌单里，不用再加")
        PlaylistTrash.commit(key)
        waitUntil("删完") { PlaylistTrash.hidden(pl).isEmpty() }
        assertEquals(listOf(listOf("b")), net.calls.toList())
        assertEquals(listOf("a", "c", "d"), net.now(pl))
    }

    @Test fun settleDeletesBeforeReorder() = runBlocking {
        val key = PlaylistTrash.remove(pl, listOf("d"))
        PlaylistTrash.settle(pl)
        assertEquals(listOf("a", "b", "c"), net.now(pl))
        PlaylistTrash.undo(key)
        assertEquals(1, net.calls.size)
    }
}
