package cc.catsuki.nekoplay

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asSkiaBitmap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.unit.dp
import org.jetbrains.skia.EncodedImageFormat
import org.jetbrains.skia.Image
import java.io.File
import kotlin.test.Test

/**
 * 风格推荐的四列标签格、设置 → 高级 这两处以前会出省略号：在手机宽度（412dp）下画一遍，
 * 设了 NEKO_SHOTS 时把图存下来给 PR 对比用
 */
@OptIn(ExperimentalTestApi::class)
class TextFitShotTest {
    private val groups = listOf(
        StyleGroup("style", "曲风", listOf(
            "hiphop" to "嘻哈/说唱", "edm" to "电音", "folk" to "民谣", "cpop" to "华语流行",
            "light" to "轻音乐", "guofeng" to "国风", "west" to "欧美流行", "rnb" to "R&B",
            "acg" to "二次元", "dj" to "DJ慢摇", "kpop" to "韩系流行", "jpop" to "日系流行",
            "rock" to "摇滚", "metal" to "金属", "jazz" to "爵士", "classic" to "古典",
        )),
        StyleGroup("mood", "情绪", listOf("calm" to "安静")),
        StyleGroup("scene", "场景", listOf("night" to "夜晚")),
        StyleGroup("lang", "语种", listOf("zh" to "华语")),
        StyleGroup("theme", "主题", listOf("game" to "游戏")),
    )

    private fun save(name: String, tag: String, test: androidx.compose.ui.test.ComposeUiTest) {
        val path = System.getenv("NEKO_SHOTS") ?: return
        val out = File(path).apply { mkdirs() }
        Image.makeFromBitmap(test.onNodeWithTag(tag).captureToImage().asSkiaBitmap()).use { image ->
            image.encodeToData(EncodedImageFormat.PNG)!!.use { File(out, "$name.png").writeBytes(it.bytes) }
        }
    }

    @Test fun styleChipsShowFullNames() {
        TestEnv.init()
        val lang = Plat.prefs("ui").getString("lang", I18n.AUTO) ?: I18n.AUTO
        I18n.set(I18n.ZH_CN)
        try {
            for (pal in listOf(Dark, Light)) runComposeUiTest {
                val nav = Nav()
                setContent {
                    CompositionLocalProvider(LocalPal provides pal, LocalNav provides nav) {
                        Box(Modifier.size(412.dp, 400.dp).testTag("panel").background(pal.page).padding(horizontal = 18.dp)) {
                            StylePanel(groups, StylePick("style", listOf("hiphop", "west", "kpop", "jpop")), onCancel = {}) { _, _ -> }
                        }
                    }
                }
                waitForIdle()
                // 名字整段都在（没被截成「嘻哈…」）
                onNodeWithText("嘻哈/说唱").assertExists()
                save("style-chips-" + if (pal.dark) "dark" else "light", "panel", this)
            }
        } finally { I18n.set(lang) }
    }

    @Test fun advancedRowsKeepTitles() {
        TestEnv.init()
        val lang = Plat.prefs("ui").getString("lang", I18n.AUTO) ?: I18n.AUTO
        I18n.set(I18n.ZH_CN)
        try {
            for (pal in listOf(Dark, Light)) runComposeUiTest {
                val nav = Nav()
                setContent {
                    CompositionLocalProvider(LocalPal provides pal, LocalNav provides nav) {
                        val scope = rememberCoroutineScope()
                        LazyColumn(Modifier.size(412.dp, 520.dp).testTag("adv").background(pal.page), contentPadding = PaddingValues(horizontal = 18.dp, vertical = 8.dp)) {
                            settingsAdvSection(nav, pal, Plat.prefs("ui"), scope, "实占(PSS) 76M · 匿名 55M · 文件 14M · 图形 9M", "") {}
                            item { NavRow("系统", null, "Android 16 · Xiaomi 24122RKC7C · arm64-v8a", icon = NIcons.phone) {} }
                        }
                    }
                }
                waitForIdle()
                save("settings-adv-" + if (pal.dark) "dark" else "light", "adv", this)
            }
        } finally { I18n.set(lang) }
    }
}
