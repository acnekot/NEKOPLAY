package cc.catsuki.nekoplay

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import org.jetbrains.skia.EncodedImageFormat
import java.io.File
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals

/** 曲目行 VIP 小标位置（歌名后 / 歌手前 / 行尾 / 不显示）和歌单序号：设置存得住，各种组合画得出来（设了 SHOT_DIR 时存图） */
class TrackRowVipPosTest {
    @AfterTest fun tearDown() { UiPref.vipPos = UiPref.VIP_AFTER_TITLE; UiPref.trackNum = false; UiPref.save() }

    @Test fun prefsRoundTrip() {
        TestEnv.init()
        UiPref.vipPos = UiPref.VIP_BEFORE_ARTIST; UiPref.trackNum = true; UiPref.save()
        UiPref.vipPos = UiPref.VIP_AFTER_TITLE; UiPref.trackNum = false
        UiPref.load()
        assertEquals(UiPref.VIP_BEFORE_ARTIST, UiPref.vipPos)
        assertEquals(true, UiPref.trackNum)
        Plat.prefs("ui").edit().putInt("vipPos", 99).apply()
        UiPref.load()
        assertEquals(UiPref.VIP_HIDDEN, UiPref.vipPos, "存了越界的值时退回到范围内")
    }

    @Test fun shots() {
        TestEnv.init()
        val dir = System.getenv("SHOT_DIR")?.let { File(it).apply { mkdirs() } }
        val keepLang = Plat.prefs("ui").getString("lang", I18n.AUTO) ?: I18n.AUTO
        I18n.set(I18n.ZH_CN)
        val songs = listOf(
            Triple("Perpetual Reflection", "crayvxn", false), Triple("Recursion", "crayvxn", true), Triple("Path of Ascension", "LEVEL NINE / nuphory", true),
            Triple("Ghost Ray", "Qlarabelle / crayvxn / Yuta Imai", false), Triple("Particle Arts", "Virtual Self", true), Triple("EON BREAK", "Virtual Self", true),
            Triple("Dreams of Yesterday", "月代彩", false), Triple("雨后的街角", "林间", false), Triple("风停在海边", "南岸乐队", true), Triple("夜航船", "白鹭", false),
        ).mapIndexed { i, (n, a, v) -> Track("vp$i", n, a, "专辑", (186 + i * 13) * 1000L, null, vip = v) }
        val names = listOf("after-title", "before-artist", "row-end", "hidden")
        try {
            for ((pal, mode) in listOf(Dark to "dark", Light to "light")) for (pos in 0..3) for (num in listOf(false, true)) {
                if (num && pos != UiPref.VIP_BEFORE_ARTIST && pos != UiPref.VIP_AFTER_TITLE) continue
                UiPref.vipPos = pos; UiPref.trackNum = num
                val dens = 2f
                val s = ImageComposeScene((412 * dens).toInt(), (720 * dens).toInt(), Density(dens)) {
                    CompositionLocalProvider(LocalPal provides pal) {
                        Box(Modifier.fillMaxSize().background(pal.page)) {
                            Column(Modifier.padding(horizontal = 18.dp)) {
                                Group(tr("歌曲列表"))
                                SetLine("VIP 标识位置", null) {
                                    ChipRow(listOf("歌名后", "歌手前", "行尾", "不显示").map { tr(it) }, pos) { }
                                }
                                SwitchRow("歌单显示序号", null, num) { }
                                songs.forEachIndexed { i, t -> TrackRow(t, i == 1, num = i + 1, numDigits = songs.size.toString().length) { } }
                            }
                        }
                    }
                }
                try {
                    var t = 0L
                    while (t <= 1_600) { s.render(t * 1_000_000); Thread.sleep(8); t += 16 }
                    val img = s.render(1_616L * 1_000_000)
                    dir?.resolve("$mode-${names[pos]}${if (num) "-num" else ""}.png")?.writeBytes(img.encodeToData(EncodedImageFormat.PNG)!!.bytes)
                } finally { s.close() }
            }
        } finally { I18n.set(keepLang) }
    }
}
