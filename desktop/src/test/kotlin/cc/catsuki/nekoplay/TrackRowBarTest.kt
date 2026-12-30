package cc.catsuki.nekoplay

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import org.jetbrains.skia.Bitmap
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * 当前曲目行封面前面那根主题色竖条画在行的左边界外面（往外伸 10dp）。
 * 动效插件的列表入场会给整行加半透明图层，图层要是按行自身大小离屏合成，伸出去的竖条整段被裁掉，
 * 淡入结束、图层撤掉的那一帧竖条才突然冒出来（播放列表面板滑上来时最明显）
 */
class TrackRowBarTest {
    private fun blueAt(s: ImageComposeScene, ms: Long, x: Int, y: Int): Int {
        val img = s.render(ms * 1_000_000)
        val bmp = Bitmap.makeFromImage(img)
        return bmp.getColor(x, y) and 0xFF
    }

    @Test fun barStaysVisibleWhileRowFadesIn() = kotlinx.coroutines.runBlocking {
        TestEnv.init()
        val script = """
            // @id _test_row_bar
            // @name Row Bar Test
            // @type motion
            // @permissions motion.profile, storage
            // @version 1.0.0
            // @api 2
            nk.registerMotion({ profile() { return { name: '慢', page: { easing: 'linear', ms: 1200 }, standard: { easing: 'linear', ms: 100 },
              effects: { listStaggerMs: 20, listSlideDp: 0, listMinAlpha: 0.5 } }; } });
        """.trimIndent()
        val src = Plugins.importAll(script)
        try {
            AnimStyle.applyPlugin(Plugins.activeMotionProfile())
            val t = Track("1", "Wounds Will H.eal", "Blksmiith", "A", 168_000, null)
            val s = ImageComposeScene(400, 120, Density(1f)) {
                CompositionLocalProvider(LocalPal provides Dark) {
                    Box(Modifier.fillMaxSize().background(Color.Black).padding(start = 40.dp, top = 20.dp)) { TrackRow(t, true) { } }
                }
            }
            try {
                // 竖条在行左边界外 10dp 处，宽 3dp；行垂直居中在 20 + 32
                val bx = 40 - 10 + 1; val by = 52
                var t0 = 0L
                while (t0 <= 120) { s.render(t0 * 1_000_000); Thread.sleep(16); t0 += 16 }
                val mid = blueAt(s, 400, bx, by)
                var t1 = 416L
                while (t1 <= 2000) { s.render(t1 * 1_000_000); Thread.sleep(8); t1 += 16 }
                val end = blueAt(s, 2000, bx, by)
                assertTrue(end > 120, "淡入结束后竖条在：蓝色 $end")
                assertTrue(mid > 60, "淡入途中竖条不能被裁掉：途中蓝色 $mid，结束 $end")
            } finally { s.close() }
        } finally { AnimStyle.applyPlugin(null); Plugins.delete(src.id) }
    }

    /** 逐笔乘透明度在电脑上乘不到文字：歌名会先整个冒出来，只有封面底色在淡入 */
    @Test fun titleFadesInWithTheRow() = kotlinx.coroutines.runBlocking {
        TestEnv.init()
        val src = Plugins.importAll("""
            // @id _test_row_fade
            // @name Row Fade Test
            // @type motion
            // @permissions motion.profile, storage
            // @version 1.0.0
            // @api 2
            nk.registerMotion({ profile() { return { name: '慢', page: { easing: 'linear', ms: 1200 }, standard: { easing: 'linear', ms: 100 },
              effects: { listStaggerMs: 20, listSlideDp: 0, listMinAlpha: 0 } }; } });
        """.trimIndent())
        try {
            AnimStyle.applyPlugin(Plugins.activeMotionProfile())
            val t = Track("1", "Wounds Will H.eal", "Blksmiith", "A", 168_000, null)
            val s = ImageComposeScene(400, 120, Density(1f)) {
                CompositionLocalProvider(LocalPal provides Dark) {
                    Box(Modifier.fillMaxSize().background(Color.Black).padding(start = 40.dp, top = 20.dp)) { TrackRow(t, false) { } }
                }
            }
            // 歌名那一块最亮的点
            fun title(ms: Long): Int = Bitmap.makeFromImage(s.render(ms * 1_000_000)).let { b -> (100 until 230).maxOf { x -> (24 until 80).maxOf { y -> b.getColor(x, y) and 0xFF } } }
            try {
                val first = title(0)
                var t0 = 16L
                while (t0 <= 120) { s.render(t0 * 1_000_000); Thread.sleep(16); t0 += 16 }
                val mid = title(400)
                var t1 = 416L
                while (t1 <= 2000) { s.render(t1 * 1_000_000); Thread.sleep(8); t1 += 16 }
                val end = title(2000)
                assertTrue(end > 180, "淡入结束后歌名在：$end")
                assertTrue(first < 20, "一开始歌名是全透明的：$first")
                assertTrue(mid in 20..(end * 3 / 4), "淡入途中歌名半透明：途中 $mid，结束 $end")
            } finally { s.close() }
        } finally { AnimStyle.applyPlugin(null); Plugins.delete(src.id) }
    }
}
