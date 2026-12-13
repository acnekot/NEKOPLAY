package cc.catsuki.nekoplay

import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Density
import org.jetbrains.skia.EncodedImageFormat
import java.io.File
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/** 朱砂 / 朱砂夜主题：内置、只换配色、配色对得上；设了 SHOT_DIR 时把首页和播放页存图 */
class CinnabarThemeTest {
    @AfterTest fun tearDown() { SkinStore.select("") }

    @Test fun cinnabarThemesAreBuiltinWithRedAccent() {
        TestEnv.init()
        val light = assertNotNull(SkinStore.BUILTINS.firstOrNull { it.id == "builtin_cinnabar" })
        val night = assertNotNull(SkinStore.BUILTINS.firstOrNull { it.id == "builtin_cinnabar_night" })
        val lp = light.palette!!.toPal()
        val np = night.palette!!.toPal()
        assertEquals(Color(0xFFFF3A3A), lp.p)
        assertEquals(Color(0xFFF9F9F9), lp.page)
        assertEquals(Color(0xFF151515), np.page)
        assertTrue(np.dark && !lp.dark)
        // 只换配色：圆角、按钮沿用 NEKOPLAY 自己的样式
        assertTrue(light.paletteOnly && night.paletteOnly)
        // 导出再导入不丢字段
        val back = SkinPack.fromJson(light.toJson())
        assertEquals(light.palette, back.palette?.copy(builtin = true))
    }

    @Test fun shots() {
        val dir = System.getenv("SHOT_DIR") ?: return
        TestEnv.init()
        Boot.initFast()
        val out = File(dir).apply { mkdirs() }
        val q = listOf(
            Track("c1", "风停在海边", "南岸乐队", "海", 222_000, null),
            Track("c2", "雨后的街角", "林间", "雨季", 198_000, null),
        )
        val saved = Engine.state.value
        try {
            Engine.state.value = PlayState(q, 0)
            for ((id, tag) in listOf("builtin_cinnabar" to "light", "builtin_cinnabar_night" to "dark", "" to "default")) {
                SkinStore.select(id)
                for (player in listOf(false, true)) {
                    PlayerBus.openSeq.value = if (player) 1 else 0
                    val s = ImageComposeScene(412 * 2, 860 * 2, Density(2f)) { NekoTheme { Root() } }
                    s.render(0L)
                    var t = 0L
                    repeat(40) { t += 50_000_000L; s.render(t) }
                    val name = "$tag-${if (player) "player" else "home"}.png"
                    File(out, name).writeBytes(s.render(t + 50_000_000L).encodeToData(EncodedImageFormat.PNG)!!.bytes)
                    s.close()
                }
            }
        } finally { Engine.state.value = saved; PlayerBus.openSeq.value = 0 }
    }
}
