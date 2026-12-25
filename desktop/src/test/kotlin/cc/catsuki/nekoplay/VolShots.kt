package cc.catsuki.nekoplay

import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import kotlin.test.Test

class VolShots {
    @Test fun shots() {
        val dir = java.io.File(System.getenv("SHOT_DIR") ?: return).apply { mkdirs() }
        TestEnv.init(); Boot.initFast(); I18n.set(I18n.ZH_CN)
        val t = Track("shot1", "雨天专属", "猫月乐队", "雨后", 150_000, null)
        val lines = listOf("雨停在你走过的转角", "我把伞留在了门口", "等风把云吹散", "就能看见你说的那片海", "海风吹过旧码头", "船笛声慢慢走远", "你说夏天还会回来", "我在原地数着浪花").mapIndexed { i, s -> LyricLine(i * 5_000L, s, null) }
        LyricCache::class.java.getDeclaredMethod("put", String::class.java, List::class.java).apply { isAccessible = true }.invoke(LyricCache, t.id, lines)
        Engine.state.value = PlayState(queue = listOf(t), index = 0)
        Vol.set(.6f)
        for ((w, h) in listOf(1280 to 740, 412 to 800)) for (style in 0..4) {
            Screen.wide = w >= 900; PlayerLayout.setStyle(style)
            val s = ImageComposeScene(w * 2, h * 2, Density(2f)) { NekoTheme { Root(chrome = { Spacer(Modifier.height(60.dp)) }) } }
            try {
                var now = 0L
                fun run(ms: Long) { val e = now + ms; while (now < e) { s.render(now * 1_000_000); now += 32 } }
                fun save(n: String) = java.io.File(dir, "vol-$n.png").writeBytes(s.render(now * 1_000_000).encodeToData()!!.bytes)
                run(64); if (Onboard.showing) Onboard.finish()
                Keys.nav!!.player = true; run(1500); save("$style-$w")
                if (style == 3 && w == 1280) for (x in 400..470 step 6) {
                    s.sendPointerEvent(PointerEventType.Move, Offset(x * 2f, 442 * 2f), timeMillis = now); run(64)
                    if (x == 424) { run(500); save("$style-$w-hover"); break }
                }
            } finally { s.close() }
        }
    }
}
