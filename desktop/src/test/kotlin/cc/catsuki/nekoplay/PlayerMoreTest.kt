package cc.catsuki.nekoplay

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Density
import kotlinx.coroutines.runBlocking
import org.jetbrains.skia.EncodedImageFormat
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/** 播放页「更多」分区面板（#105）：头部大按钮、列表顺序、插件隐藏 / 插入照常生效 */
class PlayerMoreTest {
    private val t = Track("123", "Wounds Will Heal", "Blksmiith", "DIGITAL TWIN", 168_000, null,
        artists = listOf("a1" to "Blksmiith"), albumId = "77")

    @Test fun headAndOrder() {
        TestEnv.init()
        val nav = Nav()
        playerMore(nav, t)
        val s = assertNotNull(nav.sheet)
        val head = assertNotNull(s.head)
        assertEquals("Wounds Will Heal", head.title)
        val big = head.actions.map { it.id }
        assertEquals("addToPlaylist", big.first())
        assertEquals("device", big.last())
        val labels = s.items.map { it.label }
        val lead = listOf("下一首播放", "加入播放队列", "歌手：Blksmiith", "专辑：DIGITAL TWIN", "相似歌曲")
        assertEquals(lead, labels.take(5))
        assertTrue(labels[5].startsWith("音质："), "第 6 项应当是音质：$labels")
        assertEquals(listOf("效果器 / 均衡器", "播放页设置"), labels.subList(6, 8))
        assertTrue(labels[8].startsWith("定时关闭"))
        assertEquals("播放设置", labels[9])
        assertFalse("添加到歌单…" in labels, "已经在大按钮里，列表里不重复")
        assertTrue(labels.indexOf("查看评论") > 9, "其余内置项排在后面")
        assertTrue(s.items.take(10).all { it.icon != null }, "前面几项都有图标")
    }

    /** 投到别的设备上时，「播放设备」那格写着那台的名字；切回本机又变回来 */
    @Test fun deviceActionNamesTheDevice() {
        TestEnv.init()
        val nav = Nav()
        fun dev(): SheetAction { playerMore(nav, t); return nav.sheet!!.head!!.actions.first { it.id == "device" } }
        try {
            CastTargets.devices.value = listOf(CastDevice("p", "tv", "客厅电视"))
            assertEquals("播放设备" to false, dev().let { it.label to it.on })
            CastTargets.devices.value = listOf(CastDevice("p", "tv", "客厅电视", active = true))
            assertEquals("客厅电视" to true, dev().let { it.label to it.on })
            dev().run()
            assertTrue(nav.devices, "点了打开播放设备面板")
        } finally { CastTargets.devices.value = emptyList() }
    }

    private val script = """
        // @id _test_more
        // @name Test More
        // @type feature
        // @feature _more
        // @version 1.0.0
        // @api 3
        nk.registerFeature({
          manifest() { return { type: 'feature', feature: '_more' }; },
          actions: [{ id: 'x', title: 'AFTER-Q', after: 'quality' }],
          menu: { hide: ['addToPlaylist'] },
          async onAction() { return {}; },
        });
    """.trimIndent()

    @Test fun pluginHideAndPlacement() = runBlocking {
        TestEnv.init()
        val s = Plugins.importAll(script)
        try {
            s.start()
            val nav = Nav()
            playerMore(nav, t)
            val sheet = assertNotNull(nav.sheet)
            assertFalse(sheet.head!!.actions.any { it.id == "addToPlaylist" }, "隐藏 addToPlaylist 时大按钮也不显示")
            val labels = sheet.items.map { it.label }
            assertEquals("AFTER-Q", labels[labels.indexOfFirst { it.startsWith("音质：") } + 1])
        } finally { Plugins.delete(s.id) }
    }

    /** 渲染一遍分区面板，设了 SHOT_DIR 时存图 */
    @Test fun renders() {
        TestEnv.init()
        val nav = Nav()
        playerMore(nav, t)
        val scene = ImageComposeScene(412 * 2, 860 * 2, Density(2f)) {
            CompositionLocalProvider(LocalPal provides Dark, LocalNav provides nav) {
                Box(Modifier.fillMaxSize().background(Dark.page)) { ActionSheet() }
            }
        }
        try {
            var img = scene.render(0)
            repeat(30) { img = scene.render((it + 1) * 50_000_000L) }
            System.getenv("SHOT_DIR")?.let { File(it).apply { mkdirs() }.resolve("player-more.png").writeBytes(img.encodeToData(EncodedImageFormat.PNG)!!.bytes) }
        } finally { scene.close() }
    }
}
