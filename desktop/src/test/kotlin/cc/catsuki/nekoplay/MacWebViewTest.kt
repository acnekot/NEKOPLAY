package cc.catsuki.nekoplay

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** macOS 网页登录的跳转判定（纯逻辑，不碰 WebKit）：登录完成的回调地址要拦下并上报，打开 App 的协议拦下，普通网页放行 */
class MacWebViewTest {
    private fun session(urls: MutableList<String>) = MacWebView.Session(
        stopOn = "^https://y\\.qq\\.com/portal/wx_redirect\\.html", cookieUrl = null, clearCookie = null,
        onCookie = {}, onUrl = { urls += it }, onOpen = {},
    )

    @Test fun stopsAndReportsDoneUrl() {
        val urls = mutableListOf<String>()
        val s = session(urls)
        assertFalse(s.decide("https://y.qq.com/portal/wx_redirect.html?code=abc", mainFrame = true))
        assertEquals(listOf("https://y.qq.com/portal/wx_redirect.html?code=abc"), urls)
    }

    @Test fun blocksAppSchemesButReportsThem() {
        val urls = mutableListOf<String>()
        assertFalse(session(urls).decide("wtloginmqq://ptlogin/qlogin?p=1", mainFrame = false))
        assertEquals(listOf("wtloginmqq://ptlogin/qlogin?p=1"), urls)
    }

    @Test fun allowsNormalPagesAndOnlyReportsMainFrame() {
        val urls = mutableListOf<String>()
        val s = session(urls)
        assertTrue(s.decide("https://graph.qq.com/oauth2.0/show?which=Login", mainFrame = true))
        assertTrue(s.decide("https://xui.ptlogin2.qq.com/cgi-bin/xlogin", mainFrame = false))
        assertTrue(s.decide("about:blank", mainFrame = false))
        assertEquals(listOf("https://graph.qq.com/oauth2.0/show?which=Login"), urls)
    }

    @Test fun cookieMessagesArePassedThrough() {
        val cookies = mutableListOf<String>()
        val s = MacWebView.Session(null, "https://soundcloud.com", null, onCookie = { cookies += it }, onUrl = {}, onOpen = {})
        s.message(org.json.JSONObject().put("t", "ck").put("c", "oauth_token=x; a=b"))
        s.message(org.json.JSONObject().put("t", "ck").put("c", ""))
        assertEquals(listOf("oauth_token=x; a=b"), cookies)
    }
}
