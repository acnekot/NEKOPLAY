package cc.catsuki.nekoplay

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asSkiaBitmap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.unit.dp
import org.jetbrains.skia.EncodedImageFormat
import org.jetbrains.skia.Image
import java.io.File
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** 构建版本号：平时不显示，关于页点一下版本号才出来；崩溃记录里也带着（设了 SHOT_DIR 时存图） */
@OptIn(ExperimentalTestApi::class)
class BuildNumberTest {
    private var oldLang = I18n.AUTO

    @BeforeTest fun init() {
        TestEnv.init()
        oldLang = Plat.prefs("ui").getString("lang", I18n.AUTO) ?: I18n.AUTO
        I18n.set(I18n.ZH_CN); Debug.saveDev(false)
    }

    @AfterTest fun tearDown() { I18n.set(oldLang); Debug.saveDev(false) }

    @Test fun textNamesTheChannel() {
        assertEquals("20261228.1 · Beta", BuildNumber.text("20261228.1", "beta", true))
        assertEquals("20261228.2 · Nightly", BuildNumber.text("20261228.2", "nightly", true))
        assertEquals("20261228.13 · Canary", BuildNumber.text("20261228.13", "canary", true))
        assertEquals("20261228 · 未发布", BuildNumber.text("20261228", "", true))
        assertEquals("20261228 · 本地构建", BuildNumber.text("20261228", "", false))
    }

    /** 这一包里真的写进去了，外面的版本号还是 x.y.z */
    @Test fun thisBuildHasBothNumbers() {
        assertTrue(Regex("""\d{8}(\.\d+)?""").matches(BuildMeta.BUILD), BuildMeta.BUILD)
        assertFalse(BuildMeta.BUILD in Updater.current, "平时显示的版本里不带构建版本号")
        val crash = CrashLog.format("crash", "main", 0L, "boom")
        assertTrue("version: $APP_VERSION · build ${BuildNumber.raw} · " in crash, crash)
    }

    private fun ComposeUiTest.shot(name: String) {
        val dir = System.getenv("SHOT_DIR") ?: return
        Image.makeFromBitmap(onNodeWithTag("page").captureToImage().asSkiaBitmap()).use { img ->
            img.encodeToData(EncodedImageFormat.PNG)!!.use { File(dir).mkdirs(); File(dir, "$name.png").writeBytes(it.bytes) }
        }
    }

    @Test fun aboutPageShowsItAfterOneTap() = runComposeUiTest {
        setContent {
            CompositionLocalProvider(LocalPal provides Light, LocalNav provides Nav()) {
                Box(Modifier.size(412.dp, 760.dp).testTag("page").background(Light.page)) { SettingsPage("about") }
            }
        }
        waitForIdle()
        val number = "构建版本号 ${BuildNumber.text}"
        onNodeWithText(number).assertDoesNotExist()
        shot("about-1")
        onNodeWithText(Updater.current).performClick()
        waitForIdle()
        onNodeWithText(number).assertExists()
        assertFalse(Debug.dev, "点一下不会打开开发者选项")
        shot("about-2")
        repeat(Debug.UNLOCK_TAPS - 1) { onNodeWithText(Updater.current).performClick(); waitForIdle() }
        assertTrue(Debug.dev, "连点照样能打开开发者选项")
        onNodeWithText(number).assertExists()
    }
}
