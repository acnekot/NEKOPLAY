package cc.catsuki.nekoplay

import com.sun.jna.Callback
import com.sun.jna.CallbackReference
import com.sun.jna.Pointer
import com.sun.jna.Structure
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.awt.EventQueue
import java.util.concurrent.atomic.AtomicBoolean

/**
 * macOS 顶部菜单栏歌词：
 * - 通过 MacObjC（JNA 调 AppKit）创建 NSStatusItem，不依赖额外原生库
 * - 常态显示当前句歌词（前奏 / 无歌词时显示「歌名 - 歌手」，超长句平滑横向滚动）
 * - 鼠标悬停时就地切换为 4 个播控图标按钮（上一首 / 播放暂停 / 下一首 / 喜欢），移开后恢复歌词
 * - 可通过 -Dnekoplay.mac.menubarLyric=off 禁用
 */
internal object MacMenuBarLyric {
    private val off = System.getProperty("nekoplay.mac.menubarLyric") == "off"
    private const val VARIABLE_LENGTH = -1.0
    private const val CONTROLS_WIDTH = 112.0
    private const val BTN_W = 28.0
    private const val BTN_H = 22.0
    // NSTrackingMouseEnteredAndExited (0x01) | NSTrackingActiveAlways (0x80) | NSTrackingInVisibleRect (0x200)
    private const val TRACKING_OPTS = 0x281L

    @Structure.FieldOrder("x", "y", "w", "h")
    class NSRect(
        @JvmField var x: Double = 0.0,
        @JvmField var y: Double = 0.0,
        @JvmField var w: Double = 0.0,
        @JvmField var h: Double = 0.0,
    ) : Structure(), Structure.ByValue

    private interface VoidEventCb : Callback {
        fun invoke(self: Pointer?, sel: Pointer?, arg: Pointer?)
    }

    @Volatile private var hovered = false
    @Volatile private var statusItem: Pointer? = null
    @Volatile private var targetObj: Pointer? = null
    @Volatile private var trackingArea: Pointer? = null
    private val ctrlBtns = arrayOfNulls<Pointer>(4)
    private var lastRendered = ""
    private var lastHoverState = false
    private var lastPlaying = false
    private var lastLiked = false

    private val onEnter = object : VoidEventCb {
        override fun invoke(self: Pointer?, sel: Pointer?, arg: Pointer?) {
            if (!TaskbarLyric.hoverControls) return
            hovered = true
            applyDisplayOnMain()
        }
    }
    private val onExit = object : VoidEventCb {
        override fun invoke(self: Pointer?, sel: Pointer?, arg: Pointer?) {
            hovered = false
            applyDisplayOnMain()
        }
    }
    private val onPrev = object : VoidEventCb {
        override fun invoke(self: Pointer?, sel: Pointer?, arg: Pointer?) {
            EventQueue.invokeLater { runCatching { TaskbarLyric.runAction(TaskbarLyric.HoverBtn.PREV) } }
        }
    }
    private val onToggle = object : VoidEventCb {
        override fun invoke(self: Pointer?, sel: Pointer?, arg: Pointer?) {
            EventQueue.invokeLater { runCatching { TaskbarLyric.runAction(TaskbarLyric.HoverBtn.TOGGLE) } }
        }
    }
    private val onNext = object : VoidEventCb {
        override fun invoke(self: Pointer?, sel: Pointer?, arg: Pointer?) {
            EventQueue.invokeLater { runCatching { TaskbarLyric.runAction(TaskbarLyric.HoverBtn.NEXT) } }
        }
    }
    private val onLike = object : VoidEventCb {
        override fun invoke(self: Pointer?, sel: Pointer?, arg: Pointer?) {
            EventQueue.invokeLater { runCatching { TaskbarLyric.runAction(TaskbarLyric.HoverBtn.LIKE) } }
        }
    }

    @Volatile private var currentText = ""
    @Volatile private var currentPlaying = false
    @Volatile private var currentLiked = false

    private fun ensureTargetClass(): Pointer? {
        MacObjC.cls("NekoMenuBarLyricTarget")?.let { return it }
        val nsObj = MacObjC.cls("NSObject") ?: return null
        val allocPair = MacObjC.fn("objc_allocateClassPair") ?: return null
        val addMethod = MacObjC.fn("class_addMethod") ?: return null
        val regPair = MacObjC.fn("objc_registerClassPair") ?: return null
        val cls = allocPair.invokePointer(arrayOf(nsObj, "NekoMenuBarLyricTarget", 0L)) ?: return null
        val methods = listOf(
            "mouseEntered:" to onEnter,
            "mouseExited:" to onExit,
            "onPrev:" to onPrev,
            "onToggle:" to onToggle,
            "onNext:" to onNext,
            "onLike:" to onLike,
        )
        for ((selName, cb) in methods) {
            val imp = CallbackReference.getFunctionPointer(cb)
            addMethod.invokeInt(arrayOf(cls, MacObjC.sel(selName), imp, "v@:@"))
        }
        regPair.invokeVoid(arrayOf(cls))
        return cls
    }

    private fun symbolImage(name: String): Pointer? {
        val nsImg = MacObjC.cls("NSImage") ?: return null
        return MacObjC.msg(nsImg, "imageWithSystemSymbolName:accessibilityDescription:", MacObjC.str(name), null)
    }

    private fun makeCtrlButton(index: Int, symbol: String, fallback: String, actionSel: String, target: Pointer): Pointer? {
        val btnCls = MacObjC.cls("NSButton") ?: return null
        val alloc = MacObjC.msg(btnCls, "alloc") ?: return null
        val btn = MacObjC.msg(alloc, "initWithFrame:", NSRect(index * BTN_W, 0.0, BTN_W, BTN_H)) ?: return null
        MacObjC.msgVoid(btn, "setBordered:", 0)
        MacObjC.msgVoid(btn, "setTarget:", target)
        MacObjC.msgVoid(btn, "setAction:", MacObjC.sel(actionSel))
        val img = symbolImage(symbol)
        if (img != null) {
            MacObjC.msgVoid(btn, "setImage:", img)
            MacObjC.msgVoid(btn, "setTitle:", MacObjC.str(""))
        } else {
            MacObjC.msgVoid(btn, "setTitle:", MacObjC.str(fallback))
        }
        MacObjC.msgVoid(btn, "setHidden:", 1)
        return btn
    }

    private fun ensureStatusItemOnMain() {
        if (statusItem != null) return
        val bar = MacObjC.msg(MacObjC.cls("NSStatusBar"), "systemStatusBar") ?: return
        val item = MacObjC.msg(bar, "statusItemWithLength:", VARIABLE_LENGTH) ?: return
        MacObjC.msgVoid(item, "retain")
        val button = MacObjC.msg(item, "button") ?: return
        val tgtCls = ensureTargetClass() ?: return
        val tgt = MacObjC.msg(MacObjC.msg(tgtCls, "alloc"), "init") ?: return

        val areaCls = MacObjC.cls("NSTrackingArea")
        val area = if (areaCls != null) {
            val a = MacObjC.msg(areaCls, "alloc")
            MacObjC.msg(a, "initWithRect:options:owner:userInfo:", NSRect(0.0, 0.0, 0.0, 0.0), TRACKING_OPTS, tgt, null)
        } else null
        if (area != null) MacObjC.msgVoid(button, "addTrackingArea:", area)

        val specs = listOf(
            Triple("backward.end.fill", "⏮", "onPrev:"),
            Triple("play.fill", "▶", "onToggle:"),
            Triple("forward.end.fill", "⏭", "onNext:"),
            Triple("heart", "♡", "onLike:"),
        )
        specs.forEachIndexed { idx, (sym, fb, sel) ->
            val b = makeCtrlButton(idx, sym, fb, sel, tgt)
            ctrlBtns[idx] = b
            if (b != null) MacObjC.msgVoid(button, "addSubview:", b)
        }

        statusItem = item
        targetObj = tgt
        trackingArea = area
        lastRendered = ""
        lastHoverState = false
    }

    private fun removeStatusItemOnMain() {
        val item = statusItem ?: return
        val bar = MacObjC.msg(MacObjC.cls("NSStatusBar"), "systemStatusBar")
        if (bar != null) MacObjC.msgVoid(bar, "removeStatusItem:", item)
        MacObjC.msgVoid(item, "release")
        targetObj?.let { MacObjC.msgVoid(it, "release") }
        trackingArea?.let { MacObjC.msgVoid(it, "release") }
        for (i in ctrlBtns.indices) ctrlBtns[i] = null
        statusItem = null
        targetObj = null
        trackingArea = null
        hovered = false
        lastRendered = ""
    }

    private fun applyDisplayOnMain() {
        val item = statusItem ?: return
        val button = MacObjC.msg(item, "button") ?: return
        val showBtns = hovered && TaskbarLyric.hoverControls
        if (showBtns) {
            if (!lastHoverState) {
                MacObjC.msgVoid(button, "setTitle:", MacObjC.str(""))
                MacObjC.msgVoid(item, "setLength:", CONTROLS_WIDTH)
                ctrlBtns.forEach { b -> if (b != null) MacObjC.msgVoid(b, "setHidden:", 0) }
                lastHoverState = true
            }
            if (lastPlaying != currentPlaying) {
                lastPlaying = currentPlaying
                ctrlBtns[1]?.let { b ->
                    val img = symbolImage(if (currentPlaying) "pause.fill" else "play.fill")
                    if (img != null) MacObjC.msgVoid(b, "setImage:", img)
                    else MacObjC.msgVoid(b, "setTitle:", MacObjC.str(if (currentPlaying) "⏸" else "▶"))
                }
            }
            if (lastLiked != currentLiked) {
                lastLiked = currentLiked
                ctrlBtns[3]?.let { b ->
                    val img = symbolImage(if (currentLiked) "heart.fill" else "heart")
                    if (img != null) MacObjC.msgVoid(b, "setImage:", img)
                    else MacObjC.msgVoid(b, "setTitle:", MacObjC.str(if (currentLiked) "♥" else "♡"))
                }
            }
        } else {
            if (lastHoverState) {
                ctrlBtns.forEach { b -> if (b != null) MacObjC.msgVoid(b, "setHidden:", 1) }
                MacObjC.msgVoid(item, "setLength:", VARIABLE_LENGTH)
                lastHoverState = false
                lastRendered = ""
            }
            if (lastRendered != currentText) {
                lastRendered = currentText
                MacObjC.msgVoid(button, "setTitle:", MacObjC.str(currentText))
            }
        }
    }

    /** 挂到桌面端生命周期：返回卸载函数 */
    fun attach(): () -> Unit {
        if (off || !MacObjC.isMac || !MacObjC.ok || !MacObjC.canMain) return {}
        TaskbarLyric.ensureLoaded()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val active = AtomicBoolean(true)
        var cachedTrackId: String? = null
        var cachedLines: List<LyricLine> = emptyList()
        var lastRev = LyricCache.rev.value

        val job: Job = scope.launch {
            while (isActive && active.get()) {
                val enabled = TaskbarLyric.on
                val st = Now.state.value
                val track = st.current
                if (!enabled || track == null) {
                    if (statusItem != null) MacObjC.main { removeStatusItemOnMain() }
                    delay(350L)
                    continue
                }
                val rev = LyricCache.rev.value
                if (track.id != cachedTrackId || rev != lastRev) {
                    cachedTrackId = track.id
                    lastRev = rev
                    cachedLines = LyricCache.peek(track.id) ?: runCatching { LyricCache.get(track.id) }.getOrDefault(emptyList())
                }
                val pos = Now.position.value + LyricOffset.song(track.id) + AudioOut.lyricMs
                val (primary, _) = TaskbarLyric.pickDisplay(track, cachedLines, pos)
                if (primary.isEmpty()) {
                    if (statusItem != null && !hovered) MacObjC.main { removeStatusItemOnMain() }
                    delay(300L)
                    continue
                }
                val idx = Lrc.indexAt(cachedLines, pos)
                val lineStart = cachedLines.getOrNull(idx)?.ms ?: 0L
                val lineEnd = cachedLines.getOrNull(idx + 1)?.ms ?: (lineStart + 4000L)
                val maxUnits = (TaskbarLyric.maxWidth / 7).coerceAtLeast(12)
                currentText = TaskbarLyric.marqueeWindow(
                    primary,
                    maxUnits,
                    (pos - lineStart).coerceAtLeast(0L),
                    (lineEnd - lineStart).coerceAtLeast(2500L),
                    TaskbarLyric.marquee,
                )
                currentPlaying = Now.isPlaying
                currentLiked = track.id in Store.likedIds.value
                MacObjC.main {
                    ensureStatusItemOnMain()
                    applyDisplayOnMain()
                }
                delay(220L)
            }
        }

        return {
            active.set(false)
            job.cancel()
            MacObjC.main { removeStatusItemOnMain() }
        }
    }
}
