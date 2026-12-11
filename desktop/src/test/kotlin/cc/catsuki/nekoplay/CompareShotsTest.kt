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
          heartbeat(id) { return [t(1), t(2)]; },
        });
    """.trimIndent()

    @Test fun compareShots(): Unit = runBlocking {
        if (dir == null) return@runBlocking
        TestEnv.init()
        I18n.set(I18n.ZH_CN)
        val s = Plugins.importAll(script)
        try {
            val names = listOf("夜に駆ける", "More than a Happy ending", "Make Me Feel", "群青", "アイドル", "Lemon")
            val tracks = (0 until 8).map { Track(Plugins.wrap(s.id, "$it"), names[it % 6], "YOASOBI", "A", 180_000L + it * 7_000L, null) }
            val st = PlayState(queue = tracks, index = 1, playing = true, format = "flac", kbps = 0)
            Store.playlists.value = listOf(Playlist(Plugins.wrap(s.id, "77"), "我喜欢的音乐", 10, null, liked = true))
            Engine.state.value = st
            shot("01-播放列表", nav = Nav().apply { queue = true }) { QueueSheet() }
            shot("02-封面沉浸播放页") { CoverPlayerBody(tracks[1], st, true, { 0f }) {} }
            shot("03-电脑版播放页", w = 1100, h = 700) { WidePlayerBody(tracks[1], st, false) {} }
            shot("04-评论", h = 500) { CommentsBody(tracks[1]) {} }
            shot("05-历史日推按钮", h = 120) { Column(Modifier.padding(18.dp)) { Row { DailyHistoryBtn(LocalNav.current) } } }
            shot("06-风格选择面板") { DailyStylePage() }
            shot("07-筛选标签和小按钮", h = 260) {
                Column(Modifier.padding(18.dp)) {
                    ChipRow(listOf("单曲", "专辑", "歌手", "歌单", "视频"), 0) {}
                    Spacer(Modifier.height(16.dp))
                    MultiChipRow(listOf("流行", "摇滚", "电音", "说唱"), { it == 1 || it == 2 }) {}
                    Spacer(Modifier.height(16.dp))
                    Row { LinkBtn("清空待播") {}; Spacer(Modifier.padding(start = 6.dp)); LinkBtn("全部", 13) {} }
                }
            }
            shot("08-输入弹窗", nav = Nav().apply { input = InputSpec("新建歌单", "歌单名称") {} }) { InputDialog() }

            Updater.dialog = Updater.Info(true, "v0.9.0", "统一全应用的按钮和间距\n修复若干问题", null, "https://example.com")
            shot("09-更新弹窗") { UpdateDialog(false) }
            Updater.dialog = null

            PluginConsent.req = PluginConsent.Req(PluginPerms.Inspect("demo", "示例插件", "1.0.0", 4, setOf("net"), listOf("api.example.com"), setOf("net"), false), "file", { _, _ -> }, {})
            shot("10-插件授权弹窗") { PluginConsentDialog() }
            PluginConsent.req = null

            HostAsk.queue.add(HostAsk.Req("demo", "登录示例插件", "请输入账号和密码", listOf(HostAsk.Field("u", "text", "账号"), HostAsk.Field("p", "password", "密码")), "确定", "取消", false, null))
            shot("11-插件询问弹窗") { HostAskDialog() }
            HostAsk.queue.clear()
        } finally { Plugins.delete(s.id); Engine.state.value = PlayState(); Store.playlists.value = emptyList() }
        if (errs.isNotEmpty()) File(dir, "errors.txt").writeText(errs.toString())
    }
}
