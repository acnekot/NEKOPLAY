package cc.catsuki.nekoplay

import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * 混音过渡的歌曲分析：另开一个不出声的 mpv，把整首歌以最快速度解码成单声道 float 写进临时文件。
 * 和播放用的 mpv 互不影响；地址要的请求头（Referer 等）和排下一首时一样带上。
 */
internal object MpvDecode {
    private const val END_FILE = 7

    /** 响度分析用的采样率：K 加权在 32 kHz 下和原始采样率只差零点几 dB，临时文件小一半多 */
    private const val PCM_SR = 32000

    /**
     * 响度分析：解成 32 kHz 立体声 16 位写进临时文件，再分块读给 [sink]（单声道文件 mpv 会复制成两路，和安卓一样按双声道计）。
     */
    fun stream(url: String?, maxMs: Long, sink: PcmSink): Boolean {
        val out = decodeToFile(url, maxMs, "s16", "stereo", PCM_SR, "nekoplay-loud") ?: return false
        try {
            if (out.length() < 4L * PCM_SR) return false
            sink.format(PCM_SR, 2)
            val bytes = ByteArray(64 * 1024)
            val fb = FloatArray(bytes.size / 2)
            out.inputStream().buffered().use { ins ->
                var carry = 0
                while (true) {
                    val n = ins.read(bytes, carry, bytes.size - carry)
                    if (n < 0) break
                    val have = carry + n
                    val frames = have / 4
                    val bb = ByteBuffer.wrap(bytes, 0, frames * 4).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer()
                    for (i in 0 until frames * 2) fb[i] = bb.get(i) / 32768f
                    sink.pcm(fb, frames)
                    carry = have - frames * 4
                    if (carry > 0) System.arraycopy(bytes, frames * 4, bytes, 0, carry)
                }
            }
            return true
        } finally { out.delete() }
    }

    fun decode(url: String?, sr: Int, maxMs: Long): FloatArray? {
        val out = decodeToFile(url, maxMs, "float", "mono", sr, "nekoplay-mix") ?: return null
        return try {
            val bytes = out.readBytes()
            if (bytes.size < 4 * sr) null
            else FloatArray(bytes.size / 4).also { ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN).asFloatBuffer().get(it) }
        } finally { out.delete() }
    }

    /** 另开一台不出声的 mpv 以最快速度解码进临时文件；失败返回 null（临时文件已删） */
    private fun decodeToFile(url: String?, maxMs: Long, format: String, channels: String, sr: Int, prefix: String): File? {
        val lib = MpvLib.lib ?: return null
        if (url == null) return null
        val src = if (url.startsWith("file:")) File(java.net.URI(url)).absolutePath else url
        val out = File.createTempFile(prefix, ".pcm")
        val h = lib.mpv_create() ?: run { out.delete(); return null }
        try {
            fun opt(k: String, v: String) = lib.mpv_set_option_string(h, k, v)
            opt("vid", "no"); opt("terminal", "no"); opt("msg-level", "all=no")
            opt("ao", "pcm"); opt("ao-pcm-file", out.absolutePath); opt("ao-pcm-waveheader", "no")
            opt("audio-format", format); opt("audio-channels", channels); opt("audio-samplerate", sr.toString())
            opt("untimed", "yes"); opt("idle", "once"); opt("keep-open", "no"); opt("cache", "yes")
            opt("end", (maxMs / 1000.0).toString())
            if (lib.mpv_initialize(h) < 0) { out.delete(); return null }
            val ver = runCatching { lib.mpv_get_property_string(h, "mpv-version")?.let { p -> p.getString(0, "UTF-8").also { lib.mpv_free(p) } } }.getOrNull().orEmpty()
            val newLoadfile = Regex("(\\d+)\\.(\\d+)").find(ver)?.destructured?.let { (a, b) -> a.toInt() > 0 || b.toInt() >= 38 } ?: true
            val opts = mpvFileOptions(MediaHeaders.forUrl(url))
            val args = if (newLoadfile) arrayOf("loadfile", src, "replace", "-1", opts, null) else arrayOf("loadfile", src, "replace", opts, null)
            if (lib.mpv_command(h, args) < 0) { out.delete(); return null }
            val deadline = System.currentTimeMillis() + 180_000
            while (System.currentTimeMillis() < deadline) {
                val ev = lib.mpv_wait_event(h, 0.5) ?: continue
                if (ev.getInt(0) == END_FILE) break
            }
        } finally {
            lib.mpv_terminate_destroy(h)
        }
        return out
    }
}
