package cc.catsuki.nekoplay

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asSkiaBitmap
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.DesktopComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.runDesktopComposeUiTest
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import org.jetbrains.skia.EncodedImageFormat
import org.jetbrains.skia.Image
import java.io.File
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** 设置 → 关于：信息完整显示，换行只落在两节内容之间（设了 SHOT_DIR 时存图） */
@OptIn(ExperimentalTestApi::class)
class WholeTextTest {
    private var oldLang = I18n.AUTO

    @BeforeTest fun init() {
        TestEnv.init(); Boot.initFast()
        oldLang = Plat.prefs("ui").getString("lang", I18n.AUTO) ?: I18n.AUTO
    }

    @AfterTest fun reset() { I18n.set(oldLang) }

    /** 每个字宽等于字号 */
    private fun fit(text: String, max: Int, sep: Regex = WholeLines.INFO) = WholeLines.fit(text, sep, max, 10f) { s, size -> (s.length * size).toInt() }

    @Test fun breaksOnlyBetweenUnits() {
        assertEquals("Redmi K70 / Android 16", fit("Redmi K70 / Android 16", 220).text)
        assertEquals("Redmi K70 / Android 16\nSDK 36", fit("Redmi K70 / Android 16 / SDK 36", 230).text, "行尾不留斜杠")
        assertEquals("Redmi K70\nAndroid 16\nSDK 36", fit("Redmi K70 / Android 16 / SDK 36", 100).text)
        assertEquals(10f, fit("Redmi K70 / Android 16 / SDK 36", 100).size, "每一节都放得下就不缩字")
    }

    @Test fun sentenceBreaksAfterPunctuation() {
        assertEquals("功能还会变，\n也可能出问题", fit("功能还会变，也可能出问题", 70, WholeLines.CLAUSE).text)
        assertEquals("Alpha version.\nIt may change", fit("Alpha version. It may change", 150, WholeLines.CLAUSE).text)
    }

    @Test fun shrinksWhenOneUnitIsTooWide() {
        val r = fit("nekoplay.catsuki.cc/privacy.html", 200)
        assertEquals("nekoplay.catsuki.cc/privacy.html", r.text)
        assertTrue(r.text.length * r.size <= 200f && r.size > 5.9f, "缩到刚好放下：${r.size}")
    }

    private fun DesktopComposeUiTest.layouts(): Map<String, TextLayoutResult> {
        val out = LinkedHashMap<String, TextLayoutResult>()
        fun walk(n: SemanticsNode) {
            val text = n.config.getOrNull(SemanticsProperties.Text)?.firstOrNull()?.text
            val got = ArrayList<TextLayoutResult>()
            if (text != null && n.config.getOrNull(SemanticsActions.GetTextLayoutResult)?.action?.invoke(got) == true) out[text] = got.first()
            n.children.forEach(::walk)
        }
        runOnIdle { walk(onRoot(useUnmergedTree = true).fetchSemanticsNode()) }
        return out
    }

    private fun DesktopComposeUiTest.shot(name: String) {
        val dir = System.getenv("SHOT_DIR") ?: return
        File(dir).mkdirs()
        File(dir, "$name.png").writeBytes(Image.makeFromBitmap(onRoot().captureToImage().asSkiaBitmap()).encodeToData(EncodedImageFormat.PNG)!!.bytes)
    }

    @Test fun aboutPageShowsEverythingWhole() {
        for (w in listOf(320, 360, 412)) for (font in listOf(1f, 1.3f, 2f)) for (lang in listOf(I18n.ZH_CN, I18n.ZH_TW, I18n.EN, I18n.JA)) runDesktopComposeUiTest(w * 2, 3600) {
            I18n.set(lang)
            val nav = Nav()
            setContent {
                CompositionLocalProvider(LocalDensity provides Density(2f, font)) {
                    NekoTheme {
                        CompositionLocalProvider(LocalNav provides nav) {
                            val p = c
                            LazyColumn(Modifier.fillMaxSize().background(p.page).padding(horizontal = 18.dp)) { settingsAboutSection(nav, p) }
                        }
                    }
                }
            }
            waitForIdle()
            // 点一下版本号，构建版本号那行也要露出来
            onNodeWithText(Updater.current, useUnmergedTree = true).performClick()
            waitForIdle()
            shot("about-$w-$font-$lang")
            val at = "$w 宽 / 字号 $font / $lang"
            val all = layouts()
            val lines = all.keys.flatMap { it.lines() }
            val units = Plat.impl.deviceInfo().split(WholeLines.INFO) + BuildNumber.text.split(WholeLines.INFO) + Signing.pretty.split("  ") +
                listOf(Updater.current, "nekoplay.catsuki.cc", "github.com/acnekot/NEKOPLAY", "nekoplay.catsuki.cc/privacy.html", "All Rights Reserved", "LICENSE")
            units.forEach { u -> assertTrue(lines.any { u in it }, "$at「$u」要完整地在一行里：$lines") }
            // 除了自己分好的行，不能再被挤断或挤掉
            all.forEach { (text, r) ->
                assertEquals(text.lines().size, r.lineCount, "$at「$text」不能从中间断开")
                assertTrue(r.multiParagraph.maxIntrinsicWidth <= r.size.width + 1f, "$at「$text」被截掉了")
            }
        }
    }
}
