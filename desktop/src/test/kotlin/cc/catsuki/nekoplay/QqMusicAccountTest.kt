package cc.catsuki.nekoplay

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Density
import kotlinx.coroutines.runBlocking
import org.jetbrains.skia.EncodedImageFormat
import org.json.JSONObject
import java.io.File
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** 官方 QQ 音乐插件的账号页，在真实插件环境里画一遍（不联网）。插件目录的找法同 [PluginRepoTest]，没有或还没到 1.12 就跳过；设了 SHOT_DIR 时存图 */
class QqMusicAccountTest {
    private val real by lazy { TestEnv.init(); Plat.impl }
    private var lang = ""

    @BeforeTest fun setUp() {
        TestEnv.init(); check(real === Plat.impl); Store.init()
        lang = Plat.prefs("ui").getString("lang", I18n.AUTO) ?: I18n.AUTO
        I18n.set(I18n.ZH_CN)
    }
    @AfterTest fun tearDown() {
        Plugins.get("qqmusic")?.let { s -> KEYS.forEach { s.writeStoreRaw(it, null) } }
        Plugins.delete("qqmusic"); I18n.set(lang); Plat.impl = real
    }

    private fun shot(name: String, w: Int, h: Int, page: @Composable () -> Unit) {
        val dir = System.getenv("SHOT_DIR") ?: return
        UiScene(w * 2, h * 2, Density(2f)) {
            CompositionLocalProvider(LocalPal provides Dark, LocalNav provides Nav()) { Box(Modifier.fillMaxSize().background(Dark.page)) { page() } }
        }.use {
            for (i in 0..150) { it.render(i * 16L).close(); Thread.sleep(8) }
            val png = it.render(2_600L).use { img -> img.encodeToData(EncodedImageFormat.PNG)!!.bytes }
            File(dir).mkdirs(); File(dir, "$name.png").writeBytes(png)
        }
    }

    @Test fun loginAndVipAccountsAreSeparate() = runBlocking<Unit> {
        val dir = System.getenv("NEKOPLAY_PLUGINS_DIR")?.takeIf { it.isNotBlank() }?.let(::File)
            ?: listOf("NEKOPLAY_PLUGINS", "nekoplay_plugins").map { File(TestEnv.repo.parentFile, it) }.firstOrNull { File(it, "index.json").isFile }
        val text = dir?.let { File(it, "qqmusic.js") }?.takeIf { it.isFile }?.readText().orEmpty()
        if ("setVipFrom" !in text) { println("QqMusicAccountTest：插件目录里没有带会员账号的 QQ 音乐，跳过"); return@runBlocking }
        val vault = mutableMapOf<String, String>()
        Plat.impl = object : PlatImpl by real {
            override val sourceSessionVault = object : SourceSessionVault {
                override fun read(key: String) = vault[key]
                override fun write(key: String, value: String?) { if (value == null) vault.remove(key) else vault[key] = value }
            }
        }
        // 都换成连不上的地址：这里只看本机这一段
        val s = Plugins.importAll(text.replace("https://u.y.qq.com", "https://127.0.0.1:1").replace("https://c.y.qq.com", "https://127.0.0.1:1"))
        KEYS.forEach { s.writeStoreRaw(it, null) }
        s.writeStoreRaw("cred", """{"id":10001,"key":"KEY_MAIN","type":2,"nick":"好奇猫a","avatar":"https://127.0.0.1:1/a.jpg","euin":"E1"}""")
        s.close().join()
        assertEquals(listOf("账号"), PluginExtV4.settingsOf(s).map { it.title }, "设置里只留一个入口")
        shot("qq-page", 412, 420) { PluginPageScreen("qqmusic") }
        suspend fun page() = Plugins.renderPage("qqmusic", JSONObject()).toString()
        page().let { assertTrue("好奇猫a" in it && "沿用登录账号" in it, it); assertFalse("KEY_MAIN" in it); assertFalse("扫码登录" in it) }
        Plugins.dispatchPageAction("qqmusic", "setVipFrom", JSONObject().put("value", "own"))
        page().let { assertTrue("扫码登录" in it && "未登录" in it, it) }
        vault["qqmusic:vip"] = JSONObject().put("credential", JSONObject().put("id", 20002).put("key", "KEY_VIP").put("type", 2)).toString()
        s.close().join()
        s.writeStoreRaw("vipCard", """{"name":"会员小号","avatar":""}""")
        page().let { assertTrue("会员小号" in it && "换一个账号" in it, it); assertFalse("KEY_VIP" in it) }
        shot("qq-page-own", 412, 520) { PluginPageScreen("qqmusic") }
    }

    private companion object { val KEYS = listOf("cred", "vipFrom", "vipCard", "allowTrial", "streamLog") }
}
