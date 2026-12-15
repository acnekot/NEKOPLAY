package cc.catsuki.nekoplay

import com.sun.jna.Callback
import com.sun.jna.Function
import com.sun.jna.Memory
import com.sun.jna.NativeLibrary
import com.sun.jna.Pointer
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ConcurrentLinkedQueue

/**
 * macOS：用 JNA 直接调 Objective-C 运行时（objc_msgSend）和 GCD 主队列，不用另带原生库。
 * AppKit / WebKit 的对象只能在主线程（AppKit 线程，不是 AWT 的 EDT）上碰，所以一律经 [main] 派发过去。
 * 其他系统上 [ok] 为 false，所有调用都直接返回 null / 0。
 */
internal object MacObjC {
    val isMac = System.getProperty("os.name").orEmpty().lowercase().contains("mac")
    private val objc: NativeLibrary? by lazy { if (!isMac) null else runCatching { NativeLibrary.getInstance("objc") }.getOrNull() }
    private val proc: NativeLibrary? by lazy { if (!isMac) null else runCatching { NativeLibrary.getProcess() }.getOrNull() }
    private val send: Function? by lazy { runCatching { objc?.getFunction("objc_msgSend") }.getOrNull() }
    private val sels = ConcurrentHashMap<String, Pointer>()
    val ok get() = send != null

    /** libobjc 里的普通 C 函数（objc_getClass、class_addMethod 等） */
    fun fn(name: String): Function? = runCatching { objc?.getFunction(name) }.getOrNull()
    fun cls(name: String): Pointer? = fn("objc_getClass")?.invokePointer(arrayOf(name))
    fun sel(name: String): Pointer? = sels[name] ?: fn("sel_registerName")?.invokePointer(arrayOf(name))?.also { sels[name] = it }

    /** [recv sel:args…]，返回对象指针；BOOL 参数传 Int 0 / 1，NSInteger 传 Long，结构体传 Structure.ByValue */
    fun msg(recv: Pointer?, sel: String, vararg args: Any?): Pointer? = if (recv == null) null else send?.invokePointer(arrayOf(recv, sel(sel), *args))
    fun msgLong(recv: Pointer?, sel: String, vararg args: Any?): Long = if (recv == null) 0L else send?.invokeLong(arrayOf(recv, sel(sel), *args)) ?: 0L
    /** 返回 double 的方法（arm64 和 x86_64 都走普通 objc_msgSend） */
    fun msgDouble(recv: Pointer?, sel: String, vararg args: Any?): Double = if (recv == null) 0.0 else send?.invokeDouble(arrayOf(recv, sel(sel), *args)) ?: 0.0
    /** 返回小结构体（NSSize / NSPoint 这类 16 字节以内、两个 CGFloat 的）方法；32 字节的 NSRect 在 x86_64 要走 _stret，别用这个 */
    fun <T : com.sun.jna.Structure> msgStruct(recv: Pointer?, sel: String, type: Class<T>, vararg args: Any?): T? =
        if (recv == null) null else runCatching { type.cast(send?.invoke(type, arrayOf(recv, sel(sel), *args))) }.getOrNull()
    /** AppKit 导出的 NSString 常量（NSFontAttributeName 等），读不到时用 [fallback] 现造一个同值的 NSString */
    fun constStr(symbol: String, fallback: String): Pointer? =
        runCatching { proc?.getGlobalVariableAddress(symbol)?.getPointer(0) }.getOrNull() ?: str(fallback)
    fun msgVoid(recv: Pointer?, sel: String, vararg args: Any?) { if (recv != null) send?.invokeVoid(arrayOf(recv, sel(sel), *args)) }

    /** Kotlin 字符串 → NSString（autorelease，只在当次主线程任务里用） */
    fun str(s: String): Pointer? {
        val b = s.toByteArray(Charsets.UTF_8)
        val m = Memory(b.size + 1L).apply { write(0, b, 0, b.size); setByte(b.size.toLong(), 0) }
        return msg(cls("NSString"), "stringWithUTF8String:", m)
    }
    /** NSString → Kotlin 字符串 */
    fun jstr(ns: Pointer?): String? = msg(ns, "UTF8String")?.getString(0, "UTF-8")

    // ---------- 派发到 AppKit 主线程 ----------
    private interface Job : Callback { fun invoke(ctx: Pointer?) }
    private val jobs = ConcurrentLinkedQueue<() -> Unit>()
    // JNA 回调要一直有强引用，否则被回收后原生层一调就崩
    private val drain = object : Job {
        override fun invoke(ctx: Pointer?) {
            while (true) {
                val j = jobs.poll() ?: break
                runCatching { j() }.onFailure { Debug.log("macobjc", 0, 0, "main", it.toString()) }
            }
        }
    }
    private val mainQ: Pointer? by lazy { runCatching { proc?.getGlobalVariableAddress("_dispatch_main_q") }.getOrNull() }
    private val asyncF: Function? by lazy { runCatching { proc?.getFunction("dispatch_async_f") }.getOrNull() }

    /** 能派发到主线程（拿到了 GCD 主队列） */
    val canMain get() = mainQ != null && asyncF != null

    /** 在主线程上异步执行（dispatch_async_f 到主队列）；不是 macOS 或拿不到主队列时什么都不做 */
    fun main(block: () -> Unit) {
        val q = mainQ ?: return
        val f = asyncF ?: return
        jobs += block
        f.invokeVoid(arrayOf(q, null, drain))
    }

    /**
     * AWT 窗口对应的 NSWindow。优先从 AWT 的 peer 里读（需要启动参数打开 java.desktop 的几个内部包，见 desktop/build.gradle.kts），
     * 读不到时在主线程按标题在 NSApp.windows 里找唯一的一个。只能在主线程调用。
     */
    fun nsWindow(w: java.awt.Window): Pointer? = peerPtr(w) ?: byTitle(w.let { (it as? java.awt.Frame)?.title ?: (it as? java.awt.Dialog)?.title })

    private fun peerPtr(w: java.awt.Window): Pointer? = runCatching {
        val peer = java.awt.Component::class.java.getDeclaredField("peer").apply { isAccessible = true }.get(w) ?: return null
        val pw = peer.javaClass.getMethod("getPlatformWindow").apply { isAccessible = true }.invoke(peer) ?: return null
        var c: Class<*>? = pw.javaClass
        while (c != null) {
            val f = runCatching { c.getDeclaredField("ptr") }.getOrNull()
            if (f != null) { f.isAccessible = true; val p = f.getLong(pw); return if (p != 0L) Pointer(p) else null }
            c = c.superclass
        }
        null
    }.getOrNull()

    private fun byTitle(title: String?): Pointer? {
        if (title.isNullOrEmpty()) return null
        val app = msg(cls("NSApplication"), "sharedApplication") ?: return null
        val wins = msg(app, "windows") ?: return null
        val n = msgLong(wins, "count")
        var found: Pointer? = null
        for (i in 0 until n) {
            val w = msg(wins, "objectAtIndex:", i) ?: continue
            if (jstr(msg(w, "title")) == title) { if (found != null) return null; found = w }
        }
        return found
    }
}
