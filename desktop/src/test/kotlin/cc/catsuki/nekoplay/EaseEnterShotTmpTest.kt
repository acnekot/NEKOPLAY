package cc.catsuki.nekoplay

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.runBlocking
import org.jetbrains.skia.EncodedImageFormat
import org.json.JSONObject
import java.io.File
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals

/** 临时出图，不进主线 */
class EaseEnterShotTmpTest {
    private val songs = listOf("夜航船" to "白鹭", "雨后的街角" to "林间", "风停在海边" to "南岸乐队", "晚风信箱" to "陈小树", "海盐汽水" to "七月", "长夏" to "白鹭", "旧唱片" to "林间",
        "凌晨四点的便利店" to "陈小树", "雾里" to "南岸乐队", "归途" to "七月", "纸灯笼" to "白鹭", "远山" to "林间", "慢车" to "南岸乐队", "十一月" to "陈小树", "玻璃港" to "七月", "回声" to "白鹭")
        .mapIndexed { i, (n, a) -> Track("ease:$i", n, a, "专辑", (186 + i * 7) * 1000L, null) }
    private val dir = File(System.getenv("SHOT_DIR") ?: "build/shots").apply { mkdirs() }
    private val old = File(System.getenv("OLD_JS")).readText()
    private val new = File(System.getenv("NEW_JS")).readText()

    private fun scene(w: Int, h: Int, pal: Pal, body: @Composable () -> Unit) = ImageComposeScene(w * 2, h * 2, Density(2f)) {
        CompositionLocalProvider(LocalPal provides pal, LocalNav provides Nav()) {
            Box(Modifier.fillMaxSize().background(pal.page).onPlaced { OriginBus.updateHost(it) }) { body() }
        }
    }

    private fun list(name: String, pal: Pal) {
        AnimStyle.applyPlugin(runBlocking { Plugins.activeMotionProfile() })
        val at = listOf(60, 120, 200, 320, 900)
        repeat(3) { round ->
            val s = scene(412, 860, pal) {
                LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(horizontal = 18.dp, vertical = 12.dp)) { itemsIndexed(songs) { i, t -> TrackRow(t, i == 1) { } } }
            }
            try {
                val t0 = System.nanoTime(); val left = ArrayDeque(at)
                while (left.isNotEmpty()) {
                    val now = System.nanoTime() - t0
                    val img = s.render(now)
                    val ms = now / 1_000_000
                    if (ms >= left.first()) {
                        val want = left.removeFirst()
                        if (round == 2) { File(dir, "$name-${want}ms.png").writeBytes(img.encodeToData(EncodedImageFormat.PNG)!!.bytes); println("SHOT $name want=$want real=$ms") }
                    }
                    img.close(); Thread.sleep(2)
                }
            } finally { s.close() }
        }
    }

    private fun page(name: String, h: Int, pal: Pal, body: @Composable () -> Unit) {
        val s = scene(412, h, pal, body)
        try {
            val t0 = System.nanoTime()
            while (System.nanoTime() - t0 < 3_000_000_000) { s.render(System.nanoTime() - t0).close(); Thread.sleep(10) }
            s.render(3_100_000_000).use { File(dir, "$name.png").writeBytes(it.encodeToData(EncodedImageFormat.PNG)!!.bytes) }
        } finally { s.close() }
    }

    private fun alpha() = runBlocking { Plugins.activeMotionProfile()!!.second.getJSONObject("effects").getDouble("listMinAlpha") }

    @Test fun shots() {
        TestEnv.init(); Store.init()
        val lang = Plat.prefs("ui").getString("lang", I18n.AUTO) ?: I18n.AUTO
        I18n.set(I18n.ZH_CN)
        try {
            // 装着旧版、没动过设置 → 更新后跟新默认
            runBlocking { Plugins.importAll(old) }
            assertTrueName("osu!stable 动效引擎"); near(0.45, alpha())
            list("old", Dark)
            runBlocking { Plugins.importAll(new) }
            assertTrueName("缓动进入动效"); near(0.0, alpha())
            assertEquals(1, Plugins.list.value.count { it.id == "osu_motion" })
            list("new", Dark); list("new-light", Light)
            page("settings", 1300, Dark) { PluginPageScreen("osu_motion") }
            page("detail", 860, Dark) { PluginDetailScreen("osu_motion") }
            // 旧版里自己选过下滑方式和预设 → 更新后不变
            for ((key, a) in listOf("soft" to 0.45, "instant" to 1.0)) runBlocking {
                val o = Plugins.importAll(old)
                o.call("onAction", "scroll", JSONObject().put("key", key)); o.call("onAction", "preset", JSONObject().put("key", "stable_tail"))
                Plugins.importAll(new)
                near(a, alpha()); assertEquals("长留尾", Plugins.activeMotionProfile()!!.second.getString("presetLabel"))
                println("KEEP $key ok")
            }
            // 点「恢复默认」→ 新默认
            runBlocking { Plugins.get("osu_motion")!!.call("onAction", "reset", JSONObject()) }
            near(0.0, alpha()); println("RESET ok")
        } finally { AnimStyle.applyPlugin(null); Plugins.delete("osu_motion"); I18n.set(lang) }
    }

    private fun near(a: Double, b: Double) = check(abs(a - b) < 1e-6) { "要 $a，得到 $b" }
    private fun assertTrueName(n: String) = assertEquals(n, Plugins.get("osu_motion")!!.name)
}
