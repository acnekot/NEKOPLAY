package cc.catsuki.nekoplay

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asSkiaBitmap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.click
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.unit.dp
import org.jetbrains.skia.EncodedImageFormat
import org.jetbrains.skia.Image
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals

@OptIn(ExperimentalTestApi::class)
class CoverTransitionSettingTest {
    private fun withPrefs(block: () -> Unit) {
        TestEnv.init()
        val prefs = Plat.prefs("ui")
        val lang = prefs.getString("lang", I18n.AUTO) ?: I18n.AUTO
        val mode = prefs.getString("me_coverTransition", null)
        val anim = AnimStyle.exportJson()
        val slide = MotionEffects.playerSlide
        try {
            I18n.set(I18n.ZH_CN)
            AnimStyle.style = 2
            MotionEffects.coverTransition = CoverTransition.ZOOM
            block()
        } finally {
            I18n.set(lang)
            MotionEffects.playerSlide = slide
            AnimStyle.importJson(anim)
            prefs.edit().putString("me_coverTransition", mode).apply()
        }
    }

    @Test fun appearanceChipsSelectAndSaveTheTransition() = withPrefs {
        val nav = Nav()
        for (pal in listOf(Dark, Light)) runComposeUiTest {
            setContent {
                CompositionLocalProvider(LocalPal provides pal, LocalNav provides nav) {
                    LazyColumn(Modifier.size(412.dp, 556.dp).testTag("look").background(pal.page), state = rememberLazyListState(100),
                        contentPadding = PaddingValues(horizontal = 18.dp, vertical = 18.dp)) {
                        settingsLookSection(nav, pal, pal.dark)
                    }
                }
            }
            waitForIdle()
            System.getenv("NEKO_RETURN_SHOTS")?.let { path ->
                val out = File(path).apply { mkdirs() }
                val tag = if (pal.dark) "dark" else "light"
                Image.makeFromBitmap(onNodeWithTag("look").captureToImage().asSkiaBitmap()).use { image ->
                    image.encodeToData(EncodedImageFormat.PNG)!!.use { File(out, "appearance-$tag.png").writeBytes(it.bytes) }
                }
            }
            // 不同系统的字体宽度不同，按标签定位按钮后点击其中心。
            for (choice in listOf(CoverTransition.PUSH, CoverTransition.FADE, CoverTransition.CUT, CoverTransition.ZOOM)) {
                onNodeWithText(choice.label).performTouchInput { click() }
                waitForIdle()
                assertEquals(choice, MotionEffects.coverTransition)
                MotionEffects.load()
                assertEquals(choice, MotionEffects.coverTransition)
            }
        }
    }

    @Test fun motionPresetRoundTripsAndIgnoresUnknownValues() = withPrefs {
        val prefs = Plat.prefs("ui")
        prefs.edit().putString("me_coverTransition", "FUTURE").apply()
        MotionEffects.load()
        assertEquals(CoverTransition.ZOOM, MotionEffects.coverTransition)
        MotionEffects.coverTransition = CoverTransition.PUSH
        val preset = AnimStyle.exportJson()
        MotionEffects.reset()
        assertEquals(CoverTransition.ZOOM, MotionEffects.coverTransition)
        AnimStyle.importJson(preset)
        AnimStyle.importJson("{}")
        AnimStyle.importJson("""{"coverTransition":"FUTURE"}""")
        MotionEffects.load()
        assertEquals(CoverTransition.PUSH, MotionEffects.coverTransition)
    }
}
