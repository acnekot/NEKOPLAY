package cc.catsuki.nekoplay

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.runBlocking
import org.jetbrains.skia.EncodedImageFormat
import java.io.File
import kotlin.test.Test
import cc.catsuki.nekoplay.ui.settings.BackupPage
import cc.catsuki.nekoplay.ui.settings.DownloadsPage

/** 临时：在改动前后两个版本上各渲染一遍同样的界面，存图做对比（设 SHOT_DIR 才跑） */
class CompareShotsTest {
    private val dir = System.getenv("SHOT_DIR")?.let { File(it).apply { mkdirs() } }
    private val errs = StringBuilder()

    private fun shot(name: String, w: Int = 412, h: Int = 860, frames: Int = 40, nav: Nav = Nav(), body: @Composable () -> Unit) {
        val d = dir ?: return
        runCatching {
            val scene = ImageComposeScene(w * 2, h * 2, Density(2f)) {
                CompositionLocalProvider(LocalPal provides Dark, LocalNav provides nav) {
                    Box(Modifier.fillMaxSize().background(Dark.page)) { body() }
                }
            }
            try {
                var img = scene.render(0)
                repeat(frames) { Thread.sleep(25); img = scene.render((it + 1) * 50_000_000L) }
                File(d, "$name.png").writeBytes(img.encodeToData(EncodedImageFormat.PNG)!!.bytes)
            } finally { scene.close() }
        }.onFailure { errs.append("$name: ${it.stackTraceToString().take(1500)}\n\n") }
    }

    private val script = """
        // @id _cmp
        // @name Compare
        // @type source
        // @version 1.0.0
        // @api 4
        let pick = null;
        const t = (id) => ({ id: String(id), title: ['夜に駆ける', 'More than a Happy ending', 'Make Me Feel', '群青', 'アイドル', 'Lemon'][id % 6], artist: 'YOASOBI', duration: 200000 + id * 1000 });
        nk.register({
          search() { return []; }, stream() { return null; },
          dailyStyles() { return [{ id: '1000', name: '曲风', tags: [{ id: '10001', name: '流行' }, { id: '10002', name: '摇滚' }, { id: '10003', name: '民谣' }, { id: '10004', name: '电音' }, { id: '10005', name: '说唱' }, { id: '10006', name: '古典' }] }, { id: '2000', name: '情绪', tags: [{ id: '20001', name: '放松' }, { id: '20002', name: '快乐' }] }]; },
          dailyStyleSongs() { return { items: pick ? [t(1), t(2), t(3), t(4)] : [], picked: pick }; },
          setDailyStyle(group, tags) { pick = { group, tags: tags.slice() }; },
        });
    """.trimIndent()

    @Test fun compareShots(): Unit = runBlocking {
        if (dir == null) return@runBlocking
        TestEnv.init()
        val tracks = (0 until 8).map { Track("$it", listOf("夜に駆ける", "More than a Happy ending", "Make Me Feel", "群青", "アイドル", "Lemon")[it % 6], "YOASOBI", "A", 180_000L + it * 7_000L, null) }
        val st = PlayState(queue = tracks, index = 1, playing = true, format = "flac", kbps = 0)

        Engine.state.value = st
        shot("01-播放列表", nav = Nav().apply { queue = true }) { QueueSheet() }

        shot("02-封面沉浸播放页") { CoverPlayerBody(tracks[1], st, true, { 0f }) {} }

        val s = Plugins.importAll(script)
        try {
            shot("03-日推标签和历史日推", h = 200) {
                val nav = LocalNav.current
                Column(Modifier.padding(18.dp)) { DailyTabs(nav, 0); Spacer(Modifier.height(18.dp)); Row { DailyHistoryBtn(nav) } }
            }
            SourceApi.setDailyStyle("1000", listOf("10004"))
            shot("04-风格日推页") { DailyStylePage() }
        } finally { Plugins.delete(s.id) }

        shot("05-搜索页") { SearchPage() }

        shot("06-输入弹窗", nav = Nav().apply { input = InputSpec("新建歌单", "歌单名称") {} }) { InputDialog() }

        Updater.dialog = Updater.Info(true, "v0.9.0", "统一全应用的按钮和间距\n修复若干问题", null, "https://example.com")
        shot("07-更新弹窗") { UpdateDialog(false) }
        Updater.dialog = null

        PluginConsent.req = PluginConsent.Req(PluginPerms.Inspect("demo", "示例插件", "1.0.0", 4, setOf("net"), listOf("api.example.com"), setOf("net"), false), "file", { _, _ -> }, {})
        shot("08-插件授权弹窗") { PluginConsentDialog() }
        PluginConsent.req = null

        HostAsk.queue.add(HostAsk.Req("demo", "登录示例插件", "请输入账号和密码", listOf(HostAsk.Field("u", "text", "账号"), HostAsk.Field("p", "password", "密码")), "确定", "取消", false, null))
        shot("09-插件询问弹窗") { HostAskDialog() }
        HostAsk.queue.clear()

        shot("10-备份设置页") { BackupPage() }
        shot("11-下载管理页") { DownloadsPage() }

        Engine.state.value = PlayState()
        if (errs.isNotEmpty()) File(dir, "errors.txt").writeText(errs.toString())
    }
}
