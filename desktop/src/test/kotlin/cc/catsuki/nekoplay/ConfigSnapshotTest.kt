package cc.catsuki.nekoplay

import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.json.JSONArray
import org.json.JSONObject
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** 配置快照（#57）：不含账号、授权和本机路径；恢复前给用户看、只写勾选的部分 */
class ConfigSnapshotTest {
    private val ids = listOf("_s57_snap", "_s57_extra")
    private var libBefore = "{}"

    @BeforeTest fun setUp() {
        TestEnv.init(); Store.init(); libBefore = LocalLib.dump()
        Plat.prefs("ui").edit().putString("_s57_theme", "紫色").putString("dlDir", "/home/me/Music").putString("_s57_where", "C:\\Users\\me\\a.mp3").apply()
        Plat.prefs("plugin_perms").edit().putString("_s57_secret", "granted").apply()
        Plat.prefs("plugin__s57_src").edit().putString("cookie", "SECRET_COOKIE").apply()
        LocalLib.restore(JSONObject().put("liked", JSONArray()
            .put(Track("n1", "在线歌", "A", "", 1000, null).toJson())
            .put(Track("local:x", "本地歌", "A", "", 1000, null, src = "file:///home/me/x.mp3").toJson()))
            .put("lists", JSONArray().put(JSONObject().put("id", "lpl:1").put("name", "歌单一").put("at", 1L)
                .put("tracks", JSONArray().put(Track("n2", "歌单里的", "B", "", 1000, null).toJson())))).toString())
    }
    @AfterTest fun tearDown() {
        ids.forEach { Plugins.delete(it) }
        HostAsk.queue.toList().forEach { HostAsk.cancel(it) }
        Plat.prefs("ui").edit().remove("_s57_theme").remove("dlDir").remove("_s57_where").apply()
        Plat.prefs("plugin_perms").edit().remove("_s57_secret").apply()
        Plat.prefs("plugin__s57_src").edit().clear().apply()
        LocalLib.restore(libBefore)
    }

    private fun plugin(id: String, perms: String) = """
        // @id $id
        // @name $id
        // @type feature
        // @version 1.0.0
        // @api 4
        // @permissions $perms
        nk.registerFeature({
          async create(o) { return await nk.backup.create(o); },
          async inspect(s) { return await nk.backup.inspect(s); },
          async restore(s, o) { return await nk.backup.restore(s, o); },
        });
    """.trimIndent()

    private suspend fun waitAsk(pid: String): HostAsk.Req = withTimeout(5000) {
        while (true) { HostAsk.queue.firstOrNull { it.pid == pid }?.let { return@withTimeout it }; delay(10) }
        @Suppress("UNREACHABLE_CODE") error("")
    }

    @Test fun snapshotsCarryNoAccountsGrantsOrPaths() {
        val r = ConfigSnapshot.build(ConfigSnapshot.SCOPES.keys)
        val text = r.snapshot.toString()
        assertEquals(ConfigSnapshot.KIND, r.snapshot.getString("kind")); assertEquals(1, r.snapshot.getInt("v"))
        assertTrue("_s57_theme" in text && "紫色" in text, "普通设置要在")
        for (bad in listOf("SECRET_COOKIE", "_s57_secret", "/home/me", "C:\\\\Users", "dlDir", "file:")) assertFalse(bad in text, "快照里不该有 $bad")
        assertTrue("settings.ui.dlDir" in r.omitted && "settings.ui._s57_where" in r.omitted && "library.liked.local" in r.omitted, r.omitted.toString())
        val lib = r.snapshot.getJSONObject("data").getJSONObject("library")
        assertEquals(1, lib.getJSONArray("liked").length()); assertEquals("歌单一", lib.getJSONArray("lists").getJSONObject(0).getString("name"))

        val info = ConfigSnapshot.inspect(r.snapshot)
        val scopes = info.getJSONArray("scopes").let { a -> (0 until a.length()).map { a.getJSONObject(it).getString("scope") } }
        assertEquals(ConfigSnapshot.SCOPES.keys.toList(), scopes)
        assertFailsWith<SourceError> { ConfigSnapshot.inspect(JSONObject().put("kind", "other")) }
        assertFailsWith<SourceError> { ConfigSnapshot.inspect(JSONObject(r.snapshot.toString()).put("v", 9)) }
    }

    @Test fun createAsksAndRestoreWritesOnlyWhatWasPicked() = runBlocking<Unit> {
        val s = Plugins.importAll(plugin("_s57_snap", "storage, backup.snapshot"))
        // 用户取消：插件什么都拿不到
        val no = async { s.call("create", JSONObject()) }; HostAsk.cancel(waitAsk(s.id))
        assertEquals("cancelled", (no.await() as JSONObject).getString("reason"))

        val c = async { s.call("create", JSONObject().put("scopes", JSONArray().put("settings").put("library"))) }
        val q = waitAsk(s.id)
        assertTrue(q.fields.first { it.key == "settings" }.on && !q.fields.first { it.key == "stats" }.on, "插件要的范围默认勾上，别的不勾")
        HostAsk.submit(q, JSONObject().put("settings", true).put("library", true))
        val made = c.await() as JSONObject
        assertTrue(made.getBoolean("ok"), made.toString())
        val snap = made.getJSONObject("snapshot")
        assertEquals(listOf("settings", "library"), snap.getJSONArray("scopes").let { a -> (0 until a.length()).map { a.getString(it) } })

        // 本机改掉，然后只恢复设置
        Plat.prefs("ui").edit().putString("_s57_theme", "绿色").putString("dlDir", "/mnt/other").apply()
        LocalLib.restore(JSONObject().put("liked", JSONArray()).put("lists", JSONArray()).toString())
        val back = async { s.call("restore", snap, JSONObject()) }
        val q2 = waitAsk(s.id)
        assertTrue(q2.danger); assertTrue("NEKOPLAY" in q2.text, q2.text)
        HostAsk.submit(q2, JSONObject().put("settings", true).put("library", false))
        val res = (back.await() as JSONObject).getJSONArray("results").let { a -> (0 until a.length()).associate { a.getJSONObject(it).let { o -> o.getString("scope") to o.getString("state") } } }
        assertEquals(mapOf("settings" to "ok", "library" to "skipped"), res)
        assertEquals("紫色", Plat.prefs("ui").getString("_s57_theme", null))
        assertEquals("/mnt/other", Plat.prefs("ui").getString("dlDir", null), "本机目录不被快照覆盖")
        assertEquals(0, LocalLib.liked.value.size, "没勾的不动")
    }

    @Test fun libraryRestoreKeepsThisDevicesLocalSongs() = runBlocking<Unit> {
        val snap = ConfigSnapshot.build(setOf("library")).snapshot
        LocalLib.restore(JSONObject().put("liked", JSONArray().put(Track("local:y", "这台的本地歌", "A", "", 1000, null, src = "file:///data/y.mp3").toJson()))
            .put("lists", JSONArray().put(JSONObject().put("id", "lpl:mine").put("name", "本机歌单").put("tracks", JSONArray()))).toString())
        val s = Plugins.importAll(plugin("_s57_snap", "storage, backup.snapshot"))
        val back = async { s.call("restore", snap, JSONObject()) }
        HostAsk.submit(waitAsk(s.id), JSONObject().put("library", true))
        assertTrue((back.await() as JSONObject).getBoolean("ok"))
        assertEquals(setOf("n1", "local:y"), LocalLib.liked.value.map { it.id }.toSet())
        assertEquals(listOf("歌单一"), LocalLib.lists.value.map { it.name }, "歌单按快照整体替换")
    }

    @Test fun pluginsComeBackThroughTheNormalInstallButNeverTheCaller() = runBlocking<Unit> {
        val extra = plugin("_s57_extra", "storage")
        val s = Plugins.importAll(plugin("_s57_snap", "storage, backup.snapshot"))
        Plugins.importAll(extra)
        val snap = ConfigSnapshot.build(setOf("plugins")).snapshot
        Plugins.delete("_s57_extra"); assertNull(Plugins.get("_s57_extra"))

        val back = async { s.call("restore", snap, JSONObject()) }
        val q = waitAsk(s.id)
        val fields = q.fields.associateBy { it.label }
        val extraField = fields.entries.first { "_s57_extra" in it.key }.value
        assertTrue("存储" in extraField.sub || "storage" in extraField.sub || extraField.sub.isNotEmpty(), extraField.sub)
        HostAsk.submit(q, JSONObject().apply { q.fields.forEach { put(it.key, true) } })
        val res = (back.await() as JSONObject).getJSONArray("results").let { a -> (0 until a.length()).associate { a.getJSONObject(it).let { o -> o.getString("scope") to o.getString("state") } } }
        assertEquals("ok", res["plugins:_s57_extra"]); assertEquals("skipped", res["plugins:_s57_snap"])
        assertTrue(Plugins.get("_s57_extra") != null)
    }

    @Test fun noPermissionNoSnapshot() = runBlocking<Unit> {
        val s = Plugins.importAll(plugin("_s57_snap", "storage"))
        assertFailsWith<Exception> { s.call("create", JSONObject()) }
        // 只看不写，不需要权限
        val info = s.call("inspect", ConfigSnapshot.build(setOf("stats")).snapshot) as JSONObject
        assertTrue(info.getBoolean("ok"))
    }
}
