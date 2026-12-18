package cc.catsuki.nekoplay

import com.sun.jna.Callback
import com.sun.jna.CallbackReference
import com.sun.jna.Pointer
import com.sun.jna.Structure
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.awt.EventQueue
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.ceil

/**
 * macOS 顶部菜单栏歌词：
 * - 通过 MacObjC（JNA 调 AppKit）创建 NSStatusItem，不依赖额外原生库
 * - 条目宽度固定为设置里的「歌词宽度」，换句、悬停、暂停都不改宽度，不会挤动旁边的菜单栏图标；
 *   超长句按设置平滑滚动或截断，文字用实际字体量过宽度，保证放得下
 * - 有逐字时间轴时逐字高亮（已唱的字默认用主文字色，没唱的用次要文字色，两种颜色都能在设置里单独改，
 *   改完下一帧就生效）；没有逐字时整行用已唱颜色
 * - 前奏 / 无歌词时显示「歌名 - 歌手」（关闭兜底时显示 ♪ 占位，条目不消失）
 * - 鼠标停留约 150ms 后，在同一块宽度里居中换成 4 个播控按钮（上一首 / 播放暂停 / 下一首 / 喜欢），
 *   移开约 200ms 后恢复歌词；播放 / 喜欢图标随时跟状态同步，不用等悬停
 * - 关掉功能或没有在放的歌时才移除条目
 * - 可通过 -Dnekoplay.mac.menubarLyric=off 禁用
 */
internal object MacMenuBarLyric {
    private val off = System.getProperty("nekoplay.mac.menubarLyric") == "off"
    private const val BTN_W = 28.0
    private const val CTRL_COUNT = 4
    /** 状态栏按钮标题左右的内边距合计（点） */
    private const val TEXT_PAD = 14.0
    /** 估算用：菜单栏字体下半角字约 7pt，CJK 约 14pt（2 单位） */
    private const val PT_PER_UNIT = 7.0
    private const val HOVER_IN_MS = 150L
    private const val HOVER_OUT_MS = 200L
    private const val PLACEHOLDER = "♪"
    // NSTrackingMouseEnteredAndExited (0x01) | NSTrackingActiveAlways (0x80) | NSTrackingInVisibleRect (0x200)
    private const val TRACKING_OPTS = 0x281L

    @Structure.FieldOrder("x", "y", "w", "h")
    class NSRect(
        @JvmField var x: Double = 0.0,
        @JvmField var y: Double = 0.0,
        @JvmField var w: Double = 0.0,
        @JvmField var h: Double = 0.0,
    ) : Structure(), Structure.ByValue

    @Structure.FieldOrder("location", "length")
    class NSRange(
        @JvmField var location: Long = 0L,
        @JvmField var length: Long = 0L,
    ) : Structure(), Structure.ByValue

    @Structure.FieldOrder("w", "h")
    class NSSize(
        @JvmField var w: Double = 0.0,
        @JvmField var h: Double = 0.0,
    ) : Structure(), Structure.ByValue

    private interface VoidEventCb : Callback {
        fun invoke(self: Pointer?, sel: Pointer?, arg: Pointer?)
    }

    /** 后台循环算好、交给主线程画的一帧数据 */
    private data class Snap(
        val text: String,
        val sung: Int?,
        val elapsedMs: Long,
        val lineDurMs: Long,
        val marquee: Boolean,
        val width: Int,
        val playing: Boolean,
        val liked: Boolean,
        val sungHex: String,
        val unsungHex: String,
    )

    @Volatile private var snap: Snap? = null
    @Volatile private var scope: CoroutineScope? = null

    // ---- 以下只在主线程读写 ----
    private var statusItem: Pointer? = null
    private var targetObj: Pointer? = null
    private var trackingArea: Pointer? = null
    private val ctrlBtns = arrayOfNulls<Pointer>(CTRL_COUNT)
    private var mouseInside = false
    private var wantCtl = false
    private var hoverSeq = 0
    private var shownCtl = false
    private var shownLength = 0.0
    private var lastKey: Any? = null
    private var btnPlaying: Boolean? = null
    private var btnLiked: Boolean? = null
    /** 自定义颜色缓存（已 retain 的 NSColor），按 hex 取，避免每帧新建 */
    private val colorCache = HashMap<String, Pointer>()

    private val onEnter = object : VoidEventCb {
        override fun invoke(self: Pointer?, sel: Pointer?, arg: Pointer?) {
            mouseInside = true
            val seq = ++hoverSeq
            if (!TaskbarLyric.hoverControls) return
            // 停留一小会儿再换播控，鼠标只是划过菜单栏去点别的图标时不闪
            scope?.launch {
                delay(HOVER_IN_MS)
                MacObjC.main {
                    if (mouseInside && hoverSeq == seq) {
                        wantCtl = true
                        applyDisplayOnMain()
                    }
                }
            }
        }
    }
    private val onExit = object : VoidEventCb {
        override fun invoke(self: Pointer?, sel: Pointer?, arg: Pointer?) {
            mouseInside = false
            val seq = ++hoverSeq
            scope?.launch {
                delay(HOVER_OUT_MS)
                MacObjC.main {
                    if (!mouseInside && hoverSeq == seq) {
                        wantCtl = false
                        applyDisplayOnMain()
                    }
                }
            }
        }
    }
    private val onPrev = actionCb(TaskbarLyric.HoverBtn.PREV)
    private val onToggle = actionCb(TaskbarLyric.HoverBtn.TOGGLE)
    private val onNext = actionCb(TaskbarLyric.HoverBtn.NEXT)
    private val onLike = actionCb(TaskbarLyric.HoverBtn.LIKE)

    private fun actionCb(btn: TaskbarLyric.HoverBtn) = object : VoidEventCb {
        override fun invoke(self: Pointer?, sel: Pointer?, arg: Pointer?) {
            EventQueue.invokeLater { runCatching { TaskbarLyric.runAction(btn) } }
        }
    }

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

    private fun setBtnSymbol(btn: Pointer, symbol: String, fallback: String) {
        val img = symbolImage(symbol)
        if (img != null) {
            MacObjC.msgVoid(btn, "setImage:", img)
            MacObjC.msgVoid(btn, "setTitle:", MacObjC.str(""))
        } else {
            MacObjC.msgVoid(btn, "setTitle:", MacObjC.str(fallback))
        }
    }

    private fun makeCtrlButton(symbol: String, fallback: String, actionSel: String, target: Pointer): Pointer? {
        val btnCls = MacObjC.cls("NSButton") ?: return null
        val alloc = MacObjC.msg(btnCls, "alloc") ?: return null
        val btn = MacObjC.msg(alloc, "initWithFrame:", NSRect(0.0, 0.0, BTN_W, barHeight())) ?: return null
        MacObjC.msgVoid(btn, "setBordered:", 0)
        MacObjC.msgVoid(btn, "setTarget:", target)
        MacObjC.msgVoid(btn, "setAction:", MacObjC.sel(actionSel))
        setBtnSymbol(btn, symbol, fallback)
        MacObjC.msgVoid(btn, "setHidden:", 1)
        return btn
    }

    private fun barHeight(): Double {
        val bar = MacObjC.msg(MacObjC.cls("NSStatusBar"), "systemStatusBar")
        val t = MacObjC.msgDouble(bar, "thickness")
        return if (t > 0.0) t else 22.0
    }

    /** 播控按钮在固定宽度里水平居中、占满菜单栏高度 */
    private fun layoutButtons(width: Double) {
        val h = barHeight()
        val x0 = ((width - CTRL_COUNT * BTN_W) / 2).coerceAtLeast(0.0)
        ctrlBtns.forEachIndexed { i, b ->
            if (b != null) MacObjC.msgVoid(b, "setFrame:", NSRect(x0 + i * BTN_W, 0.0, BTN_W, h))
        }
    }

    private fun ensureStatusItemOnMain(width: Double) {
        if (statusItem != null) return
        val bar = MacObjC.msg(MacObjC.cls("NSStatusBar"), "systemStatusBar") ?: return
        val item = MacObjC.msg(bar, "statusItemWithLength:", width) ?: return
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
            val b = makeCtrlButton(sym, fb, sel, tgt)
            ctrlBtns[idx] = b
            if (b != null) MacObjC.msgVoid(button, "addSubview:", b)
        }

        statusItem = item
        targetObj = tgt
        trackingArea = area
        shownLength = width
        layoutButtons(width)
        resetViewState()
    }

    private fun resetViewState() {
        mouseInside = false
        wantCtl = false
        hoverSeq++
        shownCtl = false
        lastKey = null
        // 新建的按钮图标是「播放 / 空心」，这里清掉缓存，下一帧按真实状态重设，避免重建后图标和状态对不上
        btnPlaying = null
        btnLiked = null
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
        shownLength = 0.0
        resetViewState()
    }

    private fun syncButtonIcons(playing: Boolean, liked: Boolean) {
        if (btnPlaying != playing) {
            ctrlBtns[1]?.let { setBtnSymbol(it, if (playing) "pause.fill" else "play.fill", if (playing) "⏸" else "▶") }
            btnPlaying = playing
        }
        if (btnLiked != liked) {
            ctrlBtns[3]?.let { setBtnSymbol(it, if (liked) "heart.fill" else "heart", if (liked) "♥" else "♡") }
            btnLiked = liked
        }
    }

    private fun applyDisplayOnMain() {
        val item = statusItem ?: return
        val button = MacObjC.msg(item, "button") ?: return
        val sn = snap ?: return
        val width = sn.width.toDouble()
        if (shownLength != width) {
            MacObjC.msgVoid(item, "setLength:", width)
            layoutButtons(width)
            shownLength = width
            lastKey = null
        }
        syncButtonIcons(sn.playing, sn.liked)
        val ctl = wantCtl && mouseInside && TaskbarLyric.hoverControls
        if (ctl != shownCtl) {
            ctrlBtns.forEach { b -> if (b != null) MacObjC.msgVoid(b, "setHidden:", if (ctl) 0 else 1) }
            if (ctl) MacObjC.msgVoid(button, "setTitle:", MacObjC.str(""))
            shownCtl = ctl
            lastKey = null
        }
        if (!ctl) renderLyricOnMain(button, sn)
    }

    private fun renderLyricOnMain(button: Pointer, sn: Snap) {
        val avail = (sn.width - TEXT_PAD).coerceAtLeast(40.0)
        var units = (avail / PT_PER_UNIT).toInt().coerceAtLeast(8)
        var frame = TaskbarLyric.barFrame(sn.text, units, sn.sung, sn.elapsedMs, sn.lineDurMs, sn.marquee)
        val key = listOf(frame, sn.width, sn.sungHex, sn.unsungHex)
        if (key == lastKey) return
        lastKey = key
        // 估算的字宽不准时（全大写英文、粗体等），用真实字体量一下，放不下就少放几个字
        for (attempt in 0 until 6) {
            val attr = buildAttributed(frame, sn.sungHex, sn.unsungHex) ?: return
            val w = MacObjC.msgStruct(attr, "size", NSSize::class.java)?.w
            val fits = w == null || w <= avail || units <= 5 || attempt == 5
            if (fits) {
                MacObjC.msgVoid(button, "setAttributedTitle:", attr)
                MacObjC.msgVoid(attr, "release")
                return
            }
            MacObjC.msgVoid(attr, "release")
            units = (units - ceil((w!! - avail) / PT_PER_UNIT).toInt().coerceAtLeast(1)).coerceAtLeast(5)
            frame = TaskbarLyric.barFrame(sn.text, units, sn.sung, sn.elapsedMs, sn.lineDurMs, sn.marquee)
        }
    }

    /** 设置里填的 hex 转成 NSColor（sRGB），只在主线程调用；不合法返回 null 走默认色 */
    private fun customColor(hex: String): Pointer? {
        if (hex.isEmpty()) return null
        colorCache[hex]?.let { return it }
        val rgba = TaskbarLyric.hexToRgba(hex) ?: return null
        val col = MacObjC.msg(MacObjC.cls("NSColor"), "colorWithSRGBRed:green:blue:alpha:", rgba[0], rgba[1], rgba[2], rgba[3]) ?: return null
        MacObjC.msgVoid(col, "retain")
        colorCache[hex] = col
        return col
    }

    /**
     * 默认已唱的字用 labelColor，没唱的用 secondaryLabelColor，两者都会跟随菜单栏深浅色自动变化；
     * 设置里填了颜色就用填的颜色，固定不随深浅色变
     */
    private fun buildAttributed(frame: TaskbarLyric.BarFrame, sungHex: String, unsungHex: String): Pointer? {
        val ns = MacObjC.str(frame.text) ?: return null
        val attr = MacObjC.msg(MacObjC.msg(MacObjC.cls("NSMutableAttributedString"), "alloc"), "initWithString:", ns) ?: return null
        val len = frame.text.length.toLong()
        val fontKey = MacObjC.constStr("NSFontAttributeName", "NSFont")
        val colorKey = MacObjC.constStr("NSForegroundColorAttributeName", "NSColor")
        val nsColor = MacObjC.cls("NSColor")
        val font = MacObjC.msg(MacObjC.cls("NSFont"), "menuBarFontOfSize:", 0.0)
        val label = customColor(sungHex) ?: MacObjC.msg(nsColor, "labelColor")
        val dim = customColor(unsungHex) ?: MacObjC.msg(nsColor, "secondaryLabelColor") ?: label
        if (font != null) MacObjC.msgVoid(attr, "addAttribute:value:range:", fontKey, font, NSRange(0L, len))
        if (frame.karaoke) {
            if (dim != null) MacObjC.msgVoid(attr, "addAttribute:value:range:", colorKey, dim, NSRange(0L, len))
            val lit = frame.lit.coerceIn(0, frame.text.length).toLong()
            if (lit > 0 && label != null) MacObjC.msgVoid(attr, "addAttribute:value:range:", colorKey, label, NSRange(0L, lit))
        } else if (label != null) {
            MacObjC.msgVoid(attr, "addAttribute:value:range:", colorKey, label, NSRange(0L, len))
        }
        return attr
    }

    /** 挂到桌面端生命周期：返回卸载函数 */
    fun attach(): () -> Unit {
        if (off || !MacObjC.isMac || !MacObjC.ok || !MacObjC.canMain) return {}
        TaskbarLyric.ensureLoaded()
        val sc = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        scope = sc
        val active = AtomicBoolean(true)
        var cachedTrackId: String? = null
        var cachedLines: List<LyricLine> = emptyList()
        var lastRev = LyricCache.rev.value
        var clock = LyricClock()
        var clockTrack: String? = null
        var hasItem = false

        val job: Job = sc.launch {
            while (isActive && active.get()) {
                val enabled = TaskbarLyric.on
                val track = Now.state.value.current
                if (!enabled || track == null) {
                    if (hasItem) {
                        hasItem = false
                        MacObjC.main { removeStatusItemOnMain() }
                    }
                    delay(350L)
                    continue
                }
                val rev = LyricCache.rev.value
                if (track.id != cachedTrackId || rev != lastRev) {
                    cachedTrackId = track.id
                    lastRev = rev
                    cachedLines = LyricCache.peek(track.id) ?: runCatching { LyricCache.get(track.id) }.getOrDefault(emptyList())
                }
                val playing = Now.isPlaying
                val raw = Now.position.value + LyricOffset.song(track.id) + AudioOut.lyricMs
                // 引擎进度是几百毫秒一次的采样，播放中用和应用内逐字歌词同一个平滑时钟外推，逐字高亮才不会一跳一跳
                if (!playing || track.id != clockTrack) {
                    clock = LyricClock()
                    clockTrack = track.id
                }
                val pos = if (playing) clock.tick(System.nanoTime() / 1_000_000L, raw) else raw
                val (primary, _) = TaskbarLyric.pickDisplay(track, cachedLines, pos)
                val idx = Lrc.indexAt(cachedLines, pos)
                val line = cachedLines.getOrNull(idx)
                val words = line?.words?.takeIf { it.isNotEmpty() && primary.isNotEmpty() && primary == line.text && pos >= line.t }
                val sung = words?.let { TaskbarLyric.sungChars(it, pos) }
                val lineStart = line?.t ?: 0L
                val lineEnd = cachedLines.getOrNull(idx + 1)?.t ?: (lineStart + 4000L)
                snap = Snap(
                    text = primary.ifEmpty { PLACEHOLDER },
                    sung = sung,
                    elapsedMs = (pos - lineStart).coerceAtLeast(0L),
                    lineDurMs = (lineEnd - lineStart).coerceAtLeast(2500L),
                    marquee = TaskbarLyric.marquee,
                    width = TaskbarLyric.maxWidth,
                    playing = playing,
                    liked = track.id in Store.likedIds.value,
                    sungHex = TaskbarLyric.sungColor,
                    unsungHex = TaskbarLyric.unsungColor,
                )
                hasItem = true
                MacObjC.main {
                    ensureStatusItemOnMain((snap?.width ?: TaskbarLyric.maxWidth).toDouble())
                    applyDisplayOnMain()
                }
                delay(if (sung != null && playing) 80L else 220L)
            }
        }

        return {
            active.set(false)
            job.cancel()
            scope = null
            sc.cancel()
            MacObjC.main { removeStatusItemOnMain() }
        }
    }
}
