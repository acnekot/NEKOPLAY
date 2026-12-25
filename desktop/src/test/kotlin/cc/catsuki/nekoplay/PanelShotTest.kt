package cc.catsuki.nekoplay

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.unit.Density
import cc.catsuki.nekoplay.ui.player.sleepSheet
import kotlinx.coroutines.runBlocking
import org.jetbrains.skia.EncodedImageFormat
import java.io.File
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertTrue

/** 各种底部面板各渲染一张；设了 SHOT_DIR 时存图，没设时只确认画得出来 */
class PanelShotTest {
    private val pid = "panelshot"
    private var lang = ""
    private var keep = PlayState()
    private var wide = false
    private var style = 0
    private val songs = listOf("夜航船" to "白鹭", "雨后的街角" to "林间", "风停在海边" to "南岸乐队", "晚风信箱" to "陈小树", "海盐汽水" to "七月", "长夏" to "白鹭", "旧唱片" to "林间",
        "凌晨四点的便利店" to "陈小树", "雾里" to "南岸乐队", "归途" to "七月").mapIndexed { i, (n, a) -> Track("@$pid:$i", n, a, "专辑", (186 + i * 7) * 1000L, null) }

    @BeforeTest fun setUp() {
        TestEnv.init(); Store.init(); Remote.reset()
        keep = Engine.state.value; wide = Screen.wide; style = PlayerLayout.style
        lang = Plat.prefs("ui").getString("lang", I18n.AUTO) ?: I18n.AUTO
        I18n.set(I18n.ZH_CN); SpPanel.dismiss(); YtmPanel.open = false
    }

    @AfterTest fun tearDown() {
        Plugins.delete(pid); SpPanel.dismiss(); YtmPanel.open = false
        PlayerLayout.setStyle(style); Screen.wide = wide; Engine.state.value = keep; I18n.set(lang)
    }

    @Test fun shots() {
        val dir = System.getenv("SHOT_DIR")?.let { File(it).apply { mkdirs() } }
        runBlocking {
            Plugins.importAll("""
                // @id $pid
                // @name 测试音源
                // @version 1.0.0
                // @api 4
                const now = Date.now(), min = 60000;
                const c = (id, user, content, liked, ago) => ({ id, user, uid: 'u' + id, avatar: '', content, liked, time: now - ago * min, replies: 0, reply: null, likedByMe: false });
                nk.register({ comments(id, hot, offset) { return { items: offset > 0 ? [] : [
                  c(1, '晚风不等人', '前奏一出来就想起那年夏天的海边，整个假期都在循环这首。', 1286, 60 * 26), c(2, '阿屿', '副歌那句转音听了好多遍。', 734, 60 * 50),
                  c(3, '木星来信', '下班路上单曲循环，公交车窗外正好下雨。', 310, 60 * 80), c(4, '七号月台', '第一次听是在朋友车里。', 96, 60 * 100)], total: 4 }; } });
            """.trimIndent())
        }
        Engine.state.value = PlayState(songs, 1, playing = true, queueGen = -6)
        fun shot(name: String, w: Int = 412, h: Int = 860, style: Int = 0, player: Boolean = false, pull: Offset? = null, open: (Nav) -> Unit) {
            PlayerLayout.setStyle(style); Screen.wide = w > 900
            val nav = Nav().apply { this.player = player }
            val s = ImageComposeScene(w * 2, h * 2, Density(2f)) {
                CompositionLocalProvider(LocalPal provides Dark, LocalNav provides nav) {
                    Box(Modifier.fillMaxSize().background(Dark.page)) {
                        if (player) PlayerOverlay()
                        if (w <= 900) { QueueSheet(); CommentSheet() }
                        ActionSheet(w > 900); DevicePanel(w > 900)
                    }
                }
            }
            try {
                var t = 0L
                fun pump(ms: Long) { val end = t + ms; while (t < end) { s.render(t * 1_000_000).close(); Thread.sleep(6); t += 16 } }
                pump(500); open(nav); pump(1_400)
                if (pull != null) {
                    s.sendPointerEvent(PointerEventType.Press, pull * 2f, timeMillis = t, type = PointerType.Touch)
                    for (i in 1..10) { pump(32); s.sendPointerEvent(PointerEventType.Move, (pull + Offset(0f, 19f * i)) * 2f, timeMillis = t, type = PointerType.Touch) }
                    pump(64)
                }
                s.render(t * 1_000_000).use { img ->
                    assertTrue(img.width == w * 2)
                    dir?.let { File(it, "panel-$name.png").writeBytes(img.encodeToData(EncodedImageFormat.PNG)!!.bytes) }
                }
            } finally { s.close(); SpPanel.dismiss(); YtmPanel.open = false }
        }
        shot("menu") { qualitySheet(it) }
        shot("song") { trackActions(it, songs[2]) }
        shot("queue") { it.queue = true }
        shot("queue-pull", pull = Offset(150f, 420f)) { it.queue = true }
        shot("comments") { it.comments = songs[1] }
        shot("devices") { it.devices = true }
        shot("sp-queue", style = 4, player = true) { SpPanel.queue = true }
        shot("sp-sleep", style = 4, player = true) { sleepSheet(it) }
        shot("sp-share", style = 4, player = true) { SpPanel.share = true }
        shot("ytm-queue", style = 3, player = true) { YtmPanel.open = true }
        shot("wide-menu", w = 1000, h = 640) { qualitySheet(it) }
    }
}
