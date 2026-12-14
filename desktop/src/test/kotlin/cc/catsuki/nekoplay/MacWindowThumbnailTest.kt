package cc.catsuki.nekoplay

import kotlin.test.Test
import kotlin.test.assertEquals

class MacWindowThumbnailTest {
    @Test
    fun scalesPreservingAspectRatioWithoutUpscaling() {
        assertEquals(256 to 160, MacWindow.thumbnailSize(1280, 800, 256))
        assertEquals(144 to 256, MacWindow.thumbnailSize(720, 1280, 256))
        assertEquals(200 to 120, MacWindow.thumbnailSize(200, 120, 256))
        assertEquals(0 to 0, MacWindow.thumbnailSize(0, 800, 256))
        assertEquals(0 to 0, MacWindow.thumbnailSize(-10, 800, 256))
    }
}
