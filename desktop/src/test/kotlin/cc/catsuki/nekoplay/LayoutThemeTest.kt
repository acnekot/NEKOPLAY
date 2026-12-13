package cc.catsuki.nekoplay

import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.unit.Density
import org.jetbrains.skia.EncodedImageFormat
import java.io.File
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** 主题布局和播放页样式：设置存得住、旧版开关能迁移；唱片布局的首页和播放页能画出来（设了 SHOT_DIR 时存图） */
class LayoutThemeTest {
    @AfterTest fun tearDown() { LayoutTheme.set(0); PlayerLayout.setStyle(0); SkinStore.select("") }

    @Test fun styleSavesAndLoads() {
        TestEnv.init()
        LayoutTheme.set(1)
        LayoutTheme.style = 0
        LayoutTheme.load()
        assertTrue(LayoutTheme.disc)
        Plat.prefs("ui").edit().putInt("layout_theme", 9).apply()
        LayoutTheme.load()
        assertEquals(LayoutTheme.NAMES.lastIndex, LayoutTheme.style)
        LayoutTheme.set(0)
        assertFalse(LayoutTheme.disc)
    }

    @Test fun playerStyleMigratesOldCoverSwitch() {
        TestEnv.init()
        val k = Plat.prefs("ui")
        k.edit().remove("player_style").putBoolean("player_cover", true).apply()
        PlayerLayout.load()
        assertTrue(PlayerLayout.cover)
        PlayerLayout.setStyle(2)
        assertTrue(PlayerLayout.disc && !PlayerLayout.cover)
        assertFalse(k.getBoolean("player_cover", true))
        PlayerLayout.load()
        assertEquals(2, PlayerLayout.style)
        PlayerLayout.useCover(true)
        assertEquals(1, PlayerLayout.style)
    }

    @Test fun discLayoutRenders() {
        TestEnv.init()
        Boot.initFast()
        val dir = System.getenv("SHOT_DIR")?.let { File(it).apply { mkdirs() } }
        val q = listOf(Track("d1", "风停在海边", "南岸乐队", "海", 222_000, null), Track("d2", "雨后的街角", "林间", "雨季", 198_000, null))
        val saved = Engine.state.value
        try {
            Engine.state.value = PlayState(q, 0)
            LayoutTheme.set(1); PlayerLayout.setStyle(2)
            for ((id, tag) in listOf("builtin_cinnabar" to "cinnabar", "builtin_cinnabar_night" to "cinnabar-night", "" to "default")) {
                SkinStore.select(id)
                for (player in listOf(false, true)) {
                    PlayerBus.openSeq.value = if (player) 1 else 0
                    val s = ImageComposeScene(412 * 2, 860 * 2, Density(2f)) { NekoTheme { Root() } }
                    var t = 0L
                    repeat(40) { s.render(t); t += 50_000_000L }
                    val img = s.render(t)
                    dir?.let { File(it, "disc-$tag-${if (player) "player" else "home"}.png").writeBytes(img.encodeToData(EncodedImageFormat.PNG)!!.bytes) }
                    s.close()
                }
            }
        } finally { Engine.state.value = saved; PlayerBus.openSeq.value = 0 }
    }
}
