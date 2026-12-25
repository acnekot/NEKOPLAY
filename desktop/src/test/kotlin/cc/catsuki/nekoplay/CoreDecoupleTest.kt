package cc.catsuki.nekoplay

import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import java.io.File
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertSame
import kotlin.test.assertTrue

class CoreDecoupleTest {
    private val pluginId = "_decouple_src"

    @BeforeTest fun setUp() {
        TestEnv.init()
        Store.init()
    }

    @AfterTest fun tearDown() {
        AppGraph.current.wireCore()
        if (Plugins.get(pluginId) != null) Plugins.delete(pluginId)
    }

    @Test fun sourceApiHttpSharesSameClientInstance() {
        assertSame(Http.client, SourceApi.http)
        assertEquals(10_000, Http.client.connectTimeoutMillis)
        assertEquals(15_000, Http.client.readTimeoutMillis)
    }

    @Test fun sourcePluginInstallAndDeleteRefreshInExpectedOrder() = runBlocking<Unit> {
        val events = mutableListOf<String>()
        var accountPresentDuringLibraryRefresh: Boolean? = null
        var revDuringLibraryRefresh = -1
        var libraryDone = false

        Plugins.onRefreshLibrary = {
            events += "library:start"
            accountPresentDuringLibraryRefresh = PluginStore.accounts.value[pluginId] == "tester"
            revDuringLibraryRefresh = Plugins.rev
            delay(40L)
            libraryDone = true
            events += "library:end"
        }

        val script = """
            // @id $pluginId
            // @name $pluginId
            // @version 1.0.0
            nk.register({
              async account() { return { uid: '1', name: 'tester' }; },
              async myPlaylists() { return []; },
            });
        """.trimIndent()

        // 1. 安装音源插件：PluginStore.refresh() 先完成，再跑 onRefreshLibrary，最后 bump()
        Plugins.importAll(script)
        Plugins.awaitRefresh()
        assertTrue(libraryDone, "awaitRefresh 必须等到 onRefreshLibrary 完成")
        assertEquals(true, accountPresentDuringLibraryRefresh, "onRefreshLibrary 运行前 PluginStore.refresh 必须已完成")
        assertEquals(listOf("library:start", "library:end"), events)
        assertTrue(Plugins.rev > revDuringLibraryRefresh, "bump() 必须在 onRefreshLibrary 之后执行")

        // 2. 删除音源插件：同样先 PluginStore.refresh() 清掉账号，再跑 onRefreshLibrary，最后 bump()
        events.clear()
        accountPresentDuringLibraryRefresh = null
        revDuringLibraryRefresh = -1
        libraryDone = false
        Plugins.delete(pluginId)
        Plugins.awaitRefresh()
        assertTrue(libraryDone, "删除后 awaitRefresh 必须等到 onRefreshLibrary 完成")
        assertEquals(false, accountPresentDuringLibraryRefresh, "删除后 onRefreshLibrary 运行前账号必须已被清理")
        assertEquals(listOf("library:start", "library:end"), events)
        assertTrue(Plugins.rev > revDuringLibraryRefresh, "删除后 bump() 必须在 onRefreshLibrary 之后执行")
    }

    @Test fun trackForPrefersCurrentThenQueueThenEmptyFallback() {
        val prev = Engine.state.value
        val inQueueDup = Track("dup", "队列里的同名项", "A", "AL", 1000L, null)
        val currentDup = Track("dup", "当前播放曲目", "B", "AL", 2000L, null)
        val queueOnly = Track("q1", "队列中的歌", "C", "AL", 3000L, null)
        try {
            Engine.state.value = PlayState(listOf(inQueueDup, currentDup, queueOnly), index = 1)
            assertEquals("当前播放曲目", Plugins.trackFor("dup").title)
            assertEquals("队列中的歌", Plugins.trackFor("q1").title)
            assertEquals(Track("missing", "", "", "", 0L, null), Plugins.trackFor("missing"))
        } finally {
            Engine.state.value = prev
        }
    }

    @Test fun localIdMigrationHandlesEmptyAndNonEmptyQueue() = runBlocking<Unit> {
        val prev = Engine.state.value
        val fileA = File(Plat.impl.filesDir, "decouple-a.mp3")
        val fileB = File(Plat.impl.filesDir, "decouple-b.mp3")
        val oldA = "local:" + Integer.toHexString(fileA.path.hashCode())
        val oldB = "local:" + Integer.toHexString(fileB.path.hashCode())
        val ids = LocalIds()
        val newA = ids.register(fileA.path)
        val newB = ids.register(fileB.path)
        val legacyA = Track(oldA, "A", "", "", 5000L, null, src = fileA.toURI().toString())
        val legacyB = Track(oldB, "B", "", "", 6000L, null, src = fileB.toURI().toString())
        val online = Track("@demo:99", "Online", "", "", 4000L, null)
        try {
            // 情况 1：Engine 队列为空 -> LocalIds 调 Store.migrateSavedQueue 迁移存盘队列
            Engine.state.value = PlayState()
            Store.saveQueue(listOf(legacyA), 0, 1234L)
            Store.awaitWrites()
            ids.migrate()
            Store.awaitWrites()
            val afterEmpty = Store.restoreQueue()!!
            assertEquals(listOf(newA), afterEmpty.first.map { it.id })
            assertEquals(0, afterEmpty.second)
            assertEquals(1234L, afterEmpty.third)

            // 情况 2：Engine 队列非空且本身无需迁移 -> 不动 Store 存盘队列
            Engine.state.value = PlayState(listOf(online), 0)
            Store.saveQueue(listOf(legacyB), 0, 5678L)
            Store.awaitWrites()
            ids.migrate()
            Store.awaitWrites()
            val afterNonEmptyUntouched = Store.restoreQueue()!!
            assertEquals(listOf(oldB), afterNonEmptyUntouched.first.map { it.id })

            // 情况 3：Engine 队列非空且含旧 ID -> 由 Engine.migrateLocalIds 先迁移并写盘
            Engine.state.value = PlayState(listOf(legacyB), 0)
            ids.migrate()
            Store.awaitWrites()
            assertEquals(listOf(newB), Engine.state.value.queue.map { it.id })
            assertEquals(listOf(newB), Store.restoreQueue()!!.first.map { it.id })
            assertFalse(LocalIds.legacy(Engine.state.value.queue.single().id))
        } finally {
            Engine.state.value = prev
            Store.saveQueue(prev.queue, prev.index, Engine.position.value)
            Store.awaitWrites()
        }
    }
}
