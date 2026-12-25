package cc.catsuki.nekoplay

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.unit.Density
import org.jetbrains.skia.Bitmap
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull

/** 设置 → 外观 →「自定义背景」总开关：关掉后不画背景图，图和调整都留着；编辑页的草稿预览照常显示 */
class BgSwitchTest {
    private val yellow = 0xFFE8D030.toInt()
    private val page = 0xFF203040.toInt()
    private val image: ImageBitmap by lazy { Plat.impl.fromPixels(IntArray(64 * 64) { yellow }, 64, 64) }

    @BeforeTest fun setUp() { TestEnv.init(); Bg.init(); Bg.clear(); CustomBg.set(true); Bg.alpha = 1f; Bg.resetTransform(); Bg.image = image }

    @AfterTest fun tearDown() { CustomBg.set(true); Bg.clear(); Bg.alpha = .6f; Bg.resetTransform() }

    /** 画面正中间那个像素 */
    private fun center(draft: BgDraft? = null): Int {
        val sc = ImageComposeScene(80, 80, Density(1f)) { Box(Modifier.fillMaxSize().background(Color(page))) { BgLayer(draft = draft) } }
        return try { sc.render(0).use { img -> Bitmap.makeFromImage(img).use { it.getColor(40, 40) } } } finally { sc.close() }
    }

    @Test fun switchHidesTheImageAndKeepsIt() {
        assertEquals(yellow, center(), "开着时画背景图")
        CustomBg.set(false)
        assertEquals(page, center(), "关掉后只剩底色")
        assertNotNull(Bg.image, "图还留着")
        CustomBg.set(true)
        assertEquals(yellow, center(), "再打开，原来的图回来")
    }

    @Test fun draftPreviewIgnoresTheSwitch() {
        CustomBg.set(false)
        val d = BgDraft().apply { src = image; shown = image; alpha = 1f }
        assertEquals(yellow, center(d), "编辑页预览照常显示草稿")
    }
}
