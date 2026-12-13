package cc.catsuki.nekoplay

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.unit.Density
import org.jetbrains.skia.Bitmap
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertTrue

/** 宽屏底部播放条（#156）：连接外部播放设备显示名称时，设备名优先截断，右侧音量滑条保持完整可见 */
class PlayerBarLayoutTest {
    @BeforeTest fun setUp() { TestEnv.init(); AudioOut.update(AudioOut.Route()); Vol.set(0.6f, save = false) }
    @AfterTest fun tearDown() { AudioOut.update(AudioOut.Route()); Vol.set(1f, save = false) }

    @Test fun widthBudgetLeavesRoomForControlsAndVolume() {
        for (barW in listOf(900f, 1024f, 1194f, 1366f, 1600f)) {
            val w = playerBarWidths(barW)
            assertTrue(w.rightMaxDp >= 300f, "barW=$barW rightMax=${w.rightMaxDp}")
            assertTrue(w.leftDp + w.rightMaxDp + 280f <= barW - 28f + 0.5f,
                "barW=$barW 中间控制区被挤占：left=${w.leftDp} rightMax=${w.rightMaxDp}")
            // 桌面最多 5 个按钮 (190dp) + 间距 (8dp) + 音量条 (90dp) = 288dp，剩下的都留给设备按钮
            assertTrue(w.rightMaxDp - 288f >= 70f, "barW=$barW 设备按钮剩余空间不足：${w.rightMaxDp - 288f}")
        }
    }

    @Test fun volumeSliderStaysFullWidthWithExternalDeviceName() {
        for (name in listOf("小米AI音箱(第二代)", "客厅的小米AI音箱(第二代) Ultra 家庭影院超长设备名称")) {
            AudioOut.update(AudioOut.Route(AudioOut.AIRPLAY, name, "uid-mi"))
            for (width in listOf(900, 1024, 1194)) {
                val scene = ImageComposeScene(width, 84, Density(1f)) {
                    CompositionLocalProvider(LocalPal provides Light, LocalNav provides Nav()) {
                        PlayerBar()
                    }
                }
                try {
                    val bmp = Bitmap.makeFromImage(scene.render())
                    // 音量条紧贴右侧 14px 内边距，宽 90px；Vol=0.6 时左半边（前 54px）应画出深色轨道（p.k）
                    val volLeft = width - 14 - 90
                    val volRight = width - 14
                    val midY = 43 // padding(top = 3) 后 81px 垂直居中约 y=43
                    var darkCols = 0
                    for (x in volLeft until volRight) {
                        var hasDark = false
                        for (y in (midY - 6)..(midY + 6)) {
                            val c = bmp.getColor(x, y)
                            val r = (c shr 16) and 0xFF; val g = (c shr 8) and 0xFF; val b = c and 0xFF
                            if (r < 80 && g < 80 && b < 80) { hasDark = true; break }
                        }
                        if (hasDark) darkCols++
                    }
                    // 60% 音量 -> 54px 深色填充（滑块占 10px，至少应有 45px 以上连续深色列；被挤出时只有 <= 12px）
                    assertTrue(darkCols >= 45, "width=$width name=$name 音量条被挤压：darkCols=$darkCols")
                } finally {
                    scene.close()
                }
            }
        }
    }
}
