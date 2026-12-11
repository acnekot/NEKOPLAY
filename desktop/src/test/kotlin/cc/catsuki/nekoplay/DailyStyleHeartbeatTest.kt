package cc.catsuki.nekoplay

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Density
import kotlinx.coroutines.runBlocking
import org.jetbrains.skia.EncodedImageFormat
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** 风格日推（dailyStyles / dailyStyleSongs / setDailyStyle）和心动模式（heartbeat）的本体解析 */
class DailyStyleHeartbeatTest {
    private val script = """
        // @id _dsh
        // @name Style Test
        // @type source
        // @version 1.0.0
        // @api 4
        let pick = null, hb = [];
        const t = (id) => ({ id: String(id), title: 'S' + id, artist: 'A', duration: 1000 });
        nk.register({
          search() { return []; }, stream() { return null; },
          dailyStyles() { return [{ id: '1000', name: '曲风', tags: [{ id: '10004', name: '电音' }, { id: '', name: '坏' }] }, { id: '3000', name: '空', tags: [] }]; },
          dailyStyleSongs() { return { items: pick ? [t(1), t(2)] : [], picked: pick }; },
          setDailyStyle(group, tags) { pick = { group, tags: tags.slice() }; },
          heartbeat(id, pl) { hb.push([id, pl]); return [t(id), t(9)]; },
          hbCalls() { return hb; },
        });
    """.trimIndent()

    @Test fun styleAndHeartbeat() = runBlocking {
        TestEnv.init()
        val s = Plugins.importAll(script)
        try {
            val groups = SourceApi.dailyStyles()
            assertEquals(listOf(StyleGroup("1000", "曲风", listOf("10004" to "电音"))), groups, "没 id 的标签和空组被去掉")
            val (none, nopick) = SourceApi.dailyStyleSongs()
            assertTrue(none.isEmpty()); assertNull(nopick)
            SourceApi.setDailyStyle("1000", listOf("10004"))
            val (songs, pick) = SourceApi.dailyStyleSongs()
            assertEquals(2, songs.size)
            assertEquals(StylePick("1000", listOf("10004")), pick)
            val seed = songs[0]
            val hb = SourceApi.heartbeat(seed.id, Plugins.wrap(s.id, "77"))
            assertEquals(listOf("S1", "S9"), hb.map { it.title })
            val calls = s.call("hbCalls").toString()
            assertTrue(calls.contains("\"1\"") && calls.contains("\"77\""), "插件收到不带前缀的 id：$calls")
        } finally { Plugins.delete(s.id) }
    }

    /** 风格日推页能画出来：选过风格时显示分组、标签和歌 */
    @Test fun pageRenders(): Unit = runBlocking {
        TestEnv.init()
        val s = Plugins.importAll(script)
        try {
            SourceApi.setDailyStyle("1000", listOf("10004"))
            val scene = ImageComposeScene(420, 640, Density(1f)) {
                CompositionLocalProvider(LocalPal provides Dark) { Box(Modifier.fillMaxSize().background(Dark.page)) { DailyStylePage() } }
            }
            try {
                var img = scene.render(0)
                repeat(30) { Thread.sleep(30); img = scene.render((it + 1) * 50_000_000L) }
                System.getenv("DAILY_STYLE_SHOT")?.let { java.io.File(it).writeBytes(img.encodeToData(EncodedImageFormat.PNG)!!.bytes) }
            } finally { scene.close() }
        } finally { Plugins.delete(s.id) }
    }
}
