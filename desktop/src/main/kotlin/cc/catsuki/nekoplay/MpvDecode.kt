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

    fun decode(url: String?, sr: Int, maxMs: Long): FloatArray? {
        val lib = MpvLib.lib ?: return null
        if (url == null) return null
        val src = if (url.startsWith("file:")) File(java.net.URI(url)).absolutePath else url
        val out = File.createTempFile("nekoplay-mix", ".pcm")
        val h = lib.mpv_create() ?: return null
        try {
            fun opt(k: String, v: String) = lib.mpv_set_option_string(h, k, v)
            opt("vid", "no"); opt("terminal", "no"); opt("msg-level", "all=no")
            opt("ao", "pcm"); opt("ao-pcm-file", out.absolutePath); opt("ao-pcm-waveheader", "no")
            opt("audio-format", "float"); opt("audio-channels", "mono"); opt("audio-samplerate", sr.toString())
            opt("untimed", "yes"); opt("idle", "once"); opt("keep-open", "no"); opt("cache", "yes")
            opt("end", (maxMs / 1000.0).toString())
            if (lib.mpv_initialize(h) < 0) return null
            val ver = runCatching { lib.mpv_get_property_string(h, "mpv-version")?.let { p -> p.getString(0, "UTF-8").also { lib.mpv_free(p) } } }.getOrNull().orEmpty()
            val newLoadfile = Regex("(\\d+)\\.(\\d+)").find(ver)?.destructured?.let { (a, b) -> a.toInt() > 0 || b.toInt() >= 38 } ?: true
            val opts = mpvFileOptions(MediaHeaders.forUrl(url))
            val args = if (newLoadfile) arrayOf("loadfile", src, "replace", "-1", opts, null) else arrayOf("loadfile", src, "replace", opts, null)
            if (lib.mpv_command(h, args) < 0) return null
            val deadline = System.currentTimeMillis() + 180_000
            while (System.currentTimeMillis() < deadline) {
                val ev = lib.mpv_wait_event(h, 0.5) ?: continue
                if (ev.getInt(0) == END_FILE) break
            }
        } finally {
            lib.mpv_terminate_destroy(h)
        }
        return try {
            val bytes = out.readBytes()
            if (bytes.size < 4 * sr) null
            else FloatArray(bytes.size / 4).also { ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN).asFloatBuffer().get(it) }
        } finally { out.delete() }
    }
}
