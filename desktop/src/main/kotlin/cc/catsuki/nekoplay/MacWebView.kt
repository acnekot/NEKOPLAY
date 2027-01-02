package cc.catsuki.nekoplay

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.sun.jna.Callback
import com.sun.jna.Function
import com.sun.jna.NativeLibrary
import com.sun.jna.Pointer
import com.sun.jna.Structure
import java.util.concurrent.ConcurrentHashMap

/**
 * macOS 的网页登录：用系统自带的 WKWebView（WebKit.framework），不用打包 JavaFX，也不用另带原生库。
 * AWT 在 macOS 上没有可嵌入的原生子视图，所以登录页开在一个单独的系统窗口里；登录界面里显示提示和「切到登录窗口」按钮。
 * 行为和 Windows 的 WebView2 一致：每次跳转把地址报回来，匹配 stopOn 的跳转直接拦下（免得页面自己用掉登录 code），
 * cookieUrl 域名下定时读 document.cookie 报回来，clearCookie 先清掉旧账号的 Cookie。
 */
internal object MacWebView {
    @Structure.FieldOrder("x", "y", "w", "h")
    class NSRect(@JvmField var x: Double = 0.0, @JvmField var y: Double = 0.0, @JvmField var w: Double = 0.0, @JvmField var h: Double = 0.0) : Structure(), Structure.ByValue

    // 系统框架在 dyld 共享缓存里，磁盘上没有文件，用绝对路径 dlopen 才稳；留着引用免得被卸载
    private var webkit: NativeLibrary? = null
    val available: Boolean by lazy {
        MacObjC.isMac && MacObjC.ok && runCatching {
            webkit = NativeLibrary.getInstance("/System/Library/Frameworks/WebKit.framework/WebKit")
            MacObjC.cls("WKWebView") != null
        }.onFailure { Debug.log("webview", 0, 0, "mac", it.toString()) }.getOrDefault(false)
    }

    private val sessions = ConcurrentHashMap<Long, Session>()
    private fun of(self: Pointer?) = self?.let { sessions[Pointer.nativeValue(it)] }

    // ---------- Objective-C 方法实现（IMP）：self, _cmd, 参数… ----------
    private interface Imp1 : Callback { fun invoke(self: Pointer?, cmd: Pointer?, a: Pointer?) }
    private interface Imp2 : Callback { fun invoke(self: Pointer?, cmd: Pointer?, a: Pointer?, b: Pointer?) }
    private interface Imp3 : Callback { fun invoke(self: Pointer?, cmd: Pointer?, a: Pointer?, b: Pointer?, c: Pointer?) }
    private interface Imp4R : Callback { fun invoke(self: Pointer?, cmd: Pointer?, a: Pointer?, b: Pointer?, c: Pointer?, d: Pointer?): Pointer? }

    /** userContentController:didReceiveScriptMessage: —— 页面里 window.webkit.messageHandlers.nk.postMessage(JSON 字符串) */
    private val onMsg = object : Imp2 {
        override fun invoke(self: Pointer?, cmd: Pointer?, a: Pointer?, b: Pointer?) {
            val s = of(self) ?: return
            val body = MacObjC.jstr(MacObjC.msg(b, "body")) ?: return
            runCatching { s.message(org.json.JSONObject(body)) }
        }
    }

    /** webView:decidePolicyForNavigationAction:decisionHandler: —— 每次跳转（含服务器重定向）先问这里；decisionHandler 是 block，必须且只能调一次 */
    private val onPolicy = object : Imp3 {
        override fun invoke(self: Pointer?, cmd: Pointer?, a: Pointer?, b: Pointer?, c: Pointer?) {
            var allow = true
            try {
                val url = MacObjC.jstr(MacObjC.msg(MacObjC.msg(MacObjC.msg(b, "request"), "URL"), "absoluteString")).orEmpty()
                val frame = MacObjC.msg(b, "targetFrame")
                val main = frame == null || (MacObjC.msgLong(frame, "isMainFrame") and 0xFFL) != 0L
                allow = of(self)?.decide(url, main) ?: true
            } finally {
                // block 布局：isa(8) flags(4) reserved(4) invoke(8)…；invoke(block, WKNavigationActionPolicy)
                c?.let { blk -> runCatching { Function.getFunction(blk.getPointer(16)).invokeVoid(arrayOf(blk, if (allow) 1L else 0L)) } }
            }
        }
    }

    /** webView:createWebViewWithConfiguration:forNavigationAction:windowFeatures: —— 弹新窗口的链接改在当前页打开 */
    private val onCreate = object : Imp4R {
        override fun invoke(self: Pointer?, cmd: Pointer?, a: Pointer?, b: Pointer?, c: Pointer?, d: Pointer?): Pointer? {
            MacObjC.msg(c, "request")?.let { MacObjC.msg(a, "loadRequest:", it) }
            return null
        }
    }

    /** windowWillClose: —— 用户关了登录窗口 */
    private val onClose = object : Imp1 {
        override fun invoke(self: Pointer?, cmd: Pointer?, a: Pointer?) { of(self)?.closed() }
    }

    /** 运行时注册一个 NSObject 子类，同时当脚本消息、导航、界面和窗口的委托 */
    private val handlerCls: Pointer? by lazy {
        val name = "NKWebLoginHandler"
        MacObjC.cls(name)?.let { return@lazy it }
        val c = MacObjC.fn("objc_allocateClassPair")?.invokePointer(arrayOf(MacObjC.cls("NSObject"), name, 0L)) ?: return@lazy null
        val add = MacObjC.fn("class_addMethod") ?: return@lazy null
        add.invokeInt(arrayOf(c, MacObjC.sel("userContentController:didReceiveScriptMessage:"), onMsg, "v@:@@"))
        add.invokeInt(arrayOf(c, MacObjC.sel("webView:decidePolicyForNavigationAction:decisionHandler:"), onPolicy, "v@:@@@?"))
        add.invokeInt(arrayOf(c, MacObjC.sel("webView:createWebViewWithConfiguration:forNavigationAction:windowFeatures:"), onCreate, "@@:@@@@"))
        add.invokeInt(arrayOf(c, MacObjC.sel("windowWillClose:"), onClose, "v@:@"))
        for (p in listOf("WKScriptMessageHandler", "WKNavigationDelegate", "WKUIDelegate", "NSWindowDelegate")) {
            MacObjC.fn("objc_getProtocol")?.invokePointer(arrayOf(p))?.let { MacObjC.fn("class_addProtocol")?.invokeInt(arrayOf(c, it)) }
        }
        MacObjC.fn("objc_registerClassPair")?.invokeVoid(arrayOf(c))
        c
    }

    private const val SAFARI_UA = "Mozilla/5.0 (Macintosh; Intel Mac OS X 10_15_7) AppleWebKit/605.1.15 (KHTML, like Gecko) Version/18.0 Safari/605.1.15"

    /** 一次网页登录：第一次 load 时建窗口；窗口关掉后可以 show() 重新打开（页面保留） */
    class Session(
        private val stopOn: String?,
        cookieUrl: String?,
        private val clearCookie: String?,
        private val onCookie: (String) -> Unit,
        private val onUrl: (String) -> Unit,
        private val onOpen: (Boolean) -> Unit,
        private val isolated: Boolean = false,
    ) {
        private val stopRe = stopOn?.let { runCatching { Regex(it) }.getOrNull() }
        private val cookieHost = cookieUrl?.let { runCatching { java.net.URI(it).host.orEmpty().lowercase() }.getOrDefault("") }.orEmpty()
        @Volatile private var cleared = clearCookie.isNullOrBlank()
        private var initialUrl = "about:blank"
        // 下面这些只在主线程上碰
        private var handler: Pointer? = null
        private var web: Pointer? = null
        private var win: Pointer? = null
        private var disposed = false

        fun load(url: String) = MacObjC.main {
            if (disposed) return@main
            if (initialUrl == "about:blank") initialUrl = url
            if (win == null && !create()) return@main
            navigate(url)
            front()
        }

        fun show() = MacObjC.main { if (!disposed && win != null) front() }

        fun dispose() = MacObjC.main {
            if (disposed) return@main
            disposed = true
            val h = handler; val v = web; val w = win
            handler = null; web = null; win = null
            h?.let { sessions.remove(Pointer.nativeValue(it)) }
            if (w != null) { MacObjC.msgVoid(w, "setDelegate:", null); MacObjC.msgVoid(w, "orderOut:", null) }
            if (v != null) {
                MacObjC.msgVoid(v, "stopLoading")
                MacObjC.msgVoid(v, "setNavigationDelegate:", null)
                MacObjC.msgVoid(v, "setUIDelegate:", null)
                MacObjC.msg(MacObjC.msg(v, "configuration"), "userContentController")?.let {
                    MacObjC.msgVoid(it, "removeAllUserScripts")
                    MacObjC.msgVoid(it, "removeScriptMessageHandlerForName:", MacObjC.str("nk"))
                }
            }
            if (w != null) { MacObjC.msgVoid(w, "setContentView:", null); MacObjC.msgVoid(w, "close"); MacObjC.msgVoid(w, "release") }
            v?.let { MacObjC.msgVoid(it, "release") }
            h?.let { MacObjC.msgVoid(it, "release") }
        }

        private fun create(): Boolean {
            val hc = handlerCls ?: return false
            val h = MacObjC.msg(MacObjC.msg(hc, "alloc"), "init") ?: return false
            handler = h
            sessions[Pointer.nativeValue(h)] = this
            val cfg = MacObjC.msg(MacObjC.msg(MacObjC.cls("WKWebViewConfiguration"), "alloc"), "init") ?: return false
            if (isolated) {
                MacObjC.msg(MacObjC.cls("WKWebsiteDataStore"), "nonPersistentDataStore")?.let { ds ->
                    MacObjC.msgVoid(cfg, "setWebsiteDataStore:", ds)
                }
            }
            val ucc = MacObjC.msg(cfg, "userContentController")
            MacObjC.msgVoid(ucc, "addScriptMessageHandler:name:", h, MacObjC.str("nk"))
            val us = MacObjC.msg(MacObjC.msg(MacObjC.cls("WKUserScript"), "alloc"), "initWithSource:injectionTime:forMainFrameOnly:", MacObjC.str(initJs()), 0L, 1)
            if (us != null) { MacObjC.msgVoid(ucc, "addUserScript:", us); MacObjC.msgVoid(us, "release") }
            val rect = NSRect(0.0, 0.0, 480.0, 680.0)
            val v = MacObjC.msg(MacObjC.msg(MacObjC.cls("WKWebView"), "alloc"), "initWithFrame:configuration:", rect, cfg)
            MacObjC.msgVoid(cfg, "release")
            v ?: return false
            web = v
            MacObjC.msgVoid(v, "setCustomUserAgent:", MacObjC.str(SAFARI_UA))
            MacObjC.msgVoid(v, "setNavigationDelegate:", h)
            MacObjC.msgVoid(v, "setUIDelegate:", h)
            MacObjC.msgVoid(v, "setAutoresizingMask:", 18L) // 宽高随窗口
            // NSWindowStyleMask：titled | closable | miniaturizable | resizable；NSBackingStoreBuffered = 2
            val w = MacObjC.msg(MacObjC.msg(MacObjC.cls("NSWindow"), "alloc"), "initWithContentRect:styleMask:backing:defer:", rect, 15L, 2L, 0) ?: return false
            win = w
            MacObjC.msgVoid(w, "setReleasedWhenClosed:", 0)
            MacObjC.msgVoid(w, "setTitle:", MacObjC.str(tr("登录") + " · NEKOPLAY"))
            MacObjC.msgVoid(w, "setContentView:", v)
            MacObjC.msgVoid(w, "setDelegate:", h)
            MacObjC.msgVoid(w, "center")
            return true
        }

        private fun navigate(url: String) {
            val u = MacObjC.msg(MacObjC.cls("NSURL"), "URLWithString:", MacObjC.str(url)) ?: return
            val req = MacObjC.msg(MacObjC.cls("NSURLRequest"), "requestWithURL:", u) ?: return
            MacObjC.msg(web, "loadRequest:", req)
        }

        private fun front() {
            MacObjC.msgVoid(win, "makeKeyAndOrderFront:", null)
            MacObjC.msgVoid(MacObjC.msg(MacObjC.cls("NSApplication"), "sharedApplication"), "activateIgnoringOtherApps:", 1)
            onOpen(true)
        }

        fun closed() = onOpen(false)

        /** 返回 true 放行；匹配 stopOn 的跳转、打开 App 的自定义协议都拦下，只把地址报上去 */
        fun decide(url: String, mainFrame: Boolean): Boolean {
            if (url.isEmpty()) return true
            val stop = stopRe?.containsMatchIn(url) == true
            val isWeb = url.startsWith("http:") || url.startsWith("https:") || url.startsWith("about:") || url.startsWith("data:") || url.startsWith("blob:")
            if (stop || !isWeb || mainFrame) onUrl(url)
            return !stop && isWeb
        }

        fun message(o: org.json.JSONObject) {
            when (o.optString("t")) {
                "nav" -> o.optString("u").takeIf { it.isNotEmpty() }?.let(onUrl)
                "ck" -> cookie(o.optString("c"))
            }
        }

        private fun cookie(ck: String) {
            if (!cleared && !clearCookie.isNullOrBlank()) {
                cleared = true
                if (Regex("(?:^|;\\s*)${Regex.escape(clearCookie)}=").containsMatchIn(ck)) {
                    // 先清掉旧账号的登录 Cookie 再回到登录页，方便切换账号
                    val n = org.json.JSONObject.quote(clearCookie); val back = org.json.JSONObject.quote(initialUrl)
                    val js = "(function(){var n=$n;var d=location.hostname.split('.').slice(-2).join('.');document.cookie=n+'=;Max-Age=0;path=/';" +
                        "document.cookie=n+'=;Max-Age=0;path=/;domain=.'+d;location.href=$back;})();"
                    MacObjC.main { web?.let { MacObjC.msgVoid(it, "evaluateJavaScript:completionHandler:", MacObjC.str(js), null) } }
                    return
                }
            }
            if (ck.isNotEmpty()) onCookie(ck)
        }

        private fun initJs(): String {
            val s = stopOn?.let { org.json.JSONObject.quote(it) } ?: "null"
            val ch = org.json.JSONObject.quote(cookieHost)
            return "(function(){var post=function(o){try{window.webkit.messageHandlers.nk.postMessage(JSON.stringify(o))}catch(e){}};" +
                "var s=$s;var u=location.href;post({t:'nav',u:u});if(s&&new RegExp(s).test(u)){try{window.stop()}catch(e){}}" +
                "var ch=$ch;if(ch){var h=(location.hostname||'').toLowerCase();if(h===ch||h.endsWith('.'+ch)){" +
                "var poll=function(){post({t:'ck',c:document.cookie||''})};setTimeout(poll,400);setInterval(poll,1200);}}})();"
        }
    }
}

/** DesktopPlat.WebPage 在 macOS 上用：登录页开在单独的系统窗口里，这里显示提示和「切到登录窗口」按钮 */
@Composable fun MacWebPage(
    url: String,
    modifier: Modifier,
    stopOn: String?,
    cookieUrl: String?,
    clearCookie: String?,
    onCookie: (String) -> Unit,
    onInfo: (String) -> Unit,
    intercept: (String) -> Boolean,
    isolated: Boolean = false,
) {
    val cb by rememberUpdatedState(intercept)
    val info by rememberUpdatedState(onInfo)
    val cookieCb by rememberUpdatedState(onCookie)
    var open by remember { mutableStateOf(false) }
    val s = remember {
        MacWebView.Session(
            stopOn = stopOn, cookieUrl = cookieUrl, clearCookie = clearCookie,
            onCookie = { ck -> java.awt.EventQueue.invokeLater { cookieCb(ck) } },
            onUrl = { u -> java.awt.EventQueue.invokeLater { info(u.take(120)); cb(u) } },
            onOpen = { v -> java.awt.EventQueue.invokeLater { open = v } },
            isolated = isolated,
        )
    }
    LaunchedEffect(url) { s.load(url) }
    DisposableEffect(Unit) { onDispose { s.dispose() } }
    Column(modifier.padding(20.dp), verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally) {
        T(tr(if (open) "登录页已在单独的窗口打开，在那里登录完成后这里会自动继续" else "登录窗口已关闭，点下面的按钮重新打开"), 13, c.s, lines = 3, lh = 1.5f)
        Spacer(Modifier.height(14.dp))
        OutlineBtn(tr(if (open) "切到登录窗口" else "重新打开登录窗口")) { s.show() }
    }
}
