package cc.catsuki.nekoplay

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.unit.Density
import coil3.ImageLoader
import coil3.PlatformContext
import coil3.SingletonImageLoader
import coil3.asImage
import coil3.decode.DataSource
import coil3.intercept.Interceptor
import coil3.memory.MemoryCache
import coil3.request.SuccessResult
import kotlinx.coroutines.CompletableDeferred
import org.jetbrains.skia.Bitmap
import org.jetbrains.skia.EncodedImageFormat
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** 在裁切的手机窗口里拖动真实播放页，底栏和飞行浮层用同一种可辨认的占位色。 */
@OptIn(ExperimentalComposeUiApi::class)
class PlayerCoverReturnTest {
    private class Phone(val nav: Nav, val scene: ImageComposeScene, val top: () -> Float) {
        var ms = 0L
        fun frame() = scene.render(ms * 1_000_000L).also { ms += 16 }
        fun advance(n: Int) { repeat(n) { frame().close() } }
        fun touch(type: PointerEventType, x: Float, y: Float) {
            scene.sendPointerEvent(type, Offset(x, y), timeMillis = ms, type = PointerType.Touch)
            advance(2)
        }
        fun tap(x: Float, y: Float) {
            touch(PointerEventType.Press, x, y)
            touch(PointerEventType.Release, x, y)
        }
        fun blueAtEdge(shot: String? = null): Int = frame().use { image ->
            val dir = System.getenv("NEKO_RETURN_SHOTS")
            if (shot != null && dir != null) {
                val file = File(dir, "$shot.png")
                file.parentFile.mkdirs()
                image.encodeToData(EncodedImageFormat.PNG)!!.use { file.writeBytes(it.bytes) }
            }
            org.jetbrains.skia.Bitmap.makeFromImage(image).use { bmp ->
                bmp.getColor(6, 518) and 255
            }
        }
        fun swipe(distance: Float) {
            touch(PointerEventType.Press, 206f, 180f)
            for (i in 1..10) touch(PointerEventType.Move, 206f, 180f + distance * i / 10)
            touch(PointerEventType.Release, 206f, 180f + distance)
        }
        fun returning(): HeroFlight {
            advance(2)
            assertFalse(nav.player, "播放页应已收起")
            val f = assertNotNull(SharedHero.flight, "关闭播放页应从当前封面位置回到底栏")
            assertTrue(f.returning)
            assertEquals(40f, f.lastTo.width, 1f)
            return f
        }
    }

    private fun phone(
        style: Int,
        lyrics: Boolean = false,
        mode: CoverTransition = CoverTransition.ZOOM,
        initiallyOpen: Boolean = true,
        cover: String? = null,
        animStyle: Int = 2,
        run: Phone.() -> Unit,
    ) {
        TestEnv.init()
        val before = Engine.state.value
        val layout = PlayerLayout.style
        val slide = MotionEffects.playerSlide
        val anim = AnimStyle.style
        val tint = CoverTint.bg
        val wide = Screen.wide
        SharedHero.resetForTest()
        Screen.wide = false
        val saved = MotionEffects.coverTransition
        MotionEffects.coverTransition = mode
        AnimStyle.style = animStyle
        MotionEffects.playerSlide = true
        PlayerLayout.setStyle(style)
        val t = Track("return-test", "Rain", "Artist", "Album", 165_000, cover)
        Engine.state.value = PlayState(queue = listOf(t), index = 0)
        val nav = Nav().apply { player = initiallyOpen; this.lyrics = lyrics }
        var top = 0f
        val scene = ImageComposeScene(412, 860, Density(1f)) {
            CompositionLocalProvider(LocalPal provides Dark.copy(ph = Color.Magenta), LocalNav provides nav) {
                Box(Modifier.fillMaxSize().background(Color.White)) {
                    Column(Modifier.fillMaxSize()) {
                        if (YtmPanel.hidesTop()) PhoneTopBar(nav)
                        Box(Modifier.fillMaxSize().clipToBounds().onGloballyPositioned { top = it.positionInRoot().y }) {
                            Box(Modifier.align(Alignment.BottomCenter).fillMaxWidth()) { MiniBar() }
                            PlayerOverlay()
                        }
                    }
                    SharedHeroHost()
                }
            }
        }
        try {
            Phone(nav, scene) { top }.apply { advance(6); run() }
        } finally {
            scene.close()
            SharedHero.resetForTest()
            Engine.state.value = before
            PlayerLayout.setStyle(layout)
            MotionEffects.coverTransition = saved
            MotionEffects.playerSlide = slide
            AnimStyle.style = anim
            CoverTint.bg = tint
            Screen.wide = wide
        }
    }

    private fun verifyTransition(style: Int, mode: CoverTransition, off: Boolean = false) = phone(
        style, mode = mode, initiallyOpen = false, animStyle = if (off) 3 else 2,
    ) {
        val fade = mode == CoverTransition.FADE && !off
        val closedTop = top()
        val closed = blueAtEdge()
        tap(76f, 830f)
        advance(4)
        assertTrue(nav.player, "点击底栏应打开播放页")
        assertFalse(SharedHero.hasPendingOrFlight("now:"), "$mode 打开时不应再有独立飞行封面")
        assertEquals(0f, top(), "顶栏不应推动淡入或硬切中的播放页")
        val opening = blueAtEdge(if (off) null else "frame-$style-$mode")
        advance(38)
        val open = blueAtEdge()
        assertTrue(closed - open > 50, "测试应能区分底色和播放页")
        fun checkFrame(value: Int, end: Int) {
            if (fade) assertTrue(value in (open + 2)..(closed - 2), "淡入淡出帧应在 $open 和 $closed 之间，实际为 $value")
            else assertEquals(end, value, "硬切应直接显示终点")
        }
        checkFrame(opening, open)
        tap(26f, 24f)
        advance(3)
        assertFalse(nav.player, "点击箭头应关闭播放页，样式 $style")
        assertFalse(SharedHero.hasPendingOrFlight("now:"))
        assertEquals(closedTop, top(), "收起时顶栏也应直接到位")
        checkFrame(blueAtEdge(), closed)
        advance(40)
        tap(76f, 830f)
        advance(40)
        swipe(260f)
        advance(3)
        assertFalse(nav.player)
        assertFalse(SharedHero.hasPendingOrFlight("now:"))
        assertEquals(closedTop, top(), "收起时顶栏也应直接到位")
        checkFrame(blueAtEdge(), closed)
        advance(40)
        assertEquals(closed, blueAtEdge())
    }

    @Test fun zoomFliesBothWaysOnEveryCoverStyle() {
        for (style in listOf(1, 3, 4)) phone(style, initiallyOpen = false) {
            tap(76f, 830f)
            advance(4)
            blueAtEdge("frame-$style-ZOOM")
            val opening = assertNotNull(SharedHero.flight)
            assertFalse(opening.returning)
            assertTrue(opening.drawnRect().width in 45f..320f)
            advance(40)
            tap(26f, 24f)
            assertEquals(opening.coverStyle, returning().coverStyle)
            advance(40)
            assertNull(SharedHero.flight)
        }
    }

    @Test fun fadeFollowsTheSameSettingForOpenArrowAndPull() {
        for (style in listOf(1, 3, 4)) verifyTransition(style, CoverTransition.FADE)
    }

    @Test fun cutFollowsTheSameSettingForOpenArrowAndPull() {
        for (style in listOf(1, 3, 4)) verifyTransition(style, CoverTransition.CUT)
    }

    @Test fun disablingAllMotionOverridesFade() = verifyTransition(1, CoverTransition.FADE, off = true)

    /** 底栏已显示缩略图，但大图请求尚未完成。用不同尺寸地址模拟音源的 CDN 规则。 */
    @OptIn(coil3.annotation.DelicateCoilApi::class)
    @Test fun thumbnailStaysVisibleUntilTheLargeCoverArrives() {
        TestEnv.init()
        val url = "fixture://cover.test/slow"
        val rules = MediaHeaders.override
        val ctx = PlatformContext.INSTANCE
        val previous = SingletonImageLoader.get(ctx)
        val full = Bitmap().apply { allocN32Pixels(512, 512); erase(0xffffaa00.toInt()) }
        var ready = CompletableDeferred<Unit>()
        val loader = ImageLoader.Builder(ctx).components {
            add(Interceptor { chain ->
                if (chain.request.data.toString().endsWith("s=160")) chain.proceed()
                else {
                    ready.await()
                    SuccessResult(full.asImage(), chain.request, DataSource.MEMORY)
                }
            })
        }.build()
        val thumb = Bitmap().apply { allocN32Pixels(160, 160); erase(0xff00ffff.toInt()) }
        try {
            MediaHeaders.override = listOf(MediaHeaders.Rule(listOf("cover.test"), emptyMap(),
                MediaHeaders.Image(null, null, "s={s}", null, listOf(160, 512, 768), false)))
            loader.memoryCache!![MemoryCache.Key(img(url, 160)!!)] = MemoryCache.Value(thumb.asImage())
            SingletonImageLoader.setUnsafe(loader)
            for (style in listOf(1, 3, 4)) phone(style, initiallyOpen = false, cover = url) {
                fun cyan(center: Offset, stage: String) {
                    frame().use { image ->
                        Bitmap.makeFromImage(image).use { bmp ->
                            val c = Color(bmp.getColor(center.x.toInt(), center.y.toInt()))
                            assertTrue(c.red < .2f && c.green > .8f && c.blue > .8f, "$style $stage 应继续显示缩略图，实际 $c")
                        }
                    }
                }
                cyan(Offset(34f, 832f), "底栏")
                tap(76f, 830f)
                advance(6)
                val opening = assertNotNull(SharedHero.flight)
                cyan(opening.drawnRect().center, "放大途中")
                advance(40)
                cyan(opening.lastTo.center, "落位后")
                ready.complete(Unit)
                advance(6)
                frame().use { image ->
                    Bitmap.makeFromImage(image).use { bmp ->
                        val p = opening.lastTo.center
                        val c = Color(bmp.getColor(p.x.toInt(), p.y.toInt()))
                        assertTrue(c.red > .8f && c.blue < .2f, "大图到达后应替换缩略图，实际 $c")
                    }
                }
                ready = CompletableDeferred()
            }
        } finally {
            SingletonImageLoader.setUnsafe(previous)
            MediaHeaders.override = rules
            loader.shutdown()
            thumb.close()
            full.close()
        }
    }

    @Test fun longPullReturnsFromTheDraggedSquareWithoutSquashing() = phone(1) {
        swipe(540f)
        val f = returning()
        assertTrue(f.from.top > 500f, "起点应随手指下移：${f.from}")
        assertEquals(f.from.width, f.from.height, 1f, "移出窗口的部分不能裁成扁图")
        advance(4)
        frame().use { image ->
            org.jetbrains.skia.Bitmap.makeFromImage(image).use { bmp ->
                val band = (0 until 412).count { x ->
                    val c = Color(bmp.getColor(x, 755))
                    c.red > .75f && c.blue > .75f && c.green < .25f
                }
                assertTrue(band in 50..350, "中间帧应有一张正在缩小的封面：$band")
            }
        }
        advance(48)
        assertNull(SharedHero.flight)
        assertFalse(SharedHero.isHidden(f.destToken))
    }

    @Test fun pullReturnsSpotifyCover() = phone(4) {
        swipe(260f)
        assertEquals(HeroCoverStyle.Spotify, returning().coverStyle)
    }

    @Test fun pullReturnsYtmCover() = phone(3) {
        swipe(260f)
        assertEquals(HeroCoverStyle.Ytm, returning().coverStyle)
    }

    @Test fun closingLyricsReturnsFromSmallYtmArtwork() = phone(3, lyrics = true) {
        nav.back()
        assertEquals(48f, returning().from.width, 1f)
    }

    @Test fun reopeningDuringReturnResetsDragAndReversesFlight() = phone(1) {
        swipe(300f)
        val closing = returning()
        advance(3)
        SharedHero.capture(closing.key, tag = "mini")
        nav.player = true
        advance(4)
        val opening = assertNotNull(SharedHero.flight)
        assertFalse(opening.returning, "再次打开时应立即朝大封面飞行")
        assertTrue(opening.from.width in 55f..405f, "从半途折返，不跳回小封面")
        advance(45)
        assertNull(SharedHero.flight)
        nav.back()
        assertTrue(returning().from.top < 150f, "重开时应清除上一次的下拉位移")
    }

    @Test fun closingDuringOpenDoesNotJumpToFullSize() = phone(4) {
        nav.back()
        advance(45)
        tap(76f, 830f)
        advance(5)
        assertTrue(nav.player)
        assertFalse(assertNotNull(SharedHero.flight).returning)
        nav.back()
        val closing = returning()
        assertTrue(closing.from.width in 55f..320f, "还没放大到位就关闭，封面不应突然变大：${closing.from}")
    }

    @Test fun hiddenLyricsArtworkFadesInInsteadOfFlashingFullSize() = phone(1, lyrics = true) {
        nav.back()
        val f = returning()
        frame().use { image ->
            val x = (f.from.left + f.from.width * .25f).toInt()
            val y = (f.from.top + f.from.height * .42f).toInt()
            org.jetbrains.skia.Bitmap.makeFromImage(image).use { bmp ->
                val c = Color(bmp.getColor(x, y))
                assertTrue(c.red < .8f && c.blue < .8f, "歌词页上隐藏的大封面不能突然以不透明状态出现：$c")
            }
        }
    }

    @Test fun shortSlowPullReboundsWithoutReturning() = phone(1) {
        swipe(58f)
        advance(45)
        assertTrue(nav.player)
        assertNull(SharedHero.flight)
        tap(26f, 24f)
        assertTrue(returning().from.top < 150f)
    }
}
