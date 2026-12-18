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
 * 使用 AVPictureInPictureController + AVSampleBufferDisplayLayer 渲染低矮双行歌词画面，
 * 音频仍由 IosAudio 播放，不启动第二路音频。
 *
 * 时间轴直接读取播放器当前位置 + LyricOffset.of(track.id)（含 #145 AirPlay 设备微调），
 * 暂停 / 缓冲时冻结不自行滚动，关闭画中画只关浮窗不打断音乐。
 */
object IosPipLyric : DeskLyricHost {
    private const val W = 900
    private const val H = 200
    private const val PAD_X = 36.0

    override val unavailableHint: String get() = "当前设备或系统版本不支持画中画"

    /** 画中画在应用重开后不会自己出来，重开时开关回到关闭（#220） */
    override val restoresOnLaunch: Boolean get() = false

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
            NSLog("NEKOPLAY PiP %@ failed: %@", where, t.toString())
        }
    }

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
        if (ctrl != null && ctrl.pictureInPictureActive) {
            ctrl.stopPictureInPicture()
        }
    }

    private fun ensureController(win: UIWindow): AVPictureInPictureController? {
        val hv = hostView ?: UIView(frame = CGRectMake(0.0, 0.0, 300.0, 67.0)).apply {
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
            canStartPictureInPictureAutomaticallyFromInline = true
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
        val key = "${frame.main}|${frame.sub}|$qProg|${DeskLyric.colorIdx}|${DeskLyric.align}|${DeskLyric.bold}"
        if (!force && key == lastRenderedKey) return
        lastRenderedKey = key

        if (layer.status == AVQueuedSampleBufferRenderingStatusFailed) layer.flush()
        createSampleBuffer(frame)?.let { sb ->
            try {
                layer.enqueueSampleBuffer(sb)
            } finally {
                CFRelease(sb)
            }
        }
    }

    private fun accentUIColor(): UIColor {
        val col = DeskLyric.COLORS.getOrNull(DeskLyric.colorIdx) ?: return UIColor.colorWithRed(0.36, 0.72, 1.0, 1.0)
        return UIColor.colorWithRed(col.red.toDouble(), col.green.toDouble(), col.blue.toDouble(), 1.0)
    }

    private fun createSampleBuffer(frame: PipLyricFrame): CMSampleBufferRef? = memScoped {
        val pbVar = alloc<CVPixelBufferRefVar>()
        val status = CVPixelBufferCreate(
            kCFAllocatorDefault,
            W.toULong(),
            H.toULong(),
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
                val ctx = CGBitmapContextCreate(base, W.toULong(), H.toULong(), 8uL, bpr, cs, bitmapInfo)
                CGColorSpaceRelease(cs)
                if (ctx == null) return null
                try {
                    drawFrame(ctx, frame)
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

    private fun drawFrame(ctx: CGContextRef, frame: PipLyricFrame) {
        // CoreGraphics 默认原点在左下角；翻转坐标系以便 UIKit NSString 自上而下绘制
        CGContextTranslateCTM(ctx, 0.0, H.toDouble())
        CGContextScaleCTM(ctx, 1.0, -1.0)
        UIGraphicsPushContext(ctx)
        try {
            // 深色圆角条底色，浅/深壁纸上均清晰可读
            UIColor.colorWithRed(0.08, 0.09, 0.12, 1.0).setFill()
            CGContextFillRect(ctx, CGRectMake(0.0, 0.0, W.toDouble(), H.toDouble()))

            val maxW = W.toDouble() - PAD_X * 2.0
            val mainFont = if (DeskLyric.bold) UIFont.boldSystemFontOfSize(46.0) else UIFont.systemFontOfSize(46.0)
            val subFont = UIFont.systemFontOfSize(30.0)
            val mainNs = NSString.create(string = frame.main)
            val baseAttrs = mapOf<Any?, Any?>(
                NSFontAttributeName to mainFont,
                NSForegroundColorAttributeName to UIColor.colorWithWhite(1.0, if (frame.hasLyrics) 0.45 else 0.72),
            )
            val hiAttrs = mapOf<Any?, Any?>(
                NSFontAttributeName to mainFont,
                NSForegroundColorAttributeName to accentUIColor(),
            )
            val mainSize = mainNs.sizeWithAttributes(baseAttrs)
            val mw = mainSize.useContents { width }
            val mh = mainSize.useContents { height }

            val hasSub = frame.sub.isNotEmpty()
            val mainY = if (hasSub) 38.0 else (H.toDouble() - mh) / 2.0
            val shift = PipLyricState.scrollOffset(mw.toFloat(), maxW.toFloat(), frame.progress).toDouble()
            val mainX = if (mw <= maxW) {
                when (DeskLyric.align) {
                    1 -> PAD_X
                    2 -> W.toDouble() - PAD_X - mw
                    else -> (W.toDouble() - mw) / 2.0
                }
            } else {
                PAD_X - shift
            }

            // 裁切到水平安全区画底字，再按逐字进度裁切画高亮字
            CGContextSaveGState(ctx)
            CGContextClipToRect(ctx, CGRectMake(PAD_X, 0.0, maxW, H.toDouble()))
            mainNs.drawAtPoint(CGPointMake(mainX, mainY), withAttributes = baseAttrs)
            if (frame.hasLyrics && frame.progress > 0f) {
                val clipW = (mw * frame.progress.toDouble()).coerceAtLeast(0.0)
                CGContextClipToRect(ctx, CGRectMake(mainX, 0.0, clipW, H.toDouble()))
                mainNs.drawAtPoint(CGPointMake(mainX, mainY), withAttributes = hiAttrs)
            }
            CGContextRestoreGState(ctx)

            if (hasSub) {
                val subNs = NSString.create(string = frame.sub)
                val para = NSMutableParagraphStyle().apply {
                    setAlignment(when (DeskLyric.align) {
                        1 -> NSTextAlignmentLeft
                        2 -> NSTextAlignmentRight
                        else -> NSTextAlignmentCenter
                    })
                    setLineBreakMode(NSLineBreakByTruncatingTail)
                }
                val subAttrs = mapOf<Any?, Any?>(
                    NSFontAttributeName to subFont,
                    NSForegroundColorAttributeName to UIColor.colorWithWhite(1.0, 0.58),
                    NSParagraphStyleAttributeName to para,
                )
                subNs.drawInRect(CGRectMake(PAD_X, 118.0, maxW, 48.0), withAttributes = subAttrs)
            }
        } finally {
            UIGraphicsPopContext()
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
            NSLog("NEKOPLAY PiP failed to start: %@", failedToStartPictureInPictureWithError.localizedDescription)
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
