package cc.catsuki.nekoplay

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Density
import org.jetbrains.skia.EncodedImageFormat
import java.io.File
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

/** 通知栏自定义按钮（#113）：选哪些、顺序、存取，以及收藏 / 播放模式按钮真的改到应用里的状态 */
class NotifyButtonsTest {
    private val keepState = Engine.state.value
    @AfterTest fun restore() { NotifyButtons.chosen.value.forEach { NotifyButtons.setOn(it, false) }; Engine.state.value = keepState }

    @Test fun chooseOrderAndPersist() {
        TestEnv.init(); NotifyButtons.load()
        NotifyButtons.chosen.value.forEach { NotifyButtons.setOn(it, false) }
        assertEquals(emptyList(), NotifyButtons.chosen.value, "默认一个都不加，通知保持原样")
        NotifyButtons.setOn(NotifyButtons.DESK, true); NotifyButtons.setOn(NotifyButtons.LIKE, true); NotifyButtons.setOn(NotifyButtons.MODE, true)
        assertEquals(listOf("desk", "like", "mode"), NotifyButtons.chosen.value)
        NotifyButtons.move(NotifyButtons.LIKE, -1)
        NotifyButtons.move(NotifyButtons.MODE, 1) // 已经在最后，不动
        assertEquals(listOf("like", "desk", "mode"), NotifyButtons.chosen.value)
        NotifyButtons.setOn(NotifyButtons.DESK, false)
        NotifyButtons.chosen.value = emptyList(); NotifyButtons.load()
        assertEquals(listOf("like", "mode"), NotifyButtons.chosen.value)
        assertEquals(listOf("like", "mode"), NotifyButtons.parse("like, bogus,mode,like"))
    }

    @Test fun likeAndModeButtonsUseAppLogic() {
        TestEnv.init(); Store.init()
        val t = Track("local:nb1", "Lament Rain", "Ashrount", "A", 165_000, null, src = "file:///tmp/nb1.mp3")
        Engine.state.value = PlayState(queue = listOf(t), index = 0)
        val before = NotifyButtons.liked()
        NotifyButtons.run(NotifyButtons.LIKE)
        assertEquals(!before, NotifyButtons.liked())
        NotifyButtons.run(NotifyButtons.LIKE)
        assertEquals(before, NotifyButtons.liked())
        val m = Engine.state.value.mode
        NotifyButtons.run(NotifyButtons.MODE)
        assertNotEquals(m, Engine.state.value.mode)
        Engine.setMode(m)
    }

    @Test fun rendersSetting() {
        TestEnv.init()
        NotifyButtons.setOn(NotifyButtons.LIKE, true); NotifyButtons.setOn(NotifyButtons.DESK, true)
        val s = ImageComposeScene(412, 360, Density(1f)) {
            CompositionLocalProvider(LocalPal provides Dark) { Box(Modifier.fillMaxSize().background(Dark.page)) { NotifyButtonsSetting() } }
        }
        try {
            s.render(0)
            val png = s.render(100_000_000).encodeToData(EncodedImageFormat.PNG)!!.bytes
            File("build/notify-buttons").apply { mkdirs() }.resolve("setting.png").writeBytes(png)
            assertTrue(png.size > 1000)
        } finally { s.close() }
    }
}
