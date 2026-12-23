package cc.catsuki.nekoplay

import android.content.Context
import android.media.MediaCodec
import android.media.MediaDataSource
import android.media.MediaExtractor
import android.media.MediaFormat
import androidx.media3.common.C
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import java.nio.ByteOrder

/**
 * 混音过渡的歌曲分析：MediaExtractor + MediaCodec 把整首歌解成单声道 float。
 * 网络地址和播放缓存都经过 ExoPlayer 的缓存读（key 和播放一致），分析时下好的数据播放时直接复用。
 */
@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
internal object AndroidDecode {
    fun decode(c: Context, cached: DataSource.Factory, url: String?, cacheKey: String, sr: Int, maxMs: Long): FloatArray? {
        val ex = MediaExtractor()
        try {
            when {
                url != null && (url.startsWith("file:") || url.startsWith("content:")) -> ex.setDataSource(c, android.net.Uri.parse(url), null)
                else -> ex.setDataSource(CachedSource(cached, android.net.Uri.parse(url ?: "cache://$cacheKey"), cacheKey))
            }
            val track = (0 until ex.trackCount).firstOrNull { ex.getTrackFormat(it).getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true } ?: return null
            ex.selectTrack(track)
            val fmt = ex.getTrackFormat(track)
            val codec = MediaCodec.createDecoderByType(fmt.getString(MediaFormat.KEY_MIME)!!)
            try {
                codec.configure(fmt, null, null, 0)
                codec.start()
                return pump(ex, codec, fmt, sr, maxMs)
            } finally { runCatching { codec.stop() }; codec.release() }
        } catch (_: Exception) {
            return null
        } finally { ex.release() }
    }

    /** 响度分析：按原采样率解码，最多两声道，分块交给 [sink]（不重采样、不攒整首，内存只占一块） */
    fun stream(c: Context, cached: DataSource.Factory, url: String?, cacheKey: String, maxMs: Long, sink: PcmSink): Boolean {
        val ex = MediaExtractor()
        try {
            when {
                url != null && (url.startsWith("file:") || url.startsWith("content:")) -> ex.setDataSource(c, android.net.Uri.parse(url), null)
                else -> ex.setDataSource(CachedSource(cached, android.net.Uri.parse(url ?: "cache://$cacheKey"), cacheKey))
            }
            val track = (0 until ex.trackCount).firstOrNull { ex.getTrackFormat(it).getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true } ?: return false
            ex.selectTrack(track)
            val fmt = ex.getTrackFormat(track)
            val codec = MediaCodec.createDecoderByType(fmt.getString(MediaFormat.KEY_MIME)!!)
            try {
                codec.configure(fmt, null, null, 0)
                codec.start()
                return pumpPcm(ex, codec, fmt, maxMs, sink)
            } finally { runCatching { codec.stop() }; codec.release() }
        } catch (_: Exception) {
            return false
        } finally { ex.release() }
    }

    private fun pumpPcm(ex: MediaExtractor, codec: MediaCodec, inFmt: MediaFormat, maxMs: Long, sink: PcmSink): Boolean {
        var rate = inFmt.getInteger(MediaFormat.KEY_SAMPLE_RATE)
        var ch = inFmt.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
        var enc = android.media.AudioFormat.ENCODING_PCM_16BIT
        val info = MediaCodec.BufferInfo()
        var inDone = false
        var told = false
        var done = 0L
        var shorts = ShortArray(0); var floats = FloatArray(0); var outBuf = FloatArray(0)
        while (true) {
            while (!inDone) {
                val ii = codec.dequeueInputBuffer(0)
                if (ii < 0) break
                val buf = codec.getInputBuffer(ii)!!
                val n = ex.readSampleData(buf, 0)
                if (n < 0) { codec.queueInputBuffer(ii, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM); inDone = true }
                else { codec.queueInputBuffer(ii, 0, n, ex.sampleTime, 0); ex.advance() }
            }
            val oi = codec.dequeueOutputBuffer(info, 5_000)
            if (oi == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                val f = codec.outputFormat
                rate = f.getInteger(MediaFormat.KEY_SAMPLE_RATE); ch = f.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                if (f.containsKey(MediaFormat.KEY_PCM_ENCODING)) enc = f.getInteger(MediaFormat.KEY_PCM_ENCODING)
                continue
            }
            if (oi < 0) continue
            val outCh = ch.coerceAtMost(2)
            if (!told) { sink.format(rate, outCh); told = true }
            val b = codec.getOutputBuffer(oi)!!.order(ByteOrder.nativeOrder())
            b.position(info.offset); b.limit(info.offset + info.size)
            val float = enc == android.media.AudioFormat.ENCODING_PCM_FLOAT
            val bytes = if (float) 4 else 2
            val frames = info.size / (bytes * ch)
            val total = frames * ch
            if (float) { if (floats.size < total) floats = FloatArray(total); b.asFloatBuffer().get(floats, 0, total) }
            else { if (shorts.size < total) shorts = ShortArray(total); b.asShortBuffer().get(shorts, 0, total) }
            if (outBuf.size < frames * outCh) outBuf = FloatArray(frames * outCh)
            var i = 0; var o = 0
            for (f in 0 until frames) {
                for (k in 0 until ch) {
                    val v = if (float) floats[i] else shorts[i] / 32768f
                    if (k < outCh) outBuf[o++] = v
                    i++
                }
            }
            sink.pcm(outBuf, frames)
            done += frames
            val eos = info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0
            codec.releaseOutputBuffer(oi, false)
            if (eos || done * 1000 >= maxMs * rate) break
        }
        return told
    }

    private fun pump(ex: MediaExtractor, codec: MediaCodec, inFmt: MediaFormat, sr: Int, maxMs: Long): FloatArray {
        var rate = inFmt.getInteger(MediaFormat.KEY_SAMPLE_RATE)
        var ch = inFmt.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
        var enc = android.media.AudioFormat.ENCODING_PCM_16BIT
        val out = FloatArrayBuilder((maxMs / 1000 * sr).toInt().coerceAtMost(sr * 60 * 4))
        val info = MediaCodec.BufferInfo()
        var inDone = false
        // 降采样：每个输出样本取 step 个输入样本的平均（顺带低通）
        var acc = 0.0; var accN = 0; var phase = 0.0
        val limit = maxMs * sr / 1000
        var shorts = ShortArray(0); var floats = FloatArray(0)
        while (out.size < limit) {
            // 有空的输入缓冲就一口气喂满、不等：解码器在自己的线程里连着解，
            // 以前喂一帧等一帧，每帧都要等一次线程来回，一首歌上万帧全耗在等上
            while (!inDone) {
                val ii = codec.dequeueInputBuffer(0)
                if (ii < 0) break
                val buf = codec.getInputBuffer(ii)!!
                val n = ex.readSampleData(buf, 0)
                if (n < 0) { codec.queueInputBuffer(ii, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM); inDone = true }
                else { codec.queueInputBuffer(ii, 0, n, ex.sampleTime, 0); ex.advance() }
            }
            val oi = codec.dequeueOutputBuffer(info, 5_000)
            if (oi == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                val f = codec.outputFormat
                rate = f.getInteger(MediaFormat.KEY_SAMPLE_RATE); ch = f.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                if (f.containsKey(MediaFormat.KEY_PCM_ENCODING)) enc = f.getInteger(MediaFormat.KEY_PCM_ENCODING)
                continue
            }
            if (oi < 0) continue
            val b = codec.getOutputBuffer(oi)!!.order(ByteOrder.nativeOrder())
            b.position(info.offset); b.limit(info.offset + info.size)
            val step = rate.toDouble() / sr
            val float = enc == android.media.AudioFormat.ENCODING_PCM_FLOAT
            val bytes = if (float) 4 else 2
            val frames = info.size / (bytes * ch)
            val total = frames * ch
            // 整块拷出来再算，不逐个样本走 ByteBuffer
            if (float) { if (floats.size < total) floats = FloatArray(total); b.asFloatBuffer().get(floats, 0, total) }
            else { if (shorts.size < total) shorts = ShortArray(total); b.asShortBuffer().get(shorts, 0, total) }
            var idx = 0
            for (f in 0 until frames) {
                var m = 0.0
                if (float) { for (k in 0 until ch) m += floats[idx++] } else { for (k in 0 until ch) m += shorts[idx++] / 32768.0 }
                acc += m / ch; accN++
                phase += 1.0
                if (phase >= step) { phase -= step; out.add((acc / accN).toFloat()); acc = 0.0; accN = 0 }
            }
            val eos = info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0
            codec.releaseOutputBuffer(oi, false)
            if (eos) break
        }
        return out.toArray()
    }

    private class FloatArrayBuilder(cap: Int) {
        private var a = FloatArray(cap.coerceAtLeast(1024)); var size = 0; private set
        fun add(v: Float) { if (size == a.size) a = a.copyOf(a.size * 2); a[size++] = v }
        fun toArray() = a.copyOf(size)
    }

    /** MediaExtractor 要随机读：位置对不上就按新位置重开（缓存里有的部分不走网络） */
    private class CachedSource(private val f: DataSource.Factory, private val uri: android.net.Uri, private val key: String) : MediaDataSource() {
        private var ds: DataSource? = null
        private var pos = -1L
        private var len = -2L
        private fun open(at: Long) {
            runCatching { ds?.close() }
            val d = f.createDataSource()
            val n = d.open(DataSpec.Builder().setUri(uri).setPosition(at).setKey(key).build())
            if (len == -2L) len = if (n == C.LENGTH_UNSET.toLong()) -1L else at + n
            ds = d; pos = at
        }
        override fun readAt(position: Long, buffer: ByteArray, offset: Int, size: Int): Int {
            if (len >= 0 && position >= len) return -1
            if (ds == null || position != pos) open(position)
            val n = ds!!.read(buffer, offset, size)
            if (n == C.RESULT_END_OF_INPUT) return -1
            pos += n
            return n
        }
        override fun getSize(): Long { if (len == -2L) open(0); return len }
        override fun close() { runCatching { ds?.close() }; ds = null }
    }
}
