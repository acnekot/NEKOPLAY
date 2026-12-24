package cc.catsuki.nekoplay

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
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
import java.util.concurrent.atomic.AtomicInteger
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
        appBar: Boolean = style == 3 || style == 4,
        cover: String? = null,
        animStyle: Int = 2,
        onDraw: (() -> Unit)? = null,
        palette: Pal = Dark,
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
            CompositionLocalProvider(LocalPal provides palette.copy(ph = Color.Magenta), LocalNav provides nav) {
                Box(Modifier.fillMaxSize().background(Color.White)) {
                    PhonePlayerFrame(nav, appBar = appBar) {
                        Box(Modifier.fillMaxSize().drawBehind { onDraw?.invoke() }.clipToBounds().onGloballyPositioned { top = it.positionInRoot().y }) {
                            Box(Modifier.align(Alignment.BottomCenter).fillMaxWidth()) { MiniBar() }
                            if (mode == CoverTransition.PUSH) Box(Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(4.dp).background(Color.Green))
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
        assertEquals(closedTop, top(), "顶栏不应推动淡入或硬切中的播放页")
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

    @Test fun immersivePlayerRespectsTopBarVisibility() {
        val before = UiPref.showTopBar
        try {
            for (show in listOf(true, false)) {
                UiPref.showTopBar = show
                phone(1, appBar = true, mode = CoverTransition.CUT) {
                    assertEquals(if (show) 56f else 0f, top())
                    tap(26f, top() + 24f)
                    assertFalse(nav.player)
                    assertEquals(if (show) 56f else 0f, top())
                }
            }
        } finally { UiPref.showTopBar = before }
    }

    @Test fun zoomKeepsTheUnderlyingHeaderStill() {
        for (style in listOf(3, 4)) phone(style, initiallyOpen = false) {
            val before = top()
            assertTrue(before > 0f)
            tap(76f, 830f)
            advance(4)
            assertEquals(before, top(), "放大时不能挤压首页顶栏")
            advance(40)
            tap(26f, 24f)
            advance(4)
            assertEquals(before, top(), "收起时不能裁掉标题或头像")
        }
    }

    @Test fun zoomFliesBothWaysOnEveryCoverStyle() {
        for (style in listOf(1, 3, 4)) phone(style, initiallyOpen = false) {
            tap(76f, 830f)
            advance(4)
            blueAtEdge("frame-$style-ZOOM")
            val opening = assertNotNull(SharedHero.flight)
            assertFalse(opening.returning)
            val expected = when (style) { 3 -> 10f; 4 -> 8f; else -> 0f }
            assertTrue(opening.fromCorners.square)
            assertEquals(expected, opening.toCorners.radius, .01f)
            assertTrue(opening.drawnRect().width in 45f..320f)
            advance(40)
            tap(26f, 24f)
            val closing = returning()
            assertEquals(opening.coverStyle, closing.coverStyle)
            assertEquals(opening.toCorners, closing.fromCorners)
            assertEquals(opening.fromCorners, closing.toCorners)
            advance(40)
            assertNull(SharedHero.flight)
            assertFalse(SharedHero.isHidden(closing.destToken))
        }
    }

    @Test fun immersiveEdgesDoNotFlashAsTheZoomSettles() = phone(1, initiallyOpen = false, animStyle = 0) {
        tap(76f, 830f)
        var sampled = 0
        var spike = 0
        repeat(65) {
            frame().use { image ->
                ms -= 8 // 8 ms 一帧，覆盖落位前的非整数像素
                val f = SharedHero.flight ?: return@use
                if (f.drawnProgress < .94f) return@use
                val rect = f.drawnRect()
                Bitmap.makeFromImage(image).use { bmp ->
                    fun red(y: Int) = (bmp.getColor(rect.center.x.toInt(), y) ushr 16) and 255
                    for (edge in listOf(rect.top.toInt(), rect.bottom.toInt())) {
                        for (y in edge - 2..edge + 2) {
                            spike = maxOf(spike, red(y) - maxOf(red(y - 1), red(y + 1)))
                        }
                    }
                }
                sampled++
            }
        }
        assertTrue(sampled >= 2)
        assertTrue(spike < 8, "渐隐边缘有单行亮线，亮度突增 $spike")
    }

    @Test fun vinylRotationKeepsTheInitialDirectionThroughHalfTurnsAndWraps() {
        assertEquals(181f, discArc(181f, discArc(179f)))
        assertEquals(-181f, discArc(-181f, discArc(-179f)))
        assertEquals(2f, discArc(-358f))
        assertEquals(-2f, discArc(358f))
    }

    @Test fun vinylRimIsPresentBeforeLandingAndAtTheStartOfReturn() = phone(2, initiallyOpen = false, animStyle = 0) {
        fun checkRim(returning: Boolean) {
            var sampled = 0
            repeat(40) {
                frame().use { image ->
                    val f = SharedHero.flight ?: return@use
                    if (f.playerFraction(f.drawnProgress) < .95f) return@use
                    assertEquals(returning, f.returning)
                    val rect = f.drawnRect()
                    Bitmap.makeFromImage(image).use { bmp ->
                        val color = Color(bmp.getColor((rect.center.x + rect.width * .4f).toInt(), rect.center.y.toInt()))
                        assertTrue(color.red < .25f && color.blue < .25f, "黑胶外圈不应变成整张封面 $color")
                    }
                    sampled++
                }
            }
            assertTrue(sampled > 0)
        }
        tap(76f, 830f)
        checkRim(false)
        tap(26f, 24f)
        checkRim(true)
    }

    // 绿色线标记前一页底边。两页必须严丝合缝，不能留白、叠影或夹进缩放封面。
    private fun Phone.seam(): Int {
        assertFalse(SharedHero.hasPendingOrFlight("now:"))
        frame().use { image ->
            Bitmap.makeFromImage(image).use { bmp ->
                val last = (859 downTo 0).firstOrNull { bmp.getColor(4, it) == 0xff00ff00.toInt() }
                if (last == null) return 0
                val y = last + 1
                if (y < 860) assertTrue(Color(bmp.getColor(4, y)).red < .8f, "推拉接缝处不应露出窗口底色 y=$y")
                return y
            }
        }
    }

    @Test fun pushMovesBothPagesAndFollowsPullWithoutASecondSlide() {
        for (style in 0..4) phone(style, mode = CoverTransition.PUSH, initiallyOpen = false, appBar = false) {
            assertEquals(860, seam())
            tap(76f, 830f)
            advance(4)
            assertTrue(seam() in 1..859, "打开时前一页应被顶起，样式 $style")
            advance(40)
            assertEquals(0, seam())
            touch(PointerEventType.Press, 206f, 180f)
            for (i in 1..10) touch(PointerEventType.Move, 206f, 180f + i * 10f)
            assertTrue(seam() in 72..108, "短拉时接缝应随手指移动，样式 $style")
            touch(PointerEventType.Release, 206f, 280f)
            advance(45)
            assertTrue(nav.player)
            assertEquals(0, seam())
            touch(PointerEventType.Press, 206f, 180f)
            for (i in 1..10) touch(PointerEventType.Move, 206f, 180f + i * 26f)
            val dragged = seam()
            assertTrue(dragged in 230..270, "长拉时接缝应随手指移动，实际 $dragged")
            touch(PointerEventType.Release, 206f, 440f)
            assertFalse(nav.player)
            assertTrue(seam() in dragged..(dragged + 140), "应从松手位置接着收起")
            advance(40)
            assertEquals(860, seam())
        }
    }

    @Test fun pushRespectsAppBarAndReversesInPlace() {
        for (style in listOf(1, 3, 4)) phone(style, mode = CoverTransition.PUSH, initiallyOpen = false, appBar = true) {
            val reserved = if (style == 1) top().toInt() else 0
            tap(76f, 830f)
            advance(40)
            assertEquals(0, seam())
            tap(26f, reserved + 24f)
            advance(4)
            val before = seam()
            assertFalse(nav.player, "收起箭头应在实际顶栏下方，样式 $style，保留高度 $reserved")
            assertTrue(before in (reserved + 2)..858, "收起时底页应露出，实际 $before")
            nav.player = true
            val after = seam()
            assertTrue(after in before - 1..before + 80, "反向前后应连续，$before → $after")
            advance(40)
            assertEquals(0, seam())
            nav.player = false
            advance(40)
            assertEquals(860, seam())
        }
    }

    @Test fun disablingAllMotionOverridesPush() = verifyTransition(1, CoverTransition.PUSH, off = true)

    @Test fun translucentPlayerStillPaintsThePageBehindIt() {
        var draws = 0
        var tick by mutableIntStateOf(0)
        phone(0, onDraw = { draws += tick }, palette = Dark.copy(page = Dark.page.copy(alpha = .6f))) {
            advance(40)
            tick = 1
            advance(3)
            assertTrue(draws > 0, "半透明皮肤仍须显示底页")
        }
    }

    @Test fun opaquePlayerSkipsCoveredPageButPaintsItAgainAtFirstPull() {
        for (style in listOf(1, 3, 4)) {
            var draws = 0
            var tick by mutableIntStateOf(0)
            phone(style, initiallyOpen = false, onDraw = { draws += tick }) {
                tick = 1
                advance(3)
                assertTrue(draws > 0)
                tap(76f, 830f)
                advance(44)
                val before = draws
                tick = 2
                advance(3)
                assertEquals(before, draws, "播放页完全遮住底页时不应继续绘制底页，样式 $style")
                touch(PointerEventType.Press, 206f, 180f)
                touch(PointerEventType.Move, 206f, 242f)
                assertTrue(draws > before, "下拉露出底页时要立刻恢复绘制")
                touch(PointerEventType.Release, 206f, 242f)
            }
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
        val loads = AtomicInteger()
        val loader = ImageLoader.Builder(ctx).components {
            add(Interceptor { chain ->
                if (chain.request.data.toString().endsWith("s=160")) chain.proceed()
                else {
                    loads.incrementAndGet()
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
            for (style in 0..4) phone(style, initiallyOpen = false, cover = url) {
                loads.set(0)
                fun cyan(center: Offset, stage: String) {
                    frame().use { image ->
                        Bitmap.makeFromImage(image).use { bmp ->
                            val c = Color(bmp.getColor(center.x.toInt(), center.y.toInt()))
                            assertTrue(c.red < .2f && c.green > .8f && c.blue > .8f, "$style $stage 应继续显示缩略图，实际 $c")
                        }
                    }
                }
                cyan(Offset(34f, 832f), "底栏")
                touch(PointerEventType.Press, 76f, 830f)
                scene.sendPointerEvent(PointerEventType.Release, Offset(76f, 830f), timeMillis = ms, type = PointerType.Touch)
                cyan(Offset(34f, 832f), "松手首帧")
                cyan(Offset(34f, 832f), "浮层接手")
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
                tap(26f, 24f)
                advance(5)
                val closing = assertNotNull(SharedHero.flight)
                frame().use { image ->
                    Bitmap.makeFromImage(image).use { bmp ->
                        val p = closing.drawnRect().center
                        val color = Color(bmp.getColor(p.x.toInt(), p.y.toInt()))
                        assertTrue(color.red > .8f && color.blue < .2f, "收起时应复用大图，实际 $color")
                    }
                }
                advance(40)
                assertEquals(1, loads.get(), "样式 $style 开合时只应加载一次大图")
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
        // 返回键在歌词页先回封面；在歌词页直接收起的是下拉和 Ctrl+P
        nav.player = false
        val close = returning()
        assertEquals(48f, close.from.width, 1f)
        assertEquals(4f, close.fromCorners.radius, .01f, "从歌词页小图收起，应采用实际的 4dp 圆角")
    }

    @Test fun midFlightCornersAreMeasuredInVisiblePixels() = phone(3, initiallyOpen = false) {
        tap(76f, 830f)
        advance(8)
        frame().use { image ->
            val f = assertNotNull(SharedHero.flight)
            val rect = f.drawnRect()
            val r = 10f * f.drawnProgress
            assertTrue(r in 4f..6f)
            Bitmap.makeFromImage(image).use { bmp ->
                val x = (rect.left + 1f).toInt()
                val y = (rect.top + 1f).toInt()
                val edge = Color(bmp.getColor(x, y))
                val inner = Color(bmp.getColor(x + 5, y + 5))
                assertTrue(inner.red > .9f && inner.blue > .9f)
                assertTrue(edge.red < .8f, "半程约 5px 圆角应裁掉外缘，实际 $edge，位置 $rect，半径 $r")
            }
        }
    }

    private fun checkOpeningCorner() = phone(4, initiallyOpen = false) {
        tap(76f, 830f)
        advance(7)
        frame().use { image ->
            val f = assertNotNull(SharedHero.flight)
            val rect = f.drawnRect()
            Bitmap.makeFromImage(image).use { bmp ->
                val x = rect.left.toInt() + 3
                val y = rect.top.toInt() + 3
                val edge = Color(bmp.getColor(x, y))
                val inner = Color(bmp.getColor(x + 16, y + 16))
                assertTrue(inner.red > .9f && inner.green < .1f && inner.blue > .9f)
                assertTrue(edge.green > .25f, "应保留底栏的弧度，不能先变成方图，实际 $edge")
            }
        }
    }

    @Test fun discToSkinInterpolatesTheVisibleCornersBeforeAndAfterReversal() {
        val disc = HeroCorners(radius = 21f)
        val player = HeroCorners(radius = 8f, tl = 16f, tr = 4f)
        val size = Size(200f, 200f)
        val density = Density(1f)
        val shape = disc.outline(player, .5f, .5f) as RoundedCornerShape
        assertEquals(18.5f, shape.topStart.toPx(size, density) * .5f, .01f)
        assertEquals(14.5f, shape.topEnd.toPx(size, density) * .5f, .01f)
        val reversed = disc.at(player, .5f).outline(disc, .5f, 1f) as RoundedCornerShape
        assertEquals(19.75f, reversed.topStart.toPx(size, density), .01f)
    }

    @Test fun cutSkinKeepsItsOwnShapeInsideThePlayerRadius() {
        val cut = HeroCorners(tl = 8f, tr = 4f, br = 10f, cut = true)
        val player = HeroCorners(radius = 8f, tl = 4f, tr = 2f, br = 5f, cut = true)
        val halfway = HeroCorners(radius = 4f, tl = 6f, tr = 3f, br = 7.5f, cut = true)
        assertEquals(halfway, cut.at(player, .5f))
        assertEquals(halfway, player.at(cut, .5f))
    }

    @Test fun zoomStartsFromTheSkinRadius() {
        val before = SkinStore.livePreview
        try {
            SkinStore.livePreview = SkinPack("test", "test", coverShape = SkinShape.uniform(16f))
            checkOpeningCorner()
        } finally { SkinStore.livePreview = before }
    }

    @Test fun zoomStartsFromTheDiscMiniBarRadius() {
        val before = LayoutTheme.style
        try {
            LayoutTheme.style = 1
            checkOpeningCorner()
        } finally { LayoutTheme.style = before }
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
        val opening = assertNotNull(SharedHero.flight)
        assertFalse(opening.returning)
        nav.back()
        val closing = returning()
        // 手势与下一次绘制之间仍可前进一帧。用实际折返宽度推算应有半径。
        val fraction = (closing.from.width - opening.from.width) / (opening.lastTo.width - opening.from.width)
        assertEquals(8f * fraction, closing.fromCorners.radius, .01f, "折返时大小和圆角应当来自同一帧")
        assertTrue(closing.from.width in 55f..320f, "还没放大到位就关闭，封面不应突然变大：${closing.from}")
    }

    /** 封面沉浸的歌词页：封面缩在底部歌名左边，收起时从这个小封面直接飞回底栏，不再在大封面位置凭空淡入 */
    @Test fun closingLyricsReturnsFromDockedCover() = phone(1, lyrics = true) {
        advance(4)
        nav.player = false
        val f = returning()
        assertEquals(48f, f.from.width, 1f, "起点是歌名左边的小封面")
        assertTrue(f.from.top > 430f, "小封面在下面歌名那一行：${f.from}")
        assertFalse(f.fadeFromLyrics, "小封面看得见，直接飞，不淡入")
        frame().use { image ->
            org.jetbrains.skia.Bitmap.makeFromImage(image).use { bmp ->
                val mid = Color(bmp.getColor(206, 300))
                assertFalse(mid.red > .8f && mid.blue > .8f && mid.green < .2f, "大封面不能在歌词上面突然出现：$mid")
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
