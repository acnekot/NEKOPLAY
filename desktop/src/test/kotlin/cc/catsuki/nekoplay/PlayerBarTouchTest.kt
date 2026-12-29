package cc.catsuki.nekoplay

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PixelMap
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.toComposeImageBitmap
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import org.jetbrains.skia.EncodedImageFormat
import java.io.File
import kotlin.math.abs
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** iPad、安卓平板的宽屏底栏（#361）：进度条在播放按钮上面，按钮和进度条都不进系统手势区；电脑上照旧 */
class PlayerBarTouchTest {
    private lateinit var real: PlatImpl
    private lateinit var saved: PlayState
    private val track = Track("bar361", "风停在海边", "南岸乐队", "海", 200_000, null)
    private val screen = 300
    private val inset = 20

    @BeforeTest fun setUp() {
        TestEnv.init()
        real = Plat.impl; saved = Engine.state.value
        Engine.state.value = PlayState(listOf(track), 0); Engine.position.value = 0
        AudioOut.update(AudioOut.Route())
    }

    @AfterTest fun tearDown() { Plat.impl = real; Engine.state.value = saved; Engine.position.value = 0 }

    private fun touch(name: String) { Plat.impl = object : PlatImpl by real { override val name = name } }

    /** 屏幕高 [screen]，底栏贴着底边 */
    private fun scene(width: Int = 1194, insetDp: Int = inset) = ImageComposeScene(width, screen, Density(1f)) {
        CompositionLocalProvider(LocalPal provides Light, LocalNav provides Nav()) {
            Box(Modifier.fillMaxSize().background(Color.White), contentAlignment = Alignment.BottomCenter) { PlayerBar(insetDp.dp) }
        }
    }

    private fun ImageComposeScene.map(ms: Long): PixelMap = render(ms * 1_000_000L).toComposeImageBitmap().toPixelMap()
    private fun near(a: Color, b: Color) = abs(a.red - b.red) + abs(a.green - b.green) + abs(a.blue - b.blue) < .06f

    /** 播放按钮（主色方块）占的行：中间一列附近至少 24 像素宽都是主色 */
    private fun playRows(px: PixelMap) = (0 until screen).filter { y -> (0 until px.width).count { x -> near(px[x, y], Light.p) } >= 24 }
    /** 进度条的底线占的行：一长条都是同一个浅色（进度在 0，还没有主色那一段） */
    private val lineColor = Light.l3.compositeOver(Light.bar)
    private fun lineRows(px: PixelMap) = (0 until screen).filter { y -> (0 until px.width).count { x -> near(px[x, y], lineColor) } >= 120 }

    @Test fun touchBarPutsProgressAboveButtonsAndClearsSystemGestureArea() {
        for (name in listOf("ios", "android")) for (width in listOf(900, 1024, 1194, 1366)) {
            touch(name)
            val s = scene(width)
            try {
                val px = s.map(0)
                val line = lineRows(px); val play = playRows(px)
                assertTrue(line.isNotEmpty() && play.isNotEmpty(), "$name $width 没画出进度条或播放按钮：$line $play")
                assertTrue(line.max() < play.min(), "$name $width 进度条应当在播放按钮上面：$line $play")
                assertTrue(play.max() < screen - inset, "$name $width 播放按钮进了系统手势区：${play.max()}")
                // 进度线离屏幕底边够远：按钮整个夹在中间
                assertTrue(screen - line.max() >= inset + 40, "$name $width 进度线离底边只有 ${screen - line.max()}")
            } finally { s.close() }
        }
    }

    @Test fun desktopBarStaysTheSame() {
        val s = scene(insetDp = 0)
        try {
            val px = s.map(0)
            val line = lineRows(px); val play = playRows(px)
            assertTrue(line.isNotEmpty() && line.min() > play.max(), "电脑上进度条还在播放按钮下面：$line $play")
        } finally { s.close() }
    }

    /** 触摸区有 44：在进度线上下各 20 的地方按下都能拖，拖到系统手势区里再松手也算数 */
    @Test fun dragStartsAnywhereInTallTouchArea() {
        touch("ios")
        for (dy in listOf(-20, 0, 20)) {
            Engine.position.value = 0
            val s = scene()
            try {
                val line = lineRows(s.map(0)).average().toInt()
                val x = 1194 / 2f
                s.sendPointerEvent(PointerEventType.Press, Offset(x, (line + dy).toFloat()))
                s.map(16)
                s.sendPointerEvent(PointerEventType.Move, Offset(x + 60, screen - 5f))
                s.map(32)
                s.sendPointerEvent(PointerEventType.Release, Offset(x + 60, screen - 5f))
                s.map(48)
                assertTrue(Engine.position.value in 90_000..140_000, "从进度线偏 $dy 处开始拖没拖动：${Engine.position.value}")
            } finally { s.close() }
        }
        assertEquals(44.dp, TOUCH_SCRUB)
    }

    @Test fun shots() {
        val dir = System.getenv("SHOT_DIR") ?: return
        val out = File(dir).apply { mkdirs() }
        Boot.initFast()
        for (kind in listOf("ipad", "desktop")) {
            if (kind == "ipad") touch("ios") else Plat.impl = real
            for (dark in listOf(false, true)) {
                val pal = if (dark) Dark else Light
                val s = ImageComposeScene(1194 * 2, 130 * 2, Density(2f)) {
                    CompositionLocalProvider(LocalPal provides pal, LocalNav provides Nav()) {
                        Box(Modifier.fillMaxSize().background(pal.page), contentAlignment = Alignment.BottomCenter) { PlayerBar(if (kind == "ipad") 20.dp else 0.dp) }
                    }
                }
                Engine.position.value = 76_000
                repeat(20) { s.render(it * 50_000_000L) }
                File(out, "bar-$kind-${if (dark) "dark" else "light"}.png").writeBytes(s.render(1_100_000_000L).encodeToData(EncodedImageFormat.PNG)!!.bytes)
                s.close()
            }
            val s = ImageComposeScene(1194 * 2, 834 * 2, Density(2f)) { NekoTheme { Root() } }
            repeat(40) { s.render(it * 50_000_000L) }
            File(out, "root-$kind.png").writeBytes(s.render(2_100_000_000L).encodeToData(EncodedImageFormat.PNG)!!.bytes)
            s.close()
        }
    }
}
