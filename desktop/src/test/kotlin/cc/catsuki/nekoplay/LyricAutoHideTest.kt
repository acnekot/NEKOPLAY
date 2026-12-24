package cc.catsuki.nekoplay

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import org.jetbrains.skia.EncodedImageFormat
import java.io.File
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** 歌词页自动隐藏控件：没碰就藏、碰一下回来、藏着时第一下不按到按钮；各播放页样式开 / 关各画一张（设了 SHOT_DIR 时存图） */
class LyricAutoHideTest {
    @AfterTest fun tearDown() { UiPref.lyricAutoHide = false; PlayerLayout.setStyle(0); Screen.wide = false }

    private fun ImageComposeScene.pump(fromMs: Long, toMs: Long) {
        var t = fromMs
        while (t <= toMs) { render(t * 1_000_000).close(); Thread.sleep(16); t += 16 } // 每帧一张大图，不等垃圾回收，画完就放掉
    }

    private fun ImageComposeScene.tap(at: Offset, t0: Long) {
        sendPointerEvent(PointerEventType.Press, at, timeMillis = t0, type = PointerType.Touch)
        pump(t0, t0 + 32)
        sendPointerEvent(PointerEventType.Release, at, timeMillis = t0 + 48, type = PointerType.Touch)
        pump(t0 + 48, t0 + 96)
    }

    @Test fun hidesWhenIdleAndFirstTapOnlyReveals() {
        TestEnv.init()
        var ch: LyricChrome? = null
        var clicks = 0
        var active by mutableStateOf(true)
        val s = ImageComposeScene(200, 200, Density(1f)) {
            val c = rememberLyricChrome(active, holdMs = 1000L).also { ch = it }
            Box(Modifier.fillMaxSize().lyricChromePoke(c)) {
                Box(Modifier.size(100.dp).lyricChromeGuard(c).clickable { clicks++ })
            }
        }
        try {
            s.pump(0, 160)
            assertTrue(ch!!.hide() < .01f, "刚进来先显示")
            s.pump(176, 2000)
            assertTrue(ch!!.hide() > .99f, "没碰就藏起来")
            s.tap(Offset(50f, 50f), 2016)
            assertEquals(0, clicks, "藏着时第一下只把控件叫出来，不按到按钮")
            s.pump(2120, 2300)
            assertTrue(ch!!.hide() < .01f, "碰一下就回来")
            s.tap(Offset(50f, 50f), 2316)
            assertEquals(1, clicks, "显示后正常按")
            active = false
            s.pump(2420, 3800)
            assertTrue(ch!!.hide() < .01f, "关掉 / 暂停 / 离开歌词页时一直显示")
        } finally { s.close() }
    }

    /** 五种播放页样式，手机和宽屏，开关关着 / 开着并且已经藏起来，各画一张 */
    @Test fun shots() {
        TestEnv.init() // 不出图也要先初始化，收尾时要写设置
        val dir = System.getenv("SHOT_DIR")?.let { File(it).apply { mkdirs() } } ?: return
        val q = listOf("雨后的街角" to "林间", "风停在海边" to "南岸乐队").mapIndexed { i, (n, a) -> Track("lh$i", n, a, "专辑", 214_000L, null) }
        val lines = listOf("街灯一盏一盏亮起来", "雨停在你走过的转角", "我把伞留在了门口", "等风把云吹散", "就能看见你说的那片海", "海风吹过旧码头",
            "船笛声慢慢走远", "你说夏天还会回来", "我在原地数着浪花", "一遍一遍", "直到天色变蓝", "街灯一盏一盏熄灭")
            .mapIndexed { i, a -> LyricLine(i * 6_000L, a, if (i % 3 == 1) "translation line ${i + 1}" else null) } // 有译文时 YT Music 才有翻译按钮
        LyricCache::class.java.getDeclaredMethod("put", String::class.java, List::class.java).apply { isAccessible = true }.invoke(LyricCache, "lh0", lines)
        val keep = Engine.state.value; val keepPos = Engine.position.value
        val keepLang = Plat.prefs("ui").getString("lang", I18n.AUTO) ?: I18n.AUTO
        I18n.set(I18n.ZH_CN)
        Engine.state.value = PlayState(queue = q, index = 0, playing = true, format = "flac")
        Engine.position.value = 13_000L
        try {
            val names = listOf("classic", "cover", "disc", "ytm", "spotify")
            val cases = (names + names.map { "wide-$it" }).mapIndexed { i, tag -> tag to i % names.size }
            for ((tag, style) in cases) for (on in listOf(false, true)) {
                PlayerLayout.setStyle(style)
                Screen.wide = tag.startsWith("wide")
                UiPref.lyricAutoHide = on
                val nav = Nav().apply { player = true; lyrics = true }
                val (w, h) = if (Screen.wide) 1280 to 760 else 412 to 892
                val dens = if (Screen.wide) 1 else 2 // 宽屏 2 倍图一帧要画很久，十张要好几分钟
                val s = ImageComposeScene(w * dens, h * dens, Density(dens.toFloat())) {
                    CompositionLocalProvider(LocalPal provides Dark, LocalNav provides nav) {
                        Box(Modifier.fillMaxSize().background(Dark.page)) { PlayerOverlay() }
                    }
                }
                try {
                    s.pump(0, if (on) 4_400 else 1_500)
                    val img = s.render(4_416_000_000)
                    File(dir, "$tag-${if (on) "on" else "off"}.png").writeBytes(img.encodeToData(EncodedImageFormat.PNG)!!.bytes)
                } finally { s.close() }
            }
        } finally { I18n.set(keepLang); Engine.state.value = keep; Engine.position.value = keepPos }
    }
}
