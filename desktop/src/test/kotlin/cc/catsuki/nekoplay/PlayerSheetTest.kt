package cc.catsuki.nekoplay

import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import org.jetbrains.skia.EncodedImageFormat
import java.io.File
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** 播放页抽屉式开合：往下划直接跟手、横着划不接管、松手按距离和速度决定收起还是弹回；设置滑条没长按就横划会提示 */
@OptIn(ExperimentalComposeUiApi::class)
class PlayerSheetTest {
    private var keepWide = false
    private var keepSlide = true

    @BeforeTest fun setUp() {
        keepWide = Screen.wide; keepSlide = MotionEffects.playerSlide
        Screen.wide = false; MotionEffects.playerSlide = true
    }

    @AfterTest fun tearDown() {
        Screen.wide = keepWide; MotionEffects.playerSlide = keepSlide
    }

    private class Rec { var dy = 0f; var ended: Float? = null }

    private fun scene(r: Rec): ImageComposeScene = ImageComposeScene(400, 800, Density(1f)) {
        Box(Modifier.fillMaxSize().pullToClose(true, { r.dy += it }, { r.ended = it }))
    }

    /** 按时间推进画面，让手势里的等待能走完 */
    private fun ImageComposeScene.pump(fromMs: Long, toMs: Long) {
        var t = fromMs
        while (t <= toMs) { render(t * 1_000_000); Thread.sleep(16); t += 16 }
    }

    private fun ImageComposeScene.swipe(from: Offset, step: Offset, n: Int, t0: Long) {
        sendPointerEvent(PointerEventType.Press, from, timeMillis = t0, type = PointerType.Touch)
        pump(t0, t0 + 16)
        for (i in 1..n) { val t = t0 + 16 + i * 16L; sendPointerEvent(PointerEventType.Move, from + step * i.toFloat(), timeMillis = t, type = PointerType.Touch); pump(t, t) }
        val te = t0 + 32 + n * 16L
        sendPointerEvent(PointerEventType.Release, from + step * n.toFloat(), timeMillis = te, type = PointerType.Touch)
        pump(te, te + 32)
    }

    @Test fun closeThreshold() {
        assertTrue(PlayerSheet.shouldClose(200f, 1000f, 0f))
        assertFalse(PlayerSheet.shouldClose(100f, 1000f, 0f))
        assertTrue(PlayerSheet.shouldClose(10f, 1000f, 1200f))
        assertFalse(PlayerSheet.shouldClose(10f, 1000f, -3000f))
    }

    @Test fun downSwipeFollowsFingerRightAway() {
        val r = Rec(); val s = scene(r)
        try {
            s.pump(0, 16)
            s.swipe(Offset(200f, 300f), Offset(0f, 40f), 5, 20)
            assertEquals(200f, r.dy, 0.5f)
            assertTrue((r.ended ?: 0f) > 0f, "往下划松手时速度朝下")
        } finally { s.close() }
    }

    /**
     * 页面跟着拖动平移时，手势量到的位移要等于手指走的距离：下拉手势挂在平移层外面，
     * 平移层里面的控件用 [RootDrag] 换到根坐标。以前在平移层里按页面内坐标相减，页面每挪一下增量就被抵掉一截，
     * 拖动时在两个位置间来回跳（手指走 240 页面只走 120）
     */
    @Test fun dragOnMovingPageStillFollowsFinger() {
        var off by mutableFloatStateOf(0f)
        val seen = mutableListOf<Float>()
        fun move(dy: Float) { off = (off + dy).coerceAtLeast(0f); seen += off }
        val s = ImageComposeScene(400, 800, Density(1f)) {
            Box(Modifier.fillMaxSize().pullToClose(true, ::move, { }).graphicsLayer { translationY = off })
        }
        try {
            s.pump(0, 16)
            s.swipe(Offset(200f, 300f), Offset(0f, 20f), 12, 20)
            assertEquals(240f, off, 1f, "页面位移要等于手指走的距离")
            assertTrue(seen.zipWithNext().all { (a, b) -> b >= a }, "往下拖时页面只往下走，不能来回跳：$seen")
        } finally { s.close() }

        off = 0f; seen.clear()
        val rd = RootDrag()
        val s2 = ImageComposeScene(400, 800, Density(1f)) {
            Box(Modifier.fillMaxSize().graphicsLayer { translationY = off }.then(rd.modifier).pointerInput(Unit) {
                detectVerticalDragGestures(onDragStart = { rd.reset() }) { ch, dy -> ch.consume(); move(rd.delta(ch.position, dy)) }
            })
        }
        try {
            s2.pump(0, 16)
            s2.swipe(Offset(200f, 300f), Offset(0f, 20f), 12, 20)
            // 检测器会扣掉触摸阈值、最后一下移动和抬起合在一起时不再回调，所以不要求正好 240；只按页面内坐标量时只有一半左右
            assertTrue(off > 190f, "平移层里的控件按根坐标量，位移要跟上手指：$seen")
            assertTrue(seen.zipWithNext().all { (a, b) -> b >= a }, "不能来回跳：$seen")
        } finally { s2.close() }
    }

    @Test fun sidewaysOrUpSwipeIsLeftAlone() {
        val r = Rec(); val s = scene(r)
        try {
            s.pump(0, 16)
            s.swipe(Offset(200f, 300f), Offset(40f, 5f), 5, 20)
            s.swipe(Offset(200f, 500f), Offset(0f, -40f), 5, 300)
            assertEquals(0f, r.dy); assertNull(r.ended)
        } finally { s.close() }
    }

    /** 设置滑条：没长按横着划不改值、上方亮出提示；按住一下再拖才改值 */
    @Test fun sliderHintsWhenSwipedWithoutHold() {
        TestEnv.init()
        var v = .5f
        val s = ImageComposeScene(400, 200, Density(1f)) {
            CompositionLocalProvider(LocalPal provides Light) {
                Box(Modifier.fillMaxSize().background(Color.White).padding(top = 100.dp)) { NSlider(v, 0f..1f) { v = it } }
            }
        }
        fun dark(img: org.jetbrains.skia.Image): Int {
            val bmp = org.jetbrains.skia.Bitmap.makeFromImage(img); var n = 0
            for (x in 150..250) for (y in 82..98) if (Color(bmp.getColor(x, y)).red < .6f) n++
            return n
        }
        try {
            s.pump(0, 32)
            val before = dark(s.render(48_000_000L))
            s.swipe(Offset(200f, 116f), Offset(30f, 0f), 5, 60)
            assertEquals(.5f, v, "没长按横划不该改值")
            s.pump(200, 600)
            assertTrue(dark(s.render(616_000_000L)) > before + 20, "横划后滑条上方应出现提示")
            s.pump(620, 2700)
            assertEquals(before, dark(s.render(2_716_000_000L)), "提示过一会儿自己消失")
            s.sendPointerEvent(PointerEventType.Press, Offset(200f, 116f), timeMillis = 2720, type = PointerType.Touch)
            s.pump(2720, 3200)
            s.sendPointerEvent(PointerEventType.Move, Offset(300f, 116f), timeMillis = 3210, type = PointerType.Touch); s.pump(3210, 3240)
            s.sendPointerEvent(PointerEventType.Release, Offset(300f, 116f), timeMillis = 3250, type = PointerType.Touch); s.pump(3250, 3300)
            assertEquals(.75f, v, .01f)
        } finally { s.close() }
    }

    /** 开着播放页的场景：白底上叠播放页（深色），先关着 */
    private fun openScene(nav: Nav) = ImageComposeScene(412, 860, Density(1f)) {
        CompositionLocalProvider(LocalPal provides Dark, LocalNav provides nav) {
            Box(Modifier.fillMaxSize().background(Color.White)) { PlayerOverlay() }
        }
    }
    private fun light(img: org.jetbrains.skia.Image, y0: Int): Float {
        val bmp = org.jetbrains.skia.Bitmap.makeFromImage(img); var sum = 0f; var n = 0
        for (x in 20..392 step 4) for (y in y0..y0 + 30 step 3) { val c = Color(bmp.getColor(x, y)); sum += (c.red + c.green + c.blue) / 3; n++ }
        return sum / n
    }
    /** 播放页上沿在哪：从上往下第一行变暗的位置 */
    private fun sheetTop(img: org.jetbrains.skia.Image): Int {
        val bmp = org.jetbrains.skia.Bitmap.makeFromImage(img)
        for (y in 0 until 860 step 2) { val c = Color(bmp.getColor(206, y)); if ((c.red + c.green + c.blue) / 3 < .5f) return y }
        return 860
    }
    /** 点开后 [atMs] 毫秒时的画面 */
    private fun openAt(atMs: Long, keepOpen: (org.jetbrains.skia.Image) -> Unit = {}): org.jetbrains.skia.Image {
        val keep = Engine.state.value
        Engine.state.value = PlayState(queue = listOf(Track("1", "Lament Rain", "Ashrount", "A", 165_000, null)), index = 0, format = "mp3", kbps = 192)
        val nav = Nav()
        val s = openScene(nav)
        try {
            s.pump(0, 100)
            nav.player = true
            s.pump(100, 100 + atMs)
            val img = s.render((116L + atMs) * 1_000_000)
            s.pump(130 + atMs, 1900)
            keepOpen(s.render(1_916_000_000L))
            return img
        } finally { s.close(); Engine.state.value = keep }
    }

    /**
     * 点播放条打开：整页从底部平移上来。开到 1/3 时上半屏还是后面的页面（淡入的话上半屏会是半透明的灰），
     * 下半屏已经是播放页；开完后上半屏也是播放页。中间那帧存下来给人看
     */
    @Test fun openSlidesUpFromBottom() {
        TestEnv.init()
        AnimStyle.applyPlugin(null)
        val mid = openAt(Motion.pageMs / 3L) { end -> assertTrue(light(end, 40) < .5f, "开完后顶部也是播放页：${light(end, 40)}") }
        File("build/player-sheet").apply { mkdirs() }.resolve("opening.png").writeBytes(mid.encodeToData(EncodedImageFormat.PNG)!!.bytes)
        assertTrue(light(mid, 40) > .95f, "开到 1/3 时顶部应当还是后面的白色页面：${light(mid, 40)}")
        assertTrue(light(mid, 800) < .5f, "底部已经是播放页：${light(mid, 800)}")
    }

    /** 开合跟着 @type motion 插件（比如 osu! 动效）的「页面」通道走：插件给慢的线性曲线时，同一时刻播放页明显还在下面 */
    @Test fun openFollowsMotionPlugin() = kotlinx.coroutines.runBlocking {
        TestEnv.init()
        AnimStyle.applyPlugin(null)
        val at = Motion.pageMs / 3L
        val plain = sheetTop(openAt(at))
        val script = """
            // @id _test_sheet_motion
            // @name Sheet Motion Test
            // @type motion
            // @permissions motion.profile, storage
            // @version 1.0.0
            // @api 2
            nk.registerMotion({ profile() { return { name: '慢', page: { easing: 'linear', ms: 1500 }, standard: { easing: 'linear', ms: 1500 } }; } });
        """.trimIndent()
        val src = Plugins.importAll(script)
        try {
            AnimStyle.applyPlugin(Plugins.activeMotionProfile())
            assertTrue(Motion.pageMs > 3 * at * 2, "插件的页面通道生效：${Motion.pageMs}ms")
            val slow = sheetTop(openAt(at))
            assertTrue(slow > plain + 200, "装了慢动效插件，同一时刻播放页应当更靠下：默认 $plain，插件 $slow")
        } finally { AnimStyle.applyPlugin(null); Plugins.delete(src.id) }
    }

    /**
     * 真的播放页：在页面上、在顶栏上慢慢往下拖 180px（页面高度的 21%，过了 18% 的门槛），停一下再松手，
     * 不靠甩的速度也要收起；页面只走一半时到不了门槛。拖动中的画面存下来给人看
     */
    @Test fun slowDragOnPageOrTopBarCloses() {
        for ((name, y) in listOf("page" to 300f, "bar" to 24f)) {
            TestEnv.init()
            val keep = Engine.state.value
            val t = Track("1", "Lament Rain", "打打だいず / Ashrount", "A", 165_000, null)
            Engine.state.value = PlayState(queue = listOf(t), index = 0, playing = true, format = "mp3", kbps = 192)
            val nav = Nav().apply { player = true }
            val s = ImageComposeScene(412, 860, Density(1f)) {
                CompositionLocalProvider(LocalPal provides Dark, LocalNav provides nav) {
                    Box(Modifier.fillMaxSize().background(Light.page)) { PlayerOverlay() }
                }
            }
            val out = File("build/player-sheet").apply { mkdirs() }
            try {
                s.pump(0, 400)
                if (name == "page") File(out, "open.png").writeBytes(s.render(416_000_000L).encodeToData(EncodedImageFormat.PNG)!!.bytes)
                s.sendPointerEvent(PointerEventType.Press, Offset(206f, y), timeMillis = 420, type = PointerType.Touch)
                s.pump(420, 440)
                for (i in 1..12) { val tm = 440L + i * 60; s.sendPointerEvent(PointerEventType.Move, Offset(206f, y + i * 15f), timeMillis = tm, type = PointerType.Touch); s.pump(tm, tm + 44) }
                s.pump(1200, 1400)
                File(out, "dragging-$name.png").writeBytes(s.render(1_416_000_000L).encodeToData(EncodedImageFormat.PNG)!!.bytes)
                assertTrue(nav.player)
                s.sendPointerEvent(PointerEventType.Release, Offset(206f, y + 180f), timeMillis = 1420, type = PointerType.Touch)
                s.pump(1420, 1900)
                assertFalse(nav.player, "$name：慢慢拖过门槛松手应当收起")
            } finally { s.close(); Engine.state.value = keep }
        }
    }

    @Test fun openCommentsThreshold() {
        assertTrue(PlayerSheet.shouldOpenComments(100f, 80f, 0f))
        assertFalse(PlayerSheet.shouldOpenComments(40f, 80f, 0f))
        assertTrue(PlayerSheet.shouldOpenComments(20f, 80f, -1200f), "往上甩得快也算")
        assertFalse(PlayerSheet.shouldOpenComments(-100f, 80f, -1200f), "最后往下了不算")
    }

    /** 上滑手势本身：往上划打开，往下、横着划不管；子控件自己接走竖划时不抢；catchAll 那层吞掉触摸也能认上划 */
    @Test fun swipeUpOpensOnlyOnUpSwipe() {
        var n = 0
        val s = ImageComposeScene(400, 800, Density(1f)) { Box(Modifier.fillMaxSize().swipeUpOpen(true) { n++ }) }
        try {
            s.pump(0, 16)
            s.swipe(Offset(200f, 600f), Offset(0f, -30f), 5, 20)
            assertEquals(1, n, "往上划 150px 打开")
            s.swipe(Offset(200f, 300f), Offset(0f, 30f), 5, 300)
            s.swipe(Offset(100f, 300f), Offset(40f, -10f), 5, 600)
            assertEquals(1, n, "往下、横着划不打开")
        } finally { s.close() }

        n = 0
        var childDy = 0f
        val s2 = ImageComposeScene(400, 800, Density(1f)) {
            Box(Modifier.fillMaxSize().swipeUpOpen(true) { n++ }) {
                Box(Modifier.fillMaxSize().pointerInput(Unit) { detectVerticalDragGestures { ch, dy -> ch.consume(); childDy += dy } })
            }
        }
        try {
            s2.pump(0, 16)
            s2.swipe(Offset(200f, 600f), Offset(0f, -30f), 5, 20)
            assertEquals(0, n, "子控件接走的竖划不打开评论区"); assertTrue(childDy < 0f)
        } finally { s2.close() }

        n = 0; childDy = 0f
        val s3 = ImageComposeScene(400, 800, Density(1f)) {
            Box(Modifier.fillMaxSize().swipeUpOpen(true, catchAll = true) { n++ }) {
                Box(Modifier.fillMaxSize().pointerInput(Unit) { detectVerticalDragGestures { ch, dy -> ch.consume(); childDy += dy } })
            }
        }
        try {
            s3.pump(0, 16)
            s3.swipe(Offset(200f, 600f), Offset(0f, -30f), 5, 20)
            assertEquals(1, n, "吞事件的那层自己认上划"); assertEquals(0f, childDy, "里面的控件收不到触摸")
        } finally { s3.close() }
    }

    /**
     * 真的播放页：经典 / 封面沉浸两种样式，在封面上和封面旁边（落在透明歌词层上）往上划都打开评论区；
     * 歌词页上划不打开；设置里关掉后也不打开
     */
    @Test fun swipeUpOnPlayerOpensComments() {
        TestEnv.init()
        val keepStyle = PlayerLayout.style; val keepOn = UiPref.swipeComments
        val keep = Engine.state.value
        val t = Track("1", "Lament Rain", "Ashrount", "A", 165_000, null)
        Engine.state.value = PlayState(queue = listOf(t), index = 0, playing = true, format = "mp3", kbps = 192)
        try {
            for (style in listOf(0, 1)) for (x in listOf(206f, 8f)) {
                PlayerLayout.setStyle(style)
                for ((lyrics, on) in listOf(false to true, true to true, false to false)) {
                    UiPref.swipeComments = on
                    val nav = Nav().apply { player = true; this.lyrics = lyrics }
                    val s = ImageComposeScene(412, 860, Density(1f)) {
                        CompositionLocalProvider(LocalPal provides Dark, LocalNav provides nav) {
                            Box(Modifier.fillMaxSize().background(Light.page)) { PlayerOverlay() }
                        }
                    }
                    try {
                        s.pump(0, 400)
                        s.swipe(Offset(x, 400f), Offset(0f, -30f), 5, 420)
                        s.pump(600, 700)
                        val want = !lyrics && on
                        assertEquals(want, nav.comments != null, "样式 $style、x=$x、歌词页 $lyrics、开关 $on")
                        assertTrue(nav.player, "上划不该收起播放页")
                    } finally { s.close() }
                }
            }
        } finally { PlayerLayout.setStyle(keepStyle); UiPref.swipeComments = keepOn; Engine.state.value = keep }
    }
}
