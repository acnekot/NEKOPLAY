package cc.catsuki.nekoplay

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Density
import org.jetbrains.skia.EncodedImageFormat
import java.io.File
import kotlin.test.Test

/** 播放队列工具条出图：四套主题 × 深浅色 × 心动模式开 / 关（设了 SHOT_DIR 才跑） */
class QueueBarShotTest {
    private val script = """
        // @id _qbar
        // @name Queue Bar
        // @type source
        // @version 1.0.0
        // @api 4
        nk.register({ search() { return []; }, stream() { return null; }, heartbeat(id) { return []; } });
    """.trimIndent()

    @Test fun shots() {
        val dir = System.getenv("SHOT_DIR") ?: return
        TestEnv.init()
        val out = File(dir).apply { mkdirs() }
        val s = kotlinx.coroutines.runBlocking { Plugins.importAll(script) }
        val real = Plat.impl
        val phone = object : PlatImpl by real { override val name = "android" }
        val keepLang = Plat.prefs("ui").getString("lang", I18n.AUTO) ?: I18n.AUTO
        val keepState = Engine.state.value
        val keepPls = Store.playlists.value
        val keepStyle = queueBarStyle
        I18n.set(I18n.ZH_CN)
        val songs = listOf("How I Feel" to "Marshmello", "Tales of Misery" to "ryhki", "古怪梦" to "M3mo", "回忆格式化" to "M3mo", "Drunk" to "パミレド")
        val tracks = songs.mapIndexed { i, (n, a) -> Track(Plugins.wrap(s.id, "$i"), n, a, "专辑", (150 + i * 9) * 1000L, null) }
        try {
            Plat.impl = phone
            Store.playlists.value = listOf(Playlist(Plugins.wrap(s.id, "77"), "我喜欢的音乐", 20, null, liked = true))
            for (style in listOf(-1, 0, 1, 2)) for (th in 0..3) for (d in listOf(false, true)) for (hb in listOf(false, true)) {
                queueBarStyle = style
                ThemePref.set(if (d) 2 else 1)
                AppTheme.set(th)
                Engine.state.value = PlayState(tracks, 3, mode = if (hb) Mode.HEARTBEAT else Mode.LOOP_ALL)
                val nav = Nav().apply { queue = true }
                val scene = ImageComposeScene(412 * 2, 892 * 2, Density(2f)) {
                    NekoTheme { CompositionLocalProvider(LocalNav provides nav) { Box(Modifier.fillMaxSize().background(c.page)) { QueueSheet(0) } } }
                }
                try {
                    var img = scene.render(0)
                    repeat(30) { img = scene.render((it + 1) * 50_000_000L) }
                    val name = "s${style + 1}-t$th-${if (d) "dark" else "light"}-${if (hb) "hbon" else "hboff"}.png"
                    // 只留面板上半截：页签、工具条和头几行歌
                    val crop = org.jetbrains.skia.Surface.makeRasterN32Premul(img.width, 440).run {
                        canvas.drawImageRect(img, org.jetbrains.skia.Rect.makeXYWH(0f, 446f, img.width.toFloat(), 440f), org.jetbrains.skia.Rect.makeWH(img.width.toFloat(), 440f))
                        makeImageSnapshot()
                    }
                    File(out, name).writeBytes(crop.encodeToData(EncodedImageFormat.PNG)!!.bytes)
                } finally { scene.close() }
            }
        } finally {
            Plat.impl = real; I18n.set(keepLang); AppTheme.set(0); ThemePref.set(0); queueBarStyle = keepStyle
            Engine.state.value = keepState; Store.playlists.value = keepPls; Plugins.delete(s.id)
        }
    }
}
