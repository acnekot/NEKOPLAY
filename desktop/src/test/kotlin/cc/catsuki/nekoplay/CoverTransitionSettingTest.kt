package cc.catsuki.nekoplay

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import org.jetbrains.skia.EncodedImageFormat
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals

@OptIn(ExperimentalComposeUiApi::class)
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
        for (pal in listOf(Dark, Light)) {
            val scene = ImageComposeScene(824, 1112, Density(2f)) {
                CompositionLocalProvider(LocalPal provides pal, LocalNav provides nav) {
                    LazyColumn(Modifier.fillMaxSize().background(pal.page), state = rememberLazyListState(100),
                        contentPadding = PaddingValues(horizontal = 18.dp, vertical = 18.dp)) {
                        settingsLookSection(nav, pal, pal.dark)
                    }
                }
            }
            try {
                var ms = 0L
                fun frame() = scene.render(ms * 1_000_000L).also { ms += 16 }
                fun tap(x: Float, choice: CoverTransition) {
                    for (type in listOf(PointerEventType.Press, PointerEventType.Release)) {
                        scene.sendPointerEvent(type, Offset(x * 2f, 1020f), timeMillis = ms, type = PointerType.Touch)
                        repeat(2) { frame().close() }
                    }
                    assertEquals(choice, MotionEffects.coverTransition)
                    MotionEffects.load()
                    assertEquals(choice, MotionEffects.coverTransition)
                }
                repeat(6) { frame().close() }
                System.getenv("NEKO_RETURN_SHOTS")?.let { path ->
                    val out = File(path).apply { mkdirs() }
                    val tag = if (pal.dark) "dark" else "light"
                    frame().use { image ->
                        image.encodeToData(EncodedImageFormat.PNG)!!.use { File(out, "appearance-$tag.png").writeBytes(it.bytes) }
                    }
                }
                tap(142f, CoverTransition.FADE)
                tap(221f, CoverTransition.CUT)
                tap(48f, CoverTransition.ZOOM)
            } finally { scene.close() }
        }
    }

    @Test fun motionPresetRoundTripsAndIgnoresUnknownValues() = withPrefs {
        val prefs = Plat.prefs("ui")
        prefs.edit().putString("me_coverTransition", "FUTURE").apply()
        MotionEffects.load()
        assertEquals(CoverTransition.ZOOM, MotionEffects.coverTransition)
        MotionEffects.coverTransition = CoverTransition.FADE
        val preset = AnimStyle.exportJson()
        MotionEffects.reset()
        assertEquals(CoverTransition.ZOOM, MotionEffects.coverTransition)
        AnimStyle.importJson(preset)
        AnimStyle.importJson("{}")
        AnimStyle.importJson("""{"coverTransition":"FUTURE"}""")
        MotionEffects.load()
        assertEquals(CoverTransition.FADE, MotionEffects.coverTransition)
    }
}
