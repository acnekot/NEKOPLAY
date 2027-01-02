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
            AVFormatIDKey to NSNumber(unsignedInt = kAudioFormatLinearPCM),
            AVLinearPCMBitDepthKey to NSNumber(int = 32),
            AVLinearPCMIsFloatKey to NSNumber(bool = true),
            AVLinearPCMIsNonInterleaved to NSNumber(bool = false),
            AVLinearPCMIsBigEndianKey to NSNumber(bool = false),
            AVSampleRateKey to NSNumber(int = SR),
            AVNumberOfChannelsKey to NSNumber(int = 2),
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

    /** 混音过渡：AVAssetReader 把本地 / 缓存音频解成指定采样率的单声道 float PCM */
    fun decodeMono(path: String, sr: Int, maxMs: Long): FloatArray? {
        if (sr <= 0 || maxMs <= 0L) return null
        val asset = AVURLAsset(uRL = NSURL.fileURLWithPath(path), options = null)
        val track = asset.tracksWithMediaType(AVMediaTypeAudio).firstOrNull() as? AVAssetTrack ?: return null
        val reader = AVAssetReader.assetReaderWithAsset(asset, null) ?: return null
        val settings = mapOf<Any?, Any?>(
            AVFormatIDKey to NSNumber(unsignedInt = kAudioFormatLinearPCM),
            AVLinearPCMBitDepthKey to NSNumber(int = 32),
            AVLinearPCMIsFloatKey to NSNumber(bool = true),
            AVLinearPCMIsNonInterleaved to NSNumber(bool = false),
            AVLinearPCMIsBigEndianKey to NSNumber(bool = false),
            AVSampleRateKey to NSNumber(int = sr),
            AVNumberOfChannelsKey to NSNumber(int = 1),
        )
        val out = AVAssetReaderTrackOutput.assetReaderTrackOutputWithTrack(track, settings)
        if (!reader.canAddOutput(out)) return null
        reader.addOutput(out)
        if (!reader.startReading()) return null
        val maxSamples = ((maxMs * sr) / 1000L).coerceIn(1L, 16_000_000L).toInt()
        var acc = FloatArray(minOf(maxSamples, sr * 10))
        var pos = 0
        try {
            while (pos < maxSamples) {
                val got = autoreleasepool {
                    val sb = out.copyNextSampleBuffer()
                    if (sb == null) -1 else try {
                        val bb = CMSampleBufferGetDataBuffer(sb)
                        val len = if (bb == null) 0 else CMBlockBufferGetDataLength(bb).toInt()
                        val n = minOf(len / 4, maxSamples - pos)
                        if (n > 0) {
                            if (pos + n > acc.size) {
                                acc = acc.copyOf(minOf(maxSamples, maxOf(acc.size * 2, pos + n)))
                            }
                            acc.usePinned { CMBlockBufferCopyDataBytes(bb, 0.convert(), (n * 4).convert(), it.addressOf(pos)) }
                            pos += n
                        }
                        n
                    } finally { CFRelease(sb) }
                }
                if (got < 0) break
            }
        } finally { reader.cancelReading() }
        return if (pos > 0) acc.copyOf(pos) else null
    }
}
