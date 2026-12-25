package cc.catsuki.nekoplay

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.runComposeUiTest
import cc.catsuki.nekoplay.ui.settings.LocalMusicPage
import cc.catsuki.nekoplay.ui.settings.LocalSeg
import java.io.File
import kotlin.test.Test

/** 音乐目录不存在时打开「本地音乐」：自动扫描失败也不能把异常漏出去，页面照常显示 */
class LocalMusicMissingFolderTest {
    @OptIn(ExperimentalTestApi::class)
    @Test fun opensWhenTheMusicFolderIsMissing() {
        TestEnv.init()
        val home = System.getProperty("user.home")
        val before = LocalMusic.list.value
        System.setProperty("user.home", File(home, "no-such-home").path)
        LocalMusic.list.value = emptyList()
        I18n.set(I18n.ZH_CN)
        try {
            runComposeUiTest {
                setContent { CompositionLocalProvider(LocalPal provides Dark, LocalNav provides Nav()) { LocalMusicPage(LocalSeg.SCAN) } }
                waitUntil(timeoutMillis = 5_000) { !LocalMusic.scanning }
                waitForIdle()
                onNodeWithText("重新扫描").assertExists()
            }
        } finally { System.setProperty("user.home", home); LocalMusic.list.value = before; I18n.set(I18n.AUTO) }
    }
}
