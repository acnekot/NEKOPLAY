@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package cc.catsuki.nekoplay

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import kotlinx.cinterop.*
import kotlinx.coroutines.*
import platform.AVFoundation.*
import platform.AVKit.*
import platform.CoreFoundation.*
import platform.CoreGraphics.*
import platform.CoreMedia.*
import platform.CoreVideo.*
import platform.Foundation.*
import platform.UIKit.*
import platform.darwin.*

/**
 * iOS / iPadOS 画中画桌面歌词（#154）：
 * 使用 AVPictureInPictureController + AVSampleBufferDisplayLayer 渲染低矮的长条歌词画面（画法见 IosPipPaint.kt），
 * 音频仍由 IosAudio 播放，不启动第二路音频。
 *
 * 时间轴直接读取播放器当前位置 + LyricOffset.of(track.id)（含 #145 AirPlay 设备微调），
 * 暂停 / 缓冲时冻结不自行滚动，关闭画中画只关浮窗不打断音乐。
 */
object IosPipLyric : DeskLyricHost {
    override val unavailableHint: String get() = "当前设备或系统版本不支持画中画"

    /** 画中画在应用重开后不会自己出来，重开时开关回到关闭（#220） */
    override val restoresOnLaunch: Boolean get() = false

    override val ownWindow: Boolean get() = false

    /** 藏在界面里的那一小块有多宽，系统照它和画面的宽高比开窗口 */
    private const val HOST_W = 300.0

    private val scope = MainScope()
    private var hostView: UIView? = null
    private var displayLayer: AVSampleBufferDisplayLayer? = null
    private var pip: AVPictureInPictureController? = null
    private var pipDelegate: PipDelegate? = null
    private var playbackDelegate: PlaybackDelegate? = null
    private var loopJob: Job? = null
    private var lyricJob: Job? = null
    private var cachedTrackId: String? = null
    private var cachedLyrics: List<LyricLine> = emptyList()
    private var lastRenderedKey: String? = null
    private var watchdog: Job? = null
    private var willStart = false
    private var layoutH = 0

    /**
     * 像素缓冲的属性字典只建一次、一直留着。之前每帧用空回调建字典、建完立刻释放，
     * CoreVideo 留着的那份副本会指向已经释放的内存，画中画读它时可能闪退（#220）。
     */
    private val pixelAttrs: CFDictionaryRef? by lazy {
        val empty = CFDictionaryCreate(kCFAllocatorDefault, null, null, 0, kCFTypeDictionaryKeyCallBacks.ptr, kCFTypeDictionaryValueCallBacks.ptr)
        val attrs = CFDictionaryCreateMutable(kCFAllocatorDefault, 1, kCFTypeDictionaryKeyCallBacks.ptr, kCFTypeDictionaryValueCallBacks.ptr)
        if (attrs != null && empty != null) CFDictionarySetValue(attrs, kCVPixelBufferIOSurfacePropertiesKey, empty)
        if (empty != null) CFRelease(empty) // attrs 已经按 CFType 回调 retain 了一份
        attrs
    }

    /**
     * 系统回调和协程里出的 Kotlin 异常一旦穿过 Objective-C 边界或没人接，整个应用直接退出；
     * 画中画歌词出错只该关掉浮窗，不能把音乐一起带走（#220）。
     */
    private inline fun guard(where: String, block: () -> Unit) {
        try {
            block()
        } catch (e: CancellationException) {
            throw e
        } catch (t: Throwable) {
            log("$where failed: $t")
        }
    }

    /** NSLog 是 C 的可变参数，Kotlin 字符串当 %@ 传进去会让整个应用退出，所以先拼成一句再传 */
    private fun log(s: String) = NSLog("NEKOPLAY PiP " + s.replace("%", "%%"))

    /** 系统回调可能不在主线程，界面和画面统一放回主线程处理 */
    private fun onMain(where: String, block: () -> Unit) {
        if (NSThread.isMainThread) guard(where, block)
        else dispatch_async(dispatch_get_main_queue()) { guard(where, block) }
    }

    /** 需要 iOS / iPadOS 15.0+ 且系统支持画中画 */
    fun supported(): Boolean {
        val os15 = NSProcessInfo.processInfo.isOperatingSystemAtLeastVersion(
            cValue<NSOperatingSystemVersion> { majorVersion = 15; minorVersion = 0; patchVersion = 0 }
        )
        return os15 && AVPictureInPictureController.isPictureInPictureSupported()
    }

    @Composable override fun toggler(): (on: Boolean) -> Boolean = remember { { on -> toggleDirect(on) } }

    override fun toggleDirect(on: Boolean): Boolean {
        if (!on) {
            stop(updatePref = true)
            return true
        }
        if (!supported()) return false
        var ok = false
        guard("start") { ok = start() }
        if (!ok) stop(updatePref = true)
        return ok
    }

    private fun start(): Boolean {
        val win = UIApplication.sharedApplication.keyWindow ?: return false
        ensureController(win) ?: return false
        DeskLyric.on = true
        DeskLyric.save()
        lastRenderedKey = null
        willStart = false
        startLoop()
        renderCurrent(force = true)
        val ctrl = pip ?: return false
        ctrl.canStartPictureInPictureAutomaticallyFromInline = true
        if (!ctrl.pictureInPictureActive) {
            // 系统没接住（既没开始也没报错）时别让开关一直亮着
            watchdog?.cancel()
            watchdog = scope.launch {
                delay(3000)
                if (DeskLyric.on && !willStart && !ctrl.pictureInPictureActive) stop(updatePref = true)
            }
            // 首次送帧后系统需要极短时间准备好画中画会话
            dispatch_async(dispatch_get_main_queue()) {
                guard("startPip") {
                    if (DeskLyric.on && !ctrl.pictureInPictureActive) {
                        if (ctrl.pictureInPicturePossible) ctrl.startPictureInPicture()
                        else scope.launch {
                            delay(180)
                            guard("startPipRetry") {
                                if (DeskLyric.on && !ctrl.pictureInPictureActive) {
                                    renderCurrent(force = true)
                                    ctrl.startPictureInPicture()
                                }
                            }
                        }
                    }
                }
            }
        }
        return true
    }

    private fun stop(updatePref: Boolean) {
        watchdog?.cancel(); watchdog = null
        willStart = false
        loopJob?.cancel(); loopJob = null
        lyricJob?.cancel(); lyricJob = null
        lastRenderedKey = null
        if (updatePref && DeskLyric.on) {
            DeskLyric.on = false
            DeskLyric.save()
        }
        val ctrl = pip
        // 开关关着时切出应用，别让系统自己把浮窗拉起来：那时画面没人刷新，停在旧的一句，改设置也没反应
        ctrl?.canStartPictureInPictureAutomaticallyFromInline = false
        if (ctrl != null && ctrl.pictureInPictureActive) {
            ctrl.stopPictureInPicture()
        }
    }

    private fun ensureController(win: UIWindow): AVPictureInPictureController? {
        val hv = hostView ?: UIView(frame = CGRectMake(0.0, 0.0, HOST_W, HOST_W / 7)).apply {
            alpha = 0.01
            userInteractionEnabled = false
            backgroundColor = UIColor.clearColor
        }.also { hostView = it }
        if (hv.superview != win) {
            hv.removeFromSuperview()
            win.addSubview(hv)
        }
        val layer = displayLayer ?: AVSampleBufferDisplayLayer().apply {
            frame = hv.bounds
            videoGravity = AVLayerVideoGravityResizeAspect
            hv.layer.addSublayer(this)
        }.also { displayLayer = it }

        pip?.let { return it }
        val pbDel = PlaybackDelegate().also { playbackDelegate = it }
        val del = PipDelegate().also { pipDelegate = it }
        val source = AVPictureInPictureControllerContentSource.create(
            sampleBufferDisplayLayer = layer,
            playbackDelegate = pbDel,
        )
        return AVPictureInPictureController(contentSource = source).apply {
            delegate = del
        }.also { pip = it }
    }

    private fun startLoop() {
        loopJob?.cancel()
        loopJob = scope.launch {
            var lastPlaying: Boolean? = null
            while (isActive && DeskLyric.on) {
                var st = Now.state.value
                guard("loop") { st = tick(lastPlaying).also { lastPlaying = it.playing } }
                // 播放且非缓冲时 80ms 刷新逐字进度；暂停或缓冲时降低频率，不自行滚动
                delay(if (st.playing && !st.loading) 80L else 250L)
            }
        }
    }

    /** 循环里的一拍：换歌取歌词、播放状态变了通知系统、按需重画 */
    private fun tick(lastPlaying: Boolean?): PlayState {
        val st = Now.state.value
        val track = st.current
        if (track?.id != cachedTrackId) {
            cachedTrackId = track?.id
            cachedLyrics = track?.let { LyricCache.peek(it.id) } ?: emptyList()
            if (track != null && cachedLyrics.isEmpty()) loadLyrics(track.id)
        } else if (track != null) {
            LyricCache.peek(track.id)?.let { if (it !== cachedLyrics) cachedLyrics = it }
        }
        if (lastPlaying != st.playing) pip?.invalidatePlaybackState()
        renderCurrent(force = false)
        return st
    }

    private fun loadLyrics(id: String) {
        lyricJob?.cancel()
        lyricJob = scope.launch {
            val loaded = withContext(Dispatchers.Default) { runCatching { LyricCache.get(id) }.getOrDefault(emptyList()) }
            if (cachedTrackId == id) {
                cachedLyrics = loaded
                renderCurrent(force = true)
            }
        }
    }

    private fun renderCurrent(force: Boolean) = guard("render") { renderFrame(force) }

    private fun renderFrame(force: Boolean) {
        val layer = displayLayer ?: return
        val st = Now.state.value
        val track = st.current
        val rawPos = if (Now.remote) Now.position.value else Plat.impl.audio.position
        val posMs = PipLyricState.syncPosMs(track?.id, rawPos)
        val frame = PipLyricState.compute(
            track = track,
            lyrics = if (track?.id == cachedTrackId) cachedLyrics else emptyList(),
            posMs = posMs,
            playing = st.playing,
            buffering = st.loading,
            lineMode = DeskLyric.lineMode,
            karaoke = DeskLyric.karaoke,
        )
        val qProg = (frame.progress * 200f).toInt()
        val style = PipStyle.now()
        val key = "${frame.main}|${frame.sub}|$qProg|$style"
        if (!force && key == lastRenderedKey) return
        lastRenderedKey = key

        fitHost(style.layout)

        if (layer.status == AVQueuedSampleBufferRenderingStatusFailed) layer.flush()
        createSampleBuffer(frame, style)?.let { sb ->
            try {
                layer.enqueueSampleBuffer(sb)
            } finally {
                CFRelease(sb)
            }
        }
    }

    /** 字号、行数变了，画面的宽高比跟着变，藏着的那一块也改成一样的比例 */
    private fun fitHost(l: PipLyricLayout) {
        if (layoutH == l.height) return
        val hv = hostView ?: return
        layoutH = l.height
        hv.setFrame(CGRectMake(0.0, 0.0, HOST_W, HOST_W * l.height / l.width))
        displayLayer?.setFrame(hv.bounds)
    }

    private fun createSampleBuffer(frame: PipLyricFrame, style: PipStyle): CMSampleBufferRef? = memScoped {
        val w = style.layout.width.toULong()
        val h = style.layout.height.toULong()
        val pbVar = alloc<CVPixelBufferRefVar>()
        val status = CVPixelBufferCreate(
            kCFAllocatorDefault,
            w,
            h,
            kCVPixelFormatType_32BGRA,
            pixelAttrs,
            pbVar.ptr,
        )
        if (status != kCVReturnSuccess) return null
        val pb = pbVar.value ?: return null

        var fmt: CMVideoFormatDescriptionRef? = null
        var sb: CMSampleBufferRef? = null
        try {
            CVPixelBufferLockBaseAddress(pb, 0uL)
            try {
                val base = CVPixelBufferGetBaseAddress(pb) ?: return null
                val bpr = CVPixelBufferGetBytesPerRow(pb)
                val cs = CGColorSpaceCreateDeviceRGB() ?: return null
                val bitmapInfo = kCGBitmapByteOrder32Little or CGImageAlphaInfo.kCGImageAlphaPremultipliedFirst.value
                val ctx = CGBitmapContextCreate(base, w, h, 8uL, bpr, cs, bitmapInfo)
                CGColorSpaceRelease(cs)
                if (ctx == null) return null
                try {
                    PipPaint.draw(ctx, frame, style)
                } finally {
                    CGContextRelease(ctx)
                }
            } finally {
                CVPixelBufferUnlockBaseAddress(pb, 0uL)
            }

            val fmtVar = alloc<CMVideoFormatDescriptionRefVar>()
            if (CMVideoFormatDescriptionCreateForImageBuffer(kCFAllocatorDefault, pb, fmtVar.ptr) != 0) return null
            fmt = fmtVar.value ?: return null

            val timing = alloc<CMSampleTimingInfo>()
            CMTimeMake(1L, 30).place(timing.duration.ptr)
            CMClockGetTime(CMClockGetHostTimeClock()).place(timing.presentationTimeStamp.ptr)
            kCMTimeInvalid.readValue().place(timing.decodeTimeStamp.ptr)

            val sbVar = alloc<CMSampleBufferRefVar>()
            if (CMSampleBufferCreateReadyWithImageBuffer(kCFAllocatorDefault, pb, fmt, timing.ptr, sbVar.ptr) != 0) return null
            sb = sbVar.value ?: return null

            val attachments = CMSampleBufferGetSampleAttachmentsArray(sb, true)
            if (attachments != null && CFArrayGetCount(attachments) > 0) {
                val dict: CFMutableDictionaryRef? = CFArrayGetValueAtIndex(attachments, 0)?.reinterpret()
                if (dict != null) {
                    CFDictionarySetValue(dict, kCMSampleAttachmentKey_DisplayImmediately, kCFBooleanTrue)
                }
            }
            return sb.also { sb = null }
        } finally {
            if (sb != null) CFRelease(sb)
            if (fmt != null) CFRelease(fmt)
            CVPixelBufferRelease(pb)
        }
    }

    private class PipDelegate : NSObject(), AVPictureInPictureControllerDelegateProtocol {
        override fun pictureInPictureControllerWillStartPictureInPicture(pictureInPictureController: AVPictureInPictureController) {
            onMain("willStart") { willStart = true }
        }

        override fun pictureInPictureControllerDidStartPictureInPicture(pictureInPictureController: AVPictureInPictureController) {
            onMain("didStart") { willStart = true; renderCurrent(force = true) }
        }

        override fun pictureInPictureControllerDidStopPictureInPicture(pictureInPictureController: AVPictureInPictureController) {
            // 关闭画中画只关歌词浮窗，不打断音乐播放
            onMain("didStop") { stop(updatePref = true) }
        }

        override fun pictureInPictureController(
            pictureInPictureController: AVPictureInPictureController,
            failedToStartPictureInPictureWithError: NSError,
        ) {
            log("failed to start: ${failedToStartPictureInPictureWithError.localizedDescription}")
            onMain("failedToStart") { stop(updatePref = true) }
        }
    }

    private class PlaybackDelegate : NSObject(), AVPictureInPictureSampleBufferPlaybackDelegateProtocol {
        override fun pictureInPictureController(pictureInPictureController: AVPictureInPictureController, setPlaying: Boolean) {
            onMain("setPlaying") {
                val cur = Now.state.value.playing
                if (setPlaying != cur) Ctl.toggle()
                pictureInPictureController.invalidatePlaybackState()
            }
        }

        // 实时内容按苹果的写法给「负无穷到正无穷」，进度条不会拿一个从 0 开始的无限区间去算
        override fun pictureInPictureControllerTimeRangeForPlayback(pictureInPictureController: AVPictureInPictureController): CValue<CMTimeRange> =
            CMTimeRangeMake(start = kCMTimeNegativeInfinity.readValue(), duration = kCMTimePositiveInfinity.readValue())

        override fun pictureInPictureControllerIsPlaybackPaused(pictureInPictureController: AVPictureInPictureController): Boolean =
            try { !Now.state.value.playing } catch (t: Throwable) { false }

        override fun pictureInPictureController(
            pictureInPictureController: AVPictureInPictureController,
            didTransitionToRenderSize: CValue<CMVideoDimensions>,
        ) {
            onMain("renderSize") { renderCurrent(force = true) }
        }

        override fun pictureInPictureController(
            pictureInPictureController: AVPictureInPictureController,
            skipByInterval: CValue<CMTime>,
            completionHandler: () -> Unit,
        ) {
            completionHandler()
        }
    }
}
