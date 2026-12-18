package cc.catsuki.nekoplay

import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.unit.Density
import org.jetbrains.skia.EncodedImageFormat
import java.io.File
import kotlin.test.Test

/** 临时：头像菜单、歌词偏移面板、曲库合并后的本地音乐 / 统计 / 识曲小字，深浅色各拍一张（设了 SHOT_DIR 才存图） */
class AvatarMenuShotsTest {
    private fun ImageComposeScene.pump(fromMs: Long, toMs: Long) {
        var t = fromMs
        while (t <= toMs) { render(t * 1_000_000); Thread.sleep(16); t += 16 }
    }

    @Test fun shots() {
        val dir = System.getenv("SHOT_DIR")?.let { File(it).apply { mkdirs() } } ?: return
        TestEnv.init()
        Boot.initFast()
        if (Onboard.showing) Onboard.finish()
        I18n.set(I18n.ZH_CN)
        val real = Plat.impl
        Plat.impl = object : PlatImpl by real { override val name = "android" }
        val tmp = kotlin.io.path.createTempDirectory("shots").toFile()
        fun local(i: Int, title: String, artist: String, lrc: String? = null): Track {
            val f = File(tmp, "$i.mp3").apply { writeBytes(ByteArray(8)) }
            lrc?.let { File(tmp, "$i.lrc").writeText(it) }
            return Track("local:$i", title, artist, "专辑", 200_000L, null, src = f.toURI().toString())
        }
        val lrc = listOf("[00:30.00]窗外的雨停了一会", "[00:36.00]街灯一盏一盏亮起来", "[00:42.00]你说的话还在耳边", "[00:48.00]像一首没唱完的歌", "[00:54.00]我把它慢慢记下来")
            .joinToString("\n")
        val song = local(0, "夜航船", "白鹭", lrc)
        val scanned = listOf(song, local(1, "雨后的街角", "林间"), local(2, "风停在海边", "南岸乐队"), local(3, "晚风信箱", "陈小树"))
        val dls = listOf("海盐汽水" to "七月", "Lament Rain" to "Ashrount", "旧唱片" to "白鹭").mapIndexed { i, (n, a) ->
            val f = File(tmp, "dl$i.flac").apply { writeBytes(ByteArray(8)) }
            DlItem(Track("dl$i", n, a, "专辑", 210_000L, null), f.path, "flac", 24_000_000L + i * 3_000_000L, System.currentTimeMillis() - i * 3_600_000L)
        }
        LocalMusic.list.value = scanned
        Downloads.items.value = dls
        Stats.songs.value = mapOf(song.id to Stats.Song(song, 37, 6_800), dls[0].track.id to Stats.Song(dls[0].track, 21, 4_100))
        Stats.days.value = mapOf(Stats.today() to 2_520L, "2026-12-17" to 8_000L)
        RecognizeHistory.load()
        RecognizeHistory.list.value = listOf(RecognizeHistory.Entry(dls[1].track, System.currentTimeMillis(), 0), RecognizeHistory.Entry(song, System.currentTimeMillis() - 86_400_000L, 0))
        Engine.state.value = PlayState(queue = listOf(song), index = 0, playing = false)
        Engine.position.value = 43_000L
        LyricOffset.set(song.id, 300)
        val keepMode = ThemePref.mode
        try {
            for ((mode, tag) in listOf(2 to "dark", 1 to "light")) {
                ThemePref.mode = mode
                for (shot in listOf("menu", "menu-guest", "library", "local", "offset")) {
                    Store.profile.value = if (shot == "menu") Profile("10086", "好奇猫a", "") else null
                    val s = ImageComposeScene(412 * 2, 892 * 2, Density(2f)) { NekoTheme { Root() } }
                    try {
                        s.pump(0, 200)
                    if (Onboard.showing) Onboard.finish()
                        Keys.nav?.let { nav ->
                            nav.stack.clear(); nav.tab = 1
                            when (shot) {
                                "menu", "menu-guest" -> nav.menu = true
                                "local" -> nav.push(Page.Local)
                                "offset" -> offsetSheet(nav, song)
                            }
                        }
                        s.pump(216, 1_800)
                        val img = s.render(1_816L * 1_000_000)
                        File(dir, "$shot-$tag.png").writeBytes(img.encodeToData(EncodedImageFormat.PNG)!!.bytes)
                    } finally { s.close() }
                }
            }
        } finally {
            Plat.impl = real; Store.profile.value = null; ThemePref.mode = keepMode; LyricOffset.set(song.id, 0)
            LocalMusic.list.value = emptyList(); Downloads.items.value = emptyList(); Engine.state.value = PlayState()
        }
    }
}
