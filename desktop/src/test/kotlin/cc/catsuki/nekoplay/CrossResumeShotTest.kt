package cc.catsuki.nekoplay

import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.unit.Density
import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.runBlocking
import org.jetbrains.skia.EncodedImageFormat
import java.io.File
import java.net.InetSocketAddress
import kotlin.test.Test

/** 跨端续播出图（#366）：同步成功、同步失败、首页续播提示（设了 SHOT_DIR 才跑） */
class CrossResumeShotTest {
    private fun ImageComposeScene.pump(fromMs: Long, toMs: Long) {
        var t = fromMs
        while (t <= toMs) { render(t * 1_000_000); Thread.sleep(16); t += 16 }
    }

    @Test fun shots() {
        val dir = System.getenv("SHOT_DIR") ?: return
        TestEnv.init()
        Boot.initFast()
        val out = File(dir).apply { mkdirs() }
        val now = System.currentTimeMillis()
        val song = Track("p:9", "风停在海边", "南岸乐队", "专辑", 245_000L, null)
        val others = mapOf(
            "pc1" to HandoffDevice("pc1", "书房的电脑", "desktop", song, 90_000L, false, now + 60_000L),
            "ipad1" to HandoffDevice("ipad1", "iPad Air", "ios", song, 30_000L, false, now - 3_600_000L),
        )
        var body = CrossResume.encodeState(others)
        val srv = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
            createContext("/") { ex ->
                if (ex.requestMethod == "PUT") { body = ex.requestBody.readBytes().decodeToString(); ex.sendResponseHeaders(201, -1); ex.close(); return@createContext }
                val b = body.encodeToByteArray()
                ex.sendResponseHeaders(200, b.size.toLong()); ex.responseBody.use { it.write(b) }
            }
            start()
        }
        val real = Plat.impl
        val phone = object : PlatImpl by real { override val name = "android" }
        val keepLang = Plat.prefs("ui").getString("lang", I18n.AUTO) ?: I18n.AUTO
        val keepUrl = Backup.url
        I18n.set(I18n.ZH_CN)
        val keepState = Engine.state.value
        val good = "http://127.0.0.1:${srv.address.port}/dav"
        // 一个没人在听的端口：连不上，用来出「同步失败」的样子
        val dead = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).let { val p = it.address.port; it.stop(0); "http://127.0.0.1:$p/dav" }
        data class Shot(val name: String, val dark: Boolean, val url: String, val pages: List<Page>)
        val page = listOf(Page.Settings, Page.SetSub("data"), Page.CrossResume)
        val shots = listOf(
            Shot("handoff-synced-dark", true, good, page), Shot("handoff-synced-light", false, good, page),
            Shot("handoff-failed-dark", true, dead, page), Shot("handoff-failed-light", false, dead, page),
            Shot("handoff-banner-dark", true, good, emptyList()),
        )
        try {
            for (sh in shots) {
                Plat.impl = phone
                ThemePref.set(if (sh.dark) 2 else 1)
                Backup.url = sh.url
                Engine.state.value = PlayState(listOf(Track("p:1", "雨后的街角", "林间", "专辑", 200_000L, null)), 0)
                Engine.position.value = 12_000L
                PlayerBus.openSeq.value = 0
                runBlocking { CrossResume.syncNow() }
                val s = ImageComposeScene(412 * 2, 892 * 2, Density(2f)) { NekoTheme { Root() } }
                try {
                    s.pump(0, 200)
                    if (Onboard.showing) Onboard.finish()
                    Keys.nav?.let { nav ->
                        nav.stack.clear(); nav.tab = 0; nav.lyrics = false
                        sh.pages.forEach { nav.push(it) }
                    }
                    // 进页面时会自动再同步一次：等它结束，拍到的是最后的状态
                    var t = 216L
                    while (CrossResume.syncing && t < 30_000L) { s.pump(t, t + 480); t += 496 }
                    s.pump(t, t + 2_500)
                    val img = s.render((t + 2_516) * 1_000_000L)
                    File(out, "${sh.name}.png").writeBytes(img.encodeToData(EncodedImageFormat.PNG)!!.bytes)
                } finally { s.close() }
            }
        } finally {
            srv.stop(0); Plat.impl = real; I18n.set(keepLang); ThemePref.set(0); Backup.url = keepUrl
            Engine.state.value = keepState
        }
    }
}
