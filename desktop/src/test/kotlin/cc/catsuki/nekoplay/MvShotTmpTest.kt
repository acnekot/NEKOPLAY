package cc.catsuki.nekoplay

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.BasicText
import androidx.compose.ui.text.TextStyle
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.jetbrains.skia.EncodedImageFormat
import java.io.File
import kotlin.test.Test

/** 临时：MV 页改前改后出图（设了 SHOT_DIR 才跑），开 PR 前删 */
class MvShotTmpTest {
    private fun ImageComposeScene.pump(fromMs: Long, toMs: Long) {
        var t = fromMs
        while (t <= toMs) { render(t * 1_000_000); Thread.sleep(16); t += 16 }
    }

    /** 假播放器：画面是 16:9 的测试图，按平台播放器的样子铺满给它的整块区域（比例不对就会看到圆被拉扁） */
    @Composable private fun FakeVideo(modifier: Modifier, onState: (Boolean, Long, Long, String?) -> Unit, control: VideoControl) {
        var pos by remember { mutableLongStateOf(0L) }
        var playing by remember { mutableStateOf(true) }
        LaunchedEffect(Unit) {
            control.toggle = { playing = !playing }
            control.seek = { pos = it }
            control.onSize(1920, 1080)
            while (true) { onState(playing, pos, 254_000L, null); delay(100) }
        }
        Box(modifier.background(Color(0xFF3A2A1E)).drawBehind {
            scale(size.width / 1920f, size.height / 1080f, Offset.Zero) {
                for (i in 0 until 8) drawRect(if (i % 2 == 0) Color(0xFF5A4030) else Color(0xFF6B4E38), Offset(i * 240f, 0f), androidx.compose.ui.geometry.Size(240f, 1080f))
                drawCircle(Color(0xFFE8D9C4), 330f, Offset(960f, 540f))
                drawCircle(Color(0xFF3A2A1E), 300f, Offset(960f, 540f))
            }
        }) {
            BasicText("网易云音乐（视频自带的水印）", Modifier.align(Alignment.TopStart).padding(8.dp), style = TextStyle(color = Color(0xCCFFFFFF), fontSize = 11.sp))
        }
    }

    @Test fun shots() {
        val dir = System.getenv("SHOT_DIR") ?: return
        TestEnv.init()
        Boot.initFast()
        val out = File(dir).apply { mkdirs() }
        val pid = "mvshot"
        runBlocking {
            Plugins.importAll(
                """
                // @id $pid
                // @name 测试音源
                // @version 1.0.0
                // @api 4
                nk.register({ mvUrl(id) { return 'http://127.0.0.1:9/mv.mp4'; } });
                """.trimIndent(),
            )
        }
        val real = Plat.impl
        val phone = object : PlatImpl by real {
            override val name = "android"
            @Composable override fun VideoPlayer(url: String?, modifier: Modifier, onState: (Boolean, Long, Long, String?) -> Unit, control: VideoControl) =
                FakeVideo(modifier, onState, control)
        }
        val keepLang = Plat.prefs("ui").getString("lang", I18n.AUTO) ?: I18n.AUTO
        val keepState = Engine.state.value
        I18n.set(I18n.ZH_CN)
        try {
            Plat.impl = phone
            ThemePref.set(2)
            Engine.state.value = PlayState(listOf(Track("p:1", "My jealousy", "SHA8", "专辑", 200_000L, null)), 0)
            fun shot(name: String, w: Int, h: Int, full: Boolean) {
                val s = ImageComposeScene(w * 2, h * 2, Density(2f)) { NekoTheme { Root() } }
                try {
                    s.pump(0, 200)
                    if (Onboard.showing) Onboard.finish()
                    var nav: Nav? = null
                    Keys.nav?.let { n -> nav = n; n.stack.clear(); n.tab = 0; n.push(Page.Mv("@$pid:1", "Grown-up's Paradise", "Mili")) }
                    s.pump(216, 1_500)
                    if (full) { nav?.videoFull = true; s.pump(1_516, 2_600) }
                    val img = s.render(2_700L * 1_000_000L)
                    File(out, "$name.png").writeBytes(img.encodeToData(EncodedImageFormat.PNG)!!.bytes)
                } finally { s.close() }
            }
            shot("mv-portrait", 412, 892, false)
            shot("mv-full", 892, 412, true)
        } finally {
            Plat.impl = real; I18n.set(keepLang); ThemePref.set(0); Engine.state.value = keepState; Plugins.delete(pid)
        }
    }
}
