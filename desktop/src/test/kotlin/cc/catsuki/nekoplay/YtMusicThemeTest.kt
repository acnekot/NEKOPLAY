package cc.catsuki.nekoplay

import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Density
import org.jetbrains.skia.EncodedImageFormat
import java.io.File
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/** YT Music 皮肤：内置、深色近黑底、红色强调、胶囊按钮；设了 SHOT_DIR 时把首页和 YT Music 样式播放页存图 */
class YtMusicThemeTest {
    @AfterTest fun tearDown() { SkinStore.select(""); PlayerLayout.setStyle(0) }

    @Test fun ytMusicSkinIsBuiltinDark() {
        TestEnv.init()
        val sk = assertNotNull(SkinStore.BUILTINS.firstOrNull { it.id == "skin_ytmusic" })
        val pal = sk.palette!!.toPal()
        assertTrue(pal.dark)
        assertEquals(Color(0xFF030303), pal.page)
        assertEquals(Color(0xFFFF0033), pal.p)
        assertEquals(Color.White, pal.k)
        assertFalse(sk.paletteOnly)
        assertEquals(999f, sk.buttons["default"]?.shape?.tl)
        // 导出再导入不丢字段
        val back = SkinPack.fromJson(sk.toJson())
        assertEquals(sk.palette, back.palette?.copy(builtin = true))
    }

    @Test fun shots() {
        val dir = System.getenv("SHOT_DIR") ?: return
        TestEnv.init()
        Boot.initFast()
        val out = File(dir).apply { mkdirs() }
        val q = listOf(
            Track("y1", "风停在海边", "南岸乐队", "海", 222_000, null),
            Track("y2", "雨后的街角", "林间", "雨季", 198_000, null),
        )
        val saved = Engine.state.value
        try {
            Engine.state.value = PlayState(q, 0)
            SkinStore.select("skin_ytmusic")
            PlayerLayout.setStyle(3)
            for (player in listOf(false, true)) {
                PlayerBus.openSeq.value = if (player) 1 else 0
                val s = ImageComposeScene(412 * 2, 860 * 2, Density(2f)) { NekoTheme { Root() } }
                s.render(0L)
                var t = 0L
                repeat(40) { t += 50_000_000L; s.render(t) }
                File(out, "ytmusic-${if (player) "player" else "home"}.png").writeBytes(s.render(t + 50_000_000L).encodeToData(EncodedImageFormat.PNG)!!.bytes)
                s.close()
            }
        } finally { Engine.state.value = saved; PlayerBus.openSeq.value = 0 }
    }
}
