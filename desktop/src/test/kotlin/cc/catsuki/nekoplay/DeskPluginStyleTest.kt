package cc.catsuki.nekoplay

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Density
import kotlinx.coroutines.runBlocking
import org.jetbrains.skia.EncodedImageFormat
import java.io.File
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertNotNull

/**
 * 插件的桌面歌词样式由共用驱动 [rememberOverlayTreeState] 画（#112）：
 * 安卓悬浮歌词和电脑桌面歌词窗口走同一份代码，选中插件样式后真的按插件的 layout(ctx) 画出来。
 * 设了 NEKOPLAY_DESK_PLUGIN 时改用那个插件文件（比如插件仓库的 qq_desktop_lyric.js），截图给人看。
 */
class DeskPluginStyleTest {
    private val inline = """
        // @id _desk_draw
        // @name _desk_draw
        // @type feature
        // @version 1.0.0
        // @api 4
        // @permissions storage, overlay, player.read
        nk.registerFeature({ overlays: [
          { id: 'd', surface: 'desklyric', title: 'D', defaultHeight: 140,
            layout(ctx) { return { type: 'text', text: ctx.track ? ctx.track.title : 'idle', size: 28, color: '#7CFF9B' }; } },
        ] });
    """.trimIndent()

    @Test fun pluginStyleDrawsThroughSharedDriver() = runBlocking {
        TestEnv.init()
        val src = System.getenv("NEKOPLAY_DESK_PLUGIN")?.let { File(it).readText() } ?: inline
        val s = Plugins.importAll(src)
        val spec = assertNotNull(PluginExtV4.deskLyricOverlays().firstOrNull { it.pid == s.id })
        val keep = Engine.state.value
        val t = Track("1", "Lament Rain", "打打だいず / Ashrount", "A", 165_000, null)
        Engine.state.value = PlayState(queue = listOf(t), index = 0, playing = true)
        var state: OverlayTreeState? = null
        val w = 412; val h = spec.defaultHeight.coerceIn(80, 260)
        val scene = ImageComposeScene(w, h, Density(1f)) {
            CompositionLocalProvider(LocalPal provides Dark) {
                Box(Modifier.fillMaxSize().background(Color(0xFF202020))) {
                    val st = rememberOverlayTreeState(spec, w, h); state = st
                    st.tree?.let { PluginOverlayTreeContent(spec, it, false, false) {} }
                }
            }
        }
        try {
            var tms = 0L
            repeat(80) { if (state?.tree == null) { scene.render(tms * 1_000_000); Thread.sleep(25); tms += 25 } }
            assertNotNull(state?.tree, "插件样式应当画出东西")
            assertFalse(state!!.fallback)
            repeat(10) { scene.render(tms * 1_000_000); Thread.sleep(20); tms += 20 }
            File("build/desk-plugin").apply { mkdirs() }.resolve("style.png").writeBytes(scene.render(tms * 1_000_000).encodeToData(EncodedImageFormat.PNG)!!.bytes)
        } finally { scene.close(); Engine.state.value = keep; Plugins.delete(s.id) }
    }
}
