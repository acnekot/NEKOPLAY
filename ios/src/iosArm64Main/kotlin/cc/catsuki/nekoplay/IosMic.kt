package cc.catsuki.nekoplay

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import kotlinx.cinterop.ObjCObjectVar
import kotlinx.cinterop.alloc
import kotlinx.cinterop.get
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.ptr
import kotlinx.cinterop.value
import platform.AVFAudio.AVAudioEngine
import platform.AVFAudio.AVAudioPCMBuffer
import platform.AVFAudio.AVAudioSession
import platform.AVFAudio.AVAudioSessionCategoryOptionAllowBluetooth
import platform.AVFAudio.AVAudioSessionCategoryOptionDefaultToSpeaker
import platform.AVFAudio.AVAudioSessionCategoryPlayAndRecord
import platform.AVFAudio.AVAudioSessionCategoryPlayback
import platform.AVFAudio.AVAudioSessionModeDefault
import platform.AVFAudio.AVAudioSessionRecordPermissionGranted
import platform.AVFAudio.AVAudioSessionRecordPermissionUndetermined
import platform.AVFAudio.AVAudioSessionRouteSharingPolicyLongFormAudio
import platform.Foundation.NSCondition
import platform.Foundation.NSDate
import platform.Foundation.NSError
import platform.Foundation.NSNotificationCenter
import platform.Foundation.NSOperationQueue
import platform.Foundation.NSURL
import platform.Foundation.dateWithTimeIntervalSinceNow
import platform.UIKit.UIApplication
import platform.UIKit.UIApplicationDidBecomeActiveNotification
import platform.UIKit.UIApplicationOpenSettingsURLString
import platform.darwin.dispatch_async
import platform.darwin.dispatch_get_main_queue

/** iOS 麦克风（#34 听歌识曲）：通过 AVAudioSession + AVAudioEngine 采集单声道浮点 PCM，结束时还原音乐播放会话 */
internal object IosMic : Mic {
    private fun isGranted(): Boolean =
        AVAudioSession.sharedInstance().recordPermission == AVAudioSessionRecordPermissionGranted

    @Composable override fun permission(): Pair<Boolean, () -> Unit> {
        var ok by remember { mutableStateOf(isGranted()) }
        DisposableEffect(Unit) {
            val obs = NSNotificationCenter.defaultCenter.addObserverForName(
                UIApplicationDidBecomeActiveNotification,
                null,
                NSOperationQueue.mainQueue,
            ) { _ -> ok = isGranted() }
            onDispose { NSNotificationCenter.defaultCenter.removeObserver(obs) }
        }
        return ok to {
            val session = AVAudioSession.sharedInstance()
            when (session.recordPermission) {
                AVAudioSessionRecordPermissionGranted -> ok = true
                AVAudioSessionRecordPermissionUndetermined -> {
                    session.requestRecordPermission { granted ->
                        dispatch_async(dispatch_get_main_queue()) { ok = granted }
                    }
                }
                else -> {
                    NSURL.URLWithString(UIApplicationOpenSettingsURLString)?.let { u ->
                        UIApplication.sharedApplication.openURL(u, emptyMap<Any?, Any?>(), null)
                    }
                }
            }
        }
    }

    override fun open(): MicStream {
        val session = AVAudioSession.sharedInstance()
        if (session.recordPermission != AVAudioSessionRecordPermissionGranted) {
            throw SourceError("没有麦克风权限")
        }
        val opts = AVAudioSessionCategoryOptionDefaultToSpeaker or AVAudioSessionCategoryOptionAllowBluetooth
        if (!session.setCategory(AVAudioSessionCategoryPlayAndRecord, opts, null)) {
            session.setCategory(AVAudioSessionCategoryPlayAndRecord, null)
        }
        session.setActive(true, null)

        val engine = AVAudioEngine()
        val input = engine.inputNode
        val fmt = input.outputFormatForBus(0uL)
        val rate = fmt.sampleRate.toInt()
        if (rate <= 0) {
            restorePlaybackSession()
            throw SourceError("麦克风打不开：采样率无效")
        }
        val stream = EngineStream(engine, rate)
        input.installTapOnBus(0uL, 4096u, fmt) { buf, _ ->
            if (buf != null) stream.push(buf)
        }
        engine.prepare()
        val startErr = memScoped {
            val err = alloc<ObjCObjectVar<NSError?>>()
            if (engine.startAndReturnError(err.ptr)) null else (err.value?.localizedDescription ?: "启动录音失败")
        }
        if (startErr != null) {
            runCatching { input.removeTapOnBus(0uL); engine.stop() }
            restorePlaybackSession()
            throw SourceError("麦克风打不开：$startErr")
        }
        return stream
    }

    private fun restorePlaybackSession() {
        runCatching {
            val s = AVAudioSession.sharedInstance()
            if (!s.setCategory(AVAudioSessionCategoryPlayback, AVAudioSessionModeDefault, AVAudioSessionRouteSharingPolicyLongFormAudio, 0uL, null)) {
                s.setCategory(AVAudioSessionCategoryPlayback, null)
            }
            s.setActive(true, null)
        }
    }

    private class EngineStream(
        private val engine: AVAudioEngine,
        override val sampleRate: Int,
    ) : MicStream {
        private val cond = NSCondition()
        private val ring = FloatArray(maxOf(sampleRate * 2, 32_768))
        private var head = 0
        private var count = 0
        private var closed = false

        fun push(buf: AVAudioPCMBuffer) {
            val n = buf.frameLength.toInt()
            if (n <= 0) return
            val chs = buf.floatChannelData ?: return
            val c0 = chs[0] ?: return
            val stride = buf.stride.toInt().coerceAtLeast(1)
            cond.lock()
            try {
                if (closed) return
                val cap = ring.size
                for (i in 0 until n) {
                    val sample = c0[i * stride]
                    if (count == cap) {
                        ring[head] = sample
                        head = (head + 1) % cap
                    } else {
                        val tail = (head + count) % cap
                        ring[tail] = sample
                        count++
                    }
                }
                cond.signal()
            } finally {
                cond.unlock()
            }
        }

        override fun read(out: FloatArray): Int {
            if (out.isEmpty()) return 0
            cond.lock()
            try {
                while (count == 0 && !closed) {
                    cond.waitUntilDate(NSDate.dateWithTimeIntervalSinceNow(0.2))
                }
                if (count == 0) return 0
                val take = minOf(count, out.size)
                val cap = ring.size
                for (i in 0 until take) {
                    out[i] = ring[(head + i) % cap]
                }
                head = (head + take) % cap
                count -= take
                return take
            } finally {
                cond.unlock()
            }
        }

        override fun close() {
            cond.lock()
            val first = !closed
            closed = true
            cond.broadcast()
            cond.unlock()
            if (first) {
                runCatching { engine.inputNode.removeTapOnBus(0uL) }
                runCatching { engine.stop() }
                restorePlaybackSession()
            }
        }
    }
}
