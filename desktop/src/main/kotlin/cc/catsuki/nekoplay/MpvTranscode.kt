package cc.catsuki.nekoplay

import java.io.File
import java.io.RandomAccessFile

/**
 * 投放转码（DLNA 设备不收原格式时）：另开一个不出声的 mpv，把整首歌以最快速度转成设备收的格式写进临时文件。
 * - mp3：用 mpv 的编码模式（libavcodec 的 libmp3lame）；播放内核没带 MP3 编码器时返回 null，交给调用方换 WAV
 * - wav：16 位 44.1kHz 立体声 PCM，只用到解码，所有平台的播放内核都能做
 * - l16：DLNA 的 LPCM（audio/L16），和 wav 同样的声音，去掉文件头、改成大端
 * 和播放用的 mpv 互不影响；地址要的请求头（Referer 等）和排下一首时一样带上。
 */
internal object MpvTranscode {
    private const val END_FILE = 7
    const val RATE = 44100
    const val CHANNELS = 2
    /** 一首最多转多久（防止误投几小时的电台录音把磁盘写满） */
    const val MAX_MS = 30 * 60_000L
    /** 一首最多等多久 */
    private const val TIMEOUT_MS = 180_000L

    val dir: File get() = File(System.getProperty("java.io.tmpdir"), "nekoplay-cast").apply { mkdirs() }

    /** [url]（file: 或网络地址）转成 [target]（mp3 / wav / l16）；转不了返回 null */
    fun transcode(url: String, target: String): File? {
        val lib = MpvLib.lib ?: return null
        val src = if (url.startsWith("file:")) File(java.net.URI(url)).absolutePath else url
        val out = File.createTempFile("cast", if (target == "mp3") ".mp3" else ".wav", dir)
        val ok = runCatching { run(lib, src, url, target, out) }.getOrDefault(false)
        if (!ok || !valid(out, target)) { out.delete(); return null }
        if (target != "l16") return out
        return runCatching { toL16(out) }.getOrNull().also { out.delete() }
    }

    private fun run(lib: Mpv, src: String, url: String, target: String, out: File): Boolean {
        val h = lib.mpv_create() ?: return false
        var failed = false
        try {
            fun opt(k: String, v: String) = lib.mpv_set_option_string(h, k, v)
            opt("vid", "no"); opt("terminal", "no"); opt("msg-level", "all=no")
            opt("idle", "once"); opt("keep-open", "no"); opt("cache", "yes")
            opt("audio-samplerate", RATE.toString()); opt("audio-channels", "stereo")
            opt("end", (MAX_MS / 1000).toString())
            if (target == "mp3") {
                // 编码模式：mpv 自己按最快速度跑，不需要 untimed
                if (opt("o", out.absolutePath) < 0 || opt("of", "mp3") < 0 || opt("oac", "libmp3lame") < 0 || opt("oacopts", "b=192000") < 0) return false
            } else {
                opt("ao", "pcm"); opt("ao-pcm-file", out.absolutePath); opt("ao-pcm-waveheader", "yes")
                opt("audio-format", "s16"); opt("untimed", "yes")
            }
            if (lib.mpv_initialize(h) < 0) return false
            val ver = runCatching { lib.mpv_get_property_string(h, "mpv-version")?.let { p -> p.getString(0, "UTF-8").also { lib.mpv_free(p) } } }.getOrNull().orEmpty()
            val newLoadfile = Regex("(\\d+)\\.(\\d+)").find(ver)?.destructured?.let { (a, b) -> a.toInt() > 0 || b.toInt() >= 38 } ?: true
            val opts = mpvFileOptions(MediaHeaders.forUrl(url))
            val args = if (newLoadfile) arrayOf("loadfile", src, "replace", "-1", opts, null) else arrayOf("loadfile", src, "replace", opts, null)
            if (lib.mpv_command(h, args) < 0) return false
            val deadline = System.currentTimeMillis() + TIMEOUT_MS
            while (true) {
                if (System.currentTimeMillis() > deadline) { failed = true; break }
                val ev = lib.mpv_wait_event(h, 0.5) ?: continue
                if (ev.getInt(0) == END_FILE) {
                    // mpv_event 的 data 在第 16 字节；mpv_event_end_file.reason 为 4 = 出错（打不开、解码器 / 编码器缺失）
                    failed = runCatching { ev.getPointer(16)?.getInt(0) == 4 }.getOrDefault(false)
                    break
                }
            }
        } finally {
            lib.mpv_terminate_destroy(h)
        }
        return !failed
    }

    /** 文件看起来对：mp3 有帧同步或 ID3 头，wav 有 RIFF 头；都要有至少 1 秒的数据 */
    fun valid(f: File, target: String): Boolean {
        if (!f.isFile) return false
        val head = ByteArray(4)
        RandomAccessFile(f, "r").use { r -> if (r.length() < 4) return false; r.readFully(head) }
        return if (target == "mp3") {
            val id3 = head[0] == 'I'.code.toByte() && head[1] == 'D'.code.toByte() && head[2] == '3'.code.toByte()
            val sync = (head[0].toInt() and 0xff) == 0xff && (head[1].toInt() and 0xe0) == 0xe0
            (id3 || sync) && f.length() > 16_000
        } else {
            String(head, Charsets.US_ASCII) == "RIFF" && f.length() > 44 + RATE * CHANNELS * 2
        }
    }

    /** WAV（小端、带文件头）→ L16（大端、不带头） */
    fun toL16(wav: File): File {
        val out = File.createTempFile("cast", ".l16", dir)
        try {
            val dataAt = dataOffset(wav)
            wav.inputStream().buffered().use { ins ->
                out.outputStream().buffered().use { os ->
                    ins.skipNBytes(dataAt)
                    val b = ByteArray(64 * 1024)
                    while (true) {
                        // 每次读偶数个字节，样本不会被拆开
                        val n = ins.readNBytes(b, 0, b.size) and 1.inv()
                        if (n <= 0) break
                        var i = 0
                        while (i < n) { val t = b[i]; b[i] = b[i + 1]; b[i + 1] = t; i += 2 }
                        os.write(b, 0, n)
                    }
                }
            }
        } catch (e: Exception) { out.delete(); throw e }
        return out
    }

    /** WAV 里 data 块的起点（mpv 写的是标准 44 字节头，这里照着块读一遍更稳） */
    fun dataOffset(wav: File): Long = RandomAccessFile(wav, "r").use { r ->
        var at = 12L
        val id = ByteArray(4)
        while (at + 8 <= r.length()) {
            r.seek(at); r.readFully(id)
            val len = Integer.reverseBytes(r.readInt()).toLong() and 0xffffffffL
            if (String(id, Charsets.US_ASCII) == "data") return@use at + 8
            at += 8 + len + (len and 1)
        }
        44L
    }
}
