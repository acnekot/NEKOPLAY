package cc.catsuki.nekoplay

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Density
import kotlinx.coroutines.runBlocking
import org.jetbrains.skia.Bitmap
import org.jetbrains.skia.EncodedImageFormat
import java.io.File
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

/** 尝鲜功能：进度条上标副歌（设了 SHOT_DIR 时存图） */
class ChorusTest {
    private lateinit var src: JsSource
    private lateinit var keep: PlayState
    private var keepPos = 0L

    private fun plugin() = """
        // @id _chorus_src
        // @name 测试音乐
        // @type source
        // @version 1.0.0
        // @api 4
        // @permissions storage
        nk.register({
          async songChorus(id) {
            nk.store.set('asked', (nk.store.get('asked') || 0) + 1);
            if (id === 'bad') throw new Error('网络断了');
            return id === 'none' ? [] : [{ start: 150000, end: 170000 }, { start: 60000, end: 90000 }, { start: -1, end: 5 }];
          },
        });
    """.trimIndent()

    @BeforeTest fun init() {
        TestEnv.init(); Chorus.clear()
        keep = Engine.state.value; keepPos = Engine.position.value
        runBlocking { src = Plugins.importAll(plugin()) }
        PluginExtV4.writeStore(src.id, "asked", null) // 存储按插件 id 留着，上一个用例的次数要清掉
        Labs.set(Chorus.LAB, true)
    }

    @AfterTest fun reset() {
        Labs.set(Chorus.LAB, false); Chorus.clear(); PlayerLayout.setStyle(0)
        Engine.state.value = keep; Engine.position.value = keepPos
        runBlocking { Plugins.delete(src.id) }
    }

    private fun id(raw: String) = "@${src.id}:$raw"
    private fun asked() = PluginExtV4.readStoreFloat(src.id, "asked").toInt()

    @Test fun marksStayInsideTheSong() {
        assertEquals(listOf(.25f to .5f), Chorus.marks(listOf(ChorusSpan(50, 100)), 200))
        assertEquals(listOf(.5f to 1f), Chorus.marks(listOf(ChorusSpan(100, 900), ChorusSpan(300, 400)), 200), "超出歌长的截掉或不画")
        assertEquals(listOf(.5f to .5f), Chorus.marks(listOf(ChorusSpan(100, 0)), 200), "只有起点")
        assertTrue(Chorus.marks(listOf(ChorusSpan(0, 10)), 0).isEmpty(), "不知道歌长")
    }

    @Test fun asksOncePerSongAndSurvivesErrors() = runBlocking {
        assertEquals(listOf(ChorusSpan(60_000, 90_000), ChorusSpan(150_000, 170_000)), Chorus.of(id("a")))
        Chorus.of(id("a")); assertEquals(1, asked(), "同一首只问一次")
        assertTrue(Chorus.of(id("none")).isEmpty())
        repeat(2) { assertTrue(runCatching { Chorus.of(id("bad")) }.isFailure) }
        assertEquals(4, asked(), "出错的不记，下次再问")
        assertTrue(Chorus.of("local:x").isEmpty(), "没有音源的歌")
    }

    private fun bar(on: Boolean): Bitmap {
        Labs.set(Chorus.LAB, on)
        Engine.state.value = PlayState(queue = listOf(Track(id("a"), "歌", "人", "", 200_000L, null)), index = 0)
        Engine.position.value = 100_000L
        val s = ImageComposeScene(400, 16, Density(1f)) { CompositionLocalProvider(LocalPal provides Light) { Box(Modifier.fillMaxSize().background(Light.page)) { ScrubBar(200_000L) } } }
        try {
            for (i in 0..40) { s.render(i * 16_000_000L).close(); Thread.sleep(10) }
            return Bitmap.makeFromImage(s.render(700_000_000L))
        } finally { s.close() }
    }

    @Test fun drawnOnlyWhenOn() {
        val off = bar(false); val n = asked()
        val on = bar(true)
        assertEquals(0, n, "关着时一个请求都不发")
        // 60 秒 = 120px、150 秒 = 300px 处有竖线，比进度线（6..10）高
        for (x in listOf(120, 300)) { assertEquals(Light.page.value, androidx.compose.ui.graphics.Color(off.getColor(x, 4)).value); assertNotEquals(off.getColor(x, 4), on.getColor(x, 4), "x=$x") }
        assertNotEquals(off.getColor(320, 8), on.getColor(320, 8), "还没播到的副歌有底色")
        assertEquals(off.getColor(260, 8), on.getColor(260, 8), "两段副歌之间不变")
        assertEquals(off.getColor(150, 4), on.getColor(150, 4))
    }

    @Test fun shots() {
        val dir = System.getenv("SHOT_DIR")?.let { File(it).apply { mkdirs() } } ?: return
        Engine.state.value = PlayState(queue = listOf(Track(id("a"), "雨后的街角", "林间", "专辑", 214_000L, null)), index = 0, playing = false, format = "flac")
        Engine.position.value = 75_000L
        for ((style, name) in listOf(0 to "classic", 1 to "cover")) {
            PlayerLayout.setStyle(style)
            val nav = Nav().apply { player = true }
            val s = ImageComposeScene(824, 1784, Density(2f)) {
                CompositionLocalProvider(LocalPal provides Dark, LocalNav provides nav) { Box(Modifier.fillMaxSize().background(Dark.page)) { PlayerOverlay() } }
            }
            try {
                for (i in 0..60) { s.render(i * 16_000_000L).close(); Thread.sleep(16) }
                File(dir, "chorus-$name.png").writeBytes(s.render(1_000_000_000L).encodeToData(EncodedImageFormat.PNG)!!.bytes)
            } finally { s.close() }
        }
    }
}
