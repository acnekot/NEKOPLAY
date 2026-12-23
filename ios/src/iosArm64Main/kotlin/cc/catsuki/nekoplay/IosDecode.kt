package cc.catsuki.nekoplay

import kotlinx.cinterop.addressOf
import kotlinx.cinterop.autoreleasepool
import kotlinx.cinterop.convert
import kotlinx.cinterop.usePinned
import platform.AVFAudio.*
import platform.AVFoundation.*
import platform.CoreAudioTypes.kAudioFormatLinearPCM
import platform.CoreFoundation.CFRelease
import platform.CoreMedia.*
import platform.Foundation.NSNumber
import platform.Foundation.NSURL

/** 响度分析：AVAssetReader 把缓存里的整首歌解成 32 kHz 立体声 float，分块交给 [PcmSink] */
internal object IosDecode {
    private const val SR = 32000

    fun stream(path: String, maxMs: Long, sink: PcmSink): Boolean {
        val asset = AVURLAsset(uRL = NSURL.fileURLWithPath(path), options = null)
        val track = asset.tracksWithMediaType(AVMediaTypeAudio).firstOrNull() as? AVAssetTrack ?: return false
        val reader = AVAssetReader.assetReaderWithAsset(asset, null) ?: return false
        val settings = mapOf<Any?, Any?>(
            AVFormatIDKey to NSNumber.numberWithUnsignedInt(kAudioFormatLinearPCM),
            AVLinearPCMBitDepthKey to NSNumber.numberWithInt(32),
            AVLinearPCMIsFloatKey to NSNumber.numberWithBool(true),
            AVLinearPCMIsNonInterleaved to NSNumber.numberWithBool(false),
            AVLinearPCMIsBigEndianKey to NSNumber.numberWithBool(false),
            AVSampleRateKey to NSNumber.numberWithInt(SR),
            AVNumberOfChannelsKey to NSNumber.numberWithInt(2),
        )
        val out = AVAssetReaderTrackOutput.assetReaderTrackOutputWithTrack(track, settings)
        if (!reader.canAddOutput(out)) return false
        reader.addOutput(out)
        if (!reader.startReading()) return false
        sink.format(SR, 2)
        val limit = maxMs * SR / 1000
        var frames = 0L
        var buf = FloatArray(0)
        try {
            while (frames < limit) {
                val got = autoreleasepool {
                    val sb = out.copyNextSampleBuffer()
                    if (sb == null) -1 else try {
                        val bb = CMSampleBufferGetDataBuffer(sb)
                        val len = if (bb == null) 0 else CMBlockBufferGetDataLength(bb).toInt()
                        val n = len / 4
                        if (n >= 2) {
                            if (buf.size < n) buf = FloatArray(n)
                            buf.usePinned { CMBlockBufferCopyDataBytes(bb, 0.convert(), (n * 4).convert(), it.addressOf(0)) }
                            sink.pcm(buf, n / 2)
                        }
                        n / 2
                    } finally { CFRelease(sb) }
                }
                if (got < 0) break
                frames += got
            }
        } finally { reader.cancelReading() }
        return frames > 0
    }
}
